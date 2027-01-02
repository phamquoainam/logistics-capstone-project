import { writeImportXlsx } from '../src/customer/business-import-excel';
import { blankImportRow } from '../src/customer/business-import-grid';
import { openStationTracking } from './support/station-only-tracking';
import { readFileSync, writeFileSync } from 'node:fs';
import { observeFacilityTiming } from './support/customer-facility-timing';
import { test, expect } from '@playwright/test';
import type { BrowserContext, Page } from '@playwright/test';

const email = 'browser-customer@example.invalid', originalPassword = 'synthetic-browser-enrollment-password', newPassword = 'synthetic-browser-recovered-password';
const origin = process.env.S003_BROWSER_ORIGIN!;
let context: BrowserContext, page: Page, secondary: BrowserContext, secondaryPage: Page, capturedAccess = '';
let personalSupportShipmentPath = '', businessSupportShipmentPath = '';
let facilityObservation: ReturnType<typeof observeFacilityTiming> | undefined;
test.afterEach(({}, info) => { if (info.title === "merchant facilities persist real site-bound parcel preparation and internal handover without Carrier acceptance") { facilityObservation?.finish(info.status ?? 'interrupted'); facilityObservation = undefined; } });

// Chromium may discard the DevTools response body even when the download succeeded.
// Observe only the matching GET in this page. The app receives the original response.
async function downloadLabelBundle(target: Page, path: string) {
  const url = new URL(path, origin).href;
  const capture = await target.evaluateHandle(expected => {
    const send = window.fetch;
    let body: Promise<Blob | null> | undefined;
    let matches = 0;
    const observe: typeof fetch = async (...args) => {
      const response = await send.apply(window, args);
      const method = args[1]?.method ?? (args[0] instanceof Request ? args[0].method : 'GET');
      if (method === 'GET' && response.url === expected) {
        matches++;
        if (matches === 1 && response.status === 200) body = response.clone().blob().catch(() => null);
      }
      return response;
    };
    window.fetch = observe;
    return {
      restore() { if (window.fetch === observe) window.fetch = send; },
      async read() {
        const blob = await body;
        if (!blob || matches !== 1 || blob.size > 12 * 1024 * 1024) throw new Error('Expected one label response');
        return new Promise<string>((resolve, reject) => {
          const reader = new FileReader();
          reader.onload = () => resolve(String(reader.result).split(',')[1]);
          reader.onerror = () => reject(new Error('Could not read the label response'));
          reader.readAsDataURL(blob);
        });
      },
    };
  }, url);
  try {
    const [download, response] = await Promise.all([
      target.waitForEvent('download'),
      target.waitForResponse(r => r.url() === url && r.request().method() === 'GET'),
      target.getByRole('button', { name: 'Tải nhãn đã chọn (.zip)', exact: true }).click(),
    ]);
    expect(response.status()).toBe(200);
    expect(response.headers()['content-type']?.split(';')[0]).toBe('application/pdf');
    const pdf = Buffer.from(await capture.evaluate(snapshot => snapshot.read()), 'base64');
    expect(pdf.subarray(0, 5).equals(Buffer.from('%PDF-')), 'Label response signature').toBe(true);
    return { download, pdf };
  } finally {
    try { await capture.evaluate(snapshot => snapshot.restore()); }
    finally { await capture.dispose(); }
  }
}

function expectBundledLabel(zip: Buffer, pdf: Buffer, shipment: string) {
  // labelZip stores one uncompressed file here. Compare its payload, not a substring of the archive.
  expect(zip.readUInt32LE(0)).toBe(0x04034b50);
  expect(zip.readUInt32LE(zip.length - 22)).toBe(0x06054b50);
  expect(zip.readUInt16LE(zip.length - 12)).toBe(1);
  expect(zip.readUInt16LE(8)).toBe(0);
  const nameEnd = 30 + zip.readUInt16LE(26);
  const start = nameEnd + zip.readUInt16LE(28);
  const end = start + zip.readUInt32LE(18);
  expect(zip.subarray(30, nameEnd).equals(Buffer.from('shipment-' + shipment + '.pdf')), 'Label filename').toBe(true);
  expect(zip.readUInt32LE(22)).toBe(pdf.length);
  expect(end).toBe(zip.readUInt32LE(zip.length - 6));
  expect(zip.subarray(start, end).equals(pdf), 'Stored label differs from the authorized response').toBe(true);
}

test.describe.configure({ mode: 'serial' });
test.beforeAll(async ({ browser }) => { context = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }); page = await context.newPage(); });
test.afterAll(async () => { capturedAccess = ''; await secondary?.close(); await context?.close(); });

async function chooseShipmentStatus(status: string) {
  const filters = page.getByRole('button', { name: 'Bộ lọc', exact: true });
  if (await filters.getAttribute('aria-expanded') === 'false') await filters.click();
  await expect(filters).toHaveAttribute('aria-expanded', 'true');
  await page.locator('#pilot-status').selectOption(status);
}

async function openPersonalNavigation(path: '/personal/overview' | '/personal/shipments' | '/personal/addresses' | '/personal/reports' | '/personal/billing') {
  const navigation = page.getByRole('navigation', { name: 'Điều hướng Personal' });
  const link = navigation.locator('a[href="' + path + '"]');
  if (!await link.isVisible()) await navigation.getByRole('button', { name: 'Quản lý', exact: true }).click();
  await link.click();
  await expect(page).toHaveURL(new URL(path, origin).href);
}

async function captureShipmentDetailViewports(target: Page, name: string) {
  const original = target.viewportSize(), observations = [];
  try {
    for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
      await target.setViewportSize(viewport);
      if (viewport.width === 390 && new URL(target.url()).searchParams.get('tab') === 'documents') {
        await target.reload();
        await expect(target.getByRole('tab', { name: 'Chứng từ', selected: true })).toBeVisible();
      }
      const selectedTab = target.getByRole('tablist', { name: 'Nội dung vận đơn doanh nghiệp' }).getByRole('tab', { selected: true });
      await expect.poll(() => selectedTab.evaluate(button => {
        const strip = button.parentElement!.getBoundingClientRect();
        const selected = button.getBoundingClientRect();
        return selected.left >= strip.left - 1 && selected.right <= strip.right + 1;
      }), { message: 'The selected tab must remain visible at ' + viewport.width }).toBe(true);
      const metrics = await target.evaluate(() => {
        const entry = document.querySelector('.sn-entry'), label = entry?.querySelector('.sn-entry-label');
        const outer = entry?.getBoundingClientRect(), inner = label?.getBoundingClientRect();
        return { pageOverflow: document.documentElement.scrollWidth > innerWidth + 1,
          noticeLabelContained: !label || getComputedStyle(label).display === 'none' || !!(outer && inner && inner.left >= outer.left && inner.right <= outer.right && inner.top >= outer.top && inner.bottom <= outer.bottom) };
      });
      const image = name + (viewport.width === 390 ? '-mobile390' : '') + '.png';
      await target.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/' + image, fullPage: true, animations: 'disabled' });
      observations.push({ viewport, image, metrics });
      writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/' + name + '-ux.json', JSON.stringify({ scope: 'CUS-03 Business Shipment detail only, not all-portal or Public acceptance', observations }));
      expect(metrics.pageOverflow, name + ' must remain usable at ' + viewport.width).toBe(false);
      expect(metrics.noticeLabelContained, 'Notification label must stay within its navigation target').toBe(true);
    }
  } finally { if (original) await target.setViewportSize(original); }
}

async function mail(index: number): Promise<{ code: string; invitation?: string }> {
  const inbox = new URL(process.env.S003_BROWSER_INBOX ?? '');
  if (inbox.protocol !== 'http:' || inbox.hostname !== '127.0.0.1' || inbox.username || inbox.password || inbox.search || inbox.hash || inbox.pathname !== '/') throw new Error('OWNED_INBOX_CONTEXT_REQUIRED');
  let code = '', invitation: string | undefined;
  await expect.poll(async () => {
    const response = await fetch(new URL('/mail/' + index, inbox), { headers: { 'X-Owned-Inbox-Nonce': process.env.S003_BROWSER_INBOX_NONCE ?? '' }, signal: AbortSignal.timeout(3000) });
    if (response.status === 202) return false;
    if (response.status !== 200) throw new Error('OWNED_INBOX_READ_FAILED');
    const value: unknown = await response.json();
    if (typeof value !== 'object' || value === null || Object.keys(value).length !== 1) throw new Error('OWNED_INBOX_MESSAGE_INVALID');
    if ('invitation' in value && typeof value.invitation === 'string' && value.invitation.startsWith(origin + '/organization-invitations/') && /#proof=[A-Za-z0-9_-]{43}$/.test(value.invitation)) invitation=value.invitation;
    else if ('code' in value && typeof value.code === 'string' && /^\d{6}$/.test(value.code)) code=value.code;
    else throw new Error('OWNED_INBOX_MESSAGE_INVALID');
    return true;
  }, { timeout: 15000, message: 'Actual SMTP message must be received' }).toBe(true);
  return { code, invitation };
}
async function login(target: Page, password: string) {
  await target.getByLabel('Email đã xác minh').fill(email); await target.getByLabel('Mật khẩu', { exact: true }).fill(password); await target.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
}

async function captureSupportViewports(target: Page, name: string) {
  const original = target.viewportSize(), observations = [];
  try {
    for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
      await target.setViewportSize(viewport);
      const metrics = await target.evaluate(() => {
        const main = document.querySelector('main') ?? document.body, style = getComputedStyle(main);
        const entry = document.querySelector('.sn-entry'), label = entry?.querySelector('.sn-entry-label');
        const outer = entry?.getBoundingClientRect(), inner = label?.getBoundingClientRect();
        const noticeLabelContained = !label || getComputedStyle(label).display === 'none' || !!(outer && inner && inner.left >= outer.left && inner.right <= outer.right && inner.top >= outer.top && inner.bottom <= outer.bottom);
        return { noticeLabelContained, pageOverflow: document.documentElement.scrollWidth > innerWidth + 1, pageWidth: innerWidth,
          contentWidth: document.documentElement.scrollWidth, headings: document.querySelectorAll('h1').length,
          font: style.fontFamily, textColor: style.color, backgroundColor: style.backgroundColor };
      });
      const image = name + (viewport.width === 390 ? '-mobile390' : '') + '.png';
      await target.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/' + image, fullPage: true, animations: 'disabled' });
      observations.push({ viewport, image, metrics, status: 'ACTUAL_RUNTIME_CAPTURE_PENDING_VISUAL_REVIEW' });
      writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/' + name + '-ux.json', JSON.stringify({ scope: 'SUP-01 owned Customer screens, not Public or Native acceptance', observations }));
      expect(metrics.pageOverflow, name + ' must remain usable at ' + viewport.width).toBe(false);
      expect(metrics.noticeLabelContained, 'Notification label must remain within its navigation target').toBe(true);
    }
  } finally { if (original) await target.setViewportSize(original); }
}

async function resolveShipmentTicket(browser: import('@playwright/test').Browser, customer: Page, ticket: string, question: string, organization?: string) {
  const staff = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), desk = await staff.newPage();
  const conversation = organization ? '.os-conversation' : '.su-conversation';
  const facts = organization ? customer.locator('section.os-card').filter({ has: customer.getByRole('heading', { name: 'Chi tiết Ticket', exact: true }) }).locator('.os-context-facts') : customer.locator('.su-metadata');
  try {
    await desk.goto('/staff/login'); await desk.getByLabel('Email nhân viên').fill('dedicated-staff@example.invalid'); await desk.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await desk.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(desk.getByRole('heading', { name: 'Hỗ trợ doanh nghiệp', exact: true })).toBeVisible();
    await desk.goto(organization ? '/staff/cases?organization=' + organization : '/staff/cases?scope=personal');
    await desk.getByRole('button', { name: organization ? 'Nhận xử lý doanh nghiệp' : 'Nhận xử lý', exact: true }).click(); await desk.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
    await expect(desk.locator(conversation)).toContainText(question);
    for (const [action, text] of [['Bắt đầu xử lý', 'Synthetic shipment investigation started'], [organization ? 'Gửi phản hồi CSKH' : 'Yêu cầu bổ sung', 'Synthetic shipment public response'], ['Gửi kết quả giải quyết', 'Synthetic shipment investigation resolved']]) {
      await desk.getByLabel(organization ? 'Nội dung công khai cho doanh nghiệp' : 'Nội dung công khai cho khách hàng', { exact: true }).fill(text); await desk.getByRole('button', { name: action, exact: true }).click(); if (action === 'Gửi kết quả giải quyết') await desk.getByRole('dialog').getByRole('button', { name: 'Gửi kết quả' }).click(); await expect(desk.locator(conversation)).toContainText(text);
      if (action === 'Yêu cầu bổ sung') {
        await customer.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); await expect(customer.locator('.su-metadata')).toContainText('Cần bổ sung');
        await customer.getByLabel('Nội dung phản hồi', { exact: true }).fill('Synthetic shipment clarification'); await customer.getByRole('button', { name: 'Gửi phản hồi', exact: true }).click(); await expect(customer.locator('.su-metadata')).toContainText('Đang xử lý');
        await desk.getByRole('button', { name: 'Tải lại dữ liệu hỗ trợ', exact: true }).click(); await expect(desk.locator(conversation)).toContainText('Synthetic shipment clarification');
      }
    }
    await customer.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); await expect(customer.locator(conversation)).toContainText('Synthetic shipment public response'); await expect(customer.locator(conversation)).toContainText('Synthetic shipment investigation resolved');
    expect(new URL(customer.url()).searchParams.get('ticket')).toBe(ticket);
    customer.once('dialog', d => d.accept()); await customer.getByRole('button', { name: organization ? 'Xác nhận kết quả và đóng' : 'Xác nhận kết quả & Đóng yêu cầu', exact: true }).click();
    await expect(facts).toContainText('Đã đóng'); await expect(customer.locator(conversation + ' li')).toHaveCount(organization ? 6 : 7);
    await customer.reload(); await expect(facts).toContainText('Đã đóng'); await expect(customer.locator(conversation + ' li')).toHaveCount(organization ? 6 : 7);
  } finally {
    try { const logout = desk.getByRole('button', { name: 'Đăng xuất CSKH', exact: true }); if (await logout.count()) { await logout.click(); await expect(desk.getByRole('heading', { name: 'Đăng nhập CSKH' })).toBeVisible(); } } finally { await staff.close(); }
  }
}

test('retail guest registration uses the real HTTPS API', async () => {
  await page.goto('/'); await expect(page.getByRole('heading', { name: 'Gửi một kiện. Theo từng chặng.', exact: true })).toHaveCount(1);
  await expect(page.locator('.ps-hero-art img')).toBeVisible();
  const media = await page.request.get('/api/v1/public-media/hero-network.svg'); expect(media.status()).toBe(200);
  expect(media.headers()['content-type']).toContain('image/svg+xml');
  const denied = await page.request.post('/api/v1/public-media/hero-network.svg'); expect(denied.status()).toBe(403);
  await page.goto('/register'); await expect(page.getByRole('heading', { name: 'Tạo tài khoản mới' })).toBeVisible();
  await page.getByLabel('Họ và tên', { exact: true }).fill('Người gửi hàng thử'); await page.getByLabel('Email', { exact: true }).fill(email); await page.getByLabel('Số điện thoại liên hệ').fill('0901234567'); await page.getByLabel('Mật khẩu', { exact: true }).fill(originalPassword); await page.getByLabel('Nhập lại mật khẩu').fill(originalPassword); await page.getByRole('checkbox').check(); await page.getByRole('button', { name: 'Đăng ký ngay', exact: true }).click();
  await expect(page).toHaveURL(/\/verify-email$/);await expect(page.getByLabel('Mã xác minh 6 chữ số')).toBeVisible();
});
test('verification consumes the actual SMTP message only after confirmation', async () => {
  const received = await mail(0); await expect(page.getByRole('timer')).toContainText(':'); expect(new URL(page.url()).hash).toBe('');
  await page.getByLabel('Mã xác minh 6 chữ số').fill(received.code!); await page.getByRole('button', { name: 'Xác minh tài khoản' }).click(); await expect(page.getByRole('status')).toContainText('Bạn đã đăng ký thành công!'); await expect(page).toHaveURL(/\/login$/);await expect(page.getByRole('heading',{name:'Đăng nhập bằng mật khẩu'})).toBeVisible();
});
test('verified login has isolated customer cookies and no SYSTEM authority', async ({ browser }) => {
  const response = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/customer-auth/login' && r.request().method() === 'POST'); await login(page, originalPassword); const received = await response; expect(received.status()).toBe(200); const body = await received.json(); if (typeof body.accessToken !== 'string') throw new Error('CUSTOMER_ACCESS_RESPONSE_INVALID'); capturedAccess = body.accessToken;
  await expect(page.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
  await expect(page.locator('.an-header')).toContainText('Người gửi hàng thử');
  await page.getByRole('button', { name: 'ArgoPost Personal', exact: true }).click();
  await expect(page.locator('#workspace-choices')).toContainText('Chưa kích hoạt');
  await expect(page.locator('#workspace-choices').getByRole('button', { name: /ArgoPost Business/ })).toBeDisabled();
  await expect(page.locator('#workspace-choices a[href^="/merchant"]')).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(page.locator('#workspace-choices')).toHaveCount(0);
  await expect(page.locator('.an-empty')).toContainText('Chưa có vận đơn');
  await page.goto('/merchant'); await expect(page.getByRole('heading', { name: 'Chưa có quyền truy cập doanh nghiệp' })).toBeVisible();
  await expect(page.locator('.bw-dashboard')).toHaveCount(0); await page.goto('/personal');
  const cookies = await context.cookies(); expect(cookies.some(c => c.name === '__Host-elogistics.customer.refresh' && c.httpOnly && c.secure && c.sameSite === 'Strict' && c.path === '/')).toBe(true); expect(cookies.some(c => c.name === '__Host-elogistics.refresh')).toBe(false);
  expect(await page.evaluate(async token => (await fetch('/api/v1/auth/me', { headers: { Authorization: 'Bearer ' + token }, cache: 'no-store' })).status, capturedAccess)).toBe(401);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  secondary = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }); secondaryPage = await secondary.newPage(); await secondaryPage.goto('/login'); await login(secondaryPage, originalPassword); await expect(secondaryPage.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
});
test('profile lost response resolves through the real committed receipt', async () => {
  await page.locator('.pw-user summary').click(); await page.locator('.pw-user-dropdown').getByRole('link', { name: 'Hồ sơ cá nhân', exact: true }).click(); await expect(page.getByLabel('Tên hiển thị trong hồ sơ')).toHaveValue('Người gửi hàng thử'); await page.getByLabel('Tên hiển thị trong hồ sơ').fill('Tên gửi hàng đã cập nhật');
  let writes = 0;
  // Fault injection only: forward the actual protected PUT, require real commit, then lose its response.
  await page.route('**/api/v1/customer/profile', async route => {
    if (route.request().method() !== 'PUT') { await route.continue(); return; }
    writes++; const committed = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 }); expect(committed.status()).toBe(200); await route.abort('failed');
  });
  await page.getByRole('button', { name: 'Lưu hồ sơ' }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác định'); await expect(page.getByLabel('Tên hiển thị trong hồ sơ')).toBeDisabled();
  await page.getByRole('button', { name: 'Kiểm tra kết quả lưu' }).click(); await expect(page.getByText('Đã lưu hồ sơ.', { exact: true })).toBeVisible(); await expect(page.getByLabel('Tên hiển thị trong hồ sơ')).toHaveValue('Tên gửi hàng đã cập nhật'); expect(writes).toBe(1); await page.unroute('**/api/v1/customer/profile');
  await page.reload(); await expect(page.getByLabel('Tên hiển thị trong hồ sơ')).toHaveValue('Tên gửi hàng đã cập nhật');
  await page.getByRole('navigation', { name: 'Điều hướng Personal' }).getByRole('link', { name: 'Tổng quan', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
});
test('support and avatar settings reuse actual self profile without claiming unsupported workflows', async () => {
  const writes: string[] = [];
  const watch = (request: import('@playwright/test').Request) => { if (['POST', 'PUT', 'PATCH', 'DELETE'].includes(request.method()) && !request.url().includes('/customer-auth/')) writes.push(new URL(request.url()).pathname); };
  page.on('request', watch);
  await page.locator('.pw-user summary .pw-avatar').click();
  await page.locator('.pw-user-dropdown').getByRole('link', { name: 'Cài đặt & Quyền riêng tư' }).click();
  await expect(page.getByRole('heading', { name: 'Cài đặt & Quyền riêng tư', exact: true })).toBeVisible();
  await expect(page.getByText('Tiếng Việt', { exact: true })).toBeVisible();
  await expect(page.locator('.sa-settings-grid input,.sa-settings-grid select')).toHaveCount(0);
  await page.reload(); await expect(page.getByText('Tiếng Việt', { exact: true })).toBeVisible();
  await page.getByRole('navigation', { name: 'Điều hướng Personal' }).getByRole('link', { name: 'Hỗ trợ & Khiếu nại', exact: true }).click();
  await page.getByRole('button', { name: 'Hướng dẫn & Quy trình', exact: true }).click(); await page.getByLabel('Tìm trong hướng dẫn').fill('Code128'); await expect(page.locator('.sa-faq details')).toHaveCount(1);
  await page.getByRole('button', { name: 'Khiếu nại & Bồi thường', exact: true }).click();
  await expect(page.locator('.sa-availability')).toContainText('Chưa mở tiếp nhận trực tuyến');
  await expect(page.locator('input[type=file],textarea,button[type=submit]')).toHaveCount(0);
  await page.locator('.pw-user summary').click(); await page.keyboard.press('Escape'); await expect(page.locator('.pw-user-dropdown')).not.toBeVisible();
  await page.getByRole('navigation', { name: 'Điều hướng Personal' }).getByRole('link', { name: 'Tổng quan', exact: true }).click();
  page.off('request', watch); expect(writes).toEqual([]);
});

async function ticketDeadlines(target: Page, closed = false) {
  const block = target.locator('span:has(> time[title="Giờ Việt Nam"])').filter({ hasText: 'Hạn phản hồi' });
  await expect(block).toBeVisible();
  const times = block.locator('time');
  await expect(times).toHaveCount(closed ? 5 : 2);
  const values = await times.evaluateAll(elements => elements.map(el => Date.parse(el.getAttribute('datetime') ?? '')));
  if (closed) {
    await expect(block).toContainText('Mở lại');
    await expect(block).toContainText(/Đúng hạn.*Đúng hạn/s);
    expect(values[3] - values[2]).toBe(72 * 3600000);
  } else {
    await expect(block).toContainText(/Đang chờ.*Đang chờ/s);
    expect(values[1] - values[0]).toBe(48 * 3600000);
  }
  return values;
}

test('personal support ticket uses real staff assignment conversation review and closure', async ({ browser }) => {
  await page.goto('/personal/support'); await page.getByRole('button', { name: 'Tạo yêu cầu hỗ trợ', exact: true }).click();
  await page.getByLabel('Tiêu đề', { exact: true }).fill('Synthetic browser support'); await page.getByLabel('Mô tả vấn đề').fill('Synthetic customer question');
  let writes = 0;
  await page.route('**/api/v1/customer/support-tickets', async route => {
    if (route.request().method() !== 'POST') { await route.continue(); return; }
    writes++; const committed = await route.fetch({ maxRetries: 0, timeout: 15000 }); expect(committed.status()).toBe(201); await route.abort('failed');
  });
  await page.getByRole('button', { name: 'Gửi yêu cầu hỗ trợ', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác định');
  await page.getByRole('button', { name: 'Kiểm tra kết quả gửi' }).click(); await expect(page.getByRole('heading', { name: 'Chi tiết yêu cầu', exact: true })).toBeVisible(); expect(writes).toBe(1); await page.unroute('**/api/v1/customer/support-tickets');
  const deadlines = await ticketDeadlines(page);
  const target = new URL(page.url()).searchParams.get('ticket'); expect(target).toMatch(/^[0-9a-f-]{36}$/);
  const denied = await page.request.get('/api/v1/support-operations/queue', { headers: { Authorization: 'Bearer ' + capturedAccess } }); expect(denied.status()).toBe(401);
  const staff = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), staffPage = await staff.newPage();
  try {
    await staffPage.goto('/staff/login'); await staffPage.getByLabel('Email nhân viên').fill('dedicated-staff@example.invalid'); await staffPage.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await staffPage.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(staffPage.getByRole('heading', { name: 'Hỗ trợ doanh nghiệp', exact: true })).toBeVisible();
    // Drop only real committed responses. Receipt reads must recover without a second POST.
    const staffWrites: { operation: string; key: string | undefined; version: string | undefined }[] = [];
    const staffReceiptReads: string[] = [];
    staffPage.on('request', request => {
      const path = new URL(request.url()).pathname;
      if (request.method() === 'GET' && path.startsWith('/api/v1/support-operations/receipts/')) staffReceiptReads.push(path);
    });
    const assignmentPath = '/api/v1/support-operations/cases/' + target + '/assignments';
    await staffPage.route('**' + assignmentPath, async route => {
      const request = route.request(); if (request.method() !== 'POST') { await route.continue(); return; }
      staffWrites.push({ operation: 'ASSIGN', key: request.headers()['idempotency-key'], version: request.headers()['if-match'] });
      const committed = await route.fetch({ maxRetries: 0, timeout: 15000 }); expect(committed.status()).toBe(200); await route.abort('failed');
    });
    await staffPage.goto('/staff/cases?scope=personal'); await staffPage.getByRole('button', { name: 'Nhận xử lý', exact: true }).click(); await staffPage.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
    await expect(staffPage.getByRole('alert')).toContainText('Chưa xác định'); expect(staffWrites).toHaveLength(1);
    expect(staffWrites[0].key).toMatch(/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/); expect(staffWrites[0].version).toBe('"v1"');
    await staffPage.getByRole('button', { name: 'Kiểm tra kết quả gửi', exact: true }).click();
    await expect(staffPage.locator('.su-conversation')).toContainText('Synthetic customer question');
    expect(await ticketDeadlines(staffPage)).toEqual(deadlines);
    await expect(staffPage.getByRole('status').filter({ hasText: 'Thao tác ban đầu đã được ghi nhận' })).toContainText('phiên bản 2');
    expect(staffWrites).toHaveLength(1); expect(staffReceiptReads).toEqual(['/api/v1/support-operations/receipts/ASSIGN/' + staffWrites[0].key]);
    await staffPage.unroute('**' + assignmentPath);
    const transitionPath = '/api/v1/support-operations/cases/' + target + '/transitions';
    await staffPage.route('**' + transitionPath, async route => {
      const request = route.request(); if (request.method() !== 'POST') { await route.continue(); return; }
      expect(request.postDataJSON().action).toBe('START');
      staffWrites.push({ operation: 'TRANSITION', key: request.headers()['idempotency-key'], version: request.headers()['if-match'] });
      const committed = await route.fetch({ maxRetries: 0, timeout: 15000 }); expect(committed.status()).toBe(200); await route.abort('failed');
    });
    await staffPage.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic investigation started'); await staffPage.getByRole('button', { name: 'Bắt đầu xử lý', exact: true }).click();
    await expect(staffPage.getByRole('alert')).toContainText('Chưa xác định');
    await expect(staffPage.getByLabel('Nội dung công khai cho khách hàng')).toBeDisabled();
    expect(staffWrites).toHaveLength(2); expect(staffWrites[1].key).toMatch(/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/);
    expect(staffWrites[1].key).not.toBe(staffWrites[0].key); expect(staffWrites[1].version).toBe('"v2"');
    await staffPage.getByRole('button', { name: 'Kiểm tra kết quả gửi', exact: true }).click();
    await expect(staffPage.getByRole('status').filter({ hasText: 'Thao tác ban đầu đã được ghi nhận' })).toContainText('phiên bản 3');
    await expect(staffPage.locator('.su-metadata')).toContainText('Đang xử lý');
    await expect(staffPage.getByLabel('Nội dung công khai cho khách hàng')).toHaveValue('');
    expect(staffWrites).toHaveLength(2);
    expect(staffReceiptReads).toEqual(['/api/v1/support-operations/receipts/ASSIGN/' + staffWrites[0].key, '/api/v1/support-operations/receipts/TRANSITION/' + staffWrites[1].key]);
    await staffPage.unroute('**' + transitionPath);
    await staffPage.goto('/staff/cases?scope=personal&view=mine');
    await staffPage.getByRole('button', { name: 'Synthetic browser support', exact: true }).click();
    await expect(staffPage.locator('.su-conversation')).toContainText('Synthetic investigation started');
    await staffPage.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic information requested'); await staffPage.getByRole('button', { name: 'Yêu cầu bổ sung', exact: true }).click(); await expect(staffPage.locator('.su-metadata')).toContainText('Cần bổ sung');
    await page.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); await expect(page.locator('.su-metadata')).toContainText('Cần bổ sung'); await page.getByLabel('Nội dung phản hồi').fill('Synthetic customer clarification'); await page.getByRole('button', { name: 'Gửi phản hồi', exact: true }).click(); await expect(page.locator('.su-metadata')).toContainText('Đang xử lý');
    await staffPage.getByRole('button', { name: 'Tải lại dữ liệu hỗ trợ', exact: true }).click(); await expect(staffPage.locator('.su-conversation')).toContainText('Synthetic customer clarification'); await staffPage.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic first resolution'); await staffPage.getByRole('button', { name: 'Gửi kết quả giải quyết', exact: true }).click(); await staffPage.getByRole('dialog').getByRole('button', { name: 'Gửi kết quả' }).click(); await expect(staffPage.locator('.su-metadata')).toContainText('Đã giải quyết');
    await page.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); await page.getByLabel('Nội dung đề nghị xem xét lại').fill('Synthetic review request'); await page.getByRole('button', { name: 'Đề nghị xem xét lại', exact: true }).click(); await expect(page.locator('.su-conversation')).toContainText('Synthetic review request'); await expect(page.getByLabel('Nội dung phản hồi')).toHaveCount(0);
    await staffPage.getByRole('button', { name: 'Tải lại dữ liệu hỗ trợ', exact: true }).click(); await staffPage.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic review accepted'); await staffPage.getByRole('button', { name: 'Chấp nhận xem xét lại', exact: true }).click(); await staffPage.getByRole('dialog').getByRole('button', { name: 'Xác nhận mở lại' }).click(); await expect(staffPage.locator('.su-metadata')).toContainText('Đang xử lý');
    await staffPage.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic final resolution'); await staffPage.getByRole('button', { name: 'Gửi kết quả giải quyết', exact: true }).click(); await staffPage.getByRole('dialog').getByRole('button', { name: 'Gửi kết quả' }).click(); await expect(staffPage.locator('.su-metadata')).toContainText('Đã giải quyết');
    await page.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); page.once('dialog', dialog => dialog.accept()); await page.getByRole('button', { name: 'Xác nhận kết quả & Đóng yêu cầu', exact: true }).click(); await expect(page.locator('.su-metadata')).toContainText('Đã đóng'); await expect(page.locator('.su-conversation li')).toHaveCount(10); await page.reload(); await expect(page.locator('.su-metadata')).toContainText('Đã đóng');
    expect(new URL(page.url()).searchParams.get('ticket')).toBe(target);
    const reopened = await ticketDeadlines(page, true);
    expect(reopened[0]).toBe(deadlines[0]);
    expect(reopened).toEqual(await ticketDeadlines(staffPage, true));
    await staffPage.getByRole('button', { name: 'Đăng xuất CSKH', exact: true }).click(); await expect(staffPage.getByRole('heading', { name: 'Đăng nhập CSKH' })).toBeVisible();
  } finally { await staff.close(); }
  // Open the legacy Staff link with the Customer's real cookies while keeping the Personal workspace open.
  const staffEntry = await page.context().newPage();
  const customerAuthRequests: string[] = [];
  staffEntry.on('request', request => {
    const path = new URL(request.url()).pathname;
    if (path.startsWith('/api/v1/customer-auth/')) customerAuthRequests.push(path);
  });
  try {
    await staffEntry.goto('/operations/support');
    await expect(staffEntry).toHaveURL(/\/staff\/login$/);
    await expect(staffEntry.getByRole('heading', { name: 'Đăng nhập CSKH', exact: true })).toBeVisible();
    expect(customerAuthRequests).toHaveLength(0);
  } finally { await staffEntry.close(); }
  await page.getByRole('navigation', { name: 'Điều hướng Personal' }).getByRole('link', { name: 'Tổng quan', exact: true }).click();
});

test('business workspace uses real organization membership without reusing Personal facts', async ({ browser }) => {
  const business = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), businessPage = await business.newPage();
  const first = '10000000-0000-4000-8000-000000000901', second = '10000000-0000-4000-8000-000000000902';
  // Wait for the precise server read triggered by navigation before asserting its rendered result.
  async function navigateToBusinessRead(path: string, navigate: () => Promise<unknown>) {
    const expected = new URL('/api/v1/merchant-organizations/' + first + '/' + path, origin);
    const [response] = await Promise.all([
      businessPage.waitForResponse(response => {
        const url = new URL(response.url());
        return response.request().method() === 'GET' && url.origin === expected.origin && url.pathname === expected.pathname;
      }),
      navigate(),
    ]);
    expect(response.status()).toBe(200);
    expect(await response.finished()).toBeNull();
  }
  const businessStage = (stage: 'IMPORTED_DRAFT' | 'REVIEW' | 'QUOTE_RECEIPT' | 'BOOKING_RECEIPT' | 'LABEL_DOWNLOAD' | 'CONTEXT_RETURN') => writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-stage.json', JSON.stringify({ stage }));
  try {
    await businessPage.goto('/login'); await businessPage.getByLabel('Email đã xác minh').fill('browser-staff@example.invalid'); await businessPage.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await businessPage.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(businessPage.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    await businessPage.getByRole('button', { name: 'ArgoPost Personal', exact: true }).click();
    let personalNoticeReads = 0;
    const observeNoticeScope = (request: import('@playwright/test').Request) => {
      if (new URL(request.url()).pathname === '/api/v1/customer/shipment-notices/capability') personalNoticeReads++;
    };
    businessPage.on('request', observeNoticeScope);
    // This member can read operations. The new organization has no shipments yet.
    await navigateToBusinessRead('operations-reports', () => businessPage.locator('a[href="/merchant/' + first + '/overview"]').click());
    const kpis = businessPage.locator('.bw-kpi strong');
    await expect(kpis).toHaveText(['0', '0', '0 kg', '0']);
    await expect(businessPage.getByRole('heading', { name: 'Chi phí vận chuyển', exact: true })).toBeVisible(); await expect(businessPage.locator('.bw-heading').getByRole('link', { name: 'Tạo vận đơn', exact: true })).toHaveAttribute('href', '/merchant/' + first + '/create');
    businessPage.off('request', observeNoticeScope);
    expect(personalNoticeReads).toBe(0);
    await navigateToBusinessRead('operations-reports', () => businessPage.getByRole('button', { name: '7 ngày', exact: true }).click());
    await expect(kpis).toHaveText(['0', '0', '0 kg', '0']);
    await navigateToBusinessRead('operations-reports', () => businessPage.getByLabel('Thống kê theo').selectOption('WEEK'));
    await expect(businessPage.getByRole('link', { name: 'Mở báo cáo', exact: true })).toHaveAttribute('href', /[?&]interval=WEEK(&|$)/);
    await expect(kpis).toHaveText(['0', '0', '0 kg', '0']);
    await businessPage.getByRole('navigation', { name: 'Điều hướng Business' }).getByRole('link', { name: 'Tạo vận đơn', exact: true }).click();
    for (const kind of ['người gửi', 'người nhận']) {
      await businessPage.getByLabel('Họ tên ' + kind, { exact: true }).fill('Synthetic Business ' + kind);
      await businessPage.getByLabel('Số điện thoại ' + kind, { exact: true }).fill('0901234567');
      await businessPage.getByLabel('Địa chỉ chi tiết (' + kind + ')', { exact: true }).fill('Synthetic Business street');
      await businessPage.getByLabel('Tỉnh / thành phố (' + kind + ')', { exact: true }).fill('Synthetic area');
      await businessPage.getByLabel('Phường / xã / địa phương (' + kind + ')', { exact: true }).fill('Synthetic locality');
    }
    await businessPage.locator('#parcel-description-0').fill('Synthetic Business parcel');
    for (const field of ['Trọng lượng (g)', 'Dài (cm)', 'Rộng (cm)', 'Cao (cm)']) await businessPage.getByLabel(field + ' — kiện 1', { exact: true }).fill(field === 'Trọng lượng (g)' ? '500' : '10');
    await businessPage.locator('#draft-reference').fill('SYNTHETIC-BUSINESS-ONLY');
    let businessWrites = 0;
    await businessPage.route('**/api/v1/merchant-organizations/' + first + '/shipment-preparations', async route => {
      if (route.request().method() !== 'POST') return route.continue();
      businessWrites++; await route.fetch(); await route.abort('failed');
    });
    await businessPage.getByRole('button', { name: 'Lưu bản nháp doanh nghiệp', exact: true }).click();
    await expect(businessPage.getByRole('button', { name: 'Kiểm tra kết quả lưu', exact: true })).toBeVisible();
    await expect(businessPage.getByRole('button', { name: 'Lưu bản nháp doanh nghiệp', exact: true })).toBeDisabled();
    await businessPage.getByRole('button', { name: 'Kiểm tra kết quả lưu', exact: true }).click();
    await expect(businessPage).toHaveURL(/create\?draft=/); expect(businessWrites).toBe(1);
    const draftId = new URL(businessPage.url()).searchParams.get('draft');
    await navigateToBusinessRead('shipment-preparations/' + draftId, () => businessPage.reload());
    await expect(businessPage.locator('#draft-reference')).toHaveValue('SYNTHETIC-BUSINESS-ONLY');
    await businessPage.locator('#draft-instructions').fill('Synthetic revised instructions');
    await businessPage.getByRole('button', { name: 'Lưu bản nháp doanh nghiệp', exact: true }).click();
    await expect(businessPage.getByRole('status')).toContainText('Đã lưu bản nháp doanh nghiệp');
    await businessPage.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-preparation-real.png', fullPage: true, animations: 'disabled' });
    businessPage.once('dialog', dialog => dialog.accept()); await navigateToBusinessRead('shipment-preparations', () => businessPage.getByRole('button', { name: 'Lưu trữ bản nháp', exact: true }).click());
    await expect(businessPage.getByRole('heading', { name: 'Chưa có bản nháp', exact: true })).toBeVisible();
    await expect(businessPage.getByRole('navigation', { name: 'Điều hướng Business' }).getByRole('link', { name: 'Nhập file', exact: true })).toHaveCount(0);
    await businessPage.getByRole('navigation', { name: 'Điều hướng Business' }).getByRole('link', { name: 'Tạo vận đơn', exact: true }).click();
    await businessPage.getByRole('navigation', { name: 'Cách tạo vận đơn' }).getByRole('link', { name: 'Nhập CSV/Excel', exact: true }).click();
    const templateDownload = businessPage.waitForEvent('download'); await businessPage.getByRole('button', { name: 'Tải file mẫu', exact: true }).click(); await businessPage.getByRole('button', { name: /CSV UTF-8/ }).click();
    expect((await templateDownload).suggestedFilename()).toBe('argopost-business-mau.csv');
    const headers = ['source_channel', 'source_order_reference', 'sender_name', 'sender_phone', 'sender_country', 'sender_administrative_area', 'sender_locality', 'sender_address_line', 'recipient_name', 'recipient_phone', 'recipient_country', 'recipient_administrative_area', 'recipient_locality', 'recipient_address_line', 'parcels_json', 'reference', 'instructions'];
    const csvRows = [1, 2, 3].map(n => ['BROWSER_CSV', 'CSV-' + n, n === 2 ? '=Synthetic invalid formula' : 'Synthetic sender', '0901234567', 'VN', 'Synthetic area', 'Synthetic locality', 'Synthetic sender street', 'Synthetic recipient', '0901234567', 'VN', 'Synthetic destination', 'Synthetic locality', 'Synthetic recipient street', JSON.stringify([{ description: n === 3 ? 'Synthetic second imported parcel' : 'Synthetic imported parcel', quantity: 1, weightGrams: 500, lengthMm: 100, widthMm: 100, heightMm: 100, declaredValueVnd: 0 }]), 'SYNTHETIC-IMPORT-' + n, ''].map(v => '"' + v.replaceAll('"', '""') + '"').join(','));
    const csv = headers.join(',') + '\r\n' + csvRows.join('\r\n') + '\r\n';
    await businessPage.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({ name: 'synthetic.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) });
    await expect(businessPage.getByLabel('Điện thoại người gửi — dòng 1', { exact: true })).toHaveValue('0901234567');
    await businessPage.getByRole('button', { name: 'Xuất bảng hiện tại', exact: true }).click();
    const excelDownload = businessPage.waitForEvent('download'); await businessPage.getByRole('button', { name: /Excel .xlsx/ }).click();
    const exportedExcel = await excelDownload; await businessPage.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({ name: 'synthetic.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', buffer: readFileSync((await exportedExcel.path())!) });
    await expect(businessPage.getByLabel('Mã đơn nguồn — dòng 2', { exact: true })).toHaveValue('CSV-2');
    const sortSource = businessPage.getByRole('button', { name: 'Sắp xếp Mã đơn nguồn', exact: true });
    const sourceHeader = businessPage.getByRole('columnheader').filter({ has: sortSource });
    await sortSource.press('Enter');
    await expect(sourceHeader).toHaveAttribute('aria-sort', 'ascending');
    await sortSource.press('Space');
    await expect(sourceHeader).toHaveAttribute('aria-sort', 'descending');
    await expect(businessPage.locator('.ig-grid tbody input[data-ig-field="sourceOrderReference"]').first()).toHaveValue('CSV-3');
    await sortSource.press('Enter');
    await expect(businessPage.locator('.ig-grid th[aria-sort]')).toHaveCount(0);

    let previews = 0, commits = 0;
    await businessPage.route('**/api/v1/merchant-organizations/' + first + '/shipment-imports', async route => { if (route.request().method() !== 'POST') return route.continue(); previews++; const actual = await route.fetch({ maxRetries: 0 }); expect(actual.status()).toBe(201); await route.abort('failed'); });
    await businessPage.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true }).click();
    await expect(businessPage.getByRole('button', { name: 'Kiểm tra kết quả nhập', exact: true })).toBeVisible(); await businessPage.getByRole('button', { name: 'Kiểm tra kết quả nhập', exact: true }).click();
    await expect(businessPage.locator('.bp-import-totals dd')).toHaveText(['3', '2', '1', '0', '0']); expect(previews).toBe(1);
    await businessPage.getByLabel('Chọn dòng 2', { exact: true }).check(); await expect(businessPage.getByRole('button', { name: 'Lưu 0 dòng thành nháp', exact: true })).toBeDisabled();
    await businessPage.getByRole('button', { name: 'Chọn tất cả dòng hợp lệ', exact: true }).click();
    await businessPage.route('**/api/v1/merchant-organizations/' + first + '/shipment-imports/*/commit', async route => { commits++; const actual = await route.fetch({ maxRetries: 0 }); expect(actual.status()).toBe(200); await route.abort('failed'); });
    businessPage.once('dialog', dialog => dialog.accept()); await businessPage.getByRole('button', { name: 'Lưu 2 dòng thành nháp', exact: true }).click();
    await expect(businessPage.getByRole('button', { name: 'Kiểm tra kết quả nhập', exact: true })).toBeVisible(); await businessPage.getByRole('button', { name: 'Kiểm tra kết quả nhập', exact: true }).click();
    await expect(businessPage.locator('.bp-import-totals dd')).toHaveText(['3', '0', '1', '2', '0']); expect(commits).toBe(1);
    const importReadPath = 'shipment-imports/' + new URL(businessPage.url()).searchParams.get('job');
    await navigateToBusinessRead(importReadPath, () => businessPage.reload());
    await expect(businessPage.locator('.bp-import-totals dd')).toHaveText(['3', '0', '1', '2', '0']);
    const facilityScope = businessPage.locator('.ig-facility-scope');
    await expect(facilityScope).toContainText('không thể đổi kho / địa điểm');
    await expect(facilityScope.getByRole('button', { name: 'Chọn kho / địa điểm', exact: true })).toBeDisabled();
    await expect(facilityScope.getByRole('button', { name: 'Dùng địa điểm mặc định', exact: true })).toBeDisabled();
    await expect(businessPage.getByRole('button', { name: 'Mở file', exact: true })).toBeEnabled();
    const originalViewport = businessPage.viewportSize(), importViews = [];
    try {
      for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
        await businessPage.setViewportSize(viewport);
        const headerMetrics = await businessPage.locator('.ig-grid thead th').evaluateAll(nodes => nodes.filter(node => node.textContent?.trim()).map(node => {
          const style = getComputedStyle(node), luminance = (text: string) => {
            if (!/^rgb\(\d+, \d+, \d+\)$/.test(text)) throw new Error('IMPORT_HEADER_OPAQUE_RGB_REQUIRED');
            const rgb = text.match(/\d+/g)!.map(Number).map(n => { const value = n / 255; return value <= .04045 ? value / 12.92 : ((value + .055) / 1.055) ** 2.4; });
            return rgb[0] * .2126 + rgb[1] * .7152 + rgb[2] * .0722;
          };
          const a = luminance(style.color), b = luminance(style.backgroundColor);
          return { fontPx: parseFloat(style.fontSize), contrast: (Math.max(a, b) + .05) / (Math.min(a, b) + .05) };
        }));
        expect(headerMetrics.length).toBeGreaterThan(0);
        expect(Math.min(...headerMetrics.map(value => value.fontPx))).toBeGreaterThanOrEqual(12);
        expect(Math.min(...headerMetrics.map(value => value.contrast))).toBeGreaterThanOrEqual(4.5);

        const overflow = await businessPage.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1);
        expect(overflow).toBe(false);
        importViews.push({
          viewport,
          overflow,
          headerMinFontPx: Math.min(...headerMetrics.map(value => value.fontPx)),
          headerMinContrast: Math.min(...headerMetrics.map(value => value.contrast)),
        });
      }
      writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-import-locked-ux.json', JSON.stringify(importViews));
    } finally { if (originalViewport) await businessPage.setViewportSize(originalViewport); }
    const importUrl = businessPage.url(), importedLinks = businessPage.getByRole('link', { name: 'Mở nháp', exact: true });
    await expect(importedLinks).toHaveCount(2);
    const firstDraftHref = await importedLinks.nth(0).getAttribute('href'), secondDraftHref = await importedLinks.nth(1).getAttribute('href');
    const importJob = new URL(importUrl).searchParams.get('job');
    expect(importJob).toMatch(/^[a-f0-9-]{36}$/);
    for (const href of [firstDraftHref, secondDraftHref]) {
      const draft = new URL(href!, origin).searchParams.get('draft');
      expect(draft).toMatch(/^[a-f0-9-]{36}$/);
      expect(href).toBe('/merchant/' + first + '/create?draft=' + draft + '&job=' + importJob);
    }
    expect(firstDraftHref).not.toBe(secondDraftHref);
    await businessPage.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-import-real.png', fullPage: true, animations: 'disabled' });
    const draftReadPath = (href: string) => 'shipment-preparations/' + new URL(href, origin).searchParams.get('draft');
    await navigateToBusinessRead(draftReadPath(firstDraftHref!), () => importedLinks.nth(0).click());
    await expect(businessPage.locator('#draft-reference')).toHaveValue('SYNTHETIC-IMPORT-1');
    await businessPage.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await expect(businessPage.getByRole('heading', { name: 'Xác nhận thông tin doanh nghiệp', exact: true })).toBeVisible(); await expect(businessPage.getByLabel('Kiện hàng đã lưu')).toContainText('Synthetic imported parcel');
    businessStage('REVIEW'); let quoteWrites = 0, bookingWrites = 0;
    await businessPage.route('**/api/v1/merchant-organizations/' + first + '/shipment-preparations/*/quotes', async route => { quoteWrites++; const actual = await route.fetch({ maxRetries: 0 }); expect(actual.status()).toBe(201); await route.abort('failed'); });
    await businessPage.getByRole('checkbox', { name: /Tôi xác nhận chỉ khai hàng thông thường/ }).check(); await businessPage.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await businessPage.getByRole('button', { name: 'Kiểm tra kết quả báo giá', exact: true }).click(); await expect(businessPage.locator('.pb-total')).toContainText('25.000'); expect(quoteWrites).toBe(1);
    await businessPage.route('**/api/v1/merchant-organizations/' + first + '/shipment-preparations/*/bookings', async route => { bookingWrites++; const actual = await route.fetch({ maxRetries: 0 }); expect(actual.status()).toBe(201); await route.abort('failed'); });
    await businessPage.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await businessPage.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click(); await expect(businessPage.getByRole('button', { name: '← Chỉnh sửa thông tin', exact: true })).toBeDisabled(); await businessPage.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true }).click(); await expect(businessPage.getByRole('heading', { name: 'Chi tiết vận đơn doanh nghiệp', exact: true })).toBeVisible(); await expect(businessPage.locator('.pb-unpaid')).toHaveText('UNPAID'); expect(bookingWrites).toBe(1);
    businessStage('LABEL_DOWNLOAD'); const labels = businessPage.waitForEvent('download'); await businessPage.getByRole('button', { name: 'Tải nhãn tất cả kiện', exact: true }).click(); const label = await labels; expect(readFileSync((await label.path())!).subarray(0, 5).toString()).toBe('%PDF-');
    await label.saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/bulk-row-1.pdf');
    await businessPage.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-booking-real.png', fullPage: true, animations: 'disabled' });
    const sourceDetails = businessPage.locator('details.om-source-details'), sourceToggle = sourceDetails.locator('summary');
    await expect(sourceDetails).not.toHaveAttribute('open', '');
    const sourceCodes = sourceDetails.locator('code'); expect(await sourceCodes.count()).toBeGreaterThan(0);
    for (const code of await sourceCodes.all()) await expect(code).toBeHidden();
    await sourceToggle.focus(); await businessPage.keyboard.press('Enter'); await expect(sourceDetails).toHaveAttribute('open', '');
    for (const code of await sourceCodes.all()) await expect(code).toBeVisible();
    await sourceToggle.focus(); await businessPage.keyboard.press('Space'); await expect(sourceDetails).not.toHaveAttribute('open', '');
    await captureShipmentDetailViewports(businessPage, 'business-source-overview-real');
    await businessPage.getByRole('tab', { name: 'Chứng từ', exact: true }).click();
    await expect(businessPage.getByText('Nhãn không thay thế biên nhận Carrier, chứng từ thanh toán hoặc POD và không xác nhận đã bàn giao hay thu tiền.', { exact: true })).toBeVisible();
    await captureShipmentDetailViewports(businessPage, 'business-shipment-documents-real');
    await businessPage.getByRole('tab', { name: 'Tổng quan', exact: true }).click();
    const businessCode = await businessPage.locator('.pb-code').innerText();
    businessSupportShipmentPath = new URL(businessPage.url()).pathname;
    expect(businessSupportShipmentPath).toMatch(/^\/merchant\/[0-9a-f-]{36}\/shipments\/[0-9a-f-]{36}$/);
    await businessPage.getByRole('navigation', { name: 'Điều hướng Business' }).getByRole('link', { name: 'Đơn cần xử lý', exact: true }).click();
    await expect(businessPage.getByRole('heading', { name: 'Đơn cần xử lý', exact: true })).toBeVisible(); await businessPage.getByRole('button', { name: 'Chưa phân công', exact: true }).click(); await expect(businessPage.locator('.oa-table-scroll')).toContainText(businessCode);
    await businessPage.getByRole('link', { name: 'Xem & phân công', exact: true }).click(); await businessPage.getByRole('link', { name: 'Quay lại đơn cần xử lý', exact: true }).click(); await expect(businessPage.getByRole('button', { name: 'Chưa phân công', exact: true })).toHaveAttribute('aria-current', 'page'); await expect(businessPage.locator('.oa-table-scroll')).toContainText(businessCode); await businessPage.getByRole('link', { name: 'Xem & phân công', exact: true }).click();
    await expect(businessPage.getByRole('tab')).toHaveCount(8); await businessPage.getByRole('button', { name: 'Phân công / chuyển trách nhiệm', exact: true }).click();
    const candidates = businessPage.getByRole('combobox', { name: 'Thành viên có quyền tại kho', exact: true }); await expect(candidates.locator('option')).toHaveCount(2); const target = await candidates.locator('option').nth(1).getAttribute('value'); expect(target).toMatch(/^[a-f0-9-]{36}$/); await candidates.selectOption(target!);
    let assignmentWrites = 0; await businessPage.route('**/api/v1/merchant-organizations/' + first + '/shipments/*/assignment', async route => { if (route.request().method() !== 'PUT') return route.continue(); assignmentWrites++; const response = await route.fetch({ maxRetries: 0 }); expect(response.status()).toBe(200); await route.abort('failed'); });
    await businessPage.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click(); await businessPage.getByRole('button', { name: 'Kiểm tra kết quả phân công', exact: true }).click(); await expect(businessPage.getByRole('status')).toContainText('Đã xác nhận kết quả'); expect(assignmentWrites).toBe(1);
    await businessPage.getByRole('tab', { name: 'Lịch sử', exact: true }).click(); await expect(businessPage.locator('.om-history')).toContainText(['Xác nhận Booking', 'Phân công']);
    const trackingPanel = await openStationTracking(businessPage, businessSupportShipmentPath.split('/').at(-1)!, first);
    await expect(trackingPanel).toContainText('Chưa có sự kiện Carrier');
    await businessPage.getByRole('link', { name: 'Quay lại đơn cần xử lý', exact: true }).click(); await expect(businessPage.locator('.oa-count')).toHaveText('0 vận đơn phù hợp'); await businessPage.getByRole('navigation', { name: 'Điều hướng Business' }).getByRole('link', { name: 'Quản lý vận đơn', exact: true }).click(); await expect(businessPage.locator('.om-table')).toContainText(businessCode); await businessPage.locator('input[name=search]').fill(businessCode); await businessPage.getByRole('button', { name: 'Áp dụng bộ lọc', exact: true }).click(); await expect(businessPage.locator('.om-table tbody tr')).toHaveCount(1);
    await businessPage.getByLabel('Chọn tất cả vận đơn trên trang', { exact: true }).check(); const bundleEvent = businessPage.waitForEvent('download'); await businessPage.getByRole('button', { name: 'Tải nhãn đã chọn (.zip)', exact: true }).click(); const bundle = await bundleEvent; expect(readFileSync((await bundle.path())!).subarray(0, 2).toString()).toBe('PK');
    const exportEvent = businessPage.waitForEvent('download'); await businessPage.getByRole('button', { name: 'Xuất CSV', exact: true }).click(); const exported = readFileSync((await (await exportEvent).path())!, 'utf8'); expect(exported).toContain(businessCode); expect(exported).toContain('LOCAL/TEST SIMULATION'); expect(exported).not.toContain('Synthetic recipient street');
    await businessPage.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-management-real.png', fullPage: true, animations: 'disabled' }); await businessPage.getByRole('link', { name: 'Xem chi tiết', exact: true }).click(); await expect(businessPage.getByLabel('Kiện hàng đã lưu')).toBeVisible(); await businessPage.getByRole('link', { name: 'Danh sách vận đơn', exact: true }).click(); await expect(businessPage.locator('input[name=search]')).toHaveValue(businessCode);
    await businessPage.getByRole('navigation', { name: 'Điều hướng Business' }).getByRole('link', { name: 'Báo cáo vận hành Merchant', exact: true }).click();
    await expect(businessPage.getByRole('heading', { name: 'Báo cáo vận hành Merchant', exact: true })).toBeVisible(); await expect(businessPage.locator('.mr-kpis > *').first()).toContainText('Vận đơn trong kỳ1'); await expect(businessPage.locator('.mr-kpis')).toContainText('25.000');
    await businessPage.getByLabel('Nhóm thời gian', { exact: true }).selectOption('WEEK'); await expect(businessPage.locator('.mr-bars').first()).toBeVisible();
    await businessPage.getByRole('button', { name: 'Hoạt động nội bộ', exact: true }).click(); await expect(businessPage.locator('.mr-internal-states > div')).toContainText(['Đang nháp1', 'Đã Booking1', 'Đã lưu trữ1']);
    await businessPage.getByRole('button', { name: 'Sản lượng', exact: true }).click(); const reportExportEvent = businessPage.waitForEvent('download'); await businessPage.getByRole('button', { name: 'Xuất CSV', exact: true }).click(); const reportExport = readFileSync((await (await reportExportEvent).path())!, 'utf8'); expect(reportExport).toContain('25000'); expect(reportExport).toContain('LOCAL/TEST SIMULATION'); expect(reportExport).not.toContain('Synthetic recipient');
    await businessPage.getByRole('button', { name: 'Lịch sử xuất', exact: true }).click(); await expect(businessPage.getByRole('link', { name: 'Mở lại bộ lọc', exact: true })).toHaveCount(1); await businessPage.getByRole('link', { name: 'Mở lại bộ lọc', exact: true }).click(); await expect(businessPage.getByLabel('Nhóm thời gian')).toHaveValue('WEEK');
    await businessPage.getByRole('navigation', { name: 'Điều hướng Business' }).getByRole('link', { name: 'Cước, COD & Đối soát', exact: true }).click(); await expect(businessPage.locator('.mr-table-scroll tbody tr')).toHaveCount(1); await expect(businessPage.locator('.mr-table-scroll')).toContainText(businessCode); await expect(businessPage.locator('.mr-table-scroll')).toContainText('UNPAID');
    await businessPage.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-finance-real.png', fullPage: true, animations: 'disabled' });
    await businessPage.locator('.mr-table-scroll tbody a').first().click(); await expect(businessPage.locator('.pb-code')).toHaveText(businessCode); await businessPage.getByRole('link', { name: 'Quay lại cước & đối soát', exact: true }).click(); await expect(businessPage.getByRole('heading', { name: 'Cước, COD & Đối soát', exact: true })).toBeVisible();
    await businessPage.getByRole('button', { name: 'COD & Đối soát', exact: true }).click(); await expect(businessPage.locator('.mr-dependencies')).toContainText('Báo cáo này chỉ tổng hợp cước vận chuyển tại thời điểm đặt đơn.');
    // Keep the original first-row assignment/report/privacy checks above intact.
    // Complete the second imported Draft through actual UI writes and receipt recovery.
    await navigateToBusinessRead(importReadPath, () => businessPage.goto(importUrl));
    await expect(businessPage.locator('.bp-import-totals dd')).toHaveText(['3', '0', '1', '2', '0']);
    await navigateToBusinessRead(draftReadPath(secondDraftHref!), () => businessPage.locator('a[href="' + secondDraftHref + '"]').click());
    await expect(businessPage.locator('#draft-reference')).toHaveValue('SYNTHETIC-IMPORT-3');
    await businessPage.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await expect(businessPage.getByLabel('Kiện hàng đã lưu')).toContainText('Synthetic second imported parcel');
    businessStage('QUOTE_RECEIPT');
    await businessPage.getByRole('checkbox', { name: /Tôi xác nhận chỉ khai hàng thông thường/ }).check(); await businessPage.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
    await businessPage.getByRole('button', { name: 'Kiểm tra kết quả báo giá', exact: true }).click(); await expect(businessPage.locator('.pb-total')).toContainText('25.000'); expect(quoteWrites).toBe(2);
    await businessPage.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await businessPage.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click(); await expect(businessPage.getByRole('button', { name: '← Chỉnh sửa thông tin', exact: true })).toBeDisabled();
    businessStage('BOOKING_RECEIPT');
    const secondRead = businessPage.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname.startsWith('/api/v1/merchant-organizations/' + first + '/shipments/'));
    await businessPage.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true }).click(); const secondResponse = await secondRead; expect(secondResponse.status()).toBe(200);
    await expect(businessPage.getByRole('heading', { name: 'Chi tiết vận đơn doanh nghiệp', exact: true })).toBeVisible(); await expect(businessPage.locator('.pb-unpaid')).toHaveText('UNPAID'); expect(bookingWrites).toBe(2);
    const secondCode = await businessPage.locator('.pb-code').innerText(); expect(secondCode).not.toBe(businessCode);
    businessStage('LABEL_DOWNLOAD');
    const secondLabels = businessPage.waitForEvent('download'); await businessPage.getByRole('button', { name: 'Tải nhãn tất cả kiện', exact: true }).click(); const secondLabel = await secondLabels;
    expect(readFileSync((await secondLabel.path())!).subarray(0, 5).toString()).toBe('%PDF-'); await secondLabel.saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/bulk-row-3.pdf');
    const authorization = (await secondResponse.request().allHeaders()).authorization;
    expect(Boolean(authorization?.startsWith('Bearer '))).toBe(true);
    businessStage('CONTEXT_RETURN');
    const wrongOrganization = await businessPage.request.get(secondResponse.url().replace('/' + first + '/', '/' + second + '/'), { headers: { Authorization: authorization, Origin: origin } });
    expect(wrongOrganization.status()).toBe(404);
    const shipmentPath = 'shipments/' + new URL(secondResponse.url()).pathname.split('/').pop();
    await navigateToBusinessRead(shipmentPath, () => businessPage.reload());
    await expect(businessPage.locator('.pb-code')).toHaveText(secondCode); await expect(businessPage.locator('.pb-unpaid')).toHaveText('UNPAID');
    expect([previews, commits, quoteWrites, bookingWrites]).toEqual([1, 1, 2, 2]);
    businessStage('CONTEXT_RETURN'); await businessPage.getByRole('button', { name: 'Synthetic organization', exact: true }).click(); await businessPage.locator('a[href="/merchant/' + second + '/overview"]').click(); await expect(businessPage).toHaveURL(new RegExp(second + '/overview$'));
    await expect(kpis).toHaveText(['—', '—', '—', '—']);
    await expect(businessPage.getByRole('link', { name: 'Tạo vận đơn', exact: true })).toHaveCount(0);
    await expect(businessPage.getByRole('link', { name: 'Mở báo cáo', exact: true })).toHaveCount(0);
    await expect(businessPage.getByRole('heading', { name: 'Chi phí vận chuyển', exact: true })).toHaveCount(0); await expect(businessPage.getByRole('heading', { name: 'Hoạt động nhân viên', exact: true })).toHaveCount(0);
    await businessPage.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-real-limited-context.png', fullPage: true, animations: 'disabled' });
    await businessPage.getByRole('button', { name: 'Synthetic organization', exact: true }).click(); await businessPage.getByRole('link', { name: /ArgoPost Personal/ }).click(); await expect(businessPage.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    await businessPage.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(businessPage.getByLabel('Email đã xác minh')).toBeVisible();
  } finally { await business.close(); }
});
test('organization support uses committed ticket conversation reports and notices on real HTTPS', async ({ browser }) => {
  // Two independent authenticated principals and the complete review/notice lifecycle.
  // Keep bounded, with every server outcome still asserted; this is not a latency benchmark.
  test.setTimeout(45000);
  const stage = (value: string) => writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/organization-support-stage.json', JSON.stringify({ stage: value }));
  stage('SETUP');
  const organization = '10000000-0000-4000-8000-000000000901', root = '/merchant/' + organization;
  const merchant = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), carrier = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });
  const merchantPage = await merchant.newPage(), carrierPage = await carrier.newPage();
  const observations: { operation: string; status: number; itemCount?: number; containsActor?: boolean; fields?: string[]; code?: string }[] = [];
  merchantPage.on('response', response => { const path = new URL(response.url()).pathname; if (!path.includes('/support-')) return;
    const item = { operation: path.replace(/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}/g, '{id}'), status: response.status() }; observations.push(item);
    if (path.endsWith('/assignment-candidates')) void response.json().then((v: unknown) => { if (v && typeof v === 'object') { const value = v as { items?: { accountId?: string }[]; code?: string }; Object.assign(item, { itemCount: value.items?.length, containsActor: value.items?.some(m => m.accountId === '10000000-0000-4000-8000-000000000002'), fields: Object.keys(value), ...(typeof value.code === 'string' && /^[A-Z_]+$/.test(value.code) ? { code: value.code } : {}) }); } writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/organization-support-http.json', JSON.stringify(observations)); }).catch(() => { writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/organization-support-http.json', JSON.stringify(observations)); });
    writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/organization-support-http.json', JSON.stringify(observations));
  });
  try {
    stage('LOGIN_MERCHANT'); await merchantPage.goto('/login'); await merchantPage.getByLabel('Email đã xác minh').fill('browser-staff@example.invalid'); await merchantPage.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await merchantPage.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(merchantPage.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    stage('LOGIN_STAFF'); await carrierPage.goto('/staff/login'); await carrierPage.getByLabel('Email nhân viên').fill('dedicated-staff@example.invalid'); await carrierPage.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await carrierPage.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(carrierPage.getByRole('heading', { name: 'Hỗ trợ doanh nghiệp', exact: true })).toBeVisible();
    stage('PREFERENCES'); await merchantPage.goto(root + '/support?view=tickets'); stage('PREFERENCES_NAVIGATED'); await merchantPage.getByRole('button', { name: 'Thông báo của tôi', exact: true }).click(); await merchantPage.getByLabel('Nhận thông báo Ticket trong ứng dụng', { exact: true }).check(); stage('PREFERENCES_CHECKED');
    stage('CREATE_LIST'); await merchantPage.getByRole('button', { name: 'Danh sách Ticket', exact: true }).click(); stage('CREATE_BUTTON'); await merchantPage.getByRole('button', { name: 'Tạo Ticket', exact: true }).click(); stage('CREATE_FIELDS'); await merchantPage.getByLabel('Tiêu đề', { exact: true }).fill('Synthetic organization investigation'); await merchantPage.getByLabel('Nội dung', { exact: true }).fill('Synthetic organization question');
    let writes = 0; const create = '**/api/v1/merchant-organizations/' + organization + '/support-tickets';
    await merchantPage.route(create, async route => { if (route.request().method() !== 'POST') return route.continue(); writes++; const response = await route.fetch({ maxRetries: 0 }); expect(response.status()).toBe(201); await route.abort('failed'); });
    stage('CREATE_SUBMIT'); await merchantPage.getByRole('button', { name: 'Gửi yêu cầu', exact: true }).click(); await expect(merchantPage.getByRole('alert')).toContainText('Kết quả chưa xác định'); stage('CREATE_RECEIPT'); await merchantPage.getByRole('button', { name: 'Kiểm tra biên nhận', exact: true }).click(); await expect(merchantPage.getByRole('heading', { name: 'Chi tiết Ticket', exact: true })).toBeVisible(); expect(writes).toBe(1); await merchantPage.unroute(create);
    const deadlines = await ticketDeadlines(merchantPage);
    const ticketId = new URL(merchantPage.url()).searchParams.get('ticket');
    expect(ticketId).toMatch(/^[0-9a-f-]{36}$/);
    stage('INTERNAL_ASSIGN'); await merchantPage.getByText('Phân công phối hợp nội bộ', { exact: true }).click(); stage('INTERNAL_CANDIDATES'); await expect(merchantPage.getByLabel('Người phối hợp', { exact: true }).locator('option[value="10000000-0000-4000-8000-000000000002"]')).toBeAttached({ timeout: 5000 }); await merchantPage.getByLabel('Người phối hợp', { exact: true }).selectOption('10000000-0000-4000-8000-000000000002'); stage('INTERNAL_SAVE'); await merchantPage.getByRole('button', { name: 'Lưu phân công', exact: true }).click();
    stage('CARRIER_ASSIGN'); await carrierPage.goto('/staff/cases?organization=' + organization); await carrierPage.getByRole('button', { name: 'Nhận xử lý doanh nghiệp', exact: true }).click(); await carrierPage.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click(); await expect(carrierPage.locator('.os-conversation')).toContainText('Synthetic organization question');
    async function staffCommand(message: string, label: string) { await carrierPage.getByLabel('Nội dung công khai cho doanh nghiệp', { exact: true }).fill(message); await carrierPage.getByRole('button', { name: label, exact: true }).click(); if (['Gửi kết quả giải quyết', 'Chấp nhận xem xét lại'].includes(label)) await carrierPage.getByRole('dialog').getByRole('button', { name: label === 'Chấp nhận xem xét lại' ? 'Xác nhận mở lại' : 'Gửi kết quả' }).click(); await expect(carrierPage.locator('.os-conversation')).toContainText(message); }
    expect(await ticketDeadlines(carrierPage)).toEqual(deadlines);
    stage('CARRIER_INFORMATION'); await staffCommand('Synthetic organization start', 'Bắt đầu xử lý'); await staffCommand('Synthetic organization clarification request', 'Yêu cầu bổ sung');
    await merchantPage.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); await expect(merchantPage.locator('.os-context-facts')).toContainText('Cần bổ sung'); await merchantPage.getByLabel('Nội dung phản hồi', { exact: true }).fill('Synthetic merchant clarification'); await merchantPage.getByRole('button', { name: 'Gửi phản hồi', exact: true }).click(); await expect(merchantPage.locator('.os-conversation')).toContainText('Synthetic merchant clarification');
    await carrierPage.getByRole('button', { name: 'Cập nhật hồ sơ doanh nghiệp', exact: true }).click(); await expect(carrierPage.locator('.os-conversation')).toContainText('Synthetic merchant clarification'); await staffCommand('Synthetic organization resolution', 'Gửi kết quả giải quyết');
    await merchantPage.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); await merchantPage.getByLabel('Nội dung phản hồi', { exact: true }).fill('Synthetic organization review request'); await merchantPage.getByRole('button', { name: 'Yêu cầu xem xét lại', exact: true }).click(); await expect(merchantPage.locator('.os-conversation')).toContainText('Synthetic organization review request');
    await carrierPage.getByRole('button', { name: 'Cập nhật hồ sơ doanh nghiệp', exact: true }).click(); await expect(carrierPage.locator('.os-conversation')).toContainText('Synthetic organization review request'); await staffCommand('Synthetic review accepted', 'Chấp nhận xem xét lại'); await staffCommand('Synthetic final organization resolution', 'Gửi kết quả giải quyết');
    await merchantPage.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); await expect(merchantPage.locator('.os-conversation')).toContainText('Synthetic final organization resolution'); merchantPage.once('dialog', d => d.accept()); await merchantPage.getByRole('button', { name: 'Xác nhận kết quả và đóng', exact: true }).click(); await expect(merchantPage.locator('.os-context-facts')).toContainText('Đã đóng');
    await merchantPage.reload(); await expect(merchantPage.locator('.os-context-facts')).toContainText('Đã đóng'); await merchantPage.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/organization-support-real.png', fullPage: true, animations: 'disabled' });
    expect(new URL(merchantPage.url()).searchParams.get('ticket')).toBe(ticketId);
    const reopened = await ticketDeadlines(merchantPage, true);
    expect(reopened[0]).toBe(deadlines[0]);
    expect(reopened).toEqual(await ticketDeadlines(carrierPage, true));
    await merchantPage.getByRole('button', { name: 'Danh sách Ticket', exact: true }).click(); await merchantPage.getByRole('button', { name: 'Báo cáo hỗ trợ', exact: true }).click(); await expect(merchantPage.locator('.os-report-metrics')).toContainText('1 mẫu');
    await merchantPage.getByRole('button', { name: 'Thông báo của tôi', exact: true }).click(); await expect(merchantPage.locator('.os-notices')).toContainText('Có kết quả giải quyết'); await merchantPage.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true }).first().click(); await expect(merchantPage.locator('.os-notices')).toContainText('Đã đọc');
    // Closing a BrowserContext does not revoke its authenticated server session.
    // Exercise the real logout for both test actors before the DB session gate.
    await merchantPage.goto('/personal'); await merchantPage.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(merchantPage.getByRole('heading', { name: 'Đăng nhập bằng mật khẩu', exact: true })).toBeVisible();
    await carrierPage.getByRole('button', { name: 'Đăng xuất CSKH', exact: true }).click(); await expect(carrierPage.getByRole('heading', { name: 'Đăng nhập CSKH', exact: true })).toBeVisible();
  } finally { await merchant.close(); await carrier.close(); }
});
test('organization contacts and internal work persist through real scoped APIs without Carrier writes', async ({ browser }) => {
  const business = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), target = await business.newPage(), org = '10000000-0000-4000-8000-000000000901';
  const stage = (value: string) => writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/organization-action-stage.json', JSON.stringify({ stage: value }));
  try {
    await target.goto('/login'); await target.getByLabel('Email đã xác minh').fill('browser-staff@example.invalid'); await target.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await target.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(target.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    stage('CONTACT_ROUTE');
    await target.goto('/merchant/' + org + '/contacts'); await target.getByRole('button', { name: 'Thêm liên hệ', exact: true }).click(); await target.locator('#recipient-name').fill('Synthetic Organization Recipient'); await target.locator('#recipient-phone').fill('0901234567'); await target.locator('#recipient-addressLine').fill('Synthetic Organization Street'); await target.locator('#recipient-administrativeArea').fill('Synthetic Area'); await target.locator('#recipient-locality').fill('Synthetic Locality'); await target.getByRole('button', { name: 'Lưu liên hệ', exact: true }).click(); await expect(target.locator('.oc-list')).toContainText('Synthetic Organization Recipient');
    stage('CONTACT_DEFAULT');
    const defaultRead = target.waitForResponse(r => new URL(r.url()).pathname.endsWith('/contact-defaults') && r.request().method() === 'GET'); const defaultWrite = target.waitForResponse(r => new URL(r.url()).pathname.endsWith('/contact-defaults') && r.request().method() === 'PUT'); target.once('dialog', d => d.accept()); await target.getByRole('button', { name: 'Đặt mặc định', exact: true }).click(); expect((await defaultRead).status()).toBe(200); const savedDefault = await defaultWrite; expect(savedDefault.status()).toBe(200); const binding = await savedDefault.json(); expect(binding.kind).toBe('RECIPIENT'); expect(binding.version).toBe(1); expect(binding.contactId).toMatch(/^[0-9a-f-]{36}$/); await expect(target.getByRole('button', { name: 'Đặt mặc định', exact: true })).toBeEnabled();
    stage('DEFAULT_COPY');
    await target.goto('/merchant/' + org + '/create'); const recipient = target.locator('.se-contact').filter({ has: target.getByRole('heading', { name: 'Người nhận', exact: true }) }); await recipient.getByRole('button', { name: 'Dùng địa chỉ mặc định', exact: true }).click(); await expect(target.locator('#recipient-name')).toHaveValue('Synthetic Organization Recipient'); await expect(target.locator('#recipient-phone')).toHaveValue('+84901234567');
    stage('LIFECYCLE');
    await target.getByRole('navigation', { name: 'Điều hướng Business', exact: true }).getByRole('button', { name: 'Quản lý', exact: true }).click();
    await target.getByRole('navigation', { name: 'Điều hướng Business', exact: true }).getByRole('link', { name: 'Sổ địa chỉ & Người nhận', exact: true }).click(); target.once('dialog', d => d.accept()); await target.getByRole('button', { name: 'Lưu trữ', exact: true }).click(); await expect(target.locator('.oc-empty')).toBeVisible(); await target.getByRole('combobox', { name: 'Trạng thái', exact: true }).selectOption('ARCHIVED'); target.once('dialog', d => d.accept()); await target.getByRole('button', { name: 'Khôi phục', exact: true }).click(); await expect(target.locator('.oc-empty')).toBeVisible(); await target.getByRole('combobox', { name: 'Trạng thái', exact: true }).selectOption('ACTIVE'); await expect(target.locator('.oc-list')).toContainText('Synthetic Organization Recipient');
    stage('IMPORT');
    await target.getByRole('button', { name: 'Nhập CSV / Excel', exact: true }).click(); const csv = 'kind,label,reference,group,contact_name,contact_phone,country,administrative_area,locality,address_line\r\nRECIPIENT,,BROWSER-CONTACT-IMPORT,,Synthetic Imported Recipient,0901234567,VN,Synthetic Area,Synthetic Locality,Synthetic Import Street\r\n'; await target.locator('.oc-import input[type=file]').setInputFiles({ name: 'synthetic-contacts.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) }); await expect(target.locator('.oc-import [role=status]')).toContainText('1 dòng hợp lệ'); await target.getByRole('checkbox', { name: 'Chọn dòng 1', exact: true }).check(); target.once('dialog', d => d.accept()); await target.getByRole('button', { name: 'Lưu 1 dòng đã chọn', exact: true }).click(); await expect(target.locator('.oc-import [role=status]')).toContainText('1 liên hệ đã lưu');
    stage('TASK_CREATE');
    // Placeholder plus the two actually booked import rows; assignee authority is unchanged.
    await target.goto('/merchant/' + org + '/shipments?category=ACTION'); await target.getByRole('button', { name: 'Công việc nội bộ', exact: true }).click(); await target.getByRole('button', { name: 'Tạo công việc mới', exact: true }).click(); await target.getByRole('combobox', { name: 'Nguồn công việc', exact: true }).selectOption('SHIPMENT'); const source = target.getByRole('combobox', { name: 'Đơn liên quan', exact: true }); await expect(source.locator('option')).toHaveCount(3); await source.selectOption({ index: 1 }); await target.getByLabel('Tiêu đề', { exact: true }).fill('Synthetic Browser Internal Review'); await target.getByLabel('Nội dung cần xử lý', { exact: true }).fill('Check synthetic handover readiness'); await target.getByRole('button', { name: 'Tạo công việc', exact: true }).click(); await expect(target.locator('.ot-detail h2')).toHaveText('Synthetic Browser Internal Review');
    stage('ASSIGNMENT');
    await target.getByRole('combobox', { name: 'Thao tác', exact: true }).selectOption('ASSIGNMENT'); const assignees = target.getByRole('combobox', { name: 'Người phụ trách', exact: true }); await expect(assignees.locator('option')).toHaveCount(2); await assignees.selectOption('10000000-0000-4000-8000-000000000002'); await target.getByLabel('Nội dung / Lý do', { exact: true }).fill('Synthetic self-assignment with explicit rights'); await target.getByRole('button', { name: 'Phân công', exact: true }).click();
    stage('TRANSITIONS');
    for (const [operation, button, state] of [['START', 'Bắt đầu xử lý', 'Đang xử lý'], ['REQUEST_REVIEW', 'Gửi quản lý duyệt', 'Chờ quản lý duyệt'], ['COMPLETE', 'Duyệt hoàn tất', 'Đã hoàn tất nội bộ']]) { await target.getByRole('combobox', { name: 'Thao tác', exact: true }).selectOption(operation); await target.getByLabel('Nội dung / Lý do', { exact: true }).fill('Synthetic internal workflow response'); await target.getByRole('button', { name: button, exact: true }).click(); await expect(target.locator('.ot-detail .ot-status')).toHaveText(state); }
    stage('NOTICES');
    await expect(target.locator('.ot-history li')).toHaveCount(5); await target.getByRole('button', { name: 'Thông báo của tôi', exact: true }).click(); await expect(target.locator('.ot-notices')).toContainText('Bạn được phân công công việc'); await target.locator('.ot-notices>button').first().click(); await expect(target.locator('.ot-detail .ot-status')).toHaveText('Đã hoàn tất nội bộ'); await target.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/organization-action-real.png', fullPage: true, animations: 'disabled' });
    await target.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(target.getByLabel('Email đã xác minh')).toBeVisible();
  } catch (error) { writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/organization-action-page-private.json', JSON.stringify({ path: new URL(target.url()).pathname, headings: await target.locator('h1,h2').allTextContents(), alerts: await target.getByRole('alert').allTextContents() })); throw error; } finally { await business.close(); }
});

async function checkUnsavedParcelCorrection(page: Page, handover: boolean) {
  const result = page.getByLabel('Kết quả kiện 1', { exact: true });
  const confirm = page.getByRole('button', {
    name: handover ? 'Xác nhận sẵn sàng bàn giao' : 'Xác nhận đã đóng gói', exact: true,
  });
  const saved = handover ? 'PRESENT' : 'OK';
  await expect(confirm).toBeEnabled();
  await expect(result).toHaveValue(saved);
  const writes: string[] = [];
  const observe = (request: import('@playwright/test').Request) => {
    if (request.method() !== 'GET' && /\/(shipment-preparation-work|handover-preparations)\//.test(new URL(request.url()).pathname)) {
      writes.push(request.method());
    }
  };
  page.on('request', observe);
  try {
    await result.selectOption(handover ? 'MISSING' : 'VERIFY');
    await expect(confirm).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Lưu kiểm tra kiện 2', exact: true })).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Làm mới công việc', exact: true })).toBeDisabled();
    await page.getByRole('button', { name: 'Bỏ thay đổi kiện 1', exact: true }).press('Enter');
    await expect(result).toBeFocused();
    await expect(result).toHaveValue(saved);
    await expect(confirm).toBeEnabled();
    expect(writes).toHaveLength(0);
  } finally {
    page.off('request', observe);
  }
}

test('merchant facilities persist real site-bound parcel preparation and internal handover without Carrier acceptance', async ({ browser }) => {
  const business = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), target = await business.newPage(), org = '10000000-0000-4000-8000-000000000901', base = '/merchant/' + org;
  const observation = observeFacilityTiming(target, origin, process.env.S003_BROWSER_PRIVATE_DIRECTORY!); facilityObservation = observation; const timing = observation.timing;
  const stage = (value: string) => { timing.mark(value); writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/facility-stage.json', JSON.stringify({ stage: value })); };
  try {
    await timing.action(306, 5, async () => (target.goto('/login'))); await timing.action(306, 34, async () => (target.getByLabel('Email đã xác minh').fill('browser-staff@example.invalid'))); await timing.action(306, 118, async () => (target.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'))); await timing.action(306, 207, async () => (target.getByRole('button', { name: 'Đăng nhập', exact: true }).click())); await timing.action(306, 285, async () => (expect(target.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible()));
    stage('SITE_CREATE'); await timing.action(307, 27, async () => (target.goto(base + '/facilities'))); await timing.action(307, 68, async () => (expect(target.locator('.wf-heading h1')).toBeVisible({ timeout: 8000 }))); stage('SITE_FORM'); await timing.action(307, 167, async () => (target.getByRole('button', { name: 'Thêm địa điểm', exact: true }).click())); await timing.action(307, 249, async () => (target.getByLabel('Tên địa điểm', { exact: true }).fill('Synthetic Browser Warehouse'))); await timing.action(307, 343, async () => (target.getByLabel('Mã địa điểm', { exact: true }).fill('BROWSER-WH-1')));
    stage('SITE_CONTACT'); for (const [field, value] of [['name', 'Synthetic Warehouse Contact'], ['phone', '0901234567'], ['addressLine', 'Synthetic Warehouse Street'], ['administrativeArea', 'Synthetic Area'], ['locality', 'Synthetic Locality']]) await timing.action(308, 250, async () => (target.locator('#facility-contact-' + field).fill(value)));
    stage('SITE_METADATA'); await timing.action(309, 29, async () => (target.getByLabel('Khai báo thông tin người gửi', { exact: true }).check())); await timing.action(309, 111, async () => (target.getByLabel('Khai báo liên hệ nhận hoàn riêng', { exact: true }).check())); await timing.action(309, 197, async () => (target.getByLabel('Khai báo giờ hoạt động', { exact: true }).check())); await timing.action(309, 273, async () => (target.getByRole('button', { name: 'Thêm khung giờ Thứ hai', exact: true }).click())); await timing.action(309, 364, async () => (target.getByLabel('Mở cửa Thứ hai 1', { exact: true }).fill('08:00'))); await timing.action(309, 440, async () => (target.getByLabel('Đóng cửa Thứ hai 1', { exact: true }).fill('17:00')));
    stage('SITE_SAVE'); const savedSite = target.waitForResponse(r => new URL(r.url()).pathname.endsWith('/facilities') && r.request().method() === 'POST'); await timing.action(310, 158, async () => (target.getByRole('button', { name: 'Lưu địa điểm', exact: true }).click())); const siteResponse = await timing.action(310, 260, async () => (savedSite)); expect({ status: siteResponse.status(), body: await timing.action(310, 323, async () => (siteResponse.json())) }).toMatchObject({ status: 201 }); await timing.action(310, 384, async () => (expect(target.locator('.wf-editor')).toHaveCount(0))); const row = target.getByRole('row').filter({ hasText: 'BROWSER-WH-1' }); await timing.action(310, 516, async () => (row.getByRole('button', { name: 'Đặt mặc định', exact: true }).click())); await timing.action(310, 594, async () => (expect(target.getByRole('button', { name: 'Gỡ địa điểm mặc định', exact: true })).toBeVisible())); await timing.action(310, 697, async () => (row.getByRole('link', { name: 'Synthetic Browser Warehouse', exact: true }).click()));
    const sitePath = new URL(target.url()).pathname; await timing.action(311, 54, async () => (expect(target.locator('.wf-contact-grid')).toContainText('08:00–17:00'))); stage('SITE_TEAM'); await timing.action(311, 153, async () => (target.getByRole('button', { name: 'Nhân viên phụ trách', exact: true }).click())); await timing.action(311, 241, async () => (target.getByRole('checkbox').first().check())); await timing.action(311, 293, async () => (target.getByRole('button', { name: 'Lưu trách nhiệm', exact: true }).click())); await timing.action(311, 377, async () => (expect(target.locator('.wf-team-items')).toContainText('Chuẩn bị hàng')));
    stage('SITE_BOOKING'); await timing.action(312, 28, async () => (target.goto(base + '/create'))); target.once('dialog', d => d.accept()); await timing.action(312, 105, async () => (target.getByRole('button', { name: 'Dùng địa điểm mặc định', exact: true }).click())); await timing.action(312, 196, async () => (expect(target.locator('#sender-name')).toHaveValue('Synthetic Warehouse Contact')));
    for (const [field, value] of [['name', 'Synthetic Facility Recipient'], ['phone', '0901234567'], ['addressLine', 'Synthetic Recipient Street'], ['administrativeArea', 'Synthetic Area'], ['locality', 'Synthetic Locality']]) await timing.action(313, 228, async () => (target.locator('#recipient-' + field).fill(value)));
    await timing.action(314, 5, async () => (target.getByRole('button', { name: '+ Thêm kiện (tối đa 5)', exact: true }).click()));
    for (let n = 1; n <= 2; n++) { await timing.action(315, 36, async () => (target.locator('#parcel-description-' + (n - 1)).fill('Synthetic Facility Parcel ' + n))); for (const field of ['Trọng lượng (g)', 'Dài (cm)', 'Rộng (cm)', 'Cao (cm)']) await timing.action(315, 209, async () => (target.getByLabel(field + ' — kiện ' + n, { exact: true }).fill(field === 'Trọng lượng (g)' ? '500' : '10'))); }
    await timing.action(316, 5, async () => (target.locator('#draft-reference').fill('SYNTHETIC-FACILITY-BOOKING'))); await timing.action(316, 82, async () => (target.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click())); await timing.action(316, 168, async () => (expect(target.getByRole('heading', { name: 'Xác nhận thông tin doanh nghiệp', exact: true })).toBeVisible()));
    stage('MERCHANT_TOOLS_QUOTE'); await timing.action(317, 36, async () => (target.goto(base + '/lookup?view=quote')));
    await timing.action(318, 5, async () => (target.locator('.bst-drafts label').filter({ hasText: 'SYNTHETIC-FACILITY-BOOKING' }).getByRole('checkbox').check()));
    await timing.action(319, 5, async () => (target.getByRole('checkbox', { name: /^Tất cả kiện là hàng thông thường/ }).check()));
    await timing.action(320, 5, async () => (target.getByRole('button', { name: 'Lấy báo giá đã chọn', exact: true }).click())); await timing.action(320, 93, async () => (expect(target.locator('.bst-quote-row')).toContainText('50.000')));
    await timing.action(321, 5, async () => (target.getByRole('link', { name: 'Kiểm tra & Xác nhận Booking', exact: true }).click()));
    await timing.action(322, 5, async () => (expect(target.getByRole('timer', { name: 'Thời hạn báo giá' })).toBeVisible()));
    await timing.action(323, 5, async () => (target.getByRole('checkbox', { name: /Tôi xác nhận chỉ khai hàng thông thường/ }).check())); await timing.action(323, 102, async () => (expect(target.locator('.pb-total')).toContainText('50.000'))); await timing.action(323, 169, async () => (target.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click())); await target.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click(); await timing.action(323, 267, async () => (expect(target.locator('.pb-unpaid')).toHaveText('UNPAID'))); const shipmentCode = await timing.action(323, 353, async () => (target.locator('.pb-code').innerText()));
    stage('MERCHANT_TOOLS_LOOKUP'); await timing.action(324, 37, async () => (target.goto(base + '/lookup')));
    await timing.action(325, 5, async () => (target.getByLabel('Danh sách mã', { exact: true }).fill(shipmentCode))); await timing.action(325, 82, async () => (target.getByRole('button', { name: 'Tra cứu', exact: true }).click()));
    await timing.action(326, 5, async () => (expect(target.locator('.bst-match')).toContainText(shipmentCode))); await timing.action(326, 77, async () => (target.getByRole('link', { name: 'Xem hành trình', exact: true }).click()));
    await timing.action(327, 5, async () => (expect(target.getByRole('heading', { name: 'Hành trình Carrier', exact: true })).toBeVisible())); await timing.action(327, 107, async () => (target.getByRole('link', { name: 'Quay lại tra cứu', exact: true }).click()));
    stage('ORGANIZATION_SUPPORT_HUB');
    await timing.action(329, 5, async () => (target.getByLabel('Danh sách mã', { exact: true }).fill(shipmentCode))); await timing.action(329, 82, async () => (target.getByRole('button', { name: 'Tra cứu', exact: true }).click()));
    await timing.action(330, 5, async () => (target.getByRole('link', { name: 'Xem hành trình', exact: true }).click())); await timing.action(330, 86, async () => (target.getByRole('tab', { name: 'Yêu cầu & Hỗ trợ', exact: true }).click()));
    await timing.action(331, 5, async () => (target.getByRole('link', { name: 'Mở hỗ trợ doanh nghiệp', exact: true }).click())); await timing.action(331, 94, async () => (expect(target.getByRole('heading', { name: 'Hỗ trợ & Khiếu nại', exact: true })).toBeVisible()));
    await timing.action(332, 5, async () => (expect(target.locator('.os-context-facts')).toContainText(shipmentCode))); await timing.action(332, 84, async () => (expect(target.locator('.os-context-facts')).toContainText('Carrier chưa tiếp nhận')));
    await timing.action(333, 5, async () => (target.getByRole('navigation', { name: 'Nội dung hỗ trợ doanh nghiệp', exact: true }).getByRole('link', { name: 'Hồ sơ sự cố', exact: true }).click()));
    await timing.action(334, 5, async () => (expect(target.getByRole('heading', { name: 'Hồ sơ sự cố vận đơn', exact: true })).toBeVisible()));
    await timing.action(335, 5, async () => (expect(target.locator('.os-claims-hub')).toContainText('Quyết định và thực hiện bồi thường chưa được mở')));
    await timing.action(336, 5, async () => (target.getByRole('link', { name: 'Xem hành trình', exact: true }).click())); await timing.action(336, 86, async () => (target.getByRole('link', { name: 'Quay lại hỗ trợ doanh nghiệp', exact: true }).click()));
    await timing.action(337, 5, async () => (expect(target.locator('.os-context-facts')).toContainText(shipmentCode)));
    stage('MERCHANT_TOOLS_LABELS'); await timing.action(366, 37, async () => (target.goto(base + '/labels'))); await timing.action(366, 74, async () => (target.getByLabel('Tìm vận đơn', { exact: true }).fill(shipmentCode))); await timing.action(366, 150, async () => (target.getByRole('button', { name: 'Áp dụng bộ lọc', exact: true }).click()));
    await timing.action(367, 5, async () => (expect(target.locator('.om-table tbody tr')).toHaveCount(1))); await timing.action(367, 72, async () => (target.getByRole('button', { name: 'Xem / In PDF', exact: true }).click()));
    const labelDownload = target.waitForEvent('download'); await timing.action(368, 60, async () => (target.getByRole('link', { name: 'Lưu PDF', exact: true }).click())); await timing.action(368, 134, async () => ((await timing.action(368, 141, async () => (labelDownload))).saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/business-tools-label-real.pdf')));
    const previewLink = target.getByRole('link', { name: 'Lưu PDF', exact: true });
    const originalUrl = await previewLink.getAttribute('href');
    if (!originalUrl?.startsWith('blob:')) throw new Error('Missing Business label before ZIP');
    await target.getByRole('checkbox', { name: 'Chọn nhãn trên trang', exact: true }).check();
    const parcelsLink = target.locator('.om-table tbody').getByRole('link', { name: 'Kiện & mã barcode', exact: true });
    const shipment = new URL((await parcelsLink.getAttribute('href'))!, origin).pathname.split('/').at(-1)!;
    expect(/^[0-9a-f-]{36}$/.test(shipment)).toBe(true);
    const businessLabelPath = '/api/v1/merchant-organizations/' + org + '/shipments/' + shipment + '/labels';
    const { download: businessBundle, pdf: businessPdf } = await downloadLabelBundle(target, businessLabelPath);
    const bundleBytes = readFileSync((await businessBundle.path())!);
    expectBundledLabel(bundleBytes, businessPdf, shipment);
    await expect(previewLink).toHaveCount(0);
    await target.getByRole('button', { name: 'Xem / In PDF', exact: true }).click();
    await expect(previewLink).toHaveAttribute('href', /^blob:/);
    await expect(previewLink).not.toHaveAttribute('href', originalUrl);
    const beforeReprint = await previewLink.getAttribute('href');
    if (!beforeReprint) throw new Error('Missing Business label before reprint');
    const [reprint] = await Promise.all([
      target.waitForResponse(response => response.url() === new URL(businessLabelPath, origin).href && response.request().method() === 'GET'),
      target.getByRole('button', { name: 'Xem / In PDF', exact: true }).press('Enter'),
    ]);
    expect(reprint.status()).toBe(200);
    await expect(previewLink).toHaveAttribute('href', /^blob:/);
    await expect(previewLink).not.toHaveAttribute('href', beforeReprint);
    await timing.action(369, 5, async () => (target.getByRole('button', { name: 'Đóng bản nhãn', exact: true }).click()));
    stage('PREPARATION'); await timing.action(370, 27, async () => (target.goto(sitePath))); await timing.action(370, 56, async () => (target.getByRole('button', { name: 'Chuẩn bị & Bàn giao', exact: true }).click())); await timing.action(370, 144, async () => (target.getByRole('row').filter({ hasText: shipmentCode }).getByRole('button', { name: 'Bắt đầu chuẩn bị', exact: true }).click()));
    for (const n of [1, 2]) { await timing.action(371, 31, async () => (target.getByLabel('Kết quả kiện ' + n, { exact: true }).selectOption('OK'))); await timing.action(371, 113, async () => (target.getByRole('button', { name: 'Lưu kiểm tra kiện ' + n, exact: true }).click())); await timing.action(371, 204, async () => (expect(target.getByRole('button', { name: 'Lưu kiểm tra kiện ' + n, exact: true })).toBeEnabled())); }
    await checkUnsavedParcelCorrection(target, false);
    await timing.action(372, 5, async () => (target.getByRole('button', { name: 'Xác nhận đã đóng gói', exact: true }).click())); await timing.action(372, 94, async () => (target.getByRole('button', { name: 'Sẵn sàng bàn giao nội bộ', exact: true }).click())); await timing.action(372, 187, async () => (expect(target.locator('.fw-detail header')).toContainText('Sẵn sàng bàn giao')));
    const preparedRow = target.getByRole('row').filter({ hasText: shipmentCode }).getByRole('button', { name: 'Xem chuẩn bị kiện', exact: true });
    await target.getByRole('button', { name: 'Về danh sách công việc', exact: true }).press('Enter');
    await expect(preparedRow).toBeFocused();
    await preparedRow.press('Enter');
    await expect(target.getByRole('heading', { name: 'Chuẩn bị kiện hàng', exact: true })).toBeFocused();

    stage('HANDOVER'); await timing.action(373, 24, async () => (target.getByRole('button', { name: 'Danh sách bàn giao nội bộ', exact: true }).click())); await timing.action(373, 118, async () => (target.getByRole('button', { name: 'Tạo danh sách bàn giao', exact: true }).click())); await timing.action(373, 209, async () => (target.getByRole('checkbox', { name: 'Chọn ' + shipmentCode, exact: true }).check())); await timing.action(373, 300, async () => (target.getByRole('button', { name: 'Tạo danh sách đối chiếu', exact: true }).click())); const handoverRow = target.getByRole('row').filter({ hasText: shipmentCode });
    await expect(handoverRow.locator('time')).toBeVisible();
    await timing.action(373, 392, async () => (handoverRow.getByRole('button', { name: 'Mở đối chiếu kiện', exact: true }).press('Enter')));
    await expect(target.getByRole('heading', { name: 'Đối chiếu danh sách bàn giao', exact: true })).toBeFocused();
    for (const n of [1, 2]) { await timing.action(374, 31, async () => (target.getByLabel('Kết quả kiện ' + n, { exact: true }).selectOption('PRESENT'))); await timing.action(374, 118, async () => (target.getByRole('button', { name: 'Lưu kiểm tra kiện ' + n, exact: true }).click())); await timing.action(374, 209, async () => (expect(target.getByRole('button', { name: 'Lưu kiểm tra kiện ' + n, exact: true })).toBeEnabled())); }
    await checkUnsavedParcelCorrection(target, true);
    await timing.action(375, 5, async () => (target.getByRole('button', { name: 'Xác nhận sẵn sàng bàn giao', exact: true }).click())); await timing.action(375, 100, async () => (expect(target.locator('.fw-detail header')).toContainText('Sẵn sàng bàn giao'))); const download = target.waitForEvent('download'); await timing.action(375, 236, async () => (target.getByRole('button', { name: 'Tải danh sách PDF', exact: true }).click())); await timing.action(375, 322, async () => ((await timing.action(375, 329, async () => (download))).saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/merchant-handover-real.pdf'))); await timing.action(375, 430, async () => (target.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/merchant-handover-real.png', fullPage: true, animations: 'disabled' })));
    const warehouseViewport = target.viewportSize();
    try {
      await target.setViewportSize({ width: 390, height: 844 });
      const history = target.locator('.fw-history');
      const metadata = history.locator('code');
      await expect(metadata).toBeHidden();
      await history.getByText('Lịch sử thao tác nội bộ', { exact: true }).press('Enter');
      await expect(metadata).toBeVisible();
      expect(await target.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
      await history.getByText('Lịch sử thao tác nội bộ', { exact: true }).press('Enter');
      await expect(metadata).toBeHidden();
      await target.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/merchant-handover-mobile-real.png', fullPage: true, animations: 'disabled' });
    } finally {
      if (warehouseViewport) await target.setViewportSize(warehouseViewport);
    }
    await timing.action(376, 5, async () => (target.reload())); await timing.action(376, 28, async () => (target.getByRole('button', { name: 'Chuẩn bị & Bàn giao', exact: true }).click())); await timing.action(376, 116, async () => (target.getByRole('button', { name: 'Danh sách bàn giao nội bộ', exact: true }).click())); await timing.action(376, 210, async () => (expect(target.locator('.fw-workspace')).toContainText('Sẵn sàng bàn giao'))); await timing.action(376, 292, async () => (target.getByRole('button', { name: 'Đăng xuất', exact: true }).click())); await timing.action(376, 370, async () => (expect(target.getByLabel('Email đã xác minh')).toBeVisible())); stage('DONE');
  } catch (error) { writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/facility-page-private.json', JSON.stringify({ path: new URL(target.url()).pathname, headings: await timing.action(377, 177, async () => (target.locator('h1,h2').allTextContents())), alerts: await timing.action(377, 234, async () => (target.getByRole('alert').allTextContents())) })); throw error; } finally { timing.mark('CLEANUP'); await timing.action(377, 314, async () => (business.close())); }
});

test('organization team self permissions and invitation lifecycle use real HTTPS without Carrier writes', async ({ browser }) => {
  const business = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), target = await business.newPage(), org = '10000000-0000-4000-8000-000000000901', base = '/merchant/' + org;
  const stage = (value: string) => writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/team-stage.json', JSON.stringify({ stage: value }));
  try {
    await target.goto('/login'); await target.getByLabel('Email đã xác minh').fill('browser-staff@example.invalid'); await target.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await target.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(target.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    await target.goto(base + '/overview');
    stage('ORGANIZATION_TEAM_SELF');
    await target.getByRole('navigation', { name: 'Điều hướng Business', exact: true }).getByRole('link', { name: 'Nhân sự & Phân quyền', exact: true }).click();
    await expect(target.getByRole('region', { name: 'Membership của tôi', exact: true })).toContainText('Đang hoạt động');
    await expect(target.getByRole('region', { name: 'Quyền của tôi', exact: true })).toContainText('Xem tổng quan doanh nghiệp');
    await expect(target.locator('.otm-aside .otm-scope-note')).toHaveText('Đổi vai trò hoặc thu hồi tư cách thành viên không ảnh hưởng đến tài khoản cá nhân.');
    await target.getByRole('button', { name: 'Kiểm tra lại quyền', exact: true }).click();
    await expect(target.locator('.otm-capabilities')).toBeVisible();
    stage('ORGANIZATION_TEAM_INVITATION');
    const invitationPanel=target.getByRole('region',{name:'Lời mời thành viên',exact:true});
    stage('FACILITY_SCOPE');
    await invitationPanel.getByRole('combobox', { name: 'Phạm vi quyền vận hành', exact: true }).selectOption('FACILITY');
    stage('FACILITY_SELECTION');
    await invitationPanel.getByRole('combobox', { name: 'Kho giới hạn quyền', exact: true }).selectOption({ label: 'Synthetic Browser Warehouse · BROWSER-WH-1' });
    stage('FACILITY_GRANT');
    await invitationPanel.getByText('Quyền được mời (1)', { exact: true }).click();
    await invitationPanel.getByRole('checkbox', { name: 'Xem địa điểm Merchant · Kho đã chọn', exact: true }).check();
    for (const label of ['Xem bản nháp và vận đơn', 'Tạo và sửa bản nháp', 'Nhập danh sách vận đơn',
      'Yêu cầu báo giá Merchant', 'Xác nhận Booking', 'Xem và tải nhãn']) {
      await invitationPanel.getByRole('checkbox', { name: label + ' · Kho đã chọn', exact: true }).check();
    }
    stage('FACILITY_INVITATION');
    await invitationPanel.getByLabel('Email người nhận',{exact:true}).fill(email);await invitationPanel.getByLabel('Lý do quản trị',{exact:true}).fill('Synthetic end-to-end invitation');
    await invitationPanel.getByRole('button',{name:'Gửi lời mời',exact:true}).click();await expect(invitationPanel.getByRole('status').filter({hasText:'Đã lưu lời mời'})).toBeVisible();
    stage('FACILITY_INVITATION_EMAIL');
    const invitationMail=await mail(1);if(!invitationMail.invitation)throw new Error('TEAM_INVITATION_EMAIL_REQUIRED');
    const invitePage=await page.context().newPage();
    try{
      stage('FACILITY_INVITATION_ACCEPT');
      await invitePage.goto(invitationMail.invitation);await expect(invitePage.getByRole('button',{name:'Chấp nhận lời mời',exact:true})).toBeVisible();expect(new URL(invitePage.url()).hash).toBe('');
      await invitePage.getByRole('button',{name:'Chấp nhận lời mời',exact:true}).click();await expect(invitePage.getByRole('status')).toContainText('Đã chấp nhận lời mời');
      await invitePage.getByRole('link',{name:'Về không gian cá nhân',exact:true}).click();await invitePage.getByRole('button',{name:'ArgoPost Personal',exact:true}).click();
      await invitePage.locator('a[href="'+base+'/overview"]').click();
      await expect(invitePage).toHaveURL(new RegExp(base + '/overview$'));
      stage('FACILITY_OPERATOR_READ');
      await invitePage.goto(base + '/facilities');
      const warehouse = invitePage.getByRole('row').filter({ hasText: 'BROWSER-WH-1' });
      await expect(warehouse).toContainText('Synthetic Browser Warehouse');
      await expect(invitePage.getByRole('button', { name: 'Thêm địa điểm', exact: true })).toHaveCount(0);
      stage('FACILITY_OPERATOR_EXCEL');
      await warehouse.getByRole('link', { name: 'Nhập CSV/Excel', exact: true }).click();
      await expect(invitePage.locator('.ig-facility-scope')).toContainText('Synthetic Browser Warehouse');
      const row = blankImportRow();
      Object.assign(row.cells, {
        sourceChannel: 'OPERATOR', sourceOrderReference: 'WH-XLSX-1', reference: 'WH-OPERATOR',
        senderName: '=Synthetic invalid formula', senderPhone: '0901234567', senderAddressLine: 'Synthetic sender street',
        senderLocality: 'Synthetic locality', senderAdministrativeArea: 'Synthetic area',
        recipientName: 'Synthetic recipient', recipientPhone: '0901234567', recipientAddressLine: 'Synthetic recipient street',
        recipientLocality: 'Synthetic locality', recipientAdministrativeArea: 'Synthetic destination',
        description: 'Synthetic warehouse parcel', quantity: '1', weightGrams: '500',
        lengthCm: '10', widthCm: '10', heightCm: '10', declaredValueVnd: '0',
      });
      await invitePage.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({
        name: 'operator.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        buffer: Buffer.from(writeImportXlsx([row])),
      });
      await expect(invitePage.getByLabel('Mã đơn nguồn — dòng 1', { exact: true })).toHaveValue('WH-XLSX-1');
      stage('FACILITY_OPERATOR_PREVIEW');
      await invitePage.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true }).click();
      const totals = invitePage.locator('.bp-import-totals dd');
      await expect(totals).toHaveText(['1', '0', '1', '0', '0']);
      await expect(invitePage.getByRole('button', { name: 'Lưu 0 dòng thành nháp', exact: true })).toBeDisabled();
      stage('FACILITY_OPERATOR_CORRECT');
      const sender = invitePage.getByLabel('Tên người gửi — dòng 1', { exact: true });
      await sender.fill('Synthetic sender');
      await sender.press('Tab');
      await invitePage.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true }).click();
      await expect(totals).toHaveText(['1', '1', '0', '0', '0']);
      await invitePage.getByRole('button', { name: 'Chọn tất cả dòng hợp lệ', exact: true }).click();
      invitePage.once('dialog', dialog => dialog.accept());
      await invitePage.getByRole('button', { name: 'Lưu 1 dòng thành nháp', exact: true }).click();
      await expect(totals).toHaveText(['1', '0', '0', '1', '0']);
      await invitePage.reload();
      await expect(totals).toHaveText(['1', '0', '0', '1', '0']);
      await expect(invitePage.locator('.ig-facility-scope')).toContainText('không thể đổi kho / địa điểm');
      stage('FACILITY_OPERATOR_DRAFT');
      await invitePage.getByRole('link', { name: 'Mở nháp', exact: true }).click();
      await expect(invitePage.locator('#draft-reference')).toHaveValue('WH-OPERATOR');
      await invitePage.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click();
      await expect(invitePage.getByLabel('Kiện hàng đã lưu')).toContainText('Synthetic warehouse parcel');
      stage('FACILITY_OPERATOR_QUOTE');
      await invitePage.getByRole('checkbox', { name: /Tôi xác nhận chỉ khai hàng thông thường/ }).check();
      await invitePage.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
      await expect(invitePage.locator('.pb-total')).toContainText('25.000');
      stage('FACILITY_OPERATOR_BOOK');
      await invitePage.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await invitePage.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click();
      const detail = invitePage.getByRole('heading', { name: 'Chi tiết vận đơn doanh nghiệp', exact: true });
      await expect(detail).toBeVisible();
      const shipmentCode = await invitePage.locator('.pb-code').innerText();
      await invitePage.reload();
      await expect(detail).toBeVisible();
      await expect(invitePage.locator('.pb-code')).toHaveText(shipmentCode);
      stage('FACILITY_OPERATOR_LABEL');
      const download = invitePage.waitForEvent('download');
      await invitePage.getByRole('button', { name: 'Tải nhãn tất cả kiện', exact: true }).click();
      await (await download).saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/bulk-row-operator.pdf');
    }finally{await invitePage.close();}
    await target.getByRole('button',{name:'Kiểm tra lại quyền',exact:true}).click();
    const directory=target.getByRole('region',{name:'Danh sách thành viên',exact:true});await expect(directory.locator('tbody tr')).toHaveCount(2);

    stage('TEAM_FACILITY_FILTER');
    const facility = directory.getByRole('combobox', { name: 'Kho / địa điểm', exact: true });
    await facility.selectOption({ label: 'Synthetic Browser Warehouse · BROWSER-WH-1' });
    const facilityId = await facility.inputValue();
    expect(facilityId).not.toBe('');
    const filtered = target.waitForResponse(response => response.url().endsWith('/team/members/search') &&
      response.request().postDataJSON()?.facilityId === facilityId);
    await directory.getByRole('button', { name: 'Áp dụng', exact: true }).click();
    expect((await filtered).status()).toBe(200);
    await expect(directory.locator('tbody tr').filter({ hasText: 'Nhân viên vận hành' })).toHaveCount(1);
    const resetFilter = target.waitForResponse(response => response.url().endsWith('/team/members/search') &&
      response.request().postDataJSON()?.facilityId === null);
    await directory.getByRole('button', { name: 'Đặt lại', exact: true }).click();
    expect((await resetFilter).status()).toBe(200);
    await expect(facility).toHaveValue('');

    const memberAction = directory.locator('tbody tr').filter({ hasText: 'Nhân viên vận hành' }).getByRole('button', { name: /Xem quyền/ });
    await memberAction.focus();
    await target.keyboard.press('Enter');
    const memberDetail = directory.getByRole('region', { name: 'Quyền thành viên', exact: true });
    await expect(memberDetail.getByRole('heading', { name: 'Quyền thành viên', exact: true })).toBeFocused();
    await target.keyboard.press('Tab');
    await expect(memberDetail.getByRole('button', { name: 'Đóng chi tiết', exact: true })).toBeFocused();
    await target.keyboard.press('Enter');
    await expect(memberDetail).toHaveCount(0);
    await expect(memberAction).toBeFocused();
    await target.keyboard.press('Enter');
    stage('TEAM_ROLE_REVIEW');
    const accessPanel = target.getByRole('region', { name: 'Quản trị Membership', exact: true });
    const openAccess = accessPanel.getByRole('button', { name: 'Cập nhật quyền', exact: true });
    const newRole = accessPanel.getByLabel('Vai trò mới');
    const restricted = accessPanel.getByRole('checkbox', { name: /tài chính|Xuất thông tin liên hệ/i });
    const staffMetrics = accessPanel.getByRole('checkbox', { name: /Xem chỉ số hoạt động nhân viên/ });
    const warehouseAccess = accessPanel.getByRole('checkbox', { name: /Xem địa điểm Merchant · Kho/ });
    await openAccess.click();
    await expect(newRole).toHaveValue('OPERATOR');
    await expect(warehouseAccess).toBeChecked();
    await expect(restricted).toHaveCount(0);
    await expect(staffMetrics).toHaveCount(0);
    await newRole.selectOption('MANAGER');
    await expect(restricted).toHaveCount(0);
    await staffMetrics.check();
    await newRole.selectOption('OPERATOR');
    await expect(staffMetrics).toBeChecked();
    await expect(accessPanel.getByRole('alert')).toContainText('Xem chỉ số hoạt động nhân viên');
    await expect(accessPanel.getByRole('button', { name: 'Xác nhận thay đổi' })).toBeDisabled();
    await accessPanel.getByRole('button', { name: 'Đóng thao tác' }).click();
    await openAccess.click();
    await expect(newRole).toHaveValue('OPERATOR');
    await expect(staffMetrics).toHaveCount(0);
    await expect(warehouseAccess).toBeChecked();
    await accessPanel.getByRole('button', { name: 'Đóng thao tác' }).click();
    for(const operation of ['Tạm khóa Membership','Mở lại Membership','Thu hồi Membership']){
      await target.getByRole('button',{name:operation,exact:true}).click();await target.getByLabel('Lý do thay đổi',{exact:true}).fill('Synthetic end-to-end membership lifecycle');
      await target.getByLabel('Mật khẩu hiện tại',{exact:true}).fill('synthetic-session-password');await target.getByRole('button',{name:'Xác nhận thay đổi',exact:true}).click();
      await expect(directory.locator('tbody tr').filter({hasText:'Nhân viên vận hành'})).toContainText(operation==='Tạm khóa Membership'?'Tạm khóa':operation==='Mở lại Membership'?'Đang hoạt động':'Đã thu hồi');
    }
    await memberDetail.getByRole('button', { name: 'Đóng chi tiết', exact: true }).click();
    await expect(memberDetail).toHaveCount(0);
    await expect(memberAction).toBeFocused();
    stage('FACILITY_OPERATOR_REVOKED');
    await page.goto(base + '/facilities');
    await expect(page.getByRole('heading', { name: 'Không gian làm việc không khả dụng', exact: true })).toBeVisible();
    await expect(page.getByText('Synthetic Browser Warehouse', { exact: true })).toHaveCount(0);
    await page.goto('/personal');await expect(page.getByRole('heading',{name:'Tổng quan',exact:true})).toBeVisible();
    await target.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(target.getByLabel('Email đã xác minh')).toBeVisible();
  } finally { await business.close(); }
});

test('personal address book persists CRUD and resolves a lost create through its real receipt', async () => {
  await page.getByRole('button', { name: 'Quản lý', exact: true }).click();
  await page.getByRole('navigation', { name: 'Điều hướng Personal' }).getByRole('link', { name: 'Sổ địa chỉ', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Sổ địa chỉ của bạn đang trống' })).toBeVisible();
  await page.getByRole('button', { name: '+ Thêm địa chỉ', exact: true }).click();
  await page.getByLabel('Tên gợi nhớ', { exact: false }).fill('Synthetic browser address'); await page.getByLabel('Họ tên liên hệ', { exact: true }).fill('Synthetic browser contact'); await page.getByLabel('Số điện thoại liên hệ', { exact: true }).fill('0901234567'); await page.getByLabel('Tỉnh / thành phố').fill('Synthetic area'); await page.getByLabel('Phường / xã / địa phương').fill('Synthetic locality'); await page.getByLabel('Địa chỉ chi tiết').fill('Synthetic street'); await page.getByRole('checkbox').check();
  let writes = 0;
  await page.route('**/api/v1/customer/addresses', async route => {
    if (route.request().method() !== 'POST') { await route.continue(); return; }
    writes++; const committed = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 }); expect(committed.status()).toBe(201); await route.abort('failed');
  });
  await page.getByRole('button', { name: 'Lưu địa chỉ', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác định'); await expect(page.getByLabel('Họ tên liên hệ', { exact: true })).toBeDisabled(); await page.getByRole('button', { name: 'Kiểm tra kết quả thao tác' }).click();
  await expect(page.getByText('Đã lưu địa chỉ.', { exact: true })).toBeVisible(); expect(writes).toBe(1); await page.unroute('**/api/v1/customer/addresses');
  await page.reload(); await expect(page.locator('.ab-card')).toContainText('Synthetic browser address'); await expect(page.locator('.ab-card')).toContainText('+84901234567'); await expect(page.locator('.ab-card')).toContainText('Chưa xác minh');
  await page.getByRole('button', { name: 'Chỉnh sửa', exact: true }).click(); await page.getByLabel('Tên gợi nhớ', { exact: false }).fill('Updated browser address'); await page.getByRole('button', { name: 'Lưu địa chỉ', exact: true }).click(); await expect(page.getByText('Đã lưu địa chỉ.', { exact: true })).toBeVisible(); await page.reload(); await expect(page.locator('.ab-card')).toContainText('Updated browser address');
  await page.getByRole('button', { name: 'Chỉnh sửa', exact: true }).click(); await page.getByRole('checkbox').uncheck(); await page.getByRole('button', { name: 'Lưu địa chỉ', exact: true }).click(); await expect(page.locator('.ab-default')).toHaveCount(0);
  await page.getByRole('button', { name: 'Đặt mặc định', exact: true }).click(); await expect(page.locator('.ab-default')).toBeVisible();
  await page.getByRole('button', { name: '+ Thêm địa chỉ', exact: true }).click();
  await page.getByLabel('Họ tên liên hệ', { exact: true }).fill('Synthetic browser contact'); await page.getByLabel('Số điện thoại liên hệ', { exact: true }).fill('0901-234-567'); await page.getByLabel('Tỉnh / thành phố').fill('Synthetic area'); await page.getByLabel('Phường / xã / địa phương').fill('Synthetic locality'); await page.getByLabel('Địa chỉ chi tiết', { exact: true }).fill('Synthetic street');
  await page.getByRole('button', { name: 'Chuẩn hóa cách nhập', exact: true }).click(); await expect(page.getByLabel('Số điện thoại liên hệ', { exact: true })).toHaveValue('+84901234567');
  await page.getByRole('button', { name: 'Kiểm tra trùng liên hệ', exact: true }).click(); await expect(page.locator('.ab-check-result')).toContainText('Có liên hệ đang hoạt động trùng');
  page.once('dialog', dialog => dialog.accept()); await page.getByRole('button', { name: 'Đóng chỉnh sửa', exact: true }).click();
  await page.getByRole('button', { name: 'Dùng tạo vận đơn', exact: true }).click(); await expect(page.locator('#sender-name')).toHaveValue('Synthetic browser contact'); await expect(page.locator('#sender-addressLine')).toHaveValue('Synthetic street');
  page.once('dialog', dialog => dialog.accept());
  await page.locator('.se-contact').first().getByRole('link', { name: 'Sổ địa chỉ', exact: false }).click();
  await expect(page.locator('.ab-card')).toHaveCount(1);
  await page.getByRole('button', { name: 'Lưu trữ', exact: true }).click(); await page.getByRole('button', { name: 'Xác nhận lưu trữ', exact: true }).click(); await expect(page.getByText('Đã lưu trữ địa chỉ.', { exact: true })).toBeVisible(); await page.reload(); await expect(page.getByRole('heading', { name: 'Sổ địa chỉ của bạn đang trống' })).toBeVisible();
  await page.goto('/personal/action-required'); await expect(page.getByRole('heading', { name: 'Chưa có nguồn yêu cầu xử lý' })).toBeVisible(); await page.getByRole('button', { name: 'Yêu cầu đã gửi', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Chưa mở theo dõi yêu cầu đã gửi' })).toBeVisible();
});
test('personal shipping preparation persists address snapshots parcels and unknown-write recovery', async () => {
  await page.goto('/personal/addresses'); await page.getByRole('button', { name: '+ Thêm địa chỉ', exact: true }).click();
  await page.getByLabel('Tên gợi nhớ', { exact: false }).fill('Draft sender source'); await page.getByLabel('Họ tên liên hệ', { exact: true }).fill('Synthetic draft sender'); await page.getByLabel('Số điện thoại liên hệ', { exact: true }).fill('0901234567'); await page.getByLabel('Tỉnh / thành phố').fill('Synthetic area'); await page.getByLabel('Phường / xã / địa phương').fill('Synthetic locality'); await page.getByLabel('Địa chỉ chi tiết').fill('Synthetic draft street'); await page.getByRole('button', { name: 'Lưu địa chỉ', exact: true }).click(); await expect(page.getByText('Đã lưu địa chỉ.', { exact: true })).toBeVisible();
  await page.goto('/personal/create'); await page.locator('#sender-book').selectOption({ label: 'Draft sender source · +84901234567' }); await expect(page.locator('#sender-name')).toHaveValue('Synthetic draft sender');
  await page.locator('#recipient-name').fill('Synthetic draft recipient'); await page.locator('#recipient-phone').fill('0901234567'); await page.locator('#recipient-administrativeArea').fill('Synthetic destination'); await page.locator('#recipient-locality').fill('Synthetic locality'); await page.locator('#recipient-addressLine').fill('Synthetic recipient street'); await page.locator('#parcel-description-0').fill('Synthetic parcel one'); for (const [field, value] of Object.entries({ weightGrams: '500', lengthMm: '10', widthMm: '10', heightMm: '10' })) await page.locator('#' + field + '0').fill(value); await page.getByRole('button', { name: '+ Thêm kiện (tối đa 5)', exact: true }).click(); await page.locator('#parcel-description-1').fill('Synthetic parcel two'); for (const [field, value] of Object.entries({ weightGrams: '500', lengthMm: '10', widthMm: '10', heightMm: '10' })) await page.locator('#' + field + '1').fill(value); await page.locator('#draft-reference').fill('Browser preparation');
  let writes = 0;
  await page.route('**/api/v1/customer/shipment-drafts', async route => { if (route.request().method() !== 'POST') { await route.continue(); return; } writes++; const actual = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 }); expect(actual.status()).toBe(201); await route.abort('failed'); });
  await page.getByRole('button', { name: 'Lưu bản nháp', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác định'); await expect(page.locator('#sender-name')).toBeDisabled(); await page.getByRole('button', { name: 'Kiểm tra kết quả lưu', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Chi tiết bản nháp', exact: true })).toBeVisible(); expect(writes).toBe(1); await page.unroute('**/api/v1/customer/shipment-drafts');
  await page.reload(); await expect(page.getByRole('heading', { name: 'Browser preparation', exact: true })).toBeVisible(); await page.getByRole('tab', { name: 'Kiện hàng', exact: true }).click(); await expect(page.getByRole('tabpanel')).toContainText('Synthetic parcel two'); await page.getByRole('tab', { name: 'Cước & COD', exact: true }).click(); await expect(page.getByRole('tabpanel')).toContainText('Chưa có báo giá');
  await page.getByRole('link', { name: 'Tiếp tục chỉnh sửa' }).click(); await page.locator('#draft-reference').fill('Browser preparation edited'); await page.getByRole('button', { name: 'Lưu bản nháp', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Browser preparation edited', exact: true })).toBeVisible(); page.once('dialog', dialog => dialog.accept()); await page.getByRole('button', { name: 'Lưu trữ bản nháp', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Bạn chưa có bản nháp', exact: true })).toBeVisible();
});
test('approved simulation quote booking persists shipment parcels and UNPAID obligation with receipt recovery', async () => {
  await page.goto('/personal/lookup?view=estimate'); await page.getByLabel('Nơi gửi', { exact: true }).selectOption('SIM-A1'); await page.getByLabel('Nơi nhận', { exact: true }).selectOption('SIM-A2');
  await page.getByLabel('Khối lượng kiện 1', { exact: true }).fill('501'); for (const field of ['Dài', 'Rộng', 'Cao']) await page.getByLabel(field + ' kiện 1', { exact: true }).fill('10');
  await page.getByRole('button', { name: 'Thêm kiện', exact: true }).click(); await page.getByLabel('Khối lượng kiện 2', { exact: true }).fill('500'); for (const field of ['Dài', 'Rộng', 'Cao']) await page.getByLabel(field + ' kiện 2', { exact: true }).fill('10');
  await page.getByRole('button', { name: 'Tính cước tham khảo', exact: true }).click(); await expect(page.locator('.st-estimate-total')).toContainText('53.000');
  await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/tools-estimate-real.png', fullPage: true, animations: 'disabled' });
  await page.getByRole('button', { name: 'Dùng thông tin này tạo vận đơn' }).click(); await expect(page.locator('#weightGrams0')).toHaveValue('501'); await expect(page.locator('#weightGrams1')).toHaveValue('500'); await expect(page.locator('#sender-name')).toHaveValue('');
  await page.locator('#sender-book').selectOption({ label: 'Draft sender source · +84901234567' });
  await page.locator('#recipient-name').fill('Synthetic pilot recipient'); await page.locator('#recipient-phone').fill('0901234567'); await page.locator('#recipient-administrativeArea').fill('Synthetic address area'); await page.locator('#recipient-locality').fill('Synthetic address locality'); await page.locator('#recipient-addressLine').fill('Synthetic pilot address'); await page.locator('#parcel-description-0').fill('Ordinary test parcel one'); for (const [field, value] of Object.entries({ weightGrams: '501', lengthMm: '10', widthMm: '10', heightMm: '10' })) await page.locator('#' + field + '0').fill(value); await page.locator('#weightGrams0').fill('501');  await page.locator('#parcel-description-1').fill('Ordinary test parcel two'); for (const [field, value] of Object.entries({ weightGrams: '500', lengthMm: '10', widthMm: '10', heightMm: '10' })) await page.locator('#' + field + '1').fill(value); await page.locator('#draft-reference').fill('Pilot booking browser'); await page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Xác nhận thông tin & báo giá', exact: true })).toBeVisible(); await expect(page).toHaveURL(/\/personal\/create$/);
  await page.locator('#pilot-origin').selectOption('SIM-A1'); await page.locator('#pilot-destination').selectOption('SIM-A2'); await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  let quoteWrites = 0, bookingWrites = 0;
  await page.route('**/api/v1/customer/shipment-drafts/*/quotes', async route => { quoteWrites++; const actual = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 }); expect(actual.status()).toBe(201); await route.abort('failed'); });
  await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác định'); await page.getByRole('button', { name: 'Kiểm tra kết quả báo giá', exact: true }).click(); await expect(page.locator('.pb-total')).toContainText('53.000 VND'); expect(quoteWrites).toBe(1); await page.unroute('**/api/v1/customer/shipment-drafts/*/quotes');
  await page.route('**/api/v1/customer/shipment-drafts/*/bookings', async route => { bookingWrites++; const actual = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 }); expect(actual.status()).toBe(201); await route.abort('failed'); });
  await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác định'); await page.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn', exact: true })).toBeVisible(); expect(bookingWrites).toBe(1); await page.unroute('**/api/v1/customer/shipment-drafts/*/bookings');
  const bookedPath = new URL(page.url()).pathname;
  await page.reload(); await expect(page.locator('.pb-shipment-heading')).toContainText('AP-SIM-'); await expect(page.locator('.pb-shipment-heading')).toContainText('UNPAID'); await page.getByRole('tab', { name: 'Kiện hàng', exact: true }).click(); await expect(page.getByRole('tabpanel')).toContainText('Ordinary test parcel two'); await page.getByRole('tab', { name: 'Cước & COD', exact: true }).click(); await expect(page.getByRole('tabpanel')).toContainText('53.000 VND'); await expect(page.getByRole('tabpanel')).toContainText('UNPAID'); await expect(page.getByRole('button', { name: 'Thanh toán', exact: true })).toHaveCount(0);
  // Use the real menu between views. Keep the explicit persistence reloads within the existing refresh budget.
  await openPersonalNavigation('/personal/overview');
  await expect(page.locator('[data-metric=BOOKED_SHIPMENTS] .an-kpi-value')).toContainText('1');
  await expect(page.locator('.an-kpi')).toHaveCount(4);
  await expect(page.locator('[data-metric=UNPAID_OBLIGATIONS] .an-kpi-value')).toContainText('53.000');
  await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/analytics-real-overview.png', fullPage: true, animations: 'disabled' });
  await page.locator('[data-metric=BOOKED_SHIPMENTS] .an-kpi-value').click();
  await expect(page).toHaveURL(/\/personal\/overview\/shipments\?/);
  await expect(page.locator('.an-source tbody tr')).toHaveCount(1);
  await expect(page.locator('.an-kpi,.an-time-chart,.an-dimension-nav')).toHaveCount(0);
  await expect(page.locator('.an-source tbody tr')).toContainText('2 kiện');
  await expect(page.locator('.an-source tbody tr')).toContainText('53.000');
  await page.locator('.an-source tbody td:first-child a').click();
  await page.getByRole('link', { name: 'Quay lại danh sách', exact: true }).click();
  await expect(page).toHaveURL(/\/personal\/overview\/shipments\?/);
  await expect(page.locator('.an-source tbody tr')).toHaveCount(1);
  await openPersonalNavigation('/personal/shipments'); await page.getByLabel('Mã vận đơn / tham chiếu / liên hệ').fill('Pilot booking browser'); await page.getByRole('button', { name: 'Tìm vận đơn', exact: true }).click();
  await expect(page).toHaveURL(/search=Pilot[+%20]+booking[+%20]+browser/);
  await expect(page.locator('.pm-table')).toContainText('AP-SIM-');
  await chooseShipmentStatus('WAITING_FOR_HANDOVER'); await page.getByRole('button', { name: 'Tìm vận đơn', exact: true }).click(); await expect(page.locator('.pm-table')).toContainText('AP-SIM-'); await expect(page.locator('.pm-table')).toContainText('UNPAID');
  await expect(page.getByRole('button', { name: /Tổng vận đơn/ })).toContainText('1');
  const managementDay = new Date(Date.now() + 7 * 3600000).toISOString().slice(0, 10);
  await page.getByLabel('Người nhận', { exact: true }).fill('Synthetic pilot recipient');
  await page.getByLabel('Từ ngày', { exact: true }).fill(managementDay); await page.getByLabel('Đến ngày', { exact: true }).fill(managementDay);
  await page.getByLabel('Dịch vụ', { exact: true }).selectOption('ROAD_STANDARD'); await page.getByLabel('Tuyến gửi hàng', { exact: true }).selectOption('SIM-A1/SIM-A2'); await page.getByLabel('Nghĩa vụ cước', { exact: true }).selectOption('UNPAID'); await page.getByLabel('Sắp xếp', { exact: true }).selectOption('FEE_DESC');
  await page.getByRole('button', { name: 'Tìm vận đơn', exact: true }).click(); await expect(page.locator('.pm-table tbody tr')).toHaveCount(1); await expect(page.locator('.pm-table')).toContainText('53.000 ₫');
  await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/management-real-booked.png', fullPage: true, animations: 'disabled' });
  const listUrl = page.url();
  await page.locator('.pm-table tbody tr').first().getByRole('link', { name: 'Hành trình', exact: true }).click();
  await expect(page.getByRole('tab', { name: 'Hành trình', exact: true })).toHaveAttribute('aria-selected', 'true');
  await page.getByRole('link', { name: 'Danh sách vận đơn', exact: true }).click(); await expect(page).toHaveURL(listUrl);
  await expect(page.locator('.pm-table tbody tr')).toHaveCount(1);
  await page.locator('.pm-table tbody input[type=checkbox]').first().check();
  const csvDownload = page.waitForEvent('download'); await page.getByRole('button', { name: 'Xuất CSV đã chọn', exact: true }).click();
  const csv = await csvDownload; await csv.saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/management-source.csv');
  const csvText = readFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/management-source.csv', 'utf8');
  expect(csvText).toContain('LOCAL/TEST SIMULATION'); expect(csvText).toContain('53000'); expect(csvText).toContain('UNPAID'); expect(csvText).not.toContain('"PAID"');
  const zipDownload = page.waitForEvent('download'); await page.getByRole('button', { name: 'Tải nhãn đã chọn (.zip)', exact: true }).click();
  const zip = await zipDownload; await zip.saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/management-labels.zip');
  const zipBytes = readFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/management-labels.zip');
  expect(zipBytes.readUInt32LE(0)).toBe(0x04034b50); expect(zipBytes.readUInt16LE(zipBytes.length - 12)).toBe(1);
  await expect(page.locator('.pm-downloads [role=status]')).toContainText('Đã tải nhãn của 1 vận đơn');

  await page.goto('/personal/reports?section=parcels');
  await expect(page.locator('.sr-totals')).toContainText('1.001'); await expect(page.locator('.sr-totals')).toContainText('1.500');
  await page.getByRole('button', { name: 'Thời gian', exact: true }).click();
  await expect(page.locator('.sr-analysis')).toContainText('0 vận đơn đã tiếp nhận / 1 vận đơn'); await expect(page.locator('.sr-totals')).toContainText('N/A');
  await page.getByRole('button', { name: 'Sản lượng', exact: true }).click(); await page.getByLabel('Nhóm báo cáo', { exact: true }).selectOption('quarter');
  await page.locator('.sr-volume-grid').getByRole('link', { name: /1 vận đơn, 2 kiện/ }).click();
  await expect(page.locator('.an-source tbody tr')).toHaveCount(1); await expect(page.locator('.an-source tbody')).toContainText('53.000');
  await page.getByRole('navigation', { name: 'Đường dẫn phân tích' }).getByRole('link', { name: 'Báo cáo gửi hàng', exact: true }).click();
  await expect(page.getByLabel('Nhóm báo cáo')).toHaveValue('quarter');
  const reportDownload = page.waitForEvent('download'); await page.getByRole('button', { name: 'Xuất CSV', exact: true }).click();
  await (await reportDownload).saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/shipping-report.csv');
  const reportText = readFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/shipping-report.csv', 'utf8');
  expect(reportText).toContain('LOCAL/TEST SIMULATION'); expect(reportText).toContain('53000'); expect(reportText).not.toContain('example.invalid');
  await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/shipping-reports-real.png', fullPage: true, animations: 'disabled' });
  await openPersonalNavigation('/personal/billing'); await expect(page.locator('.an-kpi')).toHaveCount(3); await expect(page.locator('[data-metric=UNPAID_OBLIGATIONS]')).toContainText('53.000'); await expect(page.getByRole('button', { name: /Rút tiền|Thanh toán/ })).toHaveCount(0);
  await page.getByRole('button', { name: 'Chi tiết cước', exact: true }).click();
  await expect(page.locator('.sf-snapshot tbody tr')).toHaveCount(2); await expect(page.locator('.sf-snapshot tbody')).toContainText('501 g'); await expect(page.locator('.sf-snapshot tbody')).toContainText('1.000 g');
  await expect(page.locator('.sf-snapshot')).toContainText('53.000');
  await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/shipping-fees-real.png', fullPage: true, animations: 'disabled' });
  await page.goto('/personal/labels'); await expect(page.locator('.st-label-list tbody tr')).toHaveCount(1); await expect(page.locator('.st-label-list tbody')).toContainText('2 kiện · Có thể có trang tiếp nối');
  const lookupCode = (await page.locator('.st-label-list tbody td.st-code').innerText()).trim();
  const previewLabel = async () => {
    await page.getByRole('button', { name: 'Xem / In nhãn', exact: true }).click();
    await page.getByRole('button', { name: 'Tải / In nhãn', exact: true }).click();
    await expect(page.getByRole('link', { name: 'Lưu PDF', exact: true })).toHaveAttribute('href', /^blob:/);
  };
  await previewLabel();
  const labelLink = page.getByRole('link', { name: 'Lưu PDF', exact: true });
  const previousLabel = await labelLink.getAttribute('href');
  if (!previousLabel) throw new Error('Missing PDF before ZIP');
  await page.getByLabel('Chọn tất cả nhãn trên trang').check();
  const shipmentApiPath = '/api/v1/customer' + bookedPath.slice('/personal'.length);
  const { download: toolsZip, pdf: personalPdf } = await downloadLabelBundle(page, shipmentApiPath + '/labels.pdf');
  await toolsZip.saveAs(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/tools-labels.zip');
  const toolsBytes = readFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/tools-labels.zip');
  expectBundledLabel(toolsBytes, personalPdf, bookedPath.split('/').at(-1)!);
  await expect(labelLink).toHaveCount(0);
  await previewLabel();
  await expect(labelLink).not.toHaveAttribute('href', previousLabel);
  await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/tools-labels-real.png', fullPage: true, animations: 'disabled' });
  await page.goto('/personal/lookup'); await page.getByLabel('Mã vận đơn', { exact: true }).fill(lookupCode + '\nAP-SIM-' + 'f'.repeat(32)); await page.locator('.st-search').getByRole('button', { name: 'Tra cứu vận đơn', exact: true }).click(); await expect(page.locator('.st-tracking-results>article')).toHaveCount(2); await expect(page.locator('.st-tracking-results')).toContainText('Không tìm thấy vận đơn phù hợp hoặc bạn không có quyền'); await expect(page.locator('.st-tracking-results')).not.toContainText('Synthetic pilot recipient');
  await page.getByRole('button', { name: 'Xem trạng thái & hành trình' }).click(); await expect(page.locator('.sl-timeline')).toContainText('Booking đã xác nhận'); await expect(page.locator('.sl-timeline')).not.toContainText('Carrier tiếp nhận');
  await page.getByRole('button', { name: 'Thu gọn hành trình', exact: true }).click();
  await expect(page.locator('.sl-timeline')).toHaveCount(0);
  const [freshHandling] = await Promise.all([
    page.waitForResponse(response => response.request().method() === 'GET'
      && response.url() === new URL(shipmentApiPath + '/handling', page.url()).href),
    page.getByRole('button', { name: 'Xem trạng thái & hành trình', exact: true }).click(),
  ]);
  expect(freshHandling.status()).toBe(200);
  expect((await freshHandling.json()).state).toBe('WAITING_FOR_HANDOVER');
  await expect(page.locator('.sl-timeline')).toContainText('Booking đã xác nhận');
  await expect(page.locator('.sl-timeline')).not.toContainText('Carrier tiếp nhận');

  // CUS-02-U01/N03: edits/archive affect only the genuine saved contact.
  // Each comparison comes from a new authenticated UI -> API read of this Booking.
  const snapshotStages: { stage: string; path: string; headings: string[] }[] = [];
  const sessionResponses: { path: string; status: number }[] = [];
  page.on('response', response => {
    const path = new URL(response.url()).pathname;
    if (path.startsWith('/api/v1/customer-auth/')) {
      sessionResponses.push({ path, status: response.status() });
      writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/cus02-auth-statuses.json', JSON.stringify(sessionResponses));
    }
  });
  async function snapshotStage(stage: string) {
    snapshotStages.push({ stage, path: new URL(page.url()).pathname.replace(/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}/g, '[id]'), headings: await page.locator('main h1').allTextContents() });
    writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/cus02-snapshot-stages.json', JSON.stringify(snapshotStages));
  }
  await snapshotStage('BEFORE_BOOKED_SOURCE_READ');
  // Use the actual SPA navigation. Extra full-document loads here rotate
  // refresh on every hop and exceed the unchanged 30/300s session policy.
  // Existing CRUD/reload cases above retain the explicit persistence coverage.
  async function readBookedSnapshot() {
    await openPersonalNavigation('/personal/shipments');
    const response = page.waitForResponse(r => new URL(r.url()).pathname === shipmentApiPath && r.request().method() === 'GET');
    await page.locator('.pm-table a[href="' + bookedPath + '"]').first().click();
    const actual = await response; expect(actual.status()).toBe(200);
    await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn', exact: true })).toBeVisible();
    await expect(page.locator('.pc-contact').filter({ hasText: 'Người gửi' })).toContainText('Synthetic draft sender');
    await expect(page.locator('.pc-contact').filter({ hasText: 'Người gửi' })).toContainText('Synthetic draft street');
    await snapshotStage('BOOKED_SOURCE_READ');
    return actual.json();
  }
  const beforeAddressChange = await readBookedSnapshot();
  expect(beforeAddressChange.shipment.input.sender.name).toBe('Synthetic draft sender');
  expect(beforeAddressChange.shipment.parcels).toHaveLength(2);
  expect(beforeAddressChange.obligation.state).toBe('UNPAID');
  await openPersonalNavigation('/personal/addresses');
  const sourceContact = page.locator('.ab-card').filter({ has: page.getByRole('heading', { name: 'Draft sender source', exact: true }) });
  await sourceContact.getByRole('button', { name: 'Chỉnh sửa', exact: true }).click();
  await page.getByLabel('Họ tên liên hệ', { exact: true }).fill('Source contact changed after Booking');
  await page.getByLabel('Địa chỉ chi tiết', { exact: true }).fill('Source street changed after Booking');
  await page.getByRole('button', { name: 'Lưu địa chỉ', exact: true }).click();
  await expect(page.getByText('Đã lưu địa chỉ.', { exact: true })).toBeVisible();
  await expect(sourceContact).toContainText('Source street changed after Booking');
  expect(await readBookedSnapshot()).toEqual(beforeAddressChange);
  await openPersonalNavigation('/personal/addresses');
  const archiveAddress = sourceContact.getByRole('button', { name: 'Lưu trữ', exact: true });
  await archiveAddress.press('Enter');
  const archiveDialog = page.getByRole('alertdialog', { name: 'Lưu trữ địa chỉ này?' });
  await expect(archiveDialog.getByRole('button', { name: 'Giữ địa chỉ', exact: true })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(archiveDialog).toBeHidden();
  await expect(archiveAddress).toBeFocused();

  // The original archive really commits; only its response is lost.
  const archiveRoute = '**/api/v1/customer/addresses/*/archive';
  let archiveWrites = 0;
  let archiveKey: string | undefined;
  await page.route(archiveRoute, async route => {
    archiveWrites++;
    archiveKey = route.request().headers()['idempotency-key'];
    const actual = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 });
    expect(actual.status()).toBe(204);
    await route.abort('failed');
  });
  await page.keyboard.press('Enter');
  await archiveDialog.getByRole('button', { name: 'Xác nhận lưu trữ', exact: true }).press('Enter');
  await expect(archiveDialog.getByRole('alert')).toContainText('Chưa xác định');
  await page.keyboard.press('Escape');
  await expect(archiveDialog).toBeVisible();
  await expect(archiveDialog.getByRole('button', { name: 'Kiểm tra kết quả thao tác', exact: true })).toBeFocused();
  expect(archiveKey).toBeTruthy();
  const receipt = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/customer/address-receipts/archivePersonalAddress/' + archiveKey && response.request().method() === 'GET');
  await page.keyboard.press('Enter');
  expect((await receipt).status()).toBe(200);
  await expect(page.getByText('Đã lưu trữ địa chỉ.', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Sổ địa chỉ', exact: true })).toBeFocused();
  expect(archiveWrites).toBe(1);
  await page.unroute(archiveRoute);
  await expect(page.getByRole('heading', { name: 'Sổ địa chỉ của bạn đang trống' })).toBeVisible();
  expect(await readBookedSnapshot()).toEqual(beforeAddressChange);
  await snapshotStage('BEFORE_RETURN_TO_LIST');
  await openPersonalNavigation('/personal/shipments'); await snapshotStage('RETURN_TO_LIST_NAVIGATION');
  try { await expect(page.locator('.pm-table tbody tr')).toHaveCount(1); }
  finally { await snapshotStage('RETURN_TO_LIST_ASSERTION'); }

});
test('station staff scans all parcel labels and atomically accepts custody with visible Personal tracking', async ({ browser }) => {
  type StationPhase = 'LABEL_READ' | 'SESSION' | 'CONTEXT' | 'FIRST_SCAN' | 'FIRST_SCAN_RECOVERY' | 'SECOND_SCAN' | 'ACCEPT' | 'ACCEPT_RECOVERY' | 'RELOAD' | 'LOGOUT' | 'TRACKING' | 'ANALYTICS';
  let stationPhase: StationPhase = 'LABEL_READ';
  let stationCleanupState: 'NOT_STARTED' | 'STARTED' | 'COMPLETED' = 'NOT_STARTED';
  let stationOperationFailed = false;
  let stationLogoutStep: 'NOT_STARTED' | 'CURRENT_AUTH' | 'SUBMIT' | 'RESPONSE' | 'REVOKED_AUTH' | 'LOGIN_VIEW' | 'COMPLETE' = 'NOT_STARTED';
  const enteringStationPhase = (phase: StationPhase) => {
    stationPhase = phase;
    try { writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/station-page-private.json', JSON.stringify({ phase, cleanupState: stationCleanupState, logoutStep: stationLogoutStep, operationFailed: stationOperationFailed })); } catch { /* Diagnostic failure must preserve the original test outcome. */ }
  };
  enteringStationPhase('LABEL_READ');
  let labelStage = 'LABEL_NAVIGATION';
  let shipmentPath = '', codes: string[] = [];
  try {
  await page.getByRole('link', { name: 'Xem vận đơn →', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn', exact: true })).toBeVisible();
  shipmentPath = new URL(page.url()).pathname;
  personalSupportShipmentPath = shipmentPath;
  expect(personalSupportShipmentPath).toMatch(/^\/personal\/shipments\/[0-9a-f-]{36}$/);
  await page.getByRole('tab', { name: 'Kiện hàng', exact: true }).click();
  await expect(page.locator('code.sl-code')).toHaveCount(2);
  codes = await page.locator('code.sl-code').allTextContents();expect(codes).toHaveLength(2);
  // Independent read-only observations, not retries: any failure aborts the journey immediately.
  for (let labelRead = 0; labelRead < 5; labelRead++) {
  const save = page.getByRole('link', { name: 'Lưu PDF', exact: true }), previousUrl = await save.count() ? await save.getAttribute('href') : null;
  const pdfResponse = page.waitForResponse(r => r.url().endsWith('/labels.pdf'));
  labelStage = 'LABEL_REQUEST';
  await page.getByRole('button', { name: 'Tải / In nhãn', exact: true }).click();
  labelStage = 'LABEL_RESPONSE_WAIT';const pdf = await pdfResponse;
  labelStage = 'LABEL_HTTP_' + pdf.status();expect(pdf.status()).toBe(200);
  labelStage = 'LABEL_MIME';expect(pdf.headers()['content-type']).toBe('application/pdf');
  labelStage = 'LABEL_PRIVACY';expect(pdf.headers()['cache-control']).toContain('no-store');expect(pdf.headers()['content-disposition']).toContain('attachment;');
  labelStage = 'LABEL_ACTIONS';
  await expect(page.getByRole('link', { name: 'Lưu PDF', exact: true })).toBeVisible();await expect(page.getByRole('link', { name: 'Mở bản in PDF', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Tải / In nhãn', exact: true })).toBeEnabled();
  if (previousUrl) {
    await expect(save).not.toHaveAttribute('href', previousUrl);
    await expect.poll(() => page.evaluate(async url => {
      try { return (await fetch(url)).ok; } catch { return false; }
    }, previousUrl)).toBe(false);
  }
  labelStage = 'LABEL_DOWNLOAD';const downloadEvent = page.waitForEvent('download');await page.getByRole('link', { name: 'Lưu PDF', exact: true }).click();const download = await downloadEvent;
  labelStage = 'LABEL_FILE_BINDING';expect(download.suggestedFilename()).toBe('argopost-simulation-' + shipmentPath.split('/').at(-1) + '.pdf');
  const target = process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/customer-label-' + labelRead + '.pdf';await download.saveAs(target);
  labelStage = 'LABEL_FILE_MAGIC';const bytes = readFileSync(target);expect(bytes.byteLength).toBeGreaterThan(5);expect(bytes.byteLength).toBeLessThanOrEqual(12 * 1024 * 1024);expect(bytes.subarray(0, 5).toString()).toBe('%PDF-');
  }
  } catch (error) {
    try { writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/label-failure-stage.json', JSON.stringify({ stage: labelStage })); } catch { /* Preserve the original assertion/transport failure. */ }
    throw error;
  }
  await page.goto('/operations/station');await expect(page.getByRole('alert')).toContainText('chưa có permission');
  const staff = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });const stationPage = await staff.newPage();
  try {
    enteringStationPhase('SESSION');
    await stationPage.goto('/operations/station');await stationPage.getByLabel('Email đã xác minh', { exact: true }).fill('browser-staff@example.invalid');await stationPage.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password');const staffLogin = stationPage.waitForResponse(r => r.url().endsWith('/customer-auth/login') && r.request().method() === 'POST');await stationPage.getByRole('button', { name: 'Đăng nhập', exact: true }).click();const stationLogin = await staffLogin;expect(stationLogin.status()).toBe(200);const stationAccess: unknown = (await stationLogin.json()).accessToken;if (typeof stationAccess !== 'string') throw new Error('STATION_ACCESS_RESPONSE_INVALID');
    enteringStationPhase('CONTEXT');
    await expect(stationPage.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();await expect(stationPage.locator('#intake-station')).toHaveValue('SIM-DROP-A1');
    let scanWrites = 0, acceptanceWrites = 0;
    await stationPage.route('**/api/v1/station-operations/stations/SIM-DROP-A1/scans', async route => { scanWrites++;const actual = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 });expect(actual.status()).toBe(200);await route.abort('failed'); });
    enteringStationPhase('FIRST_SCAN');
    await stationPage.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(codes[0]);await stationPage.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(stationPage.getByRole('heading', { name: 'Kết quả chưa xác định', exact: true })).toBeVisible();enteringStationPhase('FIRST_SCAN_RECOVERY');await stationPage.getByRole('button', { name: 'Kiểm tra kết quả đã lưu', exact: true }).click();await expect(stationPage.getByText('1/2 kiện đã scan', { exact: false })).toBeVisible();expect(scanWrites).toBe(1);await stationPage.unroute('**/api/v1/station-operations/stations/SIM-DROP-A1/scans');
    await expect(stationPage.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true })).toBeDisabled();
    enteringStationPhase('SECOND_SCAN');
    await stationPage.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(codes[1]);await stationPage.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(stationPage.getByText('2/2 kiện đã scan', { exact: false })).toBeVisible();
    await stationPage.getByRole('checkbox').check();
    await stationPage.route('**/api/v1/station-operations/stations/SIM-DROP-A1/shipments/*/acceptance', async route => { acceptanceWrites++;const actual = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 });expect(actual.status()).toBe(200);await route.abort('failed'); });
    enteringStationPhase('ACCEPT');
    await stationPage.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();await expect(stationPage.getByRole('heading', { name: 'Kết quả chưa xác định', exact: true })).toBeVisible();
    await expect(stationPage.getByRole('button', { name: 'Đăng xuất', exact: true })).toBeEnabled();
    enteringStationPhase('ACCEPT_RECOVERY');
    await stationPage.getByRole('button', { name: 'Kiểm tra kết quả đã lưu', exact: true }).click();
    const intake = stationPage.locator('.so-intake');
    await expect(intake).toContainText('Đã tiếp nhận tại Station');
    await expect(intake).toContainText('UNPAID');
    expect(acceptanceWrites).toBe(1);
    const shipmentCode = intake.locator('.so-heading h2');
    const acceptance = intake.getByRole('region', { name: 'Sự kiện tiếp nhận đã lưu', exact: true }).locator('code');
    await expect(shipmentCode).toBeVisible();
    await expect(acceptance).toHaveCount(1);
    const code = await shipmentCode.innerText();
    const eventId = await acceptance.innerText();

    enteringStationPhase('RELOAD');
    await stationPage.reload();
    await expect(stationPage.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();
    // The shell mounts before station admission and the requested shipment finish loading.
    await expect(stationPage.locator('#intake-station')).toHaveValue('SIM-DROP-A1');
    await expect(shipmentCode).toHaveText(code);
    await expect(intake).toContainText('Đã tiếp nhận tại Station');
    await expect(acceptance).toHaveText(eventId);
    await expect(intake).toContainText('UNPAID');
    await expect(stationPage.getByRole('button', { name: 'Đăng xuất', exact: true })).toBeEnabled();
    expect(acceptanceWrites).toBe(1);
    stationLogoutStep = 'CURRENT_AUTH'; enteringStationPhase('LOGOUT');
    expect((await stationPage.request.get(origin + '/api/v1/customer-auth/me', { headers: { Authorization: 'Bearer ' + stationAccess } })).status()).toBe(200);
    stationLogoutStep = 'SUBMIT'; enteringStationPhase('LOGOUT');
    const stationLogout = stationPage.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/customer-auth/logout' && r.request().method() === 'POST');
    await stationPage.getByRole('button', { name: 'Đăng xuất', exact: true }).click();
    stationLogoutStep = 'RESPONSE'; enteringStationPhase('LOGOUT');
    expect((await stationLogout).status()).toBe(204);
    stationLogoutStep = 'REVOKED_AUTH'; enteringStationPhase('LOGOUT');
    expect((await stationPage.request.get(origin + '/api/v1/customer-auth/me', { headers: { Authorization: 'Bearer ' + stationAccess } })).status()).toBe(401);
    stationLogoutStep = 'LOGIN_VIEW'; enteringStationPhase('LOGOUT');
    await expect(stationPage.getByRole('heading', { name: 'Đăng nhập bằng mật khẩu', exact: true })).toBeVisible();
    stationLogoutStep = 'COMPLETE'; enteringStationPhase('LOGOUT');
  } catch (error) {
    stationOperationFailed = true;
    try { writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/station-page-private.json', JSON.stringify({ phase: stationPhase, cleanupState: stationCleanupState, logoutStep: stationLogoutStep, operationFailed: stationOperationFailed, path: new URL(stationPage.url()).pathname })); } catch { /* Preserve the original assertion or transport failure, including a closed page. */ }
    throw error;
  } finally {
    stationCleanupState = 'STARTED'; enteringStationPhase(stationPhase);
    await staff.close();
    stationCleanupState = 'COMPLETED'; enteringStationPhase(stationPhase);
  }
  enteringStationPhase('TRACKING');
  await page.goto(shipmentPath);await page.getByRole('tab', { name: 'Hành trình', exact: true }).click();await expect(page.getByRole('tabpanel')).toContainText('Carrier tiếp nhận tại Station');await expect(page.getByRole('tabpanel')).toContainText('SIM-DROP-A1');await page.reload();await page.getByRole('tab', { name: 'Lấy hàng & Giao hàng', exact: true }).click();await expect(page.getByRole('tabpanel')).toContainText('Đã tiếp nhận tại Station');await page.getByRole('tab', { name: 'Cước & COD', exact: true }).click();await expect(page.getByRole('tabpanel')).toContainText('UNPAID');
  await page.getByRole('tab', { name: 'Chứng từ', exact: true }).click();
  const documents = page.getByRole('tabpanel');
  await expect(documents.getByRole('heading', { name: 'Nhãn vận chuyển' })).toBeVisible();
  await expect(documents).not.toContainText('Chưa có biên nhận bàn giao');
  await documents.getByRole('button', { name: 'Xem hành trình và kết quả giao hàng' }).press('Enter');
  await expect(page.getByRole('tab', { name: 'Hành trình', selected: true })).toBeFocused();
  await expect(page.getByRole('tabpanel')).toContainText('Carrier tiếp nhận tại Station');
  await expect(page.getByRole('tabpanel')).toContainText('SIM-DROP-A1');
  enteringStationPhase('ANALYTICS');
  await openPersonalNavigation('/personal/overview');
  await expect(page.locator('[data-metric=ACCEPTED_SHIPMENTS] .an-kpi-value')).toContainText('1');
  await expect(page.locator('[data-metric=AWAITING_HANDOVER] .an-kpi-value')).toContainText('0');
  await page.locator('.an-status-legend').getByRole('link', { name: /Đã nhận tại Station/ }).click();
  await expect(page.locator('.an-source tbody tr')).toHaveCount(1);
  await expect(page.locator('.an-source tbody tr')).toContainText('Đã nhận tại Station');
  await page.goBack(); await expect(page).toHaveURL(/\/personal\/overview(?:\?|$)/); await expect(page.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
  const timingResponse = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/customer/personal-shipping-reports');
  await openPersonalNavigation('/personal/reports');
  await page.getByRole('navigation', { name: 'Nội dung báo cáo' }).getByRole('button', { name: 'Thời gian', exact: true }).click();
  await expect(page).toHaveURL(url => url.pathname === '/personal/reports' && url.searchParams.get('section') === 'timing');
  await expect(page.getByRole('heading', { name: 'Báo cáo gửi hàng', exact: true })).toBeVisible();
  const timingHttp = await timingResponse; expect(timingHttp.status()).toBe(200);
  await expect(page.locator('.sr-analysis')).toContainText('1 vận đơn đã tiếp nhận / 1 vận đơn'); await expect(page.locator('.sr-totals')).not.toContainText('N/A');
  await page.getByRole('link', { name: 'Xem vận đơn trong mẫu', exact: true }).click(); await expect(page.locator('.an-source tbody tr')).toHaveCount(1); await expect(page.locator('.an-source tbody')).toContainText('Đã nhận tại Station');
  await openPersonalNavigation('/personal/shipments');await chooseShipmentStatus('AT_STATION'); await page.getByRole('button', { name: 'Tìm vận đơn', exact: true }).click();await expect(page.locator('.pm-table .pm-status-AT_STATION')).toHaveText('Đã tiếp nhận tại Station');await chooseShipmentStatus('WAITING_FOR_HANDOVER'); await page.getByRole('button', { name: 'Tìm vận đơn', exact: true }).click();await expect(page.getByRole('heading', { name: 'Không có vận đơn phù hợp', exact: true })).toBeVisible();
});

test('personal shipment ticket completes the real Agent lifecycle and denies a foreign Business binding', async ({ browser }) => {
  const own = personalSupportShipmentPath.split('/').at(-1)!, foreign = businessSupportShipmentPath.split('/').at(-1)!;
  expect(own).toMatch(/^[0-9a-f-]{36}$/); expect(foreign).toMatch(/^[0-9a-f-]{36}$/); expect(own).not.toBe(foreign);
  const customer = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), target = await customer.newPage();
  const writes: string[] = [];
  const observe = (request: import('@playwright/test').Request) => { if (['POST', 'PUT', 'PATCH', 'DELETE'].includes(request.method()) && !new URL(request.url()).pathname.includes('/customer-auth/')) writes.push(new URL(request.url()).pathname); };
  try {
    await target.goto('/login'); await login(target, originalPassword); await expect(target.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    target.on('request', observe);
    const ownRead = target.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname.startsWith('/api/v1/') && new URL(r.url()).pathname.endsWith('/shipments/' + own));
    await target.goto('/personal/support?new=1&shipment=' + own); const before = await ownRead; expect(before.status()).toBe(200); const snapshot = await before.json();
    await expect(target.getByLabel('Phạm vi yêu cầu', { exact: true })).toHaveValue('SHIPMENT'); await expect(target.getByLabel('Phạm vi yêu cầu', { exact: true })).toBeDisabled();
    await target.getByLabel('Tiêu đề', { exact: true }).fill('Synthetic shipment context check'); await target.getByLabel('Mô tả vấn đề').fill('Read-only support context verification');
    await expect(target.getByRole('button', { name: 'Gửi yêu cầu hỗ trợ', exact: true })).toBeEnabled();
    await captureSupportViewports(target, 'personal-shipment-support-context-real');
    const created = target.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/v1/customer/support-tickets');
    await target.getByRole('button', { name: 'Gửi yêu cầu hỗ trợ', exact: true }).click(); const createResponse = await created; expect(createResponse.status()).toBe(201); const detail = await createResponse.json(); expect(detail).toMatchObject({ kind: 'SHIPMENT', shipmentId: own, version: 1 });
    await expect(target.getByRole('heading', { name: 'Chi tiết yêu cầu', exact: true })).toBeVisible(); const ticket = new URL(target.url()).searchParams.get('ticket')!; expect(ticket).toMatch(/^[0-9a-f-]{36}$/);
    await expect(target.getByRole('link', { name: 'Xem vận đơn liên quan', exact: true })).toHaveAttribute('href', personalSupportShipmentPath);
    await resolveShipmentTicket(browser, target, ticket, 'Read-only support context verification');
    expect(writes.splice(0)).toEqual(['/api/v1/customer/support-tickets', '/api/v1/customer/support-tickets/' + ticket + '/replies', '/api/v1/customer/support-tickets/' + ticket + '/acknowledgements']);
    await captureSupportViewports(target, 'personal-shipment-support-closed-real');
    const deniedRead = target.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname.startsWith('/api/v1/') && new URL(r.url()).pathname.endsWith('/shipments/' + foreign));
    await target.goto('/personal/support?new=1&shipment=' + foreign); expect((await deniedRead).status()).toBe(404);
    await expect(target.getByRole('alert')).toContainText('Không xác nhận được quyền truy cập vận đơn');
    await target.getByLabel('Tiêu đề', { exact: true }).fill('Synthetic foreign shipment denial'); await target.getByLabel('Mô tả vấn đề').fill('No ticket may be created for this foreign binding');
    await expect(target.getByRole('button', { name: 'Gửi yêu cầu hỗ trợ', exact: true })).toBeDisabled();
    const reload = target.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname.startsWith('/api/v1/') && new URL(r.url()).pathname.endsWith('/shipments/' + own));
    await target.goto(personalSupportShipmentPath); const after = await reload; expect(after.status()).toBe(200); expect(await after.json()).toEqual(snapshot);
    expect(writes).toEqual([]);
  } finally {
    target.off('request', observe);
    try { await target.goto('/personal'); const logout = target.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/customer-auth/logout' && r.request().method() === 'POST'); await target.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); expect((await logout).status()).toBe(204); } finally { await customer.close(); }
  }
});

test('Business shipment ticket completes the real Agent lifecycle and denies a foreign Personal binding', async ({ browser }) => {
  const own = businessSupportShipmentPath.split('/').at(-1)!, foreign = personalSupportShipmentPath.split('/').at(-1)!, base = businessSupportShipmentPath.split('/shipments/')[0];
  expect(base).toMatch(/^\/merchant\/[0-9a-f-]{36}$/); expect(own).toMatch(/^[0-9a-f-]{36}$/); expect(foreign).toMatch(/^[0-9a-f-]{36}$/);
  const merchant = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), target = await merchant.newPage(), writes: string[] = [];
  const observe = (request: import('@playwright/test').Request) => { if (['POST', 'PUT', 'PATCH', 'DELETE'].includes(request.method()) && !new URL(request.url()).pathname.includes('/customer-auth/')) writes.push(new URL(request.url()).pathname); };
  try {
    await target.goto('/login'); await target.getByLabel('Email đã xác minh').fill('browser-staff@example.invalid'); await target.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await target.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(target.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    target.on('request', observe);
    const ownRead = target.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname.startsWith('/api/v1/') && new URL(r.url()).pathname.endsWith('/shipments/' + own));
    await target.goto(base + '/support?view=tickets&shipment=' + own); const before = await ownRead; expect(before.status()).toBe(200); const snapshot = await before.json();
    await target.getByRole('button', { name: 'Tạo Ticket', exact: true }).click(); await target.getByLabel('Tiêu đề', { exact: true }).fill('Synthetic Business shipment context'); await target.getByLabel('Nội dung', { exact: true }).fill('Read-only current organization context verification');
    await expect(target.getByRole('button', { name: 'Gửi yêu cầu', exact: true })).toBeEnabled();
    await captureSupportViewports(target, 'business-shipment-support-context-real');
    const organization = base.split('/').at(-1)!, createPath = '/api/v1/merchant-organizations/' + organization + '/support-tickets';
    const created = target.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === createPath);
    await target.getByRole('button', { name: 'Gửi yêu cầu', exact: true }).click(); const createResponse = await created; expect(createResponse.status()).toBe(201); expect(await createResponse.json()).toMatchObject({ kind: 'SHIPMENT', shipmentId: own, organizationId: organization, version: 1 });
    await expect(target.getByRole('heading', { name: 'Chi tiết Ticket', exact: true })).toBeVisible(); const ticket = new URL(target.url()).searchParams.get('ticket')!; expect(ticket).toMatch(/^[0-9a-f-]{36}$/);
    await expect(target.getByRole('link', { name: 'Xem vận đơn liên quan', exact: true })).toHaveAttribute('href', businessSupportShipmentPath);
    await resolveShipmentTicket(browser, target, ticket, 'Read-only current organization context verification', organization);
    expect(writes.splice(0)).toEqual([createPath, createPath + '/' + ticket + '/acknowledgements']);
    await captureSupportViewports(target, 'business-shipment-support-closed-real');
    const deniedRead = target.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname.startsWith('/api/v1/') && new URL(r.url()).pathname.endsWith('/shipments/' + foreign));
    await target.goto(base + '/support?view=tickets&shipment=' + foreign); expect((await deniedRead).status()).toBe(404);
    await expect(target.locator('.os-context [role=alert]')).toBeVisible(); await expect(target.getByRole('button', { name: 'Tạo Ticket', exact: true })).toHaveCount(0); await expect(target.getByRole('button', { name: 'Gửi yêu cầu', exact: true })).toHaveCount(0);
    const reload = target.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname.startsWith('/api/v1/') && new URL(r.url()).pathname.endsWith('/shipments/' + own));
    await target.goto(businessSupportShipmentPath); const after = await reload; expect(after.status()).toBe(200); expect(await after.json()).toEqual(snapshot); expect(writes).toEqual([]);
  } finally {
    target.off('request', observe);
    try { await target.goto('/personal'); const logout = target.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/customer-auth/logout' && r.request().method() === 'POST'); await target.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); expect((await logout).status()).toBe(204); } finally { await merchant.close(); }
  }
});

test('merchant draft uses the real HTTPS API and resolves one lost write', async () => {
  await page.locator('.pw-user summary').click(); await page.locator('.pw-user-dropdown').getByRole('link', { name: 'Hồ sơ Merchant', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Hồ sơ đăng ký Merchant' })).toBeVisible();
  await page.getByRole('button', { name: 'Tạo bản nháp Merchant' }).click();
  await expect(page.getByRole('heading', { name: 'Chi tiết hồ sơ Merchant' })).toBeVisible();
  const applicationId = new URL(page.url()).pathname.split('/').at(-1);
  expect(applicationId).toMatch(/^[0-9a-f-]{36}$/);
  await page.getByLabel('Tên pháp nhân đăng ký').fill('Synthetic browser merchant');
  let writes = 0;
  await page.route('**/api/v1/merchant-applications/*', async route => {
    if (route.request().method() !== 'PUT') { await route.continue(); return; }
    writes++; const committed = await route.fetch({ maxRedirects: 0, maxRetries: 0, timeout: 15000 }); expect(committed.status()).toBe(200); await route.abort('failed');
  });
  await page.getByRole('button', { name: 'Lưu bản nháp' }).click();
  await expect(page.locator('form').filter({ has: page.locator('#application-registeredName') }).getByRole('alert')).toContainText('Chưa xác định');
  await page.getByRole('button', { name: 'Kiểm tra kết quả lưu bản nháp' }).click();
  await expect(page.getByText('Đã lưu bản nháp.', { exact: true })).toBeVisible();
  await expect(page.getByLabel('Tên pháp nhân đăng ký')).toHaveValue('Synthetic browser merchant');
  expect(writes).toBe(1); await page.unroute('**/api/v1/merchant-applications/*');
  await page.getByRole('link', { name: 'Danh sách hồ sơ' }).click();
  await expect(page.getByText('Synthetic browser merchant', { exact: true })).toBeVisible();
});
test('logout and recovery request use the actual verified destination', async () => {
  await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Đăng nhập bằng mật khẩu' })).toBeVisible(); await page.getByRole('link', { name: 'Quên mật khẩu?' }).click(); await page.getByLabel('Email của tài khoản').fill(email); await page.getByRole('button', { name: 'Yêu cầu khôi phục mật khẩu' }).click(); await expect(page).toHaveURL(/\/recover\/otp$/);await expect(page.getByLabel('Mã xác minh 6 chữ số')).toBeVisible();
});
test('recovery confirmation changes the credential with the actual second message', async () => {
  await page.getByLabel('Mã xác minh 6 chữ số').fill((await mail(2)).code);await page.getByRole('button',{name:'Tiếp tục',exact:true}).click();await expect(page).toHaveURL(/\/recover\/confirm$/); await expect(page.getByLabel('Mật khẩu mới', { exact: true })).toBeVisible(); expect(new URL(page.url()).hash).toBe(''); await page.getByLabel('Mật khẩu mới', { exact: true }).fill(newPassword); await page.getByLabel('Nhập lại mật khẩu mới').fill(newPassword); await page.getByRole('button', { name: 'Xác nhận mật khẩu mới' }).click(); await expect(page.getByRole('status')).toContainText('Bạn đã đổi mật khẩu thành công!');
  await expect(page).toHaveURL(/\/login$/);
  await expect(page.getByText('Phiên khôi phục chưa hợp lệ hoặc không còn trên trang này.')).toHaveCount(0);
});
test('fresh login rejects the old credential and revoked browser loses its workspace', async () => {
  await secondaryPage.goto('/personal/profile'); await expect(secondaryPage.getByRole('heading', { name: 'Đăng nhập bằng mật khẩu' })).toBeVisible(); await expect(secondaryPage.getByLabel('Tên hiển thị trong hồ sơ')).toHaveCount(0);
  await expect(page).toHaveURL(/\/login$/); await login(page, originalPassword); await expect(page.getByRole('alert')).toContainText('Email hoặc mật khẩu chưa đúng'); await login(page, newPassword); await expect(page.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible(); await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Đăng nhập bằng mật khẩu' })).toBeVisible();
});
test('unknown email and invalid proof do not fabricate account activation', async () => {
  await page.goto('/recover'); await page.getByLabel('Email của tài khoản').fill('unknown-browser@example.invalid'); await page.getByRole('button', { name: 'Yêu cầu khôi phục mật khẩu' }).click(); await expect(page).toHaveURL(/\/recover\/otp$/);await expect(page.getByLabel('Mã xác minh 6 chữ số')).toBeVisible();
  await page.goto('/verify-email#proofId=20000000-0000-4000-8000-000000000001&proof=' + 'A'.repeat(43)); await page.getByRole('button', { name: 'Xác nhận email của tôi' }).click(); await expect(page.getByRole('alert')).toContainText('không còn hiệu lực'); await expect(page.getByText('Email đã được xác minh.', { exact: true })).toHaveCount(0);
});

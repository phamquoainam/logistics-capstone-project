import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';

// Synthetic intercepted UI contracts only; not real Backend/PG/SMTP acceptance.
const origin = 'https://identity.example.invalid', realm = '20000000-0000-4000-8000-000000000001';
const actor = '10000000-0000-4000-8000-000000000001', target = '10000000-0000-4000-8000-000000000002', other = '10000000-0000-4000-8000-000000000003';
const account = (id: string, name: string) => ({ id, username: 'fixture.' + id.slice(-1), displayName: name, email: 'synthetic-person@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role: 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] });
// Drain static asset handlers before Playwright disposes their API responses.
test.afterEach(async ({ context }) => { await context.unrouteAll({ behavior: 'wait' }); });
async function fixture(context: BrowserContext, option: { dashboardOnly?: boolean; lost?: boolean; stale?: boolean; lastAdmin?: boolean; detailDenied?: boolean; pending?: boolean } = {}) {
  const calls: { path: string; method: string; body: string | null; key?: string; version?: string }[] = [];
  const applied = new Set<string>();
  let row = account(target, 'Nhân viên thử nghiệm'), lost = option.lost;
  if (option.pending) row = { ...row, status: 'PENDING_ACTIVATION', emailVerified: false };
  const me = { ...account(actor, 'Quản trị Identity thử nghiệm'), ...(option.dashboardOnly ? { grants: [{ role: 'ADMIN_DASHBOARD_READ', scopeType: 'IDENTITY', scopeId: realm }] } : {}) };
  await context.route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url());
    if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    calls.push({ path: url.pathname + url.search, method: request.method(), body: request.postData(), key: request.headers()['idempotency-key'], version: request.headers()['if-match'] });
    const json = (value: unknown, status = 200, version?: number, location?: string) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ...(version ? { ETag: '"v' + version + '"' } : {}), ...(location ? { Location: location } : {}) }, body: JSON.stringify(value) });
    if (url.pathname === '/api/v1/auth/csrf') return json({ csrfToken: 'synthetic-identity-csrf-challenge' });
    if (url.pathname === '/api/v1/auth/refresh') return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: me });
    if (url.pathname === '/api/v1/auth/me') return json(me);
    if (url.pathname === '/api/v1/auth/logout') return route.fulfill({ status: 204 });
    expect(request.headers().authorization).toBe('Bearer ' + 'a'.repeat(128));
    if (option.dashboardOnly) return json({ code: 'AUTHORITY_REQUIRED' }, 403);
    if (url.pathname === '/api/v1/admin/roles') return json({ items: [{ code: 'IDENTITY_MANAGEMENT', description: 'Registered Identity Realm account management' }] });
    if (url.pathname === '/api/v1/admin/scopes') return json({ items: [{ id: realm, type: 'IDENTITY', displayName: 'SYSTEM thử nghiệm' }] });
    if (url.pathname === '/api/v1/admin/users' && request.method() === 'POST') {
      if (lost) { lost = false; return route.abort('connectionreset'); }
      return json({ ...account(other, 'Tài khoản mới'), ...request.postDataJSON(), status: 'PENDING_ACTIVATION', emailVerified: false }, 201, 1, '/api/v1/admin/users/' + other);
    }
    if (url.pathname === '/api/v1/admin/users/' + target + '/invitation') {
      const key = request.headers()['idempotency-key'];
      if (!applied.has(key)) { row = { ...row, version: row.version + 1 }; applied.add(key); }
      if (lost) { lost = false; return route.abort('connectionreset'); }
      return json({ message: 'If eligible, instructions will be sent.' }, 202);
    }
    if (url.pathname === '/api/v1/admin/users') return json(url.searchParams.has('cursor') ? { items: [account(other, 'Tài khoản trang sau')], nextCursor: null } : { items: [row], nextCursor: 'synthetic_cursor_page_2' });
    if (url.pathname === '/api/v1/admin/users/' + target) return option.detailDenied ? json({ code: 'ACCOUNT_NOT_ACCESSIBLE' }, 404) : json(row, 200, row.version);
    if (url.pathname.endsWith('/disable') || url.pathname.endsWith('/reactivate')) {
      if (option.stale) return json({ code: 'PRECONDITION_STALE', message: 'private diagnostic' }, 412);
      if (option.lastAdmin) return json({ code: 'LAST_ADMIN_PROTECTED' }, 409);
      const key = request.headers()['idempotency-key'];
      if (!applied.has(key)) { row = { ...row, status: url.pathname.endsWith('/disable') ? 'DISABLED' : 'ACTIVE', version: row.version + 1 }; applied.add(key); }
      if (lost) { lost = false; return route.abort('connectionreset'); }
      return json(row, 200, row.version);
    }
    return json({ code: 'UNEXPECTED_ROUTE' }, 503);
  });
  return calls;
}
test('IAM workspace uses real catalog contract and cursor pagination without Dashboard authority', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin/security/staff');
  await expect(page.getByRole('heading', { name: 'Danh bạ tài khoản IAM' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm', exact: true })).toBeVisible();
  await expect(page.getByText('synthetic-person@example.invalid', { exact: true })).toHaveCount(0);
  await page.getByLabel('Tìm trong trang hiện tại').fill('không khớp'); await expect(page.getByText('Không có kết quả trong trang hiện tại.', { exact: false })).toBeVisible();
  await page.getByRole('button', { name: 'Trang sau', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Xem Tài khoản trang sau', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Trang trước', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm', exact: true })).toBeVisible();
  expect(calls.some(call => call.path.includes('cursor=synthetic_cursor_page_2'))).toBe(true);
  expect(calls.some(call => call.path.includes('/dashboard'))).toBe(false);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
for (const status of [403, 404, 503]) {
  test(`Dashboard context ${status} preserves authenticated IAM navigation and allows retry`, async ({ page, context }) => {
    const calls = await fixture(context);
    let reads = 0;
    await context.route(origin + '/api/v1/admin/dashboard/context', route => {
      reads++;
      return route.fulfill({ status, contentType: 'application/json', body: JSON.stringify({ code: status === 403 ? 'ACCESS_DENIED' : 'SERVICE_UNAVAILABLE' }) });
    });
    await page.goto(origin + '/admin/security/staff');
    await expect(page.getByRole('heading', { name: 'Danh bạ tài khoản IAM', exact: true })).toBeVisible();
    await page.getByRole('link', { name: /ArgoPost.*INTERNAL WEB APPLICATION/ }).click();
    await expect(page).toHaveURL(origin + '/admin');
    await expect(page.getByRole('heading', { name: status === 403 ? 'Chưa có quyền xem dữ liệu điều hành' : 'Chưa tải được dữ liệu điều hành', exact: true })).toBeVisible();
    await expect(page.getByText('Phiên đã xác thực', { exact: true })).toBeVisible();
    await expect(page.getByText('Chưa xác thực', { exact: true })).toHaveCount(0);
    await page.getByRole('button', { name: 'Làm mới', exact: true }).click();
    await expect.poll(() => reads).toBe(2);
    await expect(page.getByRole('heading', { name: status === 403 ? 'Chưa có quyền xem dữ liệu điều hành' : 'Chưa tải được dữ liệu điều hành', exact: true })).toBeVisible();
    await page.getByText('Nhân sự & Bảo mật', { exact: true }).click();
    await page.getByRole('link', { name: 'Nhân sự & Truy cập', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Danh bạ tài khoản IAM', exact: true })).toBeVisible();
    expect(calls.some(call => /\/dashboard(?:\?|$)/.test(call.path))).toBe(false);
  });
}

test('Dashboard context 401 clears the session and redirects to login', async ({ page, context }) => {
  await fixture(context);
  await context.route(origin + '/api/v1/admin/dashboard/context', route => route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ code: 'SESSION_INVALID' }) }));
  await page.goto(origin + '/admin');
  await expect(page).toHaveURL(origin + '/admin/login');
  await expect(page.getByText('Phiên đã xác thực', { exact: true })).toHaveCount(0);
});

test('explicit lock and unlock use the versioned target; UI shows committed current state', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin/security/staff');
  await page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm' }).click();
  await page.getByLabel('Lý do bắt buộc').fill('Khóa theo yêu cầu thử nghiệm');
  await page.getByRole('button', { name: 'Xác nhận khóa tài khoản' }).click();
  await expect(page.getByRole('status')).toContainText('Máy chủ đã xác nhận');
  await expect(page.getByRole('heading', { name: 'Mở lại tài khoản' })).toBeVisible();
  const command = calls.find(call => call.path.endsWith('/disable'))!; expect(command.version).toBe('"v1"'); expect(command.key).toMatch(/^[a-f0-9-]{36}$/); expect(JSON.parse(command.body!)).toEqual({ reason: 'Khóa theo yêu cầu thử nghiệm' });
  await page.getByLabel('Lý do bắt buộc').fill('Mở lại theo yêu cầu thử nghiệm'); await page.getByRole('button', { name: 'Xác nhận mở tài khoản' }).click();
  await expect(page.getByRole('status')).toContainText('Đang hoạt động');
  await expect(page.getByRole('heading', { name: 'Khóa tài khoản', exact: true })).toBeVisible();
  expect(calls.find(call => call.path.endsWith('/reactivate'))?.version).toBe('"v2"');
});
test('lost outcome locks the input and explicit retry preserves the original command', async ({ page, context }) => {
  const calls = await fixture(context, { lost: true }); await page.goto(origin + '/admin/security/staff');
  await page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm' }).click(); await page.getByLabel('Lý do bắt buộc').fill('Lý do được giữ nguyên');
  await page.getByRole('button', { name: 'Xác nhận khóa tài khoản' }).click();
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true })).toBeVisible();
  await expect(page.getByLabel('Lý do bắt buộc')).toBeDisabled();
  expect(calls.filter(call => call.path.endsWith('/disable'))).toHaveLength(1);
  await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Máy chủ đã xác nhận');
  const sent = calls.filter(call => call.path.endsWith('/disable')); expect(sent).toHaveLength(2); expect(sent[0]).toEqual(sent[1]);
});
test('stale version closes obsolete detail and never displays private diagnostic or success', async ({ page, context }) => {
  await fixture(context, { stale: true }); await page.goto(origin + '/admin/security/staff');
  await page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm' }).click(); await page.getByLabel('Lý do bắt buộc').fill('Synthetic reason'); await page.getByRole('button', { name: 'Xác nhận khóa tài khoản' }).click();
  await expect(page.getByRole('alert')).toContainText('Tài khoản đã thay đổi');
  await expect(page.getByLabel('Lý do bắt buộc')).toHaveCount(0); await expect(page.getByText('private diagnostic')).toHaveCount(0); await expect(page.getByRole('status')).toHaveCount(0);
});
test('last-admin denial retains the account and reason without claiming success', async ({ page, context }) => {
  await fixture(context, { lastAdmin: true }); await page.goto(origin + '/admin/security/staff');
  await page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm' }).click(); await page.getByLabel('Lý do bắt buộc').fill('Synthetic protected action'); await page.getByRole('button', { name: 'Xác nhận khóa tài khoản' }).click();
  await expect(page.getByRole('alert')).toContainText('quản trị viên cuối cùng');
  await expect(page.getByLabel('Lý do bắt buộc')).toHaveValue('Synthetic protected action');
  await expect(page.getByRole('status')).toHaveCount(0);
});
test('role catalog deep link uses only canonical catalogs and does not invent Staff grants', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin/security/staff?tab=roles');
  await expect(page.getByRole('heading', { name: 'IDENTITY_MANAGEMENT', exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'SYSTEM thử nghiệm', exact: true })).toBeVisible();
  expect(calls.some(call => call.path.startsWith('/api/v1/admin/users'))).toBe(false);
  expect(calls.some(call => call.method === 'POST')).toBe(true); // Existing refresh only.
  expect(calls.filter(call => call.method !== 'GET').every(call => call.path === '/api/v1/auth/refresh')).toBe(true);
});
test('Dashboard account cannot enter IAM by URL and unavailable governance tabs request no private sources', async ({ page, context }) => {
  const calls = await fixture(context, { dashboardOnly: true }); await page.goto(origin + '/admin/security/staff');
  await expect(page.getByRole('heading', { name: 'Cần quyền quản lý Identity' })).toBeVisible();
  expect(calls.filter(call => call.path.startsWith('/api/v1/admin/'))).toHaveLength(0);
});
test('provisioning requires an explicit same-realm IAM grant and does not call other onboarding endpoints', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin/security/staff?tab=provisioning');
  await expect(page.getByRole('heading', { name: 'Cấp tài khoản quản trị IAM', exact: true })).toBeVisible();
  await page.getByLabel('Tên đăng nhập', { exact: true }).fill('synthetic.new'); await page.getByLabel('Tên hiển thị', { exact: true }).fill('Tài khoản mới'); await page.getByLabel('Email nhận lời mời', { exact: true }).fill('new@example.invalid');
  await page.screenshot({ path: '../../../.demo/iam-onboarding/provisioning-desktop.png', fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: '../../../.demo/iam-onboarding/provisioning-mobile.png', fullPage: true });
  const submit = page.getByRole('button', { name: 'Xác nhận cấp tài khoản IAM', exact: true }); await expect(submit).toBeDisabled();
  expect(calls.filter(call => call.path.startsWith('/api/v1/admin/') && call.method !== 'GET')).toHaveLength(0);
  await page.getByRole('checkbox').check(); await submit.click();
  await expect(page.getByRole('status')).toContainText('Chờ kích hoạt'); await expect(page.getByRole('status')).toContainText('chưa xác nhận email đã được gửi');
  const command = calls.find(call => call.path === '/api/v1/admin/users' && call.method === 'POST')!;
  expect(JSON.parse(command.body!)).toEqual({ username: 'synthetic.new', displayName: 'Tài khoản mới', email: 'new@example.invalid', grants: [{ role: 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] }); expect(command.version).toBeUndefined();
  expect(calls.some(call => /admin-invitations|staff|bootstrap/.test(call.path))).toBe(false);
  await page.getByRole('link', { name: 'Danh bạ IAM', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm', exact: true })).toBeVisible();
});
test('lost provisioning response freezes the exact input and retries only the same request', async ({ page, context }) => {
  const calls = await fixture(context, { lost: true }); await page.goto(origin + '/admin/security/staff?tab=provisioning');
  await page.getByLabel('Tên đăng nhập', { exact: true }).fill('synthetic.new'); await page.getByLabel('Tên hiển thị', { exact: true }).fill('Tài khoản mới'); await page.getByLabel('Email nhận lời mời', { exact: true }).fill('new@example.invalid'); await page.getByRole('checkbox').check(); await page.getByRole('button', { name: 'Xác nhận cấp tài khoản IAM', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu cấp tài khoản', exact: true })).toBeVisible();
  await expect(page.getByLabel('Tên đăng nhập', { exact: true })).toBeDisabled();
  expect(calls.filter(call => call.path === '/api/v1/admin/users' && call.method === 'POST')).toHaveLength(1);
  await page.getByRole('button', { name: 'Thử lại đúng yêu cầu cấp tài khoản', exact: true }).click(); await expect(page.getByRole('status')).toContainText('Máy chủ đã xác nhận');
  const commands = calls.filter(call => call.path === '/api/v1/admin/users' && call.method === 'POST'); expect(commands).toHaveLength(2); expect(commands[0]).toEqual(commands[1]);
});
test('pending account resends with reason/version and preserves the command after lost acceptance', async ({ page, context }) => {
  const calls = await fixture(context, { pending: true, lost: true }); await page.goto(origin + '/admin/security/staff');
  await page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm' }).click(); await page.getByLabel('Lý do bắt buộc').fill('Gửi lại lời mời thử nghiệm'); await page.getByRole('button', { name: 'Xác nhận gửi lại lời mời', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true })).toBeVisible(); await expect(page.getByLabel('Lý do bắt buộc')).toBeDisabled(); await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click(); await expect(page.getByRole('status').filter({ hasText: 'Máy chủ đã nhận yêu cầu gửi lại lời mời.' })).toContainText('Chưa xác nhận email đã được gửi');
  const commands = calls.filter(call => call.path.endsWith('/invitation')); expect(commands).toHaveLength(2); expect(commands[0]).toEqual(commands[1]); expect(commands[0].version).toBe('"v1"');
});
test('incident and privacy screens keep missing sources honest and mobile layout fits the viewport', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin/security');
  await expect(page.getByRole('heading', { name: 'Sự cố bảo mật', exact: true })).toBeVisible();
  await expect(page.locator('[data-state=UNAVAILABLE]')).toBeVisible();
  await page.getByRole('link', { name: 'Lưu giữ & Legal hold', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Lưu giữ dữ liệu và Legal hold' })).toBeVisible();
  expect(calls.filter(call => call.path.startsWith('/api/v1/admin/'))).toHaveLength(0);
  await page.goto(origin + '/admin/security/staff'); await page.getByRole('button', { name: 'Xem Nhân viên thử nghiệm' }).click();
  await page.screenshot({ path: '../../../.demo/personnel-security-desktop.png', fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: '../../../.demo/personnel-security-mobile.png', fullPage: true });
});

async function workforceSites(context: BrowserContext) {
  await fixture(context);
  const path = '/api/v1/admin/workforce';
  const staff = { accountId: target, displayName: 'Điều phối thử nghiệm', maskedEmail: 'o•••@example.invalid', purpose: 'OPERATIONS', accountStatus: 'ACTIVE', version: 2 };
  const items = ['SITE_READ', 'TRANSFER_INCIDENT_HANDLE', 'TRANSFER_REROUTE', 'PICKUP_RECEIVING_READ', 'PICKUP_RECEIVING_CONFIRM'].map((permission, index) => ({
    id: '40000000-0000-4000-8000-00000000000' + (index + 1), accountId: target, siteId: other, permission,
    state: index === 2 ? 'REVOKED' : 'ACTIVE', version: index === 2 ? 2 : 1,
    effectiveFrom: new Date(Date.now() - 60000).toISOString(), effectiveTo: new Date(Date.now() + 3600000).toISOString(),
  }));
  await context.route(origin + path + '**', async route => {
    const request = route.request();
    expect(request.method()).toBe('GET');
    const name = new URL(request.url()).pathname;
    const headers = { 'Cache-Control': 'no-store' };
    if (name === path) return route.fulfill({ headers, json: { items: new URL(request.url()).searchParams.get('purpose') === 'COURIER' ? [] : [staff], nextCursor: null } });
    if (name === path + '/' + target) return route.fulfill({ headers: { ...headers, ETag: '"v2"' }, json: staff });
    if (name === path + '/' + target + '/sites') return route.fulfill({ headers, json: { items } });
    return route.fallback();
  });
  return staff;
}

test('Workforce prevents duplicate grants and limits the change preview to the selected site', async ({ page, context }) => {
  await workforceSites(context);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(origin + '/admin/security/staff?tab=workforce');
  await page.getByRole('button', { name: 'Chi tiết', exact: true }).click();
  const site = page.locator('#workforce-site');
  const submit = page.getByRole('button', { name: 'Cấp quyền địa điểm', exact: true });
  await page.locator('#workforce-site-reason').fill('Kiểm tra điểm được phân công');
  await site.fill(other);
  await expect(submit).toBeDisabled();
  await expect(page.getByRole('alert')).toContainText('Chưa thể cấp trùng');
  await page.getByLabel('Quyền được cấp').selectOption('TRANSFER_REROUTE');
  await expect(submit).toBeEnabled();
  const unchanged = page.locator('#workforce-grant-unchanged');
  await expect(unchanged).toContainText('Xem địa điểm');
  await expect(unchanged).not.toContainText('Đổi tuyến chuyến trung chuyển');
  await site.fill(realm);
  await expect(unchanged).toHaveCount(0);
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expect(page.locator('#workforce-grant-summary')).toContainText(realm);
});

test('Workforce distinguishes retained grants from usable access after site read revocation', async ({ page, context }) => {
  await workforceSites(context);
  await page.goto(origin + '/admin/security/staff?tab=workforce');
  await page.getByRole('button', { name: 'Chi tiết', exact: true }).click();
  const history = page.getByRole('table', { name: 'Lịch sử quyền địa điểm của Staff' });
  await history.getByRole('row').filter({ hasText: 'Xem địa điểm' }).getByRole('button').click();
  const unchanged = page.locator('#workforce-revoke-unchanged');
  await expect(unchanged).toContainText('Xử lý sự cố chuyến');
  await expect(unchanged).toContainText('Quét và xác nhận hàng lấy về trạm');
  await expect(unchanged).not.toContainText('Đổi tuyến chuyến trung chuyển');
  await expect(unchanged).not.toContainText('Xem địa điểm');
  await expect(page.getByLabel('Lý do thu hồi', { exact: true })).toHaveAccessibleDescription(/cần quyền xem địa điểm/);
  await page.getByRole('button', { name: 'Đóng thu hồi' }).click();
  await expect(unchanged).toHaveCount(0);
});

test('Workforce isolates site changes from the previous staff filter', async ({ page, context }) => {
  await workforceSites(context);
  await page.goto(origin + '/admin/security/staff?tab=workforce');
  await page.getByRole('button', { name: 'Chi tiết', exact: true }).click();
  await page.locator('#workforce-site').fill(other);
  await page.locator('#workforce-site-reason').fill('Ca mới');
  await page.getByRole('combobox', { name: 'Nhóm nghiệp vụ', exact: true }).selectOption('COURIER');
  await expect(page.getByRole('heading', { name: 'Điều phối thử nghiệm' })).toHaveCount(0);
  await expect(page.locator('#workforce-site')).toHaveCount(0);
  await expect(page.getByText('Chưa có Staff phù hợp.', { exact: false })).toBeVisible();
});

test('Workforce previews the specific site, permission and recipient before granting', async ({ page, context }) => {
  await workforceSites(context);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(origin + '/admin/security/staff?tab=workforce');
  await page.getByRole('button', { name: 'Chi tiết', exact: true }).click();
  await page.locator('#workforce-site').fill(realm);
  await page.getByLabel('Quyền được cấp').selectOption('TRANSFER_READ');
  const preview = page.locator('#workforce-grant-summary');
  await expect(preview).toContainText('Điều phối thử nghiệm');
  await expect(preview).toContainText(realm);
  await expect(preview).toContainText('Xem chuyến trung chuyển');
  await expect(page.getByLabel('Lý do cấp quyền')).toHaveAccessibleDescription(/Xem chuyến trung chuyển/);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.locator('#workforce-to').fill('2025-01-01T01:00');
  await expect(page.getByRole('alert')).toContainText('Thời điểm kết thúc');
  await expect(preview).toHaveCount(0);
  await page.locator('#workforce-site').clear();
  await expect(page.getByRole('button', { name: 'Cấp quyền địa điểm', exact: true })).toBeDisabled();
});

test('Workforce displays active and revoked transfer grants without hiding site access or allowing a second revocation', async ({ page, context }) => {
  const staff = await workforceSites(context);
  await page.goto(origin + '/admin/security/staff?tab=workforce');
  await page.getByRole('button', { name: 'Chi tiết', exact: true }).click();
  const history = page.getByRole('table', { name: 'Lịch sử quyền địa điểm của Staff' });
  await expect(history.getByText('Xem địa điểm', { exact: true })).toBeVisible();
  const active = history.getByRole('row').filter({ hasText: 'Xử lý sự cố chuyến' });
  await expect(active.getByRole('button')).toBeEnabled();
  const revoked = history.getByRole('row').filter({ hasText: 'Đổi tuyến chuyến trung chuyển' });
  await expect(revoked).toContainText('Đã thu hồi');
  await expect(revoked.getByRole('button')).toHaveCount(0);
  await expect(page.getByLabel('Quyền được cấp').locator('option[value="TRANSFER_REROUTE"]')).toHaveText('Đổi tuyến chuyến trung chuyển');
  const pickup = history.getByRole('row').filter({ hasText: 'Quét và xác nhận hàng lấy về trạm' });
  await expect(history.getByText('Xem hàng lấy về trạm và biên nhận')).toBeVisible();
  await expect(page.getByLabel('Quyền được cấp').locator('option[value^="PICKUP_RECEIVING_"]')).toHaveCount(0);
  const revoke = pickup.getByRole('button', { name: 'Thu hồi' });
  await expect(revoke).toHaveAccessibleDescription('Quét và xác nhận hàng lấy về trạm ' + other);
  await revoke.click();
  const confirmation = page.locator('#workforce-revoke-summary');
  await expect(page.getByLabel('Lý do thu hồi', { exact: true })).toHaveAccessibleDescription(/Quét và xác nhận hàng lấy về trạm/);
  await expect(confirmation).toContainText(staff.displayName);
  await expect(confirmation).toContainText(other);
  await expect(page.getByRole('button', { name: 'Xác nhận thu hồi', exact: true })).toBeDisabled();
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(confirmation).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Đóng thu hồi' }).click();
  await expect(confirmation).toHaveCount(0);
});

// A lost response must not turn an unrelated receipt into a successful revocation.
for (const scenario of ['denied', 'recovered'] as const) {
  test('Workforce receipt recovery after a lost site revocation is ' + scenario, async ({ context, page }) => {
    await fixture(context);
    const staff = { accountId: target, displayName: 'Synthetic Courier', maskedEmail: 'c•••@example.invalid', purpose: 'COURIER', accountStatus: 'ACTIVE', version: 8 };
    const siteId = '40000000-0000-4000-8000-000000000001';
    const grant = { id: other, accountId: target, siteId, permission: 'SITE_READ', state: 'ACTIVE', effectiveFrom: new Date(Date.now() - 60000).toISOString(), effectiveTo: new Date(Date.now() + 3600000).toISOString(), version: 1 };
    const root = '/api/v1/admin/workforce';
    const writes: string[] = [];
    let lookups = 0;
    await context.route(origin + root + '**', route => {
      const request = route.request(), path = new URL(request.url()).pathname;
      const reply = (json: object, status = 200) => route.fulfill({ status, headers: { 'Cache-Control': 'no-store' }, json });
      if (request.method() === 'POST' && path === root + '/' + target + '/sites/' + other + '/revoke') {
        writes.push(request.headers()['idempotency-key']);
        return route.abort('failed');
      }
      if (path === root + '-commands/' + writes[0]) {
        lookups++;
        if (scenario === 'denied') return reply({ code: 'AUTHORITY_REQUIRED' }, 403);
        if (lookups === 1) return reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
        return reply({ operationId: writes[0], targetId: target, operation: lookups === 2 ? 'GRANT_SITE' : 'REVOKE_SITE', committedVersion: 9, outcome: 'COMMITTED', replayed: lookups !== 3 });
      }
      const current = writes.length ? { ...staff, version: 9 } : staff;
      if (path === root) return reply({ items: [current], nextCursor: null });
      if (path === root + '/' + target) return route.fulfill({ headers: { 'Cache-Control': 'no-store', ETag: '"v' + current.version + '"' }, json: current });
      if (path === root + '/' + target + '/sites') return reply({ items: [writes.length ? { ...grant, state: 'REVOKED', version: 2 } : grant] });
      return reply({}, 404);
    });
    await page.goto(origin + '/admin/security/staff?tab=workforce');
    await page.getByRole('row').filter({ hasText: staff.displayName }).getByRole('button', { name: 'Chi tiết' }).click();
    await page.getByRole('button', { name: 'Thu hồi', exact: true }).click();
    await page.getByLabel('Lý do thu hồi', { exact: true }).fill('Synthetic scope withdrawal');
    await page.getByLabel(/Xác nhận thu hồi quyền/).check();
    await page.getByRole('button', { name: 'Xác nhận thu hồi', exact: true }).click();
    const lookup = page.getByRole('button', { name: 'Kiểm tra kết quả' });
    await lookup.click();
    if (scenario === 'denied') {
      await expect(page.getByRole('alert')).toContainText('không còn quyền');
      await expect(page.getByText(staff.displayName, { exact: true })).toHaveCount(0);
      await expect(page.getByText(siteId, { exact: true })).toHaveCount(0);
      await expect(page.getByLabel('Lý do thu hồi', { exact: true })).toHaveCount(0);
      await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu' })).toHaveCount(0);
    } else {
      await expect(page.getByRole('alert')).toContainText('Không tìm thấy');
      for (let i = 0; i < 2; i++) {
        await lookup.click();
        await expect(page.getByRole('alert')).toContainText('Phản hồi chưa hợp lệ');
        await expect(page.getByText(writes[0], { exact: true })).toBeVisible();
      }
      await lookup.click();
      await expect(page.getByRole('status')).toContainText(writes[0]);
      await expect(lookup).toHaveCount(0);
      const row = page.getByRole('row').filter({ hasText: siteId });
      await expect(row).toContainText('Đã thu hồi');
      await expect(row.getByRole('button')).toHaveCount(0);
    }
    expect(writes).toHaveLength(1);
    expect(lookups).toBe(scenario === 'denied' ? 1 : 4);
  });
}

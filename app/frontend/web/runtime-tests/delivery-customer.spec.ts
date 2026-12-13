import { randomUUID } from 'node:crypto';
import { test, expect, type Request, type Response } from '@playwright/test';
import { observeDeliveryEntry } from './support/delivery-entry';
import { mkdir, writeFile } from 'node:fs/promises';

/** No API fulfilment or seeded business outcomes: the owning Java fixture supplies
 * exact records created by genuine Booking -> Operations -> Commands -> Notice. */
test('completed Customer shipment and notice persist through the real browser with private and public disclosure separated', async ({ browser, page, context }, testInfo) => {
  const origin = new URL(process.env.S003_BROWSER_ORIGIN ?? '').origin;
  const shipment = process.env.S003_DELIVERY_SHIPMENT ?? '';
  const organization = process.env.S003_OPERATIONS_BUSINESS_ORGANIZATION;
  const parcels = (process.env.S003_DELIVERY_PARCELS ?? '').split(',').sort();
  const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
  if (!uuid.test(shipment) || organization && !uuid.test(organization) || parcels.length !== 2 || new Set(parcels).size !== 2 || parcels.some(p => !uuid.test(p))) throw new Error('OWNED_COMPLETED_BROWSER_BINDING_REQUIRED');
  const workspace = organization ? '/merchant/' + organization : '/personal';
  const api = organization ? '/api/v1/merchant-organizations/' + organization : '/api/v1/customer';
  const tracking = api + '/shipments/' + shipment + '/tracking';
  const detail = workspace + '/shipments/' + shipment + '?tab=tracking';

  // Observe, without intercepting requests or retaining the notice identifier.
  const acknowledgements: boolean[] = [];
  const observeAcknowledgement = (request: Request) => {
    if (request.method() !== 'POST') return;
    const url = new URL(request.url());
    if (/\/shipment-notices\/[^/]+\/read$/.test(url.pathname)) {
      acknowledgements.push(url.origin === origin && url.pathname.startsWith(api + '/shipment-notices/')
        && !url.search && request.postData() === null);
    }
  };
  page.on('request', observeAcknowledgement);
  const expectBadge = async (count: number) => {
    const bell = page.getByRole('link', { name: 'Thông báo vận đơn, ' + count.toLocaleString('vi-VN') + ' chưa đọc', exact: true });
    await expect(bell).toBeVisible();
    await expect(bell).toHaveAttribute('href', workspace + '/notifications');
    if (count === 0) await expect(bell.locator('.sn-count')).toHaveCount(0);
    else await expect(bell.locator('.sn-count')).toHaveText(count > 99 ? '99+' : String(count));
  };

  const entry = observeDeliveryEntry(page, origin, api + '/shipments/' + shipment, detail);
  let delivery: Response;
  try {
    await page.goto('/login');
    await page.getByLabel('Email đã xác minh').fill('customer@example.invalid');
    await page.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password');
    entry.signingIn();
    await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(page).toHaveURL(/\/personal/);
    const cookies = await context.cookies();
    expect(cookies.some(c => c.name.includes('customer.refresh') && c.secure && c.httpOnly && c.sameSite === 'Strict')).toBe(true);
    expect(cookies.some(c => c.name.includes('ops.refresh') || c.name.includes('system.refresh'))).toBe(false);

    entry.openingDetail();
    [delivery] = await Promise.all([
      page.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).origin === origin && new URL(r.url()).pathname === tracking && new URL(r.url()).searchParams.get('schemaVersion') === 'PRIVATE_DELIVERY_TRACKING_1'),
      (async () => {
        await page.goto(detail);
        await expect(page.getByRole('heading', { name: organization ? 'Chi tiết vận đơn doanh nghiệp' : 'Chi tiết vận đơn', exact: true })).toBeVisible();
      })(),
    ]);
    expect(delivery.status()).toBe(200);
  } finally {
    try {
      const observation = entry.finish();
      await mkdir(testInfo.outputDir, { recursive: true });
      await writeFile(testInfo.outputPath('delivery-entry-safe.json'), JSON.stringify(observation), { flag: 'wx' });
    } catch {
      console.warn('DELIVERY_ENTRY_SAFE_DIAGNOSTIC_UNAVAILABLE');
    }
  }
  const projection = await delivery.json() as { events: { parcelIds: string[] }[]; completion: { complete: boolean } };
  expect(projection.completion.complete).toBe(true);
  expect(projection.events.flatMap(e => e.parcelIds).sort()).toEqual(parcels);
  const result = page.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' });
  await expect(result.locator('ol>li')).toHaveCount(2);
  await expect(result.getByRole('status')).toContainText('giao đủ tất cả 2 kiện');
  for (const number of [1, 2]) await expect(result.getByText('Kiện ' + number + ' · Đã ghi nhận giao thành công', { exact: true })).toBeVisible();
  const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(journey.locator('ol>li')).not.toHaveCount(0);
  await expect(journey.getByRole('alert')).toHaveCount(0);
  for (const width of [1280, 390]) {
    await page.setViewportSize({ width, height: 900 });
    await expect(result.getByRole('status')).toContainText('giao đủ tất cả 2 kiện');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  const panel = page.getByRole('tabpanel');
  if (organization) {
    const receivedAt = await panel.locator('.om-history time').getAttribute('datetime');
    expect(receivedAt).toBeTruthy();
    await page.getByRole('tab', { name: 'Lấy hàng & Giao hàng', exact: true }).click();
    await expect(panel).toContainText('Không cần bàn giao lại');
    await expect(panel).not.toContainText('In nhãn và dán');
    await expect(panel.locator('time')).toHaveAttribute('datetime', receivedAt!);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  } else {
    await page.getByRole('tab', { name: 'Chứng từ', exact: true }).click();
    await expect(panel.getByRole('heading', { name: 'Nhãn vận chuyển' })).toBeVisible();
    await expect(panel).not.toContainText('Chưa có biên nhận bàn giao');
    await expect(panel.getByRole('link', { name: /POD/ })).toHaveCount(0);
  }
  const [reopened] = await Promise.all([
    page.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).origin === origin
      && new URL(r.url()).pathname === tracking && new URL(r.url()).searchParams.get('schemaVersion') === 'PRIVATE_DELIVERY_TRACKING_1'),
    panel.getByRole('button', { name: 'Xem hành trình và kết quả giao hàng' }).press('Enter'),
  ]);
  expect(reopened.status()).toBe(200);
  const current = await reopened.json() as typeof projection;
  expect(current.completion.complete).toBe(true);
  expect(current.events.flatMap(e => e.parcelIds).sort()).toEqual(parcels);
  await expect(page).toHaveURL(origin + detail);
  await expect(page.getByRole('tab', { name: 'Hành trình', selected: true })).toBeFocused();
  await expect(result.getByRole('status')).toContainText('giao đủ tất cả 2 kiện');
  await expect(journey.locator('ol>li')).not.toHaveCount(0);
  await page.reload(); await expect(result.locator('ol>li')).toHaveCount(2);
  const requestReference = page.getByRole('button', { name: 'Lấy mã tra cứu công khai', exact: true });
  await requestReference.press('Enter');
  const recheckReference = page.getByRole('button', { name: 'Kiểm tra lại mã chia sẻ', exact: true });
  await expect(recheckReference).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(page.getByLabel('Mã tra cứu', { exact: true })).toBeFocused();
  const reference = await page.getByLabel('Mã tra cứu', { exact: true }).inputValue();
  expect(reference).toMatch(/^APT-[0-9a-f]{64}$/);
  const share = await page.getByLabel('Liên kết chia sẻ', { exact: true }).inputValue();
  expect(share).toBe(origin + '/tracking#' + reference);
  if (organization) {
    const [recheck] = await Promise.all([
      page.waitForResponse(r => r.request().method() === 'GET' && r.url() === origin + api + '/shipments/' + shipment + '/tracking-reference'),
      recheckReference.press('Enter'),
    ]);
    expect(recheck.status()).toBe(200);
    expect(recheck.headers()['cache-control']).toContain('no-store');
    await expect(page.getByLabel('Mã tra cứu', { exact: true })).toHaveValue(reference);
    await expect(recheckReference).toBeFocused();
    await expect(page.getByLabel('Liên kết chia sẻ', { exact: true })).toHaveValue(share);
    await expect(result.getByRole('status')).toContainText('giao đủ tất cả 2 kiện');
  }

  await page.getByRole('link', { name: /^Thông báo vận đơn,/ }).click();
  await expect(page.getByRole('heading', { name: 'Thông báo vận đơn', exact: true })).toBeVisible();
  const notice = page.locator('.sn-list>li')
    .filter({ has: page.locator('a[href="' + detail + '"]') })
    .filter({ has: page.getByRole('heading', { name: 'Đã xác nhận giao hàng thành công', exact: true }) });
  await expect(notice).toHaveCount(1); await expect(notice.getByText('Chưa đọc', { exact: true })).toBeVisible();
  const unread = Number((await page.locator('.sn-unread strong').innerText()).replaceAll('.', ''));
  expect(unread).toBeGreaterThan(0);
  await expectBadge(unread);
  // Reopening the same inbox must revalidate the current workspace without marking it read.
  const [inboxResponse] = await Promise.all([
    page.waitForResponse(response => {
      const url = new URL(response.url());
      return response.request().method() === 'GET' && url.origin === origin
        && url.pathname === api + '/shipment-notices' && url.searchParams.get('page') === '0';
    }),
    page.getByRole('link', { name: /^Thông báo vận đơn,/ }).click(),
  ]);
  expect(inboxResponse.status()).toBe(200);
  expect(await inboxResponse.finished()).toBeNull();
  await expect(notice.getByText('Chưa đọc', { exact: true })).toBeVisible();
  await expectBadge(unread);
  expect(acknowledgements).toEqual([]);
  const noticeJourney = notice.getByRole('link', { name: 'Xem hành trình', exact: true });
  const acknowledge = notice.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true });
  // Check what keyboard and screen-reader users encounter on this exact row.
  // The ordinal is local to the inbox, never an internal Shipment identifier.
  const ordinal = await notice.evaluate(item => Array.from(item.parentElement?.children ?? []).indexOf(item) + 1);
  const timestamp = await notice.locator('time').innerText();
  const description = `Thông báo ${ordinal}. Đã xác nhận giao hàng thành công Khả dụng trong ứng dụng từ ${timestamp}`;
  await expect(noticeJourney).toHaveAccessibleDescription(description + ' Chưa đọc');
  await expect(acknowledge).toHaveAccessibleDescription(description + ' Chưa đọc');
  if (organization) {
    await acknowledge.focus();
    await page.keyboard.press('Enter');
  } else {
    await acknowledge.click();
  }
  await expect(notice.getByText('Đã đọc', { exact: true })).toBeVisible();
  await expect(noticeJourney).toBeFocused();
  await expect(noticeJourney).toHaveAccessibleDescription(description + ' Đã đọc');
  await expect(page.locator('.sn-unread strong')).toHaveText((unread - 1).toLocaleString('vi-VN'));
  await expectBadge(unread - 1);
  expect(acknowledgements).toEqual([true]);
  await page.reload(); await expect(notice.getByText('Đã đọc', { exact: true })).toBeVisible();
  await expect(acknowledge).toHaveCount(0);
  await expect(noticeJourney).toHaveAccessibleDescription(description + ' Đã đọc');
  await expectBadge(unread - 1);
  // Bounded passive return-leg diagnosis: no URLs, IDs, bodies, tokens or images.
  const returnStarted = performance.now();
  const requests: { kind: string; startedMs: number; status?: number; elapsedMs?: number; failed?: boolean }[] = [];
  const pending = new WeakMap<Request, number>();
  const requested = (request: Request) => {
    const url = new URL(request.url());
    if (request.method() !== 'GET' || url.origin !== origin || !url.pathname.startsWith('/api/v1/') || requests.length === 24) return;
    const schema = url.searchParams.get('schemaVersion');
    const kind = url.pathname === tracking && ['PRIVATE_DELIVERY_TRACKING_1', 'PRIVATE_LINEHAUL_TRACKING_1', 'PRIVATE_LINEHAUL_TRACKING_2'].includes(schema ?? '') ? schema!
      : url.pathname === api + '/shipments/' + shipment ? 'SHIPMENT' : url.pathname.startsWith('/api/v1/customer-auth/') ? 'AUTH' : 'OTHER_PRIVATE_READ';
    pending.set(request, requests.length); requests.push({ kind, startedMs: Math.round(performance.now() - returnStarted) });
  };
  const responded = (response: import('@playwright/test').Response) => {
    const index = pending.get(response.request());
    if (index !== undefined) { requests[index].status = response.status(); requests[index].elapsedMs = Math.round(performance.now() - returnStarted) - requests[index].startedMs; }
  };
  const failed = (request: Request) => { const index = pending.get(request); if (index !== undefined) requests[index].failed = true; };
  page.on('request', requested); page.on('response', responded); page.on('requestfailed', failed);
  try {
    await notice.getByRole('link', { name: 'Xem hành trình', exact: true }).click();
    await expect(page).toHaveURL(origin + detail); await expect(result.locator('ol>li')).toHaveCount(2);
  } finally {
    page.off('request', requested); page.off('response', responded); page.off('requestfailed', failed);
    try {
      const ui = await page.evaluate(() => {
        const section = document.querySelector('[aria-label="Xác nhận giao hàng đã ghi nhận"]');
        return { present: !!section, busy: section?.getAttribute('aria-busy') ?? null, rows: section?.querySelectorAll('ol>li').length ?? 0, alerts: section?.querySelectorAll('[role="alert"]').length ?? 0 };
      });
      await mkdir(testInfo.outputDir, { recursive: true });
      await writeFile(testInfo.outputPath('delivery-return-safe.json'), JSON.stringify({ scope: organization ? 'BUSINESS' : 'PERSONAL', sameShipmentUrl: page.url() === origin + detail, elapsedMs: Math.round(performance.now() - returnStarted), requests, ui }));
    } catch { console.warn('DELIVERY_RETURN_SAFE_DIAGNOSTIC_UNAVAILABLE'); }
  }

  await expectBadge(unread - 1);
  page.off('request', observeAcknowledgement);
  expect(acknowledgements).toEqual([true]);

  // Revoke the browser session through the real server without dispatching a
  // local logout action. The already-open tab must handle the rejected read.
  await expect(journey.locator('ol>li')).not.toHaveCount(0);
  const logout = await page.evaluate(async () => {
    const options = { credentials: 'same-origin', mode: 'same-origin', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer' } as const;
    const csrf = await fetch('/api/v1/customer-auth/csrf', options);
    if (csrf.status !== 200) throw new Error('CUSTOMER_LOGOUT_CSRF_REQUIRED');
    const { challenge } = await csrf.json();
    if (typeof challenge !== 'string' || !challenge) throw new Error('CUSTOMER_LOGOUT_CHALLENGE_REQUIRED');
    const response = await fetch('/api/v1/customer-auth/logout', {
      ...options, method: 'POST', headers: { 'X-CSRF-Token': challenge },
    });
    return response.status;
  });
  expect(logout).toBe(204);
  expect((await context.cookies()).some(c => c.name.includes('customer.refresh'))).toBe(false);
  const schema = organization ? 'PRIVATE_LINEHAUL_TRACKING_2' : 'PRIVATE_DELIVERY_TRACKING_1';
  const retry = organization
    ? journey.getByRole('button', { name: 'Tải lại hành trình', exact: true })
    : result.getByRole('button', { name: 'Tải lại kết quả giao hàng', exact: true });
  const [denied] = await Promise.all([
    page.waitForResponse(response => {
      const url = new URL(response.url());
      return response.request().method() === 'GET' && url.origin === origin && url.pathname === tracking && url.searchParams.get('schemaVersion') === schema;
    }),
    retry.click(),
  ]);
  expect(denied.status()).toBe(401);
  await expect(page).toHaveURL(origin + '/login');
  await expect(page.getByLabel('Email đã xác minh')).toBeVisible();
  await expect(journey).toHaveCount(0);
  await expect(result).toHaveCount(0);
  await expect(page.getByRole('link', { name: /^Thông báo vận đơn,/ })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Lấy mã tra cứu công khai', exact: true })).toHaveCount(0);
  await expect(page.getByLabel('Mã tra cứu', { exact: true })).toHaveCount(0);
  expect(await page.locator('body').evaluate((body, value) => body.textContent?.includes(value), reference)).toBe(false);

  const anonymous = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });
  try {
    const publicPage = await anonymous.newPage();
    const isLookup = (request: Request) => {
      const url = new URL(request.url());
      return request.method() === 'POST' && url.origin === origin && url.pathname === '/api/v1/public/tracking/lookup';
    };
    const lookupResponse = () => publicPage.waitForResponse(r => isLookup(r.request()));
    const publicRead = lookupResponse();
    await publicPage.goto(share); const raw = await publicRead; expect(raw.status()).toBe(200);
    const publicBody = await raw.json() as { schemaVersion: string; progress: string; milestones: { type: string; occurredAt: string }[]; simulation: boolean };
    expect(Object.keys(publicBody).sort()).toEqual(['milestones', 'progress', 'schemaVersion', 'simulation']);
    expect(publicBody.progress).toBe('DELIVERED');
    expect(publicBody.milestones.at(-1)?.type).toBe('DELIVERY_CONFIRMED');
    for (const event of publicBody.milestones) expect(Object.keys(event).sort()).toEqual(['occurredAt', 'type']);
    const wire = JSON.stringify(publicBody);
    for (const id of [shipment, ...parcels]) expect(wire).not.toContain(id);
    for (const field of ['siteCode', 'parcelIds', 'assignmentId', 'podId', 'serverObjectId', 'price', 'amountVnd']) expect(wire).not.toContain('"' + field + '"');
    await expect(publicPage.getByRole('heading', { name: 'Đã ghi nhận giao hàng thành công', exact: true })).toBeVisible();
    await expect(publicPage.getByText('Nguồn vận hành đã xác nhận giao thành công cho toàn bộ kiện của vận đơn.', { exact: true })).toBeVisible();
    expect((await anonymous.request.get(tracking + '?schemaVersion=PRIVATE_DELIVERY_TRACKING_1')).status()).toBe(401);
    expect((await anonymous.cookies()).some(c => c.name.includes('customer.refresh'))).toBe(false);
    // N01: send a valid, independent reference through the real endpoint.
    // Keep the synthetic lookup out of browser history and test reports.
    const field = publicPage.getByLabel('Mã tra cứu công khai', { exact: true });
    const submit = publicPage.getByRole('button', { name: 'Tra cứu', exact: true });
    const completed = publicPage.getByRole('heading', { name: 'Đã ghi nhận giao hàng thành công', exact: true });
    const missing = 'APT-' + (randomUUID() + randomUUID()).replaceAll('-', '');
    await field.fill(missing);
    const [notFound] = await Promise.all([lookupResponse(), submit.click()]);
    expect(notFound.status()).toBe(404);
    expect(notFound.headers()['cache-control']).toContain('no-store');
    expect(notFound.request().postDataJSON().reference === missing).toBe(true);
    // The UI classifies a 404 by status without consuming the body. Chromium
    // may never finish that network stream for the Playwright response reader.
    // Check the wire payload with the same anonymous, same-origin lookup.
    const absent = await publicPage.evaluate(async reference => {
      const response = await fetch('/api/v1/public/tracking/lookup', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ reference }), credentials: 'omit',
        redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer',
      });
      const body: unknown = await response.json();
      return { status: response.status, noStore: response.headers.get('cache-control')?.includes('no-store'),
        exact: JSON.stringify(body) === JSON.stringify({ code: 'LOOKUP_NOT_FOUND' }) };
    }, missing);
    expect(absent).toEqual({ status: 404, noStore: true, exact: true });
    await expect(publicPage.getByRole('status')).toContainText('Mã tra cứu không hợp lệ');
    await expect(publicPage.getByRole('alert')).toHaveCount(0);
    await expect(completed).toHaveCount(0);
    expect(publicPage.url().includes(missing)).toBe(false);

    // N05: cut connectivity only for this anonymous browser. Retry the original
    // lookup after restoring it, without intercepting or replacing a response.
    await field.fill(reference);
    await anonymous.setOffline(true);
    try {
      const [failed] = await Promise.all([
        publicPage.waitForEvent('requestfailed', request => isLookup(request)),
        submit.click(),
      ]);
      expect(failed.failure()).not.toBeNull();
      await expect(publicPage.getByRole('alert')).toContainText('Chưa tải được nguồn hành trình');
      await expect(publicPage.getByText(/Mã tra cứu không hợp lệ/)).toHaveCount(0);
      await expect(completed).toHaveCount(0);
    } finally {
      await anonymous.setOffline(false);
    }
    const [restored] = await Promise.all([
      lookupResponse(),
      publicPage.getByRole('alert').getByRole('button', { name: 'Thử lại', exact: true }).click(),
    ]);
    expect(restored.status()).toBe(200);
    expect(restored.headers()['cache-control']).toContain('no-store');
    expect(await restored.json()).toEqual(publicBody);
    await expect(publicPage.getByRole('alert')).toHaveCount(0);
    await expect(completed).toBeVisible();
    expect((await anonymous.cookies()).some(c => c.name.includes('customer.refresh'))).toBe(false);

    await publicPage.getByLabel('Mã tra cứu công khai', { exact: true }).fill('AP-SIM-' + shipment.replaceAll('-', ''));
    await publicPage.getByRole('button', { name: 'Tra cứu', exact: true }).click();
    await expect(publicPage.getByRole('status')).toContainText('Mã tra cứu không hợp lệ');
    await expect(publicPage.getByRole('heading', { name: 'Đã ghi nhận giao hàng thành công', exact: true })).toHaveCount(0);
  } finally { await anonymous.close(); }
});

import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { eligibilityFixture, site, parcel, second, shipment } from '../unit-tests/fixtures/destination-delivery-eligibility';
// Explicit intercepted presentation fixtures; not owning producer or genuine runtime acceptance.
const otherSite = '10000000-0000-4000-8000-000000000002';
async function fixture(page: Page, directoryStatus = 200, siteCode = 'TEST-DEST', directory = [siteCode]) {
  const s = { value: eligibilityFixture(), status: 200, directoryStatus, directory, requests: [] as string[], writes: [] as string[] };
  s.value.site.code = siteCode;
  await page.route('**/api/v1/**', async r => {
    const path = new URL(r.request().url()).pathname;
    const reply = (value: unknown, status = 200) => r.fulfill({ status, contentType: 'application/json', body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-eligibility-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: shipment, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: shipment, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path.endsWith('/logout')) return r.fulfill({ status: 204 });
    if (path === '/api/v1/ops/sites' && s.directoryStatus !== 200) return reply({ code: 'ELIGIBILITY_UNAVAILABLE' }, s.directoryStatus);
    if (path === '/api/v1/ops/sites') return reply({ sites: s.directory.map(code => ({ id: code === siteCode ? site : otherSite, code, name: 'Synthetic Destination', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null })) });
    if (path.includes('/delivery-eligibility')) {
      s.requests.push(r.request().url()); if (r.request().method() !== 'GET') s.writes.push(path);
      if (s.status !== 200) return reply({ code: s.status === 401 ? 'SESSION_INVALID' : s.status === 403 ? 'AUTHORITY_REQUIRED' : 'ELIGIBILITY_UNAVAILABLE' }, s.status);
      return reply(path.endsWith('/' + parcel) ? { schemaVersion: s.value.schemaVersion, site: s.value.site, item: s.value.items[0] } : s.value);
    }
    return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 503);
  });
  await page.goto('/ops/delivery-eligibility');
  if (directoryStatus === 200) await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue(siteCode);
  else await expect(page.getByRole('alert')).toContainText('Chưa xác minh được');
  return s;
}
const load = (page: Page) => page.getByRole('button', { name: 'Kiểm tra điều kiện phát', exact: true }).click();
test('eligibility UI reads all decisions and reasons with physical total and readonly exact detail', async ({ page }, testInfo) => {
  const s = await fixture(page); const row = s.value.items[0];
  s.value.items = [{ ...row, status: 'INELIGIBLE', reasons: ['ACTIVE_ASSIGNMENT', 'TERMINAL_DELIVERY'] }, { ...row, parcelId: second, barcode: 'AP-P-' + second.replaceAll('-', ''), status: 'UNKNOWN', reasons: ['RESTRICTION_SOURCE_INCOMPLETE'] }]; s.value.totalHeld = 2;
  await load(page); await expect(page.getByText('Đã có phân công hiện tại', { exact: true })).toBeVisible(); await expect(page.getByText('Đã giao kết thúc', { exact: true })).toBeVisible(); await expect(page.getByText('Chưa xác minh đủ', { exact: true })).toBeVisible();
  await expect(page.getByRole('status')).toContainText('2 kiện đang được TEST-DEST giữ');
  await expect(page.getByRole('button', { name: /Gán Courier|Xuất kiện|Bàn giao/ })).toHaveCount(0);
  await page.screenshot({ path: testInfo.outputPath('eligibility-desktop-fixture.png'), fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await expect(page.getByRole('button', { name: 'Kiểm tra điều kiện phát', exact: true })).toBeInViewport();
  await expect(page.getByRole('button', { name: 'Mở menu nội bộ', exact: true })).toBeVisible();
  // Both the barcode and its current decision must be readable before horizontal scrolling.
  for (const held of s.value.items) {
    const itemRow = page.getByRole('row').filter({ hasText: held.barcode });
    await expect(itemRow.getByText(held.barcode, { exact: true })).toBeInViewport({ ratio: 1 });
    const decision = held.status === 'UNKNOWN' ? 'Chưa xác minh đủ' : 'Chưa đủ điều kiện phát';
    await expect(itemRow.getByText(decision, { exact: true })).toBeInViewport({ ratio: 1 });
    const decisionCell = itemRow.getByRole('cell', { name: decision, exact: true });
    expect(await decisionCell.evaluate(cell => cell.scrollWidth <= cell.clientWidth)).toBe(true);
  }
  await page.screenshot({ path: testInfo.outputPath('eligibility-mobile-fixture.png'), fullPage: true });
  await page.getByRole('button', { name: 'Xem kiện ' + row.barcode, exact: true }).click(); await expect(page.getByRole('region', { name: 'Chi tiết điều kiện phát' })).toBeVisible(); expect(s.requests.at(-1)).toContain('/delivery-eligibility/' + parcel); expect(s.writes).toEqual([]);
});
test('eligibility keeps reasons, route and keyboard detail together without horizontal scrolling', async ({ page }, info) => {
  const s = await fixture(page);
  const first = s.value.items[0];
  s.value.items = [{ ...first, status: 'INELIGIBLE', reasons: ['ACTIVE_ASSIGNMENT', 'TERMINAL_DELIVERY'] }];
  await load(page);
  const results = page.getByRole('region', { name: 'Kết quả kiểm tra điều kiện phát' });
  const row = results.getByRole('row').filter({ hasText: first.barcode });
  const open = row.getByRole('button', { name: 'Xem kiện ' + first.barcode, exact: true });
  for (const width of [1440, 1024, 768, 390, 320]) {
    await page.setViewportSize({ width, height: 900 });
    await expect(results.getByRole('columnheader')).toHaveCount(6);
    await expect(row.getByRole('cell')).toHaveCount(6);
    await expect(row.getByRole('cell', { name: 'ROAD_STANDARD · A2 · D1', exact: true })).toBeVisible();
    expect(await results.evaluate(el => el.scrollWidth <= el.clientWidth && document.documentElement.scrollWidth <= innerWidth), 'width ' + width).toBe(true);
    await expect(row.getByText('Đã có phân công hiện tại', { exact: true })).toBeInViewport({ ratio: 1 });
    await expect(row.getByText('Đã giao kết thúc', { exact: true })).toBeInViewport({ ratio: 1 });
    await expect(open).toBeInViewport({ ratio: 1 });
    expect(await open.evaluate(el => el.getBoundingClientRect().height)).toBeGreaterThanOrEqual(44);
    await page.screenshot({ path: info.outputPath('eligibility-reasons-' + width + '.png'), fullPage: true });
  }
  await results.focus();
  await page.keyboard.press('Tab');
  await expect(open).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('region', { name: 'Chi tiết điều kiện phát' })).toContainText(first.barcode);
  await expect(page.getByRole('heading', { name: 'Chi tiết điều kiện phát' })).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('button', { name: 'Về danh sách' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(open).toBeFocused();
  expect(s.requests.at(-1)).toBe(s.requests[0]);
  expect(s.writes).toEqual([]);
});

test('a departed parcel cannot transfer keyboard focus to a different parcel on return', async ({ page }) => {
  const s = await fixture(page);
  const first = s.value.items[0];
  await load(page);
  const open = page.getByRole('button', { name: 'Xem kiện ' + first.barcode });
  await open.press('Enter');
  const back = page.getByRole('button', { name: 'Về danh sách' });
  await expect(back).toBeVisible();
  s.value.items = [{ ...first, parcelId: second, barcode: 'AP-P-' + second.replaceAll('-', '') }];
  await back.press('Enter');
  await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeFocused();
  await expect(open).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Xem kiện ' + s.value.items[0].barcode })).toBeVisible();
  expect(s.writes).toEqual([]);
});

test('a slow detail response keeps focus on the control the operator moved to', async ({ page }) => {
  const s = await fixture(page);
  await load(page);
  let resume!: () => void;
  const waiting = new Promise<void>(resolve => { resume = resolve; });
  await page.route('**/delivery-eligibility/' + parcel, async route => {
    await waiting;
    await route.fallback();
  });
  const requested = page.waitForRequest(r => new URL(r.url()).pathname.endsWith('/delivery-eligibility/' + parcel));
  await page.getByRole('button', { name: 'Xem kiện ' + s.value.items[0].barcode }).press('Enter');
  await requested;
  const logout = page.getByRole('button', { name: 'Đăng xuất', exact: true });
  try { await logout.focus(); } finally { resume(); }
  await expect(page.getByRole('region', { name: 'Chi tiết điều kiện phát' })).toBeVisible();
  await expect(logout).toBeFocused();
  expect(s.writes).toEqual([]);
});
test('eligibility source unavailable clears earlier decisions and is never a successful empty pool', async ({ page }) => {
  const s = await fixture(page); await load(page); await expect(page.getByRole('cell', { name: 'Đủ điều kiện phát', exact: true })).toBeVisible();
  s.status = 503; await page.getByRole('button', { name: 'Tải lại', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác minh được'); await expect(page.getByRole('table')).toHaveCount(0); await expect(page.getByText('Không có kiện đang được điểm giữ trong phạm vi tìm kiếm đã xác minh.')).toHaveCount(0);
  s.status = 200; s.value.items = []; s.value.totalHeld = 0; await load(page); await expect(page.getByText('Không có kiện đang được điểm giữ trong phạm vi tìm kiếm đã xác minh.')).toBeVisible();
});
test('empty cursor page retains the verified total and can reload the first page', async ({ page }) => {
  const s = await fixture(page);
  const row = s.value.items[0];
  const retained = Array.from({ length: 25 }, (_, i) => {
    const parcelId = '20000000-0000-4000-8000-' + String(i + 1).padStart(12, '0');
    return { ...row, parcelId, barcode: 'AP-P-' + parcelId.replaceAll('-', '') };
  });
  const after = retained.at(-1)!.parcelId;
  Object.assign(s.value, { items: retained, totalHeld: 26, nextAfter: after });
  await load(page);
  await expect(page.getByRole('status')).toContainText('26 kiện đang được TEST-DEST giữ');

  Object.assign(s.value, { items: [], totalHeld: 25, nextAfter: null });
  await page.getByRole('button', { name: 'Trang sau', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('25 kiện đang được TEST-DEST giữ');
  await expect(page.getByText('Không còn kiện ở trang này.', { exact: true })).toBeVisible();
  await expect(page.getByText('Không có kiện đang được điểm giữ trong phạm vi tìm kiếm đã xác minh.')).toHaveCount(0);
  await expect(page.getByRole('table')).toHaveCount(0);
  expect(new URL(s.requests.at(-1)!).searchParams.get('after')).toBe(after);

  s.value.items = retained;
  await page.getByRole('button', { name: 'Về trang đầu', exact: true }).click();
  await expect(page.getByRole('table')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Trang trước', exact: true })).toBeDisabled();
  expect(new URL(s.requests.at(-1)!).searchParams.get('after')).toBeNull();
  expect(s.writes).toEqual([]);
});

test('a contradictory first page clears the decision and never reports a successful empty page', async ({ page }) => {
  const s = await fixture(page);
  await load(page);
  await expect(page.getByRole('table')).toBeVisible();
  s.value.items = [];
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh được');
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByText('Không còn kiện ở trang này.')).toHaveCount(0);
  expect(s.writes).toEqual([]);
});

test('missing parcel detail reloads the applied search without restoring stale eligibility', async ({ page }) => {
  const s = await fixture(page);
  const field = page.getByLabel('Mã kiện', { exact: true });
  const appliedBarcode = s.value.items[0].barcode;
  const editedBarcode = 'AP-P-' + second.replaceAll('-', '');
  await field.fill(appliedBarcode);
  await load(page);
  await expect(page.getByRole('table')).toBeVisible();
  const appliedRequest = s.requests[0];
  expect(new URL(appliedRequest).searchParams.get('parcelId')).toBe(parcel);

  await field.fill(editedBarcode);
  await expect(field).toHaveAccessibleDescription(/Mã vừa nhập chưa được kiểm tra/);
  s.status = 404;
  await page.getByRole('button', { name: 'Xem kiện ' + appliedBarcode, exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Không tìm thấy kiện');
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByRole('region', { name: 'Chi tiết điều kiện phát' })).toHaveCount(0);

  s.status = 200;
  s.value.items = [];
  s.value.totalHeld = 0;
  await page.getByRole('button', { name: 'Tải lại kết quả đã kiểm tra', exact: true }).click();
  await expect(page.getByText('Không có kiện đang được điểm giữ trong phạm vi tìm kiếm đã xác minh.')).toBeVisible();
  expect(s.requests.at(-1)).toBe(appliedRequest);
  await expect(field).toHaveValue(editedBarcode);
  await expect(field).toHaveAccessibleDescription(/Mã vừa nhập chưa được kiểm tra/);
  await field.fill(appliedBarcode);
  await expect(field).not.toHaveAccessibleDescription(/Mã vừa nhập chưa được kiểm tra/);
  await expect(page.getByText(appliedBarcode, { exact: true })).toHaveCount(0);
  expect(s.writes).toEqual([]);
});

test('eligibility permission and session loss remove private decisions and return to login', async ({ page }) => {
  const s = await fixture(page);
  const field = page.getByLabel('Mã kiện', { exact: true });
  await field.fill(s.value.items[0].barcode);
  await load(page);
  await expect(page.getByRole('table')).toBeVisible();
  s.status = 403; await page.getByRole('button', { name: 'Tải lại', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền'); await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Tải lại kết quả đã kiểm tra', exact: true })).toHaveCount(0);
  await expect(field).toHaveValue('');
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Kiểm tra điều kiện phát' })).toBeDisabled();
  await page.getByRole('button', { name: 'Thử lại danh sách điểm' }).click();
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('TEST-DEST');
  expect(s.requests).toHaveLength(2);
  s.status = 401; await load(page); await expect(page.getByRole('heading', { name: 'Đăng nhập Operations', exact: true })).toBeVisible(); await expect(page.getByText(s.value.items[0].barcode, { exact: true })).toHaveCount(0);
});
test('eligibility exact barcode lookup is a locator and malformed source cannot become an eligible row', async ({ page }) => {
  const s = await fixture(page); await page.getByLabel('Mã kiện', { exact: true }).fill(s.value.items[0].barcode); await load(page); await expect(page.getByRole('table')).toBeVisible(); expect(new URL(s.requests[0]).searchParams.get('parcelId')).toBe(parcel);
  s.value.items[0].reasons = ['ACTIVE_ASSIGNMENT']; await page.getByRole('button', { name: 'Tải lại', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác minh được'); await expect(page.getByRole('table')).toHaveCount(0);
});
test('eligibility late read after leaving the screen cannot restore private rows', async ({ page }) => {
  const s = await fixture(page); let release!: () => void, seen!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; }), started = new Promise<void>(resolve => { seen = resolve; });
  await page.route('**/delivery-eligibility?*', async r => { seen(); await gate; await r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(s.value) }); });
  try { await load(page); await started; await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click(); }
  finally { release(); }
  await expect(page.getByRole('heading', { name: 'Tồn kho tại điểm', exact: true })).toBeVisible(); await expect(page.getByText(s.value.items[0].barcode, { exact: true })).toHaveCount(0);
});

test('eligibility failed Site directory can be retried without a fake empty result', async ({ page }) => {
  const s = await fixture(page, 503); await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByText('Bạn chưa có điểm tiếp nhận được phép xem.', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Kiểm tra điều kiện phát', exact: true })).toBeDisabled();
  s.directoryStatus = 200; await page.getByRole('button', { name: 'Thử lại danh sách điểm', exact: true }).click();
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('TEST-DEST'); await load(page);
  await expect(page.getByRole('table')).toBeVisible(); expect(s.writes).toEqual([]);
});

test('empty eligibility directory can be refreshed without issuing a parcel query', async ({ page }) => {
  const s = await fixture(page, 503);
  s.directoryStatus = 200;
  s.directory = [];
  await page.getByRole('button', { name: 'Thử lại danh sách điểm' }).click();
  await expect(page.getByText('Bạn chưa có điểm tiếp nhận được phép xem.')).toBeVisible();
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Kiểm tra điều kiện phát' })).toBeDisabled();
  s.directory = ['TEST-DEST'];
  await page.getByRole('button', { name: 'Tải lại danh sách điểm' }).click();
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('TEST-DEST');
  expect(s.requests).toEqual([]);
  await load(page);
  await expect(page.getByRole('table')).toBeVisible();
  expect(s.writes).toEqual([]);
});

test('denied eligibility detail clears the barcode and requires selection from fresh alternatives', async ({ page }) => {
  const s = await fixture(page);
  const field = page.getByLabel('Mã kiện', { exact: true });
  const directory = page.getByLabel('Điểm giữ', { exact: true });
  const barcode = s.value.items[0].barcode;
  await field.fill(barcode);
  await load(page);
  await expect(page.getByRole('table')).toBeVisible();
  s.directory = ['TEST-DEST', 'SECOND-SITE'];
  s.status = 403;
  await page.getByRole('button', { name: 'Xem kiện ' + barcode, exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
  await expect(field).toHaveValue('');
  await expect(directory).toHaveValue('');
  await expect(directory.getByRole('option', { name: 'TEST-DEST' })).toHaveCount(0);
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Kiểm tra điều kiện phát' })).toBeDisabled();
  await directory.selectOption('SECOND-SITE');
  expect(s.requests).toHaveLength(2);
  s.status = 200;
  s.value.site.code = 'SECOND-SITE';
  s.value.site.id = otherSite;
  s.value.items = [];
  s.value.totalHeld = 0;
  await load(page);
  await expect(page.getByRole('status')).toContainText('0 kiện đang được SECOND-SITE giữ');
  expect(new URL(s.requests[2]).searchParams.has('parcelId')).toBe(false);
  expect(s.requests[2]).toContain('/sites/' + otherSite + '/delivery-eligibility');
  expect(s.writes).toEqual([]);
});

test('changing the holding site clears the previous parcel filter and decisions', async ({ page }) => {
  const s = await fixture(page, 200, 'TEST-DEST', ['TEST-DEST', 'SECOND-SITE']);
  const field = page.getByLabel('Mã kiện', { exact: true });
  await field.fill(s.value.items[0].barcode);
  await load(page);
  await expect(page.getByRole('table')).toBeVisible();
  await page.getByLabel('Điểm giữ', { exact: true }).selectOption('SECOND-SITE');
  await expect(field).toHaveValue('');
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByRole('alert')).toHaveCount(0);
  expect(s.requests).toHaveLength(1);
  expect(s.writes).toEqual([]);
});

test('Final desktop rows expose their detail action without sideways scrolling', async ({ page }) => {
  const s = await fixture(page, 200, 'REROUTE-FINAL-A2');
  const item = s.value.items[0];
  s.value.items = [item, { ...item, parcelId: second, barcode: 'AP-P-' + second.replaceAll('-', '') }]
    .map(value => ({ ...value, status: 'ELIGIBLE', reasons: [], route: { serviceCode: 'ROAD_STANDARD', datasetVersion: 'ARGO-SIM-COVERAGE-1', destinationAreaCode: s.value.site.areaCode } }));
  s.value.totalHeld = 2;
  await load(page);
  const region = page.getByRole('region', { name: 'Kết quả kiểm tra điều kiện phát' });
  await expect(region.getByRole('button')).toHaveCount(2);
  await page.setViewportSize({ width: 1200, height: 900 });
  const layout = await region.evaluate(el => ({ viewport: el.clientWidth, content: el.scrollWidth,
    clipped: [...el.querySelectorAll('tbody button')].filter(b => b.getBoundingClientRect().right > el.getBoundingClientRect().right + 1).length }));
  expect(layout.clipped, JSON.stringify(layout)).toBe(0);
});

test('malformed or ambiguous site metadata is unavailable and never becomes an empty directory or a usable site', async ({ page }) => {
  const s = await fixture(page, 503);
  const row = {
    id: site, code: 'TEST-DEST', name: 'Synthetic Destination', type: 'STATION', state: 'ACTIVE', version: 1,
    capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null,
  };
  for (const sites of [
    [{ ...row, capabilities: ['SITE_READ', ['LINEHAUL_RECEIVING']] }],
    [{ ...row, type: ['STATION'] }],
    [row, { ...row, code: 'OTHER-SITE' }],
  ]) {
    await page.route('**/api/v1/ops/sites', route => route.fulfill({ json: { sites } }), { times: 1 });
    const response = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/ops/sites');
    await page.getByRole('button', { name: 'Thử lại danh sách điểm' }).click();
    expect((await response).status()).toBe(200);
    await expect(page.getByRole('alert')).toContainText('Chưa xác minh được');
    await expect(page.getByLabel('Điểm giữ', { exact: true })).toBeDisabled();
    await expect(page.getByText('Bạn chưa có điểm tiếp nhận được phép xem.')).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Kiểm tra điều kiện phát' })).toBeDisabled();
  }
  expect(s.requests).toEqual([]);
  s.directoryStatus = 200;
  await page.getByRole('button', { name: 'Thử lại danh sách điểm' }).click();
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('TEST-DEST');
  await load(page);
  await expect(page.getByRole('table')).toBeVisible();
  expect(s.writes).toEqual([]);
});

test('an overlong scan cannot show an eligible decision for just its prefix', async ({ page }) => {
  const s = await fixture(page);
  const field = page.getByLabel('Mã kiện', { exact: true });
  const valid = s.value.items[0].barcode;
  await field.pressSequentially(valid + 'a');
  await field.press('Enter');
  await expect(field).toHaveValue(valid + 'a');
  expect(await field.evaluate(input => (input as HTMLInputElement).validity.patternMismatch)).toBe(true);
  expect(s.requests).toEqual([]);
  await expect(page.getByRole('table')).toHaveCount(0);
  await field.fill(valid);
  await field.press('Enter');
  await expect(page.getByRole('table')).toBeVisible();
  expect(s.requests).toHaveLength(1);
  expect(new URL(s.requests[0]).searchParams.get('parcelId')).toBe(parcel);
});

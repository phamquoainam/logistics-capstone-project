import { checkReceiptDenial } from './support/linehaul-denial';
import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';

/** Intercepted UI fixtures only. Genuine native API/PG and runtime acceptance are separate. */
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const site = id(1), driver = id(4), stamp = '2026-12-03T00:00:00Z';
const route = { originSiteId: site, originSiteVersion: 1, destinationSiteId: id(2), destinationCode: 'TEST-DEST', destinationSiteVersion: 1, linkId: id(3), linkVersion: 1, datasetVersion: 'SYNTHETIC-TEST', serviceCode: 'ROAD_STANDARD', originAreaCode: 'TEST-A1', destinationAreaCode: 'TEST-A2', effectiveFrom: stamp, effectiveTo: null };
const trip = { id: id(5), code: 'AP-T-' + id(5).replaceAll('-', ''), version: 1, state: 'ASSIGNED', manifestId: id(6), manifestVersion: 3, route, assignment: { id: id(7), version: 1, driverId: driver, driverDisplayName: 'Synthetic Driver' }, createdAt: stamp, updatedAt: stamp, seal: { id: id(9), manifestVersion: 3, sealedAt: stamp }, items: [{ parcelId: id(10), shipmentId: id(11), barcode: 'AP-P-' + id(10).replaceAll('-', '') }], provenance: 'LOCAL_TEST' };
const summary = { id: trip.id, code: trip.code, version: trip.version, state: trip.state, manifestId: trip.manifestId, manifestVersion: trip.manifestVersion, route, assignment: trip.assignment, createdAt: stamp, updatedAt: stamp, sealId: trip.seal.id, itemCount: 1 };
type State = { received?: boolean; driversAfterCommit?: 403 | 503; tripReads?: number; available: boolean; committed: boolean; canPrepare: boolean; writes: { key: string; body: unknown; match: string }[]; loseFirst: boolean };
async function fixture(page: Page, state: State) {
  await page.route('**/api/v1/**', async r => {
    const url = new URL(r.request().url()), path = url.pathname, method = r.request().method();
    const reply = (value: unknown, status = 200) => r.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-linehaul-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: id(20), expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: id(20), displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: site, code: 'TEST-ORIGIN', name: 'Synthetic Station', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ', 'STATION_INTAKE'], effectiveFrom: stamp, effectiveTo: null }] });
    if (path.endsWith('/transfers/' + trip.id)) state.tripReads = (state.tripReads ?? 0) + 1;
    if (!state.available) return reply({ code: 'AUTHORITY_REQUIRED' }, 403);
    if (path.endsWith('/eligible-manifests')) return reply({ siteId: site, items: [{ id: trip.manifestId, code: 'AP-M-' + trip.manifestId.replaceAll('-', ''), version: 3, route, seal: trip.seal, itemCount: 1 }], total: 1, nextAfter: null });
    if (path.endsWith('/drivers')) {
      const status = state.committed ? state.driversAfterCommit : undefined;
      if (status === 403) state.available = false;
      return status ? reply({ code: status === 403 ? 'AUTHORITY_REQUIRED' : 'TRANSFER_UNAVAILABLE' }, status)
        : reply({ items: [{ accountId: driver, displayName: 'Synthetic Driver', eligibilityRevision: 'a'.repeat(64) }], total: 1, nextAfter: null });
    }
    if (path.includes('/transfer-commands/')) return reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
    if (path.endsWith('/transfers') && method === 'GET') {expect(url.searchParams.get('view')).toBe('LIFECYCLE_2');return reply({ siteId: site, items: state.committed ? [{...summary,...(state.received?{state:'RECEIVED',version:6}: {})}] : [], total: state.committed ? 1 : 0, nextAfter: null, canPrepare: state.canPrepare });}
    if (path.endsWith('/transfers') && method === 'POST') {
      const key = r.request().headers()['idempotency-key'];state.writes.push({ key, body: r.request().postDataJSON(), match: r.request().headers()['if-match'] });
      if (state.loseFirst && state.writes.length === 1) return reply({ code: 'TRANSFER_UNAVAILABLE' }, 503);
      state.committed = true;return reply({ trip, receipt: { operationId: key, targetId: trip.id, operation: 'TRIP_CREATE', committedVersion: 1, outcome: 'COMMITTED', replayed: false } }, 201);
    }
    if (path.endsWith('/transfers/' + trip.id)) return reply(trip);
    return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 404);
  });
}
test('read-only scope renders assigned cargo and never offers planning', async ({ page }) => {
  const state: State = { available: true, committed: true, canPrepare: false, writes: [], loseFirst: false };
  await fixture(page, state);await page.goto('/ops/transfers');
  await expect(page.getByRole('heading', { name: 'Chuyến trung chuyển' })).toBeVisible();await expect(page.getByRole('button', { name: 'Lập chuyến', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Mở ' + trip.code, exact: true }).click();await expect(page.getByRole('cell', { name: trip.items[0].barcode, exact: true })).toBeVisible();
  await expect(page.getByText('Lập chuyến không thay đổi người đang giữ kiện.', { exact: false })).toBeVisible();
  await expect(page.getByText('Kiện vẫn được giữ tại Station.', { exact: false })).toHaveCount(0);
  expect(state.writes).toEqual([]);
});
async function submitNewTrip(page: Page) {
  await page.getByRole('button', { name: 'Lập chuyến', exact: true }).click();
  await page.getByLabel('Manifest đã niêm phong').selectOption(trip.manifestId);
  await page.getByRole('combobox', { name: 'Tài xế', exact: true }).selectOption(driver);
  await page.getByRole('button', { name: 'Tạo và phân công chuyến', exact: true }).click();
}

test('Trip detail remains readable while driver selection is unavailable', async ({ page }) => {
  const state: State = { available: true, committed: true, canPrepare: true, writes: [], loseFirst: false, driversAfterCommit: 503 };
  await fixture(page, state);
  await page.goto('/ops/transfers');
  await page.getByRole('button', { name: 'Mở ' + trip.code, exact: true }).click();
  await expect(page.getByRole('heading', { name: trip.code, exact: true })).toBeVisible();
  await expect(page.getByRole('cell', { name: trip.items[0].barcode, exact: true })).toBeVisible();
  await expect(page.getByText('Chưa thể tải danh sách tài xế để đổi phân công.', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Lưu phân công mới', exact: true })).toBeDisabled();
  expect(state.tripReads).toBe(2);
  expect(state.writes).toEqual([]);
});

test('Trip receipt and committed detail survive driver outage after create', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: false, driversAfterCommit: 503 };
  await fixture(page, state);
  await page.goto('/ops/transfers');
  await submitNewTrip(page);
  await expect(page.getByText('Đã lưu chuyến, phiên bản 1.', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: trip.code, exact: true })).toBeVisible();
  await expect(page.getByRole('cell', { name: trip.items[0].barcode, exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true })).toHaveCount(0);
  expect(state.tripReads).toBe(2);
  expect(state.writes).toHaveLength(1);
});

test('Trip picker denial followed by revoked read clears receipt and cargo', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: false, driversAfterCommit: 403 };
  await fixture(page, state);
  await page.goto('/ops/transfers');
  await submitNewTrip(page);
  await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');
  await expect(page.getByText('Đã lưu chuyến, phiên bản 1.', { exact: true })).toHaveCount(0);
  await expect(page.getByText(trip.items[0].barcode, { exact: true })).toHaveCount(0);
  expect(state.tripReads).toBe(2);
  expect(state.writes).toHaveLength(1);
});

test('unknown outcome recovers and retries with the exact original key body and precondition', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: true };await fixture(page, state);await page.goto('/ops/transfers');
  await page.getByRole('button', { name: 'Lập chuyến', exact: true }).click();await page.getByLabel('Manifest đã niêm phong').selectOption(trip.manifestId);await page.getByRole('combobox', { name: 'Tài xế', exact: true }).selectOption(driver);
  await page.getByRole('button', { name: 'Tạo và phân công chuyến', exact: true }).click();await expect(page.getByRole('button', { name: 'Tra cứu yêu cầu gốc' })).toBeVisible();
  await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc' }).click();await expect(page.getByRole('alert')).toContainText('Chưa thấy biên nhận');await page.getByRole('button', { name: 'Thử lại đúng yêu cầu' }).click();
  await expect(page.getByRole('status')).toContainText('Đã lưu chuyến');await expect(page.getByRole('cell', { name: trip.items[0].barcode, exact: true })).toBeVisible();
  expect(state.writes).toHaveLength(2);expect(state.writes[0]).toEqual(state.writes[1]);expect(state.writes[0].match).toBe('"i0"');expect(state.writes[0].body).toEqual({ manifestId: trip.manifestId, manifestVersion: 3, sealId: trip.seal.id, driverId: driver });
});
test('Trip refresh honors a delayed denial even when the other read failed first', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: false };
  await fixture(page, state);
  await page.goto('/ops/transfers');
  await expect(page.getByRole('button', { name: 'Lập chuyến', exact: true })).toBeVisible();
  const unavailable = page.waitForResponse(r => r.status() === 503 && r.url().endsWith('/transfers/' + trip.id));
  await page.route('**/transfers/' + trip.id, r => r.fulfill({ status: 503, json: { code: 'TRANSFER_UNAVAILABLE' } }));
  await page.route('**/transfers?*', async r => {
    await unavailable;
    await r.fulfill({ status: 403, json: { code: 'AUTHORITY_REQUIRED' } });
  });
  await submitNewTrip(page);
  await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');
  await expect(page.getByText(/Đã lưu chuyến/)).toHaveCount(0);
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Lập chuyến', exact: true })).toHaveCount(0);
  expect(state.writes).toHaveLength(1);
});

test('Trip receipt recovery never offers another write when the subsequent detail is missing', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: true };
  await fixture(page, state);
  await page.route('**/transfer-commands/*', async r => {
    const key = state.writes[0].key;
    expect(r.request().url()).toContain('/transfer-commands/' + key);
    await r.fulfill({ json: { trip, receipt: { operationId: key, targetId: trip.id, operation: 'TRIP_CREATE',
      committedVersion: 1, outcome: 'COMMITTED', replayed: true } } });
  });
  await page.route('**/transfers/' + trip.id, r => r.fulfill({ status: 404, json: { code: 'RESOURCE_NOT_FOUND' } }));
  await page.goto('/ops/transfers');
  await submitNewTrip(page);
  await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc' }).click();
  await expect(page.getByRole('alert')).toContainText('Đã lưu chuyến');
  await expect(page.getByRole('alert')).not.toContainText('Chưa thấy biên nhận');
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu' })).toHaveCount(0);
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeEnabled();
  expect(state.writes).toHaveLength(1);
});

test('Trip list preserves the applied search when a new assignment is acknowledged', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: false };
  await fixture(page, state);
  const queries: (string | null)[] = [];
  page.on('request', r => {
    const url = new URL(r.url());
    if (r.method() === 'GET' && url.pathname.endsWith('/transfers')) queries.push(url.searchParams.get('code'));
  });
  await page.goto('/ops/transfers');
  await page.getByLabel('Mã chuyến').fill(trip.code);
  await page.getByRole('button', { name: 'Lọc', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Lập chuyến', exact: true })).toBeEnabled();
  await submitNewTrip(page);
  await expect(page.getByRole('cell', { name: trip.items[0].barcode, exact: true })).toBeVisible();
  await expect(page.getByLabel('Mã chuyến')).toHaveValue(trip.code);
  expect(queries.slice(-2)).toEqual([trip.code, trip.code]);
  expect(state.writes).toHaveLength(1);
});

test('Trip reassignment hides the former driver after a committed write and failed list refresh', async ({ page }) => {
  const state: State = { available: true, committed: true, canPrepare: true, writes: [], loseFirst: false };
  const replacement = { accountId: id(12), displayName: 'Second Driver', eligibilityRevision: 'b'.repeat(64) };
  const updated = { ...trip, version: 2, assignment: { ...trip.assignment, id: id(13), version: 2,
    driverId: replacement.accountId, driverDisplayName: replacement.displayName } };
  await fixture(page, state);
  await page.route('**/drivers?*', r => r.fulfill({ json: { items: [replacement], total: 1, nextAfter: null } }));
  await page.goto('/ops/transfers');
  await page.getByRole('button', { name: 'Mở ' + trip.code }).click();
  await page.getByLabel('Đổi tài xế').selectOption(replacement.accountId);
  let writes = 0;
  await page.route('**/transfers/' + trip.id + '/assignment', async r => {
    writes++;
    const request = r.request();
    expect(request.method()).toBe('POST');
    expect(request.postDataJSON()).toEqual({ driverId: replacement.accountId });
    await r.fulfill({ json: { trip: updated, receipt: { operationId: request.headers()['idempotency-key'],
      targetId: trip.id, operation: 'TRIP_REASSIGN', committedVersion: 2, outcome: 'COMMITTED', replayed: false } } });
  });
  await page.route('**/transfers/' + trip.id, r => r.fulfill({ json: updated }));
  await page.route('**/transfers?*', r => r.fulfill({ status: 503, json: { code: 'TRANSFER_UNAVAILABLE' } }));
  await page.getByRole('button', { name: 'Lưu phân công mới' }).click();
  await expect(page.getByRole('alert')).toContainText('Đã lưu phân công');
  await expect(page.getByRole('cell', { name: 'Synthetic Driver', exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Lưu phân công mới' })).toHaveCount(0);
  expect(writes).toBe(1);
});

test('Trip driver filter validation keeps the list and supports keyboard correction', async ({ page }) => {
  const state: State = { available: true, committed: true, canPrepare: true, writes: [], loseFirst: false };
  await fixture(page, state);
  await page.goto('/ops/transfers');
  const field = page.getByLabel('ID tài xế', { exact: true });
  await field.fill('khong-dung-id');
  await page.getByRole('button', { name: 'Lọc', exact: true }).click();
  await expect(field).toBeFocused();
  await expect(field).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByRole('alert')).toContainText('ID tài xế');
  await expect(page.getByRole('button', { name: 'Mở ' + trip.code })).toBeVisible();
  await field.fill(driver);
  const filtered = page.waitForResponse(r => new URL(r.url()).searchParams.get('driverId') === driver);
  await field.press('Enter');
  expect((await filtered).status()).toBe(200);
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expect(field).toHaveValue(driver);
  expect(state.writes).toHaveLength(0);
});

test('revoked authority clears Trip and labels without turning unavailability into an empty success', async ({ page }) => {
  const state: State = { available: true, committed: true, canPrepare: false, writes: [], loseFirst: false };await fixture(page, state);await page.goto('/ops/transfers');
  await page.getByRole('button', { name: 'Mở ' + trip.code, exact: true }).click();await expect(page.getByRole('cell', { name: trip.items[0].barcode, exact: true })).toBeVisible();state.available = false;
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');await expect(page.getByText(trip.items[0].barcode, { exact: true })).toHaveCount(0);await expect(page.getByText('Không có chuyến phù hợp.', { exact: true })).toHaveCount(0);
  const origin = page.getByRole('combobox', { name: 'Station', exact: true });
  await expect(origin).toHaveValue('');
  await expect(origin.locator('option')).toHaveCount(1);
  await page.route('**/api/v1/ops/sites', r => r.fulfill({ json: { sites: [] } }));
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  await expect(page.getByText('Chưa có Station trong phạm vi được cấp.', { exact: true })).toBeVisible();
  expect(state.writes).toHaveLength(0);
});

test('mobile Trip detail keeps controls and cargo within the viewport', async ({ page }) => {
  await page.setViewportSize({width:390,height:844});
  await fixture(page,{available:true,committed:true,canPrepare:false,writes:[],loseFirst:false});
  await page.goto('/ops/transfers');
  const list = page.getByRole('table', { name: 'Danh sách chuyến' });
  await expect(list).toBeVisible();
  const headings = await list.getByRole('columnheader').allTextContents();
  const manifestIndex = headings.indexOf('Manifest');
  expect(manifestIndex).toBeGreaterThanOrEqual(0);
  const manifest = list.getByRole('row').nth(1).getByRole('cell').nth(manifestIndex);
  const expectedCode = 'AP-M-' + trip.manifestId.replaceAll('-', '');
  await expect(manifest.locator('code')).toHaveText(expectedCode);
  const index = headings.indexOf('Trạng thái');
  expect(index).toBeGreaterThanOrEqual(0);
  const status = list.getByRole('row').nth(1).getByRole('cell').nth(index);
  const initial = await status.evaluate(cell => {
    const clip = cell.closest('.si-table')!.getBoundingClientRect(), rect = cell.getBoundingClientRect();
    return { left: rect.left, right: rect.right, visibleLeft: clip.left, visibleRight: clip.right };
  });
  expect(initial.left).toBeGreaterThanOrEqual(initial.visibleLeft - 1);
  expect(initial.right).toBeLessThanOrEqual(initial.visibleRight + 1);
  await page.screenshot({ path: test.info().outputPath('trip-list-390.png'), fullPage: true });
  const scrollRegion = list.locator('..');
  expect(await scrollRegion.evaluate(el => el.scrollWidth > el.clientWidth)).toBe(true);
  await scrollRegion.focus();
  await expect(scrollRegion).toBeFocused();
  await page.keyboard.press('ArrowRight');
  await expect.poll(() => scrollRegion.evaluate(el => el.scrollLeft)).toBeGreaterThan(0);
  await page.getByRole('button',{name:'Mở '+trip.code,exact:true}).click();
  await expect(page.getByRole('cell',{name:trip.items[0].barcode,exact:true})).toBeVisible();

  await expect(page.getByRole('region', { name: trip.code }).getByText(expectedCode, { exact: true })).toBeVisible();
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});
test('completed trip list retains current receiving state and links to outbound history instead of reassignment',async({page})=>{
 const s:State={received:true,available:true,committed:true,canPrepare:false,writes:[],loseFirst:false};await fixture(page,s);await page.goto('/ops/transfers');
 await expect(page.getByRole('cell',{name:'Đã tiếp nhận đủ',exact:true})).toBeVisible();
 await expect(page.getByRole('button',{name:'Mở '+trip.code,exact:true})).toHaveCount(0);
 await expect(page.getByRole('link',{name:'Xem bàn giao '+trip.code,exact:true})).toHaveAttribute('href','/ops/handovers');
 expect(s.writes).toHaveLength(0);
});

test('origin site directory can be refreshed after an outage or an empty scope', async ({ page }) => {
  const s: State = { available: true, committed: true, canPrepare: false, writes: [], loseFirst: false };await fixture(page, s);
  let read = 0;
  await page.route('**/api/v1/ops/sites', route => {
    if (++read === 1) return route.fulfill({ status: 503, json: { code: 'TRANSFER_UNAVAILABLE' } });
    if (read === 2) return route.fulfill({ json: { sites: [] } });
    return route.fallback();
  });
  await page.goto('/ops/transfers');
  const reload = page.getByRole('button', { name: 'Tải lại', exact: true });
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(reload).toBeEnabled();
  await reload.click();
  await expect(page.getByText('Chưa có Station trong phạm vi được cấp.', { exact: true })).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  await reload.click();
  await expect(page.getByRole('button', { name: 'Mở ' + trip.code, exact: true })).toBeVisible();
  expect(read).toBe(3);
  expect(s.writes).toHaveLength(0);
});

test('Trip lookup identifies the original receipt even when the saved POST was not a replay', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: true };
  await fixture(page, state);
  await page.route('**/transfer-commands/*', async r => {
    const key = state.writes[0].key;
    expect(r.request().method()).toBe('GET');
    expect(r.request().url()).toContain('/transfer-commands/' + key);
    state.committed = true;
    await r.fulfill({ json: { trip, receipt: { operationId: key, targetId: trip.id, operation: 'TRIP_CREATE',
      committedVersion: 1, outcome: 'COMMITTED', replayed: false } } });
  });
  await page.goto('/ops/transfers');
  await submitNewTrip(page);
  await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc' }).click();
  await expect(page.getByRole('heading', { name: trip.code, exact: true })).toBeVisible();
  await expect(page.getByText(/Đã lưu chuyến, phiên bản 1 · Biên nhận yêu cầu trước/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu' })).toHaveCount(0);
  expect(state.writes).toHaveLength(1);
});

test('unknown reassignment removes stale driver and previous creation receipt until verified recovery', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: false };
  const next = { accountId: id(12), displayName: 'Second Driver', eligibilityRevision: 'b'.repeat(64) };
  const assignment = { id: id(13), version: 2, driverId: next.accountId, driverDisplayName: next.displayName };
  const updated = { ...trip, version: 2, assignment };
  await fixture(page, state);
  await page.route('**/drivers?*', r => r.fulfill({ json: { items: [
    { accountId: driver, displayName: trip.assignment.driverDisplayName, eligibilityRevision: 'a'.repeat(64) }, next,
  ], total: 2, nextAfter: null } }));
  await page.goto('/ops/transfers');
  await submitNewTrip(page);
  const originalReceipt = page.getByText(/Đã lưu chuyến, phiên bản 1/);
  await expect(originalReceipt).toBeVisible();
  await page.getByLabel('Đổi tài xế').selectOption(next.accountId);
  const writes: string[] = [];
  await page.route('**/transfers/' + trip.id + '/assignment', async r => {
    const request = r.request();
    expect(request.method()).toBe('POST');
    expect(request.headers()['if-match']).toBe('"i1"');
    expect(request.postDataJSON()).toEqual({ driverId: next.accountId });
    writes.push(request.headers()['idempotency-key']);
    await r.abort('failed');
  });
  await page.getByRole('button', { name: 'Lưu phân công mới' }).click();
  const recover = page.getByRole('button', { name: 'Tra cứu yêu cầu gốc' });
  await expect(recover).toBeEnabled();
  await expect(originalReceipt).toHaveCount(0);
  await expect(recover).toBeFocused();
  await expect(page.getByText(/Synthetic Driver/)).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Lưu phân công mới' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeDisabled();
  await recover.click();
  await expect(page.getByRole('alert')).toContainText('Chưa thấy biên nhận');
  await expect(page.getByText(/Synthetic Driver/)).toHaveCount(0);
  await page.route('**/transfer-commands/' + writes[0], r => r.fulfill({ json: { trip: updated, receipt: {
    operationId: writes[0], targetId: trip.id, operation: 'TRIP_REASSIGN', committedVersion: 2,
    outcome: 'COMMITTED', replayed: false,
  } } }));
  await page.route('**/transfers/' + trip.id, r => r.fulfill({ json: updated }));
  await page.route('**/transfers?*', r => r.fulfill({ json: {
    siteId: site, items: [{ ...summary, version: 2, assignment }], total: 1, nextAfter: null, canPrepare: true,
  } }));
  await recover.click();
  await expect(page.getByText(/Đã lưu phân công, phiên bản 2 · Biên nhận yêu cầu trước/)).toBeFocused();
  await expect(page.getByRole('cell', { name: next.displayName, exact: true })).toBeVisible();
  await expect(page.getByText(/Đã phân công · Phiên bản 2 · Tài xế Second Driver/)).toBeVisible();
  await expect(recover).toHaveCount(0);
  expect(writes).toHaveLength(1);
  expect(writes[0]).not.toBe(state.writes[0].key);
});

for (const [status, code] of [[404, 'RESOURCE_NOT_FOUND'], [409, 'ROUTE_STALE'], [412, 'PRECONDITION_STALE']] as const) {
  test('reassignment rejection ' + status + ' requires a fresh trip before another assignment', async ({ page }) => {
    const state: State = { available: true, committed: true, canPrepare: true, writes: [], loseFirst: false };
    const replacement = { accountId: id(12), displayName: 'Second Driver', eligibilityRevision: 'b'.repeat(64) };
    await fixture(page, state);
    await page.route('**/drivers?*', r => r.fulfill({ json: { items: [replacement], total: 1, nextAfter: null } }));
    await page.goto('/ops/transfers');
    const open = page.getByRole('button', { name: 'Mở ' + trip.code });
    await open.click();
    await page.getByLabel('Đổi tài xế').selectOption(replacement.accountId);
    let writes = 0;
    await page.route('**/transfers/' + trip.id + '/assignment', r => {
      writes++;
      return r.fulfill({ status, json: { code } });
    });
    await page.getByRole('button', { name: 'Lưu phân công mới' }).click();
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(page.getByText(/Synthetic Driver/)).toHaveCount(0);
    await expect(page.getByLabel('Đổi tài xế')).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu' })).toHaveCount(0);
    await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
    await open.click();
    await expect(page.getByLabel('Đổi tài xế')).toHaveValue('');
    expect(writes).toBe(1);
    expect(state.tripReads).toBe(2);
  });
}

test('Trip clears the site on denial while the other read is pending', async ({ page }) => {
  const state: State = { available: true, committed: false, canPrepare: true, writes: [], loseFirst: false };
  await fixture(page, state);
  await page.goto('/ops/transfers');
  await expect(page.getByRole('button', { name: 'Lập chuyến', exact: true })).toBeVisible();
  await checkReceiptDenial(page, '/transfers', '/transfers/' + trip.id, () => submitNewTrip(page), 'Station');
  await expect(page.getByRole('table')).toHaveCount(0);
  expect(state.writes).toHaveLength(1);
});

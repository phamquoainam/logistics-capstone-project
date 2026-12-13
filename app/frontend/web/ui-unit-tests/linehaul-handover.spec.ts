import { checkReceiptDenial, submitSeal } from './support/linehaul-denial';
import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';

/** Intercepted presentation fixtures only. No Mobile, custody or runtime acceptance evidence. */
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const site = id(1), stamp = '2026-12-04T00:00:00Z', parcel = id(9), barcode = 'AP-P-' + parcel.replaceAll('-', '');
const trip = { id: id(3), code: 'AP-T-' + id(3).replaceAll('-', ''), version: 2, state: 'ASSIGNED', manifestId: id(4), manifestVersion: 3,
  route: { originSiteId: site, originSiteVersion: 1, destinationSiteId: id(2), destinationCode: 'SYNTHETIC-HUB', destinationSiteVersion: 1, linkId: id(5), linkVersion: 1, datasetVersion: 'SYNTHETIC-TEST', serviceCode: 'ROAD_STANDARD', originAreaCode: 'TEST-A1', destinationAreaCode: 'TEST-A2', effectiveFrom: stamp, effectiveTo: null },
  assignment: { id: id(6), version: 2, driverId: id(7), driverDisplayName: 'Synthetic Driver' }, seal: { id: id(8), manifestVersion: 3, sealedAt: stamp }, items: [{ parcelId: parcel, shipmentId: id(10), barcode }], createdAt: stamp, updatedAt: stamp, provenance: 'LOCAL_TEST' };
const secondItem = { parcelId: id(12), shipmentId: id(10), barcode: 'AP-P-' + id(12).replaceAll('-', '') };
type State = { twoParcels?: boolean; secondScanned?: boolean; rerouted?: boolean; received?: boolean; available: boolean; driver: boolean; seal: boolean; parcel: boolean; done: boolean; loseFinal: boolean; unavailableCompletedDetail: boolean; key?: string; writes: { key: string; body: unknown; match: string }[] };
const state = (): State => ({ available: true, driver: false, seal: false, parcel: false, done: false, loseFinal: false, unavailableCompletedDetail: false, writes: [] });
function routeReference(s: State) { return { routeVersion: s.rerouted ? 1 : 0, routeRevisionId: s.rerouted ? id(30) : null }; }
function workspace(s: State) {
  const current = { ...trip, items: s.twoParcels ? [...trip.items, secondItem] : trip.items, version: (s.received ? 7 : s.done ? 3 : 2) + (s.rerouted ? 1 : 0), state: s.received ? 'RECEIVED' : s.done ? 'HANDOVER_CONFIRMED' : 'ASSIGNED', updatedAt: s.received ? '2026-12-04T01:00:00Z' : stamp };
  return { schemaVersion: 'LINEHAUL_HANDOVER_ROUTING_2', trip: current, scans: { sealVerified: s.seal, parcelIds: [...(s.parcel ? [parcel] : []), ...(s.secondScanned ? [secondItem.parcelId] : [])] }, driverConfirmed: s.driver,
    handover: s.done ? { movementId: id(11), tripVersion: s.rerouted ? 4 : 3, confirmedAt: stamp } : null, canHandover: !s.done,
    effectiveRoute: { schemaVersion: 'LINEHAUL_EFFECTIVE_ROUTE_2', tripId: current.id, tripVersion: current.version, assignmentId: current.assignment.id, assignmentVersion: current.assignment.version,
      manifestId: current.manifestId, manifestVersion: current.manifestVersion, sealId: current.seal.id, ...routeReference(s), routeKind: s.rerouted ? 'REROUTED' : 'ORIGINAL', originalDestinationSiteId: trip.route.destinationSiteId,
      effectiveLeg: s.rerouted ? { ...trip.route, destinationSiteId: id(31), destinationCode: 'ALTERNATE-HUB', linkId: id(32) } : trip.route, continuationStatus: s.rerouted ? 'APPROVED' : 'NOT_CAPTURED',
      continuations: s.rerouted ? [{ finalSiteId: trip.route.destinationSiteId, hops: [{ ...trip.route, originSiteId: id(31), linkId: id(33) }] }] : [] } };
}
function result(s: State, key: string, operation: string, replayed = false) {return { workspace: workspace(s), receipt: { operationId: key, targetId: trip.id, operation: 'HANDOVER_OPS_' + operation, committedVersion: workspace(s).trip.version, outcome: 'COMMITTED', replayed } };}
async function fixture(page: Page, s: State, openTrip = true) {
  await page.route('**/api/v1/**', async r => {
    const path = new URL(r.request().url()).pathname, method = r.request().method();
    const reply = (value: unknown, status = 200) => r.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-handover-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: id(20), expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: id(20), displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: site, code: 'TEST-ORIGIN', name: 'Synthetic Station', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ', 'STATION_INTAKE'], effectiveFrom: stamp, effectiveTo: null }] });
    if (!s.available) return reply({ code: 'AUTHORITY_REQUIRED' }, 403);
    if (path.endsWith('/handovers')) {
      expect(new URL(r.request().url()).searchParams.get('view')).toBe('ROUTING_2');
      const { seal, items, provenance, ...head } = workspace(s).trip;expect(provenance).toBe('LOCAL_TEST');
      return reply({ schemaVersion: 'LINEHAUL_HANDOVER_PAGE_ROUTING_2', siteId: site, items: [{ trip: { ...head, sealId: seal.id, itemCount: items.length }, effectiveRoute: workspace(s).effectiveRoute }], total: 1, nextAfter: null, canHandover: true });
    }
    if (path.includes('/handover-commands/')) return s.key && path.endsWith(s.key) ? reply(result(s, s.key, 'CONFIRM', true)) : reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
    if (path.endsWith('/handover')) {expect(new URL(r.request().url()).searchParams.get('view')).toBe('ROUTING_2');return s.done && s.unavailableCompletedDetail ? reply({ code: 'TRANSFER_UNAVAILABLE' }, 503) : reply(workspace(s));}
    if (method === 'POST' && path.endsWith('/handover/scans')) {
      const body = r.request().postDataJSON();s.writes.push({ key: r.request().headers()['idempotency-key'], body, match: r.request().headers()['if-match'] });
      if (body.kind === 'SEAL') s.seal = true;
      else if (s.twoParcels && body.value === secondItem.barcode) s.secondScanned = true;
      else s.parcel = true;
      return reply(result(s, s.writes.at(-1)!.key, 'SCAN'), 201);
    }
    if (method === 'POST' && path.endsWith('/handover/confirmations')) {
      s.key = r.request().headers()['idempotency-key'];s.writes.push({ key: s.key, body: r.request().postDataJSON(), match: r.request().headers()['if-match'] });s.done = true;
      return s.loseFinal ? reply({ code: 'TRANSFER_UNAVAILABLE' }, 503) : reply(result(s, s.key, 'CONFIRM'), 201);
    }
    return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 404);
  });
  if (!openTrip) return;
  await page.goto('/ops/handovers');await page.getByRole('button', { name: 'Mở ' + trip.code, exact: true }).click();
}
async function scanAll(page: Page) {
  await page.getByLabel('Mã quét', { exact: true }).fill(trip.seal.id);await page.getByRole('button', { name: 'Đối chiếu mã đã quét', exact: true }).click();
  await page.getByRole('combobox', { name: 'Loại mã', exact: true }).selectOption('PARCEL');await page.getByLabel('Mã quét', { exact: true }).fill(barcode);await page.getByRole('button', { name: 'Đối chiếu mã đã quét', exact: true }).click();
  await expect(page.getByRole('cell', { name: 'Đã quét', exact: true })).toBeVisible();
}
test('own scan UI waits for independent driver fact before offering final confirmation', async ({ page }) => {
  const s = state();await fixture(page, s);const confirm = page.getByRole('button', { name: 'Xác nhận bàn giao cho tài xế', exact: true });
  await expect(confirm).toBeDisabled();await scanAll(page);await expect(confirm).toBeDisabled();s.driver = true;
  await page.getByRole('button', { name: 'Tải lại xác nhận tài xế', exact: true }).click();await expect(confirm).toBeEnabled();await confirm.click();
  await expect(page.getByRole('heading', { name: 'Biên nhận yêu cầu', exact: true })).toBeVisible();await expect(confirm).toHaveCount(0);
  expect(s.writes.map(w => w.body)).toEqual([{ kind: 'SEAL', value: trip.seal.id, routing: routeReference(s) }, { kind: 'PARCEL', value: barcode, routing: routeReference(s) }, { routing: routeReference(s) }]);expect(s.writes.every(w => w.match === '"i2"')).toBe(true);
});
test('lost final response recovers own receipt and never presents its history as current custody', async ({ page }) => {
  const s = state();s.driver = true;s.loseFinal = true;s.unavailableCompletedDetail = true;await fixture(page, s);await scanAll(page);
  await page.getByRole('button', { name: 'Xác nhận bàn giao cho tài xế', exact: true }).click();await expect(page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true })).toBeVisible();
  await expect(page.getByText('Kiện vẫn được giữ tại Station', { exact: false })).toHaveCount(0);
  await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true }).click();await expect(page.getByRole('heading', { name: 'Biên nhận yêu cầu', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true })).toHaveCount(0);await expect(page.getByRole('alert')).toContainText('chưa khả dụng');
  await expect(page.getByText('Kiện vẫn được giữ tại Station', { exact: false })).toHaveCount(0);await expect(page.getByText('Biên nhận giữ kết quả tại thời điểm ghi nhận', { exact: false })).toBeVisible();
  expect(s.writes.filter(w => Object.keys(w.body as object).length === 1)).toHaveLength(1);
});
test('revoked site clears current workspace without showing a successful empty list', async ({ page }) => {
  const s = state();await fixture(page, s);await expect(page.getByRole('cell', { name: barcode, exact: true })).toBeVisible();s.available = false;
  await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');
  await expect(page.getByText(barcode, { exact: true })).toHaveCount(0);await expect(page.getByText('Không có chuyến trong phạm vi hiện hành.', { exact: true })).toHaveCount(0);await expect(page.getByText('Đang tải dữ liệu hiện hành…', { exact: true })).toHaveCount(0);
  const origin = page.getByRole('combobox', { name: 'Station', exact: true });
  await expect(origin).toHaveValue('');
  await expect(origin.locator('option')).toHaveCount(1);
  await page.route('**/api/v1/ops/sites', r => r.fulfill({ json: { sites: [] } }));
  await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();
  await expect(page.getByText('Chưa có Station trong phạm vi được cấp.', { exact: true })).toBeVisible();
  expect(s.writes).toHaveLength(0);
});
test('handover controls and exact cargo stay inside a 390px viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });await fixture(page, state());await expect(page.getByLabel('Mã quét', { exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});

test('received trip shows original outbound evidence without another handover or current-driver custody claim', async ({ page }) => {
  const s=state();s.done=true;s.received=true;s.driver=true;await fixture(page,s);
  await expect(page.getByRole('cell',{name:'Đã tiếp nhận đủ',exact:true})).toBeVisible();
  await expect(page.getByText('Phiên bản bàn giao gốc 3',{exact:false})).toBeVisible();
  await expect(page.getByText('không xác nhận người đang giữ kiện',{exact:false})).toBeVisible();
  await expect(page.getByRole('button',{name:'Xác nhận bàn giao cho tài xế',exact:true})).toHaveCount(0);
  await expect(page.getByText('Kiện vẫn được giữ tại Station',{exact:false})).toHaveCount(0);
  expect(s.writes).toHaveLength(0);
});

test('approved alternate destination is shown separately and exact route proof accompanies every command', async ({ page }) => {
  const s = state();s.rerouted = true;s.driver = true;await fixture(page, s);
  await expect(page.getByText('Đã điều chỉnh tuyến', { exact: false })).toBeVisible();await expect(page.getByRole('cell', { name: /ALTERNATE-HUB/ })).toBeVisible();
  await expect(page.getByText('Tuyến gốc: TEST-ORIGIN → SYNTHETIC-HUB', { exact: false })).toBeVisible();
  await scanAll(page);await page.getByRole('button', { name: 'Xác nhận bàn giao cho tài xế', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Biên nhận yêu cầu', exact: true })).toBeVisible();
  expect(s.writes).toHaveLength(3);expect(s.writes.every(w => w.match === '\"i3\"' && (w.body as { routing: unknown }).routing && JSON.stringify((w.body as { routing: unknown }).routing) === JSON.stringify(routeReference(s)))).toBe(true);
});

test('the second parcel can be scanned by keyboard without refocusing the field or confirming custody', async ({ page }) => {
  const s = state();
  s.twoParcels = true;
  await fixture(page, s);
  const field = page.getByLabel('Mã quét', { exact: true });
  await field.fill(trip.seal.id);
  await field.press('Enter');
  await expect(page.getByText(/Quét niêm phong của tôi: Đã đối chiếu/)).toBeVisible();
  await page.getByRole('combobox', { name: 'Loại mã', exact: true }).selectOption('PARCEL');
  await field.focus();
  for (const [index, value] of [barcode, secondItem.barcode].entries()) {
    await page.keyboard.type(value);
    await page.keyboard.press('Enter');
    await expect(page.getByRole('cell', { name: 'Đã quét', exact: true })).toHaveCount(index + 1);
    await expect(field).toHaveValue('');
    await expect(field).toBeFocused();
  }
  expect(s.writes.map(w => w.body)).toEqual([
    { kind: 'SEAL', value: trip.seal.id, routing: routeReference(s) },
    { kind: 'PARCEL', value: barcode, routing: routeReference(s) },
    { kind: 'PARCEL', value: secondItem.barcode, routing: routeReference(s) },
  ]);
  await expect(page.getByRole('button', { name: 'Xác nhận bàn giao cho tài xế' })).toBeDisabled();
  expect(s.done).toBe(false);
});

test('handover trip and scan status remain readable alongside the row action on narrow screens', async ({ page }, testInfo) => {
  await fixture(page, state());
  const table = page.getByRole('table', { name: 'Chuyến và bàn giao điểm đi' });
  await expect(page.getByLabel('Mã quét', { exact: true })).toBeVisible();
  for (const width of [390, 320, 480]) {
    await page.setViewportSize({ width, height: 844 });
    await table.evaluate(node => { node.parentElement!.scrollLeft = 0; });
    const action = table.getByRole('button', { name: 'Mở ' + trip.code, exact: true });
    await page.screenshot({ path: testInfo.outputPath('handover-' + width + '.png'), fullPage: true });
    await expect(action).toBeInViewport({ ratio: 1 });
    const bounds = await action.boundingBox();
    expect(bounds!.height).toBeGreaterThanOrEqual(44);
    const status = table.getByRole('cell', { name: 'Chờ bàn giao', exact: true });
    await expect(status).toBeInViewport({ ratio: 1 });
    const code = table.getByText(trip.code, { exact: true });
    await expect(code).toBeInViewport({ ratio: 1 });
    const codeBounds = await code.boundingBox();
    expect(codeBounds!.x + codeBounds!.width).toBeLessThanOrEqual(bounds!.x);
    const cargo = page.getByRole('table', { name: 'Tập kiện dự kiến và kết quả quét của tôi' });
    expect(await cargo.evaluate(node => node.scrollWidth <= node.parentElement!.clientWidth)).toBe(true);
    const edge = await table.evaluate(node => {
      const cells = node.querySelectorAll('thead th');
      return cells[2].getBoundingClientRect().left - cells[5].getBoundingClientRect().left;
    });
    expect(edge).toBeGreaterThanOrEqual(-1);
    const region = page.getByRole('region', { name: 'Danh sách chuyến bàn giao' });
    await region.focus();
    // A positive offset can be the first frame of a keyboard scroll. Wait for
    // the gesture to finish before the next viewport resets the table.
    const gesture = await region.evaluateHandle(element => {
      const progress = { finished: false };
      function settled() {
        if (element.scrollLeft <= 0) return;
        element.removeEventListener('scrollend', settled);
        progress.finished = true;
      }
      element.addEventListener('scrollend', settled);
      return progress;
    });
    await page.keyboard.press('ArrowRight');
    await expect.poll(() => gesture.evaluate(progress => progress.finished)).toBe(true);
    await gesture.dispose();
    await expect.poll(() => region.evaluate(element => element.scrollLeft)).toBeGreaterThan(0);
    await expect(action).toBeInViewport({ ratio: 1 });
    await expect(region).toBeFocused();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
});

test('refresh after scanning leaves focus on navigation when the operator has moved on', async ({ page }) => {
  const s = state();
  await fixture(page, s);
  const nav = page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true });
  await page.route('**/handover/scans*', async route => {
    await nav.focus();
    await route.fallback();
  }, { times: 1 });
  const field = page.getByLabel('Mã quét', { exact: true });
  await field.fill(trip.seal.id);
  await field.press('Enter');
  await expect(page.getByText(/Quét niêm phong của tôi: Đã đối chiếu/)).toBeVisible();
  await expect(nav).toBeFocused();
  expect(s.writes).toHaveLength(1);
});

test('origin site directory can be refreshed after an outage or an empty scope', async ({ page }) => {
  const s = state();await fixture(page, s, false);
  let read = 0;
  await page.route('**/api/v1/ops/sites', route => {
    if (++read === 1) return route.fulfill({ status: 503, json: { code: 'TRANSFER_UNAVAILABLE' } });
    if (read === 2) return route.fulfill({ json: { sites: [] } });
    return route.fallback();
  });
  await page.goto('/ops/handovers');
  const reload = page.getByRole('button', { name: 'Tải lại danh sách', exact: true });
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

test('denied default origin allows only a freshly listed alternate site without automatic trip reads', async ({ page }) => {
  const s = state();
  await fixture(page, s, false);
  const point = (key: string, code: string) => ({ id: key, code, name: code, type: 'STATION', state: 'ACTIVE',
    version: 1, capabilities: ['SITE_READ', 'STATION_INTAKE'], effectiveFrom: stamp, effectiveTo: null });
  const denied = point(id(80), 'DENIED-ORIGIN');
  const allowed = point(site, 'TEST-ORIGIN');
  let directories = 0;
  const reads: string[] = [];
  await page.route('**/api/v1/ops/sites', route => route.fulfill({ json: {
    sites: ++directories === 1 ? [denied, point(id(81), 'OLD-ORIGIN'), allowed] : [denied, allowed],
  } }));
  await page.route('**/api/v1/ops/sites/*/handovers?*', route => {
    const current = new URL(route.request().url()).pathname.split('/').at(-2)!;
    reads.push(current);
    return current === denied.id ? route.fulfill({ status: 403, json: { code: 'AUTHORITY_REQUIRED' } }) : route.fallback();
  });
  await page.goto('/ops/handovers');
  const picker = page.getByRole('combobox', { name: 'Station', exact: true });
  await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');
  await expect(picker).toBeEnabled();
  await expect(picker.locator('option')).toHaveText(['Chọn Station', allowed.code]);
  expect(directories).toBe(2);
  expect(reads).toEqual([denied.id]);
  await picker.selectOption(allowed.code);
  await page.getByRole('button', { name: 'Mở ' + trip.code, exact: true }).click();
  await expect(page.getByRole('cell', { name: barcode, exact: true })).toBeVisible();
  expect(reads).toEqual([denied.id, site]);
  expect(s.writes).toHaveLength(0);
});

test('a mismatched confirmation clock requires a read of the original receipt without a second write', async ({ page }) => {
  const s = state();
  s.driver = true;
  s.rerouted = true;
  await fixture(page, s);
  await scanAll(page);
  await page.route('**/handover/confirmations?*', async route => {
    s.key = route.request().headers()['idempotency-key'];
    s.writes.push({ key: s.key, body: route.request().postDataJSON(), match: route.request().headers()['if-match'] });
    s.done = true;
    const wire = result(s, s.key, 'CONFIRM');
    wire.workspace.handover!.confirmedAt = '2026-12-04T00:00:00.000001Z';
    await route.fulfill({ status: 201, json: wire });
  });
  await page.getByRole('button', { name: 'Xác nhận bàn giao cho tài xế', exact: true }).click();
  const lookup = page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true });
  await expect(lookup).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Biên nhận yêu cầu', exact: true })).toHaveCount(0);
  await expect(page.getByText('Đã bàn giao cho tài xế lúc', { exact: false })).toHaveCount(0);
  await lookup.click();
  await expect(page.getByText('Biên nhận yêu cầu trước', { exact: false })).toContainText(s.key!);
  await expect(page.getByText('Đã bàn giao cho tài xế lúc', { exact: false })).toBeVisible();
  expect(s.writes).toHaveLength(3);
});

test('a pending scan prevents outbound handover until the operator clears or submits it', async ({ page }) => {
  const s = state();
  s.driver = true;
  await fixture(page, s);
  await scanAll(page);
  const confirm = page.getByRole('button', { name: 'Xác nhận bàn giao cho tài xế', exact: true });
  const input = page.getByLabel('Mã quét', { exact: true });
  await expect(confirm).toBeEnabled();
  await input.fill(barcode);
  await expect(confirm).toBeDisabled();
  await expect(input).toHaveAccessibleDescription(/chưa được đối chiếu/);
  await page.getByRole('button', { name: 'Xóa mã đang nhập' }).click();
  await expect(input).toBeFocused();
  await expect(input).toHaveValue('');
  await expect(confirm).toBeEnabled();
  expect(s.writes).toHaveLength(2);
});

test('handover clears a saved receipt on denial while the other read is pending', async ({ page }) => {
  await fixture(page, state());
  await expect(page.getByLabel('Mã quét', { exact: true })).toBeVisible();
  await checkReceiptDenial(page, '/handovers', '/handover', () => submitSeal(page, trip.seal.id), 'Station');
});

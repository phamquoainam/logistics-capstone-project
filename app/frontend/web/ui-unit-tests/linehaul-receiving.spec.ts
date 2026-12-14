import { checkReceiptDenial, submitSeal } from './support/linehaul-denial';
import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import type { RoutedReceivingResult as ReceivingResult, RoutedReceivingWorkspace as ReceivingWorkspace } from '../src/customer/linehaul-receiving';
import type { EffectiveRoute } from '../src/customer/linehaul-route';
import { routedPartialFixture } from '../unit-tests/fixtures/linehaul-routed-receiving';
import { id, site, parcel, second, stamp, receivingFixture, scannedFixture } from '../unit-tests/fixtures/linehaul-receiving';

// Intercepted API presentation tests only, not integrated Mobile/API/PG acceptance.
type State = { missingFirstPage?: boolean; directory?: 'offline' | 'empty' | 'ready'; w: ReceivingWorkspace; denied: boolean; loseConfirm: boolean; currentUnavailable: boolean; beforeArrival: boolean; recoveryMissing: boolean; writes: { key: string; body: Record<string, unknown>; version: string }[]; results: Map<string, ReceivingResult> };
function originalFixture(): ReceivingWorkspace {
  const w = receivingFixture();const e: EffectiveRoute = { schemaVersion: 'LINEHAUL_EFFECTIVE_ROUTE_2', tripId: w.trip.id, tripVersion: w.trip.version, assignmentId: w.trip.assignment.id, assignmentVersion: w.trip.assignment.version, manifestId: w.trip.manifestId, manifestVersion: w.trip.manifestVersion, sealId: w.trip.seal.id, routeKind: 'ORIGINAL', routeVersion: 0, routeRevisionId: null, originalDestinationSiteId: w.trip.route.destinationSiteId, effectiveLeg: structuredClone(w.trip.route), continuationStatus: 'NOT_CAPTURED', continuations: [] };
  return { ...w, schemaVersion: 'LINEHAUL_RECEIVING_ROUTING_2', effectiveRoute: e, arrivalRoute: { ...structuredClone(e), tripVersion: w.arrival.tripVersion } };
}
const state = (): State => ({ w: originalFixture(), denied: false, loseConfirm: false, currentUnavailable: false, beforeArrival: false, recoveryMissing: false, writes: [], results: new Map() });
async function fixture(page: Page, s: State) {
  await page.route('**/api/v1/**', async r => {
    const url = new URL(r.request().url()), path = url.pathname, method = r.request().method();
    const currentSite = s.w.destinationSiteId, currentCode = s.w.effectiveRoute.effectiveLeg.destinationCode;
    if (path.endsWith('/incoming-trips') || path.endsWith('/receiving') || path.includes('/receiving/') || path.includes('/receiving-commands/')) expect(url.searchParams.get('view')).toBe('ROUTING_2');
    const reply = (value: unknown, status = 200) => r.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-receiving-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: id(50), expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: id(50), displayName: 'Synthetic Destination Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites' && s.directory === 'offline') return reply({ code: 'TRANSFER_UNAVAILABLE' }, 503);
    if (path === '/api/v1/ops/sites' && s.directory === 'empty') return reply({ sites: [] });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: currentSite, code: currentCode, name: 'Synthetic Hub', type: 'HUB', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], effectiveFrom: stamp, effectiveTo: null }] });
    if (s.denied) return reply({ code: 'AUTHORITY_REQUIRED' }, 403);
    if (path.includes('/inventory')) {
      const items = s.w.trip.items.filter(i => s.w.destinationHeldParcelIds.includes(i.parcelId)).map(i => ({ ...i, holder: { siteId: currentSite, stationCode: currentCode }, lastCustody: { acceptanceId: id(120), scanId: id(121), occurredAt: '2026-12-03T00:00:00Z', provenance: 'SIMULATION' } }));
      if (path.endsWith('/inventory')) return reply({ siteId: currentSite, items, total: items.length, nextAfter: null });
      const item = items.find(i => path.endsWith(i.parcelId));return item ? reply(item) : reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
    }
    if (path.endsWith('/incoming-trips')) {
      if (s.missingFirstPage) return reply({ schemaVersion: 'LINEHAUL_RECEIVING_PAGE_ROUTING_2', siteId: currentSite, items: [], total: 1, nextAfter: null });
      const { seal, items, provenance, ...head } = s.w.trip;expect(provenance).toBe('LOCAL_TEST');
      const trip = { ...head, ...(s.beforeArrival ? { state: 'IN_TRANSIT', version: 4 } : {}), sealId: seal.id, itemCount: items.length };
      return reply({ schemaVersion: 'LINEHAUL_RECEIVING_PAGE_ROUTING_2', siteId: currentSite, items: [{ trip, effectiveRoute: { ...s.w.effectiveRoute, tripVersion: trip.version } }], total: 1, nextAfter: null });
    }
    if (path.includes('/receiving-commands/')) {const result = s.recoveryMissing ? undefined : s.results.get(path.split('/').at(-1)!);return result ? reply({ ...result, receipt: { ...result.receipt, replayed: true } }) : reply({ code: 'RESOURCE_NOT_FOUND' }, 404);}
    if (path.endsWith('/receiving') && method === 'GET') return s.currentUnavailable ? reply({ code: 'TRANSFER_UNAVAILABLE' }, 503) : reply(s.w);
    if (method !== 'POST') return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 404);
    const body = r.request().postDataJSON() as Record<string, unknown>, key = r.request().headers()['idempotency-key'];
    const operation = path.endsWith('/scans') ? 'SCAN' : path.endsWith('/reconciliations') ? 'RECONCILE' : path.endsWith('/confirmations') ? 'CONFIRM' : null;
    if (!operation) return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 404);
    s.writes.push({ key, body, version: r.request().headers()['if-match'] });
    const prior = s.results.get(key);if (prior) return reply({ ...prior, receipt: { ...prior.receipt, replayed: true } });
    const w = s.w, rec = w.reconciliation;
    if (operation === 'SCAN') {
      const item = w.trip.items.find(i => i.barcode === body.value), seal = body.kind === 'SEAL';
      w.scans.push({ id: id(60 + s.writes.length), kind: body.kind as 'SEAL' | 'PARCEL', value: String(body.value), classification: seal ? body.value === w.trip.seal.id ? 'MATCHED' : 'SEAL_MISMATCH' : item ? 'MATCHED' : 'EXTRA', parcelId: seal ? null : item?.parcelId ?? null, observedAt: stamp });
      const observed = w.scans.at(-1)!;
      if (observed.classification === 'SEAL_MISMATCH' || observed.classification === 'EXTRA') {
        const extraLocator = observed.classification === 'EXTRA' ? observed.value : null;
        if (extraLocator) rec.extraLocators.push(extraLocator);
        rec.discrepancies.push({ id: id(140 + s.writes.length), kind: observed.classification, parcelId: null, extraLocator, state: 'OPEN', recordedAt: stamp });
      }
    }
    if (operation === 'RECONCILE') {
      rec.damagedParcelIds = body.damagedParcelIds as string[];
      rec.discrepancies.push(...rec.damagedParcelIds.map((p, n) => ({ id: id(80 + n), kind: 'DAMAGED' as const, parcelId: p, extraLocator: null, state: 'OPEN' as const, recordedAt: stamp })));
    }
    if (operation === 'CONFIRM') {
      w.trip.version++;w.effectiveRoute.tripVersion = w.trip.version;w.trip.state = 'RECEIVING';w.destinationHeldParcelIds = [parcel];rec.remainingParcelIds = [second];
      rec.discrepancies.push({ id: id(90), kind: 'MISSING', parcelId: second, extraLocator: null, state: 'OPEN', recordedAt: stamp });
      w.receivingReceipts.push({ id: id(91), movementId: id(92), arrivalId: w.arrival.id, tripVersion: w.trip.version, confirmedAt: stamp, items: [{ parcelId: parcel, shipmentId: id(10), scanId: w.scans.find(s => s.parcelId === parcel)!.id, previousCustodyVersion: 2, currentCustodyVersion: 3 }] });
    }
    rec.sealVerified = w.scans.some(s => s.kind === 'SEAL' && s.classification === 'MATCHED');
    rec.validScannedParcelIds = rec.remainingParcelIds.filter(p => !rec.damagedParcelIds.includes(p) && w.scans.some(s => s.parcelId === p && s.classification === 'MATCHED'));
    rec.missingParcelIds = rec.remainingParcelIds.filter(p => !rec.validScannedParcelIds.includes(p) && !rec.damagedParcelIds.includes(p));
    w.canConfirm = rec.sealVerified && rec.validScannedParcelIds.length > 0;
    const result = structuredClone({ workspace: w, receipt: { operationId: key, targetId: w.trip.id, operation: 'RECEIVING_' + operation, committedVersion: w.trip.version, outcome: 'COMMITTED', replayed: false } }) as ReceivingResult;
    s.results.set(key, result);return operation === 'CONFIRM' && s.loseConfirm ? reply({ code: 'TRANSFER_UNAVAILABLE' }, 503) : reply(result, 201);
  });
  await page.goto('/ops/receiving');
}
async function open(page: Page) {const action = page.getByRole('button', { name: 'Mở ' + receivingFixture().trip.code, exact: true });await expect(action).toBeInViewport({ ratio: 1 });await action.click();}
async function scan(page: Page, kind: 'SEAL' | 'PARCEL', value: string) {
  await page.getByRole('combobox', { name: 'Loại mã', exact: true }).selectOption(kind);await page.getByLabel('Mã quét', { exact: true }).fill(value);await page.getByRole('button', { name: 'Đối chiếu mã đã quét', exact: true }).click();
  await expect(page.getByLabel('Mã quét', { exact: true })).toHaveValue('');await expect(page.getByLabel('Mã quét', { exact: true })).toBeFocused();
}
async function scanFirst(page: Page) {const w = receivingFixture();await scan(page, 'SEAL', w.trip.seal.id);await scan(page, 'PARCEL', w.trip.items[0].barcode);}

test('Hub destination requires own scans and shows partial receipt with missing item still unreceived', async ({ page }) => {
  const s = state();await fixture(page, s);await expect(page.getByRole('combobox', { name: /^Điểm tiếp nhận/ })).toHaveValue('TEST-HUB');await open(page);
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 0 kiện hợp lệ', exact: true })).toBeDisabled();await scanFirst(page);
  await page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true }).click();
  await expect(page.getByRole('cell', { name: 'Hiện giữ tại điểm đích', exact: true })).toHaveCount(1);await expect(page.getByRole('cell', { name: 'Chưa nhận', exact: true })).toHaveCount(1);
  await expect(page.getByText('Đã tiếp nhận 1 kiện trong yêu cầu này', { exact: false })).toBeVisible();
  await page.getByText('Lịch sử quét và hồ sơ sai lệch', { exact: true }).click();await expect(page.getByText('Thiếu kiện ·', { exact: false })).toContainText('Còn mở');
  expect(s.writes.map(w => w.body)).toEqual([{ kind: 'SEAL', value: s.w.trip.seal.id, routing: { routeVersion: 0, routeRevisionId: null } }, { kind: 'PARCEL', value: s.w.trip.items[0].barcode, routing: { routeVersion: 0, routeRevisionId: null } }, { scanIds: s.w.scans.map(s => s.id), routing: { routeVersion: 0, routeRevisionId: null } }]);expect(s.writes.every(w => w.version === '"i5"')).toBe(true);
});
test('lost confirmation recovers original receipt while failed current read never claims current holdings', async ({ page }) => {
  const s = state();s.loseConfirm = true;await fixture(page, s);await open(page);await scanFirst(page);s.currentUnavailable = true;
  await page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true }).click();await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Biên nhận yêu cầu', exact: true })).toBeVisible();await expect(page.getByRole('alert')).toContainText('chưa khả dụng');
  await expect(page.getByRole('cell', { name: 'Hiện giữ tại điểm đích', exact: true })).toHaveCount(0);await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true })).toHaveCount(0);
  expect(s.writes.filter(w => 'scanIds' in w.body)).toHaveLength(1);
});
test('a reconciliation receipt missing the reported damage cannot unlock confirmation', async ({ page }) => {
  const s = state();
  await fixture(page, s);
  await open(page);
  await scanFirst(page);
  const barcode = s.w.trip.items[0].barcode;
  await page.getByRole('checkbox', { name: 'Hư hỏng ' + barcode, exact: true }).check();
  let originalKey = '';
  await page.route('**/receiving/reconciliations*', async route => {
    originalKey = route.request().headers()['idempotency-key'];
    await route.fulfill({ status: 201, headers: { 'Cache-Control': 'no-store' }, json: {
      workspace: s.w,
      receipt: { operationId: originalKey, targetId: s.w.trip.id, operation: 'RECEIVING_RECONCILE',
        committedVersion: s.w.trip.version, outcome: 'COMMITTED', replayed: false },
    } });
  }, { times: 1 });
  await page.getByRole('button', { name: 'Ghi nhận đối chiếu và sai lệch' }).click();
  await expect(page.getByRole('button', { name: 'Tra cứu yêu cầu gốc' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Biên nhận yêu cầu' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: /Xác nhận nhận/ })).toHaveCount(0);
  await page.getByRole('button', { name: 'Thử lại đúng yêu cầu' }).click();
  await expect(page.getByRole('row').filter({ hasText: barcode })).toContainText('Hồ sơ hư hỏng đang mở');
  expect(s.writes.at(-1)).toMatchObject({ key: originalKey, body: { damagedParcelIds: [parcel] } });
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 0 kiện hợp lệ' })).toBeDisabled();
});

test('recorded damaged Parcel stays unreceived and cannot be included in confirmation', async ({ page }) => {
  const s = state();await fixture(page, s);await open(page);await scanFirst(page);await page.getByRole('checkbox', { name: 'Hư hỏng ' + s.w.trip.items[0].barcode, exact: true }).check();
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true })).toBeDisabled();await page.getByRole('button', { name: 'Ghi nhận đối chiếu và sai lệch', exact: true }).click();
  const damagedRow = page.getByRole('row').filter({ hasText: s.w.trip.items[0].barcode });
  await expect(damagedRow.getByText('Hồ sơ hư hỏng đang mở', { exact: true })).toBeVisible();
  await expect(page.getByRole('cell', { name: 'Hư hỏng · chưa nhận', exact: true })).toBeVisible();await expect(page.getByRole('button', { name: 'Xác nhận nhận 0 kiện hợp lệ', exact: true })).toBeDisabled();
  expect(s.writes.at(-1)?.body).toEqual({ scanIds: s.w.scans.map(s => s.id), damagedParcelIds: [parcel], routing: { routeVersion: 0, routeRevisionId: null } });
});
test('pending damage survives a later parcel scan and prevents confirmation until reconciled', async ({ page }) => {
  const s = state();
  const [first, other] = s.w.trip.items;
  await fixture(page, s);
  await open(page);
  await scanFirst(page);
  const damaged = page.getByRole('checkbox', { name: 'Hư hỏng ' + first.barcode, exact: true });
  await damaged.check();
  await scan(page, 'PARCEL', other.barcode);
  await expect(damaged).toBeChecked();
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 2 kiện hợp lệ', exact: true })).toBeDisabled();
  expect(s.writes).toHaveLength(3);

  await page.getByRole('button', { name: 'Ghi nhận đối chiếu và sai lệch', exact: true }).click();
  await expect(page.getByRole('row').filter({ hasText: first.barcode })).toContainText('Hư hỏng · chưa nhận');
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true })).toBeEnabled();
  expect(s.writes.at(-1)?.body).toEqual({
    scanIds: s.w.scans.map(result => result.id),
    damagedParcelIds: [first.parcelId],
    routing: { routeVersion: 0, routeRevisionId: null }
  });
});

test('receiving directory can be retried after an outage and an empty scope without reloading the app', async ({ page }) => {
  const s = state();
  s.directory = 'offline';
  await fixture(page, s);
  const retry = page.getByRole('button', { name: 'Tải lại danh sách', exact: true });
  const empty = page.getByText('Chưa có điểm tiếp nhận trong phạm vi được cấp.', { exact: true });
  await expect(page.getByRole('alert')).toContainText('chưa khả dụng');
  await expect(empty).toHaveCount(0);
  await expect(retry).toBeEnabled();
  s.directory = 'empty';
  await retry.click();
  await expect(empty).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  s.directory = 'ready';
  await retry.click();
  await open(page);
  expect(s.writes).toHaveLength(0);
});

test('revoked destination clears private workspace and shows denial instead of successful empty list', async ({ page }) => {
  const s = state();await fixture(page, s);await open(page);s.denied = true;await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');await expect(page.getByRole('heading', { name: s.w.trip.code, exact: true })).toHaveCount(0);await expect(page.getByText('Không có chuyến đến trong phạm vi hiện hành.', { exact: true })).toHaveCount(0);
  const site = page.getByRole('combobox', { name: 'Điểm tiếp nhận', exact: true });
  await expect(site).toHaveValue('');
  await expect(site.locator('option')).toHaveCount(1);
  s.directory = 'empty';
  await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();
  await expect(page.getByText('Chưa có điểm tiếp nhận trong phạm vi được cấp.', { exact: true })).toBeVisible();
  expect(s.writes).toHaveLength(0);
});
test('in-transit incoming row never offers receiving before genuine Driver arrival', async ({ page }) => {
  const s = state();s.beforeArrival = true;await fixture(page, s);await expect(page.getByRole('row').filter({ hasText: s.w.trip.code }).getByText('Đang vận chuyển', { exact: true })).toBeVisible();await expect(page.getByRole('button', { name: 'Mở ' + s.w.trip.code, exact: true })).toHaveCount(0);expect(s.writes).toHaveLength(0);
});
test('unknown confirmation retries precisely the original key body and version after recovery returns404', async ({ page }) => {
  const s = state();s.loseConfirm = true;s.recoveryMissing = true;await fixture(page, s);await open(page);await scanFirst(page);
  await page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true }).click();await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa thấy biên nhận');await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click();
  await expect(page.getByText('Biên nhận yêu cầu trước', { exact: false })).toBeVisible();const writes = s.writes.filter(w => 'scanIds' in w.body);expect(writes).toHaveLength(2);expect(writes[1]).toEqual(writes[0]);expect(s.w.receivingReceipts).toHaveLength(1);
});
test('receiving controls and Parcel table stay inside390px viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });await fixture(page, state());await open(page);await expect(page.getByLabel('Mã quét', { exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});
test('Receiving keeps critical statuses and the row action readable at 1024px and 390px', async ({ page }) => {
  const s = state();
  s.w = routedPartialFixture();
  await page.setViewportSize({ width: 1024, height: 768 });
  await fixture(page, s);
  const incoming = page.getByRole('region', { name: 'Bảng chuyến đến điểm tiếp nhận', exact: true });
  const tripStatus = incoming.getByText('Đã nhận một phần', { exact: true });
  const action = incoming.getByRole('button', { name: 'Mở ' + s.w.trip.code, exact: true });
  const parcelTable = page.getByRole('region', { name: 'Bảng kiện dự kiến và trạng thái hiện hành', exact: true });
  await page.setViewportSize({ width: 1440, height: 900 });
  expect(await incoming.getByText(s.w.trip.code, { exact: true }).evaluate(element => {
    const range = document.createRange();
    range.selectNodeContents(element);
    return range.getClientRects().length;
  })).toBe(1);
  for (const width of [1024, 390]) {
    await page.setViewportSize({ width, height: 844 });
    await expect(tripStatus).toBeVisible();
    await expect(action).toBeInViewport({ ratio: 1 });
    if (width === 390) expect((await action.boundingBox())!.height).toBeGreaterThanOrEqual(44);
    expect.soft(await tripStatus.evaluate(element => {
      const region = element.closest('[role="region"]')!;
      const frame = region.getBoundingClientRect();
      const actionFrame = element.closest('tr')!.lastElementChild!.getBoundingClientRect();
      const range = document.createRange();
      range.selectNodeContents(element);
      return region.scrollLeft === 0 && [...range.getClientRects()].every(rect =>
        rect.left >= frame.left && rect.right <= Math.min(frame.right, actionFrame.left));
    }), 'trip status stays clear of the last column at ' + width).toBe(true);
  }
  await action.click();
  const holder = parcelTable.getByRole('cell', { name: 'Hiện giữ tại điểm đích', exact: true });
  await expect(holder).toBeVisible();
  expect.soft(await holder.evaluate(element => {
    const frame = element.closest('[role="region"]')!.getBoundingClientRect();
    const range = document.createRange();
    range.selectNodeContents(element);
    return [...range.getClientRects()].every(rect => rect.left >= frame.left && rect.right <= frame.right);
  }), 'current holder status is entirely readable without horizontal scrolling').toBe(true);
  await expect(parcelTable.getByRole('cell', { name: 'Chưa nhận', exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});


test('inventory distinguishes a site outage from an empty scope and retries without reading parcels', async ({ page }) => {
  const s = state();
  s.directory = 'offline';
  await fixture(page, s);
  const reads: string[] = [];
  page.on('request', request => {
    if (new URL(request.url()).pathname.endsWith('/inventory') && request.resourceType() === 'fetch') reads.push(request.method());
  });
  await page.goto('/ops/inventory');
  const empty = page.getByText('Bạn chưa có điểm được phép xem.', { exact: true });
  const submit = page.getByRole('button', { name: 'Xem tồn kho', exact: true });
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(empty).toHaveCount(0);
  await expect(submit).toBeDisabled();
  s.directory = 'empty';
  await page.getByRole('button', { name: 'Thử lại danh sách điểm' }).click();
  await expect(empty).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expect(submit).toBeDisabled();
  s.directory = 'ready';
  await page.getByRole('button', { name: 'Tải lại danh sách điểm' }).click();
  await expect(page.getByLabel('Điểm giữ')).toHaveValue('TEST-HUB');
  await expect(submit).toBeEnabled();
  expect(reads).toEqual([]);
  await submit.click();
  await expect(page.getByText('Không có kiện phù hợp trong tồn kho hiện tại.')).toBeVisible();
  expect(reads).toEqual(['GET']);
});

test('inventory denial clears the parcel filter and site until the directory is checked again', async ({ page }) => {
  const s = state();
  const item = s.w.trip.items[0];
  s.w.destinationHeldParcelIds = [item.parcelId];
  await fixture(page, s);
  await page.goto('/ops/inventory');
  const query = page.getByLabel('Mã kiện', { exact: true });
  const submit = page.getByRole('button', { name: 'Xem tồn kho', exact: true });
  await query.fill(item.barcode);
  await submit.click();
  const row = page.getByRole('button', { name: 'Xem kiện ' + item.barcode });
  await expect(row).toBeVisible();
  s.denied = true;
  await row.click();
  await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
  await expect(row).toHaveCount(0);
  await expect(query).toHaveValue('');
  await expect(submit).toBeDisabled();
  await expect(page.getByLabel('Điểm giữ')).toHaveValue('');
  await page.getByRole('button', { name: 'Thử lại danh sách điểm' }).click();
  await expect(submit).toBeEnabled();
  await expect(row).toHaveCount(0);
  await expect(query).toHaveValue('');
});

test('Hub inventory shows only current held subset and labels original intake proof as history', async ({ page }) => {
  const s = state();await fixture(page, s);await open(page);await scanFirst(page);await page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true }).click();
  await expect(page.getByText('Đã tiếp nhận 1 kiện trong yêu cầu này', { exact: false })).toBeVisible();await page.goto('/ops/inventory');
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('TEST-HUB');await page.getByRole('button', { name: 'Xem tồn kho', exact: true }).click();
  await expect(page.getByRole('cell', { name: s.w.trip.items[0].barcode, exact: true })).toHaveCount(1);await expect(page.getByRole('cell', { name: s.w.trip.items[1].barcode, exact: true })).toHaveCount(0);
  await expect(page.getByRole('columnheader', { name: 'Tiếp nhận ban đầu', exact: true })).toBeVisible();
  const inventory = page.locator('.si-table');
  const openParcel = page.getByRole('button', { name: 'Xem kiện ' + s.w.trip.items[0].barcode, exact: true });
  for (const width of [1280, 390, 320]) {
    await page.setViewportSize({ width, height: 844 });
    const ratios = await page.locator('.si-inventory-table thead th').evaluateAll(headers => {
      const luminance = (value: string) => {
        const [r, g, b] = (value.match(/\d+/g) ?? []).map(Number).map(n => n / 255)
          .map(c => c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
      };
      return headers.map(th => {
        let surface: Element | null = th;
        while (surface && getComputedStyle(surface).backgroundColor === 'rgba(0, 0, 0, 0)') surface = surface.parentElement;
        if (!surface) throw new Error('Expected a painted inventory table background');
        const a = luminance(getComputedStyle(th).color), b = luminance(getComputedStyle(surface).backgroundColor);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
      });
    });
    expect(ratios).toHaveLength(4);
    expect.soft(Math.min(...ratios), 'inventory header contrast at ' + width).toBeGreaterThanOrEqual(4.5);
    await expect.poll(async () => inventory.evaluate(container => {
      const frame = container.getBoundingClientRect();
      const action = container.querySelector('tbody button')?.getBoundingClientRect();
      return !!action && container.scrollLeft === 0 && action.left >= frame.left && action.right <= frame.right;
    })).toBe(true);
    const clippedCells = await inventory.locator('th, td:not(:last-child)').evaluateAll(cells =>
      cells.filter(cell => {
        const frame = cell.getBoundingClientRect();
        const range = document.createRange();
        range.selectNodeContents(cell.querySelector('code, time') ?? cell);
        return [...range.getClientRects()].some(rect => rect.left < frame.left - 1 || rect.right > frame.right + 1);
      }).length);
    expect(clippedCells).toBe(0);
  }
  await openParcel.click();
  await expect(page.getByText('Phiếu tiếp nhận ban đầu', { exact: true })).toBeVisible();await expect(page.getByText('Tiếp nhận ban đầu lúc', { exact: true })).toBeVisible();
});

test('rerouted receiver shows original and current point and retains captured route during unknown404 retry', async ({ page }) => {
  const s = state(), w = routedPartialFixture();w.trip.version = w.arrival.tripVersion;w.trip.state = 'ARRIVED';w.effectiveRoute.tripVersion = w.trip.version;
  w.scans = [];w.receivingReceipts = [];w.destinationHeldParcelIds = [];w.canConfirm = false;
  w.reconciliation = { sealVerified: false, remainingParcelIds: w.trip.items.map(i => i.parcelId), validScannedParcelIds: [], missingParcelIds: w.trip.items.map(i => i.parcelId), damagedParcelIds: [], extraLocators: [], discrepancies: [] };
  s.w = w;s.loseConfirm = true;s.recoveryMissing = true;await fixture(page, s);await open(page);
  await expect(page.getByText('Điểm nhận hiện hành:', { exact: false })).toContainText('SYNTHETIC-ALT-HUB');
  await expect(page.getByText('Điểm nhận hiện hành:', { exact: false })).toContainText('Điểm nhận ban đầu của chặng: TEST-HUB');
  await page.getByRole('region', { name: 'Bảng kiện dự kiến và trạng thái hiện hành', exact: true }).focus();await expect(page.getByRole('region', { name: 'Bảng kiện dự kiến và trạng thái hiện hành', exact: true })).toBeFocused();
  await scanFirst(page);await page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true }).click();await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa thấy biên nhận');await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click();
  await expect(page.getByRole('cell', { name: 'Hiện giữ tại điểm đích', exact: true })).toHaveCount(1);
  const confirm = s.writes.filter(x => 'scanIds' in x.body);expect(confirm).toHaveLength(2);expect(confirm[1]).toEqual(confirm[0]);
  expect(confirm[0].body.routing).toEqual({ routeVersion: 1, routeRevisionId: id(74) });expect(confirm[0].version).toBe('"i6"');
  expect(s.w.trip.route.destinationSiteId).toBe(site);expect(s.w.destinationSiteId).not.toBe(site);expect(s.w.receivingReceipts).toHaveLength(1);
});

test('pending damage survives a failed refresh after scanning and reopening the same incoming trip', async ({ page }) => {
  const s = state();
  const [first, other] = s.w.trip.items;
  await fixture(page, s);
  await open(page);
  await scanFirst(page);
  const damaged = page.getByRole('checkbox', { name: 'Hư hỏng ' + first.barcode, exact: true });
  await damaged.check();
  s.currentUnavailable = true;
  await page.getByLabel('Mã quét', { exact: true }).fill(other.barcode);
  await page.getByRole('button', { name: 'Đối chiếu mã đã quét', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('chưa khả dụng');
  await expect(page.getByRole('button', { name: /^Xác nhận nhận/ })).toHaveCount(0);
  expect(s.writes).toHaveLength(3);

  s.currentUnavailable = false;
  await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();
  await open(page);
  const confirm = page.getByRole('button', { name: 'Xác nhận nhận 2 kiện hợp lệ', exact: true });
  await expect(confirm).toBeVisible();
  expect(await confirm.isEnabled()).toBe(false);
  await expect(damaged).toBeChecked();
  expect(s.writes).toHaveLength(3);
  await page.getByRole('button', { name: 'Ghi nhận đối chiếu và sai lệch', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true })).toBeEnabled();
  expect(s.writes).toHaveLength(4);
  expect(s.writes[3].body.damagedParcelIds).toEqual([first.parcelId]);
});

test('pending damage is discarded on denial even if the trip becomes readable again', async ({ page }) => {
  const s = state();
  await fixture(page, s);
  await open(page);
  await scanFirst(page);
  const damaged = page.getByRole('checkbox', { name: 'Hư hỏng ' + s.w.trip.items[0].barcode, exact: true });
  await damaged.check();
  s.denied = true;
  await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');
  await expect(damaged).toHaveCount(0);
  s.denied = false;
  await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();
  await open(page);
  await expect(damaged).not.toBeChecked();
  expect(s.writes).toHaveLength(2);
});

test('a claimed Seal match without its scan never offers receiving confirmation and recovers on fresh read', async ({ page }) => {
  const s = state();
  const scanned = scannedFixture();
  s.w.scans = scanned.scans.filter(scan => scan.kind === 'PARCEL');
  s.w.reconciliation = scanned.reconciliation;
  s.w.canConfirm = true;
  await fixture(page, s);
  await open(page);
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ' })).toHaveCount(0);
  await expect(page.getByText(/Niêm phong đã đối chiếu: Có/)).toHaveCount(0);
  s.w.scans = scanned.scans;
  await page.getByRole('button', { name: 'Tải lại danh sách' }).click();
  await open(page);
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ' })).toBeEnabled();
  expect(s.writes).toEqual([]);
});

test('wrong seal and unexpected parcel show the actual lookup result beside the scanner', async ({ page }) => {
  const s = state();
  await page.setViewportSize({ width: 390, height: 844 });
  await fixture(page, s);
  await open(page);
  const wrongSeal = id(998);
  const extra = 'AP-P-' + id(999).replaceAll('-', '');
  const field = page.getByLabel('Mã quét', { exact: true });
  const alert = page.getByRole('alert');
  await scan(page, 'SEAL', wrongSeal);
  await expect(alert).toContainText('Sai niêm phong');
  await expect(alert).toContainText(wrongSeal);
  await expect(field).toHaveAccessibleDescription(/Sai niêm phong/);
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 0 kiện hợp lệ' })).toBeDisabled();
  await scan(page, 'PARCEL', extra);
  await expect(alert).toContainText('Kiện ngoài tập dự kiến');
  await expect(alert).toContainText(extra);
  await expect(alert).not.toContainText(wrongSeal);
  await expect(field).toHaveAccessibleDescription(/Kiện ngoài tập dự kiến/);
  await expect(page.getByRole('cell', { name: 'Chưa nhận', exact: true })).toHaveCount(2);
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 0 kiện hợp lệ' })).toBeDisabled();
  await scanFirst(page);
  await expect(alert).toHaveCount(0);
  await expect(field).not.toHaveAttribute('aria-describedby');
  const history = page.locator('details').filter({ hasText: 'Lịch sử quét và hồ sơ sai lệch' });
  await expect(history.locator('summary')).toContainText('2 hồ sơ còn mở');
  await history.locator('summary').click();
  await expect(history.getByText(/Sai niêm phong.*Còn mở/)).not.toContainText(s.w.trip.seal.id);
  await expect(history.getByText(/Sai niêm phong.*Còn mở/)).toBeVisible();
  await expect(history.getByText(/Kiện ngoài tập dự kiến.*Còn mở/)).toContainText(extra);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true }).click();
  await expect(page.getByText('Đã tiếp nhận 1 kiện', { exact: false })).toBeVisible();
  expect(s.writes).toHaveLength(5);
  expect(s.writes.at(-1)?.body.scanIds).toEqual([id(63), id(64)]);
});

test('a scan result is cleared on receiver denial even when a mismatch is still open', async ({ page }) => {
  const s = state();
  await fixture(page, s);
  await open(page);
  const extra = 'X'.repeat(160);
  await scan(page, 'PARCEL', extra);
  await expect(page.getByRole('alert')).toContainText(extra);
  s.denied = true;
  await page.getByRole('button', { name: 'Tải lại danh sách' }).click();
  await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');
  await expect(page.getByText(extra, { exact: false })).toHaveCount(0);
  expect(s.writes).toHaveLength(1);
});

test('the scanner follows current seal proof on arrival, partial receiving and a new session', async ({ page }) => {
  const s = state();
  await fixture(page, s);
  await open(page);
  const mode = page.getByRole('combobox', { name: 'Loại mã', exact: true });
  const summary = page.getByRole('group', { name: 'Tiến độ tiếp nhận' });
  const barcode = s.w.trip.items[0].barcode;
  await expect(mode).toHaveValue('SEAL');
  await expect(summary).toContainText('Đã nhận 0/2 kiện');
  await scan(page, 'SEAL', s.w.trip.seal.id);
  await expect(mode).toHaveValue('PARCEL');
  await page.getByLabel('Mã quét', { exact: true }).fill(barcode);
  await page.getByRole('button', { name: 'Đối chiếu mã đã quét', exact: true }).click();
  await expect(summary).toContainText('Đã nhận 0/2 kiện');
  await expect(summary).toContainText('Đã quét hợp lệ và chờ nhận 1');
  await page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true }).click();
  await expect(summary).toContainText('Đã nhận 1/2 kiện');
  await expect(summary).toContainText('Hiện giữ tại điểm 1');
  await page.reload();
  await open(page);
  await expect(mode).toHaveValue('PARCEL');

  // A fresh actor sees the historical parcel proof, never the previous session's seal.
  s.w.scans = s.w.scans.filter(scan => scan.kind === 'PARCEL');
  s.w.reconciliation.sealVerified = false;
  s.w.destinationHeldParcelIds = [];
  await page.getByRole('button', { name: 'Tải lại danh sách' }).click();
  await open(page);
  await expect(mode).toHaveValue('SEAL');
  await expect(summary).toContainText('Đã nhận 1/2 kiện');
  await expect(summary).toContainText('Hiện giữ tại điểm 0');
  await expect(page.getByText('Có biên nhận cũ · cần đối chiếu tồn kho hiện hành')).toBeVisible();
  await expect(page.getByRole('button', { name: /^Xác nhận nhận/ })).toBeDisabled();
  expect(s.writes).toHaveLength(3);
});

test('a pending scan prevents partial receipt and reconciliation without discarding existing scans', async ({ page }) => {
  const s = state();
  await page.setViewportSize({ width: 390, height: 844 });
  await fixture(page, s);
  await open(page);
  await scanFirst(page);
  const confirm = page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true });
  const reconcile = page.getByRole('button', { name: 'Ghi nhận đối chiếu và sai lệch', exact: true });
  const input = page.getByLabel('Mã quét', { exact: true });
  await expect(confirm).toBeEnabled();
  await input.fill(receivingFixture().trip.items[1].barcode);
  await expect(confirm).toBeDisabled();
  await expect(reconcile).toBeDisabled();
  await expect(input).toHaveAccessibleDescription(/chưa được đối chiếu/);
  await expect(page.getByRole('button', { name: 'Đối chiếu mã đã quét' })).toBeEnabled();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Xóa mã đang nhập' }).click();
  await expect(input).toBeFocused();
  await expect(confirm).toBeEnabled();
  await expect(reconcile).toBeEnabled();
  await scan(page, 'PARCEL', receivingFixture().trip.items[1].barcode);
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 2 kiện hợp lệ' })).toBeEnabled();
});

test('a missing first page never masquerades as an empty receiving queue and reload can recover', async ({ page }) => {
  const s = state();
  s.missingFirstPage = true;
  await fixture(page, s);
  await expect(page.getByRole('alert')).toContainText('Tải lại');
  await expect(page.getByText('Không có chuyến đến trong phạm vi hiện hành.')).toHaveCount(0);
  await expect(page.getByRole('button', { name: /^Mở / })).toHaveCount(0);
  s.missingFirstPage = false;
  await page.getByRole('button', { name: 'Tải lại danh sách' }).click();
  await open(page);
  await expect(page.getByRole('heading', { name: s.w.trip.code })).toBeVisible();
  expect(s.writes).toHaveLength(0);
});

test('receiving scan respects focus moved to navigation during a request', async ({ page }) => {
  const s = state();
  await fixture(page, s);
  await open(page);
  const nav = page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true });
  await page.route('**/receiving/scans*', async route => {
    await nav.focus();
    await expect(nav).toBeFocused();
    await route.fallback();
  }, { times: 1 });
  const field = page.getByLabel('Mã quét', { exact: true });
  await field.fill(s.w.trip.seal.id);
  await field.press('Enter');
  await expect(page.getByRole('combobox', { name: 'Loại mã' })).toHaveValue('PARCEL');
  await expect(nav).toBeFocused();
  expect(s.writes).toHaveLength(1);
});

test('receiving links open missing case only to its parcel on narrow screens', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const s = state();
  await fixture(page, s);
  await open(page);
  const table = page.getByRole('table', { name: 'Kiện dự kiến và trạng thái hiện hành' });
  const missing = table.getByRole('row').filter({ hasText: s.w.trip.items[1].barcode });
  await expect(missing).toContainText('Chưa nhận');
  await expect(missing).not.toContainText('Hồ sơ thiếu đang mở');
  await scanFirst(page);
  await page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ' }).click();
  await expect(missing).toContainText('Hồ sơ thiếu đang mở');
  await expect(table.getByRole('row').filter({ hasText: s.w.trip.items[0].barcode })).not.toContainText('Hồ sơ thiếu đang mở');
  expect(await table.evaluate(el => el.scrollWidth <= el.parentElement!.clientWidth)).toBe(true);
  expect(s.writes).toHaveLength(3);
});

test('receiving clears a saved receipt on denial while the other read is pending', async ({ page }) => {
  await fixture(page, state());
  await open(page);
  await expect(page.getByLabel('Mã quét', { exact: true })).toBeVisible();
  await checkReceiptDenial(page, '/incoming-trips', '/receiving', () => submitSeal(page, receivingFixture().trip.seal.id), /^Điểm tiếp nhận/);
});

test('inventory distinguishes an edited barcode from the applied query and returns focus to the selected row', async ({ page }) => {
  const s = state();
  const [item, other] = s.w.trip.items;
  s.w.destinationHeldParcelIds = [item.parcelId];
  await fixture(page, s);
  await page.setViewportSize({ width: 390, height: 660 });
  await page.goto('/ops/inventory');
  const query = page.getByLabel('Mã kiện', { exact: true });
  await query.fill(item.barcode);
  await page.getByRole('button', { name: 'Xem tồn kho', exact: true }).click();
  const row = page.getByRole('button', { name: 'Xem kiện ' + item.barcode });
  await row.focus();
  await row.press('Enter');
  const heading = page.getByRole('heading', { name: 'Chi tiết kiện' });
  await expect(heading).toBeVisible();
  await expect(heading).toBeFocused();
  await expect(heading).toBeInViewport();
  await page.getByRole('button', { name: 'Đóng chi tiết' }).click();
  await expect(row).toBeFocused();
  await query.fill(other.barcode);
  await expect(query).toHaveAccessibleDescription(/chưa áp dụng/i);
  const summary = page.locator('.si-results');
  await expect(summary).toContainText(item.barcode);
  await expect(summary).not.toContainText(other.barcode);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await query.fill(item.barcode);
  await expect(query).toHaveAccessibleDescription('');
  await expect(row).toBeVisible();
});

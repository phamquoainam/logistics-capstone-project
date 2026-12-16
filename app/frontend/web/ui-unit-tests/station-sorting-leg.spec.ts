import { failThenDeny } from './support/ops-read-denial';
import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';

// Intercepted presentation tests only, never genuine Mobile/API/PG acceptance.
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const site = id(1), parcel = id(4), actor = id(7), stamp = '2026-12-04T00:00:00Z';
const barcode = 'AP-P-' + parcel.replaceAll('-', '');
const route = { originSiteId: site, originSiteVersion: 2, destinationSiteId: id(2), destinationCode: 'FINAL-STATION', destinationSiteVersion: 1, linkId: id(3), linkVersion: 1, datasetVersion: 'BOOKED-DATASET', serviceCode: 'ROAD_STANDARD', originAreaCode: 'AREA-B', destinationAreaCode: 'AREA-B', effectiveFrom: stamp, effectiveTo: null };
const decision = { id: id(6), parcelId: parcel, shipmentId: id(5), siteId: site, version: 4, handlingVersion: 1, bookingDatasetVersion: 'BOOKED-DATASET', dropOffCode: 'ORIGINAL-STATION', route, actorId: actor, decidedAt: stamp, reason: 'Received next leg', provenance: 'LOCAL_TEST' };
type State = { done: boolean; denied: boolean; lose: boolean; writes: { key: string; match: string; body: unknown }[]; recoveryKeys: string[]; key?: string };
const state = (): State => ({ done: false, denied: false, lose: false, writes: [], recoveryKeys: [] });
function item(s: State) { return { item: { parcelId: parcel, shipmentId: id(5), barcode, siteId: site, stationCode: 'CURRENT-HUB', handlingVersion: 1, proposedRoute: route, currentDecision: s.done ? decision : null, readiness: s.done ? 'READY' : 'UNSORTED', canWrite: true }, expectedDecisionVersion: s.done ? 4 : 3 }; }
function result(s: State, replayed = false) { return { decision, receipt: { operationId: s.key, targetId: decision.id, committedVersion: 4, outcome: 'COMMITTED', replayed } }; }
async function fixture(page: Page, s: State, useKeyboard = false) {
  await page.route('**/api/v1/**', async r => {
    const u = new URL(r.request().url()), path = u.pathname;
    const reply = (value: unknown, status = 200) => r.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-sorting-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: actor, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: actor, displayName: 'Synthetic Hub Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: site, code: 'CURRENT-HUB', name: 'Synthetic Hub', type: 'HUB', state: 'ACTIVE', version: 2, capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], effectiveFrom: stamp, effectiveTo: null }] });
    expect(u.searchParams.get('view')).toBe('LEG_2');
    if (s.denied) return reply({ code: 'AUTHORITY_REQUIRED' }, 403);
    if (path.endsWith('/sorting')) return reply({ siteId: site, items: [item(s)], total: 1, nextAfter: null });
    if (path.endsWith('/sorting/' + parcel)) return reply(item(s));
    if (path.endsWith('/history')) return reply({ items: s.done ? [decision] : [], nextBeforeVersion: null });
    if (path.includes('/commands/')) {
      s.recoveryKeys.push(path.split('/').at(-1)!);
      return s.key && path.endsWith(s.key) ? reply(result(s, true)) : reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
    }
    if (path.endsWith('/sorting-decisions') && r.request().method() === 'POST') {
      s.key = r.request().headers()['idempotency-key'];
      s.writes.push({ key: s.key, match: r.request().headers()['if-match'], body: r.request().postDataJSON() });s.done = true;
      return s.lose ? reply({ code: 'SORTING_UNAVAILABLE' }, 503) : reply(result(s), 201);
    }
    return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 404);
  });
  await page.goto('/ops/sorting');
  const open = page.getByRole('button', { name: 'Xem kiện', exact: true });
  if (useKeyboard) {
    await open.press('Enter');
  } else {
    await open.click();
  }
  await expect(page.getByRole('button', { name: 'Xác nhận tuyến', exact: true })).toBeEnabled();
}
test('receiving Hub confirms next physical route using opaque baseline and original booking remains separate', async ({ page }) => {
  const s = state();await fixture(page, s);
  await expect(page.getByLabel('Station/Hub được phân công', { exact: true })).toHaveValue('CURRENT-HUB');
  await expect(page.getByText('CURRENT-HUB → FINAL-STATION', { exact: false })).toBeVisible();
  await expect(page.getByText('Chưa có quyết định phân loại.', { exact: true })).toBeVisible();
  const reason = page.getByLabel('Lý do (bắt buộc)', { exact: true });await expect(reason).toHaveAttribute('required', '');
  await reason.fill(decision.reason);await page.getByRole('button', { name: 'Xác nhận tuyến', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Đã ghi nhận quyết định phiên bản 4' })).toBeVisible();
  expect(s.writes).toHaveLength(1);expect(s.writes[0].match).toBe('"i3"');
  expect(s.writes[0].body).toEqual({ parcelId: parcel, handlingVersion: 1, route: { destinationSiteId: route.destinationSiteId, destinationSiteVersion: 1, originSiteVersion: 2, linkId: route.linkId, linkVersion: 1 }, reason: decision.reason });
  await expect(page.getByText('ORIGINAL-STATION', { exact: true })).toHaveCount(0);
});
test('unknown commit recovers original key without another confirmation or counter reset', async ({ page }) => {
  const s = state();s.lose = true;await fixture(page, s);
  await page.getByLabel('Lý do (bắt buộc)', { exact: true }).fill(decision.reason);await page.getByRole('button', { name: 'Xác nhận tuyến', exact: true }).click();
  await page.getByRole('button', { name: 'Kiểm tra kết quả gốc', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Đã ghi nhận quyết định phiên bản 4' })).toBeVisible();
  expect(s.writes).toHaveLength(1);expect(s.recoveryKeys).toEqual([s.key]);
});
test('revocation clears Hub decision and parcel details instead of rendering an empty success', async ({ page }) => {
  const s = state();await fixture(page, s);s.denied = true;
  await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
  await expect(page.getByText(barcode, { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Xác nhận tuyến', exact: true })).toHaveCount(0);
  await expect(page.getByText('Station/Hub chưa có kiện trong tồn kho.', { exact: true })).toHaveCount(0);
});
test('keyboard opens the selected parcel detail and tabs into the decision form', async ({ page }) => {
  const s = state();
  await fixture(page, s, true);
  const detail = page.getByRole('region', { name: barcode, exact: true });
  await expect(detail.getByRole('heading', { name: barcode, exact: true })).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(detail.getByLabel('Lý do (bắt buộc)', { exact: true })).toBeFocused();
  expect(s.writes).toHaveLength(0);
});
test('current-leg controls fit narrow Operations viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await fixture(page, state(), true);
  const detail = page.getByRole('heading', { name: barcode, exact: true });
  await expect(detail).toBeFocused();
  await expect(detail).toBeInViewport();
  await expect(page.getByLabel('Lý do (bắt buộc)', { exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});

test('an overlong scan cannot reload sorting for just its prefix', async ({ page }) => {
  const s = state();
  await fixture(page, s);
  const field = page.getByLabel('Quét hoặc nhập mã kiện', { exact: true });
  await field.pressSequentially(barcode + '1');
  await field.press('Enter');
  await expect(field).toHaveValue(barcode + '1');
  expect(await field.evaluate(input => (input as HTMLInputElement).validity.patternMismatch)).toBe(true);
  await expect(page.getByRole('button', { name: 'Xác nhận tuyến', exact: true })).toBeEnabled();
  await field.fill(barcode);
  await field.press('Enter');
  await expect(page.getByRole('button', { name: 'Xem kiện', exact: true })).toBeEnabled();
  expect(s.writes).toEqual([]);
});

test('a failed list reread cannot mask a later denial of sorting history after confirmation', async ({ page }) => {
  const s = state();
  await fixture(page, s);
  await failThenDeny(page, '/sorting', '/history');
  await page.getByLabel('Lý do (bắt buộc)', { exact: true }).fill(decision.reason);
  await page.getByRole('button', { name: 'Xác nhận tuyến', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
  await expect(page.getByText(/Đã ghi nhận quyết định phiên bản/)).toHaveCount(0);
  await expect(page.getByText(barcode, { exact: true })).toHaveCount(0);
  expect(s.writes).toHaveLength(1);
});

import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { assignmentFixture, assignmentId as id, assignmentSite as site, assignmentCourier as courier, assignmentTime as time } from '../unit-tests/fixtures/delivery-assignments';

// Intercepted presentation/recovery/privacy fixtures, NOT Backend/PG/UAT evidence.
async function fixture(page: Page, count = 2, candidateStatus = 200) {
  const full = assignmentFixture(count), movement = '99999999-9999-4999-8999-999999999999';
  const state = { actor: '77777777-7777-4777-8777-777777777777', sites: true, releaseStatus: 200, assignmentReadStatus: 200, assignmentReads: 0, releaseReads: 0,
    expiry: new Date(Date.now() + 900000).toISOString(), courierConfirmed: false, complete: false, scanned: [] as string[], mutations: 0, loseNext: false,
    writes: [] as { path: string; body: unknown; key: string; match: string }[], receipts: new Map<string, { workspace: unknown; receipt: Record<string, unknown> }>() };
  const workspace = () => ({ load: { reference: { assignmentId: id, assignmentVersion: 1 }, siteId: site, courierId: courier, items: full.assignment.items }, side: 'OPS', scans: { parcelIds: [...state.scanned].sort() },
    courierConfirmed: state.courierConfirmed, opsConfirmed: state.complete, completed: state.complete ? { movementId: movement, confirmedAt: time } : null,
    canConfirm: !state.complete && state.courierConfirmed && state.scanned.length === count });
  await page.route('**/api/v1/**', async route => {
    const request = route.request(), path = new URL(request.url()).pathname;
    const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-release-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: state.actor, expiresAt: state.expiry });
    if (path.endsWith('/me')) return reply({ accountId: state.actor, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path.endsWith('/logout')) return route.fulfill({ status: 204 });
    if (path === '/api/v1/ops/sites') return reply({ sites: state.sites ? [{ id: site, code: 'TEST-DEST', name: 'Synthetic Destination', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }] : [] });
    if (path.includes(`/delivery-assignments/${id}/release`)) {
      if (state.releaseStatus !== 200) return reply({ code: state.releaseStatus === 403 ? 'AUTHORITY_REQUIRED' : 'RELEASE_UNAVAILABLE' }, state.releaseStatus);
      if (request.method() === 'GET') { state.releaseReads++; return reply(workspace()); }
      const body = request.postDataJSON(), key = request.headers()['idempotency-key'], match = request.headers()['if-match'];state.writes.push({ path, body, key, match });
      const original = state.receipts.get(key);
      if (original) return reply({ ...original, receipt: { ...original.receipt, replayed: true } });
      const operation = path.endsWith('/scans') ? 'SCAN' : 'CONFIRM';
      if (operation === 'SCAN') state.scanned.push(String(body.parcelId));else state.complete = true;
      state.mutations++;const result = { workspace: workspace(), receipt: { operationId: key, assignmentId: id, operation, assignmentVersion: 1, replayed: false } };state.receipts.set(key, structuredClone(result));
      if (state.loseNext) {state.loseNext = false;return route.abort('failed');}return reply(result);
    }
    if (path.endsWith('/delivery-assignment-candidates')) {
      if (candidateStatus === 403) state.assignmentReadStatus = 403;
      return candidateStatus === 200 ? reply({ items: [{ id: courier, displayName: 'Synthetic Courier' }], nextAfter: null })
        : reply({ code: candidateStatus === 403 ? 'AUTHORITY_REQUIRED' : 'ASSIGNMENT_UNAVAILABLE' }, candidateStatus);
    }
    if (path.endsWith('/delivery-assignments')) return reply({ items: [{ id, siteId: site, courierId: courier, version: 1, state: 'ASSIGNED', parcelCount: count, updatedAt: time }], nextAfter: null });
    if (path.endsWith('/delivery-assignments/' + id)) {
      state.assignmentReads++;
      return state.assignmentReadStatus === 200 ? reply(full) : reply({ code: 'AUTHORITY_REQUIRED' }, state.assignmentReadStatus);
    }
    return reply({ code: 'ISOLATED_UI_SOURCE_UNAVAILABLE' }, 503);
  });
  await page.goto('/ops/delivery-assignments');
  await expect(page.getByRole('heading', { name: 'Phân công giao hàng', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
  if (candidateStatus === 200) {
    await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Bàn giao cho Courier', exact: true })).toBeVisible();
  }
  return { state, full };
}
async function scan(page: Page, barcode: string) {await page.getByLabel('Quét hoặc nhập mã kiện', { exact: true }).fill(barcode);await page.getByRole('button', { name: 'Ghi nhận kiện', exact: true }).click();}

test('existing Station Release remains reachable when Courier candidates are unavailable', async ({ page }) => {
  const { state, full } = await fixture(page, 2, 503);

  const notice = page.getByText('Chưa thể tải danh sách Courier để đổi phân công.', { exact: true });
  await expect(notice).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Toàn bộ 2 kiện · phiên bản 1', exact: true })).toBeVisible();
  await expect(page.getByLabel('Courier đủ quyền', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();

  const release = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
  await expect(release.getByText(full.labels[0].barcode, { exact: true })).toBeVisible();
  await expect(notice).toHaveCount(0);
  await expect(release.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true })).toBeDisabled();
  expect(state.assignmentReads).toBe(2);
  expect(state.releaseReads).toBe(1);
  expect(state.writes).toEqual([]);
});

test('candidate denial followed by lost assignment read exposes no parcel or Release action', async ({ page }) => {
  const { state, full } = await fixture(page, 2, 403);

  await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
  await expect(page.getByText(full.labels[0].barcode, { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true })).toHaveCount(0);
  expect(state.assignmentReads).toBe(2);
  expect(state.releaseReads).toBe(0);
  expect(state.writes).toEqual([]);
});

test('Ops waits for whole scans and Courier confirmation then reloads actual completed movement', async ({ page }) => {
  const { state, full } = await fixture(page);const confirm = page.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true });
  await expect(confirm).toBeDisabled();
  const barcode = page.getByLabel('Quét hoặc nhập mã kiện', { exact: true });
  await barcode.focus();
  for (const [index, label] of full.labels.entries()) {
    await page.keyboard.type(label.barcode);
    await page.keyboard.press('Enter');
    await expect(page.getByText((index + 1) + '/2 kiện đã quét bởi phiên Operations hiện tại.', { exact: true })).toBeVisible();
    await expect(barcode).toBeFocused();
  }
  await expect(confirm).toBeDisabled();expect(state.complete).toBe(false);
  state.courierConfirmed = true;await page.getByRole('button', { name: 'Đọc lại bàn giao', exact: true }).click();
  await page.getByLabel('Tôi đã đối chiếu toàn bộ tải hàng với Courier và danh sách kiện.', { exact: true }).check();await confirm.click();
  await expect(page.getByText(/Đã bàn giao toàn bộ tải cho Courier lúc/)).toBeVisible();expect(state.writes).toHaveLength(3);expect(state.writes[2].body).toEqual({ loadChecked: true });expect(state.writes.every(write => write.match === '"1"')).toBe(true);
  state.scanned = []; // The receipt is reopened in a session that has not scanned any parcels.
  await page.reload();await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
  await expect(page.getByText(/Đã bàn giao toàn bộ tải cho Courier lúc/)).toBeVisible();await expect(confirm).toHaveCount(0);expect(state.mutations).toBe(3);
  const receipt = page.getByRole('table', { name: 'Kiện đã bàn giao (2)' });
  await expect(receipt.getByRole('cell', { name: 'Đã bàn giao', exact: true })).toHaveCount(2);
  await expect(page.getByText('Chưa quét', { exact: true })).toHaveCount(0);
  await expect(page.getByText(/kiện đã quét bởi phiên Operations hiện tại/)).toHaveCount(0);
});
test('unknown outcome survives same-tab remount and retries the exact original request without another mutation', async ({ page }) => {
  const { state, full } = await fixture(page);state.loseNext = true;await scan(page, full.labels[0].barcode);
  await expect(page.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true })).toBeVisible();expect(state.mutations).toBe(1);
  await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
  await page.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true }).click();await expect(page.getByText(/đã khôi phục kết quả cũ/)).toBeVisible();
  expect(state.writes).toHaveLength(2);expect(state.writes[0]).toEqual(state.writes[1]);expect(state.mutations).toBe(1);
});
test('unavailable release never becomes an empty authorized form and lost READ clears old private decisions', async ({ page }) => {
  const { state, full } = await fixture(page);state.releaseStatus = 503;await page.getByRole('button', { name: 'Đọc lại bàn giao', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa thể xác minh');await expect(page.getByLabel('Quét hoặc nhập mã kiện', { exact: true })).toHaveCount(0);
  state.releaseStatus = 403;state.assignmentReadStatus = 403;await page.getByRole('button', { name: 'Đọc lại bàn giao', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');await expect(page.getByText(full.labels[0].barcode, { exact: true })).toHaveCount(0);expect(state.writes).toEqual([]);
});
test('release full201 set remains complete and readable at desktop and narrow viewport', async ({ page }, testInfo) => {
  const { state, full } = await fixture(page, 201);const panel = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
  await expect(panel.locator('tbody tr')).toHaveCount(201);await expect(panel.getByText(full.labels[200].barcode, { exact: true })).toBeVisible();
  await panel.getByLabel('Quét hoặc nhập mã kiện', { exact: true }).scrollIntoViewIfNeeded();await page.screenshot({ path: testInfo.outputPath('release-desktop-fixture.png'), fullPage: false });await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);await expect(panel.locator('tbody tr')).toHaveCount(201);
  await panel.getByLabel('Quét hoặc nhập mã kiện', { exact: true }).scrollIntoViewIfNeeded();await page.screenshot({ path: testInfo.outputPath('release-narrow-fixture.png'), fullPage: false });expect(state.writes).toEqual([]);
});
test('principal replacement on refresh cannot retain the previous assignment or release projection', async ({ page }) => {
  const { state, full } = await fixture(page);await expect(page.getByText(full.labels[0].barcode, { exact: true }).first()).toBeVisible();
  await page.clock.install({ time: new Date() });state.actor = '88888888-8888-4888-8888-888888888888';state.sites = false;state.releaseStatus = 403;state.assignmentReadStatus = 403;
  state.expiry = new Date(Date.now()+21*60000).toISOString();await page.clock.fastForward(16*60000);await page.getByRole('button', { name: 'Đọc lại bàn giao', exact: true }).click();
  await expect(page.getByText(full.labels[0].barcode, { exact: true })).toHaveCount(0);await expect(page.getByRole('table')).toHaveCount(0);expect(state.writes).toEqual([]);
});

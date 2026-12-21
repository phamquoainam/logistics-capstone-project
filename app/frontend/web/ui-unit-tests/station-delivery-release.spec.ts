import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { assignmentFixture, assignmentId as id, assignmentSite as site, assignmentCourier as courier, assignmentTime as time } from '../unit-tests/fixtures/delivery-assignments';

// Intercepted presentation/recovery/privacy fixtures, NOT Backend/PG/UAT evidence.
async function fixture(page: Page, count = 2) {
  const full = assignmentFixture(count), movement = '99999999-9999-4999-8999-999999999999';
  const state = { actor: '77777777-7777-4777-8777-777777777777', sites: true, environment: 'TEST', allowConfirm: true, failReadAfterWrite: false, releaseReads: 0, releaseStatus: 200, assignmentReadStatus: 200,
    expiry: new Date(Date.now() + 900000).toISOString(), courierConfirmed: false, complete: false, movementId: movement, confirmedAt: time, scanned: [] as string[], mutations: 0, loseNext: false, holdReply: undefined as Promise<number> | undefined,
    writes: [] as { path: string; body: unknown; key: string; match: string }[], receipts: new Map<string, { workspace: unknown; receipt: Record<string, unknown> }>() };
  const workspace = () => ({ load: { reference: { assignmentId: id, assignmentVersion: full.assignment.version }, siteId: site, courierId: full.assignment.courierId, items: full.assignment.items }, side: 'OPS', scans: { parcelIds: [...state.scanned].sort() },
    courierConfirmed: state.courierConfirmed, opsConfirmed: state.complete, completed: state.complete ? { movementId: state.movementId, confirmedAt: state.confirmedAt } : null,
    canConfirm: state.allowConfirm && !state.complete && state.courierConfirmed && state.scanned.length === count });
  await page.route('**/api/v1/**', async route => {
    const request = route.request(), path = new URL(request.url()).pathname;
    const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-release-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: state.actor, expiresAt: state.expiry });
    if (path.endsWith('/me')) return reply({ accountId: state.actor, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: state.environment });
    if (path.endsWith('/logout')) return route.fulfill({ status: 204 });
    if (path === '/api/v1/ops/sites') return reply({ sites: state.sites ? [{ id: site, code: 'TEST-DEST', name: 'Synthetic Destination', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }] : [] });
    if (path.includes(`/delivery-assignments/${id}/release`)) {
      if (request.method() === 'GET') state.releaseReads++;
      if (state.releaseStatus !== 200) return reply({ code: state.releaseStatus === 403 ? 'AUTHORITY_REQUIRED' : 'RELEASE_UNAVAILABLE' }, state.releaseStatus);
      if (request.method() === 'GET') return reply(workspace());
      const body = request.postDataJSON(), key = request.headers()['idempotency-key'], match = request.headers()['if-match'];state.writes.push({ path, body, key, match });
      if (state.holdReply) {
        const deferred = state.holdReply;
        state.holdReply = undefined;
        const status = await deferred;
        if (status !== 200) return reply({ code: status === 403 ? 'AUTHORITY_REQUIRED' : 'RELEASE_UNAVAILABLE' }, status);
      }
      const original = state.receipts.get(key);
      if (original) return reply({ ...original, receipt: { ...original.receipt, replayed: true } });
      const operation = path.endsWith('/scans') ? 'SCAN' : 'CONFIRM';
      if (operation === 'SCAN') state.scanned.push(String(body.parcelId));else state.complete = true;
      if (state.failReadAfterWrite) { state.failReadAfterWrite = false; state.releaseStatus = 503; }
      state.mutations++;const result = { workspace: workspace(), receipt: { operationId: key, assignmentId: id, operation, assignmentVersion: full.assignment.version, replayed: false } };state.receipts.set(key, structuredClone(result));
      if (state.loseNext) {state.loseNext = false;return route.abort('failed');}return reply(result);
    }
    if (path.endsWith('/delivery-assignment-candidates')) return reply({ items: [{ id: full.assignment.courierId, displayName: 'Synthetic Courier' }], nextAfter: null });
    if (path.endsWith('/delivery-assignments')) return reply({ items: [{ id, siteId: site, courierId: full.assignment.courierId, version: full.assignment.version, state: 'ASSIGNED', parcelCount: count, updatedAt: time }], nextAfter: null });
    if (path.endsWith('/delivery-assignments/' + id)) return state.assignmentReadStatus === 200 ? reply(full) : reply({ code: 'AUTHORITY_REQUIRED' }, state.assignmentReadStatus);
    return reply({ code: 'ISOLATED_UI_SOURCE_UNAVAILABLE' }, 503);
  });
  await page.goto('/ops/delivery-assignments');
  await expect(page.getByRole('heading', { name: 'Phân công giao hàng', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
  await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Bàn giao cho Courier', exact: true })).toBeVisible();
  return { state, full };
}
async function scan(page: Page, barcode: string) {await page.getByLabel('Quét hoặc nhập mã kiện', { exact: true }).fill(barcode);await page.getByRole('button', { name: 'Ghi nhận kiện', exact: true }).click();}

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
test('a new barcode invalidates the load check until the operator resolves it and checks again', async ({ page }) => {
  const { state, full } = await fixture(page);
  state.courierConfirmed = true;
  for (const [i, label] of full.labels.entries()) {
    await scan(page, label.barcode);
    await expect(page.getByText(`${i + 1}/2 kiện đã quét bởi phiên Operations hiện tại.`, { exact: true })).toBeVisible();
  }
  const confirm = page.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true });
  const checked = page.getByRole('checkbox', { name: /^Tôi đã đối chiếu toàn bộ tải/ });
  const input = page.getByLabel('Quét hoặc nhập mã kiện', { exact: true });
  for (const [code, reason] of [['OTHER-LOAD', 'Mã kiện không thuộc tải này'], [full.labels[0].barcode, 'Kiện này đã được quét']]) {
    await checked.check();
    await expect(confirm).toBeEnabled();
    await input.fill(code);
    await expect(confirm).toBeDisabled();
    await expect(checked).not.toBeChecked();
    await expect(checked).toBeDisabled();
    await page.getByRole('button', { name: 'Ghi nhận kiện', exact: true }).click();
    await expect(input).toBeFocused();
    await expect(input).toHaveAttribute('aria-invalid', 'true');
    await expect(input).toHaveAccessibleDescription(new RegExp(reason));
    await expect(page.getByRole('alert')).toContainText(reason);
    await expect(confirm).toBeDisabled();
    expect(state.writes).toHaveLength(2);
    await input.clear();
    await expect(page.getByRole('alert')).toHaveCount(0);
    await expect(input).not.toHaveAttribute('aria-invalid', 'true');
    await expect(checked).toBeEnabled();
    await expect(confirm).toBeDisabled();
  }
  await checked.check();
  await confirm.click();
  await expect(page.getByRole('table', { name: 'Kiện đã bàn giao (2)' })).toBeVisible();
  expect(state.mutations).toBe(3);
});

test('an impossible handover date clears the receipt until a valid reread without another write', async ({ page }) => {
  const { state } = await fixture(page);
  state.complete = state.courierConfirmed = true;
  const reload = page.getByRole('button', { name: 'Đọc lại bàn giao', exact: true });
  const status = page.getByText(/Đã bàn giao toàn bộ tải cho Courier lúc/);
  await reload.click();
  await expect(status).toBeVisible();
  state.confirmedAt = '2026-02-29T08:00:00Z';
  await reload.click();
  await expect(page.getByRole('alert')).toContainText('Chưa thể xác minh');
  await expect(status).toHaveCount(0);
  await expect(page.getByRole('table', { name: 'Kiện đã bàn giao (2)' })).toHaveCount(0);
  await expect(page.getByLabel('Quét hoặc nhập mã kiện', { exact: true })).toHaveCount(0);
  state.confirmedAt = time;
  await reload.click();
  await expect(status).toBeVisible();
  expect(state.writes).toEqual([]);
});
for (const operation of ['SCAN', 'CONFIRM'] as const) for (const status of [200, 403, 503]) {
  for (const timing of ['after leaving', 'while returning to']) test('late ' + operation + ' response ' + status + ' ' + timing + ' the release panel', async ({ page }) => {
    const { state, full } = await fixture(page);
    const panel = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
    if (operation === 'CONFIRM') {
      state.courierConfirmed = true;
      for (const [index, label] of full.labels.entries()) {
        await scan(page, label.barcode);
        await expect(panel.getByText(`${index + 1}/2 kiện đã quét bởi phiên Operations hiện tại.`)).toBeVisible();
      }
      await panel.getByRole('checkbox').check();
    }
    const before = state.mutations;
    let respond!: (code: number) => void;
    state.holdReply = new Promise<number>(resolve => { respond = resolve; });
    try {
      if (operation === 'SCAN') await scan(page, full.labels[0].barcode);
      else await panel.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true }).click();
      await expect.poll(() => state.writes.length).toBe(before + 1);
      const original = state.writes[before];
      await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
      await expect(panel).toHaveCount(0);
      const returnToList = () => page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
      if (timing === 'while returning to') {
        await returnToList();
        // The same Web Lock serializes the pending write and the new list read.
        await expect(page.getByRole('heading', { name: 'Phân công giao hàng', exact: true })).toBeVisible();
        await expect(page.getByText('Đang tải nguồn hiện hành…', { exact: true })).toBeVisible();
        await expect(page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true })).toHaveCount(0);
      }
      const received = page.waitForResponse(response => response.request().headers()['idempotency-key'] === original.key);
      respond(status);
      expect((await received).status()).toBe(status);
      if (timing === 'after leaving') await returnToList();
      await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
      await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
      const retry = panel.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true });
      await expect(panel.getByText(/kiện đã quét bởi phiên Operations|Đã bàn giao toàn bộ tải cho Courier lúc/)).toBeVisible();
      if (status === 200) await expect(panel.getByText(operation === 'SCAN'
        ? /1\/2 kiện đã quét bởi phiên Operations/ : /Đã bàn giao toàn bộ tải cho Courier lúc/)).toBeVisible();
      expect(state.writes).toHaveLength(before + 1);
      if (status === 503) {
        await retry.click();
        await expect(panel.getByText(/đã khôi phục kết quả cũ|Đã ghi nhận yêu cầu/)).toBeVisible();
        expect(state.writes.slice(before)).toEqual([original, original]);
      }
      await expect(retry).toHaveCount(0);
      await expect(page.getByRole('button', { name: 'Trở về phân công', exact: true })).toBeEnabled();
      if (status === 403) {
        await expect(panel.getByLabel('Quét hoặc nhập mã kiện', { exact: true })).toBeEnabled();
        await expect(panel.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true })).toBeDisabled();
      }
      expect(state.mutations).toBe(before + (status === 403 ? 0 : 1));
    } finally {
      respond(503);
    }
  });
}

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

for (const [version, courierId] of [[2, '55555555-5555-4555-8555-555555555555'], [3, courier]] as const) {
  test('reassignment v' + version + ' never replays the previous load scan after a lost response', async ({ page }) => {
    const { state, full } = await fixture(page);
    state.loseNext = true;
    await scan(page, full.labels[0].barcode);
    const retry = page.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true });
    await expect(retry).toBeVisible();
    const original = state.writes[0];
    expect(original.match).toBe('"1"');
    await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();

    // Same assignment and parcels, new load. Version 3 returns to the original Courier.
    full.assignment.version = version;
    full.assignment.courierId = courierId;
    state.scanned = [];
    await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
    await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
    await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
    await expect(page.getByText('0/2 kiện đã quét bởi phiên Operations hiện tại.', { exact: true })).toBeVisible();
    await expect(retry).toHaveCount(0);
    await expect(page.getByText(original.key, { exact: false })).toHaveCount(0);
    expect(state.writes).toHaveLength(1);
    await scan(page, full.labels[0].barcode);
    await expect(page.getByText('1/2 kiện đã quét bởi phiên Operations hiện tại.', { exact: true })).toBeVisible();
    expect(state.writes).toHaveLength(2);
    expect(state.writes[1].match).toBe('"' + version + '"');
    expect(state.writes[1].key).not.toBe(original.key);
    expect(state.complete).toBe(false);
  });
}

for (const unknown of [false, true]) {
  test('Release denial removes the ' + (unknown ? 'retry' : 'receipt') + ' while Assignment READ remains valid', async ({ page }) => {
    const { state, full } = await fixture(page);
    const release = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
    const retry = release.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true });
    const read = release.getByRole('button', { name: 'Đọc lại bàn giao', exact: true });
    state.loseNext = unknown;
    await scan(page, full.labels[0].barcode);
    await expect(release.getByText(unknown ? /Chưa xác định kết quả yêu cầu/ : /Đã ghi nhận yêu cầu/)).toBeVisible();
    const key = state.writes[0].key;
    state.releaseStatus = 403;
    if (unknown) {
      await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
      await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
      await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
      await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
    } else {
      await read.click();
    }
    await expect(release.getByRole('alert')).toContainText('chưa có đủ quyền');
    await expect(page.getByLabel('Toàn bộ mã kiện trong phân công')).toContainText(full.labels[0].barcode);
    await expect(release.getByText(key, { exact: false })).toHaveCount(0);
    await expect(retry).toHaveCount(0);
    await expect(read).toBeEnabled();
    await expect(page.getByRole('button', { name: 'Trở về phân công' })).toBeEnabled();
    state.releaseStatus = 200;
    await read.click();
    await expect(release.getByText('1/2 kiện đã quét bởi phiên Operations hiện tại.', { exact: true })).toBeVisible();
    await expect(retry).toHaveCount(0);
    expect(state.writes).toHaveLength(1);
    expect(state.mutations).toBe(1);
  });
}

test('denied second scan removes the previous release receipt without clearing authorized assignment data', async ({ page }) => {
  const { state, full } = await fixture(page);
  const release = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
  await scan(page, full.labels[0].barcode);
  await expect(release.getByText(/Đã ghi nhận yêu cầu/)).toBeVisible();
  await expect(release.getByText('1/2 kiện đã quét bởi phiên Operations hiện tại.', { exact: true })).toBeVisible();
  state.releaseStatus = 403;
  await scan(page, full.labels[1].barcode);
  await expect(release.getByRole('alert')).toContainText('chưa có đủ quyền');
  await expect(page.getByLabel('Toàn bộ mã kiện trong phân công')).toContainText(full.labels[1].barcode);
  await expect(release.getByText(/Đã ghi nhận yêu cầu/)).toHaveCount(0);
  await expect(release.getByLabel('Quét hoặc nhập mã kiện')).toHaveCount(0);
  state.releaseStatus = 200;
  await release.getByRole('button', { name: 'Đọc lại bàn giao', exact: true }).click();
  await expect(release.getByLabel('Quét hoặc nhập mã kiện')).toHaveValue('');
  await expect(release.getByText('1/2 kiện đã quét bởi phiên Operations hiện tại.', { exact: true })).toBeVisible();
  expect(state.mutations).toBe(1);
});

for (const mode of ['reread', 'scan'] as const) {
  test('open Release discards the old receipt and assignment on reallocation during ' + mode, async ({ page }) => {
    const { state, full } = await fixture(page);
    const release = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
    const labels = page.getByLabel('Toàn bộ mã kiện trong phân công');
    await scan(page, full.labels[0].barcode);
    await expect(release.getByText('1/2 kiện đã quét bởi phiên Operations hiện tại.', { exact: true })).toBeVisible();
    await expect(release.getByText(/Đã ghi nhận yêu cầu/)).toBeVisible();
    const firstKey = state.writes[0].key;
    // The same Courier has the load again after two intervening assignment changes.
    full.assignment.version = 3;
    state.scanned = [];
    if (mode === 'reread') {
      await release.getByRole('button', { name: 'Đọc lại bàn giao', exact: true }).click();
    } else {
      state.releaseStatus = 412;
      await scan(page, full.labels[1].barcode);
    }
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(page.getByText(firstKey, { exact: false })).toHaveCount(0);
    await expect(labels).toHaveCount(0);
    await expect(release).toHaveCount(0);
    await expect(page.getByRole('alert')).toContainText('phân công đã thay đổi');
    state.releaseStatus = 200;
    await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
    await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
    await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
    await expect(release.getByText('0/2 kiện đã quét bởi phiên Operations hiện tại.', { exact: true })).toBeVisible();
    await expect(release.getByLabel('Quét hoặc nhập mã kiện')).toHaveValue('');
    expect(state.mutations).toBe(1);
    expect(state.complete).toBe(false);
  });
}

test('a transient missing release on remount does not replace the unresolved scan key', async ({ page }) => {
  const { state, full } = await fixture(page);
  state.loseNext = true;
  await scan(page, full.labels[0].barcode);
  const retry = page.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true });
  await expect(retry).toBeVisible();
  await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
  state.releaseStatus = 404;
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
  await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('hiện trạng kiện đã thay đổi');
  await expect(page.getByLabel('Quét hoặc nhập mã kiện')).toHaveCount(0);
  await expect(retry).toBeEnabled();
  state.releaseStatus = 200;
  await retry.click();
  await expect(page.getByText(/đã khôi phục kết quả cũ/)).toBeVisible();
  expect(state.writes).toHaveLength(2);
  expect(state.writes[1]).toEqual(state.writes[0]);
  expect(state.mutations).toBe(1);
});

test('a refreshed Ops account never submits a scan from the previous Station operator', async ({ page }) => {
  const { state, full } = await fixture(page);
  // The heading renders before the initial Release read completes.
  await expect(page.getByLabel('Quét hoặc nhập mã kiện', { exact: true })).toBeEditable();
  expect(state.releaseReads).toBe(1);
  await page.clock.install({ time: new Date() });
  state.actor = '88888888-8888-4888-8888-888888888888';
  state.expiry = new Date(Date.now() + 21 * 60000).toISOString();
  await page.clock.fastForward(16 * 60000);
  const directory = page.waitForResponse(response => response.url().endsWith('/ops/sites'));
  await scan(page, full.labels[0].barcode);
  await directory;
  await expect(page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true })).toBeEnabled();
  await expect(page.getByText(full.labels[0].barcode, { exact: true })).toHaveCount(0);
  expect(state.writes).toHaveLength(0);
  expect(state.mutations).toBe(0);
});

test('changing the Ops environment discards the unresolved Station request before another read', async ({ page }) => {
  const { state, full } = await fixture(page);
  state.loseNext = true;
  await scan(page, full.labels[0].barcode);
  const retry = page.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true });
  await expect(retry).toBeVisible();
  await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
  // Complete the remounted assignment read in TEST before advancing time.
  // Otherwise the simulated expiry can interrupt opening the assignment itself.
  const handover = page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true });
  await expect(handover).toBeEnabled();
  expect(state.releaseReads).toBe(1);
  await page.clock.install({ time: new Date() });
  state.environment = 'LOCAL';
  state.expiry = new Date(Date.now() + 21 * 60000).toISOString();
  await page.clock.fastForward(16 * 60000);
  await handover.click();
  await expect(page.getByLabel('Email nhân viên', { exact: true })).toBeVisible();
  await expect(retry).toHaveCount(0);
  await expect(page.getByText(state.writes[0].key, { exact: false })).toHaveCount(0);
  await expect(page.getByText(full.labels[0].barcode, { exact: true })).toHaveCount(0);
  expect(state.releaseReads).toBe(1);
  expect(state.writes).toHaveLength(1);
});

test('a lost final confirmation replaces the previous scan receipt and retries only the original load', async ({ page }) => {
  const { state, full } = await fixture(page);
  state.courierConfirmed = true;
  const release = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
  for (const [index, label] of full.labels.entries()) {
    await scan(page, label.barcode);
    await expect(release.getByText(`${index + 1}/2 kiện đã quét bởi phiên Operations hiện tại.`)).toBeVisible();
  }
  await expect(release.getByText(/Đã ghi nhận yêu cầu/)).toBeVisible();
  state.loseNext = true;
  await release.getByRole('checkbox').check();
  await release.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true }).click();
  const retry = release.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true });
  await expect(retry).toBeEnabled();
  await expect(release.getByText(/Đã ghi nhận yêu cầu/)).toHaveCount(0);
  await expect(release.getByRole('alert')).toContainText('xác nhận bàn giao toàn bộ tải');
  await expect(release).not.toContainText(state.writes[2].key);
  await expect(release.getByRole('checkbox')).toHaveCount(0);
  expect(state.writes).toHaveLength(3);
  await retry.click();
  await expect(release.getByText(/đã khôi phục kết quả cũ/)).toBeVisible();
  await expect(release.getByText(/Đã bàn giao toàn bộ tải cho Courier lúc/)).toBeVisible();
  await expect(retry).toHaveCount(0);
  expect(state.writes).toHaveLength(4);
  const receipt = release.getByText(state.writes[2].key, { exact: true });
  await expect(receipt).toBeHidden();
  await release.getByText('Mã biên nhận', { exact: true }).click();
  await expect(receipt).toBeVisible();
  expect(state.writes[3]).toEqual(state.writes[2]);
  expect(state.mutations).toBe(3);
});

for (const operation of ['SCAN', 'CONFIRM'] as const) {
  test('a saved ' + operation + ' followed by a failed reread offers only a read, never a second write', async ({ page }) => {
    const { state, full } = await fixture(page, 1);
    const panel = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
    state.courierConfirmed = true;
    if (operation === 'CONFIRM') {
      await scan(page, full.labels[0].barcode);
      await panel.getByRole('checkbox', { name: /^Tôi đã đối chiếu/ }).check();
    }
    const before = state.writes.length;
    state.failReadAfterWrite = true;
    if (operation === 'SCAN') await scan(page, full.labels[0].barcode);
    else await panel.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải' }).click();
    await expect(panel.getByText(/Đã ghi nhận yêu cầu/)).toBeVisible();
    await expect(panel.getByRole('alert')).toContainText('Đọc lại bàn giao');
    await expect(panel.getByRole('alert')).not.toContainText(/thử lại yêu cầu|xác minh kết quả/i);
    await expect(panel.getByRole('button', { name: 'Thử lại yêu cầu bàn giao' })).toHaveCount(0);
    await expect(panel.getByLabel('Quét hoặc nhập mã kiện')).toHaveCount(0);
    state.releaseStatus = 200;
    await panel.getByRole('button', { name: 'Đọc lại bàn giao', exact: true }).click();
    await expect(panel.getByText(operation === 'SCAN' ? /1\/1 kiện đã quét/ : /Đã bàn giao toàn bộ tải cho Courier lúc/)).toBeVisible();
    expect(state.writes).toHaveLength(before + 1);
    expect(state.mutations).toBe(before + 1);
  });
}

test('full scans distinguish a pending Courier from a server that has not authorized release', async ({ page }) => {
  const { state, full } = await fixture(page, 1);
  const panel = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
  const read = panel.getByRole('button', { name: 'Đọc lại bàn giao', exact: true });
  const attest = panel.getByRole('checkbox', { name: /^Tôi đã đối chiếu/ });
  await scan(page, full.labels[0].barcode);
  await expect(attest).toBeDisabled();
  await expect(attest).toHaveAccessibleDescription(/chờ Courier xác nhận/i);
  state.courierConfirmed = true;
  state.allowConfirm = false;
  await read.click();
  await expect(attest).toBeDisabled();
  await expect(attest).toHaveAccessibleDescription(/chưa thể bàn giao.*Đọc lại bàn giao/i);
  state.allowConfirm = true;
  await read.click();
  await expect(attest).toBeEnabled();
  await expect(attest).not.toBeChecked();
  expect(state.writes).toHaveLength(1);
});

test('Ops can isolate the remaining parcel in a large load and return to the full list before confirmation', async ({ page }) => {
  const { state, full } = await fixture(page, 201);
  await page.setViewportSize({ width: 390, height: 844 });
  const panel = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
  state.scanned = full.labels.slice(0, 200).map(label => label.parcelId);
  await panel.getByRole('button', { name: 'Đọc lại bàn giao', exact: true }).click();
  const filter = panel.getByRole('button', { name: 'Chỉ hiện kiện chưa quét (1)', exact: true });
  await filter.click();
  await expect(filter).toHaveAttribute('aria-pressed', 'true');
  await expect(panel.locator('tbody tr')).toHaveCount(1);
  await expect(panel.getByText(full.labels[200].barcode, { exact: true })).toBeVisible();
  await filter.click();
  await expect(panel.locator('tbody tr')).toHaveCount(201);
  await filter.click();
  state.courierConfirmed = true;
  await scan(page, full.labels[200].barcode);
  await expect(panel.locator('tbody tr')).toHaveCount(201);
  await expect(filter).toHaveCount(0);
  const list = panel.locator('#da-release-list');
  await list.evaluate(node => { node.scrollTop = node.scrollHeight; });
  await expect(panel.getByRole('columnheader', { name: 'Mã kiện' })).toBeInViewport();
  await expect(panel.getByRole('checkbox', { name: /^Tôi đã đối chiếu/ }).locator('..')).toHaveCSS('flex-direction', 'row');
  await expect(panel.getByRole('checkbox', { name: /^Tôi đã đối chiếu/ })).not.toBeChecked();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  expect(state.writes).toHaveLength(1);
  expect(state.complete).toBe(false);
});

test('a saved handover cannot reopen or switch movement on reread', async ({ page }) => {
  const { state, full } = await fixture(page);
  const panel = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
  const reread = panel.getByRole('button', { name: 'Đọc lại bàn giao', exact: true });
  state.courierConfirmed = true;
  for (const label of full.labels) await scan(page, label.barcode);
  await panel.getByRole('checkbox').check();
  state.failReadAfterWrite = true;
  await panel.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải' }).click();
  await expect(panel.getByRole('alert')).toContainText('Đọc lại bàn giao');
  const original = { complete: true, movementId: state.movementId, confirmedAt: state.confirmedAt };
  state.releaseStatus = 200;
  for (const change of [{ complete: false }, { movementId: state.actor }, { confirmedAt: '2026-04-07T09:15:01Z' }]) {
    Object.assign(state, original, change);
    await reread.click();
    await expect(panel.getByRole('alert')).toContainText('chưa khớp');
    await expect(panel.getByRole('checkbox')).toHaveCount(0);
    await expect(panel.getByRole('button')).toHaveCount(1);
    await expect(panel.getByRole('table')).toHaveCount(0);
  }
  Object.assign(state, original);
  await reread.click();
  await expect(panel.getByRole('cell', { name: 'Đã bàn giao', exact: true })).toHaveCount(2);
  await panel.getByText('Mã biên nhận', { exact: true }).click();
  await expect(panel.getByText(state.writes[2].key, { exact: true })).toBeVisible();
  expect(state.writes).toHaveLength(3);
});

test('reopened completed load stays read-only even if a later GET regresses', async ({ page }) => {
  const { state } = await fixture(page);
  const panel = page.getByRole('region', { name: 'Bàn giao cho Courier', exact: true });
  const reload = panel.getByRole('button', { name: 'Đọc lại bàn giao', exact: true });
  const completed = panel.getByRole('table', { name: 'Kiện đã bàn giao (2)' });
  state.courierConfirmed = state.complete = true;
  await reload.click();
  await expect(completed).toBeVisible();
  const movement = state.movementId;
  state.complete = false;
  await reload.click();
  await expect(reload).toBeEnabled();
  await expect(panel.getByLabel('Quét hoặc nhập mã kiện')).toHaveCount(0);
  await expect(panel.getByRole('alert')).toContainText('chưa khớp');
  state.complete = true;
  state.movementId = state.actor;
  await reload.click();
  await expect(reload).toBeEnabled();
  await expect(panel.getByRole('alert')).toContainText('chưa khớp');
  await expect(completed).toHaveCount(0);
  state.movementId = movement;
  await reload.click();
  await expect(completed).toBeVisible();
  await expect(panel.getByText('Mã biên nhận', { exact: true })).toHaveCount(0);
  expect(state.writes).toHaveLength(0);
});

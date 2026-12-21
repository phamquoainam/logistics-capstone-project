import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { assignmentFixture, assignmentId as id, assignmentSite as site, assignmentCourier as courier, assignmentShipment as shipment, assignmentTime as time } from '../unit-tests/fixtures/delivery-assignments';
import type { DeliveryAssignment } from '../src/customer/delivery-assignments';

// Intercepted presentation fixtures, never genuine producer/runtime acceptance.
async function fixture(page: Page, assigned = false) {
  const initial = assignmentFixture();
  const state = { assignment: (assigned ? initial.assignment : undefined) as DeliveryAssignment | undefined, count: 2, candidateStatus: 200, writeStatus: 200, listStatus: 200,
    writes: [] as { path: string; body: Record<string, unknown>; headers: Record<string,string> }[], poolRequests: 0 };
  await page.route('**/api/v1/**', async route => {
    const request = route.request(), path = new URL(request.url()).pathname;
    const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-assignment-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: shipment, expiresAt: new Date(Date.now()+900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: shipment, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path.endsWith('/logout')) return route.fulfill({ status: 204 });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: site, code: 'TEST-DEST', name: 'Synthetic Destination', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ','LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }] });
    if (path.endsWith('/delivery-assignment-candidates')) return state.candidateStatus === 200 ? reply({ items: [{ id: courier, displayName: 'Synthetic Courier A' }, { id: shipment, displayName: 'Synthetic Courier B' }], nextAfter: null }) : reply({ code: 'ASSIGNMENT_UNAVAILABLE' }, state.candidateStatus);
    if (path.endsWith('/delivery-eligibility')) {
      state.poolRequests++;
      const items = initial.labels.map(label => ({ ...label, custodyVersion: 5, route: { serviceCode: 'STANDARD', datasetVersion: 'SIM-1', destinationAreaCode: 'A2' }, status: 'ELIGIBLE', reasons: [] as string[] }));
      const unknown = { ...items[0], parcelId: '00000000-0000-4000-8000-000000000003', barcode: 'AP-P-00000000000040008000000000000003', status: 'UNKNOWN', reasons: ['RESTRICTION_SOURCE_INCOMPLETE'] };
      return reply({ schemaVersion: 'DESTINATION_DELIVERY_ELIGIBILITY_1', site: { id: site, code: 'TEST-DEST', type: 'STATION', areaCode: 'A2', version: 1 }, items: [...items, unknown], totalHeld: 3, nextAfter: null });
    }
    if (request.method() === 'POST' && path.includes('/delivery-assignments')) {
      const body = request.postDataJSON(); state.writes.push({ path, body, headers: request.headers() });
      if (state.writeStatus !== 200) return reply({ code: state.writeStatus === 503 ? 'ASSIGNMENT_UNAVAILABLE' : 'AUTHORITY_REQUIRED' }, state.writeStatus);
      const operation = path.endsWith('/revoke') ? 'REVOKE' : path.endsWith('/reassign') ? 'REASSIGN' : 'CREATE';
      state.assignment = { ...assignmentFixture(state.count).assignment, courierId: String(body.courierId ?? state.assignment?.courierId ?? courier),
        version: operation === 'CREATE' ? 1 : (state.assignment?.version ?? 1)+1, state: operation === 'REVOKE' ? 'REVOKED' : 'ASSIGNED' };
      const receipt = { id: shipment, assignmentId: id, operationKey: request.headers()['idempotency-key'], operation, committedVersion: state.assignment.version, committedAt: time, replayed: state.writes.length > 1 && operation === 'CREATE' };
      return reply({ assignment: state.assignment, receipt }, operation === 'CREATE' ? 201 : 200);
    }
    if (path.endsWith('/delivery-assignments')) {
      if (state.listStatus !== 200) return reply({ code: 'ASSIGNMENT_UNAVAILABLE' }, state.listStatus);
      const row = state.assignment;
      return reply({ items: row ? [{ id, siteId: site, courierId: row.courierId, version: row.version, state: row.state, parcelCount: row.items.length, updatedAt: time }] : [], nextAfter: null });
    }
    if (path.endsWith('/delivery-assignments/' + id) && state.assignment) return reply({ assignment: state.assignment, labels: assignmentFixture(state.count).labels });
    return reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
  });
  await page.goto('/ops/delivery-assignments');
  await expect(page.getByRole('heading', { name: 'Phân công giao hàng', exact: true })).toBeVisible();
  await expect(page.getByLabel('Station', { exact: true })).toHaveValue('TEST-DEST');
  await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
  return state;
}
const reattemptEnabled = process.env.VITE_DISPATCHER_REATTEMPT === '1';
const startAgain = 'Giao lại một kiện';
const checkAgain = 'Tra biên nhận giao lại';
const confirmAgain = 'Xác nhận giao lần hai';
const nextAssignment = '99999999-9999-4999-8999-999999999999';
const saved = { assignmentId: nextAssignment, assignmentVersion: 1, receiptId: shipment, committedAt: time };

async function openOriginal(page: Page) {
  await fixture(page, true);
  await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Toàn bộ 2 kiện · phiên bản 1' })).toBeVisible();
}
async function chooseParcel(page: Page) {
  await openOriginal(page);
  await page.getByRole('button', { name: startAgain }).click();
  await expect(page.getByRole('button', { name: confirmAgain })).toBeDisabled();
  await page.getByLabel('Kiện cần giao lại').selectOption(assignmentFixture().labels[1].parcelId);
  await page.getByRole('checkbox', { name: /Giao lại kiện/ }).check();
}
if (!reattemptEnabled) {
  test('reattempt action is absent by default', async ({ page }) => {
    await openOriginal(page);
    await expect(page.getByRole('button', { name: startAgain })).toHaveCount(0);
  });
} else {
  for (const width of [390, 1280]) test('lost reattempt response only recovers the original command at ' + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 844 });
    await chooseParcel(page);
    const calls: { path: string; key: string; body: unknown }[] = [];
    const path = '/api/v1/ops/sites/' + site + '/delivery-assignments/' + id + '/reattempt';
    await page.route('**/reattempt**', async route => {
      const req = route.request(), headers = req.headers();
      expect(req.method()).toBe('POST');
      expect(headers['if-match']).toBe('"1"');
      expect(headers['x-csrf-token']).toBe('synthetic-assignment-csrf-token');
      calls.push({ path: new URL(req.url()).pathname, key: headers['idempotency-key'], body: req.postDataJSON() });
      if (calls.length === 1) return route.abort();
      const status = calls.length === 2 ? 404 : 200;
      return route.fulfill({ status, headers: { 'Cache-Control': 'private, no-store' },
        json: status === 404 ? { code: 'RESOURCE_NOT_FOUND' } : saved });
    });
    await page.getByRole('button', { name: confirmAgain }).click();
    await expect(page.getByLabel('Kiện cần giao lại')).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Trở về phân công' })).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeDisabled();
    if (width === 1280) {
      await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
      await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
      await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
      await page.getByRole('button', { name: startAgain }).click();
      await expect(page.getByRole('button', { name: confirmAgain })).toHaveCount(0);
      await expect(page.getByLabel('Kiện cần giao lại')).toHaveValue(assignmentFixture().labels[1].parcelId);
    }
    await page.getByRole('button', { name: checkAgain }).click();
    await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
    await page.getByRole('button', { name: checkAgain }).click();
    await expect(page.getByText(nextAssignment, { exact: true })).toBeVisible();
    await expect(page.getByText(saved.receiptId, { exact: true })).toBeVisible();
    expect(calls[0].key).toMatch(/^[a-f0-9-]{36}$/);
    expect(calls).toEqual([path, path + '/receipt', path + '/receipt'].map(url => ({
      path: url, key: calls[0].key, body: assignmentFixture().assignment.items[1].binding,
    })));
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  });
  test('a successful reattempt uses one key and the new assignment opens on request only', async ({ page }) => {
    await chooseParcel(page);
    let submissions = 0;
    await page.route('**/reattempt', route => {
      submissions++;
      return route.fulfill({ headers: { 'Cache-Control': 'no-store' }, json: saved });
    });
    const full = assignmentFixture();
    let candidateReads = 0;
    await page.route('**/delivery-assignment-candidates**', route => {
      candidateReads++;
      return route.fallback();
    });
    await page.route('**/delivery-assignments/' + nextAssignment, route => route.fulfill({ json: {
      assignment: { ...full.assignment, id: nextAssignment, items: [{ ...full.assignment.items[1], custodyVersion: 6 }] },
      labels: [full.labels[1]],
    } }));
    await page.getByRole('button', { name: confirmAgain }).dblclick();
    await expect(page.getByText(nextAssignment, { exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Xem phân công mới' }).click();
    await expect(page.getByRole('heading', { name: 'Toàn bộ 1 kiện · phiên bản 1' })).toBeVisible();
    await expect(page.getByText(full.labels[1].barcode, { exact: true })).toBeVisible();
    expect(submissions).toBe(1);
    expect(candidateReads).toBe(0);
    await expect(page.getByText(saved.receiptId, { exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: /Bàn giao cho Courier|Giao lại một kiện|Lưu Courier mới|Thu hồi toàn bộ/ })).toHaveCount(0);
  });
  test('reattempt detail rejects changed custody or binding, retains receipt on read failure and clears on denial', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await chooseParcel(page);
    const full = assignmentFixture();
    const item = { ...full.assignment.items[1], custodyVersion: 6 };
    const next = { ...full.assignment, id: nextAssignment, items: [item] };
    const mismatches = [
      { ...next, courierId: shipment }, { ...next, version: 2 }, { ...next, state: 'REVOKED' },
      { ...next, items: [full.assignment.items[1]] },
      { ...next, items: [{ ...item, binding: full.assignment.items[0].binding }] },
      { ...next, items: [{ ...item, binding: { ...item.binding, shipmentId: courier } }] },
      { ...next, items: [full.assignment.items[0], item] },
    ];
    let posts = 0, reads = 0;
    await page.route('**/reattempt', route => {
      posts++;
      return route.fulfill({ headers: { 'Cache-Control': 'no-store' }, json: saved });
    });
    await page.route('**/delivery-assignments/' + nextAssignment, route => {
      const assignment = mismatches[reads++];
      if (!assignment) return route.fulfill({ status: reads === mismatches.length + 1 ? 503 : 403, json: {} });
      const labels = assignment.items.map(({ binding }) => ({ ...binding, barcode: 'AP-P-' + binding.parcelId.replaceAll('-', '') }));
      return route.fulfill({ json: { assignment, labels } });
    });
    await page.getByRole('button', { name: confirmAgain }).click();
    const view = page.getByRole('button', { name: 'Xem phân công mới' });
    for (let i = 0; i <= mismatches.length; i++) {
      await view.click();
      await expect(page.getByRole('alert')).toContainText('Chưa đối chiếu được phân công mới');
      await expect(view).toBeEnabled();
      await expect(page.getByText(saved.receiptId, { exact: true })).toBeVisible();
      await expect(page.getByRole('button', { name: confirmAgain })).toHaveCount(0);
      expect(reads).toBe(i + 1);
    }
    await view.click();
    await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
    await expect(page.getByText(saved.receiptId, { exact: true })).toHaveCount(0);
    await expect(page.getByText(full.labels[1].barcode, { exact: true })).toHaveCount(0);
    expect(posts).toBe(1);
  });
  test('revocation clears the view but a denied receipt never enables another reattempt', async ({ page }) => {
    await chooseParcel(page);
    const calls: { path: string; key: string; version: string; body: unknown }[] = [];
    await page.route('**/reattempt**', route => {
      const request = route.request(), headers = request.headers();
      calls.push({ path: new URL(request.url()).pathname, key: headers['idempotency-key'],
        version: headers['if-match'], body: request.postDataJSON() });
      const count = calls.length;
      if (count === 1) return route.fulfill({ headers: { 'Cache-Control': 'private' }, json: saved });
      if (count === 2) return route.fulfill({ headers: { 'Cache-Control': 'no-store' }, json: { ...saved, assignmentId: id } });
      if (count === 3) return route.fulfill({ headers: { 'Cache-Control': 'no-store' }, json: { ...saved, committedAt: '2026-02-29T08:00:00Z' } });
      if (count === 4) return route.fulfill({ status: 403, json: { code: 'AUTHORITY_REQUIRED' } });
      return route.fulfill({ headers: { 'Cache-Control': 'no-store' }, json: saved });
    });
    await page.getByRole('button', { name: confirmAgain }).click();
    for (let i = 0; i < 3; i++) {
      await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
      await page.getByRole('button', { name: checkAgain }).click();
    }
    await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
    await expect(page.getByText(assignmentFixture().labels[1].barcode, { exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: checkAgain })).toHaveCount(0);
    await expect(page.getByLabel('Station', { exact: true })).toHaveValue('');
    await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeDisabled();
    await page.getByRole('button', { name: 'Thử lại danh sách Station', exact: true }).click();
    await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
    await page.getByRole('button', { name: startAgain }).click();
    expect(calls).toHaveLength(4);
    await expect(page.getByRole('button', { name: confirmAgain })).toHaveCount(0);
    await expect(page.getByLabel('Kiện cần giao lại')).toBeDisabled();
    await page.getByRole('button', { name: checkAgain }).click();
    await expect(page.getByText(saved.receiptId, { exact: true })).toBeVisible();
    const path = '/api/v1/ops/sites/' + site + '/delivery-assignments/' + id + '/reattempt';
    expect(calls).toEqual(['', '/receipt', '/receipt', '/receipt', '/receipt'].map(suffix => ({
      path: path + suffix, key: calls[0].key, version: '"1"', body: assignmentFixture().assignment.items[1].binding,
    })));
  });
}

async function selectTwo(page: Page) {
  await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();
  for (const label of assignmentFixture().labels) await page.getByLabel('Chọn ' + label.barcode, { exact: true }).check();
  await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(courier);
  await page.getByLabel('Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', { exact: true }).check();
}
test('Dispatcher creates the exact selected set using actual candidate IDs and keeps UNKNOWN unselectable', async ({ page }) => {
  const state = await fixture(page); await selectTwo(page);
  await expect(page.getByLabel('Chọn AP-P-00000000000040008000000000000003', { exact: true })).toBeDisabled();
  await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
  await expect(page.getByText('Đã lưu phân công phiên bản 1. Người giữ kiện không thay đổi.', { exact: true })).toBeVisible();
  expect(state.writes).toHaveLength(1); expect(state.writes[0].body).toEqual({ courierId: courier, items: assignmentFixture().assignment.items.map(item => ({ ...item.binding, custodyVersion: 5 })) });
  expect(state.writes[0].headers.authorization).toBe('Bearer '+'o'.repeat(128)); expect(state.writes[0].headers['x-csrf-token']).toBe('synthetic-assignment-csrf-token');
  expect(state.writes[0].headers['if-match']).toBeUndefined(); expect(state.writes[0].headers['idempotency-key']).toMatch(/^[a-f0-9-]{36}$/);
  await page.getByRole('button', { name: 'Xem '+id.slice(-8), exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Toàn bộ 2 kiện · phiên bản 1', exact: true })).toBeVisible();
});
test('ambiguous assignment preserves the same immutable request and idempotency key for explicit retry', async ({ page }) => {
  const state = await fixture(page); await selectTwo(page); state.writeStatus = 503;
  await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định kết quả'); await expect(page.getByLabel('Courier đủ quyền', { exact: true })).toBeDisabled();
  state.writeStatus = 200; await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click();
  await expect(page.getByText(/Biên nhận yêu cầu trước/)).toBeVisible();
  expect(state.writes).toHaveLength(2); expect(state.writes[0]).toEqual(state.writes[1]);
});
test('assignment reassignment and whole-set revoke use canonical numeric version headers', async ({ page }) => {
  const state = await fixture(page); state.assignment = assignmentFixture().assignment;
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  await page.getByRole('button', { name: 'Xem '+id.slice(-8), exact: true }).click();
  await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(shipment); await page.getByLabel('Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', { exact: true }).check();
  await page.getByRole('button', { name: 'Lưu Courier mới', exact: true }).click();
  await expect(page.getByText('Đã lưu phân công phiên bản 2. Người giữ kiện không thay đổi.', { exact: true })).toBeVisible();
  expect(state.writes[0].path.endsWith('/reassign')).toBe(true); expect(state.writes[0].headers['if-match']).toBe('"1"');
  await page.getByRole('button', { name: 'Xem '+id.slice(-8), exact: true }).click(); await page.getByLabel('Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', { exact: true }).check();
  await page.getByRole('button', { name: 'Thu hồi toàn bộ phân công', exact: true }).click();
  await expect(page.getByText('Đã lưu phân công phiên bản 3. Người giữ kiện không thay đổi.', { exact: true })).toBeVisible();
  expect(state.writes[1].path.endsWith('/revoke')).toBe(true); expect(state.writes[1].headers['if-match']).toBe('"2"'); expect(state.writes[1].body).toEqual({});
});
test('candidate unavailable or forbidden clears private decisions and never becomes an empty successful pool', async ({ page }) => {
  const state = await fixture(page); state.candidateStatus = 503;
  await page.getByRole('button', { name: 'Phân công mới', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa thể đọc nguồn');
  await expect(page.getByLabel('Courier đủ quyền', { exact: true })).toHaveCount(0); await expect(page.getByRole('button', { name: 'Xác nhận phân công', exact: true })).toHaveCount(0);
  state.candidateStatus = 403; await page.getByRole('button', { name: 'Phân công mới', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
  expect(state.writes).toEqual([]); await expect(page.getByRole('table')).toHaveCount(0);
});
test('complete assignment detail renders all201 labels at desktop and narrow viewport', async ({ page }, testInfo) => {
  const state = await fixture(page); state.count = 201; state.assignment = assignmentFixture(201).assignment;
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click(); await page.getByRole('button', { name: 'Xem '+id.slice(-8), exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Toàn bộ 201 kiện · phiên bản 1', exact: true })).toBeVisible();
  await expect(page.getByText(assignmentFixture(201).labels[200].barcode, { exact: true })).toBeVisible();
  await page.screenshot({ path: testInfo.outputPath('assignment-desktop-fixture.png'), fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: testInfo.outputPath('assignment-narrow-fixture.png'), fullPage: true }); expect(state.writes).toEqual([]);
});

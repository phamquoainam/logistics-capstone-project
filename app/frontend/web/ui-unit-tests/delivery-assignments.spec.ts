import { failThenDeny } from './support/ops-read-denial';
import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { assignmentFixture, assignmentId as id, assignmentSite as site, assignmentCourier as courier, assignmentShipment as shipment, assignmentTime as time } from '../unit-tests/fixtures/delivery-assignments';
import type { DeliveryAssignment } from '../src/customer/delivery-assignments';
import { verifyOpsLogin } from '../runtime-tests/support/e-assignment';

test('COD login observer stops on the form error before /me and never submits twice', async ({ page }) => {
  const origin = 'https://127.0.0.1:44991';
  let logins = 0;
  await page.route('**/*', route => {
    const path = new URL(route.request().url()).pathname;
    if (path === '/ops/login') return route.fulfill({ contentType: 'text/html; charset=utf-8', body: `
      <form><button type="button">Đăng nhập</button></form>
      <script>
        document.querySelector('button').onclick = async () => {
          const form = document.querySelector('form');
          await fetch('/api/v1/ops-auth/csrf');
          if (!(await fetch('/api/v1/ops-auth/login', {method:'POST'})).ok) {
            form.insertAdjacentHTML('beforeend','<p role="alert">Không thể đăng nhập</p>');
            return;
          }
          await fetch('/api/v1/ops-auth/me');
          form.outerHTML = '<a href="/ops">Phân công giao hàng</a>';
        };
      </script>` });
    if (path.endsWith('/csrf')) return route.fulfill({ json: {} });
    if (path.endsWith('/login')) return route.fulfill({ status: ++logins === 1 ? 503 : 200, json: {} });
    if (path.endsWith('/me')) return route.fulfill({ json: { accountId: shipment, purpose: 'OPERATIONS', principalType: 'STAFF', environment: 'TEST' } });
    return route.abort();
  });
  await page.goto(origin + '/ops/login');
  await expect(verifyOpsLogin(page, origin, shipment, courier)).rejects.toThrow('E_OPS_SESSION_REQUIRED_CSRF_200_LOGIN_503_ME_0');
  expect(logins).toBe(1);
  await page.reload();
  await verifyOpsLogin(page, origin, shipment, courier);
  expect(logins).toBe(2);
});

// Intercepted presentation fixtures, never genuine producer/runtime acceptance.
async function fixture(page: Page, multipleSites = false) {
  const initial = assignmentFixture();
  const state = { reattemptStatus: 200, loseReattempt: false, actor: shipment, directoryId: String(site), denialBody: undefined as string | undefined, waitForWrite: undefined as Promise<void> | undefined, expiry: new Date(Date.now()+900000).toISOString(), assignment: undefined as DeliveryAssignment | undefined, count: 2, candidateStatus: 200, writeStatus: 200, listStatus: 200, partialResponse: false,
    assignmentLists: [] as string[], writes: [] as { path: string; body: Record<string, unknown>; headers: Record<string,string> }[], poolRequests: 0, poolUnavailable: false };
  let stored: { assignment: DeliveryAssignment; receipt: { operationKey: string } } | undefined;
  await page.route('**/api/v1/**', async route => {
    const request = route.request(), path = new URL(request.url()).pathname;
    const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-assignment-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: state.actor, expiresAt: state.expiry });
    if (path.endsWith('/me')) return reply({ accountId: state.actor, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path.endsWith('/logout')) return route.fulfill({ status: 204 });
    if (path === '/api/v1/ops/sites' && !state.directoryId) return reply({ sites: [] });
    if (path === '/api/v1/ops/sites') return reply({ sites: [...(multipleSites ? [{ id: '10000000-0000-4000-8000-000000000001', code: 'TEST-ORIGIN', name: 'Synthetic Origin', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ','LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }] : []), { id: state.directoryId, code: 'TEST-DEST', name: 'Synthetic Destination', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ','LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }] });
    if (path.endsWith('/delivery-assignment-candidates')) return state.candidateStatus === 200 ? reply({ items: [{ id: courier, displayName: 'Synthetic Courier A' }, { id: shipment, displayName: 'Synthetic Courier B' }], nextAfter: null }) : reply({ code: 'ASSIGNMENT_UNAVAILABLE' }, state.candidateStatus);
    if (path.endsWith('/delivery-eligibility')) {
      state.poolRequests++;
      const items = initial.labels.map(label => ({ ...label, custodyVersion: 5, route: { serviceCode: 'STANDARD', datasetVersion: 'SIM-1', destinationAreaCode: 'A2' }, status: 'ELIGIBLE', reasons: [] as string[] }));
      const unknown = { ...items[0], parcelId: '00000000-0000-4000-8000-000000000003', barcode: 'AP-P-00000000000040008000000000000003', status: 'UNKNOWN', reasons: ['RESTRICTION_SOURCE_INCOMPLETE'] };
      const exact = new URL(request.url()).searchParams.get('parcelId');
      if (!exact && state.poolUnavailable) return reply({ code: 'ELIGIBILITY_UNAVAILABLE' }, 503);
      const held = [...items, unknown].filter(item => !exact || item.parcelId === exact);
      return reply({ schemaVersion: 'DESTINATION_DELIVERY_ELIGIBILITY_1', site: { id: site, code: 'TEST-DEST', type: 'STATION', areaCode: 'A2', version: 1 }, items: held, totalHeld: held.length, nextAfter: null });
    }
    if (path.endsWith('/reattempt') || path.endsWith('/reattempt/receipt')) {
      state.writes.push({ path, body: request.postDataJSON(), headers: request.headers() });
      if (state.loseReattempt) { state.loseReattempt = false; return route.abort('failed'); }
      if (state.reattemptStatus !== 200) return reply({ code: 'STATE_CONFLICT' }, state.reattemptStatus);
      return reply({ assignmentId: site, assignmentVersion: 1, receiptId: courier, committedAt: time });
    }
    if (request.method() === 'POST' && path.includes('/delivery-assignments')) {
      const body = request.postDataJSON(); state.writes.push({ path, body, headers: request.headers() });
      await state.waitForWrite;
      if (state.denialBody !== undefined) return route.fulfill({ status: state.writeStatus, contentType: 'application/json', body: state.denialBody });
      if (state.writeStatus !== 200) return reply({ code: state.writeStatus === 503 ? 'ASSIGNMENT_UNAVAILABLE' : 'AUTHORITY_REQUIRED' }, state.writeStatus);
      if (stored && stored.receipt.operationKey === request.headers()['idempotency-key']) {
        return reply({ assignment: stored.assignment, receipt: { ...stored.receipt, replayed: true } });
      }
      const operation = path.endsWith('/revoke') ? 'REVOKE' : path.endsWith('/reassign') ? 'REASSIGN' : 'CREATE';
      state.assignment = { ...assignmentFixture(state.count).assignment, courierId: String(body.courierId ?? state.assignment?.courierId ?? courier),
        version: operation === 'CREATE' ? 1 : (state.assignment?.version ?? 1)+1, state: operation === 'REVOKE' ? 'REVOKED' : 'ASSIGNED' };
      const receipt = { id: shipment, assignmentId: id, operationKey: request.headers()['idempotency-key'], operation, committedVersion: state.assignment.version, committedAt: time, replayed: state.writes.length > 1 && state.writes[0].headers['idempotency-key'] === request.headers()['idempotency-key'] && operation === 'CREATE' };
      if (state.partialResponse) {
        stored = { assignment: state.assignment, receipt };
        return reply({ assignment: { ...state.assignment, items: state.assignment.items.slice(0, 1) }, receipt });
      }
      return reply({ assignment: state.assignment, receipt }, operation === 'CREATE' ? 201 : 200);
    }
    if (path.endsWith('/delivery-assignments')) {
      state.assignmentLists.push(path);
      if (multipleSites && !path.includes('/'+site+'/')) return reply({ code: 'AUTHORITY_REQUIRED' }, 403);
      if (state.listStatus !== 200) return reply({ code: 'ASSIGNMENT_UNAVAILABLE' }, state.listStatus);
      const row = state.assignment;
      return reply({ items: row ? [{ id, siteId: site, courierId: row.courierId, version: row.version, state: row.state, parcelCount: row.items.length, updatedAt: time }] : [], nextAfter: null });
    }
    if (path.endsWith('/delivery-assignments/' + id) && state.assignment) return reply({ assignment: state.assignment, labels: assignmentFixture(state.count).labels });
    return reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
  });
  await page.goto('/ops/delivery-assignments');
  await expect(page.getByRole('heading', { name: 'Phân công giao hàng', exact: true })).toBeVisible();
  await expect(page.getByLabel('Station', { exact: true })).toHaveValue(multipleSites ? '' : 'TEST-DEST');
  if (multipleSites) await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeDisabled();
  else await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
  return state;
}
async function selectTwo(page: Page) {
  await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();
  for (const label of assignmentFixture().labels) await page.getByLabel('Chọn ' + label.barcode, { exact: true }).check();
  await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(courier);
  await page.getByLabel('Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', { exact: true }).check();
}
test('a read-only supervisor can inspect eligible Couriers at the assigned station without dispatch controls', async ({ page }) => {
  const state = await fixture(page);
  await page.route('**/api/v1/ops/sites', route => route.fulfill({ json: { sites: [{
    id: site, code: 'TEST-DEST', name: 'Synthetic Destination', type: 'STATION', state: 'ACTIVE', version: 1,
    capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null,
    permissions: ['SITE_READ', 'DELIVERY_ASSIGNMENT_READ'], permissionsUntil: state.expiry,
  }] } }));
  await page.reload();
  const open = page.getByRole('button', { name: 'Xem nhân viên giao hàng' });
  await open.click();
  await expect(page.getByRole('region', { name: 'Nhân viên giao hàng theo trạm' }).getByRole('listitem')).toHaveCount(2);
  await expect(page.getByRole('button', { name: 'Phân công mới' })).toHaveCount(0);
  await expect(page.getByLabel('Courier đủ quyền', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Ẩn nhân viên giao hàng' }).click();
  state.candidateStatus = 403;
  await open.click();
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByText(/Synthetic Courier/)).toHaveCount(0);
  expect(state.writes).toEqual([]);
});

test('eligible Courier directory and suggestion share the station load without preselecting or writing', async ({ page }) => {
  const state = await fixture(page);
  state.assignment = assignmentFixture().assignment;
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  await page.getByRole('button', { name: 'Xem nhân viên giao hàng' }).click();
  const team = page.getByRole('region', { name: 'Nhân viên giao hàng theo trạm' });
  await expect(team.getByRole('listitem').first()).toContainText('Synthetic Courier B');
  await expect(team.getByRole('listitem').last()).toContainText('2 kiện');
  await page.getByRole('button', { name: 'Phân công mới' }).click();
  await expect(page.getByText('Đề xuất Synthetic Courier B')).toBeVisible();
  await expect(page.getByLabel('Courier đủ quyền', { exact: true })).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Xác nhận phân công' })).toBeDisabled();
  expect(state.writes).toEqual([]);
});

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
test('Dispatcher can reload a temporarily unavailable pool without writing an assignment', async ({ page }) => {
  const state = await fixture(page);
  state.poolUnavailable = true;
  const prepare = page.getByRole('button', { name: 'Phân công mới', exact: true });
  await prepare.click();
  await expect(page.getByRole('alert')).toContainText('Chưa thể đọc nguồn');
  await expect(page.getByRole('button', { name: 'Xác nhận phân công' })).toHaveCount(0);
  state.poolUnavailable = false;
  await prepare.click();
  await expect(page.getByRole('table', { name: 'Kiện tại Station', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Xác nhận phân công' })).toBeDisabled();
  expect(state.poolRequests).toBe(2);
  expect(state.writes).toHaveLength(0);
});
test('Dispatcher checks individual barcodes when the full pool is unavailable', async ({ page }) => {
  const state = await fixture(page);
  state.poolUnavailable = true;
  await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa thể đọc nguồn');
  const barcode = page.getByLabel('Mã kiện cần phân công');
  const find = page.getByRole('button', { name: 'Kiểm tra mã kiện', exact: true });
  await barcode.fill(assignmentFixture().labels[0].barcode + '0');
  await find.click();
  expect(state.poolRequests).toBe(1);
  await barcode.fill('AP-P-00000000000040008000000000000003');
  await find.click();
  await expect(page.getByLabel('Chọn AP-P-00000000000040008000000000000003')).toBeDisabled();
  for (const label of assignmentFixture().labels) {
    await barcode.fill(label.barcode);
    await find.click();
    await page.getByLabel('Chọn ' + label.barcode, { exact: true }).check();
  }
  await expect(page.getByText('Xem toàn bộ 2 kiện đã chọn', { exact: true })).toBeVisible();
  expect(state.writes).toHaveLength(0);
  await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(courier);
  await page.getByLabel('Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', { exact: true }).check();
  await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
  await expect(page.getByText(/Đã lưu phân công phiên bản 1/)).toBeVisible();
  expect(state.writes).toHaveLength(1);
  expect(state.writes[0].body.items).toEqual(assignmentFixture().assignment.items.map(item => ({ ...item.binding, custodyVersion: 5 })));
});
test('an unavailable exact read clears the earlier selection without writing', async ({ page }) => {
  const state = await fixture(page);
  await selectTwo(page);
  await page.route('**/delivery-eligibility?**', route => route.fulfill({ status: 503, json: { code: 'ELIGIBILITY_UNAVAILABLE' } }));
  await page.getByLabel('Mã kiện cần phân công').fill(assignmentFixture().labels[0].barcode);
  await page.getByRole('button', { name: 'Kiểm tra mã kiện' }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa thể đọc nguồn');
  await expect(page.getByRole('button', { name: 'Xác nhận phân công' })).toHaveCount(0);
  expect(state.writes).toHaveLength(0);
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
  const review = page.getByRole('dialog', { name: 'Thu hồi phân công?' });
  await review.getByRole('button', { name: 'Quay lại' }).click();
  await expect(review).toBeHidden();
  await page.getByRole('button', { name: 'Thu hồi toàn bộ phân công', exact: true }).click();
  await review.getByRole('button', { name: 'Thu hồi phân công', exact: true }).click();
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
  await expect(page.getByRole('list', { name: 'Toàn bộ mã kiện trong phân công' }).getByText(assignmentFixture(201).labels[200].barcode, { exact: true })).toBeVisible();
  await page.screenshot({ path: testInfo.outputPath('assignment-desktop-fixture.png'), fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: testInfo.outputPath('assignment-narrow-fixture.png'), fullPage: true }); expect(state.writes).toEqual([]);
});

test('a refreshed Ops account cannot retry the previous dispatcher command and is free to start its own', async ({ page }) => {
  const state = await fixture(page);
  await selectTwo(page);
  state.writeStatus = 503;
  await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
  const retry = page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true });
  await expect(retry).toBeVisible();
  expect(state.writes).toHaveLength(1);

  await page.clock.install({ time: new Date() });
  state.actor = '88888888-8888-4888-8888-888888888888';
  state.writeStatus = 200;
  state.expiry = new Date(Date.now() + 21 * 60000).toISOString();
  await page.clock.fastForward(16 * 60000);
  const directory = page.waitForResponse(response => response.url().endsWith('/ops/sites'));
  await retry.click();
  await directory;
  await expect(retry).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
  expect(state.writes).toHaveLength(1);
  await selectTwo(page);
  await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
  await expect(page.getByText(/Đã lưu phân công phiên bản 1/)).toBeVisible();
  expect(state.writes).toHaveLength(2);
  expect(state.writes[1].headers['idempotency-key']).not.toBe(state.writes[0].headers['idempotency-key']);
});

for (const action of ['Lưu Courier mới', 'Thu hồi toàn bộ phân công']) {
  test(action + ' never acknowledges a partial load and recovers only the original key', async ({ page }) => {
    const state = await fixture(page);
    state.assignment = assignmentFixture().assignment;
    await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
    await page.getByRole('button', { name: 'Xem '+id.slice(-8), exact: true }).click();
    if (action === 'Lưu Courier mới') await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(shipment);
    await page.getByLabel('Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', { exact: true }).check();
    state.partialResponse = true;
    await page.getByRole('button', { name: action, exact: true }).click();
    if (action === 'Thu hồi toàn bộ phân công') await page.getByRole('dialog').getByRole('button', { name: 'Thu hồi phân công', exact: true }).click();
    const retry = page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true });
    await expect(retry).toBeVisible();
    await expect(page.getByText(/Đã lưu phân công/)).toHaveCount(0);
    await expect(page.getByRole('button', { name: action, exact: true })).toBeDisabled();
    await retry.click();
    await expect(page.getByText(/Đã lưu phân công phiên bản 2 · Biên nhận yêu cầu trước/)).toBeVisible();
    expect(state.writes).toHaveLength(2);
    expect(state.writes[1].headers['idempotency-key']).toBe(state.writes[0].headers['idempotency-key']);
    expect(state.writes[1].headers['if-match']).toBe('"1"');
    expect(state.writes[1].body).toEqual(state.writes[0].body);
    expect(state.assignment.version).toBe(2);
  });
}
test('a failed list refresh keeps the verified receipt and does not resend a creation', async ({ page }) => {
  const state = await fixture(page);
  await selectTwo(page);
  state.listStatus = 503;
  await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
  await expect(page.getByText('Đã xác minh biên nhận. Bấm “Tải lại” để cập nhật danh sách phân công.')).toBeVisible();
  await expect(page.getByText(/Đã lưu phân công phiên bản 1/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu' })).toHaveCount(0);
  state.listStatus = 200;
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Xem '+id.slice(-8), exact: true })).toBeVisible();
  expect(state.writes).toHaveLength(1);
});

for (const width of [320, 390, 600, 1280]) {
  test('Assignment and pool fit the dispatcher viewport at ' + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 844 });
    const state = await fixture(page);
    state.assignment = assignmentFixture().assignment;
    await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
    const list = page.getByRole('table', { name: 'Phân công tại TEST-DEST' });
    const open = list.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true });
    await expect(open).toBeEnabled();
    await expect(list.getByRole('columnheader')).toHaveCount(5);
    await expect(list.getByRole('cell', { name: 'Đã phân công', exact: true })).toBeVisible();
    const fits = (table: Element) => {
      const region = table.parentElement!;
      const { left, right } = region.getBoundingClientRect();
      return region.scrollWidth <= region.clientWidth + 1 && left >= 0 && right <= window.innerWidth + 1
        && [...table.querySelectorAll<HTMLElement>('caption, td, button, input')].every(cell => {
          const rect = cell.getBoundingClientRect();
          return rect.left >= left - 1 && rect.right <= right + 1 && cell.scrollWidth <= cell.clientWidth + 1;
        });
    };
    expect.soft(await list.evaluate(fits)).toBe(true);
    if (width <= 600) expect.soft((await open.boundingBox())?.height).toBeGreaterThanOrEqual(44);
    await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();
    const pool = page.getByRole('table', { name: 'Kiện tại Station' });
    await expect(pool.getByRole('checkbox')).toHaveCount(3);
    expect.soft(await pool.evaluate(fits)).toBe(true);
    await expect(pool.getByRole('checkbox').last()).toBeDisabled();
    await expect(list).toHaveCount(0);
    await expect(pool.getByRole('cell', { name: assignmentFixture().labels[0].barcode, exact: true })).toBeVisible();
    await pool.getByRole('checkbox').first().check();
    await page.getByRole('button', { name: 'Về danh sách phân công', exact: true }).click();
    await expect(open).toBeEnabled();
    await expect(pool).toHaveCount(0);
    await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();
    await expect(pool.getByRole('checkbox').first()).not.toBeChecked();
    expect(state.writes).toHaveLength(0);
  });
}

async function leaveAssignments(page: Page) {
  await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('TEST-DEST');
}
async function returnToAssignments(page: Page) {
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Phân công giao hàng', exact: true })).toBeVisible();
}
for (const action of ['Xác nhận phân công', 'Lưu Courier mới', 'Thu hồi toàn bộ phân công']) {
  test(action + ' retains the original pending command when returning to the same Station', async ({ page }) => {
    const state = await fixture(page);
    if (action === 'Xác nhận phân công') await selectTwo(page);
    else {
      state.assignment = assignmentFixture().assignment;
      await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
      await page.getByRole('button', { name: 'Xem ' + id.slice(-8), exact: true }).click();
      if (action === 'Lưu Courier mới') await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(shipment);
      await page.getByLabel('Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', { exact: true }).check();
    }
    state.partialResponse = true;
    await page.getByRole('button', { name: action, exact: true }).click();
    if (action === 'Thu hồi toàn bộ phân công') await page.getByRole('dialog').getByRole('button', { name: 'Thu hồi phân công', exact: true }).click();
    const retry = page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true });
    await expect(retry).toBeVisible();
    await leaveAssignments(page);
    await returnToAssignments(page);
    await expect(retry).toBeEnabled();
    await expect(page.getByRole('alert')).toContainText(action + ' · 2 kiện tại TEST-DEST');
    await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeDisabled();
    await expect(page.getByText(/Đã lưu phân công/)).toHaveCount(0);
    expect(state.writes).toHaveLength(1);
    await retry.click();
    await expect(page.getByText(/Biên nhận yêu cầu trước/)).toBeVisible();
    expect(state.writes).toHaveLength(2);
    const [first, second] = state.writes;
    expect(second.path).toBe(first.path);
    expect(second.body).toEqual(first.body);
    expect(second.headers['idempotency-key']).toBe(first.headers['idempotency-key']);
    expect(second.headers['if-match']).toBe(first.headers['if-match']);
    expect(state.assignment?.version).toBe(action === 'Xác nhận phân công' ? 1 : 2);
    await leaveAssignments(page);
    await returnToAssignments(page);
    await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
    await expect(retry).toHaveCount(0);
  });
}

test('a transient list failure on return blocks both replay and replacement until Station READ succeeds', async ({ page }) => {
  const state = await fixture(page);
  await selectTwo(page);
  state.writeStatus = 503;
  await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
  const retry = page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true });
  await expect(retry).toBeVisible();
  await leaveAssignments(page);
  state.listStatus = 503;
  await returnToAssignments(page);
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(retry).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeDisabled();
  state.listStatus = state.writeStatus = 200;
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  await expect(retry).toBeEnabled();
  expect(state.writes).toHaveLength(1);
  await retry.click();
  await expect(page.getByText(/Đã lưu phân công/)).toBeVisible();
  expect(state.writes[1].headers['idempotency-key']).toBe(state.writes[0].headers['idempotency-key']);
});
for (const reason of ['read denial', 'site replaced', 'empty directory']) {
  test(reason + ' on remount discards the pending assignment across later recovery', async ({ page }) => {
    const state = await fixture(page);
    await selectTwo(page);
    state.writeStatus = 503;
    await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
    const retry = page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true });
    await expect(retry).toBeVisible();
    await leaveAssignments(page);
    if (reason === 'read denial') state.listStatus = 403;
    if (reason === 'site replaced') state.directoryId = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
    if (reason === 'empty directory') state.directoryId = '';
    await returnToAssignments(page);
    if (reason === 'read denial') await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
    else if (reason === 'empty directory') await expect(page.getByText(/Chưa có Station nhận hàng/)).toBeVisible();
    else await expect(page.getByText(/Chưa có phân công tại Station/)).toBeVisible();
    await expect(retry).toHaveCount(0);
    state.listStatus = 200;
    state.directoryId = site;
    if (reason === 'empty directory') await page.getByRole('button', { name: 'Tải lại danh sách Station' }).click();
    else {
      await leaveAssignments(page);
      await returnToAssignments(page);
    }
    await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
    await expect(retry).toHaveCount(0);
    expect(state.writes).toHaveLength(1);
  });
}
for (const status of [200, 403, 503]) {
  test('an assignment response ' + status + ' after leaving the screen resolves only that tab request', async ({ page }) => {
    const state = await fixture(page);
    await selectTwo(page);
    state.writeStatus = status;
    let resume!: () => void;
    state.waitForWrite = new Promise<void>(resolve => { resume = resolve; });
    try {
      await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
      await expect.poll(() => state.writes.length).toBe(1);
      await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
      await expect(page.getByRole('heading', { name: 'Tồn kho tại điểm' })).toBeVisible();
    } finally { resume(); }
    await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('TEST-DEST');
    await returnToAssignments(page);
    const retry = page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true });
    if (status === 503) {
      await expect(retry).toBeEnabled();
      state.writeStatus = 200;
      await retry.click();
      await expect(page.getByText(/Đã lưu phân công/)).toBeVisible();
      expect(state.writes).toHaveLength(2);
      expect(state.writes[0]).toEqual(state.writes[1]);
    } else {
      await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
      await expect(retry).toHaveCount(0);
      expect(state.writes).toHaveLength(1);
    }
  });
}
test('an operator replacement while away never offers the previous assignment retry', async ({ page }) => {
  const state = await fixture(page);
  await selectTwo(page);
  state.writeStatus = 503;
  await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
  const retry = page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true });
  await expect(retry).toBeVisible();
  await leaveAssignments(page);
  await page.clock.install({ time: new Date() });
  state.actor = '88888888-8888-4888-8888-888888888888';
  state.expiry = new Date(Date.now() + 21 * 60000).toISOString();
  await page.clock.fastForward(16 * 60000);
  await returnToAssignments(page);
  await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
  await expect(retry).toHaveCount(0);
  expect(state.writes).toHaveLength(1);
});
for (const denial of ['missing session', 'invalid response', 'contradictory code']) {
  test('assignment denial overrides ' + denial + ' and never offers replay', async ({ page }) => {
    const state = await fixture(page);
    await selectTwo(page);
    state.writeStatus = denial === 'missing session' ? 401 : 403;
    state.denialBody = denial === 'contradictory code' ? '{"code":"OUTCOME_UNKNOWN"}' : '';
    await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
    if (state.writeStatus === 401) await expect(page).toHaveURL(/\/ops\/login$/);
    else {
      await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền');
      await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeDisabled();
      await expect(page.getByRole('button', { name: 'Thử lại danh sách Station' })).toBeEnabled();
      await leaveAssignments(page);
      await returnToAssignments(page);
      await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
    }
    await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu' })).toHaveCount(0);
    await expect(page.getByLabel('Courier đủ quyền')).toHaveCount(0);
    expect(state.writes).toHaveLength(1);
  });
}

test('an unavailable pool cannot mask a later denial of Courier candidates', async ({ page }) => {
  const s = await fixture(page);
  await failThenDeny(page, '/delivery-eligibility', '/delivery-assignment-candidates');
  await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền phân công');
  await expect(page.getByRole('button', { name: 'Thử lại danh sách Station' })).toBeVisible();
  await expect(page.getByLabel('Courier đủ quyền')).toHaveCount(0);
  expect(s.writes).toEqual([]);
});

// Regression from the persistent runtime: directory scope is wider than assignment scope.
test('multiple directory sites await explicit selection without probing an unauthorized first site', async ({ page }) => {
  const state = await fixture(page, true);
  expect(state.assignmentLists).toEqual([]);
  await page.getByLabel('Station', { exact: true }).selectOption('TEST-DEST');
  await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
  expect(state.assignmentLists).toEqual(['/api/v1/ops/sites/'+site+'/delivery-assignments']);
  expect(state.writes).toEqual([]);
});

test('fresh directory after a site denial allows choosing another site without retaining denied data', async ({ page }) => {
  const state = await fixture(page, true);
  await page.getByLabel('Station', { exact: true }).selectOption('TEST-ORIGIN');
  await expect(page.getByRole('alert')).toContainText('chưa có đủ quyền phân công');
  await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeDisabled();
  await page.getByRole('button', { name: 'Thử lại danh sách Station' }).click();
  await expect(page.getByLabel('Station', { exact: true })).toHaveValue('');
  await page.getByLabel('Station', { exact: true }).selectOption('TEST-DEST');
  await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeEnabled();
  await expect(page.getByRole('alert')).toHaveCount(0);
  expect(state.assignmentLists).toHaveLength(2);
  expect(state.writes).toEqual([]);
});

test.describe('explicit TEST reattempt panel', () => {
  test.skip(process.env.VITE_DISPATCH_REATTEMPT_ENABLED !== 'true', 'Explicit TEST UI feature is off');
  async function open(page: Page) {
    const state = await fixture(page); state.assignment = assignmentFixture().assignment;
    await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
    await page.getByRole('button', { name: 'Xem '+id.slice(-8), exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Xét giao lại từng kiện' })).toBeVisible();
    return state;
  }
  test('requires explicit parcel confirmation and returns the new receipt without changing other parcels', async ({ page }) => {
    const state = await open(page);
    const submit = page.getByRole('button', { name: 'Duyệt giao lại', exact: true });
    await expect(submit).toBeDisabled();
    await page.getByLabel('Tôi xác nhận xét giao lại cho đúng Courier đang giữ kiện.').check();
    await submit.click();
    await expect(page.getByText('Đã duyệt giao lại · phiên bản 1.')).toBeVisible();
    expect(state.writes).toHaveLength(1);
    expect(state.writes[0].body).toEqual(assignmentFixture().assignment.items[0].binding);
    expect(state.writes[0].headers['if-match']).toBe('"1"');
  });
  test('lost response only looks up the same original key and body', async ({ page }) => {
    const state = await open(page);state.loseReattempt = true;
    const parcel = assignmentFixture().assignment.items[1].binding;
    const selection = page.getByLabel('Kiện cần xét giao lại');
    await selection.selectOption(parcel.parcelId);
    await page.getByLabel('Tôi xác nhận xét giao lại cho đúng Courier đang giữ kiện.').check();
    await page.getByRole('button', { name: 'Duyệt giao lại', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Tra cứu biên nhận giao lại' })).toBeVisible();
    expect(state.writes).toHaveLength(1);
    await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeDisabled();
    await leaveAssignments(page);
    await returnToAssignments(page);
    await page.getByRole('button', { name: 'Xem '+id.slice(-8), exact: true }).click();
    await expect(selection).toHaveValue(parcel.parcelId);
    await expect(selection).toBeDisabled();
    expect(state.writes[0].body).toEqual(parcel);
    await page.getByRole('button', { name: 'Tra cứu biên nhận giao lại' }).click();
    await expect(page.getByText('Đã duyệt giao lại · phiên bản 1.')).toBeVisible();
    expect(state.writes).toHaveLength(2);
    expect(state.writes[1].path).toBe(state.writes[0].path+'/receipt');
    expect(state.writes[1].headers['idempotency-key']).toBe(state.writes[0].headers['idempotency-key']);
    expect(state.writes[1].body).toEqual(state.writes[0].body);
  });
  test('policy or permission rejection never reports success', async ({ page }) => {
    const state = await open(page);state.reattemptStatus = 409;
    await page.getByLabel('Tôi xác nhận xét giao lại cho đúng Courier đang giữ kiện.').check();
    await page.getByRole('button', { name: 'Duyệt giao lại', exact: true }).click();
    await expect(page.getByText('Chưa đủ điều kiện hoặc quyền đã thay đổi. Không tạo giao lại; tải lại phân công để kiểm tra.')).toBeVisible();
    await expect(page.getByText('Đã duyệt giao lại · phiên bản 1.')).toHaveCount(0);
    expect(state.writes).toHaveLength(1);
  });
});

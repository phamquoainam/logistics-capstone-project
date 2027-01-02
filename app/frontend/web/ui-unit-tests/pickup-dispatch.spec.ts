import { test, expect } from '@playwright/test';
import { pickupOperations } from '../runtime-tests/support/pickup-operations';
import type { Page } from '@playwright/test';
import { assignmentSite as site, assignmentId as id, assignmentCourier as actor, assignmentShipment as other } from '../unit-tests/fixtures/delivery-assignments';

// Offline display fixtures only. No live staff session, assignment or owner address.
const enabled = process.env.VITE_PICKUP_DISPATCH === '1';
const searchEnabled = process.env.VITE_PICKUP_REQUEST_SEARCH === '1';
const courier = '55555555-5555-4555-8555-555555555555';
const alternate = '77777777-7777-4777-8777-777777777777';
const changedId = '88888888-8888-4888-8888-888888888888';
const replacementEnabled = process.env.VITE_PICKUP_REASSIGNMENT === '1';
async function prepare(page: Page, environment: 'LOCAL' | 'TEST' = 'TEST') {
  const calls: URL[] = [];
  const state = { status: 200, extra: false, directory: 200, empty: false, lost: false, missing: false,
    keys: [] as string[], reads: 0, assigned: false, changes: [] as string[], checks: [] as string[],
    denied: false, receiptId: other };
  await page.route('**/api/v1/**', async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname;
    const reply = (json: unknown, status = 200) => route.fulfill({ status, json, headers: { 'Cache-Control': 'no-store' } });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-operations-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: actor, expiresAt: new Date(Date.now()+900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: actor, displayName: 'Điều phối viên', principalType: 'STAFF', purpose: 'OPERATIONS', environment });
    if (path === '/api/v1/ops/sites') return reply({ sites: [site, other].map((stationId,i) => ({
      id: stationId, code: 'TRAM-' + (i + 1), name: i ? 'Trạm phía Nam' : 'Trạm trung tâm', type: 'STATION', state: 'ACTIVE',
      version: i+1, capabilities: ['SITE_READ'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null,
    })) });
    const target = '/api/v1/ops/sites/' + site + '/pickup-requests/' + id;
    if (path === target + '/couriers') {
      expect(request.method()).toBe('GET');
      expect(request.headers().accept).not.toContain('station-cargo');
      expect(request.headers().prefer).toBe('pickup-recommendation');
      if (url.searchParams.has('previousAssignmentId')) {
        expect(url.search).toBe('?stationVersion=1&requestVersion=4&limit=8&previousAssignmentId=' + other + '&previousAssignmentVersion=1');
        return reply({ stationId: site, stationVersion: 1, requestId: id, requestVersion: 4,
          items: [{ id: alternate, displayName: 'Lê Bình' }], nextAfter: null });
      }
      expect(url.search).toBe('?stationVersion=1&requestVersion=4&limit=8');
      if (state.directory !== 200) return reply({ code: 'AUTHORITY_REQUIRED' }, state.directory);
      return reply({ stationId: site, stationVersion: 1, requestId: id, requestVersion: 4,
        items: state.empty ? [] : [{ id: courier, displayName: 'Nguyễn An' }], nextAfter: null,
        recommendedCourierId: state.empty ? undefined : courier });
    }
    if (path.startsWith(target + '/assignments')) {
      const headers = request.headers();
      expect(headers['if-match']).toBe('"4"');
      if (path.startsWith(target + '/assignments/reassign')) {
        expect(request.method()).toBe('POST');
        expect(url.search).toBe('');
        expect(headers['x-csrf-token']).toBeTruthy();
        expect(request.postDataJSON()).toEqual({ stationVersion: 1, courierId: alternate,
          previousAssignmentId: other, previousAssignmentVersion: 1, reason: 'Đổi ca trực' });
        if (path === target + '/assignments/reassign/lookup') {
          state.checks.push(headers['idempotency-key']);
          if (state.missing) return reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
        } else {
          expect(path).toBe(target + '/assignments/reassign');
          state.changes.push(headers['idempotency-key']);
          if (state.lost) return route.abort();
        }
        return reply({ stationId: site, stationVersion: 1, requestId: id, requestVersion: 4, courierId: alternate,
          operationKey: state.changes[0], assignmentId: changedId, assignmentVersion: 2, parcelCount: 2, assignedAt: '2026-12-16T00:01:00Z' });
      }
      if (request.method() === 'POST') {
        expect(request.postDataJSON()).toEqual({ stationVersion: 1, courierId: courier });
        expect(headers['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/);
        state.keys.push(headers['idempotency-key']);
        if (state.lost) return route.abort();
      } else {
        state.reads++;
        expect(path).toBe(target + '/assignments/commands/' + state.keys[0]);
        expect(url.searchParams.get('courierId')).toBe(courier);
        expect(headers['idempotency-key']).toBeUndefined();
        if (state.denied) return reply({ code: 'AUTHORITY_REQUIRED' }, 403);
        if (state.missing) return reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
      }
      state.assigned = true;
      return reply({ stationId: site, stationVersion: 1, requestId: id, requestVersion: 4, courierId: courier,
        operationKey: state.keys[0], assignmentId: state.receiptId, assignmentVersion: 1, parcelCount: 2, assignedAt: '2026-12-16T00:00:00Z' });
    }
    if (path.endsWith('/pickup-requests')) {
      calls.push(url);
      expect(request.method()).toBe('GET');
      if (state.status !== 200) return reply({ code: state.status === 403 ? 'AUTHORITY_REQUIRED' : 'PICKUP_POOL_UNAVAILABLE' }, state.status);
      const second = path.includes(other);
      const row = { requestId: id, requestVersion: 4, start: '2026-12-16T01:00:00Z', end: '2026-12-16T02:00:00Z',
        zone: 'Asia/Ho_Chi_Minh', locality: second ? 'Khu vực Nam' : 'Khu vực trung tâm', administrativeArea: 'Tỉnh mẫu', parcelCount: 2 };
      const exact = url.searchParams.get('requestId');
      const filtered = !exact && url.searchParams.has('date');
      const last = url.searchParams.has('afterRequestId');
      return reply({ stationId: second ? other : site, stationVersion: second ? 2 : 1,
        items: state.assigned || filtered && !last || exact && exact !== id ? [] : [state.extra ? { ...row, addressLine: 'Không hiển thị' } : row],
        next: filtered && !last ? { requestId: actor, recordedAt: '2026-12-16T00:00:00.123456Z' } : null });
    }
    return reply({ code: 'RESOURCE_NOT_FOUND' },404);
  });
  await page.goto('/ops/pickup-requests');
  if (!enabled) return { calls, state };
  await expect(page.getByRole('heading', { name: 'Điều phối lấy hàng' })).toBeVisible();
  await expect(page.getByText('Khu vực trung tâm')).toBeVisible();
  return { calls, state };
}

if (enabled && process.env.VITE_PICKUP_RECOVERY === '1') for (const outcome of ['lost', 'revoked']) {
  test('Dispatcher confirms only the sender proposal at the current station · ' + outcome, async ({ page }) => {
    await prepare(page);
    const proposal = { consentId: changedId, requestId: id, requestVersion: 4,
      start: '2027-03-03T04:00:00Z', end: '2027-03-03T05:00:00Z', zone: 'Asia/Ho_Chi_Minh' };
    const keys: string[] = [];
    const base = '/api/v1/ops/sites/' + site + '/pickup-recoveries';
    await page.route('**' + base + '**', async route => {
      const req = route.request(), url = new URL(req.url());
      const headers = { 'Cache-Control': 'no-store' };
      if (req.method() === 'GET') {
        expect(url.pathname + url.search).toBe(base + '?stationVersion=1');
        return route.fulfill({ headers, json: [proposal] });
      }
      expect(req.method()).toBe('POST');
      expect(url.pathname + url.search).toBe(base + '/' + proposal.consentId);
      expect(req.postDataJSON()).toEqual({ stationVersion: 1 });
      keys.push(req.headers()['idempotency-key']);
      if (outcome === 'revoked') return route.fulfill({ status: 403, headers, json: { code: 'FORBIDDEN' } });
      if (keys.length === 1) return route.abort('failed');
      return route.fulfill({ headers, json: proposal });
    });
    const panel = page.getByRole('region', { name: 'Đổi lịch sau lần lấy hàng không thành công' });
    const load = panel.getByRole('button', { name: 'Xem đề xuất đổi lịch tại trạm' });
    await load.click();
    await expect(panel).toContainText(id);
    expect(keys).toHaveLength(0);
    await panel.getByRole('button', { name: 'Xác nhận đổi lịch' }).click();
    if (outcome === 'revoked') {
      await expect(panel).toContainText('Không thể đổi lịch');
      await expect(panel.getByRole('button', { name: 'Gửi lại đúng yêu cầu' })).toHaveCount(0);
      expect(keys).toHaveLength(1);
    } else {
      await expect(panel).toContainText('Chưa rõ kết quả');
      await expect(load).toBeDisabled();
      expect(keys).toHaveLength(1);
      await panel.getByRole('button', { name: 'Gửi lại đúng yêu cầu' }).click();
      await expect(panel).toContainText('Hãy phân công lại yêu cầu');
      expect(keys[0]).toBeTruthy();
      expect(keys).toEqual([keys[0], keys[0]]);
    }
    await expect(panel.getByRole('table')).toHaveCount(0);
  });
}

if (enabled) test('Operations session check is announced before any Pickup data can appear', async ({ page }) => {
  let resume!: () => void;
  const gate = new Promise<void>(done => { resume = done; });
  await page.route('**/api/v1/ops-auth/**', async route => { await gate; await route.abort(); });
  try {
    await page.goto('/ops/pickup-requests');
    await expect(page.getByRole('heading', { name: 'Đang kiểm tra phiên đăng nhập' })).toBeVisible();
    await expect(page.getByRole('status')).toHaveText('Vui lòng chờ trong giây lát…');
    await expect(page.getByRole('searchbox')).toHaveCount(0);
  } finally { resume(); }
});

if (!enabled) test('default bundle hides the opt-in route and sends no Pool request', async ({ page }) => {
  const { calls } = await prepare(page);
  await expect(page).toHaveURL(/\/ops\/station$/);
  await expect(page.getByRole('button', { name: 'Đăng xuất' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Điều phối lấy hàng' })).toHaveCount(0);
  expect(calls).toHaveLength(0);
});

if (enabled) for (const width of [390, 1280]) test('Dispatcher reads a Station-local window at ' + width, async ({ page }, info) => {
  await page.setViewportSize({ width, height: 860 });
  const { calls } = await prepare(page);
  await expect(page.getByText('08:00')).toBeVisible();
  await expect(page.getByText(id)).toBeVisible();
  await expect(page.getByText('1 yêu cầu · 2 kiện trên trang này')).toBeVisible();
  if (!searchEnabled) await expect(page.getByRole('searchbox', { name: 'Mã yêu cầu' })).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  expect(await page.locator('.pd-list .si-table').evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true);
  expect(await page.getByText(id).evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true);
  await page.screenshot({ path: info.outputPath('pool-' + width + '.png'), fullPage: true });
  await page.getByLabel('Ngày lấy hàng').fill('2026-12-16');
  await expect(page.getByText(/Trang này không có/)).toBeVisible();
  await page.getByRole('button', { name: 'Trang sau' }).click();
  await expect(page.getByText('Khu vực trung tâm')).toBeVisible();
  expect(calls.at(-1)?.searchParams.get('afterRecordedAt')).toBe('2026-12-16T00:00:00.123456Z');
  await page.getByLabel('Trạm lấy hàng').selectOption(other);
  await expect(page.getByText(/Trang này không có/)).toBeVisible();
  expect(calls.at(-1)?.searchParams.has('afterRequestId')).toBe(false);
  expect(calls.at(-1)?.searchParams.get('stationVersion')).toBe('2');
  await page.getByRole('button', { name: 'Xóa ngày' }).click();
  await expect(page.getByText('Khu vực Nam')).toBeVisible();
  await expect(page.getByText('Khu vực trung tâm')).toHaveCount(0);
});

if (enabled && searchEnabled) for (const width of [390,1280]) test('find a request across pages and keep the selection at ' + width, async ({ page }, info) => {
  await page.setViewportSize({ width, height: 860 });
  const { calls } = await prepare(page);
  await page.getByLabel('Ngày lấy hàng').fill('2026-12-16');
  await page.getByRole('button', { name: 'Trang sau' }).click();
  await expect(page.getByText('Khu vực trung tâm')).toBeVisible();
  const search = page.getByRole('searchbox', { name: 'Mã yêu cầu' });
  const before = calls.length;
  await search.fill('missing');
  await expect(search).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByRole('button', { name: /Phân công yêu cầu/ })).toHaveCount(0);
  expect(calls).toHaveLength(before);
  await search.fill(other);
  await expect(page.getByText(/Không có yêu cầu chờ phân công/)).toBeVisible();
  await search.fill(' ' + id.toUpperCase() + ' ');
  await expect(page.getByText('Khu vực trung tâm')).toBeVisible();
  expect(calls.at(-1)?.searchParams.get('requestId')).toBe(id);
  expect(calls.at(-1)?.searchParams.get('date')).toBe('2026-12-16');
  expect(calls.at(-1)?.searchParams.has('afterRequestId')).toBe(false);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  await page.screenshot({ path: info.outputPath('search-' + width + '.png'), fullPage: true });
  await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
  await page.getByRole('button', { name: 'Về danh sách' }).click();
  await expect(search).toHaveValue(id);
  await page.getByLabel('Trạm lấy hàng').selectOption(other);
  await expect(page.getByText(/Trang này không có/)).toBeVisible();
  await expect(search).toHaveValue('');
  expect(calls.at(-1)?.searchParams.has('requestId')).toBe(false);
});

if (enabled) for (const width of [390,1280]) test('choose, confirm and recover the original command at ' + width, async ({ page }, info) => {
  await page.setViewportSize({ width, height: 860 });
  const { state } = await prepare(page);
  state.lost = true;
  await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
  const confirm = page.getByRole('button', { name: 'Xác nhận phân công' });
  await expect(page.getByText(/Còn nhiều lượt nhận nhất/)).toBeVisible();
  await expect(confirm).toBeDisabled();
  await page.getByRole('radio', { name: /Nguyễn An/ }).check();
  await expect(confirm).toBeEnabled();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  await page.screenshot({ path: info.outputPath('choose-' + width + '.png'), fullPage: true });
  await confirm.click();
  await expect(page.getByRole('alert')).toContainText('Chưa rõ');
  await expect(page.getByText('Nguyễn An')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Gửi lại yêu cầu' })).toHaveCount(0);
  await page.evaluate(() => window.dispatchEvent(new Event('pagehide')));
  await expect(page.getByRole('alert')).toHaveCount(0);
  await page.evaluate(() => window.dispatchEvent(new Event('pageshow')));
  expect(state.keys).toHaveLength(1);
  state.missing = width === 390;
  await page.getByRole('button', { name: 'Tra biên nhận' }).click();
  if (state.missing) {
    state.lost = false;
    await page.getByRole('button', { name: 'Gửi lại yêu cầu' }).click();
  }
  await expect(page.getByText('Đã phân công lấy hàng')).toBeVisible();
  expect(state.reads).toBe(1);
  expect(state.keys).toHaveLength(state.missing ? 2 : 1);
  expect(new Set(state.keys).size).toBe(1);
  await page.getByRole('button', { name: 'Về danh sách' }).click();
  await expect(page.getByText(/Không có yêu cầu chờ/)).toBeVisible();
});

async function returnToDispatch(page: Page) {
  await page.evaluate(() => window.dispatchEvent(new Event('pagehide')));
  await expect(page.locator('.pd-choice')).toHaveCount(0);
  await page.evaluate(() => window.dispatchEvent(new Event('pageshow')));
}

if (enabled) for (const result of ['denied', 'missing', 'different', 'same']) test('receipt on return with SITE_READ and ' + result, async ({ page }) => {
  const { state } = await prepare(page);
  await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
  await page.getByRole('radio', { name: /Nguyễn An/ }).check();
  await page.getByRole('button', { name: 'Xác nhận phân công' }).click();
  await expect(page.getByText(other)).toBeVisible();
  state.denied = result === 'denied';
  state.missing = result === 'missing';
  if (result === 'different') state.receiptId = changedId;
  await returnToDispatch(page);
  if (result === 'same') {
    await expect(page.getByText(other)).toBeVisible();
  } else {
    await expect(page.getByRole('alert')).toContainText(result === 'denied' ? 'quyền' : 'biên nhận');
    await expect(page.getByText(other)).toHaveCount(0);
    await expect(page.getByText(changedId)).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Đổi nhân viên' })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Gửi lại yêu cầu' })).toHaveCount(0);
  }
  expect(state.keys).toHaveLength(1);
  expect(state.reads).toBe(1);
});

if (enabled) test('a late write response and a previous 404 cannot authorize a retry after leaving', async ({ page }) => {
  const { state } = await prepare(page);
  let resume!: () => void;
  const gate = new Promise<void>(done => { resume = done; });
  await page.route('**/assignments', async route => { await gate; await route.fallback(); });
  await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
  await page.getByRole('radio', { name: /Nguyễn An/ }).check();
  try {
    const sent = page.waitForRequest(req => req.method() === 'POST' && req.url().endsWith('/assignments'));
    await page.getByRole('button', { name: 'Xác nhận phân công' }).click();
    await sent;
    await returnToDispatch(page);
  } finally { resume(); }
  await expect.poll(() => state.keys.length).toBe(1);
  state.missing = true;
  await page.getByRole('button', { name: 'Tra biên nhận' }).click();
  await expect(page.getByRole('button', { name: 'Gửi lại yêu cầu' })).toBeVisible();
  await returnToDispatch(page);
  state.missing = false;
  await expect(page.getByRole('button', { name: 'Tra biên nhận' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Gửi lại yêu cầu' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Tra biên nhận' }).click();
  await expect(page.getByText(other)).toBeVisible();
  expect(state.keys).toHaveLength(1);
  expect(state.reads).toBe(2);
});

if (enabled && replacementEnabled) test('reload can recover a pickup receipt but a missing lookup never resubmits', async ({ page }) => {
  const { state } = await prepare(page);
  await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
  await page.getByRole('radio', { name: /Nguyễn An/ }).check();
  await page.getByRole('button', { name: 'Xác nhận phân công' }).click();
  await expect(page.getByRole('button', { name: 'Thu hồi phân công' })).toBeVisible();
  const reference = await page.getByLabel('Mã tra cứu biên nhận').inputValue();
  expect(reference).toContain(state.keys[0]);
  for (const missing of [true, false]) {
    state.missing = missing;
    await page.reload();
    await page.getByText('Tra biên nhận phân công', { exact: true }).click();
    await page.getByLabel('Mã tra cứu đã giữ từ lần gửi trước').fill(reference);
    await page.getByRole('button', { name: 'Tra biên nhận', exact: true }).click();
    if (missing) {
      await expect(page.getByText(/Chưa xác minh được biên nhận/)).toBeVisible();
      await expect(page.getByRole('button', { name: /Gửi lại|Thu hồi phân công/ })).toHaveCount(0);
    } else await expect(page.getByRole('button', { name: 'Thu hồi phân công' })).toBeVisible();
    expect(state.keys).toHaveLength(1);
  }
  expect(state.reads).toBe(2);
});

if (enabled && replacementEnabled) test('pickup revocation stays hidden on LOCAL without disabling reassignment', async ({ page }) => {
  await prepare(page, 'LOCAL');
  await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
  await page.getByRole('radio', { name: /Nguyễn An/ }).check();
  await page.getByRole('button', { name: 'Xác nhận phân công' }).click();
  await expect(page.getByRole('button', { name: 'Đổi nhân viên' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Thu hồi phân công' })).toHaveCount(0);
});

if (enabled && replacementEnabled) for (const conflict of [true, false]) test('pickup revocation requires a reason and binds the original assignment · ' + (conflict ? 'stale' : 'recovery'), async ({ page }, info) => {
  if (!conflict) await page.setViewportSize({ width: 390, height: 860 });
  const { state, calls } = await prepare(page);
  await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
  await page.getByRole('radio', { name: /Nguyễn An/ }).check();
  await page.getByRole('button', { name: 'Xác nhận phân công' }).click();
  const keys: string[] = [];
  const base = '/api/v1/ops/sites/' + site + '/pickup-requests/' + id + '/assignments/revoke';
  await page.route('**' + base + '**', route => {
    const req = route.request();
    expect(req.method()).toBe('POST');
    expect(new URL(req.url()).pathname).toBe(keys.length ? base + '/lookup' : base);
    expect(new URL(req.url()).search).toBe('');
    expect(req.headers()['x-csrf-token']).toBeTruthy();
    expect(req.headers()['if-match']).toBe('"4"');
    expect(req.postDataJSON()).toEqual({ stationVersion: 1, courierId: courier, previousAssignmentId: other,
      previousAssignmentVersion: 1, reason: 'Đổi ca' });
    keys.push(req.headers()['idempotency-key']);
    const headers = { 'Cache-Control': 'no-store' };
    if (conflict) return route.fulfill({ status: 409, headers, json: { code: 'CONFLICT' } });
    if (keys.length === 1) return route.abort();
    state.assigned = false;
    return route.fulfill({ headers, json: { stationId: site, stationVersion: 1, requestId: id, requestVersion: 4, courierId: courier,
      operationKey: keys[0], assignmentId: other, assignmentVersion: 2, parcelCount: 2, revokedAt: '2026-12-16T00:01:00Z' } });
  });
  await page.getByRole('button', { name: 'Thu hồi phân công' }).click();
  await expect(page.getByRole('heading', { name: 'Thu hồi phân công lấy hàng' })).toBeFocused();
  const confirm = page.getByRole('button', { name: 'Xác nhận thu hồi' });
  await expect(confirm).toBeDisabled();
  await page.getByLabel('Lý do thu hồi').fill('x'.repeat(251));
  await expect(confirm).toBeDisabled();
  await page.getByLabel('Lý do thu hồi').fill(' Đổi ca ');
  if (!conflict) {
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
    await page.screenshot({ path: info.outputPath('revoke-390.png'), fullPage: true });
  }
  await confirm.click();
  if (conflict) {
    await expect(page.getByRole('alert')).toContainText('Không thể thu hồi');
    expect(keys).toHaveLength(1);
  } else {
    await expect(page.getByRole('alert')).toContainText('Chưa rõ kết quả');
    await returnToDispatch(page);
    await expect(page.getByRole('button', { name: 'Gửi lại yêu cầu' })).toHaveCount(0);
    await page.getByRole('button', { name: 'Tra biên nhận' }).click();
    await expect(page.getByRole('heading', { name: 'Đã thu hồi phân công lấy hàng' })).toBeVisible();
    expect(keys).toEqual([keys[0], keys[0]]);
    if (searchEnabled) {
      await page.getByRole('button', { name: 'Tìm lại yêu cầu' }).click();
      await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
      expect(calls.at(-1)?.searchParams.get('requestId')).toBe(id);
      await expect(page.getByRole('button', { name: 'Xác nhận phân công' })).toBeDisabled();
      expect(state.keys).toHaveLength(1);
    }
  }
  expect(keys[0]).not.toBe(state.keys[0]);
  await expect(page.getByRole('button', { name: 'Đổi nhân viên' })).toHaveCount(0);
});

if (enabled) for (const width of [390, 1280]) test('replacement requires a reason and recovers the exact new key at ' + width, async ({ page }, info) => {
  await page.setViewportSize({ width, height: 860 });
  const { state } = await prepare(page);
  await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
  await page.getByRole('radio', { name: /Nguyễn An/ }).check();
  await page.getByRole('button', { name: 'Xác nhận phân công' }).click();
  await expect(page.getByText('Đã phân công lấy hàng')).toBeVisible();
  const edit = page.getByRole('button', { name: 'Đổi nhân viên' });
  if (!replacementEnabled) {
    await expect(edit).toHaveCount(0);
    expect(state.changes).toHaveLength(0);
    return;
  }
  await edit.click();
  await page.getByRole('radio', { name: /Lê Bình/ }).check();
  await expect(page.getByText('Khu vực trung tâm')).toHaveCount(0);
  const confirm = page.getByRole('button', { name: 'Xác nhận đổi nhân viên' });
  await expect(confirm).toBeDisabled();
  const reason = page.getByLabel('Lý do đổi nhân viên');
  await reason.fill('   ');
  await expect(confirm).toBeDisabled();
  await reason.fill('Đổi ca trực');
  await expect(confirm).toBeEnabled();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  await page.screenshot({ path: info.outputPath('change-' + width + '.png'), fullPage: true });
  state.lost = true;
  await confirm.click();
  await expect(page.getByText(/Chưa rõ kết quả/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Gửi lại yêu cầu' })).toHaveCount(0);
  state.missing = width === 390;
  await page.getByRole('button', { name: 'Tra biên nhận' }).click();
  if (state.missing) {
    state.lost = false;
    await page.getByRole('button', { name: 'Gửi lại yêu cầu' }).click();
  }
  await expect(page.getByText('Đã đổi nhân viên lấy hàng')).toBeVisible();
  await expect(page.getByText(changedId)).toBeVisible();
  expect(state.changes[0]).not.toBe(state.keys[0]);
  expect(state.checks).toEqual([state.changes[0]]);
  expect(state.changes).toHaveLength(state.missing ? 2 : 1);
  expect(new Set(state.changes).size).toBe(1);
  await returnToDispatch(page);
  await expect(page.getByText(/Không có yêu cầu chờ/)).toBeVisible();
  await expect(page.getByText(changedId)).toHaveCount(0);
  expect(state.checks).toEqual([state.changes[0]]);
  expect(state.reads).toBe(0);
});

if (enabled) test('empty schedule, revoked assignment permission and stale request never offer a write', async ({ page }) => {
  const { state } = await prepare(page);
  for (const status of [200,403,412,503]) {
    state.directory = status;
    state.empty = true;
    await page.getByRole('button', { name: /Phân công yêu cầu/ }).click();
    if (status === 200) await expect(page.getByText(/Chưa có nhân viên/)).toBeVisible();
    else {
      await expect(page.getByRole('alert')).toContainText(status === 403 ? 'không có quyền' : status === 412 ? 'đã thay đổi' : 'Chưa kiểm tra');
      await expect(page.getByText('Khu vực trung tâm')).toHaveCount(0);
    }
    await expect(page.getByRole('button', { name: 'Xác nhận phân công' })).toHaveCount(0);
    await page.getByRole('button', { name: 'Về danh sách' }).click();
  }
  expect(state.keys).toHaveLength(0);
});

if (enabled) test('denial, invalid response and unavailable source clear the old area', async ({ page }) => {
  const { state } = await prepare(page);
  state.status = 403;
  await page.getByRole('button', { name: 'Làm mới' }).click();
  await expect(page.getByRole('alert')).toContainText('không có quyền');
  await expect(page.getByText('Khu vực trung tâm')).toHaveCount(0);
  state.status = 503;
  await page.getByRole('button', { name: 'Thử lại' }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa tải được');
  state.status = 200;
  state.extra = true;
  await page.getByRole('button', { name: 'Thử lại' }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa tải được');
  await expect(page.getByText('Không hiển thị')).toHaveCount(0);
  state.extra = false;
  await page.getByRole('button', { name: 'Thử lại' }).click();
  await expect(page.getByText('Khu vực trung tâm')).toBeVisible();
});

if (enabled) test('pagehide clears area and returning verifies current rights', async ({ page }) => {
  const { state } = await prepare(page);
  await page.evaluate(() => window.dispatchEvent(new Event('pagehide')));
  await expect(page.getByText('Khu vực trung tâm')).toHaveCount(0);
  state.status = 403;
  await page.evaluate(() => window.dispatchEvent(new Event('pageshow')));
  await expect(page.getByRole('alert')).toContainText('không có quyền');
  await expect(page.getByText('Khu vực trung tâm')).toHaveCount(0);
});

if (enabled && searchEnabled && process.env.VITE_PICKUP_RECEIVING_ENABLED === 'true') test('Pickup Journey binds the two labels to the assigned courier before Station accepts them', async ({ page }) => {
  const { state } = await prepare(page);
  const station = { id: site, version: 1 };
  const request = { id, version: 4 };
  const shipment = '33111111-1111-4111-8111-111111111111';
  const parcels = ['22111111-1111-4111-8111-111111111111','22111111-1111-4111-8111-111111111112'];
  const proofId = '22221111-1111-4111-8111-111111111111';
  const plan = { station, request, shipment, courier, parcels, stationCode: 'TRAM-1' };
  const selection = { station, request, assignment: { id: other, version: 1 }, attempt: { id: changedId, version: 1 }, proofId };
  const receipt = { receiptId: alternate, proofId, shipmentId: shipment, stationVersion: 1, parcelCount: 2, confirmedAt: '2026-12-16T01:10:00Z' };
  const scanned: string[] = [];
  let confirmed = 0;
  const time = '2026-12-16T01:05:00Z';
  const root = '/api/v1/ops/sites/' + site + '/pickup-receiving';
  await page.route(url => url.pathname === root || url.pathname.startsWith(root + '/'), route => {
    const req = route.request(), path = new URL(req.url()).pathname;
    const reply = (json: unknown) => route.fulfill({ json, headers: { 'Cache-Control': 'no-store' } });
    const batch = { selection, shipmentId: shipment, courierId: courier, recordedAt: time, expected: 2, scanned: scanned.length };
    if (path === root) return reply({ items: [batch], nextAfter: null });
    const detail = root + '/' + proofId;
    const scans = [actor, changedId];
    if (path === detail) return reply({ batch, canConfirm: true, parcels: parcels.map((parcelId, i) => ({ parcelId,
      scanId: scanned.includes(parcelId) ? scans[i] : null, observedAt: scanned.includes(parcelId) ? time : null })) });
    if (path === detail + '/scans') {
      const { parcelId } = req.postDataJSON();
      expect(parcelId).toBe(parcels[scanned.length]);
      scanned.push(parcelId);
      return reply({ scanId: scans[scanned.length - 1], parcel: { parcelId, shipmentId: shipment }, observedAt: time });
    }
    if (path === detail + '/confirm') {
      expect(req.postDataJSON().scanIds).toEqual(scans);
      confirmed++;
      return reply(receipt);
    }
    if (path === detail + '/receipt' && confirmed === 1) return reply(receipt);
    return route.fallback();
  });
  const expired = pickupOperations(page, plan, Date.now() - 1);
  await expect(expired.assign()).rejects.toThrow('PICKUP_BROWSER_EXPIRED');
  expect(state.keys).toHaveLength(0);
  const session = pickupOperations(page, plan, Date.now() + 60000);
  await expect(session.readPending()).rejects.toThrow('PICKUP_STEP_INVALID');
  const assigned = await session.assign();
  expect(assigned.assignment).toEqual(selection.assignment);
  expect(state.keys).toHaveLength(1);
  await expect(session.assign()).rejects.toThrow('PICKUP_STEP_INVALID');
  const pending = await session.readPending();
  expect(pending.batch.selection).toEqual(selection);
  const actual = await session.receiveAtStation(async () => {
    for (const parcel of parcels) {
      const scanner = page.getByLabel('Mã quét');
      await scanner.fill('AP-P-' + parcel.replaceAll('-', ''));
      await scanner.press('Enter');
      await expect(page.getByRole('heading', { name: 'Đã quét ' + (parcels.indexOf(parcel) + 1) + ' / 2 kiện' })).toBeVisible();
    }
    await page.getByRole('button', { name: 'Xác nhận nhận 2 kiện' }).click();
  });
  expect(actual).toEqual(receipt);
  await expect(session.receiveAtStation(async () => {})).rejects.toThrow('PICKUP_STEP_INVALID');
  expect(confirmed).toBe(1);
});

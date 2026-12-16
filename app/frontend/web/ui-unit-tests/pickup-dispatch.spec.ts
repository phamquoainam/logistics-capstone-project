import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { assignmentSite as site, assignmentId as id, assignmentCourier as actor, assignmentShipment as other } from '../unit-tests/fixtures/delivery-assignments';

// Offline display fixtures only. No live staff session, assignment or owner address.
const enabled = process.env.VITE_PICKUP_DISPATCH === '1';
async function prepare(page: Page) {
  const calls: URL[] = [];
  const state = { status: 200, extra: false };
  await page.route('**/api/v1/**', async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname;
    const reply = (json: unknown, status = 200) => route.fulfill({ status, json });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-operations-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: actor, expiresAt: new Date(Date.now()+900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: actor, displayName: 'Điều phối viên', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites') return reply({ sites: [site, other].map((stationId,i) => ({
      id: stationId, code: 'TRAM-' + (i + 1), name: i ? 'Trạm phía Nam' : 'Trạm trung tâm', type: 'STATION', state: 'ACTIVE',
      version: i+1, capabilities: ['SITE_READ'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null,
    })) });
    if (path.endsWith('/pickup-requests')) {
      calls.push(url);
      expect(request.method()).toBe('GET');
      if (state.status !== 200) return reply({ code: state.status === 403 ? 'AUTHORITY_REQUIRED' : 'PICKUP_POOL_UNAVAILABLE' }, state.status);
      const second = path.includes(other);
      const row = { requestId: id, requestVersion: 4, start: '2026-12-16T01:00:00Z', end: '2026-12-16T02:00:00Z',
        zone: 'Asia/Ho_Chi_Minh', locality: second ? 'Khu vực Nam' : 'Khu vực trung tâm', administrativeArea: 'Tỉnh mẫu', parcelCount: 2 };
      const filtered = url.searchParams.has('date');
      const last = url.searchParams.has('afterRequestId');
      return reply({ stationId: second ? other : site, stationVersion: second ? 2 : 1,
        items: filtered && !last ? [] : [state.extra ? { ...row, addressLine: 'Không hiển thị' } : row],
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

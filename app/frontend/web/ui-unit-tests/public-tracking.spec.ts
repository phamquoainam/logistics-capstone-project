import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
const reference = 'APT-' + 'a'.repeat(64);
const station = { schemaVersion: 'PUBLIC_TRACKING_1', progress: 'AT_STATION', milestones: [{ type: 'BOOKING_CONFIRMED', occurredAt: '2026-12-03T01:00:00Z' }, { type: 'STATION_ACCEPTED', occurredAt: '2026-12-03T02:00:00Z' }], simulation: true };
// Explicit intercepted UI fixtures, not genuine E2E/producer acceptance.
async function api(context: BrowserContext, initialStatus = 200, body: unknown = station) {
  let calls = 0, status = initialStatus;
  await context.route('**/api/v1/**', async route => {
    const request = route.request();
    if (new URL(request.url()).pathname !== '/api/v1/public/tracking/lookup') return route.fulfill({ status: 401, contentType: 'application/json', body: '{"code":"SESSION_INVALID"}' });
    calls++; expect(request.method()).toBe('POST'); expect(request.postDataJSON()).toEqual({ reference }); expect(request.headers()['authorization']).toBeUndefined();
    return route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(status === 200 ? body : { code: status === 404 ? 'LOOKUP_NOT_FOUND' : 'SOURCE_UNAVAILABLE' }) });
  });
  return { calls: () => calls, setStatus: (value: number) => { status = value; } };
}
for (const width of [1280, 390]) {
  test('Public causal transport and partial Receiving are coarse activities at width ' + width, async ({ page, context }) => {
    await page.setViewportSize({ width, height: 900 });
    await api(context, 200, { schemaVersion: 'PUBLIC_TRACKING_3', progress: 'MOVEMENT_RECORDED', simulation: true, milestones: [...station.milestones, { type: 'HANDOVER_RECORDED', occurredAt: '2026-12-03T03:00:00Z' }, { type: 'DEPARTURE_RECORDED', occurredAt: '2026-12-03T04:00:00Z' }, { type: 'ARRIVAL_RECORDED', occurredAt: '2026-12-03T05:00:00Z' }, { type: 'RECEIVING_RECORDED', occurredAt: '2026-12-03T06:00:00Z' }] });
    await page.goto('/tracking#' + reference);
    await expect(page.getByRole('heading', { name: 'Đã ghi nhận hoạt động vận chuyển', exact: true })).toBeVisible();
    await expect(page.locator('.pt-result li')).toHaveCount(6);
    await expect(page.locator('.pt-result')).toContainText('Đã ghi nhận khởi hành');
    await expect(page.locator('.pt-result')).toContainText('Đã ghi nhận đến điểm tiếp nhận');
    await expect(page.locator('.pt-result')).toContainText('Đã ghi nhận tiếp nhận tại điểm đến');
    await expect(page.locator('.pt-result')).toContainText('Các kiện có thể được tiếp nhận vào những thời điểm khác nhau');
    await expect(page.locator('.pt-result')).not.toContainText(/PRIVATE|SIM-DROP|AP-P-|IN_TRANSIT|DELIVERED|AT_HUB|Đã giao hàng/);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.reload(); await expect(page.locator('.pt-result li')).toHaveCount(6);
  });
  test('Public coarse handover has no private metadata or invented transit/delivery at width ' + width, async ({ page, context }) => {
    await page.setViewportSize({ width, height: 900 });
    await api(context, 200, { schemaVersion: 'PUBLIC_TRACKING_2', progress: 'HANDOVER_RECORDED', simulation: true, milestones: [...station.milestones, { type: 'HANDOVER_RECORDED', occurredAt: '2026-12-03T03:00:00Z' }] });
    await page.goto('/tracking#' + reference);
    await expect(page.getByRole('heading', { name: 'Đã có mốc bàn giao vận chuyển', exact: true })).toBeVisible();
    await expect(page.locator('.pt-result li')).toHaveCount(3); await expect(page.locator('.pt-result')).toContainText('không xác nhận đã khởi hành');
    await expect(page.locator('.pt-result')).not.toContainText(/PRIVATE|SIM-DROP|AP-P-|IN_TRANSIT|DELIVERED/);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.reload(); await expect(page.locator('.pt-result li')).toHaveCount(3);
  });
  test('Public lookup actual milestone-only layout at width ' + width, async ({ page, context }) => {
    await page.setViewportSize({ width, height: 900 }); const source = await api(context);
    await page.goto('/tracking#' + reference);
    await expect(page.getByRole('heading', { name: 'Carrier đã tiếp nhận tại Station', exact: true })).toBeVisible();
    await expect(page.locator('.pt-result li')).toHaveCount(2);
    await expect(page.getByText('LOCAL/TEST · Dữ liệu thử nghiệm. Chỉ hiển thị các mốc có sự kiện nguồn.')).toBeVisible();
    expect(source.calls()).toBe(1); expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    await expect(page.locator('.pt-result')).not.toContainText(/Delivered|IN_TRANSIT|SIM-DROP|59000/);
    await page.reload(); await expect(page.locator('.pt-result li')).toHaveCount(2); expect(source.calls()).toBe(2);
  });
}
test('manual malformed/legacy input is safe no-result and never calls the source', async ({ page, context }) => {
  const source = await api(context); await page.goto('/tracking');
  await page.getByLabel('Mã tra cứu công khai', { exact: true }).fill('AP-SIM-' + 'a'.repeat(32)); await page.getByRole('button', { name: 'Tra cứu', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('không hợp lệ hoặc chưa có'); expect(source.calls()).toBe(0);
});
test('unknown code differs from unavailable; explicit retry recovers without duplicate milestones', async ({ page, context }) => {
  const source = await api(context, 503); await page.goto('/tracking#' + reference);
  await expect(page.getByRole('alert')).toContainText('không xác nhận vận đơn không tồn tại'); expect(source.calls()).toBe(1);
  source.setStatus(200); await page.getByRole('button', { name: 'Thử lại', exact: true }).click(); await expect(page.locator('.pt-result li')).toHaveCount(2); expect(source.calls()).toBe(2);
  source.setStatus(404); await page.getByRole('button', { name: 'Tra cứu', exact: true }).click(); await expect(page.getByRole('status')).toContainText('không hợp lệ hoặc chưa có'); await expect(page.locator('.pt-result')).toHaveCount(0);
});
test('private raw response and throttling do not become a successful timeline', async ({ page, context }) => {
  await api(context, 200, { ...station, address: 'PRIVATE-SENTINEL' }); await page.goto('/tracking#' + reference);
  await expect(page.getByRole('alert')).toBeVisible(); await expect(page.locator('body')).not.toContainText('PRIVATE-SENTINEL'); await expect(page.locator('.pt-result')).toHaveCount(0);
});
test('a malformed milestone cannot display a successful delivery during transport', async ({ page, context }) => {
  await api(context, 200, {
    schemaVersion: 'PUBLIC_TRACKING_4', progress: 'MOVEMENT_RECORDED', simulation: true,
    milestones: [...station.milestones, { type: ['DELIVERY_CONFIRMED'], occurredAt: '2026-12-03T04:00:00Z' }],
  });
  await page.goto('/tracking#' + reference);
  await expect(page.getByRole('alert').or(page.locator('.pt-result'))).toBeVisible();
  await expect(page.getByText('Đã ghi nhận giao đủ kiện', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('alert')).toContainText('không xác nhận vận đơn không tồn tại');
  await expect(page.locator('.pt-result')).toHaveCount(0);
});
test('rate limit is explicit and recovers only after the user retries', async ({ page, context }) => {
  const source = await api(context, 429); await page.goto('/tracking#' + reference);
  await expect(page.getByRole('alert')).toContainText('vượt giới hạn'); expect(source.calls()).toBe(1);
  source.setStatus(200); await page.getByRole('button', { name: 'Thử lại', exact: true }).click();
  await expect(page.locator('.pt-result li')).toHaveCount(2); expect(source.calls()).toBe(2);
});


for (const width of [1280, 390]) test('Public Delivery shows only approved whole-set progress and clears source errors at width ' + width, async ({ page, context }) => {
  await page.setViewportSize({ width, height: 900 });
  const source = await api(context, 200, { schemaVersion: 'PUBLIC_TRACKING_4', progress: 'DELIVERED', simulation: true, milestones: [...station.milestones, { type: 'RECEIVING_RECORDED', occurredAt: '2026-12-03T04:00:00Z' }, { type: 'DELIVERY_CONFIRMED', occurredAt: '2026-12-03T03:59:00Z' }] });
  await page.goto('/tracking#' + reference); await expect(page.getByRole('heading', { name: 'Đã ghi nhận giao hàng thành công', exact: true })).toBeVisible();
  await expect(page.locator('.pt-result li')).toHaveCount(4); await expect(page.locator('.pt-result')).toContainText('toàn bộ kiện');
  await expect(page.locator('.pt-result')).not.toContainText(/PRIVATE|parcelIds|siteCode|podId|shipmentId|amountVnd|IN_TRANSIT/);expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.reload();await expect(page.locator('.pt-result li')).toHaveCount(4);
  source.setStatus(503);await page.getByRole('button', { name: 'Tra cứu', exact: true }).click();await expect(page.getByRole('alert')).toBeVisible();await expect(page.locator('.pt-result')).toHaveCount(0);
});

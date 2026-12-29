import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import { configurationKeys } from '../src/admin/platform-configuration-data';
import { adminContext, adminUser } from './support/admin-data';
const origin = 'https://admin.example.invalid', endpoint = '/api/v1/admin/platform/configuration';
const capturedAt = '2026-11-27T00:00:00.123456Z';
const snapshot = () => ({ scope: 'CURRENT_DEPLOYMENT_STARTUP', environment: 'TEST', rollout: 'SANDBOX', capturedAt, observedAt: '2026-11-27T00:00:01Z', access: 'READ_ONLY_RESTART_REQUIRED', flags: configurationKeys.map((key, index) => ({ key, owner: key.split('.')[0], schema: 'BOOLEAN', sensitivity: 'NON_SECRET_OPERATIONAL_METADATA', configuredEnabled: index === 0 })), coverage: { configurationVersions: 'SOURCE_NOT_IMPLEMENTED', changeApprovals: 'SOURCE_NOT_IMPLEMENTED', scheduledRollouts: 'SOURCE_NOT_IMPLEMENTED', runtimeHealth: 'NOT_INFERRED' } });
test.afterEach(async ({ page }) => { if (!page.isClosed()) await page.waitForLoadState('networkidle'); });
async function fixture(context: BrowserContext, technical = true) {
  const calls: string[] = [];const state = { status: 200, malformed: false, wait: null as Promise<void> | null };
  await context.route(origin + '/**', async route => {
    const path = new URL(route.request().url()).pathname;
    if (!path.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + path) });
    calls.push(path);const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer', 'X-Content-Type-Options': 'nosniff', 'X-Request-Id': adminUser.id }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-admin-configuration-csrf' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: adminUser });
    if (path.endsWith('/me')) return reply(adminUser);
    if (path === '/api/v1/admin/dashboard/context') return reply(adminContext(technical ? ['ADMIN_DASHBOARD_READ', 'ADMIN_TECHNICAL_READ'] : ['ADMIN_DASHBOARD_READ']));
    if (path === endpoint) { if (state.wait) await state.wait;return reply(state.status === 200 ? state.malformed ? { ...snapshot(), healthy: true } : snapshot() : { code: 'DENIED' }, state.status); }
    if (path.endsWith('/platform')) return reply({ checkedAt: new Date().toISOString(), apiAvailability: 'UP', queues: { availability: 'SOURCE_NOT_IMPLEMENTED', metrics: [] }, scheduledJobs: { availability: 'SOURCE_NOT_IMPLEMENTED', metrics: [] }, integrationFailures: { availability: 'SOURCE_NOT_IMPLEMENTED', metrics: [] } });
    return reply({ code: 'ACCESS_DENIED' }, 403);
  });
  return { calls, state };
}
test('D8 readonly startup flags filter locally and fit mobile with keyboard-accessible table', async ({ page, context }) => {
  const { calls } = await fixture(context);await page.goto(origin + '/admin/platform/configuration');
  await expect(page.locator('tbody tr')).toHaveCount(8);await expect(page.getByText('Được cấu hình bật', { exact: true })).toHaveCount(1);
  await page.getByLabel('Owner', { exact: true }).selectOption('merchant');await expect(page.locator('tbody tr')).toHaveCount(1);expect(calls.filter(path => path === endpoint)).toHaveLength(1);
  await page.getByLabel('Tìm key trong danh sách', { exact: true }).fill('absent');await expect(page.getByText('Không có key khớp bộ lọc cục bộ.', { exact: true })).toBeVisible();
  await page.getByLabel('Tìm key trong danh sách', { exact: true }).fill('');await page.getByLabel('Owner', { exact: true }).selectOption('');
  await page.getByRole('region', { name: 'Danh sách cờ cấu hình', exact: true }).focus();await expect(page.getByRole('region', { name: 'Danh sách cờ cấu hình', exact: true })).toBeFocused();
  await expect(page.getByRole('button', { name: /Lưu|Bật cờ|Tắt cờ|Rollback|Phê duyệt/ })).toHaveCount(0);await expect(page.getByText(/Phiên bản cấu hình, phê duyệt thay đổi/)).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  expect(calls.some(path => path === '/api/v1/admin/dashboard' || path === '/api/v1/admin/work-items')).toBe(false);
});
test('D8 refresh failures and malformed responses erase prior rows and recovery retains startup time', async ({ page, context }) => {
  const { state } = await fixture(context);await page.goto(origin + '/admin/platform/configuration');await expect(page.locator('tbody tr')).toHaveCount(8);
  for (const status of [503, 403, 200]) { state.status = status;state.malformed = status === 200;await page.getByRole('button', { name: 'Làm mới cấu hình', exact: true }).click();await expect(page.getByRole('alert')).toBeVisible();await expect(page.locator('tbody tr')).toHaveCount(0); }
  state.malformed = false;await page.getByRole('button', { name: 'Làm mới cấu hình', exact: true }).click();await expect(page.locator('tbody tr')).toHaveCount(8);await expect(page.locator('time').first()).toHaveAttribute('datetime', capturedAt);
});
test('D8 denied permission and foreign or duplicate query never request configuration', async ({ page, context }) => {
  const { calls } = await fixture(context, false);await page.goto(origin + '/admin/platform/configuration');await expect(page.getByRole('alert').getByText('Bạn chưa có quyền truy cập nội dung này trong phiên hiện tại.', {exact: true})).toBeVisible();expect(calls.filter(path => path === endpoint)).toHaveLength(0);
  const blocked = await fixture(context);
  for (const query of ['?key=secret', '?tab=a&tab=b', '?environment=PRODUCTION']) { await page.goto(origin + '/admin/platform/configuration' + query);await expect(page.getByRole('heading', { name: 'Tham số cấu hình không hợp lệ', exact: true })).toBeVisible();await expect(page.locator('tbody tr')).toHaveCount(0); }
  expect(blocked.calls.filter(path => path === endpoint)).toHaveLength(0);
});
test('D8 late response after navigation cannot repopulate another page', async ({ page, context }) => {
  const { calls, state } = await fixture(context);let release!: () => void;state.wait = new Promise<void>(resolve => { release = resolve; });await page.goto(origin + '/admin/platform/configuration');await expect.poll(() => calls.filter(path => path === endpoint).length).toBe(1);
  await page.getByRole('link', { name: 'Xem tình trạng API quản trị', exact: true }).click();await expect(page.getByRole('heading', { name: 'Tình trạng dịch vụ', exact: true })).toBeVisible();release();await expect(page.getByRole('region', { name: 'Cấu hình khởi động', exact: true })).toHaveCount(0);await expect(page.locator('tbody tr')).toHaveCount(0);
});

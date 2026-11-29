import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import { adminContext, adminUser } from './support/admin-data';
const origin = 'https://admin.example.invalid', endpoint = '/api/v1/admin/notifications', app = '10000000-0000-4000-8000-000000000002';
test.afterEach(async ({ page }) => { if (!page.isClosed()) await page.waitForLoadState('networkidle'); });
async function fixture(context: BrowserContext, eligible = true, split = false) {
  const calls: URL[] = [], state = { status: 200, malformed: false, wait: null as Promise<void> | null };
  await context.route(origin + '/**', async route => {
    const url = new URL(route.request().url()), path = url.pathname;
    if (!path.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + path) });
    calls.push(url);const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer', 'X-Content-Type-Options': 'nosniff', 'X-Request-Id': adminUser.id }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-admin-notifications-csrf' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: adminUser });
    if (path.endsWith('/me')) return reply(adminUser);
    if (path === '/api/v1/admin/dashboard/context') return reply(adminContext(eligible ? ['ADMIN_DASHBOARD_READ', 'ADMIN_MERCHANT_READ'] : ['ADMIN_DASHBOARD_READ']));
    if (path === '/api/v1/admin/merchant-governance/context') return reply({ accountId: adminUser.id, realmId: app, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: app, organizationId: null, permissions: split ? ['application.read', 'task.read'] : ['application.read', 'application.review', 'task.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }, ...(split ? [{ id: adminUser.id, scopeType: 'POLICY', policyId: adminUser.id, organizationId: null, permissions: ['application.review'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] : [])] });
    if (path === endpoint) {
      if (state.wait) await state.wait;
      if (state.status !== 200) return reply({ code: 'DENIED' }, state.status);
      return reply({ scope: 'CURRENT_ASSIGNEE', observedAt: new Date().toISOString(), items: [{ id: 'f0000000-0000-4000-8000-000000000001', kind: 'MERCHANT_REVIEW_ASSIGNED', applicationId: app, revision: 1, assignmentVersion: 2, occurredAt: new Date(Date.parse(url.searchParams.get('to')!) - 1000).toISOString(), targetPath: '/admin/merchants/applications?applicationId=' + app }], page: Number(url.searchParams.get('page')), size: 20, hasNext: false, coverage: { merchantReviewAssignments: 'CURRENT_ASSIGNMENTS_ONLY', decisionAlerts: 'SOURCE_NOT_IMPLEMENTED', securityIncidents: 'SOURCE_NOT_IMPLEMENTED', serviceNetworkChanges: 'SOURCE_NOT_IMPLEMENTED', integrationAlerts: 'SOURCE_NOT_IMPLEMENTED', readTracking: 'SOURCE_NOT_IMPLEMENTED', historicalInbox: 'SOURCE_NOT_IMPLEMENTED' }, ...(state.malformed ? { unread: 1 } : {}) });
    }
    return reply({ code: 'ACCESS_DENIED' }, 403);
  });return { calls, state };
}
test('D9 own assignment has canonical link local filters accessible tabs and fits mobile', async ({ page, context }) => {
  const { calls } = await fixture(context);await page.goto(origin + '/admin/account?tab=notifications');await expect(page.getByRole('link', { name: 'Mở hồ sơ được phân công' })).toHaveAttribute('href', '/admin/merchants/applications?applicationId=' + app);
  expect(calls.filter(url => url.pathname === endpoint)).toHaveLength(1);await page.getByRole('button', { name: 'Làm mới thông báo', exact: true }).click();await expect.poll(() => calls.filter(url => url.pathname === endpoint).length).toBe(2);expect(calls.filter(url => url.pathname === endpoint).at(-1)!.searchParams.get('page')).toBe('0');
  await page.setViewportSize({ width: 390, height: 844 });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
  await page.getByRole('tab', { name: 'Notifications', exact: true }).focus();await page.keyboard.press('ArrowRight');await expect(page.getByRole('tab', { name: 'Profile', exact: true })).toBeFocused();
});
test('D9 errors and malformed responses clear previously visible assignments', async ({ page, context }) => {
  const { state } = await fixture(context);await page.goto(origin + '/admin/account?tab=notifications');await expect(page.getByRole('link', { name: 'Mở hồ sơ được phân công' })).toBeVisible();
  for (const status of [403, 409, 503]) { state.status = status;await page.getByRole('button', { name: 'Làm mới thông báo', exact: true }).click();await expect(page.getByRole('alert')).toBeVisible();await expect(page.getByRole('link', { name: 'Mở hồ sơ được phân công' })).toHaveCount(0); }
  state.status = 200;state.malformed = true;await page.getByRole('button', { name: 'Làm mới thông báo', exact: true }).click();await expect(page.getByRole('alert')).toBeVisible();await expect(page.getByRole('link', { name: 'Mở hồ sơ được phân công' })).toHaveCount(0);
});
test('D9 IAM-only pane never calls Merchant notification API', async ({ page, context }) => { const { calls } = await fixture(context, false);await page.goto(origin + '/admin/account?tab=notifications');await expect(page.getByText('Chưa có quyền thông báo phân công', { exact: true })).toBeVisible();expect(calls.some(url => url.pathname === endpoint)).toBe(false); });
test('D9 late response after leaving Notifications does not restore private rows', async ({ page, context }) => { const { state, calls } = await fixture(context);let release!: () => void;state.wait = new Promise<void>(resolve => { release = resolve; });await page.goto(origin + '/admin/account?tab=notifications');await expect.poll(() => calls.filter(url => url.pathname === endpoint).length).toBe(1);await page.getByRole('tab', { name: 'Profile', exact: true }).click();release();await expect(page.getByRole('link', { name: 'Mở hồ sơ được phân công' })).toHaveCount(0); });

test('D9 separate policies cannot combine notification authority', async ({ page, context }) => { const { calls } = await fixture(context, true, true);await page.goto(origin + '/admin/account?tab=notifications');await expect(page.getByText('Chưa có quyền thông báo phân công', { exact: true })).toBeVisible();expect(calls.some(url => url.pathname === endpoint)).toBe(false); });
test('D9 session expiry clears assignment rows and returns to login', async ({ page, context }) => { const { state } = await fixture(context);await page.goto(origin + '/admin/account?tab=notifications');await expect(page.getByRole('link', { name: 'Mở hồ sơ được phân công' })).toBeVisible();state.status = 401;await page.getByRole('button', { name: 'Làm mới thông báo', exact: true }).click();await expect(page.getByRole('link', { name: 'Mở hồ sơ được phân công' })).toHaveCount(0);await expect(page.getByLabel('Tên đăng nhập', { exact: true })).toBeVisible(); });

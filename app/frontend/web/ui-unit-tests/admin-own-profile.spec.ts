import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
const origin = 'https://own-profile.example.invalid', actor = '10000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001';
async function fixture(context: BrowserContext) {
  const paths: string[] = []; let failure = 0;
  const me = { id: actor, username: 'synthetic.iam', displayName: 'Synthetic IAM', email: 'private-local@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role: 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
  await context.route(origin + '/**', async route => {
    const url = new URL(route.request().url()); if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    paths.push(url.pathname); const json = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (url.pathname.endsWith('/csrf')) return json({ csrfToken: 'synthetic-own-profile-csrf-challenge' });
    if (url.pathname.endsWith('/refresh')) return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: me });
    if (url.pathname.endsWith('/me')) return json(failure ? { code: 'private-error' } : me, failure || 200);
    if (url.pathname.endsWith('/logout')) return route.fulfill({ status: 204 });
    return json({ code: 'AUTHORITY_REQUIRED' }, 403);
  }); return { paths, fail: (status: number) => { failure = status; } };
}
test('IAM own profile opens from the ninth parent menu with current scope and no Dashboard requests', async ({ page, context }) => {
  const f = await fixture(context); await page.goto(origin + '/admin/account');
  await expect(page.getByRole('heading', { name: 'Tài khoản & Quyền hiện hành', exact: true })).toBeVisible();
  await expect(page.locator('.iw-nav-group')).toHaveCount(9); const group = page.locator('.iw-nav-group').filter({ has: page.locator('summary', { hasText: 'Tài khoản & Công việc' }) });
  await expect(group.getByRole('link', { name: 'Tài khoản & Công việc', exact: true })).toHaveAttribute('aria-current', 'page');
  await expect(page.getByText('p•••@example.invalid', { exact: true })).toBeVisible(); await expect(page.locator('main')).not.toContainText('private-local@example.invalid');
  await expect(page.getByText(realm, { exact: true })).toBeVisible(); await expect(page.locator('.iw-account').getByRole('button', { name: /sửa|cấp quyền|MFA|mật khẩu/i })).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.reload(); await expect(page.getByRole('heading', { name: 'Tài khoản & Quyền hiện hành', exact: true })).toBeVisible();
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]); expect(f.paths.every(path => path.startsWith('/api/v1/auth/'))).toBe(true);
});
test('work and unavailable sources never inherit IAM authority; security and help link to the accepted own flow', async ({ page, context }) => {
  const f = await fixture(context); await page.goto(origin + '/admin/account?tab=queue'); await expect(page.getByRole('heading', { name: 'Chưa có quyền công việc', exact: true })).toBeVisible();
  for (const label of ['Approvals', 'Notifications', 'Preferences', 'Help']) { await page.getByRole('link', { name: label, exact: true }).click(); await expect(page.getByRole('link', { name: label, exact: true })).toHaveAttribute('aria-current', 'page'); }
  await expect(page.getByRole('heading', { name: 'Trợ giúp tài khoản quản trị', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'MFA & Sessions', exact: true }).click(); await expect(page.getByRole('link', { name: 'Xem sự kiện phiên của tôi', exact: true })).toHaveAttribute('href', '/admin/security?tab=events');
  await expect(page.getByRole('heading', { name: 'MFA & danh sách phiên', exact: true })).toBeVisible(); expect(f.paths.every(path => path.startsWith('/api/v1/auth/'))).toBe(true);
  await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(page).toHaveURL(origin + '/admin/login');
  await expect(page.getByRole('heading', { name: 'Đăng nhập quản trị' })).toBeVisible();
});
test('failed own source clears profile until explicit recovery and expired session returns to login', async ({ page, context }) => {
  const f = await fixture(context); await page.goto(origin + '/admin/account'); await expect(page.getByRole('heading', { name: 'Tài khoản & Quyền hiện hành', exact: true })).toBeVisible();
  f.fail(503); await page.getByRole('button', { name: 'Làm mới tài khoản', exact: true }).click(); await expect(page.getByRole('alert')).toBeVisible(); await expect(page.getByText('p•••@example.invalid', { exact: true })).toHaveCount(0);
  f.fail(0); await page.getByRole('button', { name: 'Thử tải lại tài khoản', exact: true }).click(); await expect(page.getByText('p•••@example.invalid', { exact: true })).toBeVisible();
  f.fail(401); await page.getByRole('button', { name: 'Làm mới tài khoản', exact: true }).click(); await expect(page).toHaveURL(origin + '/admin/login'); await expect(page.getByText('p•••@example.invalid', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Phiên không còn hiệu lực' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Đăng nhập lại', exact: true })).toBeEnabled();
});
test('invalid or duplicate account tabs do not open an unintended private source', async ({ page, context }) => {
  const f = await fixture(context); for (const query of ['?tab=unknown', '?tab=profile&tab=queue', '?actorId=' + realm]) {
    await page.goto(origin + '/admin/account' + query); await expect(page.getByRole('heading', { name: 'Mục tài khoản không hợp lệ', exact: true })).toBeVisible();
  } expect(f.paths.every(path => path.startsWith('/api/v1/auth/'))).toBe(true);
});

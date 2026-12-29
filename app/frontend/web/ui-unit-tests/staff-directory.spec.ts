import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
const origin = 'https://staff-directory.example.invalid', actor = '10000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001';
const entry = { id: '30000000-0000-4000-8000-000000000001', username: 'staff.synthetic', displayName: 'Staff thử nghiệm', emailMasked: 's•••@example.invalid', accountStatus: 'ACTIVE', emailVerified: true, principalState: 'ACTIVE', accountVersion: 2, principalVersion: 2 };
const sources = { employment: 'SOURCE_NOT_IMPLEMENTED', unitAssignments: 'SOURCE_NOT_IMPLEMENTED', accountSecurity: 'SOURCE_NOT_IMPLEMENTED' };
async function fixture(context: BrowserContext, option: { unavailable?: boolean; foreign?: boolean; readOnlyAdmin?: boolean } = {}) {
  const calls: { method: string; path: string }[] = []; let unavailable = option.unavailable;
  const me = { id: actor, username: 'iam.synthetic', displayName: 'Quản trị thử nghiệm', email: 'iam@example.invalid', status: 'ACTIVE', emailVerified: true, version: 1, grants: [{ role: option.readOnlyAdmin ? 'ADMIN_DASHBOARD_READ' : 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
  await context.route(origin + '/**', async route => {
    const req = route.request(), path = new URL(req.url()).pathname; if (!path.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + path) });
    calls.push({ method: req.method(), path }); const json = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path === '/api/v1/auth/csrf') return json({ csrfToken: 'synthetic-staff-directory-csrf' });
    if (path === '/api/v1/auth/refresh') return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: me });
    if (path === '/api/v1/auth/me') return json(me);
    if (path === '/api/v1/admin/staff') return json({ code: 'SERVICE_UNAVAILABLE' }, 503);
    if (path === '/api/v1/admin/staff/' + entry.id) { if (unavailable) { unavailable = false; return json({ code: 'SERVICE_UNAVAILABLE' }, 503); } return json({ item: option.foreign ? { ...entry, id: actor } : entry, sources }); }
    return json({ code: 'AUTHORITY_REQUIRED' }, 403);
  }); return calls;
}
test('Staff tab shows only masked identity facts and read-only detail', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin/security/staff?tab=staff-directory');
  await expect(page.getByRole('heading', { name: 'Tra cứu chi tiết Staff CSKH', exact: true })).toBeVisible();
  await page.getByLabel('Mã tài khoản Staff', { exact: true }).fill(entry.id); await page.getByRole('button', { name: 'Tra cứu Staff', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Staff thử nghiệm', exact: true })).toBeVisible();
  await expect(page.getByText('s•••@example.invalid', { exact: true })).toHaveCount(1);
  expect(await page.getByText('staff@example.invalid', { exact: true }).count()).toBe(0);
  expect(calls.filter(call => call.path.startsWith('/api/v1/admin/')).every(call => call.method === 'GET' && call.path.startsWith('/api/v1/admin/staff'))).toBe(true);
  expect(calls.some(call => call.path === '/api/v1/admin/staff')).toBe(false);
  expect(await page.getByRole('button', { name: /khóa|mở tài khoản|gửi lại/i }).count()).toBe(0);
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
test('unavailable detail is not displayed as zero and an explicit lookup retry can recover', async ({ page, context }) => {
  await fixture(context, { unavailable: true }); await page.goto(origin + '/admin/security/staff?tab=staff-directory');
  await page.getByLabel('Mã tài khoản Staff', { exact: true }).fill(entry.id); await page.getByRole('button', { name: 'Tra cứu Staff', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Chi tiết Staff chưa khả dụng', exact: true })).toBeVisible();
  await expect(page.getByText('Chưa có danh tính Staff CSKH trong nguồn được phép.', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Tra cứu Staff', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Staff thử nghiệm', exact: true })).toBeVisible();
});
test('foreign detail is hidden and Dashboard-only authority cannot request Staff', async ({ page, context, browser }) => {
  await fixture(context, { foreign: true }); await page.goto(origin + '/admin/security/staff?tab=staff-directory');
  await page.getByLabel('Mã tài khoản Staff', { exact: true }).fill(entry.id); await page.getByRole('button', { name: 'Tra cứu Staff', exact: true }).click(); await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Staff thử nghiệm', exact: true })).toHaveCount(0);
  const other = await browser.newContext(); try { const calls = await fixture(other, { readOnlyAdmin: true }); const denied = await other.newPage(); await denied.goto(origin + '/admin/security/staff?tab=staff-directory'); await expect(denied.getByRole('heading', { name: 'Cần quyền quản lý Identity', exact: true })).toBeVisible(); expect(calls.some(call => call.path.includes('/admin/staff'))).toBe(false);
    await denied.evaluate(() => document.fonts.ready.then(() => undefined));
  } finally { await other.close(); }
});

test('a late detail response cannot repopulate private data after leaving the Staff tab', async ({ page, context }) => {
  await fixture(context);
  let release!: () => void, seen!: () => void;
  const waiting = new Promise<void>(resolve => { release = resolve; }), started = new Promise<void>(resolve => { seen = resolve; });
  await context.route(origin + '/api/v1/admin/staff/' + entry.id, async route => { seen(); await waiting; await route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ item: entry, sources }) }); });
  await page.goto(origin + '/admin/security/staff?tab=staff-directory');
  await page.getByLabel('Mã tài khoản Staff', { exact: true }).fill(entry.id); await page.getByRole('button', { name: 'Tra cứu Staff', exact: true }).click(); await started;
  await page.getByRole('link', { name: 'Sự cố bảo mật', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Sự cố bảo mật', exact: true })).toBeVisible();
  const received = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/admin/staff/' + entry.id); release(); await received;
  await expect(page.getByRole('heading', { name: 'Staff thử nghiệm', exact: true })).toHaveCount(0); await expect(page.getByText(entry.emailMasked, { exact: true })).toHaveCount(0);
});

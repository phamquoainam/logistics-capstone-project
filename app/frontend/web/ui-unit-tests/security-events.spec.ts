import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
const origin = 'https://security-events.example.invalid', actor = '10000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001';
const coverage = { sessionEvents: 'AVAILABLE', failedAuthentication: 'SOURCE_NOT_IMPLEMENTED', privilegeChanges: 'SOURCE_NOT_IMPLEMENTED', unusualExports: 'SOURCE_NOT_IMPLEMENTED', incidents: 'SOURCE_NOT_IMPLEMENTED' };
async function fixture(context: BrowserContext, option: { status?: number; readOnly?: boolean; privateField?: boolean } = {}) {
  const urls: string[] = []; let status = option.status ?? 200;
  const me = { id: actor, username: 'synthetic.iam', displayName: 'Synthetic IAM', email: 'iam@example.invalid', status: 'ACTIVE', emailVerified: true, version: 1, grants: [{ role: option.readOnly ? 'ADMIN_DASHBOARD_READ' : 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
  await context.route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url()); if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    const json = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (url.pathname.endsWith('/auth/csrf')) return json({ csrfToken: 'synthetic-own-event-csrf-challenge' });
    if (url.pathname.endsWith('/auth/refresh')) return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: me });
    if (url.pathname.endsWith('/auth/me')) return json(me);
    if (url.pathname === '/api/v1/admin/security-events') {
      urls.push(url.toString()); if (status !== 200) { const current = status; status = 200; return json({ code: current === 401 ? 'SESSION_INVALID' : 'SERVICE_UNAVAILABLE' }, current); }
      const row = { id: url.searchParams.has('before') ? '10000000-0000-4000-8000-000000000001' : 'f0000000-0000-4000-8000-000000000001', type: url.searchParams.get('type') ?? 'IDENTITY_LOGIN', occurredAt: new Date(Date.parse(url.searchParams.get('to')!) - 1000).toISOString().replace('.000Z', 'Z'), ...(option.privateField ? { reason: 'private@example.invalid' } : {}) };
      return json({ items: [row], nextCursor: url.searchParams.has('before') ? null : 'synthetic_cursor', scope: 'CURRENT_ACCOUNT', coverage });
    }
    return json({ code: 'AUTHORITY_REQUIRED' }, 403);
  }); return urls;
}
test('own events filter and cursor retain the selected window and show no mutation controls', async ({ page, context }) => {
  const urls = await fixture(context); await page.goto(origin + '/admin/security?tab=events'); await expect(page.getByRole('cell', { name: 'Đăng nhập', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Trang sự kiện sau', exact: true }).click(); await expect.poll(() => urls.length).toBe(2);
  expect(new URL(urls[0]).searchParams.get('from')).toBe(new URL(urls[1]).searchParams.get('from')); expect(new URL(urls[0]).searchParams.get('to')).toBe(new URL(urls[1]).searchParams.get('to'));
  await page.getByLabel('Loại sự kiện', { exact: true }).selectOption('IDENTITY_LOGOUT'); await page.getByRole('button', { name: 'Áp dụng bộ lọc', exact: true }).click(); await expect(page.getByRole('cell', { name: 'Đăng xuất', exact: true })).toBeVisible();
  expect(new URL(urls.at(-1)!).searchParams.has('before')).toBe(false); expect(urls.some(url => new URL(url).searchParams.has('actorId'))).toBe(false);
  expect(await page.getByRole('button', { name: /export|xuất dữ liệu|thu hồi|xóa audit/i }).count()).toBe(0);
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true); expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
test('unavailable is separate from empty, explicit retry recovers and private DTO fields are rejected', async ({ page, context, browser }) => {
  await fixture(context, { status: 503 }); await page.goto(origin + '/admin/security?tab=events'); await expect(page.getByRole('heading', { name: 'Nguồn sự kiện chưa khả dụng', exact: true })).toBeVisible(); await expect(page.getByText('Không có sự kiện phiên của bạn trong khoảng đã chọn.', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Làm mới sự kiện', exact: true }).click(); await expect(page.getByRole('cell', { name: 'Đăng nhập', exact: true })).toBeVisible();
  const other = await browser.newContext(); try { await fixture(other, { privateField: true }); const p = await other.newPage(); await p.goto(origin + '/admin/security?tab=events'); await expect(p.getByRole('alert')).toBeVisible(); await expect(p.getByRole('cell', { name: 'Đăng nhập', exact: true })).toHaveCount(0); await expect(p.getByText('private@example.invalid', { exact: true })).toHaveCount(0); } finally { await other.close(); }
});
test('expired session returns to login and Dashboard-only account never requests events', async ({ page, context, browser }) => {
  await fixture(context, { status: 401 }); await page.goto(origin + '/admin/security?tab=events'); await expect(page).toHaveURL(origin + '/admin/login');
  const other = await browser.newContext(); try { const urls = await fixture(other, { readOnly: true }); const p = await other.newPage(); await p.goto(origin + '/admin/security?tab=events'); await expect(p.getByRole('heading', { name: 'Cần quyền quản lý Identity', exact: true })).toBeVisible(); expect(urls).toHaveLength(0);
    await p.evaluate(() => document.fonts.ready.then(() => undefined));
  } finally { await other.close(); }
});
test('late event response is discarded after leaving the own-history tab', async ({ page, context }) => {
  await fixture(context); let release!: () => void, seen!: () => void;
  const waiting = new Promise<void>(resolve => { release = resolve; }), started = new Promise<void>(resolve => { seen = resolve; });
  await context.route(origin + '/api/v1/admin/security-events?**', async route => {
    const url = new URL(route.request().url()); seen(); await waiting;
    const row = { id: 'f0000000-0000-4000-8000-000000000001', type: 'IDENTITY_LOGIN', occurredAt: new Date(Date.parse(url.searchParams.get('to')!) - 1000).toISOString().replace('.000Z', 'Z') };
    await route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ items: [row], nextCursor: null, scope: 'CURRENT_ACCOUNT', coverage }) });
  });
  await page.goto(origin + '/admin/security?tab=events'); await started;
  await page.getByRole('link', { name: 'Sự cố bảo mật', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Sự cố bảo mật', exact: true })).toBeVisible();
  const arrived = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/admin/security-events'); release(); await arrived;
  await expect(page.getByRole('cell', { name: 'Đăng nhập', exact: true })).toHaveCount(0);
});

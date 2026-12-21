import { test, expect } from '@playwright/test';
import type { BrowserContext, Page } from '@playwright/test';
const origin = 'https://iam-operations.example.invalid', actor = '10000000-0000-4000-8000-000000000001', target = '10000000-0000-4000-8000-000000000002', realm = '20000000-0000-4000-8000-000000000001';
test.afterEach(async ({ context }) => { await context.unrouteAll({ behavior: 'wait' }); });
async function open(page: Page, path: string) { await page.goto(origin + path); await expect(page.getByRole('heading', { name: /^(Trạng thái lời mời IAM|Thao tác IAM của tôi)$/ })).toBeVisible({ timeout: 15000 }); }
async function fixture(context: BrowserContext, readonly = false) {
  const paths: string[] = []; let failure = 0;
  const me = { id: actor, username: 'synthetic.iam', displayName: 'Synthetic IAM', email: 'synthetic@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role: readonly ? 'ADMIN_DASHBOARD_READ' : 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
  await context.route(origin + '/**', async route => {
    const url = new URL(route.request().url()); if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    const json = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (url.pathname.endsWith('/csrf')) return json({ csrfToken: 'synthetic-iam-operations-csrf-challenge' });
    if (url.pathname.endsWith('/refresh')) return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: me });
    if (url.pathname.endsWith('/me')) return json(me); if (url.pathname.endsWith('/logout')) return route.fulfill({ status: 204 });
    paths.push(url.pathname + url.search); if (failure) return json({ code: failure === 401 ? 'SESSION_INVALID' : 'SERVICE_UNAVAILABLE' }, failure);
    if (url.pathname.endsWith('/invitation-delivery')) { const now = Date.now(), created = now - 10000; return json({ accountId: target, observedAt: new Date(now).toISOString().replace('.000Z', 'Z'), coverage: 'LATEST_ORDINARY_IAM_INVITATION', invitation: { createdAt: new Date(created).toISOString().replace('.000Z', 'Z'), expiresAt: new Date(created + 86400000).toISOString().replace('.000Z', 'Z'), nextAttemptAt: new Date(created).toISOString().replace('.000Z', 'Z'), status: 'SENT', attempts: 1, lastOutcome: 'SENT', finishedAt: new Date(now - 1000).toISOString().replace('.000Z', 'Z') } }); }
    if (url.pathname.endsWith('/my-administration-events')) return json({ accountId: target, scope: 'CURRENT_ACTOR_TARGET_ACCOUNT', items: url.searchParams.get('type') ? [] : [{ id: url.searchParams.has('before') ? '10000000-0000-4000-8000-000000000003' : 'f0000000-0000-4000-8000-000000000001', type: 'IDENTITY_ACCOUNT_PROVISIONED', occurredAt: new Date(Date.parse(url.searchParams.get('to')!) - 1000).toISOString().replace('.000Z', 'Z') }], nextCursor: url.searchParams.has('before') || url.searchParams.get('type') ? null : 'synthetic_cursor' });
    return json({ code: 'AUTHORITY_REQUIRED' }, 403);
  }); return { paths, fail: (status: number) => { failure = status; } };
}
test('delivery distinguishes a pending retry from a terminal failure without exposing transport codes', async ({ page, context }) => {
  await fixture(context);
  let failed = false;
  await context.route(origin + '/api/v1/admin/users/' + target + '/invitation-delivery', route => route.fulfill({
    json: { accountId: target, observedAt: '2026-11-26T00:00:02Z', coverage: 'LATEST_ORDINARY_IAM_INVITATION',
      invitation: { createdAt: '2026-11-26T00:00:00Z', expiresAt: '2026-11-27T00:00:00Z', nextAttemptAt: '2026-11-26T00:00:01Z',
        status: failed ? 'FAILED' : 'PENDING', attempts: failed ? 2 : 1, lastOutcome: failed ? 'PERMANENT_FAILURE' : 'TRANSIENT_FAILURE',
        finishedAt: failed ? '2026-11-26T00:00:02Z' : null } },
    headers: { 'Cache-Control': 'no-store' },
  }));
  await page.setViewportSize({ width: 390, height: 844 });
  await open(page, '/admin/platform/iam-invitations?accountId=' + target);
  await expect(page.getByText('Đang chờ gửi', { exact: true })).toBeVisible();
  await expect(page.getByText('Mốc thử tiếp theo đã lưu')).toBeVisible();
  failed = true;
  await page.getByRole('button', { name: 'Làm mới kết quả IAM' }).click();
  await expect(page.getByText('Đã kết thúc gửi với lỗi')).toBeVisible();
  await expect(page.getByText('Lỗi gửi vĩnh viễn')).toBeVisible();
  await expect(page.getByText(/Mốc thử tiếp theo|PERMANENT_FAILURE|TRANSIENT_FAILURE/)).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
test('delivery links the core menus, shows provider acceptance with no delivered claim, fits mobile and hides old target results', async ({ page, context }) => {
  const f = await fixture(context); await open(page, '/admin/platform/iam-invitations?accountId=' + target); await expect(page.getByText('Nhà cung cấp đã nhận yêu cầu gửi', { exact: true })).toBeVisible();
  await expect(page.getByText('Mốc thử tiếp theo đã lưu')).toHaveCount(0);
  await expect(page.getByText(/không xác nhận email đã tới hộp thư/)).toBeVisible(); await expect(page.getByRole('link', { name: 'Thao tác của tôi', exact: true })).toHaveAttribute('href', '/admin/audit/iam?accountId=' + target);
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByLabel('Mã tài khoản IAM', { exact: true }).fill(actor); await expect(page.getByText('Nhà cung cấp đã nhận yêu cầu gửi', { exact: true })).toHaveCount(0); expect(f.paths).toHaveLength(1); expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
test('own audit pages preserve the window and filters return authorized empty without mutations', async ({ page, context }) => {
  const f = await fixture(context); await open(page, '/admin/audit/iam?accountId=' + target); await expect(page.getByRole('cell', { name: 'Cấp tài khoản', exact: true })).toBeVisible(); await page.getByRole('button', { name: 'Trang thao tác sau', exact: true }).click(); await expect(page.getByText('Trang 2', { exact: true })).toBeVisible();
  const requests = f.paths.filter(path => path.includes('/my-administration-events')); expect(new URL(origin + requests[0]).searchParams.get('to')).toBe(new URL(origin + requests[1]).searchParams.get('to'));
  await page.getByLabel('Loại thao tác', { exact: true }).selectOption('IDENTITY_ACCOUNT_DISABLED'); await page.getByRole('button', { name: 'Áp dụng bộ lọc', exact: true }).click(); await expect(page.getByText(/Không có thao tác của bạn trong khoảng đã chọn/)).toBeVisible(); expect(f.paths.some(path => /resend|\/disable|\/reactivate|export/.test(path))).toBe(false);
});
test('unavailable clears metadata until explicit retry; expiry navigates to login and readonly authority never calls source', async ({ page, context }) => {
  const f = await fixture(context); await open(page, '/admin/platform/iam-invitations?accountId=' + target); await expect(page.getByText('Nhà cung cấp đã nhận yêu cầu gửi', { exact: true })).toBeVisible(); f.fail(503); await page.getByRole('button', { name: 'Làm mới kết quả IAM', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Chưa đọc được nguồn IAM', exact: true })).toBeVisible(); await expect(page.getByText('Nhà cung cấp đã nhận yêu cầu gửi', { exact: true })).toHaveCount(0);
  f.fail(0); await page.getByRole('button', { name: 'Làm mới kết quả IAM', exact: true }).click(); await expect(page.getByText('Nhà cung cấp đã nhận yêu cầu gửi', { exact: true })).toBeVisible(); f.fail(401); await page.getByRole('button', { name: 'Làm mới kết quả IAM', exact: true }).click(); await expect(page).toHaveURL(origin + '/admin/login');
  const reader = await fixture(context, true); await page.goto(origin + '/admin/audit/iam?accountId=' + target); await expect(page.getByRole('heading', { name: 'Cần quyền quản lý Identity', exact: true })).toBeVisible(); await page.waitForLoadState('networkidle'); expect(reader.paths).toHaveLength(0);
});
test('late source body is discarded after leaving the operations view and invalid query never reads source', async ({ page, context }) => {
  const f = await fixture(context); let release!: () => void, reached!: () => void; const arrived = new Promise<void>(resolve => { reached = resolve; });
  await context.route(origin + '/api/v1/admin/users/' + target + '/invitation-delivery', async route => { reached(); await new Promise<void>(resolve => { release = resolve; }); await route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ accountId: target, observedAt: '2026-11-27T00:00:00Z', coverage: 'LATEST_ORDINARY_IAM_INVITATION', invitation: null }) }); });
  await page.goto(origin + '/admin/platform/iam-invitations?accountId=' + target); await arrived; await page.getByRole('link', { name: 'Tài khoản của tôi', exact: true }).click(); release(); await expect(page.getByRole('heading', { name: 'Tài khoản & Quyền hiện hành', exact: true })).toBeVisible(); await expect(page.getByRole('heading', { name: 'Trạng thái gửi được ghi nhận', exact: true })).toHaveCount(0);
  await page.goto(origin + '/admin/audit/iam?accountId=' + target + '&actorId=' + actor); await expect(page.getByRole('heading', { name: 'Đường dẫn IAM không hợp lệ', exact: true })).toBeVisible(); expect(f.paths).toHaveLength(0);
});

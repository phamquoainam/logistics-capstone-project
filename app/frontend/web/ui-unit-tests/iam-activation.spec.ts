import { test, expect } from '@playwright/test';
const origin = 'https://identity.example.invalid', envelope = 'v1.30000000-0000-4000-8000-000000000001.' + 'A'.repeat(43);
test.afterEach(async ({ page }) => { if (!page.isClosed()) await page.waitForLoadState('networkidle'); });
test('IAM activation scrubs the fragment before CSRF and retries the identical request after loss', async ({ page, context }) => {
  const commands: { body: string | null; key: string | undefined }[] = [], paths: string[] = [];
  await context.route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url()); if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    paths.push(url.pathname);
    if (url.pathname === '/api/v1/auth/csrf') { if (commands.length < 2) expect(page.url()).toBe(origin + '/admin/iam/activate'); return route.fulfill({ json: { csrfToken: 'synthetic-csrf-challenge' }, headers: { 'Cache-Control': 'no-store' } }); }
    if (url.pathname === '/api/v1/auth/invitations/accept') { commands.push({ body: request.postData(), key: request.headers()['idempotency-key'] }); if (commands.length === 1) return route.abort('connectionreset'); return route.fulfill({ status: 204, headers: { 'Cache-Control': 'no-store' } }); }
    return route.fulfill({ status: 401, json: { code: 'SESSION_INVALID' } });
  });
  await page.goto(origin + '/admin/iam/activate#token=' + envelope); await expect(page.getByRole('heading', { name: 'Kích hoạt tài khoản IAM', exact: true })).toBeVisible(); expect(paths).toEqual([]); expect(page.url()).toBe(origin + '/admin/iam/activate');
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true); await page.screenshot({ path: '../../../.demo/iam-onboarding/activation-mobile.png', fullPage: true });
  await page.getByLabel('Mật khẩu mới', { exact: true }).fill('Synthetic-only-password-2026'); await page.getByLabel('Nhập lại mật khẩu').fill('Synthetic-only-password-2026'); await page.getByRole('button', { name: 'Xác minh và đặt mật khẩu IAM', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu kích hoạt', exact: true })).toBeVisible();
  await expect(page.getByLabel('Mật khẩu mới', { exact: true })).toBeDisabled(); expect(commands).toHaveLength(1); expect(paths.some(path => /refresh|login|admin-invitations/.test(path))).toBe(false);
  await page.getByRole('button', { name: 'Thử lại đúng yêu cầu kích hoạt', exact: true }).click(); await expect(page).toHaveURL(origin + '/admin/login'); expect(commands).toHaveLength(2); expect(commands[0]).toEqual(commands[1]); expect(JSON.parse(commands[0].body!)).toEqual({ token: envelope, password: 'Synthetic-only-password-2026' }); expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
test('legacy IAM link is scrubbed and asks for resend without API calls', async ({ page, context }) => {
  const calls: string[] = []; await context.route(origin + '/**', async route => { const url = new URL(route.request().url()); if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) }); calls.push(url.pathname); return route.fulfill({ status: 503 }); });
  await page.goto(origin + '/admin/iam/activate#token=' + 'A'.repeat(43)); await expect(page.getByText('lời mời kiểu cũ cần được quản trị viên gửi lại.', { exact: false })).toBeVisible(); expect(page.url()).toBe(origin + '/admin/iam/activate'); expect(calls).toEqual([]); await expect(page.getByRole('button')).toHaveCount(0);
});

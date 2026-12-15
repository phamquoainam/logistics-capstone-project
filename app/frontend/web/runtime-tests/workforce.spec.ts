import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY, origin = process.env.S003_BROWSER_ORIGIN;
if (!directory || !origin) throw new Error('OWNED_WORKFORCE_BROWSER_CONTEXT_REQUIRED');
type InviteCredentials = { username: string; password: string; staffPassword: string };
type Fixture = InviteCredentials & { stationId: string; readerUsername: string; readerPassword: string };
type NativeInvite = InviteCredentials & { nativeEmail: string };
async function fixture<T extends Fixture | NativeInvite = Fixture>(): Promise<T> {
  return JSON.parse(await readFile(resolve(directory!, 'fixture-login.json'), 'utf8')) as T;
}
async function login(page: Page, username: string, password: string) {
  await page.goto('/admin/login');await page.getByLabel('Tên đăng nhập', { exact: true }).fill(username);await page.getByLabel('Mật khẩu', { exact: true }).fill(password);
  const response = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/auth/login');await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();const result = await response;expect(result.status()).toBe(200);await expect(page).toHaveURL(/\/admin$/);return (await result.json() as { accessToken: string }).accessToken;
}
async function native(path: string, method = 'GET', body?: unknown, token?: string) {
  return fetch(new URL('/api/v1/' + path, origin), { method, headers: { ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: 'Bearer ' + token } : {}) }, ...(body ? { body: JSON.stringify(body) } : {}), redirect: 'error', signal: AbortSignal.timeout(15000) });
}
async function mail() {
  let token: string | undefined;await expect.poll(async () => { try { const value = JSON.parse(await readFile(resolve(directory!, 'mail.json'), 'utf8')) as { token: string };token = value.token;return true; } catch { return false; } }, { timeout: 20000, message: 'Genuine SMTP Courier proof required' }).toBe(true);return token!;
}
async function session(password: string) {
  const response = await native('courier-auth/login', 'POST', { email: 'workforce-browser@example.invalid', password });expect(response.status).toBe(200);return await response.json() as { accessToken: string; refreshToken: string };
}
async function workforce(page: Page) { await page.goto('/admin/security/staff?tab=workforce');await expect(page.getByRole('heading', { name: 'Staff & Địa điểm', exact: true })).toBeVisible();await expect(page.getByRole('button', { name: 'Mời Staff', exact: true })).toBeVisible(); }

async function inviteCourier(page: Page, f: InviteCredentials, email: string) {
  await login(page, f.username, f.password);
  await workforce(page);
  await page.getByRole('button', { name: 'Mời Staff', exact: true }).click();
  await page.locator('#workforce-name').fill('Courier browser thử nghiệm');
  await page.locator('#workforce-email').fill(email);
  await page.locator('#workforce-purpose').selectOption('COURIER');
  await page.locator('#workforce-invite-reason').fill('Genuine owned browser invitation');
  const invited = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/workforce/invitations' && r.request().method() === 'POST');
  await page.getByRole('button', { name: 'Gửi lời mời', exact: true }).click();
  const created = await invited;
  expect(created.status()).toBe(201);
  const target = (await created.json() as { targetId: string }).targetId;
  await expect(page.getByRole('heading', { name: 'Courier browser thử nghiệm', exact: true })).toBeVisible();
  expect((await native('courier-auth/activation', 'POST', { token: await mail(), password: f.staffPassword })).status).toBe(204);
  return target;
}

if (process.env.WORKFORCE_NATIVE_INVITE === 'true') {
  test('M0 native invitation through Admin and SMTP', async ({ page }) => {
    const f = await fixture<NativeInvite>();
    expect(f.nativeEmail).toMatch(/^auth-native-[a-f0-9-]{36}@example\.invalid$/);
    const target = await inviteCourier(page, f, f.nativeEmail);
    expect(target).toMatch(/^[a-f0-9-]{36}$/);
    await writeFile(resolve(directory!, 'native-invited-id.txt'), target, { flag: 'wx' });
  });
}

test('genuine HTTPS workforce invitation site scope and revocation', async ({ page }) => {
  const f = await fixture();
  const target = await inviteCourier(page, f, 'workforce-browser@example.invalid');
  const beforeGrant = await session(f.staffPassword);
  await workforce(page);await page.getByRole('button', { name: 'Chi tiết', exact: true }).click();await expect(page.locator('#workforce-site')).toBeVisible();await page.locator('#workforce-site').fill(f.stationId);await page.locator('#workforce-site-reason').fill('Genuine Station scope through browser');
  const grant = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/workforce/' + target + '/sites' && r.request().method() === 'POST');await page.getByRole('button', { name: 'Cấp quyền địa điểm', exact: true }).click();expect((await grant).status()).toBe(201);await expect(page.getByRole('button', { name: 'Thu hồi', exact: true })).toBeVisible();
  expect((await native('courier/sites', 'GET', undefined, beforeGrant.accessToken)).status).toBe(401);const assigned = await session(f.staffPassword), ownSites = await native('courier/sites', 'GET', undefined, assigned.accessToken);expect(ownSites.status).toBe(200);expect((await ownSites.json() as { items: { id: string }[] }).items.map(site => site.id)).toEqual([f.stationId]);
  await page.getByRole('button', { name: 'Thu hồi', exact: true }).click();await page.locator('#workforce-revoke-reason').fill('Genuine browser revocation');await page.getByLabel('Xác nhận thu hồi quyền và các phiên hiện tại; giữ lịch sử quyền.').check();
  const revoked = page.waitForResponse(r => /\/sites\/[^/]+\/revoke$/.test(new URL(r.url()).pathname));await page.getByRole('button', { name: 'Xác nhận thu hồi', exact: true }).click();expect((await revoked).status()).toBe(200);await expect(page.getByRole('cell', { name: /Đã thu hồi/ })).toBeVisible();
  expect((await native('courier/sites', 'GET', undefined, assigned.accessToken)).status).toBe(401);const afterRevoke = await session(f.staffPassword);expect((await (await native('courier/sites', 'GET', undefined, afterRevoke.accessToken)).json() as { items: unknown[] }).items).toHaveLength(0);
  await page.locator('#workforce-action-reason').fill('Genuine browser account suspension');await page.getByLabel('Xác nhận khóa truy cập và thu hồi các phiên hiện tại.').check();const disabled = page.waitForResponse(r => new URL(r.url()).pathname.endsWith('/state') && r.request().method() === 'PUT');await page.getByRole('button', { name: 'Xác nhận thao tác', exact: true }).click();expect((await disabled).status()).toBe(200);await expect(page.locator('#workforce-action')).toHaveValue('reactivate');expect((await native('courier-auth/me', 'GET', undefined, afterRevoke.accessToken)).status).toBe(401);
  await page.locator('#workforce-action-reason').fill('Genuine browser verified reactivation');const reactivated = page.waitForResponse(r => new URL(r.url()).pathname.endsWith('/state') && r.request().method() === 'PUT');await page.getByRole('button', { name: 'Xác nhận thao tác', exact: true }).click();expect((await reactivated).status()).toBe(200);await expect(page.locator('#workforce-action')).toHaveValue('disable');await session(f.staffPassword);
  for (const width of [1440, 1024]) { await page.setViewportSize({ width, height: width === 1440 ? 900 : 768 });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);if (process.env.WORKFORCE_LOCAL_SCREENSHOTS === 'true') await page.screenshot({ path: resolve(directory!, 'workforce-' + width + '.png'), fullPage: true }); }
  await workforce(page);await page.getByRole('button', { name: 'Chi tiết', exact: true }).click();await expect(page.getByRole('cell', { name: /Đã thu hồi/ })).toBeVisible();await expect(page.locator('#workforce-action')).toHaveValue('disable');
});
test('Read-only Admin cannot manage workforce', async ({ page }) => {
  const f = await fixture(), token = await login(page, f.readerUsername, f.readerPassword);const requests: string[] = [];page.on('request', request => { const path = new URL(request.url()).pathname;if (path.includes('/workforce')) requests.push(path); });
  await page.goto('/admin/security/staff?tab=workforce');await expect(page.getByRole('heading', { name: 'Cần quyền quản lý Identity', exact: true })).toBeVisible();await expect(page.getByRole('button', { name: 'Mời Staff', exact: true })).toHaveCount(0);expect(requests).toHaveLength(0);
  const denied = await page.request.get('/api/v1/admin/workforce?unknown=probe', { headers: { Authorization: 'Bearer ' + token } });expect(denied.status()).toBe(403);
});

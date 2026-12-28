import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY;
if (!directory) throw new Error('OWNED_IAM_CONTEXT_REQUIRED');
const member = 'synthetic.iam.browser', name = 'Tài khoản IAM Browser';
async function login(page: Page, username: string, password: string) {
  await page.goto('/admin/login'); await page.getByLabel('Tên đăng nhập', { exact: true }).fill(username); await page.getByLabel('Mật khẩu', { exact: true }).fill(password);
  const response = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/auth/login');
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); expect((await response).status()).toBe(200); await expect(page).toHaveURL(/\/admin$/);
}
async function mail(index: number) {
  let link: string | undefined;
  await expect.poll(async () => { try { const value = JSON.parse(await readFile(resolve(directory!, 'mail-' + index + '.json'), 'utf8')) as { link: string }; link = value.link; return true; } catch { return false; } }, { message: 'Actual owned SMTP invitation required', timeout: 20000 }).toBe(true);
  return link!;
}
async function activate(page: Page, link: string, password: string, status: number) {
  const paths: string[] = []; const observe = (request: import('@playwright/test').Request) => { const path = new URL(request.url()).pathname; if (path.startsWith('/api/')) paths.push(path); };
  page.on('request', observe); await page.goto(link); await expect(page.getByRole('heading', { name: 'Kích hoạt tài khoản IAM', exact: true })).toBeVisible();
  expect(new URL(page.url()).hash === '', 'Fragment must be scrubbed').toBe(true); expect(paths).toEqual([]);
  await page.getByLabel('Mật khẩu mới', { exact: true }).fill(password); await page.getByLabel('Nhập lại mật khẩu').fill(password);
  const accepted = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/auth/invitations/accept');
  await page.getByRole('button', { name: 'Xác minh và đặt mật khẩu IAM', exact: true }).click(); const result = await accepted; expect(result.status()).toBe(status);
  expect((result.headers()['set-cookie'] ?? '').includes('__Host-elogistics.refresh=')).toBe(false);
  if (status === 204) await expect(page).toHaveURL(/\/admin\/login$/); else await expect(page.getByRole('alert')).toContainText('Lời mời không còn hợp lệ');
  page.off('request', observe);
}
test('genuine HTTPS IAM provisioning resend activation login disable and reactivation', async ({ page, browser }) => {
  const fixture = JSON.parse(await readFile(resolve(directory!, 'fixture-login.json'), 'utf8')) as { username: string; password: string; memberPassword: string; staffDirectory?: boolean; staffAccountId?: string };
  await login(page, fixture.username, fixture.password);
  await expect(page.getByRole('heading', { name: 'Chưa tải được dữ liệu điều hành', exact: true })).toBeVisible();
  await expect(page.getByText('Phiên đã xác thực', { exact: true })).toBeVisible();
  await page.getByText('Nhân sự & Bảo mật', { exact: true }).click();
  await page.getByRole('link', { name: 'Nhân sự & Truy cập', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Danh bạ tài khoản IAM', exact: true })).toBeVisible();
  if (fixture.staffDirectory) {
    await page.getByRole('link', { name: 'Staff CSKH', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Tra cứu chi tiết Staff CSKH', exact: true })).toBeVisible();
    await page.getByLabel('Mã tài khoản Staff', { exact: true }).fill(fixture.staffAccountId!);
    const loaded = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/admin/staff/' + fixture.staffAccountId);
    await page.getByRole('button', { name: 'Tra cứu Staff', exact: true }).click();
    const response = await loaded; expect(response.status()).toBe(200); expect(response.headers()['cache-control']).toBe('no-store');
    expect(await response.text()).not.toContain('d4-staff@example.invalid');
    await expect(page.getByRole('heading', { name: 'Synthetic D4 Staff', exact: true })).toBeVisible();
    await expect(page.getByText('d•••@example.invalid', { exact: true })).toHaveCount(1);
    expect(await page.getByRole('button', { name: /khóa|mở tài khoản|gửi lại/i }).count()).toBe(0);
    await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: resolve(directory!, 'staff-directory-real-https.png'), fullPage: true }); await page.setViewportSize({ width: 1280, height: 900 });
  }
  await page.goto('/admin/security/staff?tab=provisioning');
  await expect(page.getByRole('heading', { name: 'Cấp tài khoản quản trị IAM', exact: true })).toBeVisible();
  await page.getByLabel('Tên đăng nhập', { exact: true }).fill(member); await page.getByLabel('Tên hiển thị', { exact: true }).fill(name); await page.getByLabel('Email nhận lời mời').fill('iam-browser@example.invalid'); await page.getByRole('checkbox').check();
  const created = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/admin/users' && response.request().method() === 'POST');
  await page.getByRole('button', { name: 'Xác nhận cấp tài khoản IAM', exact: true }).click(); const result = await created; expect(result.status()).toBe(201); expect(result.headers()['cache-control']).toBe('no-store');
  const { id } = await result.json();
  await expect(page.getByRole('status')).toContainText('Chờ kích hoạt'); const old = await mail(0);
  await page.goto('/admin/security/staff'); await page.getByRole('button', { name: 'Xem ' + name, exact: true }).click(); await page.getByLabel('Lý do bắt buộc').fill('Gửi lại trong kiểm thử HTTPS cô lập');
  const resent = page.waitForResponse(response => /\/invitation$/.test(new URL(response.url()).pathname)); await page.getByRole('button', { name: 'Xác nhận gửi lại lời mời', exact: true }).click(); expect((await resent).status()).toBe(202); const current = await mail(1); expect(old !== current, 'Resend must issue a new proof').toBe(true);
  await page.getByRole('button', { name: 'Xem ' + name, exact: true }).click();
  const deliveryLink = page.getByRole('link', { name: 'Trạng thái lời mời', exact: true });
  await expect(deliveryLink).toHaveAttribute('href', '/admin/platform/iam-invitations?accountId=' + id);
  const read = (operation: string) => page.waitForResponse(response =>
    response.request().method() === 'GET' && new URL(response.url()).pathname === '/api/v1/admin/users/' + id + '/' + operation);
  const [delivery] = await Promise.all([read('invitation-delivery'), deliveryLink.click()]);
  expect(delivery.status()).toBe(200);
  expect(delivery.headers()['cache-control']).toBe('no-store');
  expect(await delivery.json()).toMatchObject({ accountId: id, coverage: 'LATEST_ORDINARY_IAM_INVITATION',
    invitation: { status: 'SENT', lastOutcome: 'SENT', attempts: 1 } });
  await expect(page.getByText('Nhà cung cấp đã nhận yêu cầu gửi', { exact: true })).toBeVisible();
  const [history] = await Promise.all([read('my-administration-events'),
    page.getByRole('navigation', { name: 'Luồng quản trị IAM' }).getByRole('link', { name: 'Thao tác của tôi', exact: true }).click()]);
  expect(history.status()).toBe(200);
  expect(history.headers()['cache-control']).toBe('no-store');
  expect(await history.json()).toMatchObject({ accountId: id, scope: 'CURRENT_ACTOR_TARGET_ACCOUNT',
    items: [{ type: 'IDENTITY_INVITATION_RESENT' }, { type: 'IDENTITY_ACCOUNT_PROVISIONED' }] });
  await expect(page.getByRole('cell', { name: 'Gửi lại lời mời', exact: true })).toHaveCount(1);
  const rejectedContext = await browser.newContext({ baseURL: process.env.S003_BROWSER_ORIGIN }); try { await activate(await rejectedContext.newPage(), old, fixture.memberPassword, 400); } finally { await rejectedContext.close(); }
  const memberContext = await browser.newContext({ baseURL: process.env.S003_BROWSER_ORIGIN }); try {
    const memberPage = await memberContext.newPage(); await activate(memberPage, current, fixture.memberPassword, 204); await login(memberPage, member, fixture.memberPassword);
    await memberPage.goto('/admin/security/staff'); await expect(memberPage.getByRole('heading', { name: 'Danh bạ tài khoản IAM', exact: true })).toBeVisible();
    if (fixture.staffDirectory) { await memberPage.getByRole('link', { name: 'Staff CSKH', exact: true }).click(); await memberPage.getByLabel('Mã tài khoản Staff', { exact: true }).fill(fixture.staffAccountId!); await memberPage.getByRole('button', { name: 'Tra cứu Staff', exact: true }).click(); await expect(memberPage.getByRole('heading', { name: 'Synthetic D4 Staff', exact: true })).toBeVisible(); }
    await page.goto('/admin/security/staff'); await page.getByRole('button', { name: 'Xem ' + name, exact: true }).click(); await page.getByLabel('Lý do bắt buộc').fill('Khóa trong kiểm thử HTTPS cô lập');
    const disabled = page.waitForResponse(response => /\/disable$/.test(new URL(response.url()).pathname)); await page.getByRole('button', { name: 'Xác nhận khóa tài khoản', exact: true }).click(); expect((await disabled).status()).toBe(200); await expect(page.getByRole('heading', { name: 'Mở lại tài khoản', exact: true })).toBeVisible();
    await memberPage.reload(); await expect(memberPage).toHaveURL(/\/admin\/login$/);
    await page.getByLabel('Lý do bắt buộc').fill('Mở lại trong kiểm thử HTTPS cô lập'); const reactivated = page.waitForResponse(response => /\/reactivate$/.test(new URL(response.url()).pathname)); await page.getByRole('button', { name: 'Xác nhận mở tài khoản', exact: true }).click(); expect((await reactivated).status()).toBe(200);
    await memberPage.reload(); await expect(memberPage).toHaveURL(/\/admin\/login$/); await login(memberPage, member, fixture.memberPassword);
    expect(await memberPage.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
    await page.screenshot({ path: resolve(directory!, 'iam-real-https.png'), fullPage: true });
  } finally { await memberContext.close(); }
  await page.waitForLoadState('networkidle');
});

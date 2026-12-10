import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { writeFileSync } from 'node:fs';
const staffPassword = 'Synthetic browser Staff password!9';

async function captureStaffView(page: Page, name: string) {
  const original = page.viewportSize(), observations = [];
  try {
    for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
      await page.setViewportSize(viewport);
      const pageOverflow = await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1);
      const image = name + (viewport.width === 390 ? '-mobile390' : '') + '.png';
      await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/' + image, fullPage: true, animations: 'disabled' });
      observations.push({ viewport, image, pageOverflow });
      writeFileSync(process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/' + name + '-ux-safe.json', JSON.stringify({ scope: 'SUP-01 actual Staff entry and authorized empty-context views; not full support or Finance acceptance', observations }));
      expect(pageOverflow, name + ' viewport ' + viewport.width).toBe(false);
    }
  } finally { if (original) await page.setViewportSize(original); }
}

test('dedicated Staff activates from actual SMTP then uses isolated HTTPS sessions and denies Customer authority', async ({ page, context }) => {
  const origin = new URL(process.env.S003_BROWSER_ORIGIN ?? '').origin;
  const inbox = new URL(process.env.S003_BROWSER_INBOX ?? '');
  if (inbox.protocol !== 'http:' || inbox.hostname !== '127.0.0.1' || inbox.pathname !== '/' || inbox.username || inbox.password) throw new Error('OWNED_INBOX_REQUIRED');
  let invitation = '';
  await expect.poll(async () => {
    const response = await fetch(new URL('/mail/0', inbox), { headers: { 'X-Owned-Inbox-Nonce': process.env.S003_BROWSER_INBOX_NONCE ?? '' }, signal: AbortSignal.timeout(3000) });
    if (response.status === 202) return false;
    if (response.status !== 200) throw new Error('STAFF_TEST_INBOX_FAILED');
    const v: unknown = await response.json();
    if (!v || typeof v !== 'object' || Object.keys(v).length !== 1 || !('invitation' in v) || typeof v.invitation !== 'string' || !v.invitation.startsWith(origin + '/staff/activate#proofId=')) throw new Error('STAFF_TEST_INBOX_INVALID');
    invitation = v.invitation; return true;
  }, { timeout: 15000 }).toBe(true);
  await page.goto(invitation); invitation = '';
  await expect(page).toHaveURL(origin + '/staff/activate');
  await page.getByLabel('Mật khẩu mới', { exact: true }).fill(staffPassword);
  await page.getByLabel('Nhập lại mật khẩu', { exact: true }).fill(staffPassword);
  await page.getByRole('button', { name: 'Kích hoạt tài khoản', exact: true }).click();
  await expect(page).toHaveURL(origin + '/staff/login');
  await captureStaffView(page, 'staff-login-before-real');
  let access = '';
  page.on('response', response => { if (response.url() === origin + '/api/v1/staff-auth/login' && response.ok()) void response.json().then((v: { accessToken: string }) => { access = v.accessToken; }); });
  await page.getByLabel('Email nhân viên').fill('browser-cskh@example.invalid');
  await page.getByLabel('Mật khẩu', { exact: true }).fill(staffPassword);
  await context.setOffline(true);
  try {
    await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(page.getByLabel('Mật khẩu', { exact: true })).toHaveValue('');
    await captureStaffView(page, 'staff-login-network-unavailable-real');
    await expect(page.getByRole('alert')).toHaveText('Chưa thể hoàn tất. Kiểm tra kết nối và thử lại hoặc liên hệ quản trị viên.');
  } finally { await context.setOffline(false); }
  await page.getByLabel('Mật khẩu', { exact: true }).fill(staffPassword);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Hỗ trợ doanh nghiệp', exact: true })).toBeVisible();
  await expect.poll(() => access.length > 100).toBe(true);
  const cookies = await context.cookies();
  for (const name of ['__Host-argopost.staff.csrf', '__Host-argopost.staff.refresh']) expect(cookies.find(c => c.name === name)).toMatchObject({ secure: true, httpOnly: true, sameSite: 'Strict', path: '/' });
  expect(cookies.some(c => c.name.includes('customer.refresh'))).toBe(false);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  const denied = await page.request.get('/api/v1/customer-auth/me', { headers: { Authorization: 'Bearer ' + access, Origin: origin } }); expect(denied.status()).toBe(401);
  const deniedQueue = await page.request.get('/api/v1/support-operations/organization-queue?organizationId=10000000-0000-4000-8000-000000000099', { headers: { Authorization: 'Bearer ' + access, Origin: origin } }); expect(deniedQueue.status()).toBe(403);
  await page.reload(); await expect(page.getByRole('heading', { name: 'Hỗ trợ doanh nghiệp', exact: true })).toBeVisible();
  await page.goto('/finance');
  await expect(page.getByRole('heading', { name: 'Hỗ trợ doanh nghiệp', exact: true })).toBeVisible();
  await expect(page.locator('.iw-footer')).toContainText('SUPPORT context');
  const scopeNavigation = page.getByRole('navigation', { name: 'Phạm vi hồ sơ CSKH' });
  const personalScope = scopeNavigation.getByRole('link', { name: 'Cá nhân', exact: true });
  const businessScope = scopeNavigation.getByRole('link', { name: 'Doanh nghiệp', exact: true });
  await expect(businessScope).toHaveAttribute('aria-current', 'page');
  await expect(personalScope).toHaveAttribute('href', '/finance?scope=personal');
  await personalScope.focus();
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(origin + '/finance?scope=personal');
  await expect(page.getByRole('heading', { name: 'Xử lý hỗ trợ', exact: true })).toBeVisible();
  await expect(personalScope).toHaveAttribute('aria-current', 'page');
  await expect(page.getByRole('alert')).toHaveText('Bạn chưa có quyền xử lý hỗ trợ hiện hành.');
  await captureStaffView(page, 'staff-finance-support-personal-real');
  await businessScope.focus();
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(origin + '/finance');
  await expect(page.getByRole('heading', { name: 'Hỗ trợ doanh nghiệp', exact: true })).toBeVisible();
  await expect(businessScope).toHaveAttribute('aria-current', 'page');
  await expect(page.getByRole('link', { name: 'Hỗ trợ cá nhân', exact: true })).toHaveCount(0);
  await captureStaffView(page, 'staff-finance-support-business-real');
  await page.locator('.iw-portals>summary').click();
  await expect(page.getByRole('button', { name: /^Administration Console/ })).toBeDisabled();
  await expect(page.getByRole('button', { name: /^Carrier Operations/ })).toBeDisabled();
  const adminDenied = await page.request.get('/api/v1/admin/dashboard/context', { headers: { Authorization: 'Bearer ' + access, Origin: origin } });
  expect([401, 403, 404]).toContain(adminDenied.status());
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Đăng xuất CSKH', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Đăng nhập CSKH', exact: true })).toBeVisible();
  const old = await page.request.get('/api/v1/staff-auth/me', { headers: { Authorization: 'Bearer ' + access, Origin: origin } }); access = ''; expect(old.status()).toBe(401);
});

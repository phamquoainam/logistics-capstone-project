import { test, expect } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY;
if (!directory) throw new Error('OWNED_ADMIN_CONTEXT_REQUIRED');
test.describe.configure({ mode: 'serial' });
test('real SMTP invitation activates through HTTPS without session restore or automatic login', async ({ page }) => {
  const fixture = JSON.parse(await readFile(resolve(directory!, 'fixture-login.json'), 'utf8')) as { password: string; activation: { proofId: string; token: string; username: string } };
  const requests: string[] = []; page.on('request', request => { const path = new URL(request.url()).pathname; if (path.startsWith('/api/')) requests.push(path); });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/admin/activate#proofId=' + fixture.activation.proofId + '&token=' + fixture.activation.token);
  await expect(page.getByRole('heading', { name: 'Kích hoạt tài khoản quản trị' })).toBeVisible();
  expect(new URL(page.url()).hash).toBe(''); expect(requests).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByLabel('Mật khẩu mới', { exact: true }).fill(fixture.password); await page.getByLabel('Nhập lại mật khẩu', { exact: true }).fill(fixture.password);
  const accepted = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/auth/admin-invitations/accept');
  await page.getByRole('button', { name: 'Xác minh và đặt mật khẩu' }).click(); expect((await accepted).status()).toBe(204);
  await expect(page).toHaveURL(/\/admin\/login$/); await expect(page.getByRole('status').filter({ hasText: 'Đã xác minh' })).toBeVisible();
  await page.getByLabel('Tên đăng nhập', { exact: true }).fill(fixture.activation.username); await page.getByLabel('Mật khẩu', { exact: true }).fill(fixture.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 2 vận đơn' })).toBeVisible();
  await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(page).toHaveURL(/\/admin\/login$/);
});
async function login(page: import('@playwright/test').Page) {
  const fixture = JSON.parse(await readFile(resolve(directory!, 'fixture-login.json'), 'utf8')) as { username: string; password: string };
  await page.goto('/admin/login'); await page.getByLabel('Tên đăng nhập', { exact: true }).fill(fixture.username); await page.getByLabel('Mật khẩu', { exact: true }).fill(fixture.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 2 vận đơn' })).toBeVisible();
}
test('real SYSTEM HTTPS login reads confirmed PostgreSQL counts and exact unpaid obligations', async ({ page }) => {
  await login(page); await expect(page.getByRole('button', { name: 'Kiện hàng: 5 kiện' })).toBeVisible(); await expect(page.getByRole('button', { name: 'Đã tiếp nhận: 1 vận đơn' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Cước chưa thanh toán: 125.000 VND' })).toBeVisible(); await expect(page.getByRole('heading', { name: 'Tình trạng API quản trị' })).toBeVisible();
  await page.getByText('Nguồn dữ liệu & phạm vi thống kê', { exact: true }).click(); await expect(page.getByText('Nguồn nghiệp vụ chưa được triển khai').first()).toBeVisible(); await expect(page.getByText('Giao thành công', { exact: true })).toHaveCount(0);
  await page.screenshot({ path: resolve(directory!, 'admin-real-desktop.png'), fullPage: true, animations: 'disabled' });
  await expect(page.locator('.iw-nav-group')).toHaveCount(9);
  await expect(page.getByRole('tab')).toHaveCount(7);
  await page.getByRole('tab', { name: 'Finance Exposure', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Cước chưa thanh toán: 125.000 VND' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 2 vận đơn' })).toHaveCount(0);
  await page.getByRole('tab', { name: 'Merchant Queue', exact: true }).click();
  await expect(page.locator('[data-state="UNAVAILABLE"]')).toContainText('Chưa có nguồn hồ sơ');
  await expect(page.locator('.ap-kpi')).toHaveCount(0);
  const directoryRead = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/admin/carrier-sites');
  await page.getByRole('tab', { name: 'Network & SLA', exact: true }).click();
  const directoryResponse = await directoryRead;
  expect(directoryResponse.status()).toBe(200);
  expect(directoryResponse.request().method()).toBe('GET');
  const network = page.getByRole('tabpanel', { name: 'Network & SLA' });
  await expect(network.getByRole('form', { name: 'Lọc trạm và trung tâm' })).toBeVisible();
  await expect(network.getByRole('region', { name: 'Cấu hình và lịch sử mạng lưới' })).toHaveCount(0);
  await expect(network.getByText('0 địa điểm trong phạm vi hiện tại')).toBeVisible();
  await network.getByLabel('Loại điểm').selectOption('HUB');
  const hubRead = page.waitForResponse(response => {
    const url = new URL(response.url());
    return url.pathname === '/api/v1/admin/carrier-sites' && url.searchParams.get('type') === 'HUB';
  });
  await network.getByRole('button', { name: 'Áp dụng' }).click();
  expect((await hubRead).status()).toBe(200);
  await expect(network.getByText(/Không có địa điểm phù hợp/)).toBeVisible();
  await expect(page.locator('[data-state="UNAVAILABLE"]')).toContainText('SIM-DROP');
  await page.getByRole('tab', { name: 'Decisions', exact: true }).click();
  await expect(page.locator('[data-state="UNAVAILABLE"]')).toContainText('ApprovalTask');
  await page.getByRole('tab', { name: 'Platform Health', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Tình trạng API quản trị' })).toBeVisible();
  const health = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/admin/dashboard/platform');
  await page.goto('/admin/platform/health'); expect((await health).status()).toBe(200);
  await expect(page.getByRole('heading', { name: 'Tình trạng dịch vụ', exact: true })).toBeVisible();
  await expect(page.getByText('Đang phản hồi', { exact: true })).toBeVisible();
  await expect(page.locator('.ap-service-health [data-state="UNAVAILABLE"]')).toHaveCount(3);
  await expect(page.getByRole('form', { name: 'Bộ lọc điều hành' })).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  const refreshHealth = page.getByRole('button', { name: 'Kiểm tra lại dịch vụ', exact: true });
  expect(await refreshHealth.evaluate(button => {
    const intro = button.previousElementSibling?.getBoundingClientRect();
    const action = button.getBoundingClientRect();
    return !!intro && action.top >= intro.bottom && action.height >= 44;
  })).toBe(true);
  const refreshedHealth = page.waitForResponse(response =>
    new URL(response.url()).pathname === '/api/v1/admin/dashboard/platform' && response.request().method() === 'GET');
  await refreshHealth.focus();
  await page.keyboard.press('Enter');
  expect((await refreshedHealth).status()).toBe(200);
  await expect(refreshHealth).toBeFocused();
  await expect(refreshHealth).toHaveCSS('outline-color', 'rgb(11, 45, 91)');
  await expect(page.getByText('Đang phản hồi', { exact: true })).toBeVisible();
  await page.screenshot({ path: resolve(directory!, 'admin-platform-real-mobile.png'), fullPage: true, animations: 'disabled' });
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto('/admin/account?tab=profile');
  await expect(page.getByText('ADMIN_FINANCE_READ', { exact: true })).toBeVisible();
  await page.goto('/admin/security/staff');
  await expect(page.locator('[data-state="FORBIDDEN"]')).toBeVisible();
});
test('real KPI drill-through preserves snapshot filters and contributing shipments', async ({ page }) => {
  await login(page); await page.getByRole('button', { name: 'Đã tiếp nhận: 1 vận đơn' }).click(); await expect(page.getByRole('table')).toBeVisible(); await expect(page.locator('tbody tr')).toHaveCount(1); await expect(page.locator('tbody tr').first()).toContainText('Đã tiếp nhận'); await expect(page.locator('tbody tr').first().locator('td').last()).toHaveText('3');
  await page.getByRole('button', { name: 'Về tổng quan' }).click(); await page.getByRole('button', { name: '7 ngày', exact: true }).click(); await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 2 vận đơn' })).toBeVisible();
  await page.getByRole('button', { name: 'Chờ bàn giao: 1 vận đơn' }).click(); await expect(page.locator('tbody tr')).toHaveCount(1); await expect(page.locator('tbody tr').first()).toContainText('Chờ bàn giao');
  const selected = new URL(page.url()).searchParams;
  await page.goto('/admin/shipments?from=' + selected.get('from') + '&to=' + selected.get('to'));
  await expect(page.getByRole('heading', { name: 'Giám sát vận đơn', exact: true })).toBeVisible();
  await expect(page.locator('tbody tr')).toHaveCount(2);
  await page.getByRole('button', { name: 'Về tổng quan', exact: true }).click();
  await expect(page).toHaveURL(/\/admin\?/);
  await expect(page.getByRole('heading', { name: 'Tổng quan điều hành', exact: true })).toBeVisible();
  expect(new URL(page.url()).searchParams.get('from')).toBe(selected.get('from'));
  expect(new URL(page.url()).searchParams.get('to')).toBe(selected.get('to'));
  await page.getByLabel('Thống kê theo', { exact: true }).selectOption('WEEK');
  await expect(page.getByRole('img', { name: 'Xu hướng vận đơn đã đặt theo tuần Booking', exact: true })).toBeVisible();
  await page.getByLabel('Thống kê theo', { exact: true }).selectOption('MONTH');
  await expect(page.getByRole('img', { name: 'Xu hướng vận đơn đã đặt theo tháng Booking', exact: true })).toBeVisible();
  await page.getByRole('tab', { name: 'Tổng quan', exact: true }).focus(); await page.keyboard.press('End');
  await expect(page.getByRole('tabpanel', { name: 'Decisions', exact: true })).toBeVisible();
  await page.keyboard.press('Home');
  await expect(page.getByRole('tabpanel', { name: 'Tổng quan', exact: true })).toBeVisible();
});
test('real refresh cookies restore the Admin session and mobile dashboard fits the viewport', async ({ page }) => {
  await login(page); await page.reload(); await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 2 vận đơn' })).toBeVisible(); await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByText('Đang phản hồi', { exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true); expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  const chart = page.locator('.ap-volume .ap-chart');
  const labels = chart.locator('svg text');
  await expect(labels).toHaveCount(8);
  const axes = await labels.evaluateAll(nodes => nodes.map(node => {
    const label = node as SVGTextElement;
    const bounds = label.getBoundingClientRect();
    const plot = label.ownerSVGElement!.getBoundingClientRect();
    const scale = label.getScreenCTM()!;
    return {
      fontSize: parseFloat(getComputedStyle(label).fontSize) * Math.hypot(scale.c, scale.d),
      contained: bounds.left >= plot.left && bounds.right <= plot.right
    };
  }));
  expect(Math.min(...axes.map(axis => axis.fontSize)), 'Axis text must remain readable at 390px').toBeGreaterThanOrEqual(12);
  expect(axes.every(axis => axis.contained), 'Axis labels must fit inside the chart').toBe(true);
  await page.screenshot({ path: resolve(directory!, 'admin-real-mobile.png'), fullPage: true, animations: 'disabled' });
  await page.getByRole('button', { name: 'Mở menu nội bộ', exact: true }).click();
  await expect(page.getByRole('navigation', { name: 'Menu phân hệ' })).toBeVisible();
  await page.getByRole('button', { name: 'Đóng menu nội bộ', exact: true }).click();
  await page.locator('.iw-portals>summary').click();
  await expect(page.getByRole('button', { name: /^Carrier Operations/ })).toBeDisabled();
  await expect(page.getByRole('button', { name: /^Carrier Business & Finance/ })).toBeDisabled();
});
test('real logout invalidates the cookie-bound session and denies unauthenticated APIs', async ({ page, context }) => {
  await login(page); await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(page).toHaveURL(/\/admin\/login$/); await page.goto('/admin'); await expect(page).toHaveURL(/\/admin\/login$/);
  const denied = await context.request.get('/api/v1/admin/dashboard/context'); expect(denied.status()).toBe(401);
});

test('real masked shipment detail reads immutable Parcel identities and intake without private Customer data', async ({ page }) => {
  await login(page);
  await page.getByRole('button', { name: 'Đã tiếp nhận: 1 vận đơn' }).click();
  await expect(page.locator('tbody tr')).toHaveCount(1);
  const response = page.waitForResponse(r => /^\/api\/v1\/admin\/shipments\/[a-f0-9-]{36}$/.test(new URL(r.url()).pathname));
  await page.getByRole('button', { name: /^Xem chi tiết AP-SIM-/ }).click();
  const detail = await response; expect(detail.status()).toBe(200);
  const body = await detail.json(); expect(body.parcels).toHaveLength(3); expect(body.tracking).toHaveLength(1);
  expect(body.acceptance).not.toBeNull(); expect(body.shipment.status).toBe('AT_STATION');
  for (const field of ['recipient', 'sender', 'email', 'phone', 'password', 'proof']) expect(JSON.stringify(body).toLowerCase()).not.toContain(field);
  await expect(page.getByRole('columnheader', { name: 'Mã kiện' })).toBeVisible();
  await expect(page.locator('.ap-oversight tbody tr')).toHaveCount(3);
  await expect(page.locator('.ap-oversight-timeline')).toContainText('Carrier đã tiếp nhận tại');
  for (const parcel of body.parcels) await expect(page.getByRole('cell', { name: parcel.code, exact: true })).toBeVisible();
  await page.screenshot({ path: resolve(directory!, 'admin-oversight-desktop.png'), fullPage: true, animations: 'disabled' });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: resolve(directory!, 'admin-oversight-mobile.png'), fullPage: true, animations: 'disabled' });
  await page.getByRole('button', { name: 'Về danh sách vận đơn' }).click();
  await expect(page.getByRole('columnheader', { name: 'Mã vận đơn' })).toBeVisible();
  await expect(page.locator('tbody tr')).toHaveCount(1);
});

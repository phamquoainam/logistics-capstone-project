import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';

/** Intercepted UI units only; never genuine Identity/Finance/PG18 acceptance. */
const uuid = (prefix: string, n: number) => prefix + '0000000-0000-4000-8000-' + String(n).padStart(12, '0');
const actor = uuid('9', 1), realm = uuid('8', 1), org = uuid('7', 1);
const charges = Array.from({ length: 21 }, (_, n) => ({ id: uuid('1', n + 1), shipmentId: uuid('2', n + 1), quoteId: uuid('3', n + 1), ownerType: 'BUSINESS', organizationId: org, facilityId: null,
  amountVnd: 59000, currency: 'VND', state: 'UNPAID', payer: 'SENDER', method: 'CASH_ON_HANDOVER', policyVersion: 'BR13-BUSINESS-LOCAL-01', createdAt: '2026-12-03T00:00:00Z' }));
async function fixture(page: Page, options: { guest?: boolean; purpose?: string; invitationLoss?: boolean; released?: boolean } = {}) {
  const state = { denied: false, calls: [] as string[], invitations: [] as { key: string | undefined; body: unknown }[] };
  await page.route('**/api/**', async route => {
    const url = new URL(route.request().url()), path = url.pathname; state.calls.push(url.pathname + url.search);
    const json = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path === '/api/v1/finance-auth/csrf') return json({ csrfToken: 'synthetic-finance-csrf-challenge' });
    if (path === '/api/v1/finance-auth/refresh' && options.guest) return json({ code: 'SESSION_INVALID' }, 401);
    if (path === '/api/v1/finance-auth/refresh' || path === '/api/v1/finance-auth/login') return json({ accountId: actor, accessToken: 'f'.repeat(128), expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path === '/api/v1/finance-auth/me') return json({ accountId: actor, realmId: realm, principalType: 'STAFF', purpose: options.purpose ?? 'FINANCE', environment: 'TEST', permissionVersion: 'a'.repeat(64), permissions: [{ scope: { kind: 'ORGANIZATION', id: org, organizationId: null }, permission: 'FINANCE_CHARGES_READ', version: 1 }] });
    if (path === '/api/v1/finance-auth/logout') return route.fulfill({ status: 204 });
    if (path === '/api/v1/finance-auth/invitations/accept') {
      state.invitations.push({ key: route.request().headers()['idempotency-key'], body: route.request().postDataJSON() });
      if (options.invitationLoss && state.invitations.length === 1) return route.abort('failed');
      return route.fulfill({ status: 204 });
    }
    if (path.startsWith('/api/v1/finance-operations/charges')) {
      if (state.denied) return json({ code: 'AUTHORITY_REQUIRED' }, 403);
      const id = path.split('/')[5];
      if (id) {
        const charge = charges.find(c => c.id === id); if (!charge) return json({ code: 'RESOURCE_NOT_FOUND' }, 404);
        const balance = options.released && url.searchParams.get('balance') === 'current'
          ? { paidVnd: 0, deductedVnd: 0, reservedVnd: 0, releasedVnd: charge.amountVnd, outstandingVnd: 0 } : null;
        return json({ charge, ...(options.released ? { balance } : {}), booking: { shipmentCode: 'AP-UI-UNIT', quoteId: charge.quoteId, tariffVersion: 'HISTORICAL-UI-UNIT', contractId: uuid('6', 1), contractVersion: 1,
          feeLines: [{ parcelNumber: 1, actualGrams: 700, chargeableGrams: 1000, feeVnd: 28000 }, { parcelNumber: 2, actualGrams: 1100, chargeableGrams: 1500, feeVnd: 31000 }], totalVnd: 59000, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' } });
      }
      const found = charges.filter(c => !url.searchParams.get('shipmentId') || c.shipmentId === url.searchParams.get('shipmentId'));
      const next = !!url.searchParams.get('cursor');
      return json({ items: next ? found.slice(20) : found.slice(0, 20), nextCursor: !next && found.length > 20 ? 'unit-page-2' : null });
    }
    return json({ code: 'UNEXPECTED_TEST_ROUTE' }, 503);
  });
  return state;
}
test('native Finance route preserves other menus and pages with the current cursor', async ({ page }) => {
  const state = await fixture(page); await page.goto('/finance/charges');
  await expect(page.getByRole('heading', { name: 'Nghĩa vụ cước', exact: true })).toBeVisible();
  await expect(page.getByRole('columnheader', { name: 'Khi đặt đơn' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'CSKH & Hồ sơ hỗ trợ', exact: true })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Pricing · Bảng giá', exact: true })).toBeVisible();
  await expect(page.locator('tbody tr')).toHaveCount(20);
  await page.getByRole('button', { name: 'Trang sau', exact: true }).click(); await expect(page.locator('tbody tr')).toHaveCount(1);
  expect(state.calls.at(-1)).toContain('cursor=unit-page-2');
  await page.getByRole('button', { name: 'Trang trước', exact: true }).click(); await expect(page.locator('tbody tr')).toHaveCount(20);
  expect(state.calls.every(path => path.startsWith('/api/v1/finance-'))).toBe(true);
});
test('detail and reload use immutable fees; Back preserves filters and denial clears private data', async ({ page }) => {
  const state = await fixture(page); await page.goto('/finance/charges'); await expect(page.locator('tbody tr')).toHaveCount(20);
  await page.getByLabel('Shipment', { exact: true }).fill(charges[0].shipmentId); await page.getByRole('button', { name: 'Lọc danh sách', exact: true }).click();
  await expect(page.locator('tbody tr')).toHaveCount(1); await page.getByRole('button', { name: 'Xem chi tiết', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'AP-UI-UNIT', exact: true })).toBeVisible(); await expect(page.locator('tbody tr')).toHaveCount(2);
  await expect(page.locator('.fc-facts')).toContainText('HISTORICAL-UI-UNIT'); await expect(page.locator('.fc-facts')).toContainText('UNPAID');
  await expect(page.locator('.fc-facts')).toContainText('Chưa xác minh');
  await expect(page.locator('.fc-workbench header')).toContainText('đối chiếu biên nhận hủy');
  await page.getByRole('button', { name: 'Tải lại chi tiết', exact: true }).click(); await expect(page.locator('tbody tr')).toHaveCount(2);
  await page.getByRole('button', { name: 'Về danh sách', exact: true }).click(); await expect(page.getByLabel('Shipment', { exact: true })).toHaveValue(charges[0].shipmentId);
  await expect(page.locator('tbody tr')).toHaveCount(1);
  state.denied = true; await page.getByRole('button', { name: 'Xem chi tiết', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Không có quyền'); await expect(page.locator('tbody tr')).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'AP-UI-UNIT', exact: true })).toHaveCount(0);
});
test('foreign-purpose me cannot enter Charges and native logout clears the view', async ({ page }) => {
  await fixture(page, { purpose: 'PRICING' }); await page.goto('/finance/charges');
  await expect(page.getByRole('heading', { name: 'Đăng nhập Finance', exact: true })).toBeVisible(); await expect(page.locator('tbody tr')).toHaveCount(0);
  await page.unrouteAll(); await fixture(page); await page.reload(); await expect(page.locator('tbody tr')).toHaveCount(20);
  await page.getByRole('button', { name: 'Đăng xuất Finance', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Đăng nhập Finance', exact: true })).toBeVisible(); await expect(page.locator('tbody tr')).toHaveCount(0);
});
test('mobile Charges remains usable inside existing Internal shell without page overflow', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 }); await fixture(page); await page.goto('/finance/charges');
  await expect(page.locator('tbody tr')).toHaveCount(20); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Mở menu nội bộ', exact: true }).click(); await expect(page.getByRole('link', { name: 'Nghĩa vụ cước', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Đóng menu nội bộ', exact: true }).click(); await expect(page.getByRole('button', { name: 'Lọc danh sách', exact: true })).toBeVisible();
});
test('keyboard can scroll charge rows before opening the read-only parcel breakdown', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await fixture(page);
  await page.goto('/finance/charges');

  const list = page.getByRole('region', { name: 'Cước trong phạm vi được cấp' });
  await expect(list.getByRole('row')).toHaveCount(21);
  await page.getByRole('button', { name: 'Tải lại', exact: true }).focus();
  await page.keyboard.press('Tab');
  await expect(list).toBeFocused();
  await expect(list).toHaveCSS('outline-style', 'solid');
  await expect(list.getByRole('columnheader', { name: 'Shipment' })).toHaveCSS('font-size', '12px');
  expect(await list.evaluate(node => node.scrollLeft)).toBe(0);
  await page.keyboard.press('ArrowRight');
  await expect.poll(() => list.evaluate(node => node.scrollLeft)).toBeGreaterThan(0);

  const firstDetail = list.getByRole('button', { name: 'Xem chi tiết' }).first();
  await page.keyboard.press('Tab');
  await expect(firstDetail).toBeFocused();
  await page.keyboard.press('Enter');
  const breakdown = page.getByRole('region', { name: 'Phí theo từng kiện tại thời điểm Booking' });
  await expect(breakdown.getByRole('row')).toHaveCount(3);
  await page.getByRole('button', { name: 'Tải lại chi tiết', exact: true }).focus();
  await page.keyboard.press('Tab');
  await expect(breakdown).toBeFocused();
  await expect(breakdown).toHaveCSS('outline-style', 'solid');
});
test('Finance email proof is scrubbed before rendering and unknown activation retries the original request', async ({ page }) => {
  const state = await fixture(page, { guest: true, invitationLoss: true }), token = 'p'.repeat(43), proofId = uuid('5', 1);
  await page.goto('/finance/charges/activate#proofId=' + proofId + '&token=' + token);
  await expect(page).toHaveURL(/\/finance\/charges\/activate$/);
  await expect(page.getByRole('heading', { name: 'Kích hoạt nhân viên Finance', exact: true })).toBeVisible();
  expect(await page.content()).not.toContain(token);
  await page.getByLabel('Mật khẩu mới (15 ký tự, tối đa 72 byte)', { exact: true }).fill('Synthetic UI unit password');
  await page.getByLabel('Nhập lại mật khẩu', { exact: true }).fill('Synthetic UI unit password');
  await page.getByRole('button', { name: 'Kích hoạt', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Gửi lại đúng yêu cầu kích hoạt', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Gửi lại đúng yêu cầu kích hoạt', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Đăng nhập Finance', exact: true })).toBeVisible();
  expect(state.invitations).toHaveLength(2); expect(state.invitations[0]).toEqual(state.invitations[1]);
  expect(state.invitations[0].body).toEqual({ proofId, token, password: 'Synthetic UI unit password' });
  expect(state.calls.some(path => path.endsWith('/login') || path.endsWith('/me'))).toBe(false);
});

test('select an authorized charge, inspect a release and discard it on denied reload', async ({ page }) => {
  const state = await fixture(page, { released: true });
  await page.goto('/finance/charges');
  await page.getByRole('combobox', { name: 'Chọn vận đơn', exact: true }).selectOption(charges[1].id);
  await page.getByRole('button', { name: /Đối chiếu chứng từ/ }).click();
  const evidence = page.getByRole('complementary', { name: 'Tình trạng cước' });
  await expect(evidence.getByText('Đã giải phóng')).toBeVisible();
  await expect(evidence.locator('dd').nth(2)).toHaveText(/59[.]000/);
  await expect(evidence.locator('dd').nth(3)).toHaveText(/^0\s*₫$/);
  expect(state.calls.at(-1)).toContain('/' + charges[1].id + '?balance=current');
  state.denied = true;
  await page.getByRole('button', { name: 'Tải lại chi tiết' }).click();
  await expect(page.getByRole('alert')).toContainText('Không có quyền');
  await expect(evidence).toHaveCount(0);
});

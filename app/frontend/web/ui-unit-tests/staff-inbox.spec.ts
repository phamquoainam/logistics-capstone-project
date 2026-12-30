import { test, expect } from '@playwright/test';
import { supportId, supportDetailFixture, supportSummaryFixture } from './support/support-ticket-fixture';

test('Support scopes the inbox before paging and keeps filters when a handler revisits a case', async ({ page }) => {
  const accountId = '10000000-0000-4000-8000-000000000001';
  let permitted = true;
  const shipmentId = '20000000-0000-4000-8000-000000000001';
  const ticket = { ...supportSummaryFixture, kind: 'SHIPMENT' as const, shipmentId, state: 'IN_PROGRESS' as const, version: 3 };
  const created = supportDetailFixture().publicMessages[0];
  const assigned = { ...created, id: '10000000-0000-4000-8000-000000000079', authorKind: 'SUPPORT' as const, eventType: 'ASSIGN' };
  const start = { ...assigned, id: '10000000-0000-4000-8000-000000000080', message: 'Synthetic investigation', eventType: 'START' };
  const reads: string[] = [];
  await page.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url()), path = url.pathname;
    const reply = (json: unknown, status = 200) => route.fulfill({ status, json });
    if (path === '/api/v1/staff-auth/csrf') return reply({ csrfToken: 'synthetic-staff-challenge-123456' });
    if (path === '/api/v1/staff-auth/refresh') return reply({ accessToken: 's'.repeat(128), accountId, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path === '/api/v1/staff-auth/me') return reply({ accountId, displayName: 'Synthetic Staff', principalType: 'STAFF', purpose: 'SUPPORT', environment: 'TEST' });
    if (!permitted) return reply({ code: 'SUPPORT_AUTHORITY_REQUIRED' }, 403);
    if (path === '/api/v1/support-operations/queue') {
      reads.push(url.search);
      const items = url.searchParams.get('box') === 'MINE' ? [ticket] : [];
      return reply({ items, total: items.length, page: 0, size: 20, hasNext: false });
    }
    if (path === '/api/v1/support-operations/cases/' + supportId && route.request().method() === 'GET')
      return reply(supportDetailFixture(ticket, [created, assigned, start], ['REPLY', 'RESOLVE']));
    return reply({ code: 'ISOLATED_UI_UNSUPPORTED' }, 503);
  });
  await page.goto('/staff/cases?scope=personal');
  await expect(page.getByText('Chưa có hồ sơ phù hợp.')).toBeVisible();
  await page.getByRole('button', { name: 'Của tôi', exact: true }).click();
  const row = page.getByRole('button', { name: ticket.subject, exact: true });
  await expect(row).toBeVisible();
  const displayed = await page.locator('.sd-code').innerText();
  await page.getByRole('searchbox').fill(displayed);
  await page.getByRole('button', { name: 'Lọc', exact: true }).click();
  await expect(page.getByRole('searchbox')).toHaveValue(displayed.slice(1));
  await expect(row).toBeVisible();
  expect(new URLSearchParams(reads.at(-1)).get('code')).toBe(displayed.slice(1));
  await page.getByLabel('Trạng thái', { exact: true }).selectOption('IN_PROGRESS');
  await page.getByRole('button', { name: 'Lọc', exact: true }).click();
  await row.click();
  expect(reads.at(-1)).toContain('box=MINE&state=IN_PROGRESS');
  await page.reload();
  await expect(page.getByRole('button', { name: 'Gửi phản hồi CSKH' })).toBeVisible();
  await page.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic resolution');
  await page.getByRole('button', { name: 'Gửi kết quả giải quyết' }).click();
  await expect(page.getByRole('dialog')).toContainText('Synthetic resolution');
  await page.keyboard.press('Escape');
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Về hàng đợi' }).click();
  await expect(page.getByLabel('Trạng thái', { exact: true })).toHaveValue('IN_PROGRESS');
  await expect(row).toBeVisible();
  await page.getByRole('button', { name: 'Lọc hồ sơ theo vận đơn ' + shipmentId }).click();
  await expect(row).toBeVisible();
  expect(reads.at(-1)).toContain('shipmentId=' + shipmentId);
  await expect(page.getByRole('searchbox')).toHaveValue(shipmentId);
  permitted = false;
  await page.getByRole('button', { name: 'Tải lại dữ liệu hỗ trợ' }).click();
  await expect(page.getByRole('alert')).toContainText('chưa có quyền');
  await expect(row).toHaveCount(0);
});

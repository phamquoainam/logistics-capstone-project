import { test, expect } from '@playwright/test';
import { supportDetailFixture, supportId, supportSummaryFixture } from './support/support-ticket-fixture';

/** Intercepted response-fault UI regression; not genuine business/PG acceptance. */
test('Staff malformed successful write locks input and explicit retry retains the original command', async ({ page, context }) => {
  const account = '10000000-0000-4000-8000-000000000001';
  const writes: { key: string | undefined; version: string | undefined; body: unknown }[] = [];
  const created = supportDetailFixture().publicMessages;
  const assigned = { ...created[0], id: '10000000-0000-4000-8000-000000000079', authorKind: 'SUPPORT' as const, message: 'Synthetic assignment message', eventType: 'ASSIGN' };
  const started = { ...assigned, id: '10000000-0000-4000-8000-000000000080', message: 'Synthetic retained public message', eventType: 'START' };
  await context.route('**/api/v1/**', async route => {
    const request = route.request(), path = new URL(request.url()).pathname;
    const reply = (body: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });
    if (path === '/api/v1/staff-auth/csrf') return reply({ csrfToken: 'synthetic-staff-challenge-123456' });
    if (path === '/api/v1/staff-auth/refresh') return reply({ accessToken: 's'.repeat(128), accountId: account, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path === '/api/v1/staff-auth/me') return reply({ accountId: account, displayName: 'Synthetic Staff', principalType: 'STAFF', purpose: 'SUPPORT', environment: 'TEST' });
    if (path === '/api/v1/support-operations/cases/' + supportId && request.method() === 'GET') return reply(supportDetailFixture({ ...supportSummaryFixture, version: 2 }, [...created, assigned], ['START']));
    if (path === '/api/v1/support-operations/cases/' + supportId + '/transitions' && request.method() === 'POST') {
      writes.push({ key: request.headers()['idempotency-key'], version: request.headers()['if-match'], body: request.postDataJSON() });
      if (writes.length === 1) return reply({ version: 3 });
      if (writes.length === 2) return reply({ code: 'SUPPORT_ASSIGNMENT_REQUIRED' }, 403);
      return reply(supportDetailFixture({ ...supportSummaryFixture, state: 'IN_PROGRESS', version: 3 }, [...created, assigned, started], ['REQUEST_INFORMATION', 'RESOLVE']));
    }
    return reply({ code: 'ISOLATED_UI_UNSUPPORTED' }, 503);
  });
  await page.setViewportSize({ width: 390, height: 900 });
  await page.goto('/staff/cases?scope=personal&case=' + supportId);
  await expect(page.getByRole('heading', { name: 'Xử lý hỗ trợ', exact: true })).toBeVisible();
  const message = page.getByLabel('Nội dung công khai cho khách hàng');
  await message.fill('Synthetic retained public message');
  await page.getByRole('button', { name: 'Bắt đầu xử lý', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định');
  await expect(page.getByRole('status')).toContainText('phiên bản trước khi gửi');
  await expect(message).toBeDisabled();
  await expect(message).toHaveValue('Synthetic retained public message');
  expect(writes).toHaveLength(1);
  expect(writes[0].key).toMatch(/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/);
  expect(writes[0].version).toBe('"v2"');
  await page.getByRole('button', { name: 'Gửi lại đúng thao tác', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('chưa được phân công');
  await expect(message).toHaveCount(0);
  await expect(page.locator('.su-conversation')).toHaveCount(0);
  expect(writes).toHaveLength(2);
  expect(writes[1]).toEqual(writes[0]);
  await page.getByRole('button', { name: 'Gửi lại đúng thao tác', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Yêu cầu bổ sung', exact: true })).toBeVisible();
  await expect(message).toBeEnabled();
  await expect(message).toHaveValue('');
  await expect(page.getByRole('alert')).toHaveCount(0);
  expect(writes).toHaveLength(3);
  expect(writes[2]).toEqual(writes[0]);
});

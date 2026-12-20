import { test, expect, type BrowserContext } from '@playwright/test';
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


async function receiptRecoveryFixture(context: BrowserContext, found: boolean | 'mismatched') {
  const account = '10000000-0000-4000-8000-000000000001';
  const writes: { key?: string; version?: string; body: unknown }[] = [], reads: string[] = [];
  const created = supportDetailFixture().publicMessages;
  const assigned = { ...created[0], id: '10000000-0000-4000-8000-000000000079', authorKind: 'SUPPORT' as const, eventType: 'ASSIGN' };
  const started = { ...assigned, id: '10000000-0000-4000-8000-000000000080', eventType: 'START' };
  let committed = false;
  await context.route('**/api/v1/**', async route => {
    const r = route.request(), path = new URL(r.url()).pathname;
    const reply = (body: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });
    if (path === '/api/v1/staff-auth/csrf') return reply({ csrfToken: 'synthetic-staff-challenge-123456' });
    if (path === '/api/v1/staff-auth/refresh') return reply({ accessToken: 's'.repeat(128), accountId: account, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path === '/api/v1/staff-auth/me') return reply({ accountId: account, displayName: 'Synthetic Staff', principalType: 'STAFF', purpose: 'SUPPORT', environment: 'TEST' });
    if (path === '/api/v1/support-operations/cases/' + supportId && r.method() === 'GET') return reply(committed ? supportDetailFixture({ ...supportSummaryFixture, state: 'IN_PROGRESS', version: 3 }, [...created, assigned, started], ['REQUEST_INFORMATION', 'RESOLVE']) : supportDetailFixture({ ...supportSummaryFixture, version: 2 }, [...created, assigned], ['START']));
    if (path === '/api/v1/support-operations/cases/' + supportId + '/transitions' && r.method() === 'POST') {
      writes.push({ key: r.headers()['idempotency-key'], version: r.headers()['if-match'], body: r.postDataJSON() }); committed = true;
      return reply(writes.length === 1 ? { version: 3 } : supportDetailFixture({ ...supportSummaryFixture, state: 'IN_PROGRESS', version: 3 }, [...created, assigned, started], ['REQUEST_INFORMATION', 'RESOLVE']));
    }
    if (path.startsWith('/api/v1/support-operations/receipts/TRANSITION/')) {
      reads.push(path);
      return found ? reply({ operationId: 'TRANSITION', targetId: found === 'mismatched' ? '30000000-0000-4000-8000-000000000001' : supportId, outcome: 'COMMITTED', version: 3 }) : reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
    }
    return reply({ code: 'ISOLATED_UI_UNSUPPORTED' }, 503);
  });
  return { writes, reads };
}

test('Staff verifies original committed receipt and loads current case without a second write', async ({ page, context }) => {
  const f = await receiptRecoveryFixture(context, true);
  await page.goto('/staff/cases?scope=personal&case=' + supportId);
  await page.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic receipt recovery');
  await page.getByRole('button', { name: 'Bắt đầu xử lý', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định');
  await page.getByRole('button', { name: 'Kiểm tra kết quả gửi', exact: true }).click();
  await expect(page.getByText('Thao tác ban đầu đã được ghi nhận ở phiên bản 3.', { exact: false })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Yêu cầu bổ sung', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Gửi lại đúng thao tác', exact: true })).toHaveCount(0);
  expect(f.writes).toHaveLength(1); expect(f.reads).toEqual(['/api/v1/support-operations/receipts/TRANSITION/' + f.writes[0].key]);
});

test('Missing Staff receipt remains unknown and an explicit retry keeps the original binding', async ({ page, context }) => {
  const f = await receiptRecoveryFixture(context, false);
  await page.goto('/staff/cases?scope=personal&case=' + supportId);
  await page.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic missing receipt recovery');
  await page.getByRole('button', { name: 'Bắt đầu xử lý', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định');
  await page.getByRole('button', { name: 'Kiểm tra kết quả gửi', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('vẫn chưa xác định');
  await expect(page.getByText('Thao tác ban đầu đã được ghi nhận', { exact: false })).toHaveCount(0);
  expect(f.writes).toHaveLength(1);
  await page.getByRole('button', { name: 'Gửi lại đúng thao tác', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Yêu cầu bổ sung', exact: true })).toBeVisible();
  expect(f.writes).toHaveLength(2); expect(f.writes[1]).toEqual(f.writes[0]); expect(f.reads).toHaveLength(1);
});


test('Staff mismatched receipt cannot resolve or navigate the pending case', async ({ page, context }) => {
  const f = await receiptRecoveryFixture(context, 'mismatched');
  await page.goto('/staff/cases?scope=personal&case=' + supportId);
  await page.getByLabel('Nội dung công khai cho khách hàng').fill('Synthetic exact case recovery');
  await page.getByRole('button', { name: 'Bắt đầu xử lý', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định');
  await page.getByRole('button', { name: 'Kiểm tra kết quả gửi', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Không xác thực');
  await expect(page.getByText('Thao tác ban đầu đã được ghi nhận', { exact: false })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Gửi lại đúng thao tác', exact: true })).toBeVisible();
  await expect(page).toHaveURL(new RegExp('case=' + supportId + '$'));
  expect(f.writes).toHaveLength(1); expect(f.reads).toHaveLength(1);
});

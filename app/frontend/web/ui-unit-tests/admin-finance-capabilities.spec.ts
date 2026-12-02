import { test, expect } from '@playwright/test';
import type { BrowserContext, Page } from '@playwright/test';

// Intercepted synthetic UI units only; genuine HTTPS/PG authority is a separate acceptance.
const origin = 'https://finance-identity.example.invalid', actor = '10000000-0000-4000-8000-000000000001', target = '10000000-0000-4000-8000-000000000002', realm = '20000000-0000-4000-8000-000000000001', scope = '30000000-0000-4000-8000-000000000001', capability = '40000000-0000-4000-8000-000000000001';
const collection = '/api/v1/admin/workforce/' + target + '/finance-capabilities';
const commands = '/api/v1/admin/workforce/' + target + '/finance-capability-commands/';
test.afterEach(async ({ context }) => { await context.unrouteAll({ behavior: 'wait' }); });
async function fixture(context: BrowserContext, options: { lost?: boolean; readOnly?: boolean } = {}) {
  const calls: { path: string; method: string; body: string | null; key?: string; version?: string }[] = [];
  const me = { id: actor, username: 'synthetic.iam', displayName: 'Synthetic IAM', email: 'iam@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role: options.readOnly ? 'ADMIN_DASHBOARD_READ' : 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
  let version = 2, grants: object[] = [], lost = options.lost;
  const receipts = new Map<string, object>();
  await context.route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url());
    if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    calls.push({ path: url.pathname, method: request.method(), body: request.postData(), key: request.headers()['idempotency-key'], version: request.headers()['if-match'] });
    const json = (body: unknown, status = 200, tag?: number) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ...(tag ? { ETag: '"v' + tag + '"' } : {}) }, body: JSON.stringify(body) });
    if (url.pathname === '/api/v1/auth/csrf') return json({ csrfToken: 'synthetic-finance-csrf-challenge-123456' });
    if (url.pathname === '/api/v1/auth/refresh') return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: me });
    if (url.pathname === '/api/v1/auth/me') return json(me);
    if (options.readOnly) return json({ code: 'AUTHORITY_REQUIRED' }, 403);
    expect(request.headers().authorization).toBe('Bearer ' + 'a'.repeat(128));
    const staff = { accountId: target, displayName: 'Synthetic Finance', maskedEmail: 'f•••@example.invalid', purpose: 'FINANCE', accountStatus: 'ACTIVE', version };
    if (url.pathname === '/api/v1/admin/workforce') return json({ items: [staff], nextCursor: null });
    if (url.pathname === '/api/v1/admin/workforce/' + target) return json(staff, 200, version);
    if (url.pathname === collection && request.method() === 'GET') return json({ accountId: target, targetVersion: version, items: grants }, 200, version);
    if (url.pathname.startsWith(commands)) {
      const receipt = receipts.get(url.pathname.split('/').at(-1)!);
      return receipt ? json({ ...receipt, replayed: true }, 200, version) : json({ code: 'RESOURCE_NOT_FOUND' }, 404);
    }
    if (url.pathname.startsWith(collection) && request.method() === 'POST') {
      const key = request.headers()['idempotency-key'];expect(key).toMatch(/^[a-f0-9-]{36}$/);
      const prior = receipts.get(key);
      if (prior) return json({ ...prior, replayed: true }, url.pathname === collection ? 201 : 200, version);
      expect(request.headers()['if-match']).toBe('"v' + version + '"');
      const input = request.postDataJSON() as Record<string, unknown>, granting = url.pathname === collection;
      version++;
      grants = granting ? [{ id: capability, scopeKind: input.scopeKind, scopeId: input.scopeId, organizationId: input.organizationId, permission: input.permission, version: 1, effectiveFrom: input.effectiveFrom, effectiveTo: input.effectiveTo }] : [];
      const receipt = { operationId: key, targetId: target, capabilityId: capability, operation: granting ? 'GRANT' : 'REVOKE', committedVersion: version, capabilityVersion: granting ? 1 : 2, outcome: 'COMMITTED', replayed: false };
      receipts.set(key, receipt);
      if (lost) { lost = false;return route.abort('connectionreset'); }
      return json(receipt, granting ? 201 : 200, version);
    }
    return json({ code: 'RESOURCE_NOT_FOUND' }, 404);
  });
  return calls;
}
async function open(page: Page) {
  await page.goto(origin + '/admin/security/staff?tab=workforce');
  await page.getByRole('row').filter({ hasText: 'Synthetic Finance' }).getByRole('button', { name: 'Chi tiết', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Quyền đọc cước Finance', exact: true })).toBeVisible();
  await expect(page.getByText('Chưa có quyền đọc cước được cấp.', { exact: true })).toBeVisible();
}
async function grant(page: Page) {
  await page.getByLabel('Phạm vi được đọc', { exact: true }).selectOption('BUSINESS_OBLIGATION');
  await page.getByLabel('Mã Khoản cước Business', { exact: true }).fill(scope);
  await page.getByLabel('Lý do cấp quyền', { exact: true }).fill('Synthetic exact obligation read');
  await page.getByRole('button', { name: 'Cấp quyền đọc cước', exact: true }).click();
}
test('SYSTEM Finance management grants exact charge scope and revokes with two distinct versions', async ({ page, context }) => {
  const calls = await fixture(context);await open(page);
  await expect(page.getByRole('heading', { name: 'Quyền địa điểm', exact: true })).toHaveCount(0);
  expect(calls.some(call => call.path.endsWith('/sites'))).toBe(false);
  await grant(page);await expect(page.getByText(scope, { exact: true })).toBeVisible();
  const sent = calls.find(call => call.path === collection && call.method === 'POST')!;
  expect(JSON.parse(sent.body!)).toMatchObject({ scopeKind: 'BUSINESS_OBLIGATION', scopeId: scope, organizationId: null, permission: 'FINANCE_CHARGES_READ' });expect(sent.version).toBe('"v2"');
  await page.getByRole('button', { name: 'Thu hồi quyền đọc cước', exact: true }).click();
  await page.getByLabel('Lý do thu hồi', { exact: true }).fill('Synthetic scoped revoke');
  await page.getByRole('checkbox', { name: 'Tôi xác nhận thu hồi quyền này và kết thúc phiên Finance hiện tại.' }).check();
  await page.getByRole('button', { name: 'Xác nhận thu hồi quyền đọc cước', exact: true }).click();
  await expect(page.getByText('Chưa có quyền đọc cước được cấp.', { exact: true })).toBeVisible();
  const revoked = calls.find(call => call.path.endsWith('/revoke') && call.method === 'POST')!;expect(revoked.version).toBe('"v3"');expect(JSON.parse(revoked.body!)).toEqual({ expectedVersion: 1, reason: 'Synthetic scoped revoke' });
});
test('Finance grant lost response locks edited input and recovers the original key without another write', async ({ page, context }) => {
  const calls = await fixture(context, { lost: true });await open(page);await grant(page);
  await expect(page.getByRole('button', { name: 'Kiểm tra kết quả cấp quyền', exact: true })).toBeVisible();
  await expect(page.getByLabel('Mã Khoản cước Business', { exact: true })).toBeDisabled();
  expect(calls.filter(call => call.path === collection && call.method === 'POST')).toHaveLength(1);
  const key = calls.find(call => call.path === collection && call.method === 'POST')!.key;
  await page.getByRole('button', { name: 'Kiểm tra kết quả cấp quyền', exact: true }).click();
  await expect(page.getByText(scope, { exact: true })).toBeVisible();
  expect(calls.filter(call => call.path === collection && call.method === 'POST')).toHaveLength(1);
  expect(calls.some(call => call.path === commands + key && call.method === 'GET')).toBe(true);
});
test('Admin READ cannot open Finance provisioning or capabilities', async ({ page, context }) => {
  const calls = await fixture(context, { readOnly: true });await page.goto(origin + '/admin/security/staff?tab=workforce');
  await expect(page.getByRole('heading', { name: 'Cần quyền quản lý Identity', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Mời Staff', exact: true })).toHaveCount(0);
  expect(calls.some(call => call.path.includes('/finance-capabilities'))).toBe(false);
});

import { test, expect } from '@playwright/test';
import { createAdminSession } from '../src/admin/session';
import { parseFinanceCapabilities, parseFinanceCapabilityReceipt } from '../src/admin/finance-capabilities-data';
import type { FinanceCapabilityWrite } from '../src/admin/finance-capabilities-data';

const actor = '10000000-0000-4000-8000-000000000001', target = '10000000-0000-4000-8000-000000000002', realm = '20000000-0000-4000-8000-000000000001', key = '30000000-0000-4000-8000-000000000001', capabilityId = '40000000-0000-4000-8000-000000000001';
const now = Date.parse('2026-12-03T00:00:00Z');
const page = { accountId: target, targetVersion: 3, items: [{ id: capabilityId, scopeKind: 'BUSINESS_OBLIGATION', scopeId: key, organizationId: null, permission: 'FINANCE_CHARGES_READ', version: 1, effectiveFrom: new Date(now).toISOString(), effectiveTo: new Date(now + 3600000).toISOString() }] };
const command: FinanceCapabilityWrite = { kind: 'revoke', key, target, version: 3, capabilityId, capabilityVersion: 1, reason: 'Synthetic scoped revoke' };
const receipt = { operationId: key, targetId: target, capabilityId, operation: 'REVOKE', committedVersion: 4, capabilityVersion: 2, outcome: 'COMMITTED', replayed: false };
function fixture(handle: (path: string, init: RequestInit) => Response | Promise<Response>, readOnly = false) {
  const calls: { path: string; init: RequestInit }[] = [], account = { id: actor, username: 'synthetic.iam', displayName: 'Synthetic IAM', email: 'iam@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role: readOnly ? 'ADMIN_DASHBOARD_READ' : 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
  const json = (value: unknown) => Response.json(value, { headers: { 'Cache-Control': 'no-store' } });
  const client = createAdminSession({ protocol: () => 'https:', now: () => now, lock: work => work(), fetch: async (url, init = {}) => {
    const path = String(url);calls.push({ path, init });if (path.endsWith('/csrf')) return json({ csrfToken: 'synthetic-csrf-challenge-123456' });if (path.endsWith('/me')) return json(account);if (path.startsWith('/api/v1/auth/')) return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(now + 28800000).toISOString(), user: account });return handle(path, init);
  } });return { client, calls };
}

test('Finance grants reject foreign targets, unknown permissions and missing Facility owner binding', () => {
  expect(parseFinanceCapabilities(page, target).items).toHaveLength(1);
  expect(() => parseFinanceCapabilities(page, actor)).toThrow();
  for (const row of [{ ...page.items[0], scopeKind: 'FACILITY' }, { ...page.items[0], organizationId: realm }, { ...page.items[0], permission: 'ADMIN_DASHBOARD_READ' }, { ...page.items[0], payerContact: 'forbidden' }, { ...page.items[0], scopeKind: 'CARRIER_SITE' }]) expect(() => parseFinanceCapabilities({ ...page, items: [row] }, target)).toThrow();
  expect(parseFinanceCapabilities({ ...page, items: [{ ...page.items[0], scopeKind: 'FACILITY', organizationId: realm }] }, target).items[0].organizationId).toBe(realm);
  expect(() => parseFinanceCapabilities({ ...page, items: [...page.items, ...page.items] }, target)).toThrow();
});
test('Finance revoke separates Staff and capability versions and validates the original receipt', async () => {
  const f = fixture(() => Response.json(receipt, { headers: { 'Cache-Control': 'no-store', ETag: '"v4"' } }));await f.client.login('synthetic.iam', 'synthetic-password');
  expect(await f.client.financeCapabilitiesWrite(command, value => parseFinanceCapabilityReceipt(value, command))).toEqual(receipt);
  const sent = f.calls.at(-1)!;expect(sent.path).toBe('/api/v1/admin/workforce/' + target + '/finance-capabilities/' + capabilityId + '/revoke');expect(sent.init.headers).toMatchObject({ 'If-Match': '"v3"', 'Idempotency-Key': key });expect(JSON.parse(String(sent.init.body))).toEqual({ expectedVersion: 1, reason: command.reason });
  for (const value of [{ ...receipt, capabilityId: key }, { ...receipt, committedVersion: 9 }, { ...receipt, capabilityVersion: 1 }, { ...receipt, operation: 'GRANT' }, { ...receipt, amount: 1 }]) expect(() => parseFinanceCapabilityReceipt(value, command)).toThrow();
});
test('Finance unknown outcome never retries automatically and recovery uses the original actor-target key', async () => {
  let writes = 0;const f = fixture((path, init) => { if (init.method === 'POST' && ++writes === 1) throw new Error('synthetic lost response');return Response.json({ ...receipt, replayed: true }, { headers: { 'Cache-Control': 'no-store', ETag: '"v4"' } }); });await f.client.login('synthetic.iam', 'synthetic-password');
  await expect(f.client.financeCapabilitiesWrite(command, value => parseFinanceCapabilityReceipt(value, command))).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });expect(writes).toBe(1);
  expect((await f.client.financeCapabilitiesRead(target, value => parseFinanceCapabilityReceipt(value, command), key)).replayed).toBe(true);
  expect(f.calls.at(-1)!.path).toBe('/api/v1/admin/workforce/' + target + '/finance-capability-commands/' + key);
  await f.client.financeCapabilitiesWrite(command, value => parseFinanceCapabilityReceipt(value, command));const sent = f.calls.filter(call => call.init.method === 'POST' && call.path.includes('/finance-capabilities/'));expect(sent).toHaveLength(2);expect(sent[0].init.body).toBe(sent[1].init.body);expect(sent[0].init.headers).toEqual(sent[1].init.headers);
});
test('Admin READ cannot read, grant or revoke Finance authority', async () => {
  const f = fixture(() => { throw new Error('must not be called'); }, true);await f.client.login('synthetic.iam', 'synthetic-password');
  await expect(f.client.financeCapabilitiesRead(target, value => parseFinanceCapabilities(value, target))).rejects.toMatchObject({ code: 'ACCESS_DENIED' });
  await expect(f.client.financeCapabilitiesWrite(command, value => parseFinanceCapabilityReceipt(value, command))).rejects.toMatchObject({ code: 'ACCESS_DENIED' });
  expect(f.calls.some(call => call.path.includes('/finance-capabilities'))).toBe(false);
});

import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import { captureFinanceInvitation, clearFinanceInvitation, hasFinanceInvitation, withFinanceInvitation } from '../src/customer/finance-invitation-proof';

const actor = '10000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001';
const obligation = '30000000-0000-4000-8000-000000000001', org = '40000000-0000-4000-8000-000000000001';
const permission = { scope: { kind: 'PERSONAL_OBLIGATION', id: obligation, organizationId: null }, permission: 'FINANCE_CHARGES_READ', version: 1 };
test('Finance invitation scrubs its fragment before rendering and rejects query or duplicate proof fields', () => {
  const replaced: string[] = [], history = { replaceState: (_data: unknown, _unused: string, url?: string | URL | null) => { replaced.push(String(url)); } };
  const token = 'p'.repeat(43), pathname = '/finance/charges/activate';
  captureFinanceInvitation({ pathname, hash: '#proofId=' + obligation + '&token=' + token, search: '' }, history);
  expect(hasFinanceInvitation()).toBe(true); expect(replaced).toEqual([pathname]);
  expect(withFinanceInvitation((proofId, actual) => ({ proofId, actual }))).toEqual({ proofId: obligation, actual: token }); clearFinanceInvitation();
  for (const entry of [{ hash: '#proofId=' + obligation + '&token=' + token + '&token=' + token, search: '' }, { hash: '', search: '?proofId=' + obligation + '&token=' + token }]) {
    captureFinanceInvitation({ pathname, ...entry }, history); expect(hasFinanceInvitation()).toBe(false);
  }
});
function fixture(override: Record<string, unknown> = {}, respond?: (path: string) => Response) {
  const calls: { path: string; init: RequestInit }[] = [], now = Date.parse('2026-12-03T00:00:00Z');
  const client = createStaffClient({ now: () => now, lock: work => work(), fetch: async (input, init = {}) => {
    const path = String(input); calls.push({ path, init });
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-finance-csrf-challenge' });
    if (path.endsWith('/refresh') || path.endsWith('/login')) return Response.json({ accountId: actor, accessToken: 'f'.repeat(128), expiresAt: '2026-12-03T00:15:00Z' });
    if (path.endsWith('/me')) return Response.json({ accountId: actor, realmId: realm, principalType: 'STAFF', purpose: 'FINANCE', environment: 'TEST', permissions: [permission], permissionVersion: 'a'.repeat(64), ...override });
    return respond?.(path) ?? Response.json({ items: [], nextCursor: null });
  } }, 'FINANCE'); return { client, calls };
}
test('Finance reuses native Staff engine with isolated namespace and GET-only owner requests', async () => {
  const f = fixture(); await f.client.initialize(); expect(f.client.getSnapshot().subject?.purpose).toBe('FINANCE');
  await f.client.financeRequest('finance-operations/charges?size=20', value => value);
  expect(f.calls.at(-1)!.init.method).toBe('GET');
  const before = f.calls.length;
  await expect(f.client.readSupportQueue()).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  await expect(f.client.downloadClaimEvidence(org, {} as never)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  await expect(async () => f.client.pricingRequest('pricing-operations/tariffs', value => value)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  await expect(async () => f.client.operationsRequest('ops/sites', value => value)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  for (const path of ['support-operations/queue', 'finance-operations/charges/../../support', 'https://foreign.invalid', 'finance-operations/charges#private'])
    await expect(async () => f.client.financeRequest(path, value => value)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  expect(f.calls).toHaveLength(before);
  expect(f.calls.every(c => c.path.startsWith('/api/v1/finance-'))).toBe(true);
});
test('Finance rejects foreign purpose, incomplete or ambiguous grants and invalid Realm', async () => {
  const bad = [
    { purpose: 'PRICING' }, { displayName: 'EXTRA' }, { realmId: null }, { permissions: [] }, { permissions: [permission, permission] },
    { permissions: [{ ...permission, scope: { ...permission.scope, kind: 'CARRIER_SITE' } }] },
    { permissions: [{ ...permission, scope: { ...permission.scope, kind: 'FACILITY' } }] },
    { permissions: [{ ...permission, scope: { ...permission.scope, organizationId: org } }] },
    { permissions: [{ ...permission, permission: 'ADMIN_FINANCE_READ' }] }, { permissionVersion: 'invalid' },
  ];
  for (const override of bad) { const f = fixture(override); await f.client.initialize(); expect(f.client.getSnapshot().status).toBe('guest'); expect(f.client.getSnapshot().subject).toBeNull(); }
});
test('Finance exact Facility includes owning Organization and accepts typed obligation namespaces', async () => {
  const permissions = [permission, { ...permission, scope: { kind: 'BUSINESS_OBLIGATION', id: actor, organizationId: null } },
    { ...permission, scope: { kind: 'ORGANIZATION', id: org, organizationId: null } },
    { ...permission, scope: { kind: 'FACILITY', id: obligation, organizationId: org } }];
  const f = fixture({ permissions }); await f.client.initialize(); expect(f.client.getSnapshot().subject?.permissions).toHaveLength(4);
});
test('Finance invalid session clears subject without retry or cross-purpose recovery', async () => {
  const f = fixture({}, () => Response.json({ code: 'SESSION_INVALID' }, { status: 401 })); await f.client.initialize();
  const before = f.calls.length;
  await expect(f.client.financeRequest('finance-operations/charges', value => value)).rejects.toMatchObject({ status: 401 });
  expect(f.calls).toHaveLength(before + 1); expect(f.client.getSnapshot().status).toBe('guest'); expect(f.client.getSnapshot().subject).toBeNull();
});
test('Finance invitation uses original proof and idempotency key with no auto-login', async () => {
  const f = fixture({}, () => new Response(null, { status: 204 })), proof = { proofId: obligation, token: 'p'.repeat(43) };
  await f.client.accept('Synthetic unit password only', actor, proof);
  const accepted = f.calls.find(c => c.path.endsWith('/invitations/accept'))!;
  expect(accepted.path).toBe('/api/v1/finance-auth/invitations/accept');
  expect(accepted.init.headers).toMatchObject({ 'Idempotency-Key': actor, 'X-CSRF-Token': 'synthetic-finance-csrf-challenge' });
  expect(JSON.parse(String(accepted.init.body))).toEqual({ ...proof, password: 'Synthetic unit password only' });
  expect(f.calls.some(c => c.path.endsWith('/login') || c.path.endsWith('/me'))).toBe(false); expect(f.client.getSnapshot().subject).toBeNull();
});

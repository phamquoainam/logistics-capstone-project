import { test, expect } from '@playwright/test';
import { captureStaffInvitation, clearStaffInvitation, hasStaffInvitation, withStaffInvitation } from '../src/customer/staff-invitation-proof';
import { createStaffClient } from '../src/customer/staff-client';

const account = '10000000-0000-4000-8000-000000000001', key = '20000000-0000-4000-8000-000000000001';
test.afterEach(clearStaffInvitation);
test('Staff invitation is scrubbed immediately and rejects duplicates and query-secret inputs', () => {
  const seen: unknown[][] = [], history = { replaceState: (...values: unknown[]) => { seen.push(values); } };
  captureStaffInvitation({ pathname: '/staff/activate', search: '', hash: '#proofId=' + account + '&token=' + 'a'.repeat(43) }, history);
  expect(seen[0]).toEqual([null, '', '/staff/activate']); expect(hasStaffInvitation()).toBe(true);
  expect(withStaffInvitation((proof, token) => [proof, token.length])).toEqual([account, 43]);
  for (const hash of ['#proofId=' + account + '&token=' + 'a'.repeat(43) + '&token=' + 'b'.repeat(43), '#token=short', '#proofId=' + account + '&token=' + 'a'.repeat(43) + '&role=OWNER']) {
    captureStaffInvitation({ pathname: '/staff/activate', search: '', hash }, history); expect(hasStaffInvitation()).toBe(false);
  }
  captureStaffInvitation({ pathname: '/staff/activate', search: '?token=forged', hash: '#proofId=' + account + '&token=' + 'a'.repeat(43) }, history); expect(hasStaffInvitation()).toBe(false);
});
function fixture(handler?: (path: string, init: RequestInit) => Response | undefined) {
  const calls: { path: string; init: RequestInit }[] = [], now = Date.parse('2026-11-19T00:00:00Z');
  const transport: typeof fetch = async (url, init = {}) => {
    const path = String(url); calls.push({ path, init }); const handled = handler?.(path, init); if (handled) return handled;
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-staff-challenge-123456' });
    if (path.endsWith('/login') || path.endsWith('/refresh')) return Response.json({ accessToken: 's'.repeat(128), expiresAt: new Date(now + 900000).toISOString(), accountId: account });
    if (path.endsWith('/me')) return Response.json({ accountId: account, displayName: 'Synthetic Staff', principalType: 'STAFF', purpose: 'SUPPORT', environment: 'TEST' });
    return new Response(null, { status: 204 });
  };
  return { calls, client: createStaffClient({ fetch: transport, lock: work => work(), now: () => now }) };
}
test('Staff browser session uses only Staff routes and fixed private transport options', async () => {
  const { client, calls } = fixture(); await client.initialize(); expect(client.getSnapshot().subject?.principalType).toBe('STAFF');
  await client.login('staff@example.invalid', 'Synthetic long password!9'); await client.logout();
  expect(client.getSnapshot().status).toBe('guest');
  expect(calls.every(c => c.path.startsWith('/api/v1/staff-auth/'))).toBe(true);
  for (const call of calls) expect(call.init).toMatchObject({ credentials: 'same-origin', redirect: 'error', referrerPolicy: 'no-referrer', cache: 'no-store', mode: 'same-origin' });
  expect(calls.find(c => c.path.endsWith('/login'))?.init.headers).toMatchObject({ 'X-CSRF-Token': 'synthetic-staff-challenge-123456' });
});
test('Customer-shaped principal cannot enter Staff memory', async () => {
  const f = fixture(path => path.endsWith('/csrf') ? Response.json({ csrfToken: 'synthetic-staff-challenge-123456' }) : path.endsWith('/refresh') ? Response.json({ accessToken: 's'.repeat(128), expiresAt: '2026-11-19T00:15:00Z', accountId: account }) : Response.json({ accountId: account, displayName: 'Synthetic Customer', verifiedEmail: 'customer@example.invalid', securityVersion: 1 }));
  await f.client.initialize(); expect(f.client.getSnapshot().status).toBe('guest'); expect(f.client.getSnapshot().subject).toBe(null);
});
test('activation preserves exact key on explicit retry and never retries a network loss automatically', async () => {
  captureStaffInvitation({ pathname: '/staff/activate', search: '', hash: '#proofId=' + account + '&token=' + 'a'.repeat(43) }, { replaceState: () => {} });
  let posts = 0;
  const f = fixture(path => { if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-staff-challenge-123456' }); posts++; throw new Error('Synthetic network loss'); });
  await expect(f.client.accept('Synthetic long password!9', key)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' }); expect(posts).toBe(1); expect(hasStaffInvitation()).toBe(true);
  await expect(f.client.accept('Synthetic long password!9', key)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' }); expect(posts).toBe(2);
  const writes = f.calls.filter(c => c.path.endsWith('/accept')); expect(writes[0].init.body).toBe(writes[1].init.body); expect(writes[0].init.headers).toEqual(writes[1].init.headers);
});


test('Staff command successful response with invalid DTO retains unknown outcome and exact retry binding', async () => {
  const target = '30000000-0000-4000-8000-000000000001';
  const f = fixture(path => path.includes('/support-operations/') ? Response.json({ state: 'IN_PROGRESS' }) : undefined);
  await f.client.initialize();
  await expect(f.client.transitionSupportCase(target, 'START', 'Synthetic public response', 2, key)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  const writes = () => f.calls.filter(c => c.path.endsWith('/transitions'));
  expect(writes()).toHaveLength(1);
  expect(writes()[0].init.headers).toMatchObject({ 'Idempotency-Key': key, 'If-Match': '"v2"' });
  await expect(f.client.transitionSupportCase(target, 'START', 'Synthetic public response', 2, key)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(writes()).toHaveLength(2);
  expect(writes()[1].init.body).toEqual(writes()[0].init.body);
  expect(writes()[1].init.headers).toEqual(writes()[0].init.headers);
});

test('Staff malformed read remains a read failure without issuing any business write', async () => {
  const f = fixture(path => path.includes('/support-operations/') ? Response.json({ items: [] }) : undefined);
  await f.client.initialize();
  await expect(f.client.readSupportQueue()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  expect(f.calls.filter(c => c.path.includes('/support-operations/'))).toHaveLength(1);
  expect(f.calls.filter(c => c.path.includes('/support-operations/')).every(c => c.init.method === 'GET')).toBe(true);
});

test('Staff explicit command denial preserves server code and status without an unknown outcome', async () => {
  const f = fixture(path => path.includes('/support-operations/') ? Response.json({ code: 'SUPPORT_ASSIGNMENT_REQUIRED' }, { status: 403 }) : undefined);
  await f.client.initialize();
  await expect(f.client.transitionSupportCase('30000000-0000-4000-8000-000000000001', 'START', 'Synthetic public response', 2, key)).rejects.toMatchObject({ code: 'SUPPORT_ASSIGNMENT_REQUIRED', status: 403 });
  expect(f.calls.filter(c => c.path.endsWith('/transitions'))).toHaveLength(1);
});


test('Staff original command receipt uses a SUPPORT-only scoped read without business write headers', async () => {
  const receipt = { operationId: 'TRANSITION', targetId: '30000000-0000-4000-8000-000000000001', outcome: 'COMMITTED', version: 3 };
  const f = fixture(path => path.includes('/support-operations/') ? Response.json(receipt) : undefined);
  await f.client.initialize();
  await expect(f.client.readSupportReceipt('TRANSITION', key)).resolves.toEqual(receipt);
  const reads = f.calls.filter(c => c.path.includes('/support-operations/'));
  expect(reads).toHaveLength(1);
  expect(reads[0].path).toBe('/api/v1/support-operations/receipts/TRANSITION/' + key);
  expect(reads[0].init.method).toBe('GET');
  expect(reads[0].init.body).toBeUndefined();
  for (const name of ['Idempotency-Key', 'If-Match', 'X-CSRF-Token']) expect(reads[0].init.headers).not.toHaveProperty(name);
});

test('Staff receipt metadata never admits another Staff purpose or an invalid operation before transport', async () => {
  for (const purpose of ['OPERATIONS', 'PRICING', 'FINANCE'] as const) {
    let calls = 0;
    const client = createStaffClient({ fetch: async () => { calls++; throw new Error('Unexpected transport'); }, lock: work => work(), now: () => 0 }, purpose);
    await expect(Promise.resolve().then(() => client.readSupportReceipt('ASSIGN', key))).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
    expect(calls).toBe(0);
  }
  const f = fixture();
  await expect(Promise.resolve().then(() => f.client.readSupportReceipt('CREATE' as 'ASSIGN', key))).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  await expect(Promise.resolve().then(() => f.client.readSupportReceipt('ASSIGN', '00000000-0000-0000-0000-000000000000'))).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  expect(f.calls).toHaveLength(0);
});

test('Staff receipt rejects mismatched operation metadata without retrying the read', async () => {
  const f = fixture(path => path.includes('/support-operations/') ? Response.json({ operationId: 'ASSIGN', targetId: account, outcome: 'COMMITTED', version: 2 }) : undefined);
  await f.client.initialize();
  await expect(f.client.readSupportReceipt('TRANSITION', key)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  expect(f.calls.filter(c => c.path.includes('/support-operations/'))).toHaveLength(1);
});

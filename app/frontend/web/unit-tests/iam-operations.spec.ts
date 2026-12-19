import { test, expect } from '@playwright/test';
import { parseIamAdministration, parseIamDelivery } from '../src/admin/iam-operations-data';
import { createAdminSession } from '../src/admin/session';
const target = '10000000-0000-4000-8000-000000000002', eventId = 'f0000000-0000-4000-8000-000000000001';
const state = { createdAt: '2026-11-26T00:00:00.123456Z', expiresAt: '2026-11-27T00:00:00.123456Z', status: 'SENT', attempts: 1, nextAttemptAt: '2026-11-26T00:00:00.123456Z', lastOutcome: 'SENT', finishedAt: '2026-11-26T00:00:01Z' };
const result = { accountId: target, observedAt: '2026-11-26T00:00:02Z', coverage: 'LATEST_ORDINARY_IAM_INVITATION', invitation: state };
const query = { from: '2026-11-26T00:00:00Z', to: '2026-11-27T00:00:00Z' };
const event = { id: eventId, type: 'IDENTITY_ACCOUNT_PROVISIONED', occurredAt: '2026-11-26T00:00:00.123456Z' };
const page = { accountId: target, scope: 'CURRENT_ACTOR_TARGET_ACCOUNT', items: [event], nextCursor: null };
test('persisted delivery is closed, bound to the target and preserves nullable source state', () => {
  expect(parseIamDelivery(result, target).invitation?.status).toBe('SENT'); expect(parseIamDelivery({ ...result, invitation: null }, target).invitation).toBeNull();
  for (const value of [{ ...result, accountId: eventId }, { ...result, healthy: true }, { ...result, invitation: { ...state, token: 'private' } }, { ...result, invitation: { ...state, status: 'DELIVERED' } }]) expect(() => parseIamDelivery(value, target)).toThrow('RESPONSE_INVALID');
});
test('delivery validates microsecond time invariants and state outcomes without inferring eligibility', () => {
  for (const lastOutcome of ['PERMANENT_FAILURE', 'ATTEMPTS_EXHAUSTED']) {
    const invitation = { ...state, status: 'FAILED', lastOutcome };
    expect(parseIamDelivery({ ...result, invitation }, target).invitation?.lastOutcome).toBe(lastOutcome);
    expect(() => parseIamDelivery({ ...result, invitation: { ...invitation, lastOutcome: [lastOutcome] } }, target)).toThrow('RESPONSE_INVALID');
  }
  for (const change of [{ expiresAt: '2026-11-27T00:00:00.123457Z' }, { attempts: 0 }, { lastOutcome: 'TRANSIENT_FAILURE' }, { finishedAt: null }, { finishedAt: '2026-11-26T00:00:03Z' }, { nextAttemptAt: '2026-11-25T00:00:00Z' }]) expect(() => parseIamDelivery({ ...result, invitation: { ...state, ...change } }, target)).toThrow('RESPONSE_INVALID');
  expect(parseIamDelivery({ ...result, invitation: { ...state, status: 'PENDING', attempts: 0, lastOutcome: null, finishedAt: null } }, target).invitation?.status).toBe('PENDING');
});
test('own administration rejects foreign source fields types and non-descending duplicate or out-of-window rows', () => {
  expect(parseIamAdministration(page, target, query).items).toHaveLength(1);
  for (const items of [[{ ...event, reason: 'private' }], [{ ...event, type: 'IDENTITY_LOGIN' }], [event, event], [{ ...event, occurredAt: query.to }], [event, { ...event, id: 'f0000000-0000-4000-8000-000000000002' }]]) expect(() => parseIamAdministration({ ...page, items }, target, query)).toThrow('RESPONSE_INVALID');
  expect(() => parseIamAdministration({ ...page, items: [], nextCursor: 'cursor' }, target, query)).toThrow('RESPONSE_INVALID');
  expect(() => parseIamAdministration({ ...page, scope: 'ALL_ACTORS' }, target, query)).toThrow('RESPONSE_INVALID');
});
test('D7 transport requires private JSON but does not mistake operations projection for a versioned account detail', async () => {
  const actor = '10000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001', now = Date.now(); const paths: string[] = [];
  const me = { id: actor, username: 'synthetic', displayName: 'Synthetic', email: 'synthetic@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role: 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
  const client = createAdminSession({ protocol: () => 'https:', now: () => now, lock: work => work(), fetch: async url => {
    const path = String(url); paths.push(path);
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-d7-csrf-challenge-long' });
    if (path.endsWith('/me')) return Response.json(me);
    if (path.endsWith('/login')) return Response.json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(now + 28800000).toISOString(), user: me });
    return Response.json(result, { headers: { 'Cache-Control': 'no-store' } });
  } });
  await client.login('synthetic', 'synthetic-password'); expect((await client.iamOperationsRead(target, 'delivery', new URLSearchParams(), value => parseIamDelivery(value, target))).invitation?.status).toBe('SENT');
  const count = paths.length; await expect(client.iamOperationsRead(target, 'delivery', new URLSearchParams({ actorId: actor }), value => value)).rejects.toMatchObject({ code: 'VALIDATION_FAILED' }); expect(paths).toHaveLength(count);
});

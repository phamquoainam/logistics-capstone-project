import { test, expect } from '@playwright/test';
import { createAdminSession } from '../src/admin/session';
import { historyOnlyPermission, pickupDependencies, parseWorkforcePage, parseWorkforceReceipt, parseWorkforceSites, parseWorkforceStaff, workforceGrantStatus, workforcePermissionsForPurpose } from '../src/admin/workforce-data';
import type { WorkforceWrite } from '../src/admin/workforce-data';
const actor = '10000000-0000-4000-8000-000000000001', target = '10000000-0000-4000-8000-000000000002', realm = '20000000-0000-4000-8000-000000000001', key = '30000000-0000-4000-8000-000000000001', site = '40000000-0000-4000-8000-000000000001';
const now = Date.parse('2026-12-02T00:00:00Z');
const staff = { accountId: target, displayName: 'Synthetic Courier', maskedEmail: 'c•••@example.invalid', purpose: 'COURIER', accountStatus: 'ACTIVE', version: 2 };
const receipt = (operation = 'DISABLE', committedVersion = 3) => ({ operationId: key, targetId: target, operation, committedVersion, outcome: 'COMMITTED', replayed: false });
function fixture(handle: (path: string, init: RequestInit) => Response | Promise<Response>, readOnly = false) {
  const calls: { path: string; init: RequestInit }[] = [], account = { id: actor, username: 'synthetic.iam', displayName: 'Synthetic IAM', email: 'iam@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role: readOnly ? 'ADMIN_DASHBOARD_READ' : 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
  const json = (value: unknown) => Response.json(value, { headers: { 'Cache-Control': 'no-store' } });
  const client = createAdminSession({ protocol: () => 'https:', now: () => now, lock: work => work(), fetch: async (url, init = {}) => {
    const path = String(url);calls.push({ path, init });if (path.endsWith('/csrf')) return json({ csrfToken: 'synthetic-csrf-challenge-123456' });if (path.endsWith('/me')) return json(account);if (path.startsWith('/api/v1/auth/')) return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(now + 28800000).toISOString(), user: account });return handle(path, init);
  } });return { client, calls };
}
test('workforce projections reject contact/proof disclosure and foreign targets', () => {
  expect(parseWorkforceStaff(staff, target).purpose).toBe('COURIER');expect(parseWorkforcePage({ items: [staff], nextCursor: null }).items).toHaveLength(1);
  for (const row of [{ ...staff, maskedEmail: 'courier@example.invalid' }, { ...staff, proof: 'forbidden' }, { ...staff, purpose: 'PRICING' }, { ...staff, version: 0 }]) expect(() => parseWorkforceStaff(row, target)).toThrow();
  expect(() => parseWorkforceStaff(staff, actor)).toThrow();expect(() => parseWorkforceReceipt(receipt(), actor, target)).toThrow();expect(() => parseWorkforcePage({ items: [staff, staff], nextCursor: null })).toThrow();
  expect(() => parseWorkforceSites({ items: [{ id: key, accountId: actor, siteId: site, permission: 'SITE_READ', state: 'ACTIVE', effectiveFrom: new Date(now).toISOString(), effectiveTo: new Date(now + 3600000).toISOString(), version: 1 }] }, target)).toThrow();
});
test('workforce state command uses SYSTEM bearer and strong target version without exposing credentials', async () => {
  const f = fixture(() => Response.json(receipt(), { headers: { 'Cache-Control': 'no-store', ETag: '"v3"' } }));await f.client.login('synthetic.iam', 'synthetic-password');
  const command: WorkforceWrite = { kind: 'disable', target, version: 2, key, reason: 'Synthetic reason' };expect(await f.client.workforceWrite(command, value => parseWorkforceReceipt(value, key, target))).toEqual(receipt());
  const sent = f.calls.at(-1)!;expect(sent.path).toBe('/api/v1/admin/workforce/' + target + '/state');expect(sent.init.method).toBe('PUT');expect(sent.init.headers).toMatchObject({ 'If-Match': '"v2"', 'Idempotency-Key': key });expect(JSON.parse(String(sent.init.body))).toEqual({ state: 'DISABLED', reason: 'Synthetic reason' });expect(sent.init.body).not.toContain('actor');
});
test('unknown workforce outcome has no automatic retry and retains the same command on explicit retry', async () => {
  let writes = 0;const f = fixture(() => { if (++writes === 1) throw new Error('synthetic lost response');return Response.json({ ...receipt(), replayed: true }, { headers: { 'Cache-Control': 'no-store', ETag: '"v3"' } }); });await f.client.login('synthetic.iam', 'synthetic-password');
  const command: WorkforceWrite = { kind: 'disable', target, version: 2, key, reason: 'Synthetic reason' };await expect(f.client.workforceWrite(command, value => parseWorkforceReceipt(value, key, target))).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });expect(writes).toBe(1);
  expect((await f.client.workforceWrite(command, value => parseWorkforceReceipt(value, key, target))).replayed).toBe(true);const sent = f.calls.filter(c => c.path.endsWith('/state'));expect(sent).toHaveLength(2);expect(sent[0].init.body).toBe(sent[1].init.body);expect(sent[0].init.headers).toEqual(sent[1].init.headers);
});
test('site revocation carries the assignment version while receipt carries Staff security version', async () => {
  const f = fixture(() => Response.json(receipt('REVOKE_SITE', 9), { headers: { 'Cache-Control': 'no-store' } }));await f.client.login('synthetic.iam', 'synthetic-password');
  expect((await f.client.workforceWrite({ kind: 'revoke', target, grantId: site, version: 1, key, reason: 'Synthetic revoke' }, value => parseWorkforceReceipt(value, key, target))).committedVersion).toBe(9);expect(f.calls.at(-1)!.init.headers).toMatchObject({ 'If-Match': '"v1"' });
});
test('Admin READ cannot use workforce read or write transports', async () => {
  const f = fixture(() => { throw new Error('must not be called'); }, true);await f.client.login('synthetic.iam', 'synthetic-password');await expect(f.client.workforceRead('list', parseWorkforcePage)).rejects.toMatchObject({ code: 'ACCESS_DENIED' });await expect(f.client.workforceWrite({ kind: 'disable', target, version: 2, key, reason: 'Synthetic reason' }, value => value)).rejects.toMatchObject({ code: 'ACCESS_DENIED' });expect(f.calls.some(call => call.path.includes('/workforce'))).toBe(false);
});

test('workforce accepts current transport receiving eligibility and assignment projections with bounded purpose options', () => {
  for (const permission of ['LINEHAUL_TRANSPORT', 'RECEIVING_READ', 'RECEIVING_CONFIRM', 'DELIVERY_ELIGIBILITY_READ', 'DELIVERY_ASSIGNMENT_READ', 'DELIVERY_ASSIGNMENT_WRITE', 'DELIVERY_RELEASE', 'DELIVERY_LOAD_CONFIRM', 'DELIVERY_CONFIRM', 'LINEHAUL_INCIDENT_REPORT', 'TRANSFER_INCIDENT_READ']) {
    const row = { id: key, accountId: target, siteId: site, permission, state: 'ACTIVE', effectiveFrom: new Date(now).toISOString(), effectiveTo: new Date(now + 3600000).toISOString(), version: 1 };
    expect(parseWorkforceSites({ items: [row] }, target)[0].permission).toBe(permission);
    expect(() => parseWorkforceSites({ items: [{ ...row, permission: 'DELIVERY_ASSIGNMENT_ADMIN' }] }, target)).toThrow();
  }
  const codes = (purpose: Parameters<typeof workforcePermissionsForPurpose>[0]) => workforcePermissionsForPurpose(purpose).map(([code]) => code);
  expect(codes('COURIER')).toEqual(['SITE_READ', 'LINEHAUL_TRIP_READ', 'LINEHAUL_HANDOVER', 'LINEHAUL_TRANSPORT', 'DELIVERY_ASSIGNMENT_READ', 'DELIVERY_LOAD_CONFIRM', 'DELIVERY_CONFIRM', 'LINEHAUL_INCIDENT_REPORT']);
  expect(codes('OPERATIONS')).toContain('DELIVERY_ASSIGNMENT_READ');expect(codes('OPERATIONS')).toContain('DELIVERY_ASSIGNMENT_WRITE');
  expect(codes('OPERATIONS')).not.toContain('DELIVERY_CONFIRM');expect(codes('COURIER')).toContain('DELIVERY_CONFIRM');
  expect(codes('OPERATIONS')).toContain('DELIVERY_RELEASE');expect(codes('OPERATIONS')).not.toContain('DELIVERY_LOAD_CONFIRM');expect(codes('COURIER')).not.toContain('DELIVERY_RELEASE');
  expect(codes('OPERATIONS')).toContain('RECEIVING_CONFIRM');expect(codes('OPERATIONS')).not.toContain('LINEHAUL_TRANSPORT');
  expect(codes('OPERATIONS')).toContain('TRANSFER_INCIDENT_READ');expect(codes('OPERATIONS')).not.toContain('LINEHAUL_INCIDENT_REPORT');expect(codes('COURIER')).not.toContain('TRANSFER_INCIDENT_READ');
  expect(codes('SUPPORT')).toEqual([]);expect(codes('FINANCE')).toEqual([]);
});

const siteRead = { id: key, accountId: target, siteId: site, permission: 'SITE_READ', state: 'ACTIVE', effectiveFrom: new Date(now).toISOString(), effectiveTo: new Date(now + 3600000).toISOString(), version: 1 };
test('workforce keeps mixed site history readable and limits incident handling and reroute options to Operations', () => {
  for (const permission of ['TRANSFER_INCIDENT_HANDLE', 'TRANSFER_REROUTE']) {
    for (const state of ['ACTIVE', 'REVOKED']) {
      const items = [siteRead, { ...siteRead, id: actor, permission, state, version: state === 'ACTIVE' ? 1 : 2 }];
      expect(parseWorkforceSites({ items }, target)).toEqual(items);
      expect(() => parseWorkforceSites({ items }, actor)).toThrow();
    }
    for (const purpose of ['OPERATIONS', 'COURIER', 'SUPPORT', 'FINANCE'] as const) {
      const option = workforcePermissionsForPurpose(purpose).find(([code]) => code === permission);
      if (purpose === 'OPERATIONS') expect(option?.[1]).toBeTruthy();
      else expect(option).toBeUndefined();
    }
  }
});

test('workforce rejects unknown or malformed site permissions and states in a mixed response', () => {
  for (const invalid of [{ permission: 'TRANSFER_UNKNOWN' }, { permission: ['SITE_READ'] }, { state: ['ACTIVE'] }]) {
    expect(() => parseWorkforceSites({ items: [siteRead, { ...siteRead, id: actor, ...invalid }] }, target)).toThrow();
  }
});

test('station receiving switches only the Operations grant options and leaves collection disabled', () => {
  for (const purpose of ['OPERATIONS', 'COURIER', 'SUPPORT', 'FINANCE'] as const) {
    const original = workforcePermissionsForPurpose(purpose).map(([code]) => code);
    const enabled = workforcePermissionsForPurpose(purpose, true).map(([code]) => code);
    expect(enabled).toEqual(purpose === 'OPERATIONS' ? [...original, 'PICKUP_RECEIVING_READ', 'PICKUP_RECEIVING_CONFIRM'] : original);
  }
});

test('pickup advice binds both dependencies to the same staff, Station and entire proposed period', () => {
  const [read] = parseWorkforceSites({ items: [siteRead] }, target);
  const pickup = { ...read, id: actor, permission: 'PICKUP_RECEIVING_READ' as const };
  const check = (grants: typeof read[]) => pickupDependencies('PICKUP_RECEIVING_CONFIRM', target, site, now, now + 3600000, grants);
  expect(check([read, pickup])).toEqual([]);
  expect(check([])).toHaveLength(2);
  for (const changed of [{ ...pickup, state: 'REVOKED' as const }, { ...pickup, accountId: actor },
    { ...pickup, siteId: actor }, { ...pickup, effectiveFrom: new Date(now + 1).toISOString() },
    { ...pickup, effectiveTo: new Date(now + 3599999).toISOString() }]) {
    expect(check([read, changed])).toEqual(['Xem hàng lấy về trạm và biên nhận']);
  }
  expect(pickupDependencies('PICKUP_RECEIVING_READ', target, site, now, now + 1, [read])).toEqual([]);
  expect(pickupDependencies('SITE_READ', target, site, now, now + 1, [])).toEqual([]);
});

test('pickup collection history accepts only L010 permissions without issuing them under either switch', () => {
  for (const permission of ['PICKUP_ASSIGNMENT_READ', 'PICKUP_ASSIGNMENT_WRITE', 'PICKUP_TASK_READ', 'PICKUP_CONFIRM']) {
    for (const state of ['ACTIVE', 'REVOKED']) {
      const items = [siteRead, { ...siteRead, id: actor, permission, state }];
      const rows = parseWorkforceSites({ items }, target);
      expect(rows).toEqual(items);
      expect(rows.map(row => historyOnlyPermission(row.permission))).toEqual([false, true]);
      expect(() => parseWorkforceSites({ items }, actor)).toThrow();
    }
    for (const purpose of ['OPERATIONS', 'COURIER', 'SUPPORT', 'FINANCE'] as const) {
      for (const receiving of [false, true]) {
        expect(workforcePermissionsForPurpose(purpose, receiving).map(([code]) => code)).not.toContain(permission);
      }
    }
  }
  expect(() => parseWorkforceSites({ items: [{ ...siteRead, permission: 'PICKUP_TASK_CONFIRM' }] }, target)).toThrow();
});

test('pickup history remains visible without adding a grant option by default', () => {
  for (const permission of ['PICKUP_RECEIVING_READ', 'PICKUP_RECEIVING_CONFIRM']) {
    for (const state of ['ACTIVE', 'REVOKED']) {
      const items = [siteRead, { ...siteRead, id: actor, permission, state }];
      expect(parseWorkforceSites({ items }, target)).toEqual(items);
      expect(() => parseWorkforceSites({ items }, actor)).toThrow();
    }
    for (const purpose of ['OPERATIONS', 'COURIER', 'SUPPORT', 'FINANCE'] as const) {
      expect(workforcePermissionsForPurpose(purpose).map(([code]) => code)).not.toContain(permission);
    }
  }
  expect(() => parseWorkforceSites({ items: [siteRead, { ...siteRead, id: actor, permission: 'PICKUP_RECEIVING_ADMIN' }] }, target)).toThrow();
});

test('workforce distinguishes scheduled, effective, expired and revoked permissions at both boundaries', () => {
  const [grant] = parseWorkforceSites({ items: [siteRead] }, target);
  expect(workforceGrantStatus(grant, now - 1)).toBe('Chưa có hiệu lực');
  expect(workforceGrantStatus(grant, now)).toBe('Đang có hiệu lực');
  expect(workforceGrantStatus(grant, now + 3600000)).toBe('Đã hết hiệu lực');
  for (const time of [now - 1, now, now + 3600000]) {
    expect(workforceGrantStatus({ ...grant, state: 'REVOKED' }, time)).toBe('Đã thu hồi');
  }
});

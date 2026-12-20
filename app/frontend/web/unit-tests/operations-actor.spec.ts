import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import { assignmentId, assignmentSite, assignmentCourier, assignmentTime } from './fixtures/delivery-assignments';

const prefix = 'ops/sites/' + assignmentSite;
function fixture() {
  const pickupCalls: { path: string; init?: RequestInit }[] = [];
  const writes: string[] = [];
  const reads: string[] = [];
  let now = Date.parse(assignmentTime);
  let profileAvailable = true;
  let wait: Promise<void> | undefined;
  const identity = { accountId: assignmentCourier, environment: 'TEST' };
  const client = createStaffClient({
    now: () => now,
    lock: async work => { const pause = wait; wait = undefined; await pause; return work(); },
    fetch: async (url, init) => {
      const path = String(url);
      if (path.includes('/pickup-requests')) pickupCalls.push({ path, init });
      if (path.startsWith('/api/v1/ops/') && init?.method !== 'POST') reads.push(path);
      if (path.endsWith('/labels.pdf')) return new Response('%PDF-test', { headers: { 'Content-Type': 'application/pdf', 'Cache-Control': 'no-store' } });
      if (path.endsWith('/me') && !profileAvailable) return Response.json({ code: 'PROFILE_UNAVAILABLE' }, { status: 503 });
      if (path.startsWith('/api/v1/ops/') && init?.method === 'POST') writes.push(path);
      const data = path.endsWith('/csrf') ? { csrfToken: 'synthetic-operations-csrf' }
        : path.endsWith('/refresh') || path.endsWith('/login') ? {
          accessToken: 't'.repeat(128), accountId: identity.accountId, expiresAt: new Date(now + 900000).toISOString(),
        } : path.endsWith('/me') ? { ...identity, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS' }
          : {};
      return Response.json(data);
    },
  }, 'OPERATIONS');
  return { client, pickupCalls, writes, reads, identity, setProfileAvailable: (value: boolean) => { profileAvailable = value; }, expire: () => { now += 900000; }, pauseNext: (gate: Promise<void>) => { wait = gate; } };
}

const pickup = { stationId: assignmentSite, stationVersion: 3, requestId: assignmentId, requestVersion: 4,
  courierId: assignmentCourier, operationKey: '77777777-7777-4777-8777-777777777777' };
const assignments = '/api/v1/' + prefix + '/pickup-requests/' + assignmentId + '/assignments';

test('Pickup Pool reads scoped requests as JSON without legacy intake or command headers', async () => {
  const f = fixture();
  await f.client.initialize();
  const path = prefix + '/pickup-requests?stationVersion=3&limit=10';
  await f.client.operationsRequest(path, value => value);
  expect(f.pickupCalls).toHaveLength(1);
  const [pool] = f.pickupCalls;
  expect(pool.path).toBe('/api/v1/' + path);
  expect(pool.init?.method).toBe('GET');
  const headers = new Headers(pool.init?.headers);
  expect(headers.has('Authorization')).toBe(true);
  for (const name of ['Accept', 'If-Match', 'Idempotency-Key', 'X-CSRF-Token']) expect(headers.has(name)).toBe(false);
});

test('Pickup assignment submits and recovers the same selection with the original request version', async () => {
  const f = fixture();
  await f.client.initialize();
  await f.client.pickupAssignmentRequest(pickup, v => v, 'POST');
  await f.client.pickupAssignmentRequest(pickup, v => v, 'GET');
  const [post, lookup] = f.pickupCalls;
  expect(f.pickupCalls).toHaveLength(2);
  expect(post.path).toBe(assignments);
  expect(JSON.parse(String(post.init?.body))).toEqual({ stationVersion: 3, courierId: assignmentCourier });
  expect(post.init?.headers).toMatchObject({ 'Idempotency-Key': pickup.operationKey, 'X-CSRF-Token': 'synthetic-operations-csrf',
    'Content-Type': 'application/json', 'If-Match': '"4"' });
  expect(new Headers(post.init?.headers).has('Accept')).toBe(false);
  expect(lookup.path).toBe(assignments + '/commands/' + pickup.operationKey + '?stationVersion=3&courierId=' + assignmentCourier);
  expect(lookup.init?.method).toBe('GET');
  expect(lookup.init?.body).toBeUndefined();
  const headers = new Headers(lookup.init?.headers);
  expect(headers.get('If-Match')).toBe('"4"');
  for (const name of ['Accept', 'Content-Type', 'Idempotency-Key', 'X-CSRF-Token']) expect(headers.has(name)).toBe(false);
});

test('Pickup rejects incomplete selections before HTTP and binds recovery to the original Ops actor', async () => {
  const f = fixture();
  await f.client.initialize();
  for (const delta of [{ stationId: 'bad' }, { requestVersion: 0 }, { stationVersion: 1.5 }, { operationKey: '' },
    { courierId: 'bad' }, { requestId: 'bad' }, { requestVersion: Number.MAX_SAFE_INTEGER + 1 }]) {
    await expect(f.client.pickupAssignmentRequest({ ...pickup, ...delta }, v => v, 'GET')).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  }
  let resume!: () => void;
  f.pauseNext(new Promise<void>(resolve => { resume = resolve; }));
  const lookup = f.client.pickupAssignmentRequest(pickup, v => v, 'GET');
  f.identity.accountId = assignmentSite;
  await f.client.login('ops@example.invalid', 'synthetic-password');
  resume();
  await expect(lookup).rejects.toMatchObject({ code: 'SESSION_INVALID' });
  expect(f.pickupCalls).toEqual([]);
});

test('Pickup does not retry an unreadable write receipt or allow a different Staff purpose', async () => {
  const f = fixture();
  await f.client.initialize();
  const invalid = () => { throw new Error('invalid receipt'); };
  await expect(f.client.pickupAssignmentRequest(pickup, invalid, 'POST')).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(f.pickupCalls).toHaveLength(1);
  const other = createStaffClient({ fetch: async () => { throw new Error('unexpected HTTP'); },
    now: () => Date.parse(assignmentTime), lock: async work => work() }, 'SUPPORT');
  await expect(other.pickupAssignmentRequest(pickup, v => v, 'GET')).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
});

test('Ops writes remain bound to the account selected before the browser lock', async () => {
  const f = fixture();
  await f.client.initialize();
  let resume!: () => void;
  f.pauseNext(new Promise<void>(resolve => { resume = resolve; }));
  const scan = f.client.deliveryReleaseRequest(prefix + '/delivery-assignments/' + assignmentId + '/release/scans',
    v => v, 'POST', {}, assignmentId, 1);
  f.identity.accountId = assignmentSite;
  await f.client.login('ops@example.invalid', 'synthetic-password');
  resume();
  await expect(scan).rejects.toMatchObject({ code: 'SESSION_INVALID' });
  expect(f.writes).toEqual([]);
});

test('Ops writes accept token renewal for the same operator and reject an environment change', async () => {
  const f = fixture();
  await f.client.initialize();
  const write = () => f.client.operationsRequest(prefix + '/sorting-decisions', v => v, 'POST', {}, assignmentId, 1);
  f.expire();
  await write();
  expect(f.writes).toHaveLength(1);
  f.expire();
  f.identity.environment = 'LOCAL';
  await expect(write()).rejects.toMatchObject({ code: 'SESSION_INVALID' });
  expect(f.writes).toHaveLength(1);
});

test('Ops does not reuse a refreshed token until the current staff profile is verified', async () => {
  const f = fixture();
  await f.client.initialize();
  const write = () => f.client.deliveryAssignmentRequest(prefix + '/delivery-assignments', v => v, 'POST', {}, assignmentId);
  f.expire();
  f.setProfileAvailable(false);
  await expect(write()).rejects.toMatchObject({ code: 'PROFILE_UNAVAILABLE' });
  await expect(write()).rejects.toMatchObject({ code: 'PROFILE_UNAVAILABLE' });
  expect(f.writes).toEqual([]);
  f.setProfileAvailable(true);
  await write();
  expect(f.writes).toHaveLength(1);
});

for (const [name, read] of [
  ['assignment', (c: ReturnType<typeof fixture>['client']) => c.deliveryAssignmentRequest(prefix + '/delivery-assignments/' + assignmentId, v => v)],
  ['release', (c: ReturnType<typeof fixture>['client']) => c.deliveryReleaseRequest(prefix + '/delivery-assignments/' + assignmentId + '/release', v => v)],
  ['inbound', (c: ReturnType<typeof fixture>['client']) => c.operationsRequest(prefix + '/transfers/' + assignmentId + '/receiving?view=ROUTING_2', v => v)],
  ['labels', (c: ReturnType<typeof fixture>['client']) => c.operationsLabel(assignmentSite, assignmentId)],
] as const) {
  test('a pending ' + name + ' read cannot cross operators on refresh', async () => {
    const f = fixture();
    await f.client.initialize();
    f.expire();
    f.identity.accountId = assignmentSite;
    await expect(read(f.client)).rejects.toMatchObject({ code: 'SESSION_INVALID' });
    expect(f.reads).toEqual([]);
    expect(f.client.getSnapshot().subject?.accountId).toBe(assignmentSite);
    await read(f.client);
    expect(f.reads).toHaveLength(1);
  });
}

test('a changed Ops environment clears the previous account even for an identical staff ID', async () => {
  const f = fixture();
  await f.client.initialize();
  f.expire();
  f.identity.environment = 'LOCAL';
  await expect(f.client.operationsRequest('ops/sites', v => v)).rejects.toMatchObject({ code: 'SESSION_INVALID' });
  expect(f.client.getSnapshot()).toMatchObject({ status: 'guest', subject: null });
  expect(f.reads).toEqual([]);
});

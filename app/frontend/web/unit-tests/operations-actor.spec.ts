import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import { assignmentId, assignmentSite, assignmentCourier, assignmentTime } from './fixtures/delivery-assignments';

const prefix = 'ops/sites/' + assignmentSite;
function fixture(counter?: (url: string, init: RequestInit) => Response) {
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
      if (counter && path.includes('/counter/')) return counter(path,init!);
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
  return { client, writes, reads, identity, setProfileAvailable: (value: boolean) => { profileAvailable = value; }, expire: () => { now += 900000; }, pauseNext: (gate: Promise<void>) => { wait = gate; } };
}

test('Counter recovers a missing payment reply by its original key without another collection', async () => {
  const attempts: string[] = [];
  const f = fixture((url,init) => {
    const headers = new Headers(init.headers);
    expect(headers.get('X-CSRF-Token')).toBe('synthetic-operations-csrf');
    expect(headers.get('Idempotency-Key')).toBe(assignmentId);
    expect(headers.get('If-Match')).toBe('"i1"');
    expect(init.method).toBe('POST');
    expect(JSON.parse(String(init.body))).toEqual({ quote: assignmentId, bookingKey: assignmentSite, receivedVnd: 42000 });
    attempts.push(url);
    if (url.endsWith('/payment')) throw new Error('lost reply');
    expect(headers.get('X-Counter-Operation')).toBe('payment');
    return Response.json({ receipt: assignmentCourier, receivedVnd: 42000 });
  });
  await f.client.initialize();
  const payment = { action: 'payment' as const, quote: assignmentId, bookingKey: assignmentSite, key: assignmentId, receivedVnd: 42000 };
  await expect(f.client.stationCounter(assignmentSite,assignmentId,payment)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(attempts).toHaveLength(1);
  await expect(f.client.stationCounter(assignmentSite,assignmentId,payment,true)).resolves.toEqual({
    action: 'payment', receipt: assignmentCourier, receivedVnd: 42000,
  });
  expect(attempts).toEqual(['payment','receipt'].map(action => '/api/v1/'+prefix+'/counter/'+assignmentId+'/'+action));
});

test('Counter rejects a different operator, missing consent, duplicate scans and changed amounts', async () => {
  const f = fixture(() => Response.json({ receipt: assignmentId, receivedVnd: 1 }));
  await f.client.initialize();
  const submit = f.client.stationCounter;
  await expect(submit(assignmentSite,assignmentId,{ action: 'revision',key: assignmentId,checkedInPerson:true,consent:false }))
    .rejects.toMatchObject({ code:'VALIDATION_FAILED' });
  await expect(submit(assignmentSite,assignmentId,{ action:'acceptance',key: assignmentId,paymentKey:assignmentSite,
    scans:[assignmentId,assignmentId],inspection:'MATCHED' })).rejects.toMatchObject({ code:'VALIDATION_FAILED' });
  await expect(submit(assignmentSite,assignmentId,{ action:'payment',key:assignmentId,quote:assignmentId,
    bookingKey:assignmentSite,receivedVnd:42000 })).rejects.toMatchObject({ code:'OUTCOME_UNKNOWN' });
  let resume!: () => void;
  f.pauseNext(new Promise<void>(resolve => { resume = resolve; }));
  const pending = submit(assignmentSite,assignmentId,{ action:'quote',key:assignmentId });
  f.identity.accountId = assignmentSite;
  await f.client.login('ops@example.invalid','synthetic-password');
  resume();
  await expect(pending).rejects.toMatchObject({ code:'SESSION_INVALID' });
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

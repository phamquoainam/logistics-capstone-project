import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import { assignmentId, assignmentSite, assignmentCourier, assignmentTime } from './fixtures/delivery-assignments';

const prefix = 'ops/sites/' + assignmentSite;
function fixture() {
  const writes: string[] = [];
  let now = Date.parse(assignmentTime);
  let profileAvailable = true;
  let wait: Promise<void> | undefined;
  const identity = { accountId: assignmentCourier, environment: 'TEST' };
  const client = createStaffClient({
    now: () => now,
    lock: async work => { const pause = wait; wait = undefined; await pause; return work(); },
    fetch: async (url, init) => {
      const path = String(url);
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
  return { client, writes, identity, setProfileAvailable: (value: boolean) => { profileAvailable = value; }, expire: () => { now += 900000; }, pauseNext: (gate: Promise<void>) => { wait = gate; } };
}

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

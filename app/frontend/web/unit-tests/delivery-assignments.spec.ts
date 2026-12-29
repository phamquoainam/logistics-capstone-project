import { test, expect } from '@playwright/test';
import { assignmentWorkload, deliveryOptions, parseAssignmentCandidates, parseAssignmentLoad, parseAssignmentPage, parseAssignmentResult, validAssignmentCommand } from '../src/customer/delivery-assignments';
import { createStaffClient } from '../src/customer/staff-client';
import { assignmentFixture, assignmentId as id, assignmentSite as site, assignmentCourier as courier, assignmentTime as time } from './fixtures/delivery-assignments';

test('site workload sums only assigned parcels and ranks only a complete candidate set', () => {
  const a = { id: courier, displayName: 'A' }, b = { id, displayName: 'B' };
  const candidates = { items: [a, b], nextAfter: null };
  const row = { id, siteId: site, courierId: courier, version: 1, state: 'ASSIGNED' as const, updatedAt: time, parcelCount: 3 };
  const first = assignmentWorkload({ items: [row], nextAfter: id });
  const counts = assignmentWorkload({ items: [
    { ...row, id: site, parcelCount: 2 }, { ...row, id: courier, courierId: id, state: 'REVOKED', parcelCount: 7 },
  ], nextAfter: null }, first);
  expect(counts.get(courier)).toBe(5);
  expect(counts.has(id)).toBe(false);
  expect(deliveryOptions(candidates)).toEqual([a, b]);
  expect(deliveryOptions({ ...candidates, nextAfter: id }, counts)).toEqual([a, b]);
  expect(deliveryOptions(candidates, counts)).toEqual([b, a]);
  expect(deliveryOptions(candidates, counts, id)).toEqual([a]);
  expect(candidates.items).toEqual([a, b]);
});

test('assignment full load retains201 exact immutable bindings and denies incomplete foreign private or reordered projections', () => {
  const full = assignmentFixture(201); expect(parseAssignmentLoad(full, site, id).labels).toHaveLength(201);
  for (const wrong of [{ ...full, physicalSource: {} }, { ...full, labels: full.labels.slice(0, 50) }, { ...full, labels: [...full.labels].reverse() }, { ...full, assignment: { ...full.assignment, siteId: courier } }, { ...full, assignment: { ...full.assignment, items: [full.assignment.items[0], full.assignment.items[0]] }, labels: [full.labels[0], full.labels[0]] }]) expect(() => parseAssignmentLoad(wrong, site, id)).toThrow('RESPONSE_INVALID');
});
test('assignment page and minimal candidate cursor reject duplicates private identity and misleading empty pages', () => {
  const { assignment } = assignmentFixture(); const { items, createdAt, ...head } = assignment; void createdAt;
  expect(parseAssignmentPage({ items: [{ ...head, parcelCount: items.length }], nextAfter: null }, site, 25).items).toHaveLength(1);
  expect(parseAssignmentCandidates({ items: [{ id: courier, displayName: 'Synthetic Courier' }], nextAfter: courier }, 1).nextAfter).toBe(courier);
  for (const wrong of [{ items: [], nextAfter: courier }, { items: [{ id: courier, displayName: 'Synthetic Courier', securityVersion: 1 }], nextAfter: null }, { items: [{ id: courier, displayName: 'A' }, { id: courier, displayName: 'A' }], nextAfter: null }]) expect(() => parseAssignmentCandidates(wrong, 25)).toThrow('RESPONSE_INVALID');
});
test('assignment receipt binds original key operation version Courier and complete selected Parcel set', () => {
  const full = assignmentFixture(), key = '55555555-5555-4555-8555-555555555555';
  const command = { operation: 'CREATE' as const, courierId: courier, items: full.assignment.items };
  const receipt = { id: site, assignmentId: id, operationKey: key, operation: 'CREATE', committedVersion: 1, committedAt: time, replayed: false };
  expect(parseAssignmentResult({ assignment: full.assignment, receipt }, site, key, command).assignment.id).toBe(id);
  for (const wrong of [{ assignment: full.assignment, receipt: { ...receipt, operationKey: site } }, { assignment: full.assignment, receipt: { ...receipt, committedVersion: 2 } }, { assignment: { ...full.assignment, courierId: site }, receipt }, { assignment: { ...full.assignment, items: full.assignment.items.slice(0,1) }, receipt }]) expect(() => parseAssignmentResult(wrong, site, key, command)).toThrow('RESPONSE_INVALID');
  expect(validAssignmentCommand({ operation: 'REVOKE', previous: { ...full.assignment, version: 0 } })).toBe(false);
  expect(validAssignmentCommand({ operation: 'UNKNOWN', assignmentId: id, expectedVersion: 1, courierId: courier } as never)).toBe(false);
});
test('assignment transport uses quoted numeric IfMatch without changing existing Station wire or granting another staff purpose', async () => {
  const calls: { path: string; headers: Record<string,string> }[] = [];
  const client = createStaffClient({ now: () => Date.parse(time), lock: async work => work(), fetch: async (url, init) => {
    const path = String(url); calls.push({ path, headers: init?.headers as Record<string,string> });
    const body = path.endsWith('/csrf') ? { csrfToken: 'synthetic-csrf-token' } : path.endsWith('/login') ? { accessToken: 'o'.repeat(128), accountId: courier, expiresAt: new Date(Date.parse(time)+900000).toISOString() } : path.endsWith('/me') ? { accountId: courier, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' } : {};
    return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
  } }, 'OPERATIONS');
  await client.login('ops@example.invalid','synthetic-password');
  await client.deliveryAssignmentRequest(`ops/sites/${site}/delivery-assignments`, value => value, 'POST', {}, id);
  expect(calls.at(-1)?.headers['If-Match']).toBeUndefined(); expect(calls.at(-1)?.headers.Accept).toBeUndefined();
  await client.deliveryAssignmentRequest(`ops/sites/${site}/delivery-assignments/${id}/reassign`, value => value, 'POST', {}, id, 2);
  expect(calls.at(-1)?.headers['If-Match']).toBe('"2"'); expect(calls.at(-1)?.headers['Idempotency-Key']).toBe(id);
  await client.operationsRequest(`ops/sites/${site}/sorting-decisions`, value => value, 'POST', {}, id, 2);
  expect(calls.at(-1)?.headers['If-Match']).toBe('"i2"');
  const before = calls.length;
  await expect(client.deliveryAssignmentRequest(`ops/sites/${site}/delivery-assignment-candidates`, value => value, 'POST', {}, id)).rejects.toThrow('AUTHORITY_REQUIRED');
  await expect(client.deliveryAssignmentRequest(`ops/sites/${site}/other-engine`, value => value)).rejects.toThrow('AUTHORITY_REQUIRED');
  expect(calls).toHaveLength(before);
  const support = createStaffClient({ now: () => Date.parse(time), lock: async work => work(), fetch: async () => { throw new Error('UNEXPECTED_FETCH'); } }, 'SUPPORT');
  await expect(support.deliveryAssignmentRequest(`ops/sites/${site}/delivery-assignments`, value => value)).rejects.toThrow('AUTHORITY_REQUIRED');
});

test('reassignment and revocation receipts must preserve the entire reviewed load', () => {
  const previous = assignmentFixture().assignment, key = '55555555-5555-4555-8555-555555555555';
  const other = '66666666-6666-4666-8666-666666666666';
  const [first, second] = previous.items;
  for (const operation of ['REASSIGN', 'REVOKE'] as const) {
    const command = operation === 'REASSIGN' ? { operation, previous, courierId: other } : { operation, previous };
    const assignment = { ...previous, version: 2, courierId: operation === 'REVOKE' ? courier : other,
      state: operation === 'REVOKE' ? 'REVOKED' : 'ASSIGNED' };
    const receipt = { id: site, assignmentId: id, operationKey: key, operation, committedVersion: 2, committedAt: time, replayed: true };
    expect(parseAssignmentResult({ assignment, receipt }, site, key, command).assignment.items).toEqual(previous.items);
    for (const change of [
      { items: [first] }, { items: [first, { ...second, custodyVersion: 7 }] },
      { items: [first, { ...second, binding: { ...second.binding, shipmentId: other } }] },
      { items: [first, { ...second, binding: { ...second.binding, parcelId: other } }] },
      { courierId: operation === 'REVOKE' ? other : courier },
      { createdAt: '2026-12-01T08:00:00Z' },
    ]) expect(() => parseAssignmentResult({ assignment: { ...assignment, ...change }, receipt }, site, key, command)).toThrow('RESPONSE_INVALID');
  }
});
test('assignment responses reject coerced states and impossible calendar dates', () => {
  const full = assignmentFixture();
  for (const change of [{ state: ['ASSIGNED'] }, { createdAt: '2026-02-29T08:00:00Z' }, { updatedAt: '2027-02-29T08:00:00Z' }]) {
    expect(() => parseAssignmentLoad({ ...full, assignment: { ...full.assignment, ...change } }, site, id)).toThrow('RESPONSE_INVALID');
  }
});

test('reattempt receipt is a new one-item assignment with exact minimal disclosure', async () => {
  const { parseReattemptReceipt } = await import('../src/customer/delivery-assignments');
  const value = { assignmentId: site, assignmentVersion: 1, receiptId: courier, committedAt: time };
  expect(parseReattemptReceipt(value, id)).toEqual(value);
  for (const wrong of [{ ...value, assignmentId: id }, { ...value, assignmentVersion: 2 },
    { ...value, receiptId: 'invalid' }, { ...value, committedAt: '2026-02-30T12:00:00Z' }, { ...value, courierId: courier }])
    expect(() => parseReattemptReceipt(wrong, id)).toThrow('RESPONSE_INVALID');
});

test('reattempt transport binds TEST Operations site parcel version and original key without automatic retry', async () => {
  const calls: { path: string; init: RequestInit }[] = [];
  let lose = true;
  const client = createStaffClient({ now: () => Date.parse(time), lock: async work => work(), fetch: async (url, init) => {
    const path = String(url);
    const body = path.endsWith('/csrf') ? { csrfToken: 'synthetic-csrf-token' }
      : path.endsWith('/login') ? { accessToken: 'o'.repeat(128), accountId: courier, expiresAt: new Date(Date.parse(time)+900000).toISOString() }
      : path.endsWith('/me') ? { accountId: courier, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' } : {};
    if (path.includes('/reattempt')) { calls.push({ path, init: init ?? {} }); if (lose) { lose = false; throw new Error('synthetic disconnected'); } }
    return Response.json(body);
  } }, 'OPERATIONS');
  await client.login('ops@example.invalid', 'synthetic-password');
  const parcel = assignmentFixture().assignment.items[0].binding;
  await expect(client.deliveryReattemptRequest(site,id,1,courier,parcel,false,v=>v)).rejects.toBeInstanceOf(Error);
  expect(calls).toHaveLength(1);
  await client.deliveryReattemptRequest(site,id,1,courier,parcel,true,v=>v);
  expect(calls).toHaveLength(2);
  expect(calls[1].path).toBe('/api/v1/ops/sites/'+site+'/delivery-assignments/'+id+'/reattempt/receipt');
  expect(calls[1].init.headers).toMatchObject({ 'If-Match': '"1"', 'Idempotency-Key': courier });
  expect(calls[1].init.body).toBe(calls[0].init.body);
  await expect(client.deliveryReattemptRequest(site,id,0,courier,parcel,false,v=>v)).rejects.toThrow();
  await expect(client.deliveryReattemptRequest(site,id,1,courier,{...parcel, actorId: courier} as never,false,v=>v)).rejects.toThrow();
  expect(calls).toHaveLength(2);
  for (const purpose of ['SUPPORT','FINANCE','COURIER'] as const) {
    const wrong = createStaffClient({ lock: async work => work(), fetch: async () => { throw new Error('NO_FETCH'); } }, purpose);
    await expect(wrong.deliveryReattemptRequest(site,id,1,courier,parcel,false,v=>v)).rejects.toThrow();
  }
});

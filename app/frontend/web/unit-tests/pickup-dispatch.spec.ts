import { expect, test } from '@playwright/test';
import { createPickupDispatch, parsePickupPage, parsePickupReceipt } from '../src/customer/pickup-dispatch';
import { assignmentSite, assignmentId, assignmentCourier, assignmentShipment, assignmentTime } from './fixtures/delivery-assignments';

const station = { id: assignmentSite, name: 'Trạm thử', code: 'TEST', version: 3 };
const query = { station, limit: 1, date: '2026-12-07' };
const item = { requestId: assignmentShipment, requestVersion: 4, parcelCount: 2,
  locality: 'Khu vực thử', administrativeArea: 'Tỉnh thử',
  start: '2026-12-06T18:00:00Z', end: '2026-12-06T19:00:00Z', zone: 'Asia/Ho_Chi_Minh' };
const next = { recordedAt: '2026-12-06T08:00:00.123456Z', requestId: item.requestId };
const page = { stationId: station.id, stationVersion: 3, items: [item], next };
const selection = { stationId: station.id, stationVersion: 3, requestId: item.requestId, requestVersion: 4,
  courierId: assignmentCourier, operationKey: '77777777-7777-4777-8777-777777777777' };
const attempt = { selection, parcelCount: 2, end: item.end };
const receipt = { assignmentId, assignmentVersion: 1, assignedAt: assignmentTime, parcelCount: 2 };
const result = { ...selection, ...receipt };

test('recovery binds sender consent and exact station without exposing sender details or assigning a courier', async () => {
  const { requestId, requestVersion, start, end, zone } = item;
  const choice = { consentId: assignmentId, requestId, requestVersion, start, end, zone };
  let result: unknown = [choice];
  const base = 'ops/sites/' + station.id + '/pickup-recoveries';
  const client = createPickupDispatch({
    operationsRequest: async (path, parse, method, body, key) => {
      if (method === 'POST') {
        expect(path).toBe(base + '/' + choice.consentId);
        expect(body).toEqual({ stationVersion: station.version });
        expect(key).toBe(selection.operationKey);
      } else expect(path).toBe(base + '?stationVersion=3');
      return parse(result);
    },
    pickupAssignmentRequest: async () => { throw Error('unexpected assignment'); },
  }, () => station.id);
  expect(await client.recoveries(station)).toEqual([choice]);
  for (const bad of [[choice, choice], [{ ...choice, sender: 'private' }], [{ ...choice, end: start }]]) {
    result = bad;
    await expect(client.recoveries(station)).rejects.toThrow();
  }
  const submit = () => client.confirmRecovery(station, choice, selection.operationKey);
  result = { ...choice, consentId: assignmentCourier };
  await expect(submit()).rejects.toThrow();
  result = choice;
  expect(await submit()).toEqual(choice);
});

test('Courier lookup binds both versions, the current Station, the actor and the last eligible ID', async () => {
  const option = { id: assignmentId, displayName: 'Nhân viên thử' };
  const request = { requestId: item.requestId, requestVersion: item.requestVersion };
  const search = { station, ...request, after: assignmentCourier, limit: 1 };
  const directory = { ...request, stationId: station.id, stationVersion: 3, items: [option], nextAfter: option.id };
  let response: unknown = directory;
  let current = station.id;
  const client = createPickupDispatch({
    operationsRequest: async (path, parse) => {
      expect(path).toBe('ops/sites/' + station.id + '/pickup-requests/' + request.requestId
        + '/couriers?stationVersion=3&requestVersion=4&limit=1&after=' + assignmentCourier);
      return parse(response);
    },
    pickupAssignmentRequest: async () => { throw Error('unexpected write'); },
  }, () => current);
  const read = () => client.candidates(search, assignmentShipment);
  expect(await read()).toEqual({ items: [option], nextAfter: option.id });
  for (const change of [{ stationVersion: 4 }, { stationId: assignmentId }, { requestVersion: 1 },
    { requestId: assignmentCourier }, { nextAfter: assignmentShipment }, { items: [] }, { items: [option, option] },
    { recommendedCourierId: option.id }, { nextAfter: null, recommendedCourierId: option.id },
    { items: [{ ...option, phone: 'private' }] }, { items: [{ ...option, displayName: ' ' }] },
    { items: [{ ...option, id: assignmentShipment }], nextAfter: null },
    { items: [{ ...option, id: assignmentCourier }], nextAfter: null }]) {
    response = { ...directory, ...change };
    await expect(read()).rejects.toThrow();
  }
  current = assignmentId;
  expect(read).toThrow();
});

test('Pickup only recommends a member of one complete eligible roster', async () => {
  const search = { station, requestId: item.requestId, requestVersion: item.requestVersion, limit: 1 };
  const result = { stationId: station.id, stationVersion: station.version, requestId: item.requestId,
    requestVersion: item.requestVersion, items: [{ id: assignmentId, displayName: 'Nhân viên thử' }],
    nextAfter: null as string | null, recommendedCourierId: String(assignmentId) };
  const client = createPickupDispatch({
    operationsRequest: async (_, parse) => parse(result),
    pickupAssignmentRequest: async () => { throw Error('unexpected write'); },
  }, () => station.id);
  const read = () => client.candidates(search, assignmentShipment);
  expect((await read()).recommendedCourierId).toBe(assignmentId);
  result.nextAfter = assignmentId;
  await expect(read()).rejects.toThrow();
  result.nextAfter = null;
  result.recommendedCourierId = assignmentCourier;
  await expect(read()).rejects.toThrow();
});

test('exact request search refuses stale cursors, unrelated rows and incomplete responses', async () => {
  const exact = { ...query, requestId: item.requestId };
  let response: unknown = { ...page, next: null };
  let calls = 0;
  const client = createPickupDispatch({
    operationsRequest: async (path, parse) => {
      calls++;
      expect(path).toBe('ops/sites/' + station.id + '/pickup-requests?stationVersion=3&limit=1&requestId='
        + item.requestId + '&date=2026-12-07');
      return parse(response);
    },
    pickupAssignmentRequest: async () => { throw Error('unexpected write'); },
  }, () => station.id);
  expect(() => client.list({ ...exact, after: next })).toThrow();
  for (const requestId of ['', 'not-an-id', '00000000-0000-0000-0000-000000000000'])
    expect(() => client.list({ ...exact, requestId })).toThrow();
  expect(calls).toBe(0);
  expect(await client.list(exact)).toEqual({ items: [item], next: null });
  response = { ...page, items: [], next: null };
  expect(await client.list(exact)).toEqual({ items: [], next: null });
  response = page;
  await expect(client.list(exact)).rejects.toThrow();
  response = { ...page, items: [{ ...item, requestId: assignmentId }], next: null };
  await expect(client.list(exact)).rejects.toThrow();
});

test('Station-local day, exact microseconds and filtered empty continuation are preserved', () => {
  expect(parsePickupPage(page, query)).toEqual({ items: [item], next });
  const after = { ...next, recordedAt: '2026-12-06T08:00:00.123455Z' };
  expect(parsePickupPage({ ...page, items: [] }, { ...query, after })).toEqual({ items: [], next });
  expect(() => parsePickupPage(page, { ...query, after: next })).toThrow();
  expect(() => parsePickupPage(page, { ...query, date: '2026-12-06' })).toThrow();
});

test('rejects unapproved fields, duplicate requests, wrong Station, stale revision and invalid page boundary', () => {
  for (const change of [{ stationVersion: 4 }, { stationId: assignmentId }, { name: 'unexpected' }, { next: undefined },
    { next: { ...next, requestId: assignmentId } }, { items: [item,item] }]) {
    expect(() => parsePickupPage({ ...page, ...change }, query)).toThrow();
  }
  expect(() => parsePickupPage({ ...page, items: [item,item] }, { ...query, limit: 2 })).toThrow();
  for (const change of [{ addressLine: 'unexpected' }, { phone: 'unexpected' }, { requestVersion: 0 }, { parcelCount: 0 },
    { locality: '' }, { locality: 'line\nbreak' }, { administrativeArea: 'x'.repeat(161) }, { administrativeArea: null },
    { zone: 'unknown' }, { start: item.end }, { end: '2026-02-30T10:00:00Z' }]) {
    expect(() => parsePickupPage({ ...page, items: [{ ...item, ...change }] }, query)).toThrow();
  }
});

test('replacement receipt must advance one revision, change ID and bind the entire original load', () => {
  const replacement = { previousAssignmentId: assignmentShipment, previousAssignmentVersion: 1, reason: 'Đổi ca' };
  const change = { ...attempt, selection: { ...selection, replacement } };
  const confirmed = { ...result, assignmentVersion: 2 };
  expect(parsePickupReceipt(confirmed, change)).toEqual({ ...receipt, assignmentVersion: 2 });
  for (const invalid of [{ assignmentId: assignmentShipment }, { assignmentVersion: 1 }, { assignmentVersion: 3 },
    { parcelCount: 1 }, { reason: 'Đổi ca' }])
    expect(() => parsePickupReceipt({ ...confirmed, ...invalid }, change)).toThrow();
});

test('validates the entire original selection and confirmed load on both verbs', () => {
  expect(parsePickupReceipt(result, attempt)).toEqual(receipt);
  for (const key of Object.keys(result)) {
    expect(() => parsePickupReceipt({ ...result, [key]: undefined }, attempt)).toThrow();
  }
  for (const change of [{ courierId: assignmentId }, { operationKey: assignmentId }, { stationId: assignmentId },
    { requestId: assignmentId }, { requestVersion: 5 }, { stationVersion: 1 }, { parcelCount: 1 },
    { assignedAt: item.end }, { sender: {} }, { locality: item.locality }, { assignmentVersion: 2 }]) {
    expect(() => parsePickupReceipt({ ...result, ...change }, attempt)).toThrow();
  }
});

test('revoke keeps the original assignment and rejects an assignment receipt, foreign key or partial load', () => {
  const replacement = { revoke: true as const, previousAssignmentId: assignmentId, previousAssignmentVersion: 1, reason: 'Đổi ca' };
  const revoke = { ...attempt, selection: { ...selection, replacement } };
  const saved = { ...selection, assignmentId, assignmentVersion: 2, revokedAt: assignmentTime, parcelCount: 2 };
  expect(parsePickupReceipt(saved, revoke)).toEqual({ assignmentId, assignmentVersion: 2, revokedAt: assignmentTime, parcelCount: 2 });
  expect(() => parsePickupReceipt(result, revoke)).toThrow();
  for (const change of [{ operationKey: assignmentId }, { assignmentId: assignmentShipment }, { assignmentVersion: 1 },
    { parcelCount: 1 }, { courierId: assignmentShipment }, { revokedAt: 'not a date' }, { revokedAt: item.end }, { reason: replacement.reason }]) {
    expect(() => parsePickupReceipt({ ...saved, ...change }, revoke)).toThrow();
  }
});

test('client uses only the current directory, exact cursor and original-key recovery', async () => {
  let current = station.id;
  const calls: string[] = [];
  const client = createPickupDispatch({
    operationsRequest: async (path, parse) => { calls.push(path); return parse({ ...page, items: [], next: null }); },
    pickupAssignmentRequest: async (target, parse, method) => {
      expect(target).toEqual(selection);
      calls.push(method);
      return parse(result);
    },
  }, () => current);
  expect(await client.list({ ...query, after: next })).toEqual({ items: [], next: null });
  expect(calls[0]).toBe('ops/sites/' + station.id + '/pickup-requests?stationVersion=3&limit=1&date=2026-12-07'
    + '&afterRecordedAt=2026-12-06T08%3A00%3A00.123456Z&afterRequestId=' + item.requestId);
  for (const method of ['POST','GET'] as const) expect(await client.assignment(station, attempt, method)).toEqual(receipt);
  expect(() => client.list({ ...query, date: '2026-02-30' })).toThrow();
  expect(() => client.list({ ...query, limit: 26 })).toThrow();
  expect(() => client.assignment({ ...station, version: 4 }, attempt, 'GET')).toThrow();
  current = assignmentId;
  expect(() => client.list(query)).toThrow();
  expect(() => client.assignment(station, attempt, 'POST')).toThrow();
  expect(calls.slice(1)).toEqual(['POST', 'GET']);
});

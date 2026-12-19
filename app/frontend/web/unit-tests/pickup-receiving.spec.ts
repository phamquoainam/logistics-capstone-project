import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import { createPickupClient, matchPickup } from '../src/customer/pickup-receiving';
import type { PickupDetail } from '../src/customer/pickup-receiving';
import { assignmentFixture, assignmentSite as site, assignmentCourier as courierId, assignmentId,
  assignmentShipment as shipmentId, assignmentTime as time } from './fixtures/delivery-assignments';

const id = (suffix: number) => '88888888-8888-4888-8888-' + String(suffix).padStart(12, '0');
const proofId = id(1), key = id(2);
const original = { stationVersion: 3, request: { id: id(3), version: 5 },
  assignment: { id: assignmentId, version: 2 }, attempt: { id: id(4), version: 1 } };
const { stationVersion, ...refs } = original;
const selection = { station: { id: site, version: stationVersion }, ...refs, proofId };
const batch = { selection, courierId, shipmentId, recordedAt: time, expected: 2, scanned: 0 };
const { labels } = assignmentFixture();
function detail(count = 0): PickupDetail {
  return { batch: { ...batch, scanned: count }, canConfirm: true, parcels: labels.map((item, i) => ({
    parcelId: item.parcelId, scanId: i < count ? id(10 + i) : null, observedAt: i < count ? time : null,
  })) };
}
const receipt = { receiptId: id(7), proofId, shipmentId, stationVersion, confirmedAt: time, parcelCount: 2 };
const scan = { scanId: id(10), parcel: { shipmentId, parcelId: labels[0].parcelId }, observedAt: time };
async function setup() {
  const calls: { path: string; init?: RequestInit }[] = [];
  let reply: unknown, status = 200;
  const session = createStaffClient({ now: () => Date.parse(time), lock: async work => work(), fetch: async (url, init) => {
    const path = String(url);
    const system = path.endsWith('/csrf') ? { csrfToken: 'synthetic-pickup-csrf' }
      : path.endsWith('/login') ? { accountId: id(8), accessToken: 'o'.repeat(128), expiresAt: new Date(Date.parse(time) + 900000).toISOString() }
      : path.endsWith('/me') ? { accountId: id(8), displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' } : null;
    if (!system) calls.push({ path, init });
    return Response.json(system ?? reply, { status: system ? 200 : status, headers: { 'Cache-Control': 'no-store' } });
  } }, 'OPERATIONS');
  await session.login('ops@example.invalid', 'synthetic-password');
  return { api: createPickupClient(session.operationsRequest, code => code === 'A' ? site : id(9)), calls,
    respond: (value: unknown, code = 200) => { reply = value; status = code; } };
}

test('queue binds Station and the PostgreSQL cursor, never turns a missing source into an empty page', async () => {
  const { api, respond, calls } = await setup();
  const items = Array.from({ length: 25 }, (_, i) => ({ ...batch, selection: { ...selection, proofId: id(100 + i) } }));
  respond({ items, nextAfter: id(124) });
  expect(await api.page('A')).toEqual({ items, nextAfter: id(124) });
  expect(calls[0].path).toBe('/api/v1/ops/sites/' + site + '/pickup-receiving?limit=25');
  await expect(api.page('B')).rejects.toThrow('RESPONSE_INVALID');
  await expect(api.page('A', id(100))).rejects.toThrow('RESPONSE_INVALID');
  respond({ items: [batch], nextAfter: proofId });
  await expect(api.page('A')).rejects.toThrow('RESPONSE_INVALID');
  respond({ code: 'PICKUP_RECEIVING_UNAVAILABLE' }, 503);
  await expect(api.page('A')).rejects.toMatchObject({ status: 503 });
});

test('reassigned pickup requires the committed ID and version together and the same Courier', async () => {
  const { api, respond } = await setup();
  const latest = detail(2);
  const oldId = id(81);
  for (const assignment of [{ id: oldId, version: 1 }, { id: oldId, version: 2 }, { id: assignmentId, version: 1 }]) {
    respond({ ...latest, batch: { ...latest.batch, selection: { ...selection, assignment } } });
    await expect(api.detail('A', batch)).rejects.toThrow('RESPONSE_INVALID');
  }
  respond({ ...latest, batch: { ...latest.batch, courierId: id(82) } });
  await expect(api.detail('A', batch)).rejects.toThrow('RESPONSE_INVALID');
  respond(latest);
  expect(await api.detail('A', batch)).toEqual(latest);
});

test('detail requires exact selection, valid observation pairs, unique scans and parcels', async () => {
  const { api, respond } = await setup();
  const complete = detail(2);
  respond(complete);
  expect(await api.detail('A', batch)).toEqual(complete);
  for (const wrong of [{ ...complete, canConfirm: 'true' }, { ...complete, address: 'forbidden' },
    { ...complete, batch: { ...complete.batch, selection: { ...selection, request: { ...original.request, version: 6 } } } },
    { ...complete, parcels: complete.parcels.slice(1) }, { ...complete, parcels: [complete.parcels[0], complete.parcels[0]] },
    { ...complete, parcels: complete.parcels.map(item => ({ ...item, scanId: id(10) })) },
    { ...complete, parcels: complete.parcels.map(item => ({ ...item, observedAt: null })) }, { ...complete, batch }]) {
    respond(wrong);
    await expect(api.detail('A', batch)).rejects.toThrow('RESPONSE_INVALID');
  }
});

test('denied, cross-site, partial, duplicate and foreign parcels never submit a command', async () => {
  const { api, calls } = await setup();
  const partial = detail(1);
  expect(matchPickup(partial, labels[0].barcode)).toBe('duplicate');
  expect(matchPickup(partial, labels[1].barcode + 'x')).toBe('invalid');
  expect(matchPickup(partial, assignmentFixture(3).labels[2].barcode)).toBe('unexpected');
  const command = { key, detail: partial };
  await expect(api.submit('A', command, 'confirm')).rejects.toThrow('VALIDATION_FAILED');
  await expect(api.submit('A', { key, detail: { ...detail(2), canConfirm: false } }, 'confirm')).rejects.toThrow('VALIDATION_FAILED');
  await expect(api.submit('B', { key, detail: detail(2) }, 'confirm')).rejects.toThrow('AUTHORITY_REQUIRED');
  await expect(api.submit('A', { ...command, parcelId: labels[0].parcelId }, 'scan', labels[0].barcode)).rejects.toThrow('VALIDATION_FAILED');
  await expect(api.submit('A', { ...command, parcelId: labels[1].parcelId }, 'scan', labels[0].barcode)).rejects.toThrow('VALIDATION_FAILED');
  expect(calls).toHaveLength(0);
});

test('after a scan the same proof must preserve every parcel and previous observation, even after recovery', async () => {
  const { api, respond, calls } = await setup();
  const complete = detail(2);
  const [first, second] = complete.parcels;
  const last = { ...scan, scanId: id(11), parcel: { shipmentId, parcelId: second.parcelId } };
  const progress = { prior: detail(1), scan: last };
  for (const changed of [{ ...first, parcelId: id(85) }, { ...first, scanId: id(86) },
    { ...first, observedAt: new Date(Date.parse(time) + 1000).toISOString() }]) {
    respond({ ...complete, parcels: [changed, second] });
    await expect(api.detail('A', progress)).rejects.toThrow('RESPONSE_INVALID');
  }
  respond({ ...complete, parcels: [first, { ...second, scanId: id(88) }] });
  await expect(api.detail('A', progress)).rejects.toThrow('RESPONSE_INVALID');
  respond(detail(1));
  await expect(api.detail('A', progress)).rejects.toThrow('RESPONSE_INVALID');
  const reordered = { ...complete, parcels: [second, first], canConfirm: false };
  respond(reordered);
  expect(await api.detail('A', progress)).toEqual(reordered);
  expect(await api.detail('A', { prior: detail(), scan })).toEqual(reordered);
  expect(calls.every(c => c.init?.method === 'GET' && c.init.body === undefined)).toBe(true);
});

test('scan uses shared Staff CSRF and key, recovers only the same parcel without resending the label', async () => {
  const { api, calls, respond } = await setup();
  const command = { key, detail: detail(), parcelId: labels[0].parcelId };
  respond({ ...scan, parcel: { ...scan.parcel, parcelId: labels[1].parcelId } });
  await expect(api.submit('A', command, 'scan', labels[0].barcode)).rejects.toThrow('OUTCOME_UNKNOWN');
  respond(scan);
  expect(await api.submit('A', command, 'recover')).toEqual(scan);
  expect(calls.map(c => c.path.split('/').at(-1))).toEqual(['scans', 'recovery']);
  expect(JSON.parse(String(calls[0].init?.body))).toEqual({ ...original, ...labels[0] });
  expect(JSON.parse(String(calls[1].init?.body))).toEqual(original);
  for (const { init } of calls) {
    expect(init?.headers).toMatchObject({ 'Idempotency-Key': key, 'X-CSRF-Token': 'synthetic-pickup-csrf' });
    expect(init?.headers).not.toHaveProperty('Accept');
    expect(init?.headers).not.toHaveProperty('If-Match');
  }
});

test('after reload a receipt lookup uses only the selected station and an exact proof without issuing any writes', async () => {
  const { api, calls, respond } = await setup();
  for (const bad of ['', proofId + '/receipt', '../' + proofId, '00000000-0000-0000-0000-000000000000'])
    await expect(api.receipt('A', bad)).rejects.toThrow('VALIDATION_FAILED');
  expect(calls).toHaveLength(0);
  respond(receipt);
  expect(await api.receipt('A', proofId)).toEqual(receipt);
  expect(calls[0].path).toBe('/api/v1/ops/sites/' + site + '/pickup-receiving/' + proofId + '/receipt');
  for (const change of [{ proofId: id(90) }, { parcelCount: 0 }, { stationVersion: 0 }, { shipmentId: null }, { actor: id(8) }]) {
    respond({ ...receipt, ...change });
    await expect(api.receipt('A', proofId)).rejects.toThrow('RESPONSE_INVALID');
  }
  respond({ code: 'FORBIDDEN' }, 403);
  await expect(api.receipt('B', proofId)).rejects.toMatchObject({ status: 403 });
  expect(calls.every(c => c.init?.method === 'GET' && c.init.body === undefined)).toBe(true);
});

test('confirmation preserves the full set, receipt scope and explicit access denials', async () => {
  const { api, calls, respond } = await setup();
  const command = { key, detail: detail(2) };
  respond(receipt);
  expect(await api.submit('A', command, 'confirm')).toEqual(receipt);
  expect(JSON.parse(String(calls[0].init?.body))).toEqual({ ...original, scanIds: [id(10), id(11)] });
  expect(await api.receipt('A', batch)).toEqual(receipt);
  expect(calls[1].init?.method).toBe('GET');
  for (const change of [{ proofId: id(12) }, { shipmentId: id(13) }, { parcelCount: 1 }, { stationVersion: 2 }]) {
    respond({ ...receipt, ...change });
    await expect(api.receipt('A', batch)).rejects.toThrow('RESPONSE_INVALID');
  }
  respond({ code: 'FORBIDDEN' }, 403);
  await expect(api.submit('A', command, 'recover')).rejects.toMatchObject({ status: 403 });
});

test('Station rejects scans before collection and receipts before the last observed parcel', async () => {
  const { api, respond } = await setup();
  const collected = '2026-12-06T08:00:00.000001Z';
  const observed = '2026-12-06T08:00:00.000002Z';
  const selected = { ...batch, recordedAt: collected };
  const early = { ...detail(1), batch: { ...selected, scanned: 1 } };
  respond(early);
  await expect(api.detail('A', selected)).rejects.toThrow('RESPONSE_INVALID');

  const toScan = { key, detail: { ...detail(), batch: selected }, parcelId: scan.parcel.parcelId };
  respond(scan);
  await expect(api.submit('A', toScan, 'scan', labels[0].barcode)).rejects.toThrow('OUTCOME_UNKNOWN');
  await expect(api.submit('A', toScan, 'recover')).rejects.toThrow('OUTCOME_UNKNOWN');

  const complete = detail(2);
  complete.batch.recordedAt = collected;
  complete.parcels[0].observedAt = observed;
  complete.parcels[1].observedAt = collected;
  respond(complete);
  const command = { key: id(56), detail: await api.detail('A', selected) };
  respond(receipt);
  await expect(api.receipt('A', selected)).rejects.toThrow('RESPONSE_INVALID');
  respond({ ...receipt, confirmedAt: collected });
  await expect(api.submit('A', command, 'confirm')).rejects.toThrow('OUTCOME_UNKNOWN');
  await expect(api.submit('A', command, 'recover')).rejects.toThrow('OUTCOME_UNKNOWN');
  const valid = { ...receipt, confirmedAt: observed };
  respond(valid);
  expect(await api.submit('A', command, 'recover')).toEqual(valid);
});

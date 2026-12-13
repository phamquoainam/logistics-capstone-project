import { expect, test } from '@playwright/test';
import { decodePublicTracking, lookupPublicTracking } from '../src/customer/public-tracking';
import { createCustomerClient } from '../src/customer/client';
import { businessContextsFixture } from '../ui-unit-tests/support/business-fixture';
import { captureEntryProof, hasEntryProof } from '../src/customer/entry-proof';
const reference = 'APT-' + 'a'.repeat(64), shipment = '10000000-0000-4000-8000-000000000002', account = '10000000-0000-4000-8000-000000000001';
const booked = { schemaVersion: 'PUBLIC_TRACKING_1', progress: 'BOOKED', milestones: [{ type: 'BOOKING_CONFIRMED', occurredAt: '2026-12-03T01:00:00Z' }], simulation: true };
test('handover public V2 is a closed coarse projection and never claims departure or delivery', () => {
  const value = { schemaVersion: 'PUBLIC_TRACKING_2', progress: 'HANDOVER_RECORDED', simulation: true, milestones: [...booked.milestones, { type: 'STATION_ACCEPTED', occurredAt: '2026-12-03T02:00:00Z' }, { type: 'HANDOVER_RECORDED', occurredAt: '2026-12-03T03:00:00Z' }] };
  expect(decodePublicTracking(value)).toEqual(value);
  for (const invalid of [{ ...value, schemaVersion: 'PUBLIC_TRACKING_1' }, { ...value, progress: 'IN_TRANSIT' }, { ...value, progress: 'DELIVERED' }, { ...value, siteCode: 'PRIVATE-SITE' }, { ...value, parcelIds: [shipment] }, { ...value, milestones: [...value.milestones, value.milestones[2]] }]) expect(() => decodePublicTracking(invalid)).toThrow();
  expect(decodePublicTracking(booked)).toEqual(booked);
  const activity = { schemaVersion: 'PUBLIC_TRACKING_3', progress: 'MOVEMENT_RECORDED', simulation: true, milestones: [...value.milestones, { type: 'DEPARTURE_RECORDED', occurredAt: '2026-12-03T04:00:00Z' }, { type: 'ARRIVAL_RECORDED', occurredAt: '2026-12-03T05:00:00Z' }, { type: 'RECEIVING_RECORDED', occurredAt: '2026-12-03T06:00:00Z' }] };
  expect(decodePublicTracking(activity)).toEqual(activity);
  const causal = { ...activity, milestones: activity.milestones.map((m, i) => i === 4 ? { ...m, occurredAt: '2026-12-03T03:30:00Z' } : m) };
  expect(decodePublicTracking(causal)).toEqual(causal); // Event clocks do not define retained causal order.
  for (const invalid of [{ ...activity, schemaVersion: 'PUBLIC_TRACKING_2' }, { ...activity, progress: 'AT_HUB' }, { ...activity, progress: 'DELIVERED' }, { ...activity, siteCode: 'PRIVATE' }, { ...activity, milestones: [...activity.milestones, activity.milestones[5]] }, { ...activity, milestones: [activity.milestones[0], activity.milestones[1], { ...activity.milestones[5], type: 'DELIVERED' }] }, { ...activity, milestones: [activity.milestones[0], activity.milestones[1], { ...activity.milestones[5], parcelIds: [shipment] }] }]) expect(() => decodePublicTracking(invalid)).toThrow();
});
test('only an exact public reference survives fragment scrub and never grants Identity proof', () => {
  for (const suffix of ['/recover#' + reference, '/tracking?proof=synthetic#' + reference, '/tracking#proof=synthetic', '/tracking#AP-SIM-' + 'a'.repeat(32)]) {
    let writes = 0; captureEntryProof({ href: 'https://localhost' + suffix }, { replaceState: () => { writes++; } });
    expect(hasEntryProof('recovery')).toBe(false); expect(hasEntryProof('verification')).toBe(false); expect(writes).toBe(1);
  }
  const urls: unknown[] = []; captureEntryProof({ href: 'https://localhost/tracking#' + reference }, { replaceState: (...args) => urls.push(args[2]) });
  expect(urls).toEqual([]); expect(hasEntryProof('recovery')).toBe(false); expect(hasEntryProof('verification')).toBe(false);
});
test('anonymous transport sends only a body reference; no auth/cookie, URL credential or cache', async () => {
  const calls: [string, RequestInit][] = [];
  const value = await lookupPublicTracking(reference, undefined, async (url, init) => { calls.push([String(url), init!]); return Response.json(booked); });
  expect(value).toEqual(booked); expect(calls).toHaveLength(1);
  expect(calls[0][0]).toBe('/api/v1/public/tracking/lookup');
  expect(calls[0][1]).toMatchObject({ credentials: 'omit', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer', method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ reference }) });
});
test('malformed, internal UUID and legacy AP-SIM identifiers never trigger lookup', async () => {
  let calls = 0;
  for (const invalid of ['', shipment, 'AP-SIM-' + shipment.replaceAll('-', ''), 'APT-' + 'a'.repeat(63), reference.toUpperCase()]) {
    await expect(lookupPublicTracking(invalid, undefined, async () => { calls++; return Response.json(booked); })).rejects.toMatchObject({ code: 'LOOKUP_NOT_FOUND' });
  }
  expect(calls).toBe(0);
});
test('unknown lookup, unavailable source and throttling remain distinct without blind retry', async () => {
  for (const [status, code] of [[404, 'LOOKUP_NOT_FOUND'], [503, 'SOURCE_UNAVAILABLE'], [429, 'RATE_LIMITED'], [403, 'SOURCE_UNAVAILABLE']] as const) {
    let calls = 0; await expect(lookupPublicTracking(reference, undefined, async () => { calls++; return new Response('private diagnostics must not surface', { status }); })).rejects.toMatchObject({ code }); expect(calls).toBe(1);
  }
  await expect(lookupPublicTracking(reference, undefined, async () => { throw new Error('private network detail'); })).rejects.toMatchObject({ code: 'SOURCE_UNAVAILABLE' });
});
test('public decoder rejects private fields at envelope and milestone levels', () => {
  for (const key of ['shipmentId', 'stationCode', 'parcelIds', 'podUrl', 'amountVnd', 'organizationId', 'driverId', 'reference']) {
    expect(() => decodePublicTracking({ ...booked, [key]: 'synthetic-private-value' })).toThrow('SOURCE_UNAVAILABLE');
    expect(() => decodePublicTracking({ ...booked, milestones: [{ ...booked.milestones[0], [key]: 'synthetic-private-value' }] })).toThrow('SOURCE_UNAVAILABLE');
  }
});
test('state, exact milestone set, calendar and ordering cannot manufacture transit or delivery', () => {
  for (const value of [{ ...booked, progress: 'DELIVERED' }, { ...booked, milestones: [] }, { ...booked, progress: 'AT_STATION' }, { ...booked, milestones: [booked.milestones[0], booked.milestones[0]] }, { ...booked, milestones: [{ ...booked.milestones[0], occurredAt: '2026-02-30T01:00:00Z' }] }, { ...booked, milestones: [{ ...booked.milestones[0], type: 'MANIFEST_SEALED' }] }]) expect(() => decodePublicTracking(value)).toThrow();
  const station = { ...booked, progress: 'AT_STATION', milestones: [...booked.milestones, { type: 'STATION_ACCEPTED', occurredAt: '2026-12-03T02:00:00Z' }] };
  expect(decodePublicTracking(station)).toEqual(station);
  expect(() => decodePublicTracking({ ...station, milestones: [station.milestones[0], { ...station.milestones[1], occurredAt: '2026-12-02T02:00:00Z' }] })).toThrow();
});

for (const audience of ['PERSONAL', 'BUSINESS'] as const) {
  test(audience + ' accepts a canonical source Station beyond the synthetic allowlist and rejects malformed codes', async () => {
    const parcel = '10000000-0000-4000-8000-000000000003', now = Date.now(), context = businessContextsFixture[0];
    let stationCode = 'STATION-CENTRAL-42';
    const client = createCustomerClient({ lock: work => work(), now: () => now, fetch: async url => {
      const path = String(url);
      if (path.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-csrf' });
      if (path.endsWith('/refresh')) return Response.json({ accountId: account, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() });
      if (path.endsWith('/me')) return Response.json({ accountId: account, displayName: 'Synthetic', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
      return Response.json({ shipmentId: shipment, state: 'AT_STATION', version: 1, parcels: [{ parcelId: parcel, parcelNumber: 1, barcode: 'AP-P-' + parcel.replaceAll('-', ''), state: 'AT_STATION' }], events: [{ id: account, type: 'CARRIER_ACCEPTED_AT_STATION', stationCode, occurredAt: '2026-12-03T01:00:00Z', provenance: 'SIMULATION' }], labelAvailable: true, simulation: true }, { headers: { 'Cache-Control': 'no-store' } });
    } });
    const read = () => audience === 'PERSONAL' ? client.readPilotHandling(shipment) : client.readBusinessHandling(context, shipment);
    try { await client.initialize(); expect((await read()).events[0].stationCode).toBe(stationCode);
      for (const bad of ['', '../PRIVATE', 'a@example.invalid', 'A\nB', 'A'.repeat(33)]) { stationCode = bad; await expect(read()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' }); }
    } finally { client.dispose(); }
  });
  test(audience + ' private reference uses current approved reader only and rejects foreign/private payloads', async () => {
    let response = { reference } as Record<string, unknown>;
    const calls: string[] = [], now = Date.now(), context = businessContextsFixture[0];
    const client = createCustomerClient({ lock: work => work(), now: () => now, fetch: async (url) => {
      const path = String(url);
      if (path.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-csrf' });
      if (path.endsWith('/refresh')) return Response.json({ accountId: account, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() });
      if (path.endsWith('/me')) return Response.json({ accountId: account, displayName: 'Synthetic', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
      calls.push(path); return Response.json(response, { headers: { 'Cache-Control': 'no-store' } });
    } });
    const read = () => audience === 'PERSONAL' ? client.readPilotTrackingReference(shipment) : client.readBusinessTrackingReference(context, shipment);
    try {
      await client.initialize(); expect(await read()).toBe(reference);
      expect(calls).toEqual([audience === 'PERSONAL' ? '/api/v1/customer/shipments/' + shipment + '/tracking-reference' : '/api/v1/merchant-organizations/' + context.organizationId + '/shipments/' + shipment + '/tracking-reference']);
      for (const invalid of [{ reference, ownerId: account }, { reference: 'AP-SIM-' + shipment.replaceAll('-', '') }, { reference: shipment }]) { response = invalid; await expect(read()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' }); }
    } finally { client.dispose(); }
  });
}


const publicDelivery = () => ({ schemaVersion: 'PUBLIC_TRACKING_4', progress: 'DELIVERED', simulation: true, milestones: [
  { type: 'BOOKING_CONFIRMED', occurredAt: '2026-12-03T01:00:00Z' }, { type: 'STATION_ACCEPTED', occurredAt: '2026-12-03T02:00:00Z' },
  { type: 'RECEIVING_RECORDED', occurredAt: '2026-12-03T04:00:00Z' }, { type: 'DELIVERY_CONFIRMED', occurredAt: '2026-12-03T03:59:00Z' },
] });
test('Public4 supports complete-source Delivery with final causal time without changing old projection semantics', async () => {
  const value = publicDelivery(); expect(decodePublicTracking(value)).toEqual(value);
  expect(await lookupPublicTracking(reference, undefined, async () => Response.json(value))).toEqual(value);
  for (const schemaVersion of ['PUBLIC_TRACKING_1', 'PUBLIC_TRACKING_2', 'PUBLIC_TRACKING_3']) expect(() => decodePublicTracking({ ...value, schemaVersion })).toThrow();
});
test('Public4 never claims Delivery from partial transport or inconsistent final milestone/progress', () => {
  const full = publicDelivery(), partial = { ...full, progress: 'MOVEMENT_RECORDED', milestones: full.milestones.slice(0, 3) }; expect(decodePublicTracking(partial)).toEqual(partial);
  for (const value of [{ ...partial, progress: 'DELIVERED' }, { ...full, progress: 'MOVEMENT_RECORDED' }, { ...full, milestones: [...full.milestones, full.milestones[2]] }, { ...full, milestones: [...full.milestones.slice(0, 2), full.milestones[3], full.milestones[2]] }]) expect(() => decodePublicTracking(value)).toThrow();
});
test('public tracking rejects array-wrapped codes instead of coercing them into valid milestones', () => {
  const full = publicDelivery();
  const partial = { ...full, progress: 'MOVEMENT_RECORDED', milestones: full.milestones.slice(0, 3) };
  for (const value of [
    { ...booked, schemaVersion: [booked.schemaVersion] },
    { ...booked, progress: [booked.progress] },
    { ...partial, progress: ['DELIVERED'] },
    { ...partial, milestones: [...partial.milestones, { ...full.milestones[3], type: ['DELIVERY_CONFIRMED'] }] },
  ]) expect(() => decodePublicTracking(value)).toThrow('SOURCE_UNAVAILABLE');
});
test('Public4 rejects prohibited identity, Parcel, POD and financial fields in raw success responses', () => {
  for (const key of ['shipmentId', 'eventId', 'parcelIds', 'siteCode', 'podId', 'podUrl', 'courierId', 'organizationId', 'amountVnd', 'sourcePosition']) {
    expect(() => decodePublicTracking({ ...publicDelivery(), [key]: 'PRIVATE' })).toThrow();
    expect(() => decodePublicTracking({ ...publicDelivery(), milestones: publicDelivery().milestones.map(m => ({ ...m, [key]: 'PRIVATE' })) })).toThrow();
  }
});

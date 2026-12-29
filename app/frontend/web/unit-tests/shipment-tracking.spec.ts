import { test, expect } from '@playwright/test';
import { appendDeliveryPage, decodeAfterSales, decodeLinehaulTimeline, trackingQuery, decodeDeliveryTimeline, deliveryTrackingQuery } from '../src/customer/shipment-tracking';
import { createCustomerClient } from '../src/customer/client';
import { businessContextsFixture } from '../ui-unit-tests/support/business-fixture';
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const shipment = id(2), parcel = id(3), account = id(1);
test('private after-sales preserves repeated attempts and rejects unsupported, foreign or out-of-order facts', () => {
  const events = ['DELIVERY_FAILED', 'REATTEMPT', 'DELIVERY_FAILED', 'HANDBACK', 'RETURNING', 'RETURNED'].map((status, n) =>
    ({ status, parcelId: parcel, occurredAt: '2026-12-04T0' + n + ':00:00Z' }));
  const response = { shipmentId: shipment, events, freightStatus: null };
  expect(decodeAfterSales(response, shipment, [parcel, id(4)])).toEqual(response);
  const cancelled = { ...response, events: [{ ...events[0], status: 'CANCELLED', parcelId: null }], freightStatus: 'CANCELLED' };
  expect(decodeAfterSales(cancelled, shipment, [parcel])).toEqual(cancelled);
  for (const invalid of [{ ...response, shipmentId: id(6) }, { ...response, freightStatus: 'PENDING' },
    { ...response, events: events.slice().reverse() }, { ...response, events: [{ ...events[0], parcelId: id(4) }] },
    { ...response, events: [{ ...events[0], actorId: id(5) }] }, { ...response, events: [{ ...events[0], status: 'UNKNOWN' }] }]) {
    expect(() => decodeAfterSales(invalid, shipment, [parcel])).toThrow('TRACKING_RESPONSE_INVALID');
  }
});
const event = (n = 4) => ({ id: id(n), type: 'HANDOVER_CONFIRMED', occurredAt: '2026-12-04T01:00:00Z', siteCode: 'STATION-A', parcelIds: [parcel] });
const page = () => ({ schemaVersion: 'PRIVATE_LINEHAUL_TRACKING_1', shipmentId: shipment, events: [event()], nextEventId: null });
test('private projection preserves causal order and exact Parcel subsets without whole-Shipment state inference', () => {
  const value = { ...page(), events: [event(), { ...event(5), occurredAt: '2026-12-04T00:59:00Z' }] };
  expect(decodeLinehaulTimeline(value, shipment, [parcel])).toEqual(value);
  expect(trackingQuery(id(4))).toBe('afterEvent=' + id(4) + '&limit=20');
  for (const bad of ['42', '../other', '', '00000000-0000-0000-0000-000000000000']) expect(() => trackingQuery(bad)).toThrow();
  const lifecycle = { ...page(), schemaVersion: 'PRIVATE_LINEHAUL_TRACKING_2', events: [event(), ...['DEPARTED', 'ARRIVED', 'RECEIVING_CONFIRMED'].map((type, n) => ({ ...event(n + 5), type }))] };
  expect(decodeLinehaulTimeline(lifecycle, shipment, [parcel], undefined, 'PRIVATE_LINEHAUL_TRACKING_2')).toEqual(lifecycle);
  expect(trackingQuery(id(4), 'PRIVATE_LINEHAUL_TRACKING_2')).toBe('afterEvent=' + id(4) + '&limit=20&schemaVersion=PRIVATE_LINEHAUL_TRACKING_2');
  expect(() => decodeLinehaulTimeline(lifecycle, shipment, [parcel])).toThrow();
  expect(() => decodeLinehaulTimeline(page(), shipment, [parcel], undefined, 'PRIVATE_LINEHAUL_TRACKING_2')).toThrow();
  for (const type of ['IN_TRANSIT', 'DELIVERED', 'RELEASED']) expect(() => decodeLinehaulTimeline({ ...lifecycle, events: [{ ...event(), type }] }, shipment, [parcel], undefined, 'PRIVATE_LINEHAUL_TRACKING_2')).toThrow();
});
test('foreign Shipment/Parcel, duplicate or extra operational fields never enter the private timeline', () => {
  for (const value of [
    { ...page(), shipmentId: id(99) }, { ...page(), nextPosition: 42 },
    { ...page(), events: [{ ...event(), tripId: id(9) }] },
    { ...page(), events: [{ ...event(), parcelIds: [id(99)] }] },
    { ...page(), events: [{ ...event(), parcelIds: [parcel, parcel] }] },
    { ...page(), events: [event(), event()] },
    { ...page(), events: [{ ...event(), type: 'DELIVERED' }] },
    { ...page(), events: [{ ...event(), siteCode: 'PRIVATE@example.invalid' }] },
    { ...page(), events: [{ ...event(), occurredAt: 'not-a-time' }] },
  ]) expect(() => decodeLinehaulTimeline(value, shipment, [parcel])).toThrow();
});
test('pagination accepts only the last already-disclosed event ID and rejects cursor loops or oversized pages', () => {
  const events = Array.from({ length: 20 }, (_, n) => event(10 + n));
  const value = { ...page(), events, nextEventId: events.at(-1)!.id };
  expect(decodeLinehaulTimeline(value, shipment, [parcel])).toEqual(value);
  for (const invalid of [{ ...page(), nextEventId: id(4) }, { ...value, nextEventId: id(10) }, { ...value, events: [...events, event(40)] }]) expect(() => decodeLinehaulTimeline(invalid, shipment, [parcel])).toThrow();
  expect(() => decodeLinehaulTimeline(page(), shipment, [parcel], id(4))).toThrow();
});
for (const business of [false, true]) test((business ? 'Business' : 'Personal') + ' client uses current session, scoped URL and keeps source failure distinct from a real empty page', async () => {
  let value: unknown = page(), status = 200; const calls: string[] = [], now = Date.now();
  const client = createCustomerClient({ lock: work => work(), now: () => now, fetch: async (url, init) => {
    const path = String(url);
    if (path.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-csrf' });
    if (path.endsWith('/refresh')) return Response.json({ accountId: account, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() });
    if (path.endsWith('/me')) return Response.json({ accountId: account, displayName: 'Synthetic', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer synthetic-access'); calls.push(path); return Response.json(value, { status, headers: { 'Cache-Control': 'no-store' } });
  } });
  const context = businessContextsFixture[0], read = () => business ? client.readBusinessLinehaulTracking(context, shipment, [parcel]) : client.readPersonalLinehaulTracking(shipment, [parcel]);
  try {
    await client.initialize(); expect(await read()).toEqual(page());
    expect(calls[0]).toBe('/api/v1/' + (business ? 'merchant-organizations/' + context.organizationId : 'customer') + '/shipments/' + shipment + '/tracking?limit=20');
    value = { ...page(), schemaVersion: 'PRIVATE_LINEHAUL_TRACKING_2', events: [{ ...event(), type: 'RECEIVING_CONFIRMED' }] };
    const lifecycle = business ? await client.readBusinessLinehaulTracking(context, shipment, [parcel], undefined, 'PRIVATE_LINEHAUL_TRACKING_2') : await client.readPersonalLinehaulTracking(shipment, [parcel], undefined, 'PRIVATE_LINEHAUL_TRACKING_2');
    expect(lifecycle.events[0].type).toBe('RECEIVING_CONFIRMED');
    expect(calls.at(-1)).toContain('schemaVersion=PRIVATE_LINEHAUL_TRACKING_2');
    value = { schemaVersion: 'PRIVATE_DELIVERY_TRACKING_1', shipmentId: shipment, events: [{ id: id(80), type: 'DELIVERED', occurredAt: '2026-12-06T01:00:00Z', parcelIds: [parcel] }], nextEventId: null, completion: { complete: true, anchorEventId: id(80), occurredAt: '2026-12-06T01:00:00Z' } };
    const delivery = () => business ? client.readBusinessDeliveryTracking(context, shipment, [parcel]) : client.readPersonalDeliveryTracking(shipment, [parcel]);
    expect((await delivery()).completion.complete).toBe(true); expect(calls.at(-1)).toContain('schemaVersion=PRIVATE_DELIVERY_TRACKING_1');
    for (const code of [403, 404, 503]) { status = code; value = { code: code === 503 ? 'TRACKING_SOURCE_UNAVAILABLE' : 'RESOURCE_NOT_FOUND' }; await expect(delivery()).rejects.toMatchObject({ status: code }); }
    status = 200;

    value = { ...page(), events: [] }; expect((await read()).events).toEqual([]);
    status = 503; value = { code: 'TRACKING_SOURCE_UNAVAILABLE' }; await expect(read()).rejects.toMatchObject({ status: 503 });
    status = 404; value = { code: 'RESOURCE_NOT_FOUND' }; await expect(read()).rejects.toMatchObject({ status: 404 });
    status = 200; value = { ...page(), shipmentId: id(99) }; await expect(read()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  } finally { client.dispose(); }
});


const deliveryEvent = (n: number, p = parcel) => ({ id: id(n), type: 'DELIVERED', occurredAt: '2026-12-06T01:00:00Z', parcelIds: [p] });
const deliveryPage = () => ({ schemaVersion: 'PRIVATE_DELIVERY_TRACKING_1', shipmentId: shipment, events: [deliveryEvent(80)], nextEventId: null, completion: { complete: false, anchorEventId: null, occurredAt: null } });
test('Delivery response keeps partial scope and anchors all-Parcel success to causal source order under clock skew', () => {
  expect(decodeDeliveryTimeline(deliveryPage(), shipment, [parcel, id(30)]).completion.complete).toBe(false);
  const events = [deliveryEvent(80), { ...deliveryEvent(81, id(30)), occurredAt: '2026-12-06T00:59:00Z' }];
  const all = { ...deliveryPage(), events, completion: { complete: true, anchorEventId: id(81), occurredAt: events[1].occurredAt } };
  expect(decodeDeliveryTimeline(all, shipment, [parcel, id(30)]).events).toEqual(events);
  expect(deliveryTrackingQuery(id(80))).toBe('afterEvent=' + id(80) + '&limit=20&schemaVersion=PRIVATE_DELIVERY_TRACKING_1');
  expect(() => decodeLinehaulTimeline(all, shipment, [parcel, id(30)])).toThrow();
});
test('Delivery response rejects foreign bindings, POD fields, duplicate Parcel success and contradictory whole completion', () => {
  for (const v of [
    { ...deliveryPage(), shipmentId: id(99) }, { ...deliveryPage(), nextPosition: 2 },
    { ...deliveryPage(), events: [{ ...deliveryEvent(80), podId: id(90) }] },
    { ...deliveryPage(), events: [deliveryEvent(80, id(99))] }, { ...deliveryPage(), events: [deliveryEvent(80), deliveryEvent(81)] },
    { ...deliveryPage(), events: [{ ...deliveryEvent(80), siteCode: 'PRIVATE' }] },
    { ...deliveryPage(), completion: { complete: true, anchorEventId: id(80), occurredAt: '2026-12-06T01:00:00Z' } },
    { ...deliveryPage(), completion: { complete: false, anchorEventId: id(80), occurredAt: null } },
  ]) expect(() => decodeDeliveryTimeline(v, shipment, [parcel, id(30)])).toThrow();
  expect(() => decodeDeliveryTimeline(deliveryPage(), shipment, [parcel])).toThrow();
});
test('Delivery paging has its own event UUID space, validates all-Parcel summaries independently of page size and rejects loops', () => {
  const parcels = Array.from({ length: 21 }, (_, n) => id(200 + n));
  const events = parcels.map((p, n) => deliveryEvent(300 + n, p)), completion = { complete: true, anchorEventId: id(320), occurredAt: events[20].occurredAt };
  const first = { ...deliveryPage(), events: events.slice(0, 20), nextEventId: id(319), completion };
  expect(decodeDeliveryTimeline(first, shipment, parcels).nextEventId).toBe(id(319));
  expect(decodeDeliveryTimeline({ ...deliveryPage(), events: events.slice(20), completion }, shipment, parcels, id(319)).events).toHaveLength(1);
  expect(() => decodeDeliveryTimeline(first, shipment, parcels, id(300))).toThrow();
  expect(() => decodeDeliveryTimeline({ ...first, nextEventId: id(300) }, shipment, parcels)).toThrow();
});

test('private tracking rejects normalized calendar dates but preserves valid UTC precision', () => {
  for (const occurredAt of ['2026-02-29T18:21:30Z', '2026-04-31T00:00:00Z', '2026-06-02T24:00:00Z']) {
    const bad = { ...page(), events: [{ ...event(), occurredAt }] };
    expect(() => decodeLinehaulTimeline(bad, shipment, [parcel])).toThrow('TRACKING_RESPONSE_INVALID');
    const delivery = { ...deliveryPage(), events: [{ ...deliveryEvent(80), occurredAt }] };
    expect(() => decodeDeliveryTimeline(delivery, shipment, [parcel, id(30)])).toThrow('TRACKING_RESPONSE_INVALID');
  }
  const occurredAt = '2024-02-29T23:59:59.123456789Z';
  const valid = { ...page(), events: [{ ...event(), occurredAt }] };
  expect(decodeLinehaulTimeline(valid, shipment, [parcel]).events[0].occurredAt).toBe(occurredAt);
});

test('a nonempty final Delivery page requires the last original event as completion anchor', () => {
  const parcels = Array.from({ length: 21 }, (_, n) => id(200 + n));
  const last = deliveryEvent(320, parcels[20]);
  const completion = { complete: true, anchorEventId: id(999), occurredAt: last.occurredAt };
  const response = { ...deliveryPage(), events: [last], completion };
  expect(() => decodeDeliveryTimeline(response, shipment, parcels, id(319))).toThrow('TRACKING_RESPONSE_INVALID');
  const more = { ...response, events: parcels.slice(0, 20).map((p, i) => deliveryEvent(300 + i, p)), nextEventId: id(319) };
  expect(() => decodeDeliveryTimeline(more, shipment, parcels.slice(0, 20))).toThrow('TRACKING_RESPONSE_INVALID');
  expect(() => decodeDeliveryTimeline({ ...more, completion: { ...completion, occurredAt: '2026-02-30T00:00:00Z' } }, shipment, parcels)).toThrow();
});

test('Delivery pages reconcile the full Parcel set with the latest authoritative summary', () => {
  const parcels = Array.from({ length: 22 }, (_, n) => id(200 + n));
  const events = parcels.map((p, n) => deliveryEvent(300 + n, p));
  const last = events[21];
  const completion = { complete: true, anchorEventId: last.id, occurredAt: last.occurredAt };
  const start = { ...deliveryPage(), events: events.slice(0, 20), nextEventId: events[19].id };
  const first = decodeDeliveryTimeline(start, shipment, parcels);
  const final = (tail: typeof events, summary: unknown = deliveryPage().completion) =>
    decodeDeliveryTimeline({ ...deliveryPage(), events: tail, completion: summary }, shipment, parcels, start.nextEventId);
  const complete = final(events.slice(20), completion);
  expect(appendDeliveryPage(first, complete, parcels.length).events).toEqual(events);
  expect(appendDeliveryPage(first, final([events[20]]), parcels.length).completion.complete).toBe(false);
  expect(() => appendDeliveryPage(first, final([last], completion), parcels.length)).toThrow();
  expect(() => appendDeliveryPage(first, final(events.slice(20)), parcels.length)).toThrow();
  expect(() => appendDeliveryPage(first, final([events[0], last], completion), parcels.length)).toThrow();
  const full = decodeDeliveryTimeline({ ...start, completion }, shipment, parcels);
  expect(appendDeliveryPage(full, complete, parcels.length).events).toEqual(events);
  expect(() => appendDeliveryPage(full, final([events[20]]), parcels.length)).toThrow();
  expect(() => appendDeliveryPage(full, final([]), parcels.length)).toThrow();
});

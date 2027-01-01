import { test, expect } from '@playwright/test';
import { createCustomerClient } from '../src/customer/client';

const owner = '10000000-0000-4000-8000-000000000001', draftId = '10000000-0000-4000-8000-000000000002', quoteId = '10000000-0000-4000-8000-000000000003', shipmentId = '10000000-0000-4000-8000-000000000004', key = '10000000-0000-4000-8000-000000000010';
const now = Date.parse('2026-11-02T00:00:00Z');
const contact = { name: 'Synthetic contact', phone: '+84901234567', address: { country: 'VN', administrativeArea: 'Synthetic area', locality: 'Synthetic locality', addressLine: 'Synthetic street' } };
const parcel = { description: 'Ordinary synthetic box', quantity: 1, weightGrams: 501, lengthMm: 100, widthMm: 100, heightMm: 100, declaredValueVnd: 0 };
const quote = { id: quoteId, accountId: owner, draftId, draftVersion: 1, tariffVersion: 'ARGO-ROAD-TARIFF-1', route: { datasetVersion: 'ARGO-SIM-COVERAGE-1', originCode: 'SIM-A1', destinationCode: 'SIM-A2', classification: 'INTRA', dropOffCode: 'SIM-DROP-A1' }, parcels: [{ weightGrams: 501, lengthMm: 100, widthMm: 100, heightMm: 100 }], feeLines: [{ parcelNumber: 1, actualGrams: 501, chargeableGrams: 1000, feeVnd: 28000 }], totalVnd: 28000, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE', createdAt: new Date(now).toISOString(), expiresAt: new Date(now + 900000).toISOString(), consumedBy: null as string | null };
const booked = { simulation: true, shipment: { id: shipmentId, accountId: owner, code: 'AP-SIM-' + shipmentId.replaceAll('-', ''), draftId, draftVersion: 1, bookingState: 'CONFIRMED', carrierState: 'NOT_ACCEPTED', input: { reference: null, instructions: null, sender: contact, recipient: contact, parcels: [parcel] }, quote: { ...quote, consumedBy: shipmentId }, totalVnd: 28000, createdAt: new Date(now).toISOString(), parcels: [{ id: key, parcelNumber: 1, facts: parcel }] }, obligation: { id: key, accountId: owner, shipmentId, quoteId, amountVnd: 28000, currency: 'VND', state: 'UNPAID', payer: 'SENDER', method: 'CASH_ON_HANDOVER', policyVersion: 'BR13-LOCAL-PILOT-01', createdAt: new Date(now).toISOString() } };
const management = { schemaVersion: 'PERSONAL_MANAGEMENT_1', generatedAt: new Date(now).toISOString(), timeZone: 'Asia/Ho_Chi_Minh', summary: { totalShipments: '1', waitingForHandover: '1', atStation: '0' }, total: '1', page: 0, size: 20, hasNext: false, items: [{ record: booked, status: 'WAITING_FOR_HANDOVER' }] };
function fixture(handler: (path: string, init: RequestInit) => Response | Promise<Response>) {
  const calls: { path: string; init: RequestInit }[] = [];
  const fetcher: typeof fetch = async (input, init = {}) => { const path = String(input); calls.push({ path, init }); if (path.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-challenge' }); if (path.endsWith('/refresh')) return Response.json({ accountId: owner, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() }); if (path.endsWith('/me')) return Response.json({ accountId: owner, displayName: 'Synthetic Customer', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 }); return handler(path, init); };
  return { client: createCustomerClient({ fetch: fetcher, lock: work => work(), now: () => now }), calls };
}
test('management read preserves query intent and never sends owner or mutation authority', async () => {
  const f = fixture(() => Response.json(management)); await f.client.initialize(); const result = await f.client.listPersonalManagement(new URLSearchParams({ recipient: 'Synthetic contact', obligation: 'UNPAID' })); expect(result.total).toBe('1'); const call = f.calls.at(-1)!; expect(call.init.method).toBe('GET'); expect(new URL(call.path, 'https://example.invalid').searchParams.get('view')).toBe('management'); expect(call.init.body).toBeUndefined();
});
test('management decoder rejects inconsistent KPI money ownership or page results', async () => {
  for (const value of [{ ...management, summary: { ...management.summary, totalShipments: '2' } }, { ...management, hasNext: true }, { ...management, total: '2' }, { ...management, items: [{ ...management.items[0], status: 'DELIVERED' }] }, { ...management, items: [{ ...management.items[0], record: { ...booked, shipment: { ...booked.shipment, accountId: key } } }] }]) {
    const f = fixture(() => Response.json(value)); await f.client.initialize(); await expect(f.client.listPersonalManagement(new URLSearchParams())).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  }
});
test('management rejects duplicate and foreign owner selectors before network access', async () => {
  const f = fixture(() => Response.json(management)); await f.client.initialize(); const before = f.calls.length;
  for (const query of ['ownerId=foreign', 'status=AT_STATION&status=WAITING_FOR_HANDOVER', 'organizationId=foreign']) await expect(f.client.listPersonalManagement(new URLSearchParams(query))).rejects.toMatchObject({ code: 'VALIDATION_FAILED' }); expect(f.calls.length).toBe(before);
});
test('pilot requests send scope-safe intent and version/key headers without prices or owner', async () => {
  const f = fixture(() => Response.json({ quote, usable: true, serverTime: new Date(now).toISOString() }, { status: 201 })); await f.client.initialize(); expect((await f.client.createPilotQuote(draftId, 1, 'SIM-A1', 'SIM-A2', true, key)).quote.totalVnd).toBe(28000); const call = f.calls.find(v => v.path.endsWith('/quotes'))!; expect(JSON.parse(String(call.init.body))).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2', ordinaryGoodsConfirmed: true }); expect(call.init.headers).toMatchObject({ Authorization: 'Bearer synthetic-access', 'X-CSRF-Token': 'synthetic-challenge', 'If-Match': '"v1"', 'Idempotency-Key': key });
});
test('pilot quote rejects foreign owners fee mismatch and incorrect server binding', async () => {
  for (const invalid of [{ ...quote, accountId: draftId }, { ...quote, totalVnd: 1 }, { ...quote, feeLines: [{ ...quote.feeLines[0], feeVnd: 0.5 }] }]) { const f = fixture(() => Response.json({ quote: invalid, usable: true, serverTime: new Date(now).toISOString() })); await f.client.initialize(); await expect(f.client.readPilotQuote(quoteId)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' }); }
});
test('pilot shipment accepts only matched immutable UNPAID obligation and no carrier acceptance', async () => {
  const f = fixture(() => Response.json(booked, { headers: { ETag: '"v1"' } })); await f.client.initialize(); expect((await f.client.readPilotShipment(shipmentId)).obligation.state).toBe('UNPAID'); for (const invalid of [{ ...booked, obligation: { ...booked.obligation, state: 'PAID' } }, { ...booked, obligation: { ...booked.obligation, amountVnd: 1 } }, { ...booked, shipment: { ...booked.shipment, carrierState: 'DELIVERED' } }, { ...booked, simulation: false }]) { const bad = fixture(() => Response.json(invalid, { headers: { ETag: '"v1"' } })); await bad.client.initialize(); await expect(bad.client.readPilotShipment(shipmentId)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' }); }
});
test('pilot unknown booking never retries POST and receipt does not fabricate payment', async () => {
  let writes = 0; const f = fixture((_path, init) => { if (init.method === 'POST') { writes++; throw new Error('synthetic lost reply'); } return Response.json({ targetId: shipmentId, outcome: 'COMMITTED' }); }); await f.client.initialize(); await expect(f.client.confirmPilotBooking(draftId, 1, quoteId, key)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' }); expect(await f.client.pilotBookingReceipt(key)).toEqual({ targetId: shipmentId }); expect(writes).toBe(1);
});

test('Personal requires distinct Parcel IDs even when the measurements and fees are identical', async () => {
  const view = structuredClone(booked);
  const { shipment, obligation } = view;
  shipment.input.parcels.push({ ...parcel });
  shipment.quote.parcels.push({ ...shipment.quote.parcels[0] });
  shipment.quote.feeLines.push({ ...shipment.quote.feeLines[0], parcelNumber: 2 });
  shipment.quote.totalVnd *= 2;
  shipment.totalVnd *= 2;
  obligation.amountVnd *= 2;
  shipment.parcels.push({ ...shipment.parcels[0], parcelNumber: 2, id: '10000000-0000-4000-8000-000000000099' });
  const f = fixture(() => Response.json(view, { headers: { ETag: '"v1"' } }));
  await f.client.initialize();
  expect((await f.client.readPilotShipment(shipmentId)).shipment.parcels).toHaveLength(2);
  const original = shipment.parcels[1].facts;
  shipment.parcels[1].facts = Object.assign({}, original, { unexpected: true });
  await expect(f.client.readPilotShipment(shipmentId)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  shipment.parcels[1].facts = original;
  shipment.parcels[1].id = shipment.parcels[0].id;
  await expect(f.client.readPilotShipment(shipmentId)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
});

const pickupShipment = { ...booked.shipment, quote: { ...booked.shipment.quote,
  route: { ...quote.route, dropOffCode: null } } } as import('../src/customer/client').PilotShipment;
const pickupStatus = { version: 1, changeAllowed: true, cancelled: false, recordedAt: '2026-11-02T01:00:00Z',
  startsAt: '2026-11-03T02:00:00Z', endsAt: '2026-11-03T03:00:00Z', zoneId: 'Asia/Ho_Chi_Minh' };
const privateHeaders = { 'Cache-Control': 'no-store', ETag: '"v1"' };

test('sender proposes a replacement without changing the request or reporting it as rescheduled', async () => {
  const status = { ...pickupStatus, changeAllowed: false, recovery: 'AVAILABLE' };
  const receipt = { operation: 'CONSENT', version: 1, recordedAt: pickupStatus.recordedAt };
  const slot = { ...pickupStatus, slotId: key, slotVersion: 2 };
  let value: unknown = status;
  const f = fixture(() => Response.json(value, { headers: privateHeaders }));
  await f.client.initialize();
  expect(await f.client.readPickupStatus(pickupShipment)).toEqual(status);
  value = receipt;
  const edit = { expected: 1, key, slot, consent: true };
  expect((await f.client.changePickup(pickupShipment, edit)).version).toBe(1);
  expect(f.calls.at(-1)?.path).toMatch(/\/pickup\/consent$/);
  value = { ...receipt, operation: 'RESCHEDULE', version: 2 };
  await expect(f.client.changePickup(pickupShipment, edit)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
});

test('pickup status requires a private, consistent current revision and no extra disclosure', async () => {
  for (const [value, headers] of [
    [pickupStatus, { ...privateHeaders, ETag: '"v2"' }],
    [pickupStatus, { ...privateHeaders, 'Cache-Control': 'public' }],
    [{ ...pickupStatus, cancelled: true }, privateHeaders],
    [{ ...pickupStatus, recovery: 'AVAILABLE' }, privateHeaders],
    [{ ...pickupStatus, recovery: 'EXPIRED', changeAllowed: false }, privateHeaders],
    [{ ...pickupStatus, stationId: key }, privateHeaders],
    [{ ...pickupStatus, endsAt: pickupStatus.startsAt }, privateHeaders],
    [{ ...pickupStatus, zoneId: 'no/such/timezone' }, privateHeaders],
  ] as const) {
    const f = fixture(() => Response.json(value, { headers }));
    await f.client.initialize();
    await expect(f.client.readPickupStatus(pickupShipment)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  }
});

test('pickup change rejects foreign ownership, drop-off or stale input before sending', async () => {
  const f = fixture(() => Response.json({}));
  await f.client.initialize();
  const count = f.calls.length;
  await expect(f.client.changePickup({ ...pickupShipment, accountId: key }, { key, expected: 1 }))
    .rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  await expect(f.client.changePickup({ ...pickupShipment, quote: { ...pickupShipment.quote, route: quote.route } },
    { key, expected: 1 })).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  await expect(f.client.readPickupAlternatives(pickupShipment, 0, 0)).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  expect(f.calls).toHaveLength(count);
});

test('pickup change never trusts a mismatched, cacheable or incomplete receipt', async () => {
  const receipt = { version: 2, operation: 'CANCEL', recordedAt: pickupStatus.recordedAt };
  for (const value of [{ ...receipt, version: 1 }, { ...receipt, operation: 'RESCHEDULE' },
    { ...receipt, recordedAt: null }, { ...receipt, actor: key }, receipt]) {
    const f = fixture(() => Response.json(value, { headers: value === receipt ? {} : privateHeaders }));
    await f.client.initialize();
    await expect(f.client.changePickup(pickupShipment, { key, expected: 1 })).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
    expect(f.calls.filter(call => call.path.endsWith('/cancel'))).toHaveLength(1);
  }
});

for (const pickup of [true, false]) test('Personal COD binds the server amount for ' + (pickup ? 'Pickup' : 'Drop-off'), async () => {
  const time = { startsAt: '2026-11-03T00:00:00Z', endsAt: '2026-11-03T01:00:00Z', zoneId: 'Asia/Ho_Chi_Minh' };
  const choice = { slotId: shipmentId, slotVersion: 2 };
  const { client } = fixture((_path, init) => {
    expect(JSON.parse(init.body as string)).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2',
      ordinaryGoodsConfirmed: true, ...(pickup ? { pickup: choice } : {}), codAmountVnd: 5_000_000 });
    return Response.json({ quote: pickup ? { ...quote, route: { ...quote.route, dropOffCode: null } } : quote,
      usable: true, serverTime: quote.createdAt, ...(pickup ? { pickup: { ...time, surchargeVnd: 0 } } : {}),
      codAmountVnd: 5_000_000 });
  });
  try {
    await client.initialize();
    const send = (cash: number) => client.createPilotQuote(draftId, 1, 'SIM-A1', 'SIM-A2', true, key,
      pickup ? { ...time, ...choice } : undefined, undefined, cash);
    for (const invalid of [0, 1.5, 5_000_001]) await expect(send(invalid)).rejects.toThrow('VALIDATION_FAILED');
    const result = await send(5_000_000);
    expect(result.codAmountVnd).toBe(5_000_000);
    expect(result.quote.totalVnd).toBe(quote.totalVnd);
  } finally { client.dispose(); }
});

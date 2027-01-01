import { expect, test } from '@playwright/test';
import { createCustomerClient } from '../src/customer/client';
import type { BusinessPreparation } from '../src/customer/client';
import { businessContextsFixture } from '../ui-unit-tests/support/business-fixture';
const context = businessContextsFixture[0], account = '10000000-0000-4000-8000-000000000001', id = '10000000-0000-4000-8000-000000000002', qid = '10000000-0000-4000-8000-000000000003', sid = '10000000-0000-4000-8000-000000000004', key = '10000000-0000-4000-8000-000000000005';
const contact = { name: 'Synthetic contact', phone: '+84901234567', address: { country: 'VN', administrativeArea: 'Synthetic area', locality: 'Synthetic locality', addressLine: 'Synthetic street' } }, parcel = { description: 'Synthetic parcel', quantity: 1, weightGrams: 500, lengthMm: 100, widthMm: 100, heightMm: 100, declaredValueVnd: 0 }, input = { reference: null, instructions: null, sender: contact, recipient: contact, parcels: [parcel] };
const draft: BusinessPreparation = { id, organizationId: context.organizationId, facilityId: null, creatorAccountId: account, state: 'DRAFT', preparationState: 'DRAFT', version: 1, input, sourceChannel: null, sourceOrderReference: null, createdAt: '2026-11-13T00:00:00Z', updatedAt: '2026-11-13T00:00:00Z', allowedActions: ['UPDATE', 'ARCHIVE'] };
const quote = { id: qid, organizationId: context.organizationId, facilityId: null, creatorAccountId: account, preparationId: id, preparationVersion: 1, contractId: key, contractVersion: 1, tariffVersion: 'ARGO-ROAD-TARIFF-1', route: { datasetVersion: 'ARGO-SIM-COVERAGE-1', originCode: 'SIM-A1', destinationCode: 'SIM-A2', classification: 'INTRA', dropOffCode: 'SIM-DROP-A1' }, parcels: [{ weightGrams: 500, lengthMm: 100, widthMm: 100, heightMm: 100 }], feeLines: [{ parcelNumber: 1, actualGrams: 500, chargeableGrams: 500, feeVnd: 25000 }], totalVnd: 25000, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE', createdAt: '2026-11-13T00:00:00Z', expiresAt: '2026-11-13T00:15:00Z', consumedBy: null };
const view = { simulation: true, shipment: { id: sid, organizationId: context.organizationId, facilityId: null, creatorAccountId: account, code: 'AP-SIM-' + sid.replaceAll('-', ''), preparationId: id, preparationVersion: 1, bookingState: 'CONFIRMED', carrierState: 'NOT_ACCEPTED', input, quote: { ...quote, consumedBy: sid }, totalVnd: 25000, createdAt: quote.createdAt, parcels: [{ id: key, parcelNumber: 1, facts: parcel }] }, obligation: { id: key, organizationId: context.organizationId, facilityId: null, shipmentId: sid, quoteId: qid, amountVnd: 25000, currency: 'VND', state: 'UNPAID', payer: 'SENDER', method: 'CASH_ON_HANDOVER', policyVersion: 'BR13-BUSINESS-LOCAL-01', createdAt: quote.createdAt } };
function harness(handle: (path: string, init: RequestInit) => Promise<Response>) { const now = Date.now(); return createCustomerClient({ lock: work => work(), now: () => now, fetch: async (path, init = {}) => { const value = String(path); if (value.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-csrf' }); if (value.endsWith('/refresh')) return Response.json({ accountId: account, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() }); if (value.endsWith('/me')) return Response.json({ accountId: account, displayName: 'Synthetic', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 }); return handle(value, init); } }); }
const reply = (body: unknown) => Response.json(body, { headers: { 'Cache-Control': 'no-store', ETag: '"v1"' } });
test('Business Quote and Booking bind organization route current version CSRF and idempotency without caller prices', async () => {
  let posts = 0; const client = harness(async (path, init) => { expect(path).toContain('/merchant-organizations/' + context.organizationId + '/shipment-preparations/' + id); expect(init.headers).toMatchObject({ 'Idempotency-Key': key, 'If-Match': '"v1"', 'X-CSRF-Token': 'synthetic-csrf' }); posts++; const body = JSON.parse(init.body as string); if (path.endsWith('/quotes')) { expect(body).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2', ordinaryGoodsConfirmed: true }); return reply({ quote, usable: true, serverTime: quote.createdAt }); } expect(body).toEqual({ quoteId: qid }); return reply(view); });
  try { await client.initialize(); expect((await client.createBusinessQuote(context, draft, 'SIM-A1', 'SIM-A2', true, key)).quote.organizationId).toBe(context.organizationId); expect((await client.confirmBusinessBooking(context, draft, qid, key)).obligation.state).toBe('UNPAID'); expect(posts).toBe(2); } finally { client.dispose(); }
});
test('malformed successful Business writes are uncertain and cannot invent success across organization or money bindings', async () => {
  for (const bad of [{ ...view, shipment: { ...view.shipment, organizationId: businessContextsFixture[1].organizationId } }, { ...view, obligation: { ...view.obligation, amountVnd: 1 } }, { ...view, shipment: { ...view.shipment, quote: { ...view.shipment.quote, consumedBy: null } } }]) {
    let calls = 0; const client = harness(async () => { calls++; return reply(bad); }); try { await client.initialize(); await expect(client.confirmBusinessBooking(context, draft, qid, key)).rejects.toThrow('OUTCOME_UNKNOWN'); expect(calls).toBe(1); } finally { client.dispose(); }
  }
});
test('Business reads reject mixed ownership and Personal quote fields', async () => {
  const client = harness(async path => path.includes('shipping-quotes') ? reply({ quote: { ...quote, accountId: account }, usable: true, serverTime: quote.createdAt }) : reply({ ...view, shipment: { ...view.shipment, organizationId: businessContextsFixture[1].organizationId } }));
  try { await client.initialize(); await expect(client.readBusinessQuote(context, qid)).rejects.toThrow('RESPONSE_INVALID'); await expect(client.readBusinessShipment(context, sid)).rejects.toThrow('RESPONSE_INVALID'); } finally { client.dispose(); }
});
test('Business receipt lookup uses a read only purpose bound route and never retries an unknown Booking', async () => {
  const paths: string[] = []; const client = harness(async (path, init) => { paths.push(String(init.method ?? 'GET') + ' ' + path); if (path.endsWith('/bookings')) throw new Error('synthetic lost response'); return reply({ targetId: sid, outcome: 'COMMITTED' }); });
  try { await client.initialize(); await expect(client.confirmBusinessBooking(context, draft, qid, key)).rejects.toThrow('OUTCOME_UNKNOWN'); expect((await client.businessShippingReceipt(context, 'booking', key)).targetId).toBe(sid); expect(paths).toEqual(['POST /api/v1/merchant-organizations/' + context.organizationId + '/shipment-preparations/' + id + '/bookings', 'GET /api/v1/merchant-organizations/' + context.organizationId + '/shipping-booking-receipts/' + key]); } finally { client.dispose(); }
});

test('Business COD is confirmed by the server on Quote only, with freight unchanged', async () => {
  let writes = 0;
  const client = harness(async (path, init) => {
    const body = JSON.parse(init.body as string);
    writes++;
    if (path.endsWith('/quotes')) {
      expect(body).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2', ordinaryGoodsConfirmed: true, codAmountVnd: 125000 });
      return reply({ quote, usable: true, serverTime: quote.createdAt, codAmountVnd: 125000 });
    }
    expect(body).toEqual({ quoteId: qid });
    return reply(view);
  });
  try {
    await client.initialize();
    for (const invalid of [0, -1, 0.25, Number.MAX_SAFE_INTEGER + 1]) {
      await expect(client.createBusinessQuote(context, draft, 'SIM-A1', 'SIM-A2', true, key, invalid)).rejects.toThrow('VALIDATION_FAILED');
    }
    const result = await client.createBusinessQuote(context, draft, 'SIM-A1', 'SIM-A2', true, key, 125000);
    expect(result.codAmountVnd).toBe(125000);
    expect(result.quote.totalVnd).toBe(25000);
    expect((await client.confirmBusinessBooking(context, draft, qid, key)).obligation.state).toBe('UNPAID');
    expect(writes).toBe(2);
  } finally { client.dispose(); }
});
test('Business COD never assumes the requested amount after an inconsistent Quote response', async () => {
  for (const codAmountVnd of [undefined, null, '125000', 125001, 0]) {
    const client = harness(async () => reply({ quote, usable: true, serverTime: quote.createdAt, codAmountVnd }));
    try {
      await client.initialize();
      await expect(client.createBusinessQuote(context, draft, 'SIM-A1', 'SIM-A2', true, key, 125000)).rejects.toThrow('OUTCOME_UNKNOWN');
    } finally { client.dispose(); }
  }
});

test('Merchant keeps COD and the selected Pickup slot in one quote', async () => {
  const time = { startsAt: '2026-11-14T00:00:00Z', endsAt: '2026-11-14T01:00:00Z', zoneId: 'Asia/Ho_Chi_Minh' };
  const slot = { slotId: sid, slotVersion: 2 };
  const client = harness(async (_path, init) => {
    expect(JSON.parse(init.body as string)).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2',
      ordinaryGoodsConfirmed: true, pickup: slot, codAmountVnd: 10_000_000 });
    return reply({ quote: { ...quote, route: { ...quote.route, dropOffCode: null } },
      usable: true, serverTime: quote.createdAt, pickup: { ...time, surchargeVnd: 0 }, codAmountVnd: 10_000_000 });
  });
  try {
    await client.initialize();
    const send = (cash: number) => client.createBusinessQuote(context, draft, 'SIM-A1', 'SIM-A2', true, key,
      { ...time, ...slot }, undefined, cash);
    await expect(send(10_000_001)).rejects.toThrow('VALIDATION_FAILED');
    const result = await send(10_000_000);
    expect(result.pickup?.startsAt).toBe(time.startsAt);
    expect(result.codAmountVnd).toBe(10_000_000);
    expect(result.quote.totalVnd).toBe(quote.totalVnd);
  } finally { client.dispose(); }
});

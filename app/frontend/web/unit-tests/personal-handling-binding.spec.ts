import { expect, test } from '@playwright/test';
import { handlingMatchesShipment } from '../src/customer/shipment-management';
import type { PilotHandling } from '../src/customer/client';

const shipment = { id: '00000000-0000-4000-8000-000000000001',
  parcels: [{ id: '00000000-0000-4000-8000-000000000002' }, { id: '00000000-0000-4000-8000-000000000003' }],
  quote: { route: { dropOffCode: null as string | null } } };
function handling(): PilotHandling {
  return { shipmentId: shipment.id, state: 'AT_STATION', version: 1,
    parcels: shipment.parcels.map((p, i) => ({ parcelId: p.id, parcelNumber: i + 1,
      barcode: 'AP-P-' + p.id.replaceAll('-', ''), state: 'AT_STATION' })),
    events: [{ id: '00000000-0000-4000-8000-000000000004', type: 'CARRIER_ACCEPTED_AT_STATION',
      stationCode: 'SIM-DROP-A1', occurredAt: '2026-12-23T05:43:41Z', provenance: 'SIMULATION' }],
    labelAvailable: true, simulation: true };
}

test('Pickup keeps null booked Drop-off and displays the authoritative Station receipt event', () => {
  expect(handlingMatchesShipment(handling(), shipment)).toBe(true);
  expect(shipment.quote.route.dropOffCode).toBeNull();
});
test('Drop-off still rejects a different receiving Station', () => {
  expect(handlingMatchesShipment(handling(), { ...shipment, quote: { route: { dropOffCode: 'SIM-DROP-A2' } } })).toBe(false);
  expect(handlingMatchesShipment(handling(), { ...shipment, quote: { route: { dropOffCode: 'SIM-DROP-A1' } } })).toBe(true);
});
test('Pickup rejects another Shipment even if its two Parcels match', () => {
  const value = handling(); value.shipmentId = value.events[0].id;
  expect(handlingMatchesShipment(value, shipment)).toBe(false);
});
test('Pickup rejects missing, additional, foreign or repeated Parcel bindings', () => {
  const missing = handling(); missing.parcels.pop();
  const extra = handling(); extra.parcels.push(extra.parcels[0]);
  const wrong = handling(); wrong.parcels[1].parcelId = wrong.events[0].id;
  const repeated = handling(); repeated.parcels[1].parcelId = repeated.parcels[0].parcelId;
  for (const value of [missing, extra, wrong, repeated]) expect(handlingMatchesShipment(value, shipment)).toBe(false);
});
test('Waiting Pickup does not invent an acceptance event', () => {
  const waiting = handling(); waiting.state = 'WAITING_FOR_HANDOVER'; waiting.version = 0;
  waiting.events = []; waiting.parcels.forEach(p => { p.state = 'NOT_ACCEPTED'; });
  expect(handlingMatchesShipment(waiting, shipment)).toBe(true);
  expect(waiting.events).toEqual([]);
});

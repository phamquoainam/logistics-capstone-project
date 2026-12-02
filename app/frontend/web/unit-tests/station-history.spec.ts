import { test, expect } from '@playwright/test';
import { parseIntakeHistory } from '../src/customer/station-history';

const actor = '10000000-0000-4000-8000-000000000001', shipment = '10000000-0000-4000-8000-000000000002', parcel = '10000000-0000-4000-8000-000000000003', scan = '10000000-0000-4000-8000-000000000004', acceptance = '10000000-0000-4000-8000-000000000005', code = 'SIM-DROP-A1';
const detail = { receipt: { operation: 'ACCEPT', targetId: acceptance, shipmentId: shipment, outcome: 'COMMITTED' }, actorId: actor, occurredAt: '2026-12-02T00:00:00Z', parcels: [{ parcelId: parcel, scanId: scan, stationCode: code }] };
const history = { shipmentId: shipment, stationCode: code, acceptance: detail };
test('own intake history binds persisted receipt to shipment, Station and current actor', () => {
  expect(parseIntakeHistory(history, code, shipment, actor)).toEqual(history);
  expect(parseIntakeHistory({ ...history, acceptance: null }, code, shipment, actor).acceptance).toBeNull();
});
test('history rejects foreign authority, unknown fields and fabricated or duplicate custody items', () => {
  for (const value of [
    { ...history, shipmentId: actor }, { ...history, stationCode: 'SIM-DROP-A2' }, { ...history, email: 'private@example.invalid' },
    { ...history, acceptance: { ...detail, actorId: shipment } }, { ...history, acceptance: { ...detail, occurredAt: 'invalid' } },
    { ...history, acceptance: { ...detail, receipt: { ...detail.receipt, operation: 'SCAN' } } },
    { ...history, acceptance: { ...detail, receipt: { ...detail.receipt, shipmentId: actor } } },
    { ...history, acceptance: { ...detail, parcels: [] } }, { ...history, acceptance: { ...detail, parcels: [detail.parcels[0], detail.parcels[0]] } },
    { ...history, acceptance: { ...detail, parcels: [{ ...detail.parcels[0], stationCode: 'SIM-DROP-A2' }] } },
    { ...history, acceptance: { ...detail, parcels: [{ ...detail.parcels[0], holderEmail: 'private@example.invalid' }] } },
  ]) expect(() => parseIntakeHistory(value, code, shipment, actor)).toThrow('RESPONSE_INVALID');
  expect(() => parseIntakeHistory(history, code, shipment, undefined)).toThrow('RESPONSE_INVALID');
});

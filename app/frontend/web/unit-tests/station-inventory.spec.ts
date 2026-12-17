import { test, expect } from '@playwright/test';
import { parseInventoryItem, parseInventoryPage } from '../src/customer/station-inventory';

const site = '10000000-0000-4000-8000-000000000001', shipment = '10000000-0000-4000-8000-000000000002', code = 'SIM-DROP-A1';
const parcel = '20000000-0000-4000-8000-000000000001', second = '20000000-0000-4000-8000-000000000002';
const item = { parcelId: parcel, shipmentId: shipment, barcode: 'AP-P-' + parcel.replaceAll('-', ''), holder: { siteId: site, stationCode: code }, lastCustody: { acceptanceId: '30000000-0000-4000-8000-000000000001', scanId: '30000000-0000-4000-8000-000000000002', occurredAt: '2026-12-03T00:00:00Z', provenance: 'SIMULATION' } };
const another = { ...item, parcelId: second, barcode: 'AP-P-' + second.replaceAll('-', '') };

test('minimal Inventory binds canonical parcel and exact holder without accepting actor authority', () => {
  expect(parseInventoryItem(item, site, code, parcel)).toEqual(item);
  expect(parseInventoryPage({ siteId: site, items: [item], total: 2, nextAfter: parcel }, site, code, 1)).toEqual({ siteId: site, items: [item], total: 2, nextAfter: parcel });
  expect(parseInventoryPage({ siteId: site, items: [], total: 0, nextAfter: null }, site, code, 25).items).toEqual([]);
});
test('Inventory rejects private or foreign fields and contradictory custody labels', () => {
  for (const value of [
    { ...item, actorId: site }, { ...item, email: 'private@example.invalid' }, { ...item, preparationState: 'READY' },
    { ...item, barcode: another.barcode }, { ...item, holder: { siteId: shipment, stationCode: code } },
    { ...item, holder: { siteId: site, stationCode: 'SIM-DROP-A2' } },
    { ...item, lastCustody: { ...item.lastCustody, occurredAt: 'invalid' } },
    { ...item, lastCustody: { ...item.lastCustody, provenance: 'OFFICIAL' } },
    { ...item, lastCustody: { ...item.lastCustody, actorId: site } },
  ]) expect(() => parseInventoryItem(value, site, code, parcel)).toThrow('RESPONSE_INVALID');
});
test('Inventory keyset and exact search reject duplicates stale boundaries and invented counts', () => {
  const page = { siteId: site, items: [item, another], total: 2, nextAfter: null };
  expect(parseInventoryPage(page, site, code, 25).items).toHaveLength(2);
  for (const value of [
    { ...page, items: [item, item] }, { ...page, items: [another, item] }, { ...page, total: 1 },
    { ...page, siteId: shipment }, { ...page, nextAfter: parcel }, { ...page, nextAfter: site },
    { ...page, total: -1 }, { ...page, ownerId: shipment },
  ]) expect(() => parseInventoryPage(value, site, code, 25)).toThrow('RESPONSE_INVALID');
  expect(() => parseInventoryPage(page, site, code, 25, parcel)).toThrow('RESPONSE_INVALID');
  expect(() => parseInventoryPage(page, site, code, 25, undefined, item.barcode)).toThrow('RESPONSE_INVALID');
});

test('Pickup shows only collection time at the holding Station and shares the inventory cursor', () => {
  const origin = { kind: 'PICKUP', occurredAt: '2026-12-03T01:30:00Z' };
  const pickup = { ...another, lastCustody: origin };
  const page = { siteId: site, items: [item, pickup], total: 2, nextAfter: null };
  expect(parseInventoryPage(page, site, code, 2)).toEqual(page);
  expect(parseInventoryPage({ ...page, items: [pickup] }, site, code, 1, parcel).items).toEqual([pickup]);
  expect(parseInventoryItem(pickup, site, code, second)).toEqual(pickup);
  expect(() => parseInventoryItem(pickup, shipment, code)).toThrow();
  for (const extra of [
    { kind: 'RECEIVING' }, { occurredAt: 'invalid' }, { proofId: second }, { scanId: parcel },
    { actorId: site }, { receiptId: second }, { ...item.lastCustody },
  ]) expect(() => parseInventoryItem({ ...pickup, lastCustody: { ...origin, ...extra } }, site, code)).toThrow();
});

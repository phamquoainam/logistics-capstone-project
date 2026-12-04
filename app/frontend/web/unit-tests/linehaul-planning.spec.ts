import { test, expect } from '@playwright/test';
import { parseTrip, parseTripPage, parseTripEligible, parseTripDrivers, parseTripResult } from '../src/customer/linehaul-planning';

const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const site = id(1), driver = id(4), key = id(8), stamp = '2026-12-03T00:00:00Z';
const route = { originSiteId: site, originSiteVersion: 1, destinationSiteId: id(2), destinationCode: 'SYNTHETIC-DEST', destinationSiteVersion: 1, linkId: id(3), linkVersion: 1, datasetVersion: 'SYNTHETIC-TEST', serviceCode: 'ROAD_STANDARD', originAreaCode: 'TEST-A1', destinationAreaCode: 'TEST-A2', effectiveFrom: stamp, effectiveTo: null };
const trip = () => ({ id: id(5), code: 'AP-T-' + id(5).replaceAll('-', ''), version: 1, state: 'ASSIGNED', manifestId: id(6), manifestVersion: 3, route, assignment: { id: id(7), version: 1, driverId: driver, driverDisplayName: 'Synthetic Driver' }, createdAt: stamp, updatedAt: stamp, seal: { id: id(9), manifestVersion: 3, sealedAt: stamp }, items: [{ parcelId: id(10), shipmentId: id(11), barcode: 'AP-P-' + id(10).replaceAll('-', '') }], provenance: 'LOCAL_TEST' });
const command = { tripId: null, expectedVersion: 0, manifestId: id(6), manifestVersion: 3, sealId: id(9), driverId: driver };
const result = () => ({ trip: trip(), receipt: { operationId: key, targetId: id(5), operation: 'TRIP_CREATE', committedVersion: 1, outcome: 'COMMITTED', replayed: false } });
test('closed Trip accepts assigned exact set and rejects empty, duplicate, foreign or unlabelled parcels', () => {
  expect(parseTrip(trip(), site, id(5)).items).toHaveLength(1);
  for (const bad of [{ ...trip(), items: [] }, { ...trip(), items: [...trip().items, ...trip().items] }, { ...trip(), items: [{ ...trip().items[0], barcode: null }] }, { ...trip(), state: 'IN_TRANSIT' }, { ...trip(), customerEmail: 'private@example.invalid' }, { ...trip(), route: { ...route, originSiteId: id(99) } }]) expect(() => parseTrip(bad, site)).toThrow('RESPONSE_INVALID');
});
test('seal and assignment versions remain bound and internal metadata never crosses public boundary', () => {
  for (const bad of [{ ...trip(), assignment: { ...trip().assignment, version: 2 } }, { ...trip(), seal: { ...trip().seal, manifestVersion: 2 } }, { ...trip(), seal: { ...trip().seal, actorId: id(99) } }, { ...trip(), version: Number.MAX_SAFE_INTEGER + 1 }]) expect(() => parseTrip(bad, site)).toThrow('RESPONSE_INVALID');
});
test('list applies native site, substring code, Driver filter and keyset cursor binding', () => {
  const { seal, items, provenance, ...head } = trip();expect(provenance).toBe('LOCAL_TEST');const summary = { ...head, sealId: seal.id, itemCount: items.length };
  const page = { siteId: site, items: [summary], total: 2, nextAfter: summary.id, canPrepare: true };
  expect(parseTripPage(page, site, { code: 'AP-T-', driverId: driver }, 1).items).toHaveLength(1);
  expect(() => parseTripPage(page, id(99), {}, 1)).toThrow();expect(() => parseTripPage(page, site, { driverId: id(99) }, 1)).toThrow();expect(() => parseTripPage(page, site, {}, 1, summary.id)).toThrow();expect(() => parseTripPage({ ...page, nextAfter: id(99) }, site, {}, 1)).toThrow();
});
test('eligible Manifest and minimal Driver page reject privilege or identity metadata', () => {
  const t = trip();const manifest = { id: t.manifestId, code: 'AP-M-' + t.manifestId.replaceAll('-', ''), version: t.manifestVersion, route, seal: t.seal, itemCount: 1 };
  expect(parseTripEligible({ siteId: site, items: [manifest], total: 1, nextAfter: null }, site, 25).items).toHaveLength(1);
  expect(() => parseTripEligible({ siteId: site, items: [{ ...manifest, itemCount: 0 }], total: 1, nextAfter: null }, site, 25)).toThrow();
  const d = { accountId: driver, displayName: 'Synthetic Driver', eligibilityRevision: 'a'.repeat(64) };
  expect(parseTripDrivers({ items: [d], total: 1, nextAfter: null }, 25).items).toHaveLength(1);
  expect(parseTripDrivers({ items: [{ ...d, displayName: 'D'.repeat(200) }], total: 1, nextAfter: null }, 25).items[0].displayName).toHaveLength(200);
  expect(() => parseTripDrivers({ items: [{ ...d, displayName: 'D'.repeat(201) }], total: 1, nextAfter: null }, 25)).toThrow();
  expect(() => parseTripDrivers({ items: [{ ...d, email: 'private@example.invalid' }], total: 1, nextAfter: null }, 25)).toThrow();
});
test('receipt binds original key, operation, expected version, driver and immutable source', () => {
  expect(parseTripResult(result(), site, key, 'CREATE', command).trip.id).toBe(id(5));
  expect(parseTripResult({ ...result(), receipt: { ...result().receipt, replayed: true } }, site, key, 'CREATE', command).receipt.replayed).toBe(true);
  for (const input of [{ ...command, driverId: id(99) }, { ...command, expectedVersion: 1 }, { ...command, sealId: id(99) }]) expect(() => parseTripResult(result(), site, key, 'CREATE', input)).toThrow();
  expect(() => parseTripResult(result(), site, id(99), 'CREATE', command)).toThrow();
});

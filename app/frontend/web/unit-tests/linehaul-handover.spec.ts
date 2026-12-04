import { test, expect } from '@playwright/test';
import { parseTrip, parseHandoverPage, parseLifecycleHandoverPage, parseLifecycleTripPage } from '../src/customer/linehaul-planning';
import { parseHandoverWorkspace, parseLifecycleHandoverWorkspace, parseHandoverResult, validHandoverCommand } from '../src/customer/linehaul-handover';

// Synthetic parser inputs only; no physical/runtime acceptance claim.
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const site = id(1), key = id(20), stamp = '2026-12-04T00:00:00Z';
const trip = () => ({ id: id(3), code: 'AP-T-' + id(3).replaceAll('-', ''), version: 2, state: 'ASSIGNED', manifestId: id(4), manifestVersion: 3,
  route: { originSiteId: site, originSiteVersion: 1, destinationSiteId: id(2), destinationCode: 'SYNTHETIC-HUB', destinationSiteVersion: 1, linkId: id(5), linkVersion: 1, datasetVersion: 'SYNTHETIC-TEST', serviceCode: 'ROAD_STANDARD', originAreaCode: 'TEST-A1', destinationAreaCode: 'TEST-A2', effectiveFrom: stamp, effectiveTo: null },
  assignment: { id: id(6), version: 2, driverId: id(7), driverDisplayName: 'Synthetic Driver' }, seal: { id: id(8), manifestVersion: 3, sealedAt: stamp },
  items: [{ parcelId: id(9), shipmentId: id(10), barcode: 'AP-P-' + id(9).replaceAll('-', '') }], createdAt: stamp, updatedAt: stamp, provenance: 'LOCAL_TEST' });
const workspace = () => ({ trip: trip(), scans: { sealVerified: true, parcelIds: [id(9)] }, driverConfirmed: true, handover: null, canHandover: true });
const completed = () => ({ ...workspace(), trip: { ...trip(), version: 3, state: 'HANDOVER_CONFIRMED' }, handover: { movementId: id(11), tripVersion: 3, confirmedAt: stamp }, canHandover: false });
test('physical workspace retains separate assignment revision and never loosens planning v1', () => {
  expect(parseHandoverWorkspace(completed(), site).trip.assignment.version).toBe(2);
  expect(() => parseTrip(completed().trip, site)).toThrow('RESPONSE_INVALID');
  expect(parseTrip(trip(), site).state).toBe('ASSIGNED');
  expect(() => parseHandoverWorkspace({ ...completed(), trip: { ...completed().trip, assignment: { ...trip().assignment, version: 3 } } }, site)).toThrow();
});
test('completion needs actual closed movement version and driver fact without another handover action', () => {
  for (const bad of [{ ...completed(), handover: null }, { ...completed(), driverConfirmed: false }, { ...completed(), canHandover: true }, { ...workspace(), handover: completed().handover },
    { ...completed(), handover: { ...completed().handover, tripVersion: 2 } }, { ...completed(), handover: { ...completed().handover, actorId: id(99) } }, { ...completed(), trip: { ...completed().trip, state: 'IN_TRANSIT' } }]) expect(() => parseHandoverWorkspace(bad, site)).toThrow('RESPONSE_INVALID');
});
test('scan state cannot include foreign duplicate unlabelled parcels or proof disclosure', () => {
  for (const bad of [{ ...workspace(), scans: { sealVerified: true, parcelIds: [id(99)] } }, { ...workspace(), scans: { sealVerified: true, parcelIds: [id(9), id(9)] } },
    { ...workspace(), trip: { ...trip(), items: [{ ...trip().items[0], barcode: null }] } }, { ...workspace(), driverProof: 'private' }, { ...workspace(), scans: { ...workspace().scans, sessionId: id(99) } }]) expect(() => parseHandoverWorkspace(bad, site)).toThrow('RESPONSE_INVALID');
});
test('ops receipt binds original scan or final command key exact set and version across recovery', () => {
  const command = { tripId: id(3), expectedVersion: 2, scan: null };
  const receipt = { operationId: key, targetId: id(3), operation: 'HANDOVER_OPS_CONFIRM', committedVersion: 3, outcome: 'COMMITTED', replayed: true };
  const result = { workspace: completed(), receipt };
  expect(parseHandoverResult(result, site, key, 'CONFIRM', command).receipt.replayed).toBe(true);
  for (const bad of [{ ...result, receipt: { ...receipt, operationId: id(99) } }, { ...result, receipt: { ...receipt, operation: 'HANDOVER_COURIER_CONFIRM' } }, { ...result, receipt: { ...receipt, committedVersion: 2 } }, { ...result, workspace: { ...completed(), scans: { sealVerified: true, parcelIds: [] } } }]) expect(() => parseHandoverResult(bad, site, key, 'CONFIRM', command)).toThrow();
  const scan = { tripId: id(3), expectedVersion: 2, scan: { kind: 'PARCEL' as const, value: trip().items[0].barcode } };
  const scanned = { workspace: workspace(), receipt: { ...receipt, operation: 'HANDOVER_OPS_SCAN', committedVersion: 2 } };
  expect(parseHandoverResult(scanned, site, key, 'SCAN', scan).workspace.trip.version).toBe(2);
  expect(() => parseHandoverResult(scanned, site, key, 'SCAN', { ...scan, scan: { ...scan.scan, value: 'AP-P-' + id(99).replaceAll('-', '') } })).toThrow();
});
test('bounded list and client commands cannot assert transport or submit arbitrary locators', () => {
  const t = completed().trip, { seal, items, provenance, ...head } = t;expect(provenance).toBe('LOCAL_TEST');
  const row = { ...head, sealId: seal.id, itemCount: items.length }, page = { siteId: site, items: [row], total: 1, nextAfter: null, canHandover: true };
  expect(parseHandoverPage(page, site, 25).items[0].state).toBe('HANDOVER_CONFIRMED');
  expect(() => parseHandoverPage({ ...page, items: [{ ...row, state: 'ARRIVED' }] }, site, 25)).toThrow();
  expect(() => parseHandoverPage({ ...page, items: [{ ...row, version: 5 }] }, site, 25)).toThrow();
  expect(() => parseHandoverPage({ ...page, nextAfter: id(99) }, site, 25)).toThrow();
  expect(validHandoverCommand('CONFIRM', { tripId: id(3), expectedVersion: 2, scan: null })).toBe(true);
  expect(validHandoverCommand('SCAN', { tripId: id(3), expectedVersion: 2, scan: { kind: 'SEAL', value: id(8) } })).toBe(true);
  expect(validHandoverCommand('SCAN', { tripId: id(3), expectedVersion: 2, scan: { kind: 'PARCEL', value: 'arbitrary' } })).toBe(false);
  expect(validHandoverCommand('CONFIRM', { tripId: id(3), expectedVersion: Number.MAX_SAFE_INTEGER, scan: null })).toBe(false);
});

test('explicit lifecycle read keeps original handover evidence after transport and partial or full receiving', () => {
  for (const [state, version] of [['ASSIGNED',2],['HANDOVER_CONFIRMED',3],['IN_TRANSIT',4],['ARRIVED',5],['RECEIVING',6],['RECEIVED',7]] as const) {
    const w = state === 'ASSIGNED' ? workspace() : { ...completed(), trip: { ...completed().trip, state, version, updatedAt: '2026-12-04T01:00:00Z' } };
    if (state === 'HANDOVER_CONFIRMED') w.trip.updatedAt = stamp;
    expect(parseLifecycleHandoverWorkspace(w, site).trip.state).toBe(state);
    const { seal, items, provenance, ...head } = w.trip;expect(provenance).toBe('LOCAL_TEST');
    const row = { ...head, sealId: seal.id, itemCount: items.length };
    expect(parseLifecycleHandoverPage({ siteId:site, items:[row], total:1, nextAfter:null, canHandover:true },site,25).items[0].state).toBe(state);
    expect(parseLifecycleTripPage({ siteId:site, items:[row], total:1, nextAfter:null, canPrepare:true },site,{},25).items[0].state).toBe(state);
    if (version > 3) expect(() => parseHandoverWorkspace(w,site)).toThrow('RESPONSE_INVALID');
  }
  const received = { ...completed(), trip: { ...completed().trip, state:'RECEIVED', version:7, updatedAt:'2026-12-04T01:00:00Z' } };
  for (const bad of [{ ...received, handover:null }, { ...received, canHandover:true }, { ...received, driverConfirmed:false },
    { ...received, handover:{ ...received.handover, tripVersion:7 } },
    { ...received, handover:{ ...received.handover, confirmedAt:'2026-12-05T00:00:00Z' } },
    { ...received, trip:{ ...received.trip, state:'DELIVERED' } }, { ...received, trip:{ ...received.trip, version:5 } }]) expect(() => parseLifecycleHandoverWorkspace(bad,site)).toThrow('RESPONSE_INVALID');
  expect(() => parseLifecycleHandoverWorkspace(received,id(99))).toThrow('RESPONSE_INVALID');
  expect(() => parseHandoverResult({ workspace:received,receipt:{ operationId:key,targetId:id(3),operation:'HANDOVER_OPS_CONFIRM',committedVersion:7,outcome:'COMMITTED',replayed:true } },site,key,'CONFIRM',{tripId:id(3),expectedVersion:6,scan:null})).toThrow('RESPONSE_INVALID');
});

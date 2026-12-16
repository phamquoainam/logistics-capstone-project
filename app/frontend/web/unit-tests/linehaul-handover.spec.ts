import { test, expect } from '@playwright/test';
import { parseTrip, parseHandoverPage, parseLifecycleHandoverPage, parseLifecycleTripPage } from '../src/customer/linehaul-planning';
import { parseHandoverWorkspace, parseLifecycleHandoverWorkspace, parseHandoverResult, validHandoverCommand, parseRoutedHandoverWorkspace, parseRoutedHandoverPage, parseRoutedHandoverResult, validRoutedHandoverCommand } from '../src/customer/linehaul-handover';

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

function routed(done = false) {
  const w = done ? completed() : workspace(), t = { ...w.trip, version: w.trip.version + 1 };
  return { ...w, trip: t, handover: done ? { ...completed().handover, tripVersion: 4 } : null, schemaVersion: 'LINEHAUL_HANDOVER_ROUTING_2',
    effectiveRoute: { schemaVersion: 'LINEHAUL_EFFECTIVE_ROUTE_2', tripId: t.id, tripVersion: t.version, assignmentId: t.assignment.id, assignmentVersion: t.assignment.version,
      manifestId: t.manifestId, manifestVersion: t.manifestVersion, sealId: t.seal.id, routeKind: 'REROUTED', routeVersion: 1, routeRevisionId: id(30), originalDestinationSiteId: t.route.destinationSiteId,
      effectiveLeg: { ...t.route, destinationSiteId: id(31), destinationCode: 'ALTERNATE-HUB', linkId: id(32) }, continuationStatus: 'APPROVED',
      continuations: [{ finalSiteId: t.route.destinationSiteId, hops: [{ ...t.route, originSiteId: id(31), linkId: id(33) }] }] } };
}
test('routed handover keeps original route separate and accepts only its explicit versioned schema', () => {
  const w = routed(), parsed = parseRoutedHandoverWorkspace(w, site);
  expect(parsed.trip.version).toBe(3);expect(parsed.trip.route.destinationSiteId).toBe(id(2));expect(parsed.effectiveRoute.effectiveLeg.destinationSiteId).toBe(id(31));
  expect(() => parseLifecycleHandoverWorkspace(w, site)).toThrow();expect(() => parseRoutedHandoverWorkspace(workspace(), site)).toThrow();
  const { seal, items, provenance, ...head } = w.trip;expect(provenance).toBe('LOCAL_TEST');
  const p = { schemaVersion: 'LINEHAUL_HANDOVER_PAGE_ROUTING_2', siteId: site, items: [{ trip: { ...head, sealId: seal.id, itemCount: items.length }, effectiveRoute: w.effectiveRoute }], total: 1, nextAfter: null, canHandover: true };
  expect(parseRoutedHandoverPage(p, site, 25).items[0].trip.id).toBe(w.trip.id);
  for (const bad of [{ ...p, items: [head] }, { ...p, nextAfter: id(99) }, { ...p, items: [p.items[0], p.items[0]] }, { ...p, siteId: id(99) }]) expect(() => parseRoutedHandoverPage(bad, site, 25)).toThrow();
  expect(() => parseRoutedHandoverPage(p, site, 25, w.trip.id)).toThrow();
  const emptyTail = { ...p, items: [] };
  const truncated = { ...p, total: 2 };
  const phantomNext = { ...p, nextAfter: w.trip.id };
  for (const bad of [emptyTail, truncated, phantomNext]) {
    expect(() => parseRoutedHandoverPage(bad, site, 1)).toThrow('RESPONSE_INVALID');
  }
  expect(parseRoutedHandoverPage({ ...truncated, nextAfter: w.trip.id }, site, 1).nextAfter).toBe(w.trip.id);
  expect(parseRoutedHandoverPage(emptyTail, site, 1, w.trip.id).items).toHaveLength(0);

});
test('routed wire denies stale mismatched nullable coercions and incomplete or cyclic continuation sources', () => {
  const w = routed(), e = w.effectiveRoute;
  for (const change of [{ tripId: id(99) }, { tripVersion: 4 }, { assignmentId: id(99) }, { assignmentVersion: 3 }, { manifestVersion: 9 }, { sealId: id(99) }, { originalDestinationSiteId: id(99) },
    { routeVersion: '1' }, { routeVersion: 0 }, { routeVersion: 2 }, { routeRevisionId: null }, { continuationStatus: 'NOT_CAPTURED' }, { continuations: [] },
    { effectiveLeg: { ...e.effectiveLeg, originSiteId: id(99) } }, { continuations: [{ finalSiteId: id(99), hops: e.continuations[0].hops }] },
    { continuations: [{ finalSiteId: id(2), hops: [{ ...e.continuations[0].hops[0], originSiteVersion: 2 }] }] },
    { continuations: [{ finalSiteId: site, hops: [{ ...e.continuations[0].hops[0], destinationSiteId: site }] }] }, { authority: true }]) {
    expect(() => parseRoutedHandoverWorkspace({ ...w, effectiveRoute: { ...e, ...change } }, site)).toThrow('RESPONSE_INVALID');
  }
});
test('routed original-key result binds captured route proof and actual final movement without changing legacy rules', () => {
  const w = routed(true), routing = { routeVersion: 1, routeRevisionId: id(30) }, c = { tripId: w.trip.id, expectedVersion: 3, scan: null, routing },
    receipt = { operationId: key, targetId: w.trip.id, operation: 'HANDOVER_OPS_CONFIRM', committedVersion: 4, outcome: 'COMMITTED', replayed: true }, result = { workspace: w, receipt };
  expect(validRoutedHandoverCommand('CONFIRM', c)).toBe(true);expect(parseRoutedHandoverResult(result, site, key, 'CONFIRM', c).receipt.replayed).toBe(true);
  for (const bad of [{ ...c, routing: { routeVersion: 0, routeRevisionId: null } }, { ...c, routing: { routeVersion: 1, routeRevisionId: id(99) } }, { ...c, expectedVersion: 4 }]) expect(() => parseRoutedHandoverResult(result, site, key, 'CONFIRM', bad)).toThrow();
  expect(() => parseRoutedHandoverResult({ ...result, workspace: { ...w, handover: { ...w.handover, tripVersion: 3 } } }, site, key, 'CONFIRM', c)).toThrow();
  expect(validRoutedHandoverCommand('CONFIRM', { ...c, routing: { ...routing, routeVersion: Number.MAX_SAFE_INTEGER + 1 } })).toBe(false);
});
test('later reroute does not rewrite original handover evidence or assert current possession', () => {
  const w = routed(true), later = { ...w, trip: { ...w.trip, version: 5, updatedAt: '2026-12-04T01:00:00Z' }, effectiveRoute: { ...w.effectiveRoute, tripVersion: 5, routeVersion: 2, routeRevisionId: id(40) } };
  expect(parseRoutedHandoverWorkspace(later, site).handover?.tripVersion).toBe(4);
  for (const bad of [{ ...later, canHandover: true }, { ...later, driverConfirmed: false }, { ...later, handover: null }]) expect(() => parseRoutedHandoverWorkspace(bad, site)).toThrow();
});

test('a completed movement can only use an outbound version, even on a later route', () => {
  const w = routed(true);
  const inTransit = { ...w, trip: { ...w.trip, version: 5, state: 'IN_TRANSIT' }, effectiveRoute: { ...w.effectiveRoute, tripVersion: 5 } };
  for (const tripVersion of [3, 4]) {
    const handover = { ...w.handover, tripVersion };
    expect(parseRoutedHandoverWorkspace({ ...inTransit, handover }, site).handover?.tripVersion).toBe(tripVersion);
  }
  const departure = { ...w.handover, tripVersion: 5 };
  expect(() => parseRoutedHandoverWorkspace({ ...inTransit, handover: departure }, site)).toThrow('RESPONSE_INVALID');
});

test('handover uses the movement clock down to the original instant on fresh and replayed reads', () => {
  const w = routed(true);
  const at = '2026-12-04T00:00:00.123456Z';
  const same = { ...w, trip: { ...w.trip, updatedAt: at }, handover: { ...w.handover, confirmedAt: at.replace('Z', '000Z') } };
  expect(parseRoutedHandoverWorkspace(same, site).handover?.tripVersion).toBe(4);
  const command = { tripId: w.trip.id, expectedVersion: 3, scan: null, routing: { routeVersion: 1, routeRevisionId: id(30) } };
  for (const replayed of [false, true]) {
    const receipt = { operationId: key, targetId: w.trip.id, operation: 'HANDOVER_OPS_CONFIRM', committedVersion: 4, outcome: 'COMMITTED', replayed };
    for (const confirmedAt of [stamp, at.replace('456', '455'), at.replace('456', '457')]) {
      const workspace = { ...same, handover: { ...same.handover, confirmedAt } };
      expect(() => parseRoutedHandoverResult({ workspace, receipt }, site, key, 'CONFIRM', command)).toThrow('RESPONSE_INVALID');
    }
  }
});

test('trip lifecycle never normalizes an impossible date or reorders original seal and assignment', () => {
  const w = routed(true);
  const next = '2026-12-04T00:00:00.000001Z';
  for (const change of [
    { createdAt: next }, { seal: { ...w.trip.seal, sealedAt: next } },
    { createdAt: '2026-02-29T00:00:00Z', seal: { ...w.trip.seal, sealedAt: '2026-02-01T00:00:00Z' } },
    { updatedAt: '2026-12-04' }, { state: ['HANDOVER_CONFIRMED'] },
  ]) expect(() => parseRoutedHandoverWorkspace({ ...w, trip: { ...w.trip, ...change } }, site)).toThrow('RESPONSE_INVALID');
});

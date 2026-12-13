import { test, expect } from '@playwright/test';
import { parseRoutedReceivingWorkspace, parseRoutedReceivingResult, parseRoutedIncomingPage, validRoutedReceivingCommand, parseReceivingWorkspace } from '../src/customer/linehaul-receiving';
import type { RoutedReceivingCommand } from '../src/customer/linehaul-receiving';
import { routedPartialFixture, receiver } from './fixtures/linehaul-routed-receiving';
import { id, parcel, second, site, stamp } from './fixtures/linehaul-receiving';

test('routed receiving keeps original destination and captured arrival separately from current partial custody', () => {
  const w = routedPartialFixture(), parsed = parseRoutedReceivingWorkspace(w, receiver, w.trip.id);
  expect(parsed.trip.route.destinationSiteId).toBe(site);expect(parsed.effectiveRoute.effectiveLeg.destinationSiteId).toBe(receiver);
  expect(parsed.trip.version).toBe(7);expect(parsed.arrivalRoute.tripVersion).toBe(6);expect(parsed.arrival.tripVersion).toBe(6);
  expect(parsed.destinationHeldParcelIds).toEqual([parcel]);expect(parsed.reconciliation.remainingParcelIds).toEqual([second]);
  expect(() => parseReceivingWorkspace(w, receiver)).toThrow('RESPONSE_INVALID');
});
test('routed receiving rejects foreign endpoints malformed clocks and unavailable or leaked source before display', () => {
  const w = routedPartialFixture();
  const bad = [null, {}, { ...w, schemaVersion: 'LINEHAUL_RECEIVING_1' }, { ...w, destinationSiteId: site }, { ...w, arrivalRoute: null },
    { ...w, effectiveRoute: { ...w.effectiveRoute, routeVersion: '1' } }, { ...w, arrivalRoute: { ...w.arrivalRoute, tripVersion: 5 } },
    { ...w, arrivalRoute: { ...w.arrivalRoute, routeRevisionId: id(99) } }, { ...w, effectiveRoute: { ...w.effectiveRoute, effectiveLeg: { ...w.effectiveRoute.effectiveLeg, destinationSiteId: id(99) } } },
    { ...w, driverToken: 'forbidden-field' }, { ...w, trip: { ...w.trip, id: id(99) } }];
  for (const value of bad) expect(() => parseRoutedReceivingWorkspace(value, receiver, w.trip.id)).toThrow('RESPONSE_INVALID');
  expect(() => parseRoutedReceivingWorkspace(w, site)).toThrow('RESPONSE_INVALID');
});
test('routed receipt history does not confer current holdings and physical scan bindings remain exact', () => {
  const w = routedPartialFixture();w.destinationHeldParcelIds = [];
  expect(parseRoutedReceivingWorkspace(w, receiver).receivingReceipts[0].items[0].parcelId).toBe(parcel);
  for (const bad of [{ ...w, destinationHeldParcelIds: [second] }, { ...w, receivingReceipts: [...w.receivingReceipts, w.receivingReceipts[0]] },
    { ...w, receivingReceipts: [{ ...w.receivingReceipts[0], items: [{ ...w.receivingReceipts[0].items[0], shipmentId: id(99) }] }] },
    { ...w, scans: [{ ...w.scans[0] }, { ...w.scans[1], parcelId: second }] }, { ...w, canConfirm: true }]) expect(() => parseRoutedReceivingWorkspace(bad, receiver)).toThrow('RESPONSE_INVALID');
});
test('routed receiving page checks current Site and exact sorted cursor rather than original receiver fallback', () => {
  const w = routedPartialFixture(), { seal, items, provenance, ...head } = w.trip;expect(provenance).toBe('LOCAL_TEST');
  const row = { trip: { ...head, sealId: seal.id, itemCount: items.length }, effectiveRoute: w.effectiveRoute };
  const page = { schemaVersion: 'LINEHAUL_RECEIVING_PAGE_ROUTING_2', siteId: receiver, items: [row], total: 1, nextAfter: null };
  expect(parseRoutedIncomingPage(page, receiver, 1).items[0].trip.route.destinationSiteId).toBe(site);
  expect(parseRoutedIncomingPage({ ...page, items: [] }, receiver, 1, w.trip.id).total).toBe(1);
  for (const bad of [{ ...page, siteId: site }, { ...page, total: 0 }, { ...page, total: '1' }, { ...page, items: [row, row] }, { ...page, nextAfter: id(99) }, { ...page, items: [{ ...row, effectiveRoute: null }] }, { ...page, unavailable: true }]) expect(() => parseRoutedIncomingPage(bad, receiver, 1)).toThrow('RESPONSE_INVALID');
  expect(() => parseRoutedIncomingPage(page, receiver, 1, w.trip.id)).toThrow('RESPONSE_INVALID');
  const emptyTail = { ...page, items: [] };
  const truncated = { ...page, total: 2 };
  const phantomNext = { ...page, nextAfter: w.trip.id };
  for (const bad of [emptyTail, truncated, phantomNext]) {
    expect(() => parseRoutedIncomingPage(bad, receiver, 1)).toThrow('RESPONSE_INVALID');
  }
  expect(parseRoutedIncomingPage({ ...truncated, nextAfter: w.trip.id }, receiver, 1).nextAfter).toBe(w.trip.id);
  expect(parseRoutedIncomingPage(emptyTail, receiver, 1, w.trip.id).items).toHaveLength(0);

});
test('routed command receipts bind captured proof original key version and references for replay and recovery', () => {
  const w = routedPartialFixture();const command: RoutedReceivingCommand = { tripId: w.trip.id, expectedVersion: 6, scan: null, scanIds: [id(21), id(22)], damagedParcelIds: null, routing: { routeVersion: 1, routeRevisionId: id(74) } };
  const receipt = { operationId: id(40), targetId: w.trip.id, operation: 'RECEIVING_CONFIRM', committedVersion: 7, outcome: 'COMMITTED', replayed: false };
  const r = { workspace: w, receipt };expect(parseRoutedReceivingResult(r, receiver, id(40), 'CONFIRM', command).receipt.replayed).toBe(false);
  expect(parseRoutedReceivingResult({ ...r, receipt: { ...receipt, replayed: true } }, receiver, id(40), 'CONFIRM', command).workspace).toEqual(w);
  for (const bad of [{ ...command, routing: { routeVersion: 0, routeRevisionId: null } }, { ...command, routing: { routeVersion: 1, routeRevisionId: id(99) } }, { ...command, expectedVersion: 5 }, { ...command, scanIds: [id(21)] }, { ...command, scanIds: [id(22)] }]) expect(() => parseRoutedReceivingResult(r, receiver, id(40), 'CONFIRM', bad)).toThrow('RESPONSE_INVALID');
  expect(validRoutedReceivingCommand('CONFIRM', { ...command, routing: { routeVersion: 1, routeRevisionId: null } })).toBe(false);
  expect(validRoutedReceivingCommand('CONFIRM', { ...command, scanIds: [] })).toBe(false);
  expect(() => parseRoutedReceivingResult({ ...r, receipt: { ...receipt, operationId: id(99) } }, receiver, id(40), 'CONFIRM', command)).toThrow('RESPONSE_INVALID');
});
test('captured continuation equality is semantic and accepts object key order while rejecting an altered leg', () => {
  const w = structuredClone(routedPartialFixture()), captured = w.arrivalRoute.continuations[0].hops[0];
  w.arrivalRoute.continuations[0].hops[0] = Object.fromEntries(Object.entries(captured).reverse()) as typeof captured;
  expect(parseRoutedReceivingWorkspace(w, receiver).arrivalRoute.continuations[0].finalSiteId).toBe(id(72));
  w.arrivalRoute.continuations[0].hops[0].linkVersion++;
  expect(() => parseRoutedReceivingWorkspace(w, receiver)).toThrow('RESPONSE_INVALID');
});

test('Receiving does not display partial custody for impossible or reversed scan and receipt clocks', () => {
  const w = routedPartialFixture();
  const receipt = w.receivingReceipts[0];
  const early = '2026-12-03T23:59:59.999999Z', late = '2026-12-04T00:00:00.000001Z';
  for (const change of [
    { arrival: { ...w.arrival, occurredAt: early } },
    { arrival: { ...w.arrival, occurredAt: late } },
    { scans: w.scans.map(s => ({ ...s, observedAt: '2026-02-29T00:00:00Z' })) },
    { scans: w.scans.map(s => ({ ...s, observedAt: late })) },
    { receivingReceipts: [{ ...receipt, confirmedAt: early }] },
    { receivingReceipts: [{ ...receipt, confirmedAt: late }] },
    { receivingReceipts: [{ ...receipt, confirmedAt: '2026-02-29T00:00:00Z' }] },
  ]) expect(() => parseRoutedReceivingWorkspace({ ...w, ...change }, receiver)).toThrow('RESPONSE_INVALID');
});

test('later reconciliation and uncommitted scans do not advance the last custody movement', () => {
  const w = routedPartialFixture();
  const later = '2026-12-04T00:00:00.000001Z';
  w.scans[0].observedAt = later;
  w.reconciliation.discrepancies[0].recordedAt = later;
  const read = parseRoutedReceivingWorkspace(w, receiver);
  expect(read.destinationHeldParcelIds).toEqual([parcel]);
  expect(read.reconciliation.remainingParcelIds).toEqual([second]);
  expect(read.canConfirm).toBe(false);
});

test('receiving requires each confirmation to have its own movement and consecutive trip version', () => {
  const w = routedPartialFixture();
  w.trip.state = 'RECEIVED';
  w.trip.version++;
  w.effectiveRoute.tripVersion = w.trip.version;
  w.scans.push({ id: id(23), kind: 'PARCEL', value: w.trip.items[1].barcode, classification: 'MATCHED', parcelId: second, observedAt: stamp });
  w.reconciliation.remainingParcelIds = [];
  w.reconciliation.missingParcelIds = [];
  const first = w.receivingReceipts[0];
  const last = { ...first, id: id(33), movementId: id(34), tripVersion: w.trip.version,
    items: [{ ...first.items[0], parcelId: second, scanId: id(23) }] };
  w.receivingReceipts.push(last);
  w.destinationHeldParcelIds = [second];
  expect(parseRoutedReceivingWorkspace(w, receiver, w.trip.id).receivingReceipts).toHaveLength(2);
  for (const [reason, receipts] of Object.entries({
    reusedMovement: [first, { ...last, movementId: first.movementId }],
    reusedRevision: [first, { ...last, tripVersion: first.tripVersion }],
    missingRevision: [{ ...last, items: [...first.items, ...last.items] }],
    staleRevision: [{ ...first, items: [...first.items, ...last.items] }]
  })) {
    expect.soft(() => parseRoutedReceivingWorkspace({ ...w, receivingReceipts: receipts }, receiver, w.trip.id), reason).toThrow();
  }
});

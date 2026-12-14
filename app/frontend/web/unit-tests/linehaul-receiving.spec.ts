import { test, expect } from '@playwright/test';
import { parseReceivingWorkspace, parseReceivingResult, validReceivingCommand } from '../src/customer/linehaul-receiving';
import { parseIncomingPage, parseTrip, parseHandoverTrip } from '../src/customer/linehaul-planning';
import { id, site, parcel, second, stamp, receivingFixture, scannedFixture, partialFixture } from './fixtures/linehaul-receiving';

test('incoming lifecycle keeps exact destination and separate assignment revision without loosening v1', () => {
  const { seal, items, provenance, ...t } = receivingFixture().trip;expect(provenance).toBe('LOCAL_TEST');
  const row = { ...t, sealId: seal.id, itemCount: items.length }, page = { siteId: site, items: [row], total: 1, nextAfter: null };
  expect(parseIncomingPage(page, site, 25).items[0].state).toBe('ARRIVED');
  expect(() => parseIncomingPage(page, id(1), 25)).toThrow();
  expect(() => parseIncomingPage({ ...page, items: [{ ...row, version: 4 }] }, site, 25)).toThrow();
  expect(() => parseIncomingPage({ ...page, nextAfter: id(99) }, site, 25)).toThrow();
  expect(() => parseTrip(receivingFixture().trip, id(1))).toThrow();expect(() => parseHandoverTrip(receivingFixture().trip, id(1))).toThrow();
});
test('partial receipt and current holdings remain distinct and OPEN historical discrepancies survive', () => {
  const w = partialFixture();expect(parseReceivingWorkspace(w, site).destinationHeldParcelIds).toEqual([parcel]);
  w.destinationHeldParcelIds = [];expect(parseReceivingWorkspace(w, site).receivingReceipts[0].items[0].parcelId).toBe(parcel);
  expect(parseReceivingWorkspace(w, site).reconciliation.discrepancies[0].state).toBe('OPEN');
  expect(() => parseReceivingWorkspace({ ...w, trip: { ...w.trip, state: 'RECEIVED' } }, site)).toThrow();
  expect(() => parseReceivingWorkspace({ ...w, destinationHeldParcelIds: [second] }, site)).toThrow();
  const completed = partialFixture();completed.trip.state = 'RECEIVED';completed.trip.version = 7;
  completed.scans.push({ id: id(23), kind: 'PARCEL', value: completed.trip.items[1].barcode, classification: 'MATCHED', parcelId: second, observedAt: stamp });
  completed.reconciliation.remainingParcelIds = [];completed.reconciliation.missingParcelIds = [];
  completed.receivingReceipts.push({ ...completed.receivingReceipts[0], id: id(33), movementId: id(34), tripVersion: 7, items: [{ ...completed.receivingReceipts[0].items[0], parcelId: second, scanId: id(23) }] });
  completed.destinationHeldParcelIds = [second];
  expect(parseReceivingWorkspace(completed, site).receivingReceipts).toHaveLength(2);
  expect(parseReceivingWorkspace(completed, site).reconciliation.discrepancies[0].kind).toBe('MISSING');
});
test('scan and receipt proofs cannot bind foreign duplicate or mismatched Parcel shipment or custody', () => {
  const w = partialFixture();
  for (const bad of [{ ...w, scans: [...w.scans, w.scans[0]] }, { ...w, scans: [{ ...w.scans[0], value: id(99) }, w.scans[1]] }, { ...w, receivingReceipts: [...w.receivingReceipts, w.receivingReceipts[0]] },
    { ...w, receivingReceipts: [{ ...w.receivingReceipts[0], items: [{ ...w.receivingReceipts[0].items[0], shipmentId: id(99) }] }] },
    { ...w, receivingReceipts: [{ ...w.receivingReceipts[0], items: [{ ...w.receivingReceipts[0].items[0], currentCustodyVersion: 4 }] }] },
    { ...w, receivingReceipts: [{ ...w.receivingReceipts[0], arrivalId: id(99) }] }]) expect(() => parseReceivingWorkspace(bad, site)).toThrow('RESPONSE_INVALID');
});
test('opaque extra never discloses a foreign Parcel and availability never fabricates a workspace', () => {
  const w = receivingFixture();w.scans = [{ id: id(29), kind: 'PARCEL', value: 'UNKNOWN-LOCATOR', classification: 'EXTRA', parcelId: null, observedAt: stamp }];
  expect(parseReceivingWorkspace(w, site).scans[0].parcelId).toBeNull();
  for (const bad of [null, {}, { ...w, driverProof: 'private' }, { ...w, scans: [{ ...w.scans[0], parcelId: id(99) }] }, { ...w, canConfirm: true }, { ...w, arrival: { ...w.arrival, operation: 'DEPART' } }]) expect(() => parseReceivingWorkspace(bad, site)).toThrow();
});
test('damage must partition remaining expected set and cannot be confirmed through a scan', () => {
  const w = scannedFixture();w.reconciliation.damagedParcelIds = [parcel];w.reconciliation.validScannedParcelIds = [];w.canConfirm = false;
  expect(parseReceivingWorkspace(w, site).reconciliation.damagedParcelIds).toEqual([parcel]);
  expect(() => parseReceivingWorkspace({ ...w, canConfirm: true }, site)).toThrow();
  expect(() => parseReceivingWorkspace({ ...w, reconciliation: { ...w.reconciliation, missingParcelIds: [parcel, second] } }, site)).toThrow();
});
test('damage recovery requires the submitted scan and an open case for that same parcel', () => {
  const w = scannedFixture();
  const command = { tripId: w.trip.id, expectedVersion: w.trip.version, scan: null, scanIds: [id(21), id(22)], damagedParcelIds: [parcel] };
  const receipt = { operationId: id(40), targetId: w.trip.id, operation: 'RECEIVING_RECONCILE', committedVersion: w.trip.version, outcome: 'COMMITTED', replayed: true };
  const read = (scanIds = command.scanIds) => parseReceivingResult({ workspace: w, receipt }, site, id(40), 'RECONCILE', { ...command, scanIds });
  expect(() => read()).toThrow('RESPONSE_INVALID');
  w.reconciliation.damagedParcelIds = [parcel];
  w.reconciliation.validScannedParcelIds = [];
  w.canConfirm = false;
  w.reconciliation.discrepancies = [{ id: id(30), kind: 'DAMAGED', parcelId: second, extraLocator: null, state: 'OPEN', recordedAt: stamp }];
  expect(() => read()).toThrow('RESPONSE_INVALID');
  w.reconciliation.discrepancies[0].parcelId = parcel;
  expect(() => read([id(21)])).toThrow('RESPONSE_INVALID');
  expect(() => read([id(22), id(99)])).toThrow('RESPONSE_INVALID');
  expect(read().receipt.replayed).toBe(true);
});

test('original-key receipts bind requested command version refs and fresh201/replay bodies identically', () => {
  const command = { tripId: id(3), expectedVersion: 5, scan: null, scanIds: [id(21), id(22)], damagedParcelIds: null };
  const receipt = { operationId: id(40), targetId: id(3), operation: 'RECEIVING_CONFIRM', committedVersion: 6, outcome: 'COMMITTED', replayed: false };
  const result = { workspace: partialFixture(), receipt };
  expect(parseReceivingResult(result, site, id(40), 'CONFIRM', command).receipt.replayed).toBe(false);
  expect(parseReceivingResult({ ...result, receipt: { ...receipt, replayed: true } }, site, id(40), 'CONFIRM', command).receipt.replayed).toBe(true);
  for (const bad of [{ ...result, receipt: { ...receipt, operationId: id(99) } }, { ...result, receipt: { ...receipt, committedVersion: 5 } }, { ...result, receipt: { ...receipt, operation: 'RECEIVING_RECONCILE' } }]) expect(() => parseReceivingResult(bad, site, id(40), 'CONFIRM', command)).toThrow();
  expect(() => parseReceivingResult(result, site, id(40), 'CONFIRM', { ...command, scanIds: [id(21)] })).toThrow();
  expect(validReceivingCommand('CONFIRM', { ...command, scanIds: [] })).toBe(false);expect(validReceivingCommand('CONFIRM', { ...command, scanIds: [id(21), id(21)] })).toBe(false);
  expect(validReceivingCommand('RECONCILE', { ...command, damagedParcelIds: [parcel] })).toBe(true);expect(validReceivingCommand('CONFIRM', { ...command, damagedParcelIds: [parcel] })).toBe(false);
});

test('receiving requires matching Seal evidence in the current scan set and preserves earlier parcel receipts', () => {
  const w = scannedFixture();
  const [seal, scan] = w.scans;
  for (const scans of [
    [scan],
    [{ ...seal, value: id(99), classification: 'SEAL_MISMATCH' }, scan],
    [seal, { ...scan, kind: ['PARCEL'] }],
    [{ ...seal, value: id(99), classification: ['SEAL_MISMATCH'] }, scan],
  ]) expect(() => parseReceivingWorkspace({ ...w, scans }, site)).toThrow('RESPONSE_INVALID');
  const historical = partialFixture();
  historical.scans = historical.scans.filter(s => s.kind === 'PARCEL');
  historical.reconciliation.sealVerified = false;
  expect(parseReceivingWorkspace(historical, site).receivingReceipts).toEqual(historical.receivingReceipts);
  const [missing] = historical.reconciliation.discrepancies;
  const reconciliation = { ...historical.reconciliation, discrepancies: [{ ...missing, kind: ['MISSING'] }] };
  expect(() => parseReceivingWorkspace({ ...historical, reconciliation }, site)).toThrow('RESPONSE_INVALID');
});

test('confirmation binds the submitted Seal and parcel scans to the original receipt, including replay', () => {
  const workspace = partialFixture();
  const command = { tripId: workspace.trip.id, expectedVersion: 5, scan: null, damagedParcelIds: null };
  for (const replayed of [false, true]) {
    const receipt = { operationId: id(40), targetId: workspace.trip.id, operation: 'RECEIVING_CONFIRM', committedVersion: 6, outcome: 'COMMITTED', replayed };
    for (const scanIds of [[id(22)], [id(99), id(22)], [id(21), id(22), id(99)]]) {
      expect(() => parseReceivingResult({ workspace, receipt }, site, id(40), 'CONFIRM', { ...command, scanIds })).toThrow('RESPONSE_INVALID');
    }
  }
});

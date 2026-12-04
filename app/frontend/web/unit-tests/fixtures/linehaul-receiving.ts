import type { ReceivingWorkspace } from '../../src/customer/linehaul-receiving';
// Synthetic presentation/parser inputs only; never genuine custody evidence.
export const id = (n: number) => '20000000-0000-4000-8000-' + String(n).padStart(12, '0');
export const stamp = '2026-12-04T00:00:00Z', site = id(2), parcel = id(9), second = id(11);
export function receivingFixture(): ReceivingWorkspace {
  return { schemaVersion: 'LINEHAUL_RECEIVING_1', destinationSiteId: site,
    trip: { id: id(3), code: 'AP-T-' + id(3).replaceAll('-', ''), version: 5, state: 'ARRIVED', manifestId: id(4), manifestVersion: 3,
      route: { originSiteId: id(1), originSiteVersion: 1, destinationSiteId: site, destinationCode: 'TEST-HUB', destinationSiteVersion: 1, linkId: id(5), linkVersion: 1, datasetVersion: 'SYNTHETIC-TEST', serviceCode: 'ROAD_STANDARD', originAreaCode: 'TEST-A1', destinationAreaCode: 'TEST-A2', effectiveFrom: stamp, effectiveTo: null },
      assignment: { id: id(6), version: 2, driverId: id(7), driverDisplayName: 'Synthetic Driver' }, seal: { id: id(8), manifestVersion: 3, sealedAt: stamp },
      items: [{ parcelId: parcel, shipmentId: id(10), barcode: 'AP-P-' + parcel.replaceAll('-', '') }, { parcelId: second, shipmentId: id(10), barcode: 'AP-P-' + second.replaceAll('-', '') }], createdAt: stamp, updatedAt: stamp, provenance: 'LOCAL_TEST' },
    arrival: { id: id(18), operation: 'ARRIVE', tripVersion: 5, occurredAt: stamp, handoverId: id(16), departureEventId: id(17) }, scans: [],
    reconciliation: { sealVerified: false, remainingParcelIds: [parcel, second], validScannedParcelIds: [], missingParcelIds: [parcel, second], damagedParcelIds: [], extraLocators: [], discrepancies: [] },
    receivingReceipts: [], destinationHeldParcelIds: [], canConfirm: false };
}
export function scannedFixture(): ReceivingWorkspace {
  const w = receivingFixture();w.scans = [{ id: id(21), kind: 'SEAL', value: w.trip.seal.id, classification: 'MATCHED', parcelId: null, observedAt: stamp }, { id: id(22), kind: 'PARCEL', value: w.trip.items[0].barcode, classification: 'MATCHED', parcelId: parcel, observedAt: stamp }];
  w.reconciliation.sealVerified = true;w.reconciliation.validScannedParcelIds = [parcel];w.reconciliation.missingParcelIds = [second];w.canConfirm = true;return w;
}
export function partialFixture(): ReceivingWorkspace {
  const w = scannedFixture();w.trip.version = 6;w.trip.state = 'RECEIVING';w.reconciliation.remainingParcelIds = [second];w.reconciliation.validScannedParcelIds = [];w.destinationHeldParcelIds = [parcel];w.canConfirm = false;
  w.reconciliation.discrepancies = [{ id: id(30), kind: 'MISSING', parcelId: second, extraLocator: null, state: 'OPEN', recordedAt: stamp }];
  w.receivingReceipts = [{ id: id(31), movementId: id(32), arrivalId: w.arrival.id, tripVersion: 6, confirmedAt: stamp, items: [{ parcelId: parcel, shipmentId: id(10), scanId: id(22), previousCustodyVersion: 2, currentCustodyVersion: 3 }] }];return w;
}

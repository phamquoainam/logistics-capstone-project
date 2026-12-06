import type { EligibilityPage } from '../../src/customer/destination-delivery-eligibility';
export const site = '10000000-0000-4000-8000-000000000001', parcel = '20000000-0000-4000-8000-000000000001', second = '20000000-0000-4000-8000-000000000002', shipment = '30000000-0000-4000-8000-000000000001';
export function eligibilityFixture(): EligibilityPage {
  return { schemaVersion: 'DESTINATION_DELIVERY_ELIGIBILITY_1', site: { id: site, code: 'TEST-DEST', type: 'STATION', areaCode: 'A2', version: 1 }, items: [{ parcelId: parcel, shipmentId: shipment, barcode: 'AP-P-' + parcel.replaceAll('-', ''), custodyVersion: 3, route: { serviceCode: 'ROAD_STANDARD', datasetVersion: 'D1', destinationAreaCode: 'A2' }, status: 'ELIGIBLE', reasons: [] }], totalHeld: 1, nextAfter: null };
}

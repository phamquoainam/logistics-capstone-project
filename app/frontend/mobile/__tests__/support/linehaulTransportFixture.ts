import type {
  LinehaulTransport,
  LinehaulTrip,
  LinehaulTripSummary,
} from '../../src/features/linehaul/linehaulTransport';

const ASSIGNED_DRIVER_ID = '11111111-1111-4111-8111-111111111111';

const assignedTripSummary: LinehaulTripSummary = {
  id: 'trip-test-001',
  code: 'AP-T-00000000000000000000000000000001',
  status: 'ASSIGNED',
  manifestId: 'manifest-test-001',
  manifestVersion: 1,
  sealId: 'seal-test-001',
  itemCount: 2,
  originSiteId: 'site-origin-001',
  destinationCode: 'HUB-HCM-01',
};

const assignedTrip: LinehaulTrip = {
  ...assignedTripSummary,
  items: [
    { parcelId: 'parcel-test-001', barcode: 'AP-P-00000000000000000000000000000001' },
    { parcelId: 'parcel-test-002', barcode: 'AP-P-00000000000000000000000000000002' },
  ],
};

export function createScopedFixtureLinehaulTransport(
  authenticatedDriverId: string,
): LinehaulTransport {
  return {
    async listAssignedTrips() {
      const items = authenticatedDriverId === ASSIGNED_DRIVER_ID
        ? [assignedTripSummary]
        : [];
      return { items, total: items.length, nextAfter: null };
    },
    async getAssignedTrip(tripId) {
      if (authenticatedDriverId !== ASSIGNED_DRIVER_ID || tripId !== assignedTrip.id) {
        throw new Error('Trip not found');
      }
      return assignedTrip;
    },
  };
}

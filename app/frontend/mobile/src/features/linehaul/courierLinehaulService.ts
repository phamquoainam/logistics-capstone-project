import type { CourierAuthSessionManager } from '../auth/courierAuthSession';
import type {
  CourierNativeApiClient,
  CourierTrip,
  CourierTripSummary,
} from '../../platform/api/courierNativeApi';
import type {
  LinehaulTransport,
  LinehaulTrip,
  LinehaulTripPage,
  LinehaulTripSummary,
} from './linehaulTransport';

export class CourierLinehaulService {
  constructor(private readonly transport: LinehaulTransport) {}

  listTrips(after: string | null = null): Promise<LinehaulTripPage> {
    return this.transport.listAssignedTrips(after);
  }

  getTrip(tripId: string): Promise<LinehaulTrip> {
    return this.transport.getAssignedTrip(tripId);
  }
}

function mapTripSummary(trip: CourierTripSummary): LinehaulTripSummary {
  return {
    id: trip.id,
    code: trip.code,
    status: trip.state,
    manifestId: trip.manifestId,
    manifestVersion: trip.manifestVersion,
    sealId: trip.sealId,
    itemCount: trip.itemCount,
    originSiteId: trip.route.originSiteId,
    destinationCode: trip.route.destinationCode,
  };
}

function mapTrip(trip: CourierTrip): LinehaulTrip {
  return {
    ...mapTripSummary({
      ...trip,
      sealId: trip.seal.id,
      itemCount: trip.items.length,
    }),
    items: trip.items.map(({ parcelId, barcode }) => ({ parcelId, barcode })),
  };
}

export function createCourierLinehaulService(
  api: CourierNativeApiClient,
  sessionManager: CourierAuthSessionManager,
): CourierLinehaulService {
  return new CourierLinehaulService({
    listAssignedTrips: (after) =>
      sessionManager.runAuthenticated(async (accessToken) => {
        const page = await api.getAssignedTrips(accessToken, after ?? undefined);
        return {
          items: page.items.map(mapTripSummary),
          total: page.total,
          nextAfter: page.nextAfter,
        };
      }),
    getAssignedTrip: (tripId) =>
      sessionManager.runAuthenticated(async (accessToken) =>
        mapTrip(await api.getAssignedTrip(accessToken, tripId)),
      ),
  });
}

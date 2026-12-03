import {
  createScopedFixtureLinehaulTransport,
  type LinehaulActionResult,
  type LinehaulTransport,
  type LinehaulTripFixture,
} from './linehaulTransport';

export class CourierLinehaulService {
  constructor(private readonly transport: LinehaulTransport =
    createScopedFixtureLinehaulTransport()) {}

  listTrips(driverId: string): Promise<LinehaulTripFixture[]> {
    return this.transport.listAssignedTrips(driverId);
  }

  acknowledgeHandover(params: {
    tripId: string;
    driverId: string;
    sealId: string;
  }): Promise<LinehaulActionResult> {
    return this.transport.acknowledgeHandover({
      ...params,
      operationId: `handover-${params.tripId}-${params.driverId}`,
    });
  }

  depart(params: {
    tripId: string;
    driverId: string;
  }): Promise<LinehaulActionResult> {
    return this.transport.depart({
      ...params,
      operationId: `depart-${params.tripId}-${params.driverId}`,
    });
  }

  arrive(params: {
    tripId: string;
    driverId: string;
  }): Promise<LinehaulActionResult> {
    return this.transport.arrive({
      ...params,
      operationId: `arrive-${params.tripId}-${params.driverId}`,
    });
  }

  recordIncident(params: {
    tripId: string;
    driverId: string;
    reason: string;
  }) {
    return this.transport.recordIncident({
      ...params,
      operationId: `incident-${params.tripId}-${params.driverId}-${params.reason}`,
    });
  }
}

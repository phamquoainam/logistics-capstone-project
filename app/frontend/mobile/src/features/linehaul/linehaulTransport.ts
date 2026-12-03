export type LinehaulTripStatus =
  | 'ASSIGNED'
  | 'HANDOVER_CONFIRMED'
  | 'IN_TRANSIT'
  | 'ARRIVED';

export interface LinehaulTripFixture {
  id: string;
  driverId: string;
  origin: string;
  destination: string;
  manifestId: string;
  sealId: string;
  sealState: 'SEALED' | 'INVALID';
  expectedParcelCount: number;
  status: LinehaulTripStatus;
  custodyHolder: 'STATION';
}

export type LinehaulRejectionReason =
  | 'WRONG_DRIVER'
  | 'INVALID_SEAL'
  | 'NOT_HANDOVER_CONFIRMED'
  | 'ALREADY_DEPARTED'
  | 'ALREADY_ARRIVED';

export interface LinehaulActionResult {
  accepted: boolean;
  tripId: string;
  status: LinehaulTripStatus;
  reason?: LinehaulRejectionReason;
  custodyChanged: false;
  operationId: string;
}

export interface LinehaulTransport {
  listAssignedTrips(driverId: string): Promise<LinehaulTripFixture[]>;
  acknowledgeHandover(params: {
    tripId: string;
    driverId: string;
    sealId: string;
    operationId: string;
  }): Promise<LinehaulActionResult>;
  depart(params: {
    tripId: string;
    driverId: string;
    operationId: string;
  }): Promise<LinehaulActionResult>;
  arrive(params: {
    tripId: string;
    driverId: string;
    operationId: string;
  }): Promise<LinehaulActionResult>;
  recordIncident(params: {
    tripId: string;
    driverId: string;
    reason: string;
    operationId: string;
  }): Promise<{ accepted: true; tripId: string; operationId: string }>;
}

export function createScopedFixtureLinehaulTransport(): LinehaulTransport {
  const trips = new Map<string, LinehaulTripFixture>([
    [
      'trip-m0-001',
      {
        id: 'trip-m0-001',
        driverId: '11111111-1111-4111-8111-111111111111',
        origin: 'STA-HCM-01',
        destination: 'HUB-HCM-01',
        manifestId: 'manifest-m0-001',
        sealId: 'seal-m0-001',
        sealState: 'SEALED',
        expectedParcelCount: 2,
        status: 'ASSIGNED',
        custodyHolder: 'STATION',
      },
    ],
  ]);
  const operationResults = new Map<string, unknown>();

  return {
    async listAssignedTrips(driverId) {
      return [...trips.values()].filter((trip) => trip.driverId === driverId);
    },

    async acknowledgeHandover({ tripId, driverId, sealId, operationId }) {
      const existing = operationResults.get(operationId);
      if (existing) return existing as LinehaulActionResult;

      const trip = trips.get(tripId);
      if (!trip || trip.driverId !== driverId) {
        return {
          accepted: false,
          tripId,
          status: trip?.status ?? 'ASSIGNED',
          reason: 'WRONG_DRIVER',
          custodyChanged: false,
          operationId,
        };
      }
      if (trip.sealId !== sealId || trip.sealState !== 'SEALED') {
        return {
          accepted: false,
          tripId,
          status: trip.status,
          reason: 'INVALID_SEAL',
          custodyChanged: false,
          operationId,
        };
      }

      trip.status = 'HANDOVER_CONFIRMED';
      const result: LinehaulActionResult = {
        accepted: true,
        tripId,
        status: trip.status,
        custodyChanged: false,
        operationId,
      };
      operationResults.set(operationId, result);
      return result;
    },

    async depart({ tripId, driverId, operationId }) {
      const existing = operationResults.get(operationId);
      if (existing) return existing as LinehaulActionResult;

      const trip = trips.get(tripId);
      if (!trip || trip.driverId !== driverId) {
        return {
          accepted: false,
          tripId,
          status: trip?.status ?? 'ASSIGNED',
          reason: 'WRONG_DRIVER',
          custodyChanged: false,
          operationId,
        };
      }
      if (trip.status === 'ASSIGNED') {
        return {
          accepted: false,
          tripId,
          status: trip.status,
          reason: 'NOT_HANDOVER_CONFIRMED',
          custodyChanged: false,
          operationId,
        };
      }
      if (trip.status === 'IN_TRANSIT' || trip.status === 'ARRIVED') {
        return {
          accepted: false,
          tripId,
          status: trip.status,
          reason: 'ALREADY_DEPARTED',
          custodyChanged: false,
          operationId,
        };
      }

      trip.status = 'IN_TRANSIT';
      const result: LinehaulActionResult = {
        accepted: true,
        tripId,
        status: trip.status,
        custodyChanged: false,
        operationId,
      };
      operationResults.set(operationId, result);
      return result;
    },

    async arrive({ tripId, driverId, operationId }) {
      const existing = operationResults.get(operationId);
      if (existing) return existing as LinehaulActionResult;

      const trip = trips.get(tripId);
      if (!trip || trip.driverId !== driverId) {
        return {
          accepted: false,
          tripId,
          status: trip?.status ?? 'ASSIGNED',
          reason: 'WRONG_DRIVER',
          custodyChanged: false,
          operationId,
        };
      }
      if (trip.status !== 'IN_TRANSIT') {
        return {
          accepted: false,
          tripId,
          status: trip.status,
          reason: trip.status === 'ARRIVED'
            ? 'ALREADY_ARRIVED'
            : 'NOT_HANDOVER_CONFIRMED',
          custodyChanged: false,
          operationId,
        };
      }

      trip.status = 'ARRIVED';
      const result: LinehaulActionResult = {
        accepted: true,
        tripId,
        status: trip.status,
        custodyChanged: false,
        operationId,
      };
      operationResults.set(operationId, result);
      return result;
    },

    async recordIncident({ tripId, operationId }) {
      if (operationResults.has(operationId)) {
        return { accepted: true, tripId, operationId };
      }
      operationResults.set(operationId, { accepted: true, tripId, operationId });
      return { accepted: true, tripId, operationId };
    },
  };
}

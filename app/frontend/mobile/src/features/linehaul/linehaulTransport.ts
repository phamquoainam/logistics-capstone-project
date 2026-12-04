export interface LinehaulTripSummary {
  id: string;
  code: string;
  status: 'ASSIGNED';
  manifestId: string;
  manifestVersion: number;
  sealId: string;
  itemCount: number;
  originSiteId: string;
  destinationCode: string;
}

export interface LinehaulTrip extends LinehaulTripSummary {
  items: {
    parcelId: string;
    barcode: string;
  }[];
}

export interface LinehaulTripPage {
  items: LinehaulTripSummary[];
  total: number;
  nextAfter: string | null;
}

export interface LinehaulTransport {
  listAssignedTrips(after: string | null): Promise<LinehaulTripPage>;
  getAssignedTrip(tripId: string): Promise<LinehaulTrip>;
}

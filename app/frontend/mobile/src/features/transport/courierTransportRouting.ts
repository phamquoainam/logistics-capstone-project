import type {
  CourierLinehaulRoute,
  CourierLinehaulTransportEvent,
  CourierLinehaulTransportTrip,
  CourierLinehaulTransportTripSummary,
} from '../../platform/api/courierNativeApi';
import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { incidentVersion } from '../incidents/courierLinehaulIncidents';

export interface CourierRouteReference {
  routeVersion: number;
  routeRevisionId: string | null;
}

export interface CourierEffectiveRoute extends CourierRouteReference {
  schemaVersion: 'LINEHAUL_EFFECTIVE_ROUTE_2';
  tripId: string;
  tripVersion: number;
  assignmentId: string;
  assignmentVersion: number;
  manifestId: string;
  manifestVersion: number;
  sealId: string;
  routeKind: 'ORIGINAL' | 'REROUTED';
  originalDestinationSiteId: string;
  effectiveLeg: CourierLinehaulRoute;
  continuationStatus: 'NOT_CAPTURED' | 'APPROVED';
  continuations: { finalSiteId: string; hops: CourierLinehaulRoute[] }[];
}

export interface CourierRoutedTransportWorkspace {
  schemaVersion: 'LINEHAUL_TRANSPORT_ROUTING_2';
  trip: CourierLinehaulTransportTrip;
  handoverId: string | null;
  departure: CourierLinehaulTransportEvent | null;
  arrival: CourierLinehaulTransportEvent | null;
  courierHeldParcelIds: string[];
  canDepart: boolean;
  canArrive: boolean;
  effectiveRoute: CourierEffectiveRoute;
  departureRoute: CourierEffectiveRoute | null;
  arrivalRoute: CourierEffectiveRoute | null;
}

const states = ['ASSIGNED', 'HANDOVER_CONFIRMED', 'IN_TRANSIT', 'ARRIVED', 'RECEIVING', 'RECEIVED'];
const routeKeys = [
  'originSiteId', 'originSiteVersion', 'destinationSiteId', 'destinationCode',
  'destinationSiteVersion', 'linkId', 'linkVersion', 'datasetVersion', 'serviceCode',
  'originAreaCode', 'destinationAreaCode', 'effectiveFrom', 'effectiveTo',
] as const satisfies readonly (keyof CourierLinehaulRoute)[];

function invalid(): never {
  throw new Error('INVALID_ROUTED_TRANSPORT_RESPONSE');
}

function exact(value: unknown, keys: readonly string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
      || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
  return value as Record<string, unknown>;
}

function timestamp(value: unknown): value is string {
  return typeof value === 'string' && Number.isFinite(Date.parse(value));
}

export function validCourierRouteReference(value: unknown): value is CourierRouteReference {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
  const row = value as Record<string, unknown>;
  return Object.keys(row).length === 2 && Object.hasOwn(row, 'routeVersion') && Object.hasOwn(row, 'routeRevisionId')
    && (row.routeVersion === 0 ? row.routeRevisionId === null
      : incidentVersion(row.routeVersion) && deliveryUuid(row.routeRevisionId));
}

function parseLeg(value: unknown, origin?: string): CourierLinehaulRoute {
  const leg = exact(value, routeKeys);
  const code = /^[A-Z0-9][A-Z0-9-]{0,31}$/;
  if (!deliveryUuid(leg.originSiteId) || origin !== undefined && leg.originSiteId !== origin
      || !deliveryUuid(leg.destinationSiteId) || leg.originSiteId === leg.destinationSiteId
      || !deliveryUuid(leg.linkId) || !incidentVersion(leg.linkVersion)
      || !incidentVersion(leg.originSiteVersion) || !incidentVersion(leg.destinationSiteVersion)
      || ![leg.destinationCode, leg.originAreaCode, leg.destinationAreaCode].every(v => typeof v === 'string' && code.test(v))
      || typeof leg.datasetVersion !== 'string' || !/^[A-Z0-9][A-Z0-9_-]{0,63}$/.test(leg.datasetVersion)
      || typeof leg.serviceCode !== 'string' || !/^[A-Z][A-Z0-9_]{0,31}$/.test(leg.serviceCode)
      || !timestamp(leg.effectiveFrom)
      || leg.effectiveTo !== null && (!timestamp(leg.effectiveTo) || Date.parse(leg.effectiveTo) <= Date.parse(leg.effectiveFrom))) invalid();
  return leg as unknown as CourierLinehaulRoute;
}

type Trip = CourierLinehaulTransportTrip | CourierLinehaulTransportTripSummary;
const tripKeys = ['id', 'code', 'version', 'state', 'manifestId', 'manifestVersion', 'route', 'assignment', 'createdAt', 'updatedAt'];

export function parseCourierRoutedTrip(value: unknown, withItems: true): CourierLinehaulTransportTrip;
export function parseCourierRoutedTrip(value: unknown, withItems: false): CourierLinehaulTransportTripSummary;
export function parseCourierRoutedTrip(value: unknown, withItems: boolean): Trip {
  const trip = exact(value, [...tripKeys, ...(withItems ? ['seal', 'items', 'provenance'] : ['sealId', 'itemCount'])]);
  const assignment = exact(trip.assignment, ['id', 'version', 'driverId', 'driverDisplayName']);
  if (!deliveryUuid(trip.id) || typeof trip.code !== 'string' || !trip.code.trim() || trip.code.length > 80
      || !incidentVersion(trip.version) || typeof trip.state !== 'string' || !states.includes(trip.state)
      || !deliveryUuid(trip.manifestId) || !incidentVersion(trip.manifestVersion)
      || !deliveryUuid(assignment.id) || !deliveryUuid(assignment.driverId)
      || typeof assignment.driverDisplayName !== 'string' || !assignment.driverDisplayName.trim()
      || !incidentVersion(assignment.version) || assignment.version > trip.version
      || !timestamp(trip.createdAt) || !timestamp(trip.updatedAt)) invalid();
  parseLeg(trip.route);
  if (withItems) {
    const seal = exact(trip.seal, ['id', 'manifestVersion', 'sealedAt']);
    if (!deliveryUuid(seal.id) || seal.manifestVersion !== trip.manifestVersion || !timestamp(seal.sealedAt)
        || trip.provenance !== 'LOCAL_TEST' || !Array.isArray(trip.items)
        || !trip.items.length || trip.items.length > 200) invalid();
    const seen = new Set<string>();
    for (const value of trip.items) {
      const item = exact(value, ['parcelId', 'shipmentId', 'barcode']);
      if (!deliveryUuid(item.parcelId) || !deliveryUuid(item.shipmentId) || seen.has(item.parcelId)
          || item.barcode !== 'AP-P-' + item.parcelId.replaceAll('-', '')) invalid();
      seen.add(item.parcelId);
    }
  } else if (!deliveryUuid(trip.sealId) || !incidentVersion(trip.itemCount) || trip.itemCount > 200) {
    invalid();
  }
  return trip as unknown as Trip;
}

export function parseCourierEffectiveRoute(value: unknown, trip: Trip): CourierEffectiveRoute {
  const route = exact(value, [
    'schemaVersion', 'tripId', 'tripVersion', 'assignmentId', 'assignmentVersion',
    'manifestId', 'manifestVersion', 'sealId', 'routeKind', 'routeVersion', 'routeRevisionId',
    'originalDestinationSiteId', 'effectiveLeg', 'continuationStatus', 'continuations',
  ]);
  const reference = { routeVersion: route.routeVersion, routeRevisionId: route.routeRevisionId };
  if (route.schemaVersion !== 'LINEHAUL_EFFECTIVE_ROUTE_2'
      || route.tripId !== trip.id || route.tripVersion !== trip.version
      || route.assignmentId !== trip.assignment.id || route.assignmentVersion !== trip.assignment.version
      || route.manifestId !== trip.manifestId || route.manifestVersion !== trip.manifestVersion
      || route.sealId !== ('seal' in trip ? trip.seal.id : trip.sealId)
      || route.originalDestinationSiteId !== trip.route.destinationSiteId
      || !validCourierRouteReference(reference) || !Array.isArray(route.continuations)) invalid();

  const phase = states.indexOf(trip.state);
  const minimum = trip.assignment.version + Math.min(phase, 4) + reference.routeVersion;
  if (phase < 0 || !Number.isSafeInteger(minimum)
      || (phase < 4 ? trip.version !== minimum : trip.version < minimum)) invalid();
  const effectiveLeg = parseLeg(route.effectiveLeg, trip.route.originSiteId);
  const shipmentCount = 'items' in trip ? new Set(trip.items.map(item => item.shipmentId)).size : null;
  if (route.routeKind === 'ORIGINAL') {
    if (reference.routeVersion !== 0 || route.continuationStatus !== 'NOT_CAPTURED' || route.continuations.length !== 0
        || routeKeys.some(key => effectiveLeg[key] !== trip.route[key])) invalid();
  } else if (route.routeKind !== 'REROUTED' || reference.routeVersion < 1 || route.continuationStatus !== 'APPROVED'
      || route.continuations.length < 1
      || (shipmentCount !== null ? route.continuations.length !== shipmentCount
        : !('itemCount' in trip) || route.continuations.length > trip.itemCount)) invalid();

  for (const value of route.continuations) {
    const path = exact(value, ['finalSiteId', 'hops']);
    if (!deliveryUuid(path.finalSiteId) || !Array.isArray(path.hops) || path.hops.length > 4) invalid();
    let current = effectiveLeg;
    const visited = new Set([current.originSiteId, current.destinationSiteId]);
    for (const value of path.hops) {
      const hop = parseLeg(value, current.destinationSiteId);
      if (hop.originSiteVersion !== current.destinationSiteVersion || visited.has(hop.destinationSiteId)) invalid();
      visited.add(hop.destinationSiteId);
      current = hop;
    }
    if (current.destinationSiteId !== path.finalSiteId) invalid();
  }
  return route as unknown as CourierEffectiveRoute;
}

export function parseCourierRoutedTripPage(page: Record<string, unknown>, limit: number, after?: string) {
  if (!Array.isArray(page.items) || page.items.length > limit
      || typeof page.total !== 'number' || !Number.isSafeInteger(page.total)
      || page.total < page.items.length) invalid();
  let previous = after;
  const items = page.items.map(value => {
    const item = exact(value, ['trip', 'effectiveRoute']);
    const trip = parseCourierRoutedTrip(item.trip, false);
    if (previous !== undefined && trip.id <= previous) invalid();
    previous = trip.id;
    return { ...trip, effectiveRoute: parseCourierEffectiveRoute(item.effectiveRoute, trip) };
  });
  if (page.nextAfter !== null && (!deliveryUuid(page.nextAfter)
      || items.length !== limit || page.nextAfter !== previous)) invalid();
  return { items, total: page.total, nextAfter: page.nextAfter };
}

export function parseCourierRoutedTransportPage(value: unknown, limit: number, after?: string) {
  const page = exact(value, ['schemaVersion', 'items', 'total', 'nextAfter']);
  if (page.schemaVersion !== 'LINEHAUL_TRANSPORT_PAGE_ROUTING_2') invalid();
  return parseCourierRoutedTripPage(page, limit, after);
}

function parseEvent(value: unknown, operation: 'DEPART' | 'ARRIVE', trip: Trip, handoverId: string | null) {
  if (value === null) return null;
  const event = exact(value, ['id', 'operation', 'tripVersion', 'occurredAt', 'handoverId', 'departureEventId']);
  if (!deliveryUuid(event.id) || event.operation !== operation || !incidentVersion(event.tripVersion)
      || event.tripVersion > trip.version || !timestamp(event.occurredAt)
      || !handoverId || event.handoverId !== handoverId
      || (operation === 'DEPART' ? event.departureEventId !== null : !deliveryUuid(event.departureEventId))) invalid();
  return event as unknown as CourierLinehaulTransportEvent;
}

export function parseCourierRoutedTransportWorkspace(value: unknown, tripId: string): CourierRoutedTransportWorkspace {
  const workspace = exact(value, ['schemaVersion', 'trip', 'handoverId', 'departure', 'arrival', 'courierHeldParcelIds',
    'canDepart', 'canArrive', 'effectiveRoute', 'departureRoute', 'arrivalRoute']);
  const trip = parseCourierRoutedTrip(workspace.trip, true);
  const phase = states.indexOf(trip.state);
  if (workspace.schemaVersion !== 'LINEHAUL_TRANSPORT_ROUTING_2' || trip.id !== tripId
      || (phase === 0 ? workspace.handoverId !== null : !deliveryUuid(workspace.handoverId))
      || typeof workspace.canDepart !== 'boolean' || (workspace.canDepart && phase !== 1)
      || typeof workspace.canArrive !== 'boolean' || (workspace.canArrive && phase !== 2)
      || !Array.isArray(workspace.courierHeldParcelIds)) invalid();
  const expected = new Set(trip.items.map(item => item.parcelId));
  const held = new Set(workspace.courierHeldParcelIds);
  if (held.size !== workspace.courierHeldParcelIds.length || [...held].some(id => !expected.has(id))
      || ((phase === 0 || phase === 5) && held.size !== 0)
      || ((phase >= 1 && phase <= 3) && held.size !== expected.size)
      || (phase === 4 && (held.size === 0 || held.size === expected.size))) invalid();
  const handoverId = workspace.handoverId as string | null;
  const departure = parseEvent(workspace.departure, 'DEPART', trip, handoverId);
  const arrival = parseEvent(workspace.arrival, 'ARRIVE', trip, handoverId);
  if (Boolean(departure) !== (phase >= 2) || Boolean(arrival) !== (phase >= 3)
      || (arrival && (!departure || arrival.id === departure.id || arrival.departureEventId !== departure.id
        || arrival.tripVersion <= departure.tripVersion || Date.parse(arrival.occurredAt) < Date.parse(departure.occurredAt)))) invalid();
  const effectiveRoute = parseCourierEffectiveRoute(workspace.effectiveRoute, trip);
  function phaseRoute(value: unknown, event: CourierLinehaulTransportEvent | null, state: 'IN_TRANSIT' | 'ARRIVED') {
    if (!event) {
      if (value !== null) invalid();
      return null;
    }
    const route = parseCourierEffectiveRoute(value, { ...trip, version: event.tripVersion, state });
    if (route.routeVersion > effectiveRoute.routeVersion
        || (state === 'ARRIVED' && route.routeVersion !== effectiveRoute.routeVersion)
        || (route.routeVersion === effectiveRoute.routeVersion
          && (route.routeRevisionId !== effectiveRoute.routeRevisionId
            || routeKeys.some(key => route.effectiveLeg[key] !== effectiveRoute.effectiveLeg[key])))) invalid();
    return route;
  }
  const departureRoute = phaseRoute(workspace.departureRoute, departure, 'IN_TRANSIT');
  const arrivalRoute = phaseRoute(workspace.arrivalRoute, arrival, 'ARRIVED');
  return { ...workspace, trip, effectiveRoute, departureRoute, arrivalRoute } as CourierRoutedTransportWorkspace;
}

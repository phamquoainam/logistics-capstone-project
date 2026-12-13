import { CustomerApiError } from './client';
import { tripUuid } from './linehaul-planning';
import type { LifecycleSummary, LifecycleTrip } from './linehaul-planning';
import { parseSortingRoute } from './station-sorting';
import type { SortingRoute } from './station-sorting';

export type RouteReference = { routeVersion: number; routeRevisionId: string | null };
export type EffectiveRoute = RouteReference & { schemaVersion: 'LINEHAUL_EFFECTIVE_ROUTE_2'; tripId: string; tripVersion: number; assignmentId: string; assignmentVersion: number; manifestId: string; manifestVersion: number; sealId: string; routeKind: 'ORIGINAL' | 'REROUTED'; originalDestinationSiteId: string; effectiveLeg: SortingRoute; continuationStatus: 'NOT_CAPTURED' | 'APPROVED'; continuations: { finalSiteId: string; hops: SortingRoute[] }[] };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(k => Object.hasOwn(value, k))) return invalid();
  return value as Record<string, unknown>;
}
export function validRouteReference(value: RouteReference): boolean {
  return !!value && Object.keys(value).length === 2 && Object.hasOwn(value, 'routeVersion') && Object.hasOwn(value, 'routeRevisionId') && Number.isSafeInteger(value.routeVersion)
    && (value.routeVersion === 0 ? value.routeRevisionId === null : value.routeVersion > 0 && tripUuid(value.routeRevisionId));
}
export function validateRoutedTripPage(
  items: readonly { trip: Pick<LifecycleSummary, 'id'> }[],
  total: unknown, nextAfter: unknown, limit: number, after?: string,
) {
  if (typeof total !== 'number' || !Number.isSafeInteger(total) || total < items.length || items.length > limit) return invalid();
  let previous = after;
  for (const { trip } of items) {
    if (previous !== undefined && trip.id <= previous) return invalid();
    previous = trip.id;
  }
  // Trips before a cursor count toward the total even when this page is empty.
  if (nextAfter === null) {
    if (after === undefined && total !== items.length) return invalid();
  } else if (!tripUuid(nextAfter) || items.length !== limit || !items.length || nextAfter !== previous || total <= items.length) {
    return invalid();
  }
}

export function parseEffectiveRoute(value: unknown, trip: LifecycleTrip | LifecycleSummary): EffectiveRoute {
  const e = object(value, ['schemaVersion', 'tripId', 'tripVersion', 'assignmentId', 'assignmentVersion', 'manifestId', 'manifestVersion', 'sealId', 'routeKind', 'routeVersion', 'routeRevisionId', 'originalDestinationSiteId', 'effectiveLeg', 'continuationStatus', 'continuations']);
  if (e.schemaVersion !== 'LINEHAUL_EFFECTIVE_ROUTE_2' || e.tripId !== trip.id || e.tripVersion !== trip.version || e.assignmentId !== trip.assignment.id || e.assignmentVersion !== trip.assignment.version
    || e.manifestId !== trip.manifestId || e.manifestVersion !== trip.manifestVersion || e.sealId !== ('seal' in trip ? trip.seal.id : trip.sealId) || e.originalDestinationSiteId !== trip.route.destinationSiteId
    || !validRouteReference({ routeVersion: Number(e.routeVersion), routeRevisionId: e.routeRevisionId as string | null }) || typeof e.routeVersion !== 'number' || e.routeVersion > trip.version - trip.assignment.version || !Array.isArray(e.continuations)) return invalid();
  const step = ['ASSIGNED', 'HANDOVER_CONFIRMED', 'IN_TRANSIT', 'ARRIVED', 'RECEIVING', 'RECEIVED'].indexOf(trip.state);
  const minimum = trip.assignment.version + Math.min(step, 4) + Number(e.routeVersion);
  if (step < 0 || !Number.isSafeInteger(minimum) || (step < 4 ? trip.version !== minimum : trip.version < minimum)) return invalid();
  const effectiveLeg = parseSortingRoute(e.effectiveLeg, trip.route.originSiteId);
  if (e.routeKind === 'ORIGINAL') {
    if (e.routeVersion !== 0 || e.routeRevisionId !== null || e.continuationStatus !== 'NOT_CAPTURED' || e.continuations.length || Object.keys(trip.route).some(k => effectiveLeg[k as keyof SortingRoute] !== trip.route[k as keyof SortingRoute])) return invalid();
  } else if (e.routeKind !== 'REROUTED' || Number(e.routeVersion) < 1 || e.continuationStatus !== 'APPROVED' || e.continuations.length < 1 || e.continuations.length > ('items' in trip ? new Set(trip.items.map(i => i.shipmentId)).size : trip.itemCount)) return invalid();
  const continuations = e.continuations.map(value => {
    const c = object(value, ['finalSiteId', 'hops']);
    if (!tripUuid(c.finalSiteId) || !Array.isArray(c.hops) || c.hops.length > 4) return invalid();
    let current = effectiveLeg.destinationSiteId, version = effectiveLeg.destinationSiteVersion;
    const seen = new Set([effectiveLeg.originSiteId, current]);
    const hops = c.hops.map(h => {
      const hop = parseSortingRoute(h, current);
      if (hop.originSiteVersion !== version || seen.has(hop.destinationSiteId)) return invalid();
      seen.add(hop.destinationSiteId);current = hop.destinationSiteId;version = hop.destinationSiteVersion;return hop;
    });
    if (current !== c.finalSiteId) return invalid();
    return { finalSiteId: c.finalSiteId, hops };
  });
  if (e.routeKind === 'REROUTED' && 'items' in trip && continuations.length !== new Set(trip.items.map(i => i.shipmentId)).size) return invalid();
  return { ...e, effectiveLeg, continuations } as EffectiveRoute;
}

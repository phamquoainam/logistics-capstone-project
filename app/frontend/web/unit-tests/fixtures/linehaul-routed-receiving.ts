import { id, partialFixture } from './linehaul-receiving';
import type { RoutedReceivingWorkspace } from '../../src/customer/linehaul-receiving';
import type { EffectiveRoute } from '../../src/customer/linehaul-route';
// Explicit synthetic decoder/presentation input, never PG/custody/runtime evidence.
export const receiver = id(70);
export function routedPartialFixture(): RoutedReceivingWorkspace {
  const w = partialFixture();w.trip.version++;w.arrival.tripVersion++;for (const r of w.receivingReceipts) r.tripVersion++;
  const leg = { ...w.trip.route, destinationSiteId: receiver, destinationCode: 'SYNTHETIC-ALT-HUB', linkId: id(71) };
  const onward = { ...leg, originSiteId: receiver, originSiteVersion: leg.destinationSiteVersion, destinationSiteId: id(72), destinationCode: 'SYNTHETIC-FINAL', linkId: id(73) };
  const route: EffectiveRoute = { schemaVersion: 'LINEHAUL_EFFECTIVE_ROUTE_2', tripId: w.trip.id, tripVersion: w.trip.version, assignmentId: w.trip.assignment.id, assignmentVersion: w.trip.assignment.version, manifestId: w.trip.manifestId, manifestVersion: w.trip.manifestVersion, sealId: w.trip.seal.id, routeKind: 'REROUTED', routeVersion: 1, routeRevisionId: id(74), originalDestinationSiteId: w.trip.route.destinationSiteId, effectiveLeg: leg, continuationStatus: 'APPROVED', continuations: [{ finalSiteId: id(72), hops: [onward] }] };
  return { ...w, schemaVersion: 'LINEHAUL_RECEIVING_ROUTING_2', destinationSiteId: receiver, effectiveRoute: route, arrivalRoute: { ...structuredClone(route), tripVersion: w.arrival.tripVersion } };
}

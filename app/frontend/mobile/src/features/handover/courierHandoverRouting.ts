import type { CourierLinehaulTripPage, CourierLinehaulWorkspace } from '../../platform/api/courierNativeApi';
import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { incidentVersion } from '../incidents/courierLinehaulIncidents';
import {
  parseCourierEffectiveRoute, parseCourierRoutedTrip, parseCourierRoutedTripPage,
  type CourierEffectiveRoute,
} from '../transport/courierTransportRouting';

export type CourierRoutedHandoverWorkspace = CourierLinehaulWorkspace & {
  schemaVersion: 'LINEHAUL_HANDOVER_ROUTING_2';
  effectiveRoute: CourierEffectiveRoute;
};

function invalid(): never {
  throw new Error('INVALID_ROUTED_HANDOVER_RESPONSE');
}

function exact(value: unknown, keys: readonly string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
      || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
  return value as Record<string, unknown>;
}

function isHandoverState(state: string): state is 'ASSIGNED' | 'HANDOVER_CONFIRMED' {
  return state === 'ASSIGNED' || state === 'HANDOVER_CONFIRMED';
}

export function parseCourierRoutedHandoverPage(value: unknown, limit: number, after?: string): CourierLinehaulTripPage {
  const page = exact(value, ['schemaVersion', 'siteId', 'items', 'total', 'nextAfter', 'canHandover']);
  if (page.schemaVersion !== 'LINEHAUL_HANDOVER_PAGE_ROUTING_2' || page.siteId !== null || page.canHandover !== false) invalid();
  const result = parseCourierRoutedTripPage(page, limit, after);
  if (result.nextAfter !== null ? result.total <= result.items.length
    : after === undefined && result.total !== result.items.length) invalid();
  // V82 lists all six phases. Validate every row and the raw cursor before
  // selecting the two phases that permit a Courier handover detail read.
  const items = result.items.flatMap(item =>
    isHandoverState(item.state) ? [{ ...item, state: item.state }] : []);
  return { ...result, items };
}

export function parseCourierRoutedHandoverWorkspace(value: unknown, tripId: string): CourierRoutedHandoverWorkspace {
  const workspace = exact(value, ['schemaVersion', 'trip', 'scans', 'driverConfirmed', 'handover', 'canHandover', 'effectiveRoute']);
  if (workspace.schemaVersion !== 'LINEHAUL_HANDOVER_ROUTING_2') invalid();
  const trip = parseCourierRoutedTrip(workspace.trip, true);
  if (trip.id !== tripId || !isHandoverState(trip.state)) invalid();
  const scans = exact(workspace.scans, ['sealVerified', 'parcelIds']);
  const expected = new Set(trip.items.map(item => item.parcelId));
  if (typeof scans.sealVerified !== 'boolean' || !Array.isArray(scans.parcelIds)
      || new Set(scans.parcelIds).size !== scans.parcelIds.length || scans.parcelIds.some(id => !expected.has(id))
      || !scans.sealVerified && scans.parcelIds.length !== 0) invalid();
  const effectiveRoute = parseCourierEffectiveRoute(workspace.effectiveRoute, trip);
  const result = { ...workspace, trip, effectiveRoute } as CourierRoutedHandoverWorkspace;
  requireHandoverState(result);
  return result;
}

// The same transfer evidence is required after a fresh login on either read profile.
export function requireHandoverState(workspace: CourierLinehaulWorkspace) {
  const { trip } = workspace;
  if (!isHandoverState(trip.state) || typeof workspace.driverConfirmed !== 'boolean'
      || typeof workspace.canHandover !== 'boolean') invalid();
  if (trip.state === 'HANDOVER_CONFIRMED') {
    const handover = exact(workspace.handover, ['movementId', 'tripVersion', 'confirmedAt']);
    if (!deliveryUuid(handover.movementId) || !incidentVersion(handover.tripVersion) || handover.tripVersion > trip.version
        || typeof handover.confirmedAt !== 'string' || !Number.isFinite(Date.parse(handover.confirmedAt))
        || workspace.canHandover || !workspace.driverConfirmed) invalid();
  } else if (workspace.handover !== null) {
    invalid();
  }
}

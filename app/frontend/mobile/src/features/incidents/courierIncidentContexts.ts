import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { incidentVersion, type CourierIncidentReport } from './courierLinehaulIncidents';

/** Report facts only. A Transport Trip is structurally compatible; this is not
 * a fabricated Transport workspace, custody snapshot or action permission. */
export interface CourierIncidentTrip {
  id: string; code: string; version: number;
  state: CourierIncidentReport['evidence']['lifecycleState'];
  assignment: { id: string; version: number; driverId: string };
  route: { originSiteId: string; destinationSiteId: string };
  manifestId: string; manifestVersion: number; seal: { id: string };
}
export interface CourierIncidentContext {
  schemaVersion: 'LINEHAUL_INCIDENT_CONTEXT_1';
  tripId: string; tripCode: string; tripVersion: number;
  lifecycleState: CourierIncidentTrip['state']; driverId: string;
  assignmentId: string; assignmentVersion: number;
  originSiteId: string; destinationSiteId: string;
  manifestId: string; manifestVersion: number; sealId: string;
}
export interface CourierIncidentContextPage {
  schemaVersion: 'LINEHAUL_INCIDENT_CONTEXT_PAGE_1';
  availability: 'AVAILABLE'; items: CourierIncidentContext[]; nextAfter: string | null;
}
function invalid(): never { throw new Error('INVALID_INCIDENT_CONTEXT'); }
function exact(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
}
export function parseCourierIncidentContext(value: unknown): CourierIncidentContext {
  exact(value, ['schemaVersion', 'tripId', 'tripCode', 'tripVersion', 'lifecycleState', 'driverId',
    'assignmentId', 'assignmentVersion', 'originSiteId', 'destinationSiteId', 'manifestId', 'manifestVersion', 'sealId']);
  if (value.schemaVersion !== 'LINEHAUL_INCIDENT_CONTEXT_1'
    || ![value.tripId, value.driverId, value.assignmentId, value.originSiteId, value.destinationSiteId, value.manifestId, value.sealId].every(deliveryUuid)
    || value.originSiteId === value.destinationSiteId
    || typeof value.tripCode !== 'string' || value.tripCode.length < 1 || value.tripCode.length > 80
    || ![value.tripVersion, value.assignmentVersion, value.manifestVersion].every(incidentVersion)
    || typeof value.lifecycleState !== 'string'
    || !['ASSIGNED', 'HANDOVER_CONFIRMED', 'IN_TRANSIT', 'ARRIVED', 'RECEIVING', 'RECEIVED'].includes(value.lifecycleState)) invalid();
  return value as unknown as CourierIncidentContext;
}
export function parseCourierIncidentContextPage(value: unknown, limit: number, after?: string): CourierIncidentContextPage {
  exact(value, ['schemaVersion', 'availability', 'items', 'nextAfter']);
  if (value.schemaVersion !== 'LINEHAUL_INCIDENT_CONTEXT_PAGE_1' || value.availability !== 'AVAILABLE'
    || !Number.isSafeInteger(limit) || limit < 1 || limit > 50 || after !== undefined && !deliveryUuid(after)
    || !Array.isArray(value.items) || value.items.length > limit) invalid();
  let previous = after;
  for (const item of value.items) {
    const current = parseCourierIncidentContext(item);
    if (previous !== undefined && current.tripId <= previous) invalid();
    previous = current.tripId;
  }
  if (value.nextAfter !== null && (!deliveryUuid(value.nextAfter) || value.items.length === 0
    || after !== undefined && value.nextAfter <= after || value.nextAfter < previous!)) invalid();
  return value as unknown as CourierIncidentContextPage;
}
export function incidentTripFromContext(value: CourierIncidentContext): CourierIncidentTrip {
  const context = parseCourierIncidentContext(value);
  return { id: context.tripId, code: context.tripCode, version: context.tripVersion, state: context.lifecycleState,
    assignment: { id: context.assignmentId, version: context.assignmentVersion, driverId: context.driverId },
    route: { originSiteId: context.originSiteId, destinationSiteId: context.destinationSiteId },
    manifestId: context.manifestId, manifestVersion: context.manifestVersion, seal: { id: context.sealId } };
}

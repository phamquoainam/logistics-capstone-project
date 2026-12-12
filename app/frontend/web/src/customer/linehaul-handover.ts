import { isLinehaulInstant, instantNanos } from './linehaul-time';
import { CustomerApiError } from './client';
import { parseHandoverTrip, parseOriginLifecycleTrip, tripUuid } from './linehaul-planning';
import { parseRoutedOriginTrip, parseRoutedOriginSummary } from './linehaul-planning';
import { parseEffectiveRoute, validRouteReference } from './linehaul-route';
import type { EffectiveRoute, RouteReference } from './linehaul-route';
import type { HandoverTrip, LifecycleSummary, LifecycleTrip } from './linehaul-planning';

export type HandoverScan = { kind: 'SEAL' | 'PARCEL'; value: string };
export type HandoverCommand = { tripId: string; expectedVersion: number; scan: HandoverScan | null };
export type HandoverOperation = 'SCAN' | 'CONFIRM';
export type HandoverWorkspace = { trip: HandoverTrip; scans: { sealVerified: boolean; parcelIds: string[] }; driverConfirmed: boolean; handover: { movementId: string; tripVersion: number; confirmedAt: string } | null; canHandover: boolean };
export type LifecycleHandoverWorkspace = Omit<HandoverWorkspace, 'trip'> & { trip: LifecycleTrip };
export type HandoverResult = { workspace: HandoverWorkspace; receipt: { operationId: string; targetId: string; operation: 'HANDOVER_OPS_SCAN' | 'HANDOVER_OPS_CONFIRM'; committedVersion: number; outcome: 'COMMITTED'; replayed: boolean } };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(k => Object.hasOwn(value, k))) return invalid();
  return value as Record<string, unknown>;
}
export function parseHandoverWorkspace(value: unknown, site: string, id?: string): HandoverWorkspace {
  return parseWorkspace(value, site, id, false) as HandoverWorkspace;
}
export function parseLifecycleHandoverWorkspace(value: unknown, site: string, id?: string): LifecycleHandoverWorkspace {
  return parseWorkspace(value, site, id, true);
}
function validMovementTime(value: unknown, version: unknown, trip: LifecycleTrip): boolean {
  if (!isLinehaulInstant(value)) return false;
  const movement = instantNanos(value), updated = instantNanos(trip.updatedAt);
  // A later reroute may advance the trip without changing the handover.
  return movement >= instantNanos(trip.createdAt) && (version === trip.version ? movement === updated : movement <= updated);
}
function parseWorkspace(value: unknown, site: string, id: string | undefined, lifecycle: boolean): LifecycleHandoverWorkspace {
  const w = object(value, ['trip', 'scans', 'driverConfirmed', 'handover', 'canHandover']);
  const trip = lifecycle ? parseOriginLifecycleTrip(w.trip, site, id) : parseHandoverTrip(w.trip, site, id), scans = object(w.scans, ['sealVerified', 'parcelIds']);
  if (typeof w.driverConfirmed !== 'boolean' || typeof w.canHandover !== 'boolean' || typeof scans.sealVerified !== 'boolean' || !Array.isArray(scans.parcelIds)
    || scans.parcelIds.length > trip.items.length || scans.parcelIds.some(p => !tripUuid(p) || !trip.items.some(i => i.parcelId === p))
    || new Set(scans.parcelIds).size !== scans.parcelIds.length) return invalid();
  if (trip.state === 'ASSIGNED') { if (w.handover !== null) return invalid(); }
  else {
    const h = object(w.handover, ['movementId', 'tripVersion', 'confirmedAt']);
    if (!tripUuid(h.movementId) || h.tripVersion !== trip.assignment.version + 1 || Number(h.tripVersion) > trip.version || !w.driverConfirmed || w.canHandover
      || !validMovementTime(h.confirmedAt, h.tripVersion, trip)) return invalid();
  }
  return { ...w, trip, scans } as LifecycleHandoverWorkspace;
}
export function validHandoverCommand(operation: HandoverOperation, command: HandoverCommand): boolean {
  if (!tripUuid(command.tripId) || !Number.isSafeInteger(command.expectedVersion) || command.expectedVersion < 1 || command.expectedVersion >= Number.MAX_SAFE_INTEGER) return false;
  if (operation === 'CONFIRM') return command.scan === null;
  return operation === 'SCAN' && command.scan !== null && (command.scan.kind === 'SEAL' ? tripUuid(command.scan.value) : command.scan.kind === 'PARCEL' && /^AP-P-[0-9a-f]{32}$/.test(command.scan.value));
}
export function parseHandoverResult(value: unknown, site: string, key: string, operation: HandoverOperation, command: HandoverCommand): HandoverResult {
  const r = object(value, ['workspace', 'receipt']), workspace = parseHandoverWorkspace(r.workspace, site, command.tripId);
  const receipt = object(r.receipt, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (receipt.operationId !== key || receipt.targetId !== command.tripId || receipt.operation !== 'HANDOVER_OPS_' + operation || receipt.outcome !== 'COMMITTED' || typeof receipt.replayed !== 'boolean'
    || receipt.committedVersion !== workspace.trip.version || workspace.trip.version !== command.expectedVersion + (operation === 'CONFIRM' ? 1 : 0)) return invalid();
  if (operation === 'CONFIRM') {
    if (!workspace.handover || !workspace.scans.sealVerified || workspace.scans.parcelIds.length !== workspace.trip.items.length) return invalid();
  } else if (!command.scan || (command.scan.kind === 'SEAL' ? !workspace.scans.sealVerified || workspace.trip.seal.id !== command.scan.value
    : !workspace.trip.items.some(i => i.barcode === command.scan?.value && workspace.scans.parcelIds.includes(i.parcelId)))) return invalid();
  return { workspace, receipt } as HandoverResult;
}

export type RoutedHandoverCommand = HandoverCommand & { routing: RouteReference };
export type RoutedHandoverWorkspace = LifecycleHandoverWorkspace & { schemaVersion: 'LINEHAUL_HANDOVER_ROUTING_2'; effectiveRoute: EffectiveRoute };
export type RoutedHandoverPage = { schemaVersion: 'LINEHAUL_HANDOVER_PAGE_ROUTING_2'; siteId: string; items: { trip: LifecycleSummary; effectiveRoute: EffectiveRoute }[]; total: number; nextAfter: string | null; canHandover: boolean };
export type RoutedHandoverResult = { workspace: RoutedHandoverWorkspace; receipt: HandoverResult['receipt'] };
export function parseRoutedHandoverWorkspace(value: unknown, site: string, id?: string): RoutedHandoverWorkspace {
  const w = object(value, ['schemaVersion', 'trip', 'scans', 'driverConfirmed', 'handover', 'canHandover', 'effectiveRoute']);
  // Effective route is mandatory, so no legacy response can become an empty/current view.
  return parseRoutedWorkspace(w, site, id);
}
function parseRoutedWorkspace(w: Record<string, unknown>, site: string, id?: string): RoutedHandoverWorkspace {
  if (w.schemaVersion !== 'LINEHAUL_HANDOVER_ROUTING_2') return invalid();
  const trip = parseRoutedOriginTrip(w.trip, site, id), effectiveRoute = parseEffectiveRoute(w.effectiveRoute, trip), scans = object(w.scans, ['sealVerified', 'parcelIds']);
  if (typeof w.driverConfirmed !== 'boolean' || typeof w.canHandover !== 'boolean' || typeof scans.sealVerified !== 'boolean' || !Array.isArray(scans.parcelIds)
    || scans.parcelIds.length > trip.items.length || scans.parcelIds.some(p => !tripUuid(p) || !trip.items.some(i => i.parcelId === p)) || new Set(scans.parcelIds).size !== scans.parcelIds.length) return invalid();
  if (trip.state === 'ASSIGNED') { if (w.handover !== null) return invalid(); }
  else {
    const h = object(w.handover, ['movementId', 'tripVersion', 'confirmedAt']);
    if (!tripUuid(h.movementId) || !Number.isSafeInteger(h.tripVersion) || Number(h.tripVersion) <= trip.assignment.version || Number(h.tripVersion) > trip.version || !w.driverConfirmed || w.canHandover
      // Only assignment and prior route changes can precede this movement.
      || Number(h.tripVersion) > trip.assignment.version + effectiveRoute.routeVersion + 1
      || !validMovementTime(h.confirmedAt, h.tripVersion, trip)) return invalid();
  }
  return { ...w, trip, effectiveRoute, scans } as RoutedHandoverWorkspace;
}
export function parseRoutedHandoverPage(value: unknown, site: string, limit: number, after?: string): RoutedHandoverPage {
  const p = object(value, ['schemaVersion', 'siteId', 'items', 'total', 'nextAfter', 'canHandover']);
  if (p.schemaVersion !== 'LINEHAUL_HANDOVER_PAGE_ROUTING_2' || p.siteId !== site || typeof p.canHandover !== 'boolean' || !Array.isArray(p.items) || p.items.length > limit || !Number.isSafeInteger(p.total) || Number(p.total) < p.items.length || p.nextAfter !== null && !tripUuid(p.nextAfter)) return invalid();
  const items = p.items.map(value => { const i = object(value, ['trip', 'effectiveRoute']), trip = parseRoutedOriginSummary(i.trip, site);return { trip, effectiveRoute: parseEffectiveRoute(i.effectiveRoute, trip) }; });
  if (items.some((i, n) => after !== undefined && i.trip.id <= after || n > 0 && i.trip.id <= items[n - 1].trip.id) || p.nextAfter !== null && (items.length !== limit || p.nextAfter !== items.at(-1)?.trip.id)) return invalid();
  return { ...p, items } as RoutedHandoverPage;
}
export function validRoutedHandoverCommand(operation: HandoverOperation, command: RoutedHandoverCommand): boolean { return validHandoverCommand(operation, command) && validRouteReference(command.routing); }
export function parseRoutedHandoverResult(value: unknown, site: string, key: string, operation: HandoverOperation, command: RoutedHandoverCommand): RoutedHandoverResult {
  const r = object(value, ['workspace', 'receipt']), workspace = parseRoutedHandoverWorkspace(r.workspace, site, command.tripId), receipt = object(r.receipt, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (!validRoutedHandoverCommand(operation, command) || receipt.operationId !== key || receipt.targetId !== command.tripId || receipt.operation !== 'HANDOVER_OPS_' + operation || receipt.outcome !== 'COMMITTED' || typeof receipt.replayed !== 'boolean'
    || receipt.committedVersion !== workspace.trip.version || workspace.trip.version !== command.expectedVersion + (operation === 'CONFIRM' ? 1 : 0) || workspace.effectiveRoute.routeVersion !== command.routing.routeVersion || workspace.effectiveRoute.routeRevisionId !== command.routing.routeRevisionId) return invalid();
  if (operation === 'CONFIRM') { if (workspace.trip.state !== 'HANDOVER_CONFIRMED' || !workspace.handover || workspace.handover.tripVersion !== workspace.trip.version || !workspace.scans.sealVerified || workspace.scans.parcelIds.length !== workspace.trip.items.length) return invalid(); }
  else if (workspace.trip.state !== 'ASSIGNED' || !command.scan || (command.scan.kind === 'SEAL' ? !workspace.scans.sealVerified || workspace.trip.seal.id !== command.scan.value : !workspace.trip.items.some(i => i.barcode === command.scan?.value && workspace.scans.parcelIds.includes(i.parcelId)))) return invalid();
  return { workspace, receipt } as RoutedHandoverResult;
}

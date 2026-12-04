import { CustomerApiError } from './client';
import { parseHandoverTrip, parseOriginLifecycleTrip, tripUuid } from './linehaul-planning';
import type { HandoverTrip, LifecycleTrip } from './linehaul-planning';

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
      || typeof h.confirmedAt !== 'string' || h.confirmedAt.length > 64 || !Number.isFinite(Date.parse(h.confirmedAt))
      || Date.parse(h.confirmedAt) < Date.parse(trip.createdAt) || Date.parse(h.confirmedAt) > Date.parse(trip.updatedAt)
      || (trip.state === 'HANDOVER_CONFIRMED' && (h.tripVersion !== trip.version || Date.parse(h.confirmedAt) !== Date.parse(trip.updatedAt)))) return invalid();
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

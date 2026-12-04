import { CustomerApiError } from './client';
import { parseIncomingTrip, tripUuid } from './linehaul-planning';
import type { LifecycleTrip } from './linehaul-planning';

export type ReceivingOperation = 'SCAN' | 'RECONCILE' | 'CONFIRM';
export type ReceivingCommand = { tripId: string; expectedVersion: number; scan: { kind: 'SEAL' | 'PARCEL'; value: string } | null; scanIds: string[] | null; damagedParcelIds: string[] | null };
export type ReceivingScan = { id: string; kind: 'SEAL' | 'PARCEL'; value: string; classification: 'MATCHED' | 'SEAL_MISMATCH' | 'EXTRA' | 'ALREADY_RECEIVED'; parcelId: string | null; observedAt: string };
export type ReceivingDiscrepancy = { id: string; kind: 'MISSING' | 'EXTRA' | 'SEAL_MISMATCH' | 'DAMAGED'; parcelId: string | null; extraLocator: string | null; state: 'OPEN'; recordedAt: string };
export type ReceivingReceipt = { id: string; movementId: string; arrivalId: string; tripVersion: number; items: { parcelId: string; shipmentId: string; scanId: string; previousCustodyVersion: number; currentCustodyVersion: number }[]; confirmedAt: string };
export type ReceivingWorkspace = {
  schemaVersion: 'LINEHAUL_RECEIVING_1'; destinationSiteId: string; trip: LifecycleTrip;
  arrival: { id: string; operation: 'ARRIVE'; tripVersion: number; occurredAt: string; handoverId: string; departureEventId: string };
  scans: ReceivingScan[]; reconciliation: { sealVerified: boolean; remainingParcelIds: string[]; validScannedParcelIds: string[]; missingParcelIds: string[]; damagedParcelIds: string[]; extraLocators: string[]; discrepancies: ReceivingDiscrepancy[] };
  receivingReceipts: ReceivingReceipt[]; destinationHeldParcelIds: string[]; canConfirm: boolean;
};
export type ReceivingResult = { workspace: ReceivingWorkspace; receipt: { operationId: string; targetId: string; operation: 'RECEIVING_SCAN' | 'RECEIVING_RECONCILE' | 'RECEIVING_CONFIRM'; committedVersion: number; outcome: 'COMMITTED'; replayed: boolean } };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const positive = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) > 0;
const date = (v: unknown): v is string => typeof v === 'string' && v.length <= 64 && Number.isFinite(Date.parse(v));
const locator = (v: unknown): v is string => typeof v === 'string' && v.length > 0 && v.length <= 160 && v.trim() === v;
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(k => Object.hasOwn(value, k))) return invalid();
  return value as Record<string, unknown>;
}
function list(value: unknown, max: number): unknown[] { if (!Array.isArray(value) || value.length > max) return invalid();return value; }
function ids(value: unknown, max = 200): string[] {
  const rows = list(value, max);if (!rows.every(tripUuid) || new Set(rows).size !== rows.length) return invalid();return rows as string[];
}
function unique<T extends { id: string }>(rows: T[]): T[] { if (new Set(rows.map(r => r.id)).size !== rows.length) return invalid();return rows; }
export function validReceivingCommand(operation: ReceivingOperation, c: ReceivingCommand): boolean {
  if (!tripUuid(c.tripId) || !positive(c.expectedVersion) || c.expectedVersion >= Number.MAX_SAFE_INTEGER) return false;
  if (operation === 'SCAN') return c.scanIds === null && c.damagedParcelIds === null && c.scan !== null && (c.scan.kind === 'SEAL' ? tripUuid(c.scan.value) : c.scan.kind === 'PARCEL' && locator(c.scan.value));
  const refs = (v: string[] | null, max: number) => Array.isArray(v) && v.length <= max && v.every(tripUuid) && new Set(v).size === v.length;
  return c.scan === null && refs(c.scanIds, 201) && (operation === 'CONFIRM' ? !!c.scanIds?.length && c.damagedParcelIds === null : operation === 'RECONCILE' && refs(c.damagedParcelIds, 200));
}
export function parseReceivingWorkspace(value: unknown, site: string, id?: string): ReceivingWorkspace {
  const w = object(value, ['schemaVersion', 'destinationSiteId', 'trip', 'arrival', 'scans', 'reconciliation', 'receivingReceipts', 'destinationHeldParcelIds', 'canConfirm']);
  const trip = parseIncomingTrip(w.trip, site, id);
  if (w.schemaVersion !== 'LINEHAUL_RECEIVING_1' || w.destinationSiteId !== site || !['ARRIVED', 'RECEIVING', 'RECEIVED'].includes(trip.state) || typeof w.canConfirm !== 'boolean') return invalid();
  const arrival = object(w.arrival, ['id', 'operation', 'tripVersion', 'occurredAt', 'handoverId', 'departureEventId']);
  if (!tripUuid(arrival.id) || arrival.operation !== 'ARRIVE' || arrival.tripVersion !== trip.assignment.version + 3 || Number(arrival.tripVersion) > trip.version || !tripUuid(arrival.handoverId) || !tripUuid(arrival.departureEventId) || !date(arrival.occurredAt) || Date.parse(arrival.occurredAt) > Date.parse(trip.updatedAt)) return invalid();
  const expected = new Map(trip.items.map(i => [i.parcelId, i]));
  const scans = unique(list(w.scans, 1000).map(value => {
    const s = object(value, ['id', 'kind', 'value', 'classification', 'parcelId', 'observedAt']);
    if (!tripUuid(s.id) || !locator(s.value) || !date(s.observedAt) || !['SEAL', 'PARCEL'].includes(String(s.kind)) || !['MATCHED', 'SEAL_MISMATCH', 'EXTRA', 'ALREADY_RECEIVED'].includes(String(s.classification))) return invalid();
    if (s.kind === 'SEAL') {
      if (!tripUuid(s.value) || s.parcelId !== null || !['MATCHED', 'SEAL_MISMATCH'].includes(String(s.classification)) || (s.classification === 'MATCHED') !== (s.value === trip.seal.id)) return invalid();
    } else if (s.classification === 'MATCHED' || s.classification === 'ALREADY_RECEIVED') {
      if (!tripUuid(s.parcelId) || expected.get(s.parcelId)?.barcode !== s.value) return invalid();
    } else if (s.classification !== 'EXTRA' || s.parcelId !== null) return invalid();
    return s as ReceivingScan;
  }));
  const scanMap = new Map(scans.map(s => [s.id, s]));
  const r = object(w.reconciliation, ['sealVerified', 'remainingParcelIds', 'validScannedParcelIds', 'missingParcelIds', 'damagedParcelIds', 'extraLocators', 'discrepancies']);
  const remaining = ids(r.remainingParcelIds), valid = ids(r.validScannedParcelIds), missing = ids(r.missingParcelIds), damaged = ids(r.damagedParcelIds), held = ids(w.destinationHeldParcelIds);
  if (typeof r.sealVerified !== 'boolean' || [...remaining, ...held].some(p => !expected.has(p)) || held.some(p => remaining.includes(p)) || [...valid, ...missing, ...damaged].some(p => !remaining.includes(p)) || new Set([...valid, ...missing, ...damaged]).size !== remaining.length || valid.length + missing.length + damaged.length !== remaining.length || valid.some(p => !scans.some(s => s.kind === 'PARCEL' && s.classification === 'MATCHED' && s.parcelId === p))) return invalid();
  const extraLocators = list(r.extraLocators, 200);if (!extraLocators.every(locator) || new Set(extraLocators).size !== extraLocators.length) return invalid();
  const discrepancies = unique(list(r.discrepancies, 1000).map(value => {
    const d = object(value, ['id', 'kind', 'parcelId', 'extraLocator', 'state', 'recordedAt']);
    if (!tripUuid(d.id) || !['MISSING', 'EXTRA', 'SEAL_MISMATCH', 'DAMAGED'].includes(String(d.kind)) || d.state !== 'OPEN' || !date(d.recordedAt)) return invalid();
    if (d.kind === 'EXTRA') { if (d.parcelId !== null || !locator(d.extraLocator)) return invalid(); }
    else if (d.extraLocator !== null || (d.kind === 'SEAL_MISMATCH' ? d.parcelId !== null : !tripUuid(d.parcelId) || !expected.has(d.parcelId))) return invalid();
    return d as ReceivingDiscrepancy;
  }));
  const accepted = new Set<string>();
  const receivingReceipts = unique(list(w.receivingReceipts, 200).map(value => {
    const receipt = object(value, ['id', 'movementId', 'arrivalId', 'tripVersion', 'items', 'confirmedAt']);
    if (!tripUuid(receipt.id) || !tripUuid(receipt.movementId) || receipt.arrivalId !== arrival.id || !positive(receipt.tripVersion) || receipt.tripVersion <= Number(arrival.tripVersion) || receipt.tripVersion > trip.version || !date(receipt.confirmedAt)) return invalid();
    const items = list(receipt.items, 200).map(value => {
      const i = object(value, ['parcelId', 'shipmentId', 'scanId', 'previousCustodyVersion', 'currentCustodyVersion']);
      const scan = tripUuid(i.scanId) ? scanMap.get(i.scanId) : undefined;
      if (!tripUuid(i.parcelId) || expected.get(i.parcelId)?.shipmentId !== i.shipmentId || !scan || scan.parcelId !== i.parcelId || scan.classification !== 'MATCHED' || !positive(i.previousCustodyVersion) || i.currentCustodyVersion !== i.previousCustodyVersion + 1 || accepted.has(i.parcelId)) return invalid();
      accepted.add(i.parcelId);return i as ReceivingReceipt['items'][number];
    });
    if (!items.length) return invalid();return { ...receipt, items } as ReceivingReceipt;
  }));
  if (held.some(p => !accepted.has(p)) || remaining.some(p => accepted.has(p)) || accepted.size + remaining.length !== expected.size || (trip.state === 'ARRIVED' ? accepted.size !== 0 : trip.state === 'RECEIVING' ? !accepted.size || !remaining.length : remaining.length !== 0) || w.canConfirm && (!r.sealVerified || !valid.length || trip.state === 'RECEIVED')) return invalid();
  return { ...w, trip, arrival, scans, reconciliation: { ...r, remainingParcelIds: remaining, validScannedParcelIds: valid, missingParcelIds: missing, damagedParcelIds: damaged, extraLocators, discrepancies }, receivingReceipts, destinationHeldParcelIds: held } as ReceivingWorkspace;
}
export function parseReceivingResult(value: unknown, site: string, key: string, operation: ReceivingOperation, command: ReceivingCommand): ReceivingResult {
  if (!tripUuid(key) || !validReceivingCommand(operation, command)) return invalid();
  const result = object(value, ['workspace', 'receipt']), workspace = parseReceivingWorkspace(result.workspace, site, command.tripId);
  const receipt = object(result.receipt, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (receipt.operationId !== key || receipt.targetId !== command.tripId || receipt.operation !== 'RECEIVING_' + operation || receipt.committedVersion !== workspace.trip.version || workspace.trip.version !== command.expectedVersion + (operation === 'CONFIRM' ? 1 : 0) || receipt.outcome !== 'COMMITTED' || typeof receipt.replayed !== 'boolean') return invalid();
  if (operation === 'SCAN' && !workspace.scans.some(s => s.kind === command.scan?.kind && s.value === command.scan.value)) return invalid();
  if (operation === 'CONFIRM' && !workspace.receivingReceipts.some(r => r.tripVersion === workspace.trip.version && r.items.every(i => command.scanIds?.includes(i.scanId)))) return invalid();
  return { workspace, receipt } as ReceivingResult;
}

import { CustomerApiError } from './client';
import { assignmentUuid } from './delivery-assignments';
import { instantNanos, isLinehaulInstant } from './linehaul-time';

export type HandbackCursor = { after: string; stationVersion: number };
export type HandbackSummary = { confirmation: string; shipment: string; count: number; confirmedAt: string };
export type HandbackPage = { stationVersion: number; items: HandbackSummary[]; next: HandbackCursor | null };
export type HandbackParcel = { parcel: string; scan: string | null; scannedAt: string | null };
export type HandbackDetail = { stationVersion: number; summary: HandbackSummary; parcels: HandbackParcel[] };

const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const positive = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) > 0;
function fields(value: unknown, names: string[]) {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== names.length || names.some(name => !Object.hasOwn(value, name))) return invalid();
  return value as Record<string, unknown>;
}
function summary(raw: unknown): HandbackSummary {
  const { confirmation, shipment, count, confirmedAt } = fields(raw, ['confirmation', 'shipment', 'count', 'confirmedAt']);
  if (!assignmentUuid(confirmation) || !assignmentUuid(shipment) || !positive(count) || !isLinehaulInstant(confirmedAt)) return invalid();
  return { confirmation, shipment, count, confirmedAt };
}
export function handbackPage(raw: unknown, cursor?: HandbackCursor): HandbackPage {
  const { stationVersion, items, next } = fields(raw, ['stationVersion', 'items', 'next']);
  if (!positive(stationVersion) || (cursor && cursor.stationVersion !== stationVersion) || !Array.isArray(items) || items.length > 20) return invalid();
  let last = cursor?.after ?? '';
  const rows = items.map(value => {
    const row = summary(value);
    if (row.confirmation <= last) return invalid();
    last = row.confirmation;
    return row;
  });
  if (next !== null) {
    const key = fields(next, ['after', 'stationVersion']);
    if (key.after !== last || key.stationVersion !== stationVersion || rows.length !== 20) return invalid();
  }
  return { stationVersion, items: rows, next: next === null ? null : { after: last, stationVersion } };
}
export function handbackDetail(raw: unknown, version: number, selection: HandbackSummary): HandbackDetail {
  const result = fields(raw, ['stationVersion', 'summary', 'parcels']);
  const row = summary(result.summary);
  if (!positive(version) || result.stationVersion !== version || row.confirmation !== selection.confirmation
    || row.shipment !== selection.shipment || row.count !== selection.count || row.confirmedAt !== selection.confirmedAt
    || !Array.isArray(result.parcels) || result.parcels.length !== row.count) return invalid();
  const scans = new Set<string>();
  let previous = '';
  const parcels = result.parcels.map((value): HandbackParcel => {
    const { parcel, scan, scannedAt } = fields(value, ['parcel', 'scan', 'scannedAt']);
    if (!assignmentUuid(parcel) || parcel <= previous) return invalid();
    previous = parcel;
    if (scan === null && scannedAt === null) return { parcel, scan, scannedAt };
    if (!assignmentUuid(scan) || scans.has(scan) || !isLinehaulInstant(scannedAt)
      || instantNanos(scannedAt) < instantNanos(row.confirmedAt)) return invalid();
    scans.add(scan);
    return { parcel, scan, scannedAt };
  });
  return { stationVersion: version, summary: row, parcels };
}

export type HandbackScan = Readonly<{
  operator: string; station: string; key: string; stationVersion: number;
  confirmation: string; shipment: string; parcel: string; label: string;
}>;

export function scanBody(input: HandbackScan) {
  const { stationVersion, confirmation, shipment, parcel, label } = input;
  if (!positive(stationVersion) || ![input.operator, input.station, input.key, confirmation, shipment, parcel].every(assignmentUuid)
    || label !== 'AP-P-' + parcel.replaceAll('-', '')) throw new CustomerApiError('VALIDATION_FAILED');
  return { operation: 'SCAN', stationVersion, confirmation, shipment, parcel, label };
}

export function scanReceipt(value: unknown): string {
  const { scan } = fields(value, ['scan']);
  return assignmentUuid(scan) ? scan : invalid();
}

export type HandbackConfirmation = Readonly<Omit<HandbackScan, 'label' | 'parcel'> & {
  scanIds: readonly string[]; confirmed: true;
}>;
export type HandbackReceipt = { receipt: string; count: number };

export function confirmationBody(input: HandbackConfirmation) {
  const { stationVersion, confirmation, shipment, scanIds, confirmed } = input;
  if (!positive(stationVersion) || confirmed !== true || !Array.isArray(scanIds) || !scanIds.length
    || ![input.operator, input.station, input.key, confirmation, shipment, ...scanIds].every(assignmentUuid)
    || new Set(scanIds).size !== scanIds.length) throw new CustomerApiError('VALIDATION_FAILED');
  return { operation: 'CONFIRM', stationVersion, confirmation, shipment, scanIds, confirmed };
}

export function stationReceipt(raw: unknown, expected: number): HandbackReceipt {
  const { receipt, count } = fields(raw, ['receipt', 'count']);
  if (!assignmentUuid(receipt) || !positive(count) || count !== expected) return invalid();
  return { receipt, count };
}

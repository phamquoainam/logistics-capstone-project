import { CustomerApiError } from './client';
import { assignmentUuid as uuid } from './delivery-assignments';
import { instantNanos, isLinehaulInstant as instant } from './linehaul-time';
import type { createStaffClient } from './staff-client';

type Ref = { id: string; version: number };
type Selection = { station: Ref; request: Ref; assignment: Ref; attempt: Ref; proofId: string };
export type PickupBatch = {
  selection: Selection; shipmentId: string; courierId: string; recordedAt: string; expected: number; scanned: number;
};
export type PickupPage = { items: PickupBatch[]; nextAfter: string | null };
type Item = { parcelId: string; scanId: string | null; observedAt: string | null };
export type PickupDetail = { batch: PickupBatch; parcels: Item[]; canConfirm: boolean };
export type PickupReceipt = {
  receiptId: string; proofId: string; shipmentId: string; stationVersion: number; confirmedAt: string; parcelCount: number;
};
type Scan = { scanId: string; parcel: { parcelId: string; shipmentId: string }; observedAt: string };
export type PickupAttempt = { key: string; detail: PickupDetail; parcelId?: string };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const reject = (): never => { throw new CustomerApiError('VALIDATION_FAILED'); };
const positive = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) > 0;

function fields(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== keys.length || keys.some(key => !Object.hasOwn(value, key))) return invalid();
  return value as Record<string, unknown>;
}
function ref(value: unknown): Ref {
  const { id, version } = fields(value, ['id', 'version']);
  if (!uuid(id) || !positive(version)) return invalid();
  return { id, version };
}
function batch(value: unknown, site: string): PickupBatch {
  const row = fields(value, ['selection', 'shipmentId', 'courierId', 'recordedAt', 'expected', 'scanned']);
  const { station, request, assignment, attempt, proofId } = fields(row.selection, ['station', 'request', 'assignment', 'attempt', 'proofId']);
  const { shipmentId, courierId, recordedAt, expected, scanned } = row;
  const selected = ref(station);
  if (selected.id !== site || !uuid(proofId) || !uuid(shipmentId) || !uuid(courierId) || !instant(recordedAt)
    || !positive(expected) || !(scanned === 0 || positive(scanned)) || scanned > expected) return invalid();
  return { selection: { station: selected, request: ref(request), assignment: ref(assignment), attempt: ref(attempt), proofId },
    shipmentId, courierId, recordedAt, expected, scanned };
}

function parsePage(value: unknown, site: string, after: string): PickupPage {
  const { items, nextAfter } = fields(value, ['items', 'nextAfter']);
  if (!Array.isArray(items) || items.length > 25) return invalid();
  let previous = after;
  const rows = items.map(item => {
    const row = batch(item, site);
    if (row.selection.proofId <= previous) return invalid();
    previous = row.selection.proofId;
    return row;
  });
  if (nextAfter !== null && (rows.length !== 25 || nextAfter !== previous)) return invalid();
  return { items: rows, nextAfter };
}

type AfterScan = { prior: PickupDetail; scan: Scan };

function parseDetail(value: unknown, selected: PickupBatch, progress?: AfterScan): PickupDetail {
  const data = fields(value, ['batch', 'parcels', 'canConfirm']);
  const current = batch(data.batch, selected.selection.station.id);
  const { parcels, canConfirm } = data;
  // Only the scan count may advance between listing and opening the same immutable pickup.
  if (JSON.stringify(current.selection) !== JSON.stringify(selected.selection)
    || current.expected !== selected.expected || current.scanned < selected.scanned
    || current.shipmentId !== selected.shipmentId || current.courierId !== selected.courierId
    || current.recordedAt !== selected.recordedAt || typeof canConfirm !== 'boolean'
    || !Array.isArray(parcels) || parcels.length !== current.expected) return invalid();
  const ids = new Set<string>(), scans = new Set<string>();
  const items = parcels.map(item => {
    const { parcelId, scanId, observedAt } = fields(item, ['parcelId', 'scanId', 'observedAt']);
    if (!uuid(parcelId) || ids.has(parcelId)) return invalid();
    ids.add(parcelId);
    if (scanId === null && observedAt === null) return { parcelId, scanId, observedAt };
    if (!uuid(scanId) || scans.has(scanId) || !instant(observedAt)
      || instantNanos(observedAt) < instantNanos(current.recordedAt)) return invalid();
    scans.add(scanId);
    return { parcelId, scanId, observedAt };
  });
  if (scans.size !== current.scanned) return invalid();
  if (progress) {
    // Another device may add scans between reads, but the parcel set and committed observations are immutable.
    const byParcel = new Map(items.map(item => [item.parcelId, item]));
    const { prior, scan } = progress;
    const latest = byParcel.get(scan.parcel.parcelId);
    if (!latest || scan.parcel.shipmentId !== current.shipmentId
      || latest.scanId !== scan.scanId || latest.observedAt !== scan.observedAt) return invalid();
    for (const old of prior.parcels) {
      const next = byParcel.get(old.parcelId);
      if (!next || (old.scanId !== null && (old.scanId !== next.scanId || old.observedAt !== next.observedAt))) return invalid();
    }
  }
  return { batch: current, parcels: items, canConfirm };
}

function receipt(value: unknown, selected: PickupBatch | string): PickupReceipt {
  const { receiptId, proofId, shipmentId, stationVersion, confirmedAt, parcelCount } =
    fields(value, ['receiptId', 'proofId', 'shipmentId', 'stationVersion', 'confirmedAt', 'parcelCount']);
  if (!uuid(receiptId) || !instant(confirmedAt) || !uuid(proofId) || !uuid(shipmentId)
    || !positive(stationVersion) || !positive(parcelCount)) return invalid();
  if (typeof selected === 'string') {
    if (proofId !== selected) return invalid();
  } else if (proofId !== selected.selection.proofId || shipmentId !== selected.shipmentId
    || stationVersion !== selected.selection.station.version || parcelCount !== selected.expected
    || instantNanos(confirmedAt) < instantNanos(selected.recordedAt)) return invalid();
  return { receiptId, proofId, shipmentId, stationVersion, confirmedAt, parcelCount };
}

function result(value: unknown, command: PickupAttempt): Scan | PickupReceipt {
  const selected = command.detail.batch;
  if (!command.parcelId) {
    const saved = receipt(value, selected);
    const confirmed = instantNanos(saved.confirmedAt);
    if (command.detail.parcels.some(item => !item.observedAt || instantNanos(item.observedAt) > confirmed)) return invalid();
    return saved;
  }
  const { scanId, parcel, observedAt } = fields(value, ['scanId', 'parcel', 'observedAt']);
  const { parcelId, shipmentId } = fields(parcel, ['parcelId', 'shipmentId']);
  if (!uuid(scanId) || !instant(observedAt) || instantNanos(observedAt) < instantNanos(selected.recordedAt)
    || shipmentId !== selected.shipmentId || parcelId !== command.parcelId
    || command.detail.parcels.some(item => item.scanId === scanId)) return invalid();
  return { scanId, parcel: { parcelId, shipmentId }, observedAt };
}

export function matchPickup(detail: PickupDetail, barcode: string) {
  if (!/^AP-P-[0-9a-f]{32}$/.test(barcode)) return 'invalid';
  const item = detail.parcels.find(p => p.parcelId.replaceAll('-', '') === barcode.slice(5));
  return !item ? 'unexpected' : item.scanId ? 'duplicate' : item.parcelId;
}

export function createPickupClient(request: ReturnType<typeof createStaffClient>['operationsRequest'],
  resolve: (code: string) => string | undefined) {
  function scope(code: string, selected?: PickupBatch) {
    const id = resolve(code);
    if (!uuid(id) || (selected && selected.selection.station.id !== id)) throw new CustomerApiError('AUTHORITY_REQUIRED');
    return id;
  }
  const root = (id: string) => 'ops/sites/' + id + '/pickup-receiving';
  function path(code: string, selected: PickupBatch) {
    if (!uuid(selected.selection.proofId)) return reject();
    return root(scope(code, selected)) + '/' + selected.selection.proofId;
  }

  return {
    async page(code: string, after = '') {
      const site = scope(code);
      if (after !== '' && !uuid(after)) return reject();
      return request(root(site) + '?limit=25' + (after ? '&after=' + after : ''), v => parsePage(v, site, after));
    },
    async detail(code: string, source: PickupBatch | AfterScan) {
      const selected = 'prior' in source ? source.prior.batch : source;
      return request(path(code, selected), v => parseDetail(v, selected, 'prior' in source ? source : undefined));
    },
    async receipt(code: string, selected: PickupBatch | string) {
      if (typeof selected === 'string' && !uuid(selected)) return reject();
      const target = typeof selected === 'string' ? root(scope(code)) + '/' + selected : path(code, selected);
      return request(target + '/receipt', v => receipt(v, selected));
    },
    async submit(code: string, command: PickupAttempt, action: 'scan' | 'confirm' | 'recover', barcode?: string) {
      const { key, detail, parcelId } = command;
      const selected = detail.batch;
      const base = path(code, selected);
      if (!uuid(key) || !detail.canConfirm) return reject();
      const { station, request: pickup, assignment, attempt } = selected.selection;
      const body = { stationVersion: station.version, request: pickup, assignment, attempt };
      const post = (suffix: string, data: object) => request(base + suffix, v => result(v, command), 'POST', data, key);
      if (action === 'recover') return post('/recovery', body);
      if (action === 'scan') {
        if (!uuid(parcelId) || !barcode || matchPickup(detail, barcode) !== parcelId) return reject();
        return post('/scans', { ...body, parcelId, shipmentId: selected.shipmentId, barcode });
      }
      const scanIds = detail.parcels.map(p => p.scanId);
      if (parcelId !== undefined || selected.scanned !== selected.expected || scanIds.length !== selected.expected
        || !scanIds.every(uuid) || new Set(scanIds).size !== selected.expected) return reject();
      return post('/confirm', { ...body, scanIds });
    },
  };
}

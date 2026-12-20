import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { completionInstant, parseCourierAddress, type CourierDeliveryAddress } from '../delivery/courierDeliveryCompletion';
import { releaseVersion } from '../delivery/courierDeliveryRelease';

export interface PickupSelection {
  assignmentId: string;
  assignmentVersion: number;
  stationId: string;
  slot: { start: string; end: string; zone: string };
  parcelCount: number;
  state: 'OPEN';
}

export interface PickupDetail extends PickupSelection {
  shipmentId: string;
  parcels: { parcelId: string; scanId: string | null }[];
  pickupAddress: CourierDeliveryAddress;
}

function invalid(): never { throw new Error('INVALID_PICKUP_RESPONSE'); }

function exact(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
}

const selectionKeys = ['assignmentId', 'assignmentVersion', 'stationId', 'slot', 'parcelCount', 'state'];

function selection(value: Record<string, unknown>): PickupSelection {
  if (!deliveryUuid(value.assignmentId) || !releaseVersion(value.assignmentVersion)
    || !deliveryUuid(value.stationId) || !releaseVersion(value.parcelCount) || value.state !== 'OPEN') invalid();
  return { assignmentId: value.assignmentId, assignmentVersion: value.assignmentVersion,
    stationId: value.stationId, slot: parseSlot(value.slot), parcelCount: value.parcelCount, state: 'OPEN' };
}

function parseSlot(value: unknown) {
  exact(value, ['start', 'end', 'zone']);
  const { start, end, zone } = value;
  if (!completionInstant(start) || !completionInstant(end) || instantOrder(start) >= instantOrder(end)
    || typeof zone !== 'string' || !zone || zone !== zone.trim()) invalid();
  try { new Intl.DateTimeFormat('vi-VN', { timeZone: zone }); } catch { invalid(); }
  return { start, end, zone };
}

export interface TeamTask {
  assignmentId: string;
  slot: PickupSelection['slot'];
  parcelCount: number;
}
interface Totals { openCount: number; overdueCount: number }
export interface TeamMember extends Totals { displayName: string; tasks: TeamTask[] }
export interface PickupTeam extends Totals { teamCode: string; members: TeamMember[] }

function totals(raw: Record<string, unknown>): Totals {
  const { openCount, overdueCount } = raw;
  if (typeof openCount !== 'number' || !Number.isSafeInteger(openCount) || openCount < 0
    || typeof overdueCount !== 'number' || !Number.isSafeInteger(overdueCount)
    || overdueCount < 0 || overdueCount > openCount) invalid();
  return { openCount, overdueCount };
}

/** Only the owning server counts overdue assignments. Local time must not change the result. */
export function parsePickupTeam(raw: unknown): PickupTeam {
  exact(raw, ['teamCode', 'members', 'openCount', 'overdueCount']);
  if (typeof raw.teamCode !== 'string' || !/^[A-Z0-9][A-Z0-9_-]{0,31}$/.test(raw.teamCode)
    || !Array.isArray(raw.members) || !raw.members.length) invalid();
  const unique = new Set<string>();
  const members: TeamMember[] = raw.members.map(member => {
    exact(member, ['displayName', 'tasks', 'openCount', 'overdueCount']);
    const { displayName } = member;
    const counts = totals(member);
    if (typeof displayName !== 'string' || !displayName || displayName.trim() !== displayName
      || /\p{Cc}/u.test(displayName) || !Array.isArray(member.tasks)
      || counts.openCount !== member.tasks.length) invalid();
    const tasks: TeamTask[] = member.tasks.map(task => {
      exact(task, ['assignmentId', 'slot', 'parcelCount']);
      const { assignmentId, parcelCount } = task;
      if (!deliveryUuid(assignmentId) || unique.has(assignmentId) || !releaseVersion(parcelCount)) invalid();
      unique.add(assignmentId);
      return { assignmentId, parcelCount, slot: parseSlot(task.slot) };
    });
    return { displayName, ...counts, tasks };
  });
  const counts = totals(raw);
  if (counts.openCount !== unique.size || counts.overdueCount !== members.reduce((n, m) => n + m.overdueCount, 0)) invalid();
  return { teamCode: raw.teamCode, ...counts, members };
}

export interface PickupPage { items: PickupSelection[]; nextAfter: string | null }

export type HandoverState = 'PENDING' | 'RECEIVED';
export interface PickupHandover {
  assignmentId: string; assignmentVersion: number; stationId: string; parcelIds: string[];
  collectedAt: string; receiptId: string | null; receivedAt: string | null;
}
export interface PickupHandovers {
  stationId: string; state: HandoverState; items: PickupHandover[]; nextAfter: string | null;
}
export function validHandoverQuery(station: string, state: HandoverState, limit: number, after?: string) {
  return deliveryUuid(station) && (state === 'PENDING' || state === 'RECEIVED') && validPickupCursor(after, limit);
}

export function parsePickupHandovers(value: unknown, station: string, state: HandoverState,
  limit: number, after?: string): PickupHandovers {
  exact(value, ['stationId', 'state', 'items', 'nextAfter']);
  if (!validHandoverQuery(station, state, limit, after) || value.stationId !== station || value.state !== state
    || !Array.isArray(value.items) || value.items.length > limit) invalid();
  const items: PickupHandover[] = [];
  const seen = new Set<string>(), receipts = new Set<string>();
  let previous = after;
  for (const raw of value.items) {
    exact(raw, ['assignmentId', 'assignmentVersion', 'stationId', 'parcelIds', 'collectedAt', 'receiptId', 'receivedAt']);
    const { assignmentId, assignmentVersion, stationId, parcelIds, collectedAt, receiptId, receivedAt } = raw;
    if (!deliveryUuid(assignmentId) || (previous !== undefined && assignmentId <= previous)
      || !releaseVersion(assignmentVersion) || stationId !== station || !completionInstant(collectedAt)
      || !Array.isArray(parcelIds) || !parcelIds.length) invalid();
    previous = assignmentId;
    const ids: string[] = [];
    for (const id of parcelIds) {
      if (!deliveryUuid(id) || seen.has(id)) invalid();
      seen.add(id);
      ids.push(id);
    }
    const assignment = { assignmentId, assignmentVersion, stationId, parcelIds: ids, collectedAt };
    if (state === 'PENDING') {
      if (receiptId !== null || receivedAt !== null) invalid();
      items.push({ ...assignment, receiptId, receivedAt });
    } else {
      if (!deliveryUuid(receiptId) || receipts.has(receiptId) || !completionInstant(receivedAt)
        || instantOrder(receivedAt) < instantOrder(collectedAt)) invalid();
      receipts.add(receiptId);
      items.push({ ...assignment, receiptId, receivedAt });
    }
  }
  if (value.nextAfter !== null && (!deliveryUuid(value.nextAfter) || items.length !== limit
    || value.nextAfter !== previous)) invalid();
  return { stationId: station, state, items, nextAfter: value.nextAfter };
}

// Both values have passed completionInstant. Date.parse alone drops sub-millisecond precision.
function instantOrder(instant: string) {
  return instant.slice(0, 19) + instant.slice(20, -1).padEnd(9, '0');
}

export function validPickupCursor(after: unknown, limit: number) {
  return (after === undefined || deliveryUuid(after)) && releaseVersion(limit) && limit <= 50;
}

/** This is a projection of OPEN assignments only. Re-read detail on every selection. */
export function parsePickupPage(value: unknown, limit: number, after?: string): PickupPage {
  if (!validPickupCursor(after, limit)) invalid();
  exact(value, ['items', 'nextAfter']);
  if (!Array.isArray(value.items) || value.items.length > limit) invalid();
  const items: PickupSelection[] = [];
  let previous = after;
  for (const raw of value.items) {
    exact(raw, selectionKeys);
    const item = selection(raw);
    if (previous !== undefined && item.assignmentId <= previous) invalid();
    previous = item.assignmentId;
    items.push(item);
  }
  if (value.nextAfter !== null && (!deliveryUuid(value.nextAfter) || items.length !== limit
    || value.nextAfter !== previous)) invalid();
  return { items, nextAfter: value.nextAfter };
}

export function validPickupSelection(value: unknown): value is PickupSelection {
  try {
    exact(value, selectionKeys);
    selection(value);
    return true;
  } catch { return false; }
}

/** Project only the approved fields. A detail response can never be passed as a list selection. */
export function parsePickupDetail(value: unknown, expected: PickupSelection): PickupDetail {
  if (!validPickupSelection(expected)) invalid();
  exact(value, [...selectionKeys, 'shipmentId', 'parcels', 'pickupAddress']);
  const actual = selection(value);
  if (actual.assignmentId !== expected.assignmentId || actual.assignmentVersion !== expected.assignmentVersion
    || actual.stationId !== expected.stationId || actual.parcelCount !== expected.parcelCount
    || actual.slot.start !== expected.slot.start || actual.slot.end !== expected.slot.end || actual.slot.zone !== expected.slot.zone
    || !deliveryUuid(value.shipmentId) || !Array.isArray(value.parcels) || value.parcels.length !== actual.parcelCount) invalid();
  const ids = new Set<string>(), scans = new Set<string>();
  const parcels = value.parcels.map(item => {
    exact(item, ['parcelId', 'scanId']);
    const { parcelId, scanId } = item;
    if (!deliveryUuid(parcelId) || ids.has(parcelId)) invalid();
    ids.add(parcelId);
    if (scanId !== null) {
      if (!deliveryUuid(scanId) || scans.has(scanId)) invalid();
      scans.add(scanId);
    }
    return { parcelId, scanId };
  });
  let pickupAddress: CourierDeliveryAddress;
  try { pickupAddress = parseCourierAddress(value.pickupAddress); } catch { invalid(); }
  if (Object.values(pickupAddress).some(field => field.trim() !== field)) invalid();
  return { ...actual, shipmentId: value.shipmentId, parcels, pickupAddress };
}

const reasons = ['SENDER_ABSENT', 'GOODS_NOT_READY', 'HANDOVER_REFUSED', 'INACCESSIBLE'] as const;
type PickupReason = typeof reasons[number];

type PickupAction = { kind: 'SCAN'; parcelId: string } | { kind: 'COLLECT' } | { kind: 'FAIL'; reason: PickupReason };
export type PickupLookup = Pick<PickupSelection, 'assignmentId' | 'assignmentVersion'> & { operationKey: string } & PickupAction;
export type PickupReceipt = PickupLookup & { recordedAt: string } & (
  { kind: 'SCAN'; scanId: string } | { kind: 'COLLECT' } | { kind: 'FAIL' }
);
export type PickupCommand =
  | { kind: 'SCAN'; body: { parcelId: string; shipmentId: string; barcode: string } }
  | { kind: 'COLLECT'; body: { received: true; scanIds: string[] } }
  | { kind: 'FAIL'; body: { reason: PickupReason } };

function reason(value: unknown): value is PickupReason {
  return reasons.some(code => value === code);
}

const lookupKeys = ['operationKey', 'assignmentId', 'assignmentVersion'];

/** The recovery reference never needs a barcode, address or a live task detail. */
export function pickupLookup(input: unknown): PickupLookup {
  const kind = input && typeof input === 'object' && 'kind' in input ? input.kind : undefined;
  const fields = kind === 'SCAN' ? ['parcelId'] : kind === 'FAIL' ? ['reason'] : [];
  exact(input, [...lookupKeys, 'kind', ...fields]);
  const { operationKey, assignmentId, assignmentVersion } = input;
  if (!deliveryUuid(operationKey) || !deliveryUuid(assignmentId) || !releaseVersion(assignmentVersion)) invalid();
  const ref = { operationKey, assignmentId, assignmentVersion };
  if (input.kind === 'SCAN' && deliveryUuid(input.parcelId)) return { ...ref, kind: 'SCAN', parcelId: input.parcelId };
  if (input.kind === 'FAIL' && reason(input.reason)) return { ...ref, kind: 'FAIL', reason: input.reason };
  if (input.kind === 'COLLECT') return { ...ref, kind: 'COLLECT' };
  return invalid();
}

export function pickupCommand(ref: PickupLookup, input: unknown): PickupCommand {
  exact(input, ['kind', 'body']);
  if (input.kind !== ref.kind) invalid();
  const body = input.body;
  switch (ref.kind) {
    case 'SCAN': {
      exact(body, ['parcelId', 'shipmentId', 'barcode']);
      const { parcelId, shipmentId, barcode } = body;
      if (parcelId !== ref.parcelId || !deliveryUuid(shipmentId) || typeof barcode !== 'string'
        || barcode !== 'AP-P-' + parcelId.replace(/-/g, '')) invalid();
      return { kind: 'SCAN', body: { parcelId, shipmentId, barcode } };
    }
    case 'COLLECT': {
      exact(body, ['received', 'scanIds']);
      if (body.received !== true || !Array.isArray(body.scanIds)) invalid();
      const ids: unknown[] = Array.from(body.scanIds);
      if (!ids.length || !ids.every(deliveryUuid) || new Set(ids).size !== ids.length) invalid();
      return { kind: 'COLLECT', body: { received: true, scanIds: ids } };
    }
    case 'FAIL':
      exact(body, ['reason']);
      if (body.reason !== ref.reason) invalid();
      return { kind: 'FAIL', body: { reason: ref.reason } };
  }
}

export function parsePickupReceipt(value: unknown, ref: PickupLookup, slot?: PickupSelection['slot']): PickupReceipt {
  const fields = ref.kind === 'SCAN' ? ['parcelId', 'scanId'] : ref.kind === 'FAIL' ? ['reason'] : [];
  exact(value, [...lookupKeys, 'kind', 'recordedAt', ...fields]);
  const { recordedAt } = value;
  if (value.operationKey !== ref.operationKey || value.assignmentId !== ref.assignmentId
    || value.assignmentVersion !== ref.assignmentVersion || value.kind !== ref.kind || !completionInstant(recordedAt)) invalid();
  // Compare server instants, not the device time when a delayed response arrives.
  if (slot && (instantOrder(recordedAt) < instantOrder(slot.start) || instantOrder(recordedAt) >= instantOrder(slot.end))) invalid();
  if (ref.kind === 'SCAN') {
    if (value.parcelId !== ref.parcelId || !deliveryUuid(value.scanId)) invalid();
    return { ...ref, recordedAt, scanId: value.scanId };
  }
  if (ref.kind === 'FAIL' && value.reason !== ref.reason) invalid();
  return { ...ref, recordedAt };
}

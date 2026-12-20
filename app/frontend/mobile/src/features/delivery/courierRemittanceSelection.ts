import { deliveryUuid } from './courierDeliveryAssignments';
import { completionInstant } from './courierDeliveryCompletion';
import { releaseVersion } from './courierDeliveryRelease';

export function cashTime(value: string) {
  return new Date(value).toLocaleString('vi-VN', { day: '2-digit', month: '2-digit',
    year: 'numeric', hour: '2-digit', minute: '2-digit', timeZone: 'Asia/Ho_Chi_Minh' });
}

export type RemittanceShift = Readonly<{
  shiftId: string; shiftVersion: number; shiftAssignmentId: string; shiftAssignmentVersion: number;
  startsAt: string; endsAt: string;
}>;
export type SelectionQuery = Readonly<{ shift: RemittanceShift | null; after: string | null }>;
export type RemittancePage = Readonly<{
  shifts: readonly RemittanceShift[]; collectionIds: readonly string[]; next: string | null;
}>;

function invalid(): never { throw new Error('REMITTANCE_SELECTION_UNAVAILABLE'); }

function fields(value: unknown, names: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== names.length || names.some(name => !Object.hasOwn(value, name))) invalid();
}

// Keep UTC nanoseconds when comparing Finance instants, even across different wire precisions.
export function remittanceInstant(value: string) {
  if (!completionInstant(value)) return null;
  return value.slice(0, 19) + value.slice(20, -1).padEnd(9, '0');
}

export function remittanceWindow({ startsAt, endsAt }: Pick<RemittanceShift, 'startsAt' | 'endsAt'>) {
  const start = remittanceInstant(startsAt), end = remittanceInstant(endsAt);
  return start && end && start < end ? Object.freeze({ start, end }) : null;
}

function readShift(value: unknown): RemittanceShift {
  fields(value, ['shiftId', 'shiftVersion', 'shiftAssignmentId', 'shiftAssignmentVersion', 'startsAt', 'endsAt']);
  const { shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, startsAt, endsAt } = value;
  if (!deliveryUuid(shiftId) || !deliveryUuid(shiftAssignmentId) || !releaseVersion(shiftVersion)
    || !releaseVersion(shiftAssignmentVersion) || typeof startsAt !== 'string' || typeof endsAt !== 'string'
    || !remittanceWindow({ startsAt, endsAt })) invalid();
  return Object.freeze({ shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, startsAt, endsAt });
}

export function selectionRequest(station: string, query: SelectionQuery) {
  if (!deliveryUuid(station) || (query.after !== null && !deliveryUuid(query.after))) invalid();
  const shift = query.shift === null ? null : readShift(query.shift);
  const after = query.after;
  const body = JSON.stringify({ shift: shift && {
    shiftId: shift.shiftId, shiftVersion: shift.shiftVersion,
    shiftAssignmentId: shift.shiftAssignmentId, shiftAssignmentVersion: shift.shiftAssignmentVersion,
  }, after });
  return { body, parse(value: unknown): RemittancePage {
    fields(value, ['shifts', 'collectionIds', 'next']);
    const { shifts, collectionIds, next } = value;
    if (!Array.isArray(shifts) || !Array.isArray(collectionIds) || shifts.length > 25 || collectionIds.length > 25
      || !collectionIds.every(deliveryUuid) || (next !== null && !deliveryUuid(next))) invalid();
    const rows = Array.from(shifts, readShift);
    if (shift === null ? collectionIds.length !== 0
      : rows.length !== 1 || JSON.stringify(rows[0]) !== JSON.stringify(shift)) invalid();
    const ids = shift === null ? rows.map(row => row.shiftId) : collectionIds;
    // Finance orders both lists by UUID. Canonical lowercase UUIDs preserve that byte order.
    let previous = after;
    for (const id of ids) {
      if (previous !== null && id <= previous) invalid();
      previous = id;
    }
    if (next !== null && (ids.length !== 25 || next !== ids.at(-1))) invalid();
    return Object.freeze({ shifts: Object.freeze(rows), collectionIds: Object.freeze([...collectionIds]), next });
  } };
}

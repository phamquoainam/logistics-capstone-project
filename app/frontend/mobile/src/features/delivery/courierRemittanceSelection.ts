import { deliveryUuid } from './courierDeliveryAssignments';
import { completionInstant } from './courierDeliveryCompletion';
import { releaseVersion } from './courierDeliveryRelease';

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

function instant(value: string) {
  return value.slice(0, 19) + value.slice(20, -1).padEnd(9, '0');
}

function readShift(value: unknown): RemittanceShift {
  fields(value, ['shiftId', 'shiftVersion', 'shiftAssignmentId', 'shiftAssignmentVersion', 'startsAt', 'endsAt']);
  const { shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, startsAt, endsAt } = value;
  if (!deliveryUuid(shiftId) || !deliveryUuid(shiftAssignmentId) || !releaseVersion(shiftVersion)
    || !releaseVersion(shiftAssignmentVersion) || !completionInstant(startsAt) || !completionInstant(endsAt)
    || instant(startsAt) >= instant(endsAt)) invalid();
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
    if (new Set(ids).size !== ids.length || (after !== null && ids.includes(after))
      || (next !== null && (ids.length !== 25 || next !== ids.at(-1)))) invalid();
    return Object.freeze({ shifts: Object.freeze(rows), collectionIds: Object.freeze([...collectionIds]), next });
  } };
}

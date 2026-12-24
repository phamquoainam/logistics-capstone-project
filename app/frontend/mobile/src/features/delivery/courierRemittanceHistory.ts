import { deliveryUuid } from './courierDeliveryAssignments';
import { remittanceInstant } from './courierRemittanceSelection';
import type { bindRemittanceOriginal } from './courierRemittanceOriginal';
import { reviewCourierRemittance } from './courierRemittanceReview';

type Bound = ReturnType<typeof bindRemittanceOriginal>;
type Original = ReturnType<Bound>;
type Allocation = Readonly<{
  receiptId: string; countedAt: string; countedVnd: number; acceptedVnd: number;
  outstandingVnd: number; excessVnd: number; discrepancy: boolean;
}>;

// Normalized internal Finance facts. Only a verified empty Optional maps to null.
// The issuing host owns COURIER_HISTORY and the fresh transaction for every read.
type History = Readonly<{
  requestId: string; submittedAt: string; reviewed: Original['reviewed'];
  lines: readonly Readonly<{ collectionId: string; declaredVnd: number; count: Allocation | null }>[];
}>;

function unavailable(): never { throw new Error('REMITTANCE_HISTORY_UNAVAILABLE'); }

export function inShift(value: string, { start, end }: Bound['window']) {
  const time = remittanceInstant(value);
  if (!time || time < start || time >= end) unavailable();
  return time;
}

function allocation(count: Allocation, due: number, declared: number, submitted: string, window: Bound['window']) {
  if (!count || !deliveryUuid(count.receiptId) || inShift(count.countedAt, window) < submitted) unavailable();
  const { receiptId, countedAt, countedVnd, acceptedVnd, outstandingVnd, excessVnd, discrepancy } = count;
  if (!Number.isSafeInteger(countedVnd) || countedVnd < 0 || acceptedVnd !== Math.min(due, countedVnd)
    || outstandingVnd !== due - acceptedVnd || excessVnd !== countedVnd - acceptedVnd
    || discrepancy !== (due !== countedVnd || declared !== countedVnd)) unavailable();
  return Object.freeze({ receiptId, countedAt, countedVnd, acceptedVnd, outstandingVnd, excessVnd, discrepancy });
}

export type ReceiptLookup = Readonly<{
  bound: Bound; reader: Parameters<Bound>[0]; key: string;
}>;

/** Single read after a lost response. Never return an unchecked wire payload. */
export function lookupRemittanceReceipt({ bound, reader, key }: ReceiptLookup,
  post: (stationId: string, body: string) => Promise<unknown>) {
  return readCourierRemittanceHistory(bound, reader, key, async original => {
    const body = remittanceBody(original, reader, key);
    const response = await post(original.reviewed.stationId, body);
    return remittanceResponse(response, original);
  });
}

/** The caller supplies only the original binding. Never serialize actor or admission flags. */
export function remittanceBody(original: Original, reader: ReceiptLookup['reader'], key: string) {
  const { reviewed, submitted } = original;
  if (!deliveryUuid(key) || original.originalKey !== key || reviewed.courierId !== reader.courierId
    || reviewed.stationId !== reader.stationId) unavailable();
  const { shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, lines } =
    reviewCourierRemittance(reviewed, reviewed, submitted);
  return JSON.stringify({ shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion,
    items: lines.map(({ collectionId, assignmentVersion, dueVnd, declaredVnd }) =>
      ({ collectionId, assignmentVersion, dueVnd, declaredVnd })) });
}

export function fields(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length
    || !keys.every(k => Object.hasOwn(value, k))) unavailable();
}

// Only the server checks the original against the journal. The wire response
// never supplies the actor, desk assignment or outstanding selection.
function remittanceResponse(value: unknown, original: Original): History {
  fields(value, ['requestId', 'submittedAt', 'lines']);
  if (!Array.isArray(value.lines) || value.lines.length !== original.submitted.length) unavailable();
  for (const row of value.lines) {
    fields(row, ['collectionId', 'declaredVnd', 'count']);
    if (row.count !== null) fields(row.count, ['receiptId', 'countedAt', 'countedVnd', 'acceptedVnd',
      'outstandingVnd', 'excessVnd', 'discrepancy']);
  }
  // The history reader validates every value, cross-line invariants and the session before returning.
  return { ...value, reviewed: original.reviewed } as History;
}

/** Receipt-only. No submission callback, persisted state, payment or settlement inference. */
export async function readCourierRemittanceHistory(bound: Bound, reader: Parameters<Bound>[0], key: string,
  history: (original: Original) => Promise<History>) {
  const original = bound(reader, key);
  const loaded = await history(original);
  if (bound(reader, key) !== original || !loaded || !deliveryUuid(loaded.requestId)
    || !loaded.reviewed || !Array.isArray(loaded.lines)) unavailable();
  const submitted = inShift(loaded.submittedAt, bound.window);
  const expected = reviewCourierRemittance(original.reviewed, original.reviewed, original.submitted);
  const checked = reviewCourierRemittance(original.reviewed, loaded.reviewed, original.submitted);
  const selected = new Map(checked.lines.map(row => [row.collectionId, row]));
  const byId = new Map(loaded.lines.map(row => [row.collectionId, row]));
  if (byId.size !== loaded.lines.length || byId.size !== expected.lines.length) unavailable();

  // A count receipt covers the entire request. Do not offset differences between collections.
  let receipt: Allocation | null | undefined;
  const lines = expected.lines.map(item => {
    const row = byId.get(item.collectionId), due = selected.get(item.collectionId);
    if (!row || !due || row.declaredVnd !== item.declaredVnd || due.dueVnd !== item.dueVnd
      || due.assignmentVersion !== item.assignmentVersion) unavailable();
    const count = row.count === null ? null : allocation(row.count, item.dueVnd, item.declaredVnd, submitted, bound.window);
    if (receipt !== undefined && (receipt?.receiptId !== count?.receiptId || receipt?.countedAt !== count?.countedAt))
      unavailable();
    receipt = count;
    return Object.freeze({ collectionId: item.collectionId, dueVnd: item.dueVnd, declaredVnd: item.declaredVnd, count });
  });
  return Object.freeze({ requestId: loaded.requestId, submittedAt: loaded.submittedAt, lines: Object.freeze(lines) });
}

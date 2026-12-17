import { deliveryUuid } from './courierDeliveryAssignments';
import { completionInstant } from './courierDeliveryCompletion';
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

function instant(value: string) {
  if (!completionInstant(value)) unavailable();
  return value.slice(0, 19) + value.slice(20, -1).padEnd(9, '0');
}

function allocation(count: Allocation, due: number, declared: number, submitted: string) {
  if (!count || !deliveryUuid(count.receiptId) || instant(count.countedAt) < submitted) unavailable();
  const { receiptId, countedAt, countedVnd, acceptedVnd, outstandingVnd, excessVnd, discrepancy } = count;
  if (!Number.isSafeInteger(countedVnd) || countedVnd < 0 || acceptedVnd !== Math.min(due, countedVnd)
    || outstandingVnd !== due - acceptedVnd || excessVnd !== countedVnd - acceptedVnd
    || discrepancy !== (due !== countedVnd || declared !== countedVnd)) unavailable();
  return Object.freeze({ receiptId, countedAt, countedVnd, acceptedVnd, outstandingVnd, excessVnd, discrepancy });
}

/** Receipt-only. No submission callback, persisted state, payment or settlement inference. */
export async function readCourierRemittanceHistory(bound: Bound, reader: Parameters<Bound>[0], key: string,
  history: (original: Original) => Promise<History>) {
  const original = bound(reader, key);
  const loaded = await history(original);
  if (bound(reader, key) !== original || !loaded || !deliveryUuid(loaded.requestId)
    || !loaded.reviewed || !Array.isArray(loaded.lines)) unavailable();
  const submitted = instant(loaded.submittedAt);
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
    const count = row.count === null ? null : allocation(row.count, item.dueVnd, item.declaredVnd, submitted);
    if (receipt !== undefined && (receipt?.receiptId !== count?.receiptId || receipt?.countedAt !== count?.countedAt))
      unavailable();
    receipt = count;
    return Object.freeze({ collectionId: item.collectionId, dueVnd: item.dueVnd, declaredVnd: item.declaredVnd, count });
  });
  return Object.freeze({ requestId: loaded.requestId, submittedAt: loaded.submittedAt, lines: Object.freeze(lines) });
}

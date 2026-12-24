import { CustomerApiError } from './client';
import { financeUuid } from './finance-charges-data';
import { usableDesk, type CashDesk, type CountOrder, type CountReadback } from './cashier-count-data';
import { validCountTime, type CashierScope, type ShiftDesk } from './cashier-journal-data';

function exact(value: unknown, fields: string): value is Record<string, unknown> {
  const keys = fields.split(' ');
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}

function invalid(): never { throw new CustomerApiError('RESPONSE_INVALID'); }

export function countPreview(scope: CashierScope, requestId: string, value: unknown): CashDesk {
  if (!exact(value, 'requestId courierId policyVersion original') || value.requestId !== requestId
      || typeof value.courierId !== 'string' || typeof value.policyVersion !== 'string'
      || !exact(value.original, 'shift shiftAssignment items')) return invalid();
  const { shift, shiftAssignment, items } = value.original;
  if (!exact(shift, 'id version') || shift.id !== scope.desk.shift.id || shift.version !== scope.desk.shift.version
      || !exact(shiftAssignment, 'id version') || shiftAssignment.id !== scope.desk.assignment.id
      || shiftAssignment.version !== scope.desk.assignment.version || !Array.isArray(items)
      || !items.every(item => exact(item, 'collectionId assignmentVersion dueVnd declaredVnd'))) return invalid();
  const lines = items.map(({ collectionId, assignmentVersion, dueVnd, declaredVnd }) => {
    if (!financeUuid(collectionId) || typeof assignmentVersion !== 'number'
        || typeof dueVnd !== 'number' || typeof declaredVnd !== 'number') return invalid();
    return { collectionId, assignmentVersion, dueVnd, declaredVnd };
  });
  const desk: CashDesk = {
    environment: scope.environment, stationId: scope.desk.stationId, stationName: scope.stationName,
    shiftId: scope.desk.shift.id, shiftVersion: scope.desk.shift.version, cashierId: scope.cashierId,
    shiftAssignmentId: scope.desk.assignment.id, shiftAssignmentVersion: scope.desk.assignment.version,
    requestId, courierId: value.courierId, policyVersion: value.policyVersion, lines,
  };
  if (!usableDesk(desk)) return invalid();
  return desk;
}

export function countBody({ desk, counts }: CountOrder) {
  return {
    requestId: desk.requestId, courierId: desk.courierId, policyVersion: desk.policyVersion,
    original: { shiftId: desk.shiftId, shiftVersion: desk.shiftVersion, shiftAssignmentId: desk.shiftAssignmentId,
      shiftAssignmentVersion: desk.shiftAssignmentVersion, items: desk.lines },
    observations: counts.map(({ collectionId, countedVnd, notes }) =>
      ({ collectionId, zeroConfirmed: countedVnd === 0 && !notes.length, notes })),
    confirmed: true,
  };
}

// Only a verified original-key lookup or committed confirmation can return this allocation set.
export function countReadback(order: CountOrder, shift: ShiftDesk, requestedAt: string, value: unknown): CountReadback {
  if (!exact(value, 'requestId lines') || value.requestId !== order.desk.requestId
      || !Array.isArray(value.lines) || value.lines.length !== order.desk.lines.length) return invalid();
  const remaining = new Map(order.desk.lines.map(line => [line.collectionId, line]));
  const observed = new Map(order.counts.map(row => [row.collectionId, row]));
  let receiptId: string | undefined, time: string | undefined;
  for (const row of value.lines) {
    if (!exact(row, 'collectionId declaredVnd count') || typeof row.collectionId !== 'string'
        || !exact(row.count, 'receiptId countedAt countedVnd acceptedVnd outstandingVnd excessVnd discrepancy')) return invalid();
    const item = remaining.get(row.collectionId), amount = observed.get(row.collectionId)?.countedVnd;
    if (!item || item.declaredVnd !== row.declaredVnd || amount === undefined) return invalid();
    const c = row.count;
    if (typeof c.receiptId !== 'string' || !financeUuid(c.receiptId) || (receiptId && receiptId !== c.receiptId)
        || typeof c.countedAt !== 'string' || !validCountTime(shift, requestedAt, c.countedAt)
        || (time && time !== c.countedAt) || c.countedVnd !== amount || c.acceptedVnd !== Math.min(amount, item.dueVnd)
        || c.outstandingVnd !== Math.max(0, item.dueVnd - amount) || c.excessVnd !== Math.max(0, amount - item.dueVnd)
        || c.discrepancy !== (amount !== item.dueVnd || amount !== item.declaredVnd)) return invalid();
    receiptId = c.receiptId;
    time = c.countedAt;
    remaining.delete(row.collectionId);
  }
  if (!receiptId || remaining.size) return invalid();
  return { receiptId, original: order };
}

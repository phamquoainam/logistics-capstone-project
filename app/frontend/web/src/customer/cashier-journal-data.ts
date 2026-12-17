import type { CashDesk } from './cashier-count-data';
import { totalVnd, usableDesk } from './cashier-count-data';
import { financeUuid } from './finance-charges-data';

// In-process projection of CashierRemittanceReads. The adapter owns authorization and time.
type Reference = Readonly<{ id: string; version: number }>;
export type ShiftDesk = Readonly<{
  stationId: string; shift: Reference; assignment: Reference; start: string; end: string;
}>;
export type CashierScope = Readonly<{
  desk: ShiftDesk; stationName: string; cashierId: string; environment: 'LOCAL' | 'TEST';
  // Explicit state from the verified shift revision, independent of the count permission.
  state: 'ASSIGNED' | 'OPEN' | 'CLOSED';
  canCount: boolean; sessionVersion: string; timeZone: string;
}>;
export type JournalCount = Readonly<{
  receiptId: string; recordedAt: string; countedVnd: number; acceptedVnd: number;
  outstandingVnd: number; excessVnd: number; discrepancies: number;
}>;
export type JournalRequest = Readonly<{
  requestId: string; courierId: string; recordedAt: string; collections: number;
  dueVnd: number; declaredVnd: number; count: JournalCount | null;
}>;
export type JournalPage = Readonly<{
  desk: ShiftDesk; requests: readonly JournalRequest[]; nextAfter: string | null;
}>;
export type JournalFilter = 'ALL' | 'PENDING' | 'DISCREPANCY' | 'MATCHED';
export type JournalQuery = Readonly<{
  filter: JournalFilter; courier: string | null; after: string | null; limit: number;
}>;

const natural = (value: number) => Number.isSafeInteger(value) && value >= 0;
const positive = (value: number) => natural(value) && value > 0;
const instant = (value: string) => typeof value === 'string'
  && /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z$/.test(value)
  && Number.isFinite(Date.parse(value)) && new Date(value).toISOString().slice(0, 19) === value.slice(0, 19);
// Date.parse truncates PostgreSQL timestamps to milliseconds.
function orderedTime(value: string) {
  return value.slice(0, 19) + value.slice(20, -1).padEnd(9, '0');
}
const validRef = (ref: Reference) => !!ref && financeUuid(ref.id) && positive(ref.version);

export function usableScope(scope: CashierScope) {
  const desk = scope?.desk;
  if (!desk || !['ASSIGNED', 'OPEN', 'CLOSED'].includes(scope.state) || !financeUuid(desk.stationId) || !financeUuid(scope.cashierId)
      || !validRef(desk.shift) || !validRef(desk.assignment) || !instant(desk.start) || !instant(desk.end)
      || orderedTime(desk.start) >= orderedTime(desk.end) || typeof scope.canCount !== 'boolean'
      || typeof scope.stationName !== 'string' || !scope.stationName.trim() || !scope.sessionVersion
      || !scope.timeZone || !['TEST', 'LOCAL'].includes(scope.environment)) return false;
  try {
    return !!new Intl.DateTimeFormat('vi-VN', { timeZone: scope.timeZone }).resolvedOptions().timeZone;
  } catch { return false; }
}

function deskKey(desk: ShiftDesk) {
  return JSON.stringify([desk?.stationId, desk?.shift?.id, desk?.shift?.version, desk?.assignment?.id,
    desk?.assignment?.version, desk?.start, desk?.end]);
}

export function scopeKey(scope: CashierScope) {
  return JSON.stringify([scope.environment, scope.cashierId, scope.sessionVersion, scope.state, scope.canCount, deskKey(scope.desk)]);
}

export function withinDesk(desk: ShiftDesk, value: string) {
  return instant(value) && orderedTime(value) >= orderedTime(desk.start) && orderedTime(value) < orderedTime(desk.end);
}

function matchesRow(scope: CashierScope, row: JournalRequest, query: JournalQuery): boolean {
  if (!row || !financeUuid(row.requestId) || row.requestId === query.after || !financeUuid(row.courierId)
      || row.courierId === scope.cashierId || (query.courier && query.courier !== row.courierId)
      || !withinDesk(scope.desk, row.recordedAt)
      || !positive(row.collections) || !positive(row.dueVnd) || !natural(row.declaredVnd))
    return false;
  const count = row.count;
  if (count === null) return query.filter === 'ALL' || query.filter === 'PENDING';
  if (!count || !financeUuid(count.receiptId) || !instant(count.recordedAt)
      || orderedTime(count.recordedAt) < orderedTime(row.recordedAt)
      || orderedTime(count.recordedAt) >= orderedTime(scope.desk.end)
      || !natural(count.discrepancies) || count.discrepancies > row.collections
      || !natural(count.countedVnd) || !natural(count.acceptedVnd) || !natural(count.outstandingVnd) || !natural(count.excessVnd)
      || count.acceptedVnd + count.outstandingVnd !== row.dueVnd
      || count.acceptedVnd + count.excessVnd !== count.countedVnd
      || (!count.discrepancies && (count.excessVnd || count.outstandingVnd || count.countedVnd !== row.declaredVnd)))
    return false;
  return query.filter === 'ALL' || query.filter === (count.discrepancies ? 'DISCREPANCY' : 'MATCHED');
}

export function matchesPage(scope: CashierScope, page: JournalPage, query: JournalQuery) {
  if (!usableScope(scope) || scope.state === 'ASSIGNED' || !page || deskKey(page.desk) !== deskKey(scope.desk)
      || !Array.isArray(page.requests) || page.requests.length > query.limit
      || !page.requests.every(row => matchesRow(scope, row, query))) return false;
  for (let i = 1; i < page.requests.length; i++) {
    const before = page.requests[i - 1], row = page.requests[i];
    const previous = orderedTime(before.recordedAt), current = orderedTime(row.recordedAt);
    if (previous < current || (previous === current && before.requestId <= row.requestId)) return false;
  }
  const ids = page.requests.map(row => row.requestId);
  const receipts = page.requests.flatMap(row => row.count ? [row.count.receiptId] : []);
  return ids.length === new Set(ids).size && receipts.length === new Set(receipts).size
    && (page.nextAfter === null || (ids.length === query.limit && page.nextAfter === ids.at(-1)));
}

export function matchesPending(scope: CashierScope, request: JournalRequest, detail: CashDesk) {
  return usableScope(scope) && scope.state === 'OPEN' && scope.canCount
    && request.count === null && usableDesk(detail) && detail.environment === scope.environment
    && detail.cashierId === scope.cashierId && detail.courierId === request.courierId
    && detail.requestId === request.requestId && detail.stationId === scope.desk.stationId
    && detail.shiftId === scope.desk.shift.id && detail.shiftVersion === scope.desk.shift.version
    && detail.shiftAssignmentId === scope.desk.assignment.id && detail.shiftAssignmentVersion === scope.desk.assignment.version
    && detail.lines.length === request.collections && totalVnd(detail.lines.map(line => line.dueVnd)) === request.dueVnd
    && totalVnd(detail.lines.map(line => line.declaredVnd)) === request.declaredVnd;
}

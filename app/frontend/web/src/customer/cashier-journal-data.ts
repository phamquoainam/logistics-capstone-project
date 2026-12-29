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
export type JournalTotals = Readonly<{
  collections: number; pending: number; discrepancies: number; dueVnd: number; declaredVnd: number;
  pendingVnd: number; countedVnd: number; acceptedVnd: number; shortageVnd: number; excessVnd: number;
}>;
export type JournalPage = Readonly<{
  totals: JournalTotals;
  desk: ShiftDesk; requests: readonly JournalRequest[]; nextAfter: string | null;
}>;
export type JournalFilter = 'ALL' | 'PENDING' | 'DISCREPANCY' | 'MATCHED';
export type JournalQuery = Readonly<{
  filter: JournalFilter; courier: string | null; after: string | null; limit: number;
}>;

const natural = (value: number) => Number.isSafeInteger(value) && value >= 0;
const positive = (value: number) => natural(value) && value > 0;
export const instant = (value: string) => typeof value === 'string'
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

export function deskKey(desk: ShiftDesk) {
  return JSON.stringify([desk?.stationId, desk?.shift?.id, desk?.shift?.version, desk?.assignment?.id,
    desk?.assignment?.version, desk?.start, desk?.end]);
}

export function scopeKey(scope: CashierScope) {
  return JSON.stringify([scope.environment, scope.cashierId, scope.sessionVersion, scope.state, scope.canCount, deskKey(scope.desk)]);
}

export function withinDesk(desk: ShiftDesk, value: string) {
  return instant(value) && orderedTime(value) >= orderedTime(desk.start) && orderedTime(value) < orderedTime(desk.end);
}

// Apply the same server-time bounds to the journal and to a recovered count, even after shift expiry.
export function validCountTime(desk: ShiftDesk, requestedAt: string, countedAt: string) {
  return withinDesk(desk, requestedAt) && withinDesk(desk, countedAt)
    && orderedTime(countedAt) >= orderedTime(requestedAt);
}

function matchesRow(scope: CashierScope, row: JournalRequest, query: JournalQuery): boolean {
  if (!row || !financeUuid(row.requestId) || row.requestId === query.after || !financeUuid(row.courierId)
      || row.courierId === scope.cashierId || (query.courier && query.courier !== row.courierId)
      || !withinDesk(scope.desk, row.recordedAt)
      || !positive(row.collections) || !positive(row.dueVnd) || !natural(row.declaredVnd))
    return false;
  const count = row.count;
  if (count === null) return query.filter === 'ALL' || query.filter === 'PENDING';
  if (!count || !financeUuid(count.receiptId) || !validCountTime(scope.desk, row.recordedAt, count.recordedAt)
      || !natural(count.discrepancies) || count.discrepancies > row.collections
      || !natural(count.countedVnd) || !natural(count.acceptedVnd) || !natural(count.outstandingVnd) || !natural(count.excessVnd)
      || count.acceptedVnd + count.outstandingVnd !== row.dueVnd
      || count.acceptedVnd + count.excessVnd !== count.countedVnd
      || (!count.discrepancies && (count.excessVnd || count.outstandingVnd || count.countedVnd !== row.declaredVnd)))
    return false;
  return query.filter === 'ALL' || query.filter === (count.discrepancies ? 'DISCREPANCY' : 'MATCHED');
}

// A page can disprove the server totals, but cannot supply them when a filter hides requests.
function matchesTotals({ totals, requests, nextAfter }: JournalPage, query: JournalQuery) {
  if (!totals) return false;
  const { collections, pending, discrepancies, dueVnd, declaredVnd, pendingVnd,
    countedVnd, acceptedVnd, shortageVnd, excessVnd } = totals;
  if (![collections, pending, discrepancies, dueVnd, declaredVnd, pendingVnd, countedVnd, acceptedVnd,
    shortageVnd, excessVnd].every(natural) || pending + discrepancies > collections
    || totalVnd([acceptedVnd, shortageVnd, pendingVnd]) !== dueVnd
    || totalVnd([acceptedVnd, excessVnd]) !== countedVnd
    || (pending === 0) !== (pendingVnd === 0) || pendingVnd < pending
    || dueVnd - pendingVnd < collections - pending
    || (pending === collections && (countedVnd || dueVnd !== pendingVnd))
    || (!discrepancies && (shortageVnd || excessVnd || (!pending && dueVnd !== declaredVnd)))) return false;
  const entireFilter = !query.after && !nextAfter && !query.courier;
  const visiblePending = totalVnd(requests.map(r => r.count ? 0 : r.collections));
  const visibleCounted = totalVnd(requests.map(r => r.count ? r.collections : 0));
  const allDiscrepancies = entireFilter && query.filter === 'DISCREPANCY';
  if (entireFilter && query.filter === 'PENDING' && visiblePending !== pending) return false;
  const allPending = visiblePending === pending;
  const allCounted = visibleCounted === collections - pending;
  const complete = (entireFilter && query.filter === 'ALL') || (allPending && allCounted);
  function covers(total: number, get: (row: JournalRequest) => number, exact = complete) {
    const visible = totalVnd(requests.map(get));
    return visible !== null && (exact ? total === visible : total >= visible);
  }
  return covers(collections, r => r.collections)
    && covers(pending, r => r.count ? 0 : r.collections)
    && covers(collections - pending, r => r.count ? r.collections : 0)
    && covers(discrepancies, r => r.count?.discrepancies ?? 0, complete || allCounted || allDiscrepancies)
    && covers(dueVnd, r => r.dueVnd) && covers(declaredVnd, r => r.declaredVnd)
    && covers(pendingVnd, r => r.count ? 0 : r.dueVnd, complete || allPending)
    && covers(countedVnd, r => r.count?.countedVnd ?? 0, complete || allCounted)
    && covers(acceptedVnd, r => r.count?.acceptedVnd ?? 0, complete || allCounted)
    && covers(shortageVnd, r => r.count?.outstandingVnd ?? 0, complete || allCounted || allDiscrepancies)
    && covers(excessVnd, r => r.count?.excessVnd ?? 0, complete || allCounted || allDiscrepancies);
}

export function matchesPage(scope: CashierScope, page: JournalPage, query: JournalQuery) {
  if (!usableScope(scope) || scope.state === 'ASSIGNED' || !page || deskKey(page.desk) !== deskKey(scope.desk)
      || !Array.isArray(page.requests) || page.requests.length > query.limit
      || !page.requests.every(row => matchesRow(scope, row, query)) || !matchesTotals(page, query)) return false;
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

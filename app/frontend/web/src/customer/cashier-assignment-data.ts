import { financeUuid as uuid } from './finance-charges-data';
import { CustomerApiError } from './client';

export const shiftZone = import.meta.env?.VITE_CASHIER_TIME_ZONE as string | undefined;
export const assignmentEnabled = import.meta.env?.VITE_CASHIER_ASSIGNMENT === 'TEST'
  && typeof window !== 'undefined' && window.location.protocol === 'https:' && shiftZone === 'Asia/Ho_Chi_Minh';

type Reference = { id: string; version: number };
export type Candidate = { accountId: string; displayName: string };
export type Row = { shift: Reference; assignment: Reference; start: string; end: string; recordedAt: string;
  action: keyof typeof actions; cashierId: string; replaceable: boolean; reason: string | null };
export const actions = { ASSIGN: 'Đã phân công', REASSIGN: 'Đã đổi thu ngân', OPEN: 'Đang mở', CLOSE: 'Đã đóng' };
export type Page = { rows: Row[]; nextAfter: string | null };
export type Order = { cashierId: string; confirmed: true; assign: { start: string; end: string } | null;
  replace: { shiftId: string; shiftVersion: number; shiftAssignmentId: string; shiftAssignmentVersion: number; reason: 'STAFF_CHANGE' } | null };

function invalid(): never { throw new CustomerApiError('RESPONSE_INVALID'); }
function fields(value: unknown, keys: string): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).sort().join(' ') === keys.split(' ').sort().join(' ');
}
function reference(v: unknown): v is Reference {
  return fields(v, 'id version') && uuid(v.id) && Number.isSafeInteger(v.version) && Number(v.version) > 0;
}
function time(v: unknown): v is string {
  return typeof v === 'string' && /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z$/.test(v) && Number.isFinite(Date.parse(v));
}
export function shiftPeople(value: unknown): Candidate[] {
  if (!Array.isArray(value)) invalid();
  const seen = new Set<string>();
  return value.map((person: unknown) => {
    if (!fields(person,'accountId displayName') || !uuid(person.accountId) || seen.has(person.accountId)
        || typeof person.displayName !== 'string' || !person.displayName.trim() || person.displayName.length > 100) invalid();
    seen.add(person.accountId);
    return { accountId: person.accountId, displayName: person.displayName };
  });
}
function row(value: unknown): Row {
  if (!fields(value,'shift assignment cashierId action reason start end recordedAt replaceable')
      || !reference(value.shift) || !reference(value.assignment) || !uuid(value.cashierId)
      || typeof value.action !== 'string' || !Object.hasOwn(actions,value.action)
      || (value.action === 'REASSIGN' ? typeof value.reason !== 'string' || !/^[A-Z][A-Z0-9_]*$/.test(value.reason) : value.reason !== null)
      || !time(value.start) || !time(value.end) || Date.parse(value.start) >= Date.parse(value.end)
      || !time(value.recordedAt) || typeof value.replaceable !== 'boolean' || (value.action === 'CLOSE' && value.replaceable)) invalid();
  return value as Row;
}
export function shiftPage(value: unknown, after: string | null): Page {
  if (!fields(value, 'rows nextAfter') || !Array.isArray(value.rows) || value.rows.length > 20) invalid();
  const rows = value.rows.map(row);
  if (rows.some((r,i) => r.shift.id <= (i ? rows[i-1].shift.id : after || ''))
      || (value.nextAfter !== null && (!uuid(value.nextAfter) || rows.length !== 20 || rows[19].shift.id !== value.nextAfter))) invalid();
  return { rows, nextAfter: value.nextAfter };
}
export function shiftHistory(value: unknown, current: Row): Row[] {
  if (!Array.isArray(value) || value.length !== current.shift.version) invalid();
  const history = value.map(row);
  if (history.some((r,i) => r.shift.id !== current.shift.id || r.shift.version !== i + 1
      || r.assignment.id !== current.assignment.id || r.start !== current.start || r.end !== current.end
      || r.replaceable || (r.action === 'ASSIGN') !== (i === 0))) invalid();
  const last = history[history.length-1];
  if (last.assignment.version !== current.assignment.version || last.cashierId !== current.cashierId
      || last.action !== current.action || last.recordedAt !== current.recordedAt) invalid();
  return history;
}
export function shiftReceipt(value: unknown, order: Order) {
  if (!fields(value, 'shift assignment recordedAt') || !time(value.recordedAt)
      || !reference(value.shift) || !reference(value.assignment)) invalid();
  const prior = order.replace;
  if (prior && (prior.shiftId !== value.shift.id || prior.shiftAssignmentId !== value.assignment.id)
      || value.shift.version !== (prior?.shiftVersion ?? 0) + 1
      || value.assignment.version !== (prior?.shiftAssignmentVersion ?? 0) + 1) invalid();
  return { shift: value.shift, recordedAt: value.recordedAt };
}

export function shiftTime(entered: string) {
  if (!assignmentEnabled || !/^\d{4}-\d\d-\d\dT\d\d:\d\d$/.test(entered)) return null;
  // The isolated VN pilot takes wall time in the displayed Station zone, independent of browser settings.
  const clock = Date.parse(entered + ':00Z');
  if (!Number.isFinite(clock) || new Date(clock).toISOString().slice(0,16) !== entered) return null;
  const parts = new Intl.DateTimeFormat('en-GB', { timeZone: shiftZone, year: 'numeric', month: '2-digit',
    day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
  function wall(utc: number) {
    const p = Object.fromEntries(parts.formatToParts(utc).map(part => [part.type, part.value]));
    return Date.parse(p.year + '-' + p.month + '-' + p.day + 'T' + p.hour + ':' + p.minute + ':00Z');
  }
  const utc = clock - (wall(clock) - clock);
  return wall(utc) === clock ? new Date(utc).toISOString().replace('.000Z','Z') : null;
}

import { AdminSessionError } from './session';

export type StaffEntry = { id: string; username: string; displayName: string; emailMasked: string; accountStatus: 'PENDING_ACTIVATION' | 'ACTIVE' | 'DISABLED'; emailVerified: boolean; principalState: 'PENDING' | 'ACTIVE' | 'CANCELLED'; accountVersion: number; principalVersion: number };
export type StaffSources = { employment: 'SOURCE_NOT_IMPLEMENTED'; unitAssignments: 'SOURCE_NOT_IMPLEMENTED'; accountSecurity: 'SOURCE_NOT_IMPLEMENTED' };
export type StaffPage = { items: StaffEntry[]; nextCursor: string | null; sources: StaffSources };
export type StaffDetail = { item: StaffEntry; sources: StaffSources };
const fail = (): never => { throw new AdminSessionError('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !(key in value))) return fail();
  return value as Record<string, unknown>;
}
const uuid = (value: unknown): value is string => typeof value === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000';
const text = (value: unknown, max: number): value is string => typeof value === 'string' && !!value.trim() && [...value].length <= max && !/[\u0000-\u001f\u007f]/u.test(value);
function entry(value: unknown): StaffEntry {
  const row = object(value, ['id', 'username', 'displayName', 'emailMasked', 'accountStatus', 'emailVerified', 'principalState', 'accountVersion', 'principalVersion']);
  if (!uuid(row.id) || !text(row.username, 80) || !text(row.displayName, 160) || !text(row.emailMasked, 258) || row.emailMasked !== 'Đã ẩn' && !/^[^@\s]•••@[^@\s]+$/u.test(row.emailMasked) || !['PENDING_ACTIVATION', 'ACTIVE', 'DISABLED'].includes(String(row.accountStatus)) || !['PENDING', 'ACTIVE', 'CANCELLED'].includes(String(row.principalState)) || typeof row.emailVerified !== 'boolean' || !Number.isSafeInteger(row.accountVersion) || Number(row.accountVersion) < 1 || !Number.isSafeInteger(row.principalVersion) || Number(row.principalVersion) < 1 || row.accountStatus === 'ACTIVE' && row.emailVerified !== true) return fail();
  return row as StaffEntry;
}
function sources(value: unknown): StaffSources {
  const row = object(value, ['employment', 'unitAssignments', 'accountSecurity']);
  if (Object.values(row).some(state => state !== 'SOURCE_NOT_IMPLEMENTED')) return fail();
  return row as StaffSources;
}
export function parseStaffPage(value: unknown, after?: string): StaffPage {
  const page = object(value, ['items', 'nextCursor', 'sources']);
  if (!Array.isArray(page.items) || page.items.length > 50 || page.nextCursor !== null && !uuid(page.nextCursor)) return fail();
  const items = page.items.map(entry);
  let previous = after;
  for (const row of items) { if (previous !== undefined && row.id <= previous) return fail(); previous = row.id; }
  if (page.nextCursor !== null && (items.length === 0 || page.nextCursor !== items.at(-1)?.id)) return fail();
  return { items, nextCursor: page.nextCursor as string | null, sources: sources(page.sources) };
}
export function parseStaffDetail(value: unknown, target: string): StaffDetail {
  const response = object(value, ['item', 'sources']), item = entry(response.item);
  if (item.id !== target) return fail();
  return { item, sources: sources(response.sources) };
}

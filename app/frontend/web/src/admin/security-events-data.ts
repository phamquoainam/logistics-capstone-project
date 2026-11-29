import { AdminSessionError } from './session';
export const eventTypes = ['IDENTITY_LOGIN', 'IDENTITY_REFRESH', 'IDENTITY_REFRESH_REPLAY', 'IDENTITY_LOGOUT'] as const;
export type SecurityEventType = typeof eventTypes[number];
export type EventQuery = { from: string; to: string; type?: SecurityEventType };
export type OwnSecurityEvent = { id: string; type: SecurityEventType; occurredAt: string };
export type EventPage = { items: OwnSecurityEvent[]; nextCursor: string | null; scope: 'CURRENT_ACCOUNT'; coverage: { sessionEvents: 'AVAILABLE'; failedAuthentication: 'SOURCE_NOT_IMPLEMENTED'; privilegeChanges: 'SOURCE_NOT_IMPLEMENTED'; unusualExports: 'SOURCE_NOT_IMPLEMENTED'; incidents: 'SOURCE_NOT_IMPLEMENTED' } };
export const eventLabels: Record<SecurityEventType, string> = { IDENTITY_LOGIN: 'Đăng nhập', IDENTITY_REFRESH: 'Làm mới phiên', IDENTITY_REFRESH_REPLAY: 'Phát hiện dùng lại refresh token', IDENTITY_LOGOUT: 'Đăng xuất' };
const fail = (): never => { throw new AdminSessionError('RESPONSE_INVALID'); };
function obj(value: unknown, keys: string[]): Record<string, unknown> { if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !(key in value))) return fail(); return value as Record<string, unknown>; }
const uuid = (value: unknown): value is string => typeof value === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000';
export function utc(value: unknown): value is string { return typeof value === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{3}(?:\d{3})?)?Z$/.test(value) && Number.isFinite(Date.parse(value)) && !/\.000Z$|\.\d{3}000Z$/.test(value) && new Date(Date.parse(value)).toISOString().slice(0, 19) === value.slice(0, 19); }
const normalized = (value: string) => value.replace(/(?:\.(\d{3}(?:\d{3})?))?Z$/, (_match, digits: string | undefined) => '.' + (digits ?? '').padEnd(6, '0') + 'Z');
export function canonicalTime(value: number) { return new Date(value).toISOString().replace('.000Z', 'Z'); }
export function eventParameters(query: EventQuery, before?: string) { return new URLSearchParams({ from: query.from, to: query.to, limit: '25', ...(query.type ? { type: query.type } : {}), ...(before ? { before } : {}) }); }
export function parseOwnEventPage(value: unknown, query: EventQuery): EventPage {
  const page = obj(value, ['items', 'nextCursor', 'scope', 'coverage']);
  if (!utc(query.from) || !utc(query.to) || !Array.isArray(page.items) || page.items.length > 25 || page.scope !== 'CURRENT_ACCOUNT' || page.nextCursor !== null && (typeof page.nextCursor !== 'string' || !/^[A-Za-z0-9_-]{1,512}$/.test(page.nextCursor))) return fail();
  const coverage = obj(page.coverage, ['sessionEvents', 'failedAuthentication', 'privilegeChanges', 'unusualExports', 'incidents']);
  if (coverage.sessionEvents !== 'AVAILABLE' || Object.entries(coverage).some(([key, state]) => key !== 'sessionEvents' && state !== 'SOURCE_NOT_IMPLEMENTED')) return fail();
  let previous = ''; const ids = new Set<string>();
  const items = page.items.map(value => {
    const row = obj(value, ['id', 'type', 'occurredAt']);
    if (!uuid(row.id) || !eventTypes.includes(row.type as SecurityEventType) || query.type && row.type !== query.type || !utc(row.occurredAt) || normalized(row.occurredAt) < normalized(query.from) || normalized(row.occurredAt) >= normalized(query.to) || ids.has(row.id)) return fail();
    const sort = normalized(row.occurredAt) + row.id; if (previous && sort >= previous) return fail(); previous = sort; ids.add(row.id);
    return row as OwnSecurityEvent;
  });
  if (page.nextCursor !== null && items.length === 0) return fail();
  return { items, nextCursor: page.nextCursor as string | null, scope: 'CURRENT_ACCOUNT', coverage: coverage as EventPage['coverage'] };
}

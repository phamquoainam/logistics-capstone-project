export const MAX_NOTICE_PAGE = 100000;
export type NoticeScope = Readonly<{ ownerKind: 'PERSONAL' | 'BUSINESS'; accountId: string; organizationId: string | null }>;
export type ShipmentNotice = Readonly<{ id: string; shipmentId: string; type: 'HANDOVER' | 'RECEIVING' | 'DELIVERY_COMPLETED'; publishedAt: string; readAt: string | null }>;
export type NoticePage = Readonly<{ items: readonly ShipmentNotice[]; page: number; size: 20; hasNext: boolean }>;
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
function fail(): never { throw new Error('NOTICE_RESPONSE_INVALID'); }
function check(value: unknown): asserts value { if (!value) fail(); }
function object(value: unknown, keys: readonly string[]): asserts value is Record<string, unknown> {
  check(value !== null && typeof value === 'object' && !Array.isArray(value));
  check(Object.keys(value).length === keys.length && Object.keys(value).every(k => keys.includes(k)));
}
export function noticeId(value: unknown): asserts value is string { check(typeof value === 'string' && uuid.test(value)); }
function instant(value: unknown): string {
  check(typeof value === 'string' && /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z$/.test(value));
  check(Number.isFinite(Date.parse(value)) && new Date(value).toISOString().slice(0, 19) === value.slice(0, 19));
  return value.slice(0, 19) + (value.split('.')[1]?.slice(0, -1) ?? '').padEnd(9, '0');
}
function envelope(value: unknown, scope: NoticeScope, field: string): asserts value is Record<string, unknown> {
  object(value, ['schemaVersion', 'scope', field]); check(value.schemaVersion === 'SHIPMENT_NOTICES_1');
  object(value.scope, ['ownerKind', 'accountId', 'organizationId']); noticeId(value.scope.accountId);
  check(value.scope.ownerKind === scope.ownerKind && value.scope.accountId === scope.accountId && value.scope.organizationId === scope.organizationId);
  if (scope.ownerKind === 'PERSONAL') check(scope.organizationId === null); else noticeId(scope.organizationId);
}
function notice(value: unknown): ShipmentNotice {
  object(value, ['id', 'shipmentId', 'type', 'publishedAt', 'readAt']); noticeId(value.id); noticeId(value.shipmentId);
  check(value.type === 'HANDOVER' || value.type === 'RECEIVING' || value.type === 'DELIVERY_COMPLETED');
  const published = instant(value.publishedAt); if (value.readAt !== null) check(instant(value.readAt) >= published);
  return Object.freeze({ ...value }) as ShipmentNotice;
}
export function decodeNoticePage(value: unknown, scope: NoticeScope, page: number): NoticePage {
  envelope(value, scope, 'notices'); const data = value.notices; object(data, ['items', 'page', 'size', 'hasNext']);
  check(Number.isSafeInteger(page) && page >= 0 && page <= MAX_NOTICE_PAGE && data.page === page && data.size === 20 && typeof data.hasNext === 'boolean');
  check(Array.isArray(data.items) && data.items.length <= 20 && (!data.hasNext || data.items.length === 20));
  const items = data.items.map(notice); check(new Set(items.map(n => n.id)).size === items.length);
  return Object.freeze({ items: Object.freeze(items), page, size: 20, hasNext: data.hasNext });
}
export function decodeNoticeUnread(value: unknown, scope: NoticeScope): string {
  envelope(value, scope, 'unread'); check(typeof value.unread === 'string' && /^(0|[1-9][0-9]{0,18})$/.test(value.unread));
  check(BigInt(value.unread) <= 9223372036854775807n); return value.unread;
}
export function decodeNoticeCapability(value: unknown, scope: NoticeScope): 'READY' | 'SOURCE_NOT_READY' {
  envelope(value, scope, 'state'); check(value.state === 'READY' || value.state === 'SOURCE_NOT_READY'); return value.state;
}
export function decodeNoticeRead(value: unknown, scope: NoticeScope, before: ShipmentNotice): ShipmentNotice {
  envelope(value, scope, 'notice'); const result = notice(value.notice);
  check(result.id === before.id && result.shipmentId === before.shipmentId && result.type === before.type && result.publishedAt === before.publishedAt
    && result.readAt !== null && (before.readAt === null || result.readAt === before.readAt)); return result;
}

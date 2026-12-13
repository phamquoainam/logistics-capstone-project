import { isLinehaulInstant as date, instantNanos } from './linehaul-time';
import { CustomerApiError } from './client';
import { parseSortingRoute } from './station-sorting';
import type { SortingRoute } from './station-sorting';

export type TripSeal = { id: string; manifestVersion: number; sealedAt: string };
export type TripAssignment = { id: string; version: number; driverId: string; driverDisplayName: string };
export type TripSummary = { id: string; code: string; version: number; state: 'ASSIGNED'; manifestId: string; manifestVersion: number; route: SortingRoute; assignment: TripAssignment; createdAt: string; updatedAt: string; sealId: string; itemCount: number };
export type Trip = Omit<TripSummary, 'sealId' | 'itemCount'> & { seal: TripSeal; items: { parcelId: string; shipmentId: string; barcode: string }[]; provenance: 'LOCAL_TEST' };
export type HandoverTrip = Omit<Trip, 'state'> & { state: 'ASSIGNED' | 'HANDOVER_CONFIRMED' };
export type LifecycleTrip = Omit<Trip, 'state'> & { state: 'ASSIGNED' | 'HANDOVER_CONFIRMED' | 'IN_TRANSIT' | 'ARRIVED' | 'RECEIVING' | 'RECEIVED' };
export type LifecycleSummary = Omit<TripSummary, 'state'> & { state: LifecycleTrip['state'] };
export type HandoverSummary = Omit<TripSummary, 'state'> & { state: HandoverTrip['state'] };
export type HandoverPage = { siteId: string; items: HandoverSummary[]; total: number; nextAfter: string | null; canHandover: boolean };
export type LifecycleHandoverPage = Omit<HandoverPage, 'items'> & { items: LifecycleSummary[] };
export type LifecycleTripPage = Omit<TripPage, 'items'> & { items: LifecycleSummary[] };
export const lifecycleStateLabel = (state: LifecycleTrip['state']) => ({ ASSIGNED: 'Chờ bàn giao', HANDOVER_CONFIRMED: 'Đã bàn giao cho tài xế', IN_TRANSIT: 'Đang vận chuyển', ARRIVED: 'Đã đến điểm nhận', RECEIVING: 'Đang tiếp nhận', RECEIVED: 'Đã tiếp nhận đủ' })[state];
export type TripPage = { siteId: string; items: TripSummary[]; total: number; nextAfter: string | null; canPrepare: boolean };
export type TripEligible = { id: string; code: string; version: number; route: SortingRoute; seal: TripSeal; itemCount: number };
export type TripEligiblePage = { siteId: string; items: TripEligible[]; total: number; nextAfter: string | null };
export type TripDriver = { accountId: string; displayName: string; eligibilityRevision: string };
export type TripDrivers = { items: TripDriver[]; total: number; nextAfter: string | null };
export type TripOperation = 'CREATE' | 'REASSIGN';
export type TripCommand = { tripId: string | null; expectedVersion: number; manifestId: string | null; manifestVersion: number; sealId: string | null; driverId: string };
export type TripResult = { trip: Trip; receipt: { operationId: string; targetId: string; operation: 'TRIP_CREATE' | 'TRIP_REASSIGN'; committedVersion: number; outcome: 'COMMITTED'; replayed: boolean } };
export type TripFilters = { code?: string; driverId?: string };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
// The station_manifest constraint in V60 fixes the code for each validated ID.
export const manifestCode = (id: string) => 'AP-M-' + id.replaceAll('-', '');
export const tripUuid = (v: unknown): v is string => typeof v === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const positive = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) > 0;
const display = (v: unknown): v is string => typeof v === 'string' && v.trim() === v && v.length > 0 && [...v].length <= 200 && !/[\u0000-\u001f\u007f]/.test(v);
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(k => Object.hasOwn(value, k))) return invalid();
  return value as Record<string, unknown>;
}
function seal(value: unknown, version: number): TripSeal {
  const s = object(value, ['id', 'manifestVersion', 'sealedAt']);
  if (!tripUuid(s.id) || s.manifestVersion !== version || !date(s.sealedAt)) return invalid();
  return s as TripSeal;
}
function assignment(value: unknown, version: number, physical = false): TripAssignment {
  const a = object(value, ['id', 'version', 'driverId', 'driverDisplayName']);
  if (!tripUuid(a.id) || (physical ? !positive(a.version) || a.version !== version - 1 : a.version !== version) || !tripUuid(a.driverId) || !display(a.driverDisplayName)) return invalid();
  return a as TripAssignment;
}
const common = ['id', 'code', 'version', 'state', 'manifestId', 'manifestVersion', 'route', 'assignment', 'createdAt', 'updatedAt'];
function head(row: Record<string, unknown>, site: string, physical: boolean | 'lifecycle' | 'routed' = false): Record<string, unknown> {
  if (physical === 'lifecycle' || physical === 'routed') {
    const a = object(row.assignment, ['id', 'version', 'driverId', 'driverDisplayName']);
    if (typeof row.state !== 'string') return invalid();
    const step = ['ASSIGNED', 'HANDOVER_CONFIRMED', 'IN_TRANSIT', 'ARRIVED', 'RECEIVING', 'RECEIVED'].indexOf(row.state);
    if (step < 0 || !positive(a.version) || !positive(row.version) || (physical === 'routed' ? row.version < a.version + Math.min(step, 4) : step < 4 ? row.version !== a.version + step : row.version < a.version + 4)) return invalid();
    // Reuse the unchanged planning validators against the assignment revision;
    // retain the actual later lifecycle version/state in the returned view.
    const base = head({ ...row, version: a.version, state: 'ASSIGNED' }, site);
    return { ...base, version: row.version, state: row.state };
  }
  if (!tripUuid(row.id) || row.code !== 'AP-T-' + row.id.replaceAll('-', '') || !positive(row.version) || !(row.state === 'ASSIGNED' || physical && row.state === 'HANDOVER_CONFIRMED') || !tripUuid(row.manifestId) || !positive(row.manifestVersion) || !date(row.createdAt) || !date(row.updatedAt) || instantNanos(row.updatedAt) < instantNanos(row.createdAt)) return invalid();
  return { ...row, route: parseSortingRoute(row.route, site), assignment: assignment(row.assignment, row.version, physical && row.state === 'HANDOVER_CONFIRMED') };
}
function summary(value: unknown, site: string, physical: boolean | 'lifecycle' | 'routed' = false): TripSummary {
  const row = object(value, [...common, 'sealId', 'itemCount']);
  if (!tripUuid(row.sealId) || !positive(row.itemCount) || row.itemCount > 200) return invalid();
  return head(row, site, physical) as TripSummary;
}
function parseCanonicalTrip(value: unknown, site: string, id: string | undefined, physical: boolean | 'lifecycle' | 'routed'): LifecycleTrip {
  const row = object(value, [...common, 'seal', 'items', 'provenance']), parsed = head(row, site, physical);
  if (id !== undefined && row.id !== id || row.provenance !== 'LOCAL_TEST' || !Array.isArray(row.items) || row.items.length < 1 || row.items.length > 200) return invalid();
  const sourceSeal = seal(row.seal, Number(row.manifestVersion));
  if (instantNanos(sourceSeal.sealedAt) > instantNanos(String(row.createdAt))) return invalid();
  const items = row.items.map(value => {
    const i = object(value, ['parcelId', 'shipmentId', 'barcode']);
    if (!tripUuid(i.parcelId) || !tripUuid(i.shipmentId) || i.barcode !== 'AP-P-' + i.parcelId.replaceAll('-', '')) return invalid();
    return i as Trip['items'][number];
  });
  if (items.some((i, n) => n > 0 && i.parcelId <= items[n - 1].parcelId)) return invalid();
  return { ...parsed, seal: sourceSeal, items } as LifecycleTrip;
}
export function parseTrip(value: unknown, site: string, id?: string): Trip { return parseCanonicalTrip(value, site, id, false) as Trip; }
export function parseHandoverTrip(value: unknown, site: string, id?: string): HandoverTrip { return parseCanonicalTrip(value, site, id, true) as HandoverTrip; }
export function parseOriginLifecycleTrip(value: unknown, site: string, id?: string): LifecycleTrip { return parseCanonicalTrip(value, site, id, 'lifecycle'); }
export function parseIncomingTrip(value: unknown, destination: string, id?: string): LifecycleTrip {
  const row = object(value, [...common, 'seal', 'items', 'provenance']);
  const r = row.route as Record<string, unknown> | null;
  if (!r || !tripUuid(r.originSiteId) || r.destinationSiteId !== destination) return invalid();
  return parseCanonicalTrip(value, r.originSiteId, id, 'lifecycle');
}
export function parseIncomingPage(value: unknown, site: string, limit: number, after?: string): { siteId: string; items: LifecycleSummary[]; total: number; nextAfter: string | null } {
  const p = page(value, ['siteId', 'items', 'total', 'nextAfter'], limit, after);
  if (p.siteId !== site) return invalid();
  const items = (p.items as unknown[]).map(value => {
    const row = object(value, [...common, 'sealId', 'itemCount']), r = row.route as Record<string, unknown> | null;
    if (!r || !tripUuid(r.originSiteId) || r.destinationSiteId !== site || !tripUuid(row.sealId) || !positive(row.itemCount) || row.itemCount > 200) return invalid();
    return head(row, r.originSiteId, 'lifecycle') as LifecycleSummary;
  });
  return { ...p, items } as { siteId: string; items: LifecycleSummary[]; total: number; nextAfter: string | null };
}
export function parseHandoverPage(value: unknown, site: string, limit: number, after?: string): HandoverPage {
  const p = page(value, ['siteId', 'items', 'total', 'nextAfter', 'canHandover'], limit, after);
  if (p.siteId !== site || typeof p.canHandover !== 'boolean') return invalid();
  return { ...p, items: (p.items as unknown[]).map(v => summary(v, site, true)) } as HandoverPage;
}
export function parseLifecycleHandoverPage(value: unknown, site: string, limit: number, after?: string): LifecycleHandoverPage {
  const p = page(value, ['siteId', 'items', 'total', 'nextAfter', 'canHandover'], limit, after);
  if (p.siteId !== site || typeof p.canHandover !== 'boolean') return invalid();
  return { ...p, items: (p.items as unknown[]).map(v => summary(v, site, 'lifecycle')) } as LifecycleHandoverPage;
}
function page(value: unknown, keys: string[], limit: number, after?: string, id = 'id') {
  const p = object(value, keys);
  if (!Array.isArray(p.items) || p.items.length > limit || !Number.isSafeInteger(p.total) || Number(p.total) < p.items.length || p.nextAfter !== null && !tripUuid(p.nextAfter)) return invalid();
  const items = p.items as Record<string, unknown>[];
  if (items.some((r, n) => !r || !tripUuid(r[id]) || after !== undefined && String(r[id]) <= after || n > 0 && String(r[id]) <= String(items[n - 1][id])) || p.nextAfter !== null && (items.length !== limit || p.nextAfter !== items.at(-1)?.[id])) return invalid();
  return p;
}
export function parseTripPage(value: unknown, site: string, filters: TripFilters, limit: number, after?: string): TripPage {
  const p = page(value, ['siteId', 'items', 'total', 'nextAfter', 'canPrepare'], limit, after);
  if (p.siteId !== site || typeof p.canPrepare !== 'boolean') return invalid();
  const items = (p.items as unknown[]).map(v => summary(v, site));
  if (items.some(i => filters.code !== undefined && !i.code.includes(filters.code) || filters.driverId !== undefined && i.assignment.driverId !== filters.driverId)) return invalid();
  return { ...p, items } as TripPage;
}
export function parseLifecycleTripPage(value: unknown, site: string, filters: TripFilters, limit: number, after?: string): LifecycleTripPage {
  const p = page(value, ['siteId', 'items', 'total', 'nextAfter', 'canPrepare'], limit, after);
  if (p.siteId !== site || typeof p.canPrepare !== 'boolean') return invalid();
  const items = (p.items as unknown[]).map(v => summary(v, site, 'lifecycle'));
  if (items.some(i => filters.code !== undefined && !i.code.includes(filters.code) || filters.driverId !== undefined && i.assignment.driverId !== filters.driverId)) return invalid();
  return { ...p, items } as LifecycleTripPage;
}
export function parseTripEligible(value: unknown, site: string, limit: number, after?: string): TripEligiblePage {
  const p = page(value, ['siteId', 'items', 'total', 'nextAfter'], limit, after);if (p.siteId !== site) return invalid();
  const items = (p.items as unknown[]).map(v => {
    const r = object(v, ['id', 'code', 'version', 'route', 'seal', 'itemCount']);
    if (!tripUuid(r.id) || r.code !== manifestCode(r.id) || !positive(r.version) || !positive(r.itemCount) || r.itemCount > 200) return invalid();
    return { ...r, route: parseSortingRoute(r.route, site), seal: seal(r.seal, r.version) } as TripEligible;
  });return { ...p, items } as TripEligiblePage;
}
export function parseTripDrivers(value: unknown, limit: number, after?: string): TripDrivers {
  const p = page(value, ['items', 'total', 'nextAfter'], limit, after, 'accountId');
  const items = (p.items as unknown[]).map(v => {const d = object(v, ['accountId', 'displayName', 'eligibilityRevision']);
    if (!tripUuid(d.accountId) || !display(d.displayName) || typeof d.eligibilityRevision !== 'string' || !/^[0-9a-f]{64}$/.test(d.eligibilityRevision)) return invalid();return d as TripDriver;});
  return { ...p, items } as TripDrivers;
}
export function parseTripResult(value: unknown, site: string, key: string, operation: TripOperation, command: TripCommand): TripResult {
  const r = object(value, ['trip', 'receipt']), trip = parseTrip(r.trip, site), receipt = object(r.receipt, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (receipt.operationId !== key || receipt.targetId !== trip.id || receipt.operation !== 'TRIP_' + operation || receipt.committedVersion !== trip.version || receipt.committedVersion !== command.expectedVersion + 1 || receipt.outcome !== 'COMMITTED' || typeof receipt.replayed !== 'boolean' || trip.assignment.driverId !== command.driverId || (operation === 'CREATE' ? trip.manifestId !== command.manifestId || trip.manifestVersion !== command.manifestVersion || trip.seal.id !== command.sealId : trip.id !== command.tripId)) return invalid();
  return { trip, receipt } as TripResult;
}

// Explicit versioned projection only. Legacy parsers retain their exact clocks.
export function parseRoutedOriginTrip(value: unknown, site: string, id?: string): LifecycleTrip { return parseCanonicalTrip(value, site, id, 'routed'); }
export function parseRoutedOriginSummary(value: unknown, site: string): LifecycleSummary { return summary(value, site, 'routed') as LifecycleSummary; }

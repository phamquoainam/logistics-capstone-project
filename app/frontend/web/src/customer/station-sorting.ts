import { CustomerApiError } from './client';

export type SortingRoute = { originSiteId: string; originSiteVersion: number; destinationSiteId: string; destinationCode: string; destinationSiteVersion: number; linkId: string; linkVersion: number; datasetVersion: string; serviceCode: string; originAreaCode: string; destinationAreaCode: string; effectiveFrom: string; effectiveTo: string | null };
export type SortingDecision = { id: string; parcelId: string; shipmentId: string; siteId: string; version: number; handlingVersion: number; bookingDatasetVersion: string; dropOffCode: string; route: SortingRoute; actorId: string; decidedAt: string; reason: string | null; provenance: 'LOCAL_TEST' };
export type SortingItem = { parcelId: string; shipmentId: string; barcode: string; siteId: string; stationCode: string; handlingVersion: number; proposedRoute: SortingRoute; currentDecision: SortingDecision | null; readiness: 'UNSORTED' | 'READY' | 'STALE' | 'ALLOCATED'; canWrite: boolean; expectedDecisionVersion?: number };
export type SortingPage = { siteId: string; items: SortingItem[]; total: number; nextAfter: string | null };
export type SortingHistory = { items: SortingDecision[]; nextBeforeVersion: number | null };
export type SortingResult = { decision: SortingDecision; receipt: { operationId: string; targetId: string; committedVersion: number; outcome: 'COMMITTED'; replayed: boolean } };
const routeKeys = ['originSiteId', 'originSiteVersion', 'destinationSiteId', 'destinationCode', 'destinationSiteVersion', 'linkId', 'linkVersion', 'datasetVersion', 'serviceCode', 'originAreaCode', 'destinationAreaCode', 'effectiveFrom', 'effectiveTo'];
const uuid = (v: unknown): v is string => typeof v === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const positive = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) > 0;
const date = (v: unknown): v is string => typeof v === 'string' && Number.isFinite(Date.parse(v));
const code = (v: unknown): v is string => typeof v === 'string' && /^[A-Z0-9][A-Z0-9-]{0,31}$/.test(v);
const dataset = (v: unknown): v is string => typeof v === 'string' && /^[A-Z0-9][A-Z0-9_-]{0,63}$/.test(v);
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(k => Object.hasOwn(value, k))) return invalid();
  return value as Record<string, unknown>;
}
function route(value: unknown, site: string): SortingRoute {
  const r = object(value, routeKeys);
  if (r.originSiteId !== site || !uuid(r.destinationSiteId) || r.destinationSiteId === site || !uuid(r.linkId) || !code(r.destinationCode) || !positive(r.originSiteVersion) || !positive(r.destinationSiteVersion) || !positive(r.linkVersion) || !dataset(r.datasetVersion) || typeof r.serviceCode !== 'string' || !/^[A-Z][A-Z0-9_]{0,31}$/.test(r.serviceCode) || !code(r.originAreaCode) || !code(r.destinationAreaCode) || !date(r.effectiveFrom) || r.effectiveTo !== null && (!date(r.effectiveTo) || Date.parse(r.effectiveTo) <= Date.parse(r.effectiveFrom))) return invalid();
  return r as unknown as SortingRoute;
}
export function parseSortingDecision(value: unknown, site: string, station: string, parcel?: string): SortingDecision { return decision(value,site,station,parcel,false); }
function decision(value: unknown, site: string, station: string, parcel: string | undefined, leg: boolean): SortingDecision {
  const d = object(value, ['id', 'parcelId', 'shipmentId', 'siteId', 'version', 'handlingVersion', 'bookingDatasetVersion', 'dropOffCode', 'route', 'actorId', 'decidedAt', 'reason', 'provenance']);
  if (!uuid(d.id) || !uuid(d.parcelId) || parcel !== undefined && parcel !== d.parcelId || !uuid(d.shipmentId) || d.siteId !== site || !positive(d.version) || d.handlingVersion !== 1 || !dataset(d.bookingDatasetVersion) || (leg ? !code(d.dropOffCode) : d.dropOffCode !== station) || !uuid(d.actorId) || !date(d.decidedAt) || d.provenance !== 'LOCAL_TEST' || d.reason !== null && (typeof d.reason !== 'string' || !d.reason.trim() || d.reason !== d.reason.trim() || d.reason.length > 500 || /[\u0000-\u001f\u007f]/.test(d.reason)) || Number(d.version) > 1 && d.reason === null) return invalid();
  const physical=route(d.route,site);
  if(leg && d.dropOffCode !== station && d.bookingDatasetVersion !== physical.datasetVersion) return invalid();
  return { ...d, route: physical } as SortingDecision;
}
function sameRoute(a: SortingRoute, b: SortingRoute) { return routeKeys.every(k => a[k as keyof SortingRoute] === b[k as keyof SortingRoute]); }
export function parseSortingItem(value: unknown, site: string, station: string, parcel?: string): SortingItem { return item(value,site,station,parcel,false); }
function item(value: unknown, site: string, station: string, parcel: string | undefined, leg: boolean): SortingItem {
  const r = object(value, ['parcelId', 'shipmentId', 'barcode', 'siteId', 'stationCode', 'handlingVersion', 'proposedRoute', 'currentDecision', 'readiness', 'canWrite']);
  if (!uuid(r.parcelId) || parcel !== undefined && parcel !== r.parcelId || !uuid(r.shipmentId) || r.barcode !== 'AP-P-' + r.parcelId.replaceAll('-', '') || r.siteId !== site || r.stationCode !== station || r.handlingVersion !== 1 || typeof r.canWrite !== 'boolean' || !['UNSORTED', 'READY', 'STALE', 'ALLOCATED'].includes(String(r.readiness))) return invalid();
  const proposedRoute = route(r.proposedRoute, site), currentDecision = r.currentDecision === null ? null : decision(r.currentDecision, site, station, r.parcelId,leg);
  if (currentDecision && currentDecision.shipmentId !== r.shipmentId || r.readiness === 'UNSORTED' && currentDecision !== null || r.readiness !== 'UNSORTED' && currentDecision === null || r.readiness === 'READY' && (!currentDecision || !sameRoute(currentDecision.route, proposedRoute))) return invalid();
  return { ...r, proposedRoute, currentDecision } as SortingItem;
}
export function parseSortingLegItem(value: unknown,site: string,station: string,parcel?: string): SortingItem {
  const v=object(value,['item','expectedDecisionVersion']), current=item(v.item,site,station,parcel,true);
  if(!Number.isSafeInteger(v.expectedDecisionVersion) || Number(v.expectedDecisionVersion)<0 || Number(v.expectedDecisionVersion)>=Number.MAX_SAFE_INTEGER
    || current.currentDecision && current.currentDecision.version!==v.expectedDecisionVersion) return invalid();
  return {...current,expectedDecisionVersion:Number(v.expectedDecisionVersion)};
}
export function parseSortingPage(value: unknown, site: string, station: string, limit: number, after?: string, barcode?: string): SortingPage {return page(value,site,station,limit,after,barcode,false);}
export function parseSortingLegPage(value: unknown, site: string, station: string, limit: number, after?: string, barcode?: string): SortingPage {return page(value,site,station,limit,after,barcode,true);}
function page(value: unknown, site: string, station: string, limit: number, after: string | undefined, barcode: string | undefined, leg: boolean): SortingPage {
  const p = object(value, ['siteId', 'items', 'total', 'nextAfter']);
  if (p.siteId !== site || !Array.isArray(p.items) || p.items.length > limit || !Number.isSafeInteger(p.total) || Number(p.total) < p.items.length || p.nextAfter !== null && !uuid(p.nextAfter)) return invalid();
  const items = p.items.map(v => leg ? parseSortingLegItem(v, site, station) : parseSortingItem(v, site, station));
  if (items.some((v, i) => after !== undefined && v.parcelId <= after || i > 0 && items[i - 1].parcelId >= v.parcelId || barcode !== undefined && v.barcode !== barcode) || p.nextAfter !== null && (items.length !== limit || p.nextAfter !== items.at(-1)?.parcelId || Number(p.total) <= items.length) || barcode !== undefined && Number(p.total) > 1) return invalid();
  return { siteId: site, items, total: Number(p.total), nextAfter: p.nextAfter as string | null };
}
export function parseSortingHistory(value: unknown, site: string, station: string, parcel: string, limit: number, before?: number): SortingHistory {return history(value,site,station,parcel,limit,before,false);}
export function parseSortingLegHistory(value: unknown, site: string, station: string, parcel: string, limit: number, before?: number): SortingHistory {return history(value,site,station,parcel,limit,before,true);}
function history(value: unknown, site: string, station: string, parcel: string, limit: number, before: number | undefined, leg: boolean): SortingHistory {
  const h = object(value, ['items', 'nextBeforeVersion']);
  if (!Array.isArray(h.items) || h.items.length > limit || h.nextBeforeVersion !== null && !positive(h.nextBeforeVersion)) return invalid();
  const items = h.items.map(v => decision(v, site, station, parcel,leg));
  if (items.some((v, i) => before !== undefined && v.version >= before || i > 0 && items[i - 1].version <= v.version) || h.nextBeforeVersion !== null && (items.length !== limit || h.nextBeforeVersion !== items.at(-1)?.version)) return invalid();
  return { items, nextBeforeVersion: h.nextBeforeVersion as number | null };
}
export function parseSortingResult(value: unknown, site: string, station: string, key: string, actor: string | undefined, parcel?: string, expected?: number): SortingResult {return result(value,site,station,key,actor,parcel,expected,false);}
export function parseSortingLegResult(value: unknown, site: string, station: string, key: string, actor: string | undefined, parcel?: string, expected?: number): SortingResult {return result(value,site,station,key,actor,parcel,expected,true);}
function result(value: unknown, site: string, station: string, key: string, actor: string | undefined, parcel: string | undefined, expected: number | undefined, leg: boolean): SortingResult {
  const r = object(value, ['decision', 'receipt']), receipt = object(r.receipt, ['operationId', 'targetId', 'committedVersion', 'outcome', 'replayed']);
  const parsed = decision(r.decision, site, station, parcel,leg);
  if (!actor || parsed.actorId !== actor || receipt.operationId !== key || receipt.targetId !== parsed.id || receipt.committedVersion !== parsed.version || expected !== undefined && parsed.version !== expected + 1 || receipt.outcome !== 'COMMITTED' || typeof receipt.replayed !== 'boolean') return invalid();
  return { decision:parsed, receipt } as SortingResult;
}

export { route as parseSortingRoute };

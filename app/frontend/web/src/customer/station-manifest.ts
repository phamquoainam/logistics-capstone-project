import { CustomerApiError } from './client';
import { parseSortingRoute } from './station-sorting';
import type { SortingRoute } from './station-sorting';

export type ManifestItem = { parcelId: string; shipmentId: string; decisionId: string; decisionVersion: number; handlingVersion: number };
export type ManifestSnapshot = { id: string; code: string; siteId: string; version: number; state: 'DRAFT' | 'SEALED'; route: SortingRoute; items: ManifestItem[]; createdBy: string; createdAt: string; updatedBy: string; updatedAt: string; seal: { id: string; operationId: string; actorId: string; sealedAt: string; manifestVersion: number } | null; provenance: 'LOCAL_TEST' };
export type ManifestDetail = { manifest: ManifestSnapshot; canWrite: boolean; canSeal: boolean; parcels: { parcelId: string; shipmentId: string; barcode: string }[] };
export type ManifestSummary = { id: string; code: string; version: number; state: 'DRAFT' | 'SEALED'; route: SortingRoute; itemCount: number; createdAt: string; updatedAt: string };
export type ManifestPage = { siteId: string; items: ManifestSummary[]; total: number; nextAfter: string | null; canWrite: boolean; canSeal: boolean };
export type ManifestRoutes = { items: SortingRoute[]; nextAfter: string | null };
export type ManifestEligible = { items: { reference: ManifestItem; barcode: string }[]; total: number; nextAfter: string | null };
export type ManifestOperation = 'CREATE' | 'REPLACE' | 'SEAL';
export type ManifestCommand = { manifestId: string | null; expectedVersion: number; route: SortingRoute; items: ManifestItem[] };
export type ManifestResult = { manifest: ManifestSnapshot; receipt: { operationId: string; targetId: string; operation: 'MANIFEST_CREATE' | 'MANIFEST_REPLACE' | 'MANIFEST_SEAL'; committedVersion: number; outcome: 'COMMITTED'; replayed: boolean } };
export type ManifestFilters = { code?: string; state?: 'DRAFT' | 'SEALED'; linkId?: string; destinationSiteId?: string };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const uuid = (value: unknown): value is string => typeof value === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000';
const positive = (value: unknown): value is number => Number.isSafeInteger(value) && Number(value) > 0;
const date = (value: unknown): value is string => typeof value === 'string' && value.length < 65 && Number.isFinite(Date.parse(value));
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) return invalid();
  return value as Record<string, unknown>;
}
function item(value: unknown): ManifestItem {
  const row = object(value, ['parcelId', 'shipmentId', 'decisionId', 'decisionVersion', 'handlingVersion']);
  if (!uuid(row.parcelId) || !uuid(row.shipmentId) || !uuid(row.decisionId) || !positive(row.decisionVersion) || row.handlingVersion !== 1) return invalid();
  return row as ManifestItem;
}
export function manifestReference(route: SortingRoute) { return { destinationSiteId: route.destinationSiteId, destinationSiteVersion: route.destinationSiteVersion, originSiteVersion: route.originSiteVersion, linkId: route.linkId, linkVersion: route.linkVersion }; }
export function manifestSelection(row: ManifestItem) { return { parcelId: row.parcelId, decisionId: row.decisionId, decisionVersion: row.decisionVersion, handlingVersion: row.handlingVersion }; }
export function sameManifestSet(left: ManifestItem[], right: ManifestItem[]) {
  if (left.length !== right.length) return false;
  return left.every(row => right.some(other => row.parcelId === other.parcelId && row.shipmentId === other.shipmentId && row.decisionId === other.decisionId && row.decisionVersion === other.decisionVersion && row.handlingVersion === other.handlingVersion));
}
function sameRoute(left: SortingRoute, right: SortingRoute) { return Object.keys(left).every(key => left[key as keyof SortingRoute] === right[key as keyof SortingRoute]); }
function ordered(items: { parcelId: string }[], after?: string) { return items.every((row, index) => (after === undefined || row.parcelId > after) && (index === 0 || row.parcelId > items[index - 1].parcelId)); }
export function parseManifestSnapshot(value: unknown, site: string): ManifestSnapshot {
  const row = object(value, ['id', 'code', 'siteId', 'version', 'state', 'route', 'items', 'createdBy', 'createdAt', 'updatedBy', 'updatedAt', 'seal', 'provenance']);
  if (!uuid(row.id) || row.code !== 'AP-M-' + row.id.replaceAll('-', '') || row.siteId !== site || !positive(row.version) || !['DRAFT', 'SEALED'].includes(String(row.state)) || !uuid(row.createdBy) || !uuid(row.updatedBy) || !date(row.createdAt) || !date(row.updatedAt) || Date.parse(row.updatedAt) < Date.parse(row.createdAt) || row.provenance !== 'LOCAL_TEST' || !Array.isArray(row.items) || row.items.length > 200) return invalid();
  const items = row.items.map(item), route = parseSortingRoute(row.route, site);
  if (!ordered(items)) return invalid();
  if (row.state === 'DRAFT') { if (row.seal !== null) return invalid(); }
  else {
    const seal = object(row.seal, ['id', 'operationId', 'actorId', 'sealedAt', 'manifestVersion']);
    if (!items.length || !uuid(seal.id) || !uuid(seal.operationId) || seal.actorId !== row.updatedBy || seal.sealedAt !== row.updatedAt || seal.manifestVersion !== row.version) return invalid();
  }
  return { ...row, route, items } as ManifestSnapshot;
}
export function parseManifestDetail(value: unknown, site: string, id: string): ManifestDetail {
  const row = object(value, ['manifest', 'canWrite', 'canSeal', 'parcels']), manifest = parseManifestSnapshot(row.manifest, site);
  if (manifest.id !== id || typeof row.canWrite !== 'boolean' || typeof row.canSeal !== 'boolean' || !Array.isArray(row.parcels) || row.parcels.length !== manifest.items.length) return invalid();
  const parcels = row.parcels.map(value => {
    const label = object(value, ['parcelId', 'shipmentId', 'barcode']);
    if (!uuid(label.parcelId) || !uuid(label.shipmentId) || label.barcode !== 'AP-P-' + label.parcelId.replaceAll('-', '') || !manifest.items.some(item => item.parcelId === label.parcelId && item.shipmentId === label.shipmentId)) return invalid();
    return label as ManifestDetail['parcels'][number];
  });
  if (!ordered(parcels)) return invalid();
  return { manifest, canWrite: row.canWrite, canSeal: row.canSeal, parcels };
}
export function parseManifestPage(value: unknown, site: string, filters: ManifestFilters, limit: number, after?: string): ManifestPage {
  const page = object(value, ['siteId', 'items', 'total', 'nextAfter', 'canWrite', 'canSeal']);
  if (page.siteId !== site || !Array.isArray(page.items) || page.items.length > limit || !Number.isSafeInteger(page.total) || Number(page.total) < page.items.length || typeof page.canWrite !== 'boolean' || typeof page.canSeal !== 'boolean' || page.nextAfter !== null && !uuid(page.nextAfter)) return invalid();
  const items = page.items.map(value => {
    const row = object(value, ['id', 'code', 'version', 'state', 'route', 'itemCount', 'createdAt', 'updatedAt']), route = parseSortingRoute(row.route, site);
    if (!uuid(row.id) || row.code !== 'AP-M-' + row.id.replaceAll('-', '') || !positive(row.version) || !['DRAFT', 'SEALED'].includes(String(row.state)) || !Number.isSafeInteger(row.itemCount) || Number(row.itemCount) < 0 || Number(row.itemCount) > 200 || row.state === 'SEALED' && row.itemCount === 0 || !date(row.createdAt) || !date(row.updatedAt) || Date.parse(row.updatedAt) < Date.parse(row.createdAt) || filters.code !== undefined && filters.code !== row.code || filters.state !== undefined && filters.state !== row.state || filters.linkId !== undefined && filters.linkId !== route.linkId || filters.destinationSiteId !== undefined && filters.destinationSiteId !== route.destinationSiteId) return invalid();
    return { ...row, route } as ManifestSummary;
  });
  if (items.some((row, index) => after !== undefined && row.id <= after || index > 0 && row.id <= items[index - 1].id) || page.nextAfter !== null && (items.length !== limit || page.nextAfter !== items.at(-1)?.id)) return invalid();
  return { siteId: site, items, total: Number(page.total), nextAfter: page.nextAfter as string | null, canWrite: page.canWrite, canSeal: page.canSeal };
}
export function parseManifestRoutes(value: unknown, site: string, limit: number, after?: string): ManifestRoutes {
  const page = object(value, ['items', 'nextAfter']);
  if (!Array.isArray(page.items) || page.items.length > limit || page.nextAfter !== null && (!uuid(page.nextAfter) || after !== undefined && page.nextAfter <= after)) return invalid();
  const items = page.items.map(row => parseSortingRoute(row, site));
  if (items.some((row, index) => after !== undefined && row.linkId <= after || index > 0 && row.linkId <= items[index - 1].linkId || page.nextAfter !== null && row.linkId > String(page.nextAfter))) return invalid();
  return { items, nextAfter: page.nextAfter as string | null };
}
export function parseManifestEligible(value: unknown, limit: number, after?: string, barcode?: string): ManifestEligible {
  const page = object(value, ['items', 'total', 'nextAfter']);
  if (!Array.isArray(page.items) || page.items.length > limit || !Number.isSafeInteger(page.total) || Number(page.total) < page.items.length || page.nextAfter !== null && !uuid(page.nextAfter)) return invalid();
  const items = page.items.map(value => {
    const row = object(value, ['reference', 'barcode']), reference = item(row.reference);
    if (row.barcode !== 'AP-P-' + reference.parcelId.replaceAll('-', '') || barcode !== undefined && barcode !== row.barcode) return invalid();
    return { reference, barcode: String(row.barcode) };
  });
  if (!ordered(items.map(row => row.reference), after) || page.nextAfter !== null && (items.length !== limit || page.nextAfter !== items.at(-1)?.reference.parcelId) || barcode !== undefined && Number(page.total) > 1) return invalid();
  return { items, total: Number(page.total), nextAfter: page.nextAfter as string | null };
}
export function parseManifestResult(value: unknown, site: string, key: string, actor: string | undefined, operation: ManifestOperation, command: ManifestCommand): ManifestResult {
  const result = object(value, ['manifest', 'receipt']), manifest = parseManifestSnapshot(result.manifest, site), receipt = object(result.receipt, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (!actor || manifest.updatedBy !== actor || receipt.operationId !== key || receipt.targetId !== manifest.id || receipt.operation !== 'MANIFEST_' + operation || receipt.committedVersion !== manifest.version || manifest.version !== command.expectedVersion + 1 || command.manifestId !== null && command.manifestId !== manifest.id || manifest.state !== (operation === 'SEAL' ? 'SEALED' : 'DRAFT') || !sameRoute(manifest.route, command.route) || !sameManifestSet(manifest.items, command.items) || receipt.outcome !== 'COMMITTED' || typeof receipt.replayed !== 'boolean' || operation === 'SEAL' && manifest.seal?.operationId !== key) return invalid();
  return { manifest, receipt } as ManifestResult;
}

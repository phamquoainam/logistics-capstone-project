import { CustomerApiError } from './client';

export type InventoryItem = { parcelId: string; shipmentId: string; barcode: string; holder: { siteId: string; stationCode: string }; lastCustody: { acceptanceId: string; scanId: string; occurredAt: string; provenance: 'SIMULATION' } };
export type InventoryPage = { siteId: string; items: InventoryItem[]; total: number; nextAfter: string | null };
const uuid = (value: unknown): value is string => typeof value === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000';
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) return invalid();
  return value as Record<string, unknown>;
}
export function parseInventoryItem(value: unknown, siteId: string, code: string, parcelId?: string): InventoryItem {
  const row = object(value, ['parcelId', 'shipmentId', 'barcode', 'holder', 'lastCustody']);
  const holder = object(row.holder, ['siteId', 'stationCode']), custody = object(row.lastCustody, ['acceptanceId', 'scanId', 'occurredAt', 'provenance']);
  if (!uuid(row.parcelId) || parcelId !== undefined && row.parcelId !== parcelId || !uuid(row.shipmentId) || row.barcode !== 'AP-P-' + row.parcelId.replaceAll('-', '') || holder.siteId !== siteId || holder.stationCode !== code || !uuid(custody.acceptanceId) || !uuid(custody.scanId) || typeof custody.occurredAt !== 'string' || !Number.isFinite(Date.parse(custody.occurredAt)) || custody.provenance !== 'SIMULATION') return invalid();
  return row as InventoryItem;
}
export function parseInventoryPage(value: unknown, siteId: string, code: string, limit: number, after?: string, barcode?: string): InventoryPage {
  const page = object(value, ['siteId', 'items', 'total', 'nextAfter']);
  if (page.siteId !== siteId || !Array.isArray(page.items) || page.items.length > limit || !Number.isSafeInteger(page.total) || Number(page.total) < page.items.length || page.nextAfter !== null && !uuid(page.nextAfter)) return invalid();
  const items = page.items.map(item => parseInventoryItem(item, siteId, code));
  if (items.some((item, index) => after !== undefined && item.parcelId <= after || index > 0 && items[index - 1].parcelId >= item.parcelId || barcode !== undefined && item.barcode !== barcode)
    || page.nextAfter !== null && (items.length !== limit || page.nextAfter !== items.at(-1)?.parcelId || Number(page.total) <= items.length)
    || barcode !== undefined && Number(page.total) > 1) return invalid();
  return { siteId, items, total: Number(page.total), nextAfter: page.nextAfter as string | null };
}

import { CustomerApiError } from './client';

export const eligibilityReasons = {
  NOT_RECEIVED: 'Chưa có biên nhận tại điểm đích', INTERMEDIATE_SITE: 'Đang ở Hub trung gian',
  WRONG_DESTINATION: 'Chưa ở đúng vùng đích', ROUTE_MISMATCH: 'Chặng vận chuyển không khớp tuyến đã đặt',
  OPEN_DISCREPANCY: 'Còn sai lệch chưa giải quyết', ACTIVE_RESTRICTION: 'Có hạn chế đang hiệu lực',
  ACTIVE_HOLD: 'Kiện đang bị giữ', EFFECTIVE_CANCELLATION: 'Đã hủy hiệu lực',
  BLOCKING_PENDING_CANCELLATION: 'Yêu cầu hủy đang chặn phát', ACTIVE_RETURN: 'Đang trong luồng hoàn',
  ACTIVE_ASSIGNMENT: 'Đã có phân công hiện tại', TERMINAL_DELIVERY: 'Đã giao kết thúc',
  PHYSICAL_SOURCE_INCOMPLETE: 'Chưa đủ bằng chứng hàng thực tế', BOOKED_ROUTE_UNAVAILABLE: 'Chưa đọc được tuyến đã đặt',
  BOOKED_ROUTE_INCOMPLETE: 'Tuyến đã đặt chưa đủ dữ liệu', RESTRICTION_SOURCE_INCOMPLETE: 'Chưa đủ nguồn hạn chế',
  RESTRICTION_POLICY_INCOMPATIBLE: 'Nguồn hạn chế chưa tương thích', RESTRICTION_SOURCE_STALE: 'Nguồn hạn chế đã thay đổi',
  RESTRICTION_OUTSIDE_POLICY_SCOPE: 'Chưa xác minh được phạm vi hạn chế',
} as const;
export type EligibilityReason = keyof typeof eligibilityReasons;
export type EligibilityItem = { parcelId: string; shipmentId: string; barcode: string; custodyVersion: number; route: { serviceCode: string; datasetVersion: string; destinationAreaCode: string } | null; status: 'ELIGIBLE' | 'INELIGIBLE' | 'UNKNOWN'; reasons: EligibilityReason[] };
export type EligibilitySite = { id: string; code: string; type: 'STATION' | 'HUB'; areaCode: string; version: number };
export type EligibilityPage = { schemaVersion: 'DESTINATION_DELIVERY_ELIGIBILITY_1'; site: EligibilitySite; items: EligibilityItem[]; totalHeld: number; nextAfter: string | null };
export type EligibilityDetail = { schemaVersion: 'DESTINATION_DELIVERY_ELIGIBILITY_1'; site: EligibilitySite; item: EligibilityItem };
const object = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object' && !Array.isArray(v);
const keys = (v: unknown, names: string[]): v is Record<string, unknown> => object(v) && Object.keys(v).length === names.length && names.every(k => Object.hasOwn(v, k));
const id = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const text = (v: unknown): v is string => typeof v === 'string' && v.trim().length > 0 && v.length <= 160 && !/[\x00-\x1f\x7f]/.test(v);
const integer = (v: unknown, min: number): v is number => Number.isSafeInteger(v) && Number(v) >= min;
const invalid = () => new CustomerApiError('RESPONSE_INVALID');
export function eligibilityParcelId(barcode: string) {
  if (!/^AP-P-[0-9a-f]{32}$/.test(barcode)) throw new CustomerApiError('VALIDATION_FAILED');
  const raw = barcode.slice(5);
  return [raw.slice(0, 8), raw.slice(8, 12), raw.slice(12, 16), raw.slice(16, 20), raw.slice(20)].join('-');
}
const unknowns = new Set<EligibilityReason>(['PHYSICAL_SOURCE_INCOMPLETE', 'BOOKED_ROUTE_UNAVAILABLE', 'BOOKED_ROUTE_INCOMPLETE', 'RESTRICTION_SOURCE_INCOMPLETE', 'RESTRICTION_POLICY_INCOMPATIBLE', 'RESTRICTION_SOURCE_STALE', 'RESTRICTION_OUTSIDE_POLICY_SCOPE']);
function site(v: unknown, requested: string, code: string): EligibilitySite {
  if (!keys(v, ['id', 'code', 'type', 'areaCode', 'version']) || !id(v.id) || v.id !== requested || v.code !== code || !text(v.code) || !text(v.areaCode) || (v.type !== 'STATION' && v.type !== 'HUB') || !integer(v.version, 1)) throw invalid();
  return v as EligibilitySite;
}
function item(v: unknown, location: EligibilitySite, exact?: string): EligibilityItem {
  if (!keys(v, ['parcelId', 'shipmentId', 'barcode', 'custodyVersion', 'route', 'status', 'reasons']) || !id(v.parcelId) || !id(v.shipmentId) || exact !== undefined && v.parcelId !== exact || v.barcode !== 'AP-P-' + v.parcelId.replaceAll('-', '') || !integer(v.custodyVersion, 1) || !Array.isArray(v.reasons) || !v.reasons.every(k => typeof k === 'string' && Object.hasOwn(eligibilityReasons, k)) || new Set(v.reasons).size !== v.reasons.length) throw invalid();
  const reasons = v.reasons as EligibilityReason[], blocking = reasons.some(k => !unknowns.has(k));
  if (v.status !== (blocking ? 'INELIGIBLE' : reasons.length ? 'UNKNOWN' : 'ELIGIBLE')) throw invalid();
  const missingRoute = reasons.some(k => ['PHYSICAL_SOURCE_INCOMPLETE', 'BOOKED_ROUTE_UNAVAILABLE', 'BOOKED_ROUTE_INCOMPLETE'].includes(k));
  if (v.route === null ? !missingRoute : missingRoute || !keys(v.route, ['serviceCode', 'datasetVersion', 'destinationAreaCode']) || !Object.values(v.route).every(text)) throw invalid();
  if (v.status === 'ELIGIBLE' && (location.type !== 'STATION' || v.custodyVersion < 3 || v.custodyVersion % 2 !== 1 || (v.route as EligibilityItem['route'])?.destinationAreaCode !== location.areaCode)) throw invalid();
  return v as EligibilityItem;
}
export function parseEligibilityPage(v: unknown, requested: string, code: string, limit: number, after?: string, exact?: string): EligibilityPage {
  if (!integer(limit, 1) || limit > 50 || !id(requested) || after !== undefined && !id(after) || exact !== undefined && (!id(exact) || after !== undefined) || !keys(v, ['schemaVersion', 'site', 'items', 'totalHeld', 'nextAfter']) || v.schemaVersion !== 'DESTINATION_DELIVERY_ELIGIBILITY_1' || !Array.isArray(v.items) || v.items.length > limit || !integer(v.totalHeld, v.items.length) || exact !== undefined && v.totalHeld > 1 || v.nextAfter !== null && !id(v.nextAfter)) throw invalid();
  // The count covers all matching held parcels, including those before the cursor.
  if (after === undefined && (v.items.length !== Math.min(v.totalHeld, limit)
    || (v.nextAfter !== null) !== (v.totalHeld > limit))) throw invalid();
  const location = site(v.site, requested, code), items = v.items.map(row => item(row, location, exact));
  let previous = after;
  for (const row of items) { if (previous !== undefined && row.parcelId <= previous) throw invalid(); previous = row.parcelId; }
  if (v.nextAfter !== null && (items.length !== limit || v.totalHeld <= items.length || v.nextAfter !== previous || exact !== undefined)) throw invalid();
  return { schemaVersion: v.schemaVersion, site: location, items, totalHeld: v.totalHeld, nextAfter: v.nextAfter };
}
export function parseEligibilityDetail(v: unknown, requested: string, code: string, exact: string): EligibilityDetail {
  if (!id(exact) || !keys(v, ['schemaVersion', 'site', 'item']) || v.schemaVersion !== 'DESTINATION_DELIVERY_ELIGIBILITY_1') throw invalid();
  const location = site(v.site, requested, code);
  return { schemaVersion: v.schemaVersion, site: location, item: item(v.item, location, exact) };
}

import { CustomerApiError } from './client';
import { assignmentUuid as uuid, validAssignmentTime } from './delivery-assignments';
import { hasOperationsAccess, type OperationsSite } from './operations-access';

export const shipmentStates = {
  BOOKED: 'Đã đặt', ACCEPTED: 'Đã tiếp nhận', IN_TRANSIT: 'Đang vận chuyển',
  HANDED_OVER: 'Đã bàn giao cho tài xế', RECEIVED: 'Đã nhận tại điểm đến',
  OUT_FOR_DELIVERY: 'Đang giao', DELIVERY_FAILED: 'Giao thất bại', REATTEMPT: 'Giao lại',
  HANDBACK: 'Trả trạm', RETURNING: 'Đang hoàn', RETURNED: 'Đã hoàn', DELIVERED: 'Đã giao',
  CANCELLED: 'Đã hủy', PARTIAL: 'Một phần', UNKNOWN: 'Chưa xác định',
};
export type ShipmentStatus = keyof typeof shipmentStates;
export type ShipmentFilter = ShipmentStatus | 'HOLD' | '';
export type ShipmentRow = { shipmentId: string; shipmentCode: string; status: ShipmentStatus; parcelCount: number };
export type RegisterPage = { siteId: string; items: ShipmentRow[]; total: number; nextAfter: string | null };
export type RegisterDetail = Omit<ShipmentRow, 'parcelCount'> & {
  siteId: string;
  parcels: {
    parcelId: string; barcode: string; custody: 'SITE' | 'COURIER' | 'RECIPIENT' | 'SENDER' | null;
    stationCode: string | null; courierId: string | null; manifestId: string | null;
    pod: boolean | null; exception: 'HOLD' | 'DELIVERY_FAILED' | 'HANDBACK' | null;
  }[];
  timeline: { status: ShipmentStatus; occurredAt: string }[];
  codStatus: 'COLLECTED' | 'PENDING' | null;
};
const metricKeys = ['inventory', 'pickup', 'eligible', 'assignments', 'incidents', 'handbacks',
  'failed', 'reattempt', 'returns', 'hold', 'pickupOverdue', 'pickupDue', 'incidentOverdue'] as const;
export type DashboardMetrics = Partial<Record<typeof metricKeys[number], number | null>>;

const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const record = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object' && !Array.isArray(v);
const count = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) >= 0;
const state = (v: unknown): v is ShipmentStatus => typeof v === 'string' && Object.hasOwn(shipmentStates, v);
const identified = (v: Record<string, unknown>) => uuid(v.shipmentId)
  && v.shipmentCode === 'AP-SIM-' + v.shipmentId.replaceAll('-', '') && state(v.status);
export const validRegisterQuery = (text: string) => !text || uuid(text) || /^AP-(SIM|P)-[a-f0-9]{32}$/.test(text);
export const validRegisterFilter = (value: string): value is ShipmentFilter => value === '' || value === 'HOLD' || state(value);

export function canReadRegister(site: OperationsSite) {
  return !!site.permissions && hasOperationsAccess(site, 'inventory')
    && (hasOperationsAccess(site, 'station') || hasOperationsAccess(site, 'receiving'));
}

export function dashboardMetrics(value: unknown, siteId: string): DashboardMetrics {
  if (!record(value) || Object.keys(value).length !== 2 || value.siteId !== siteId || !record(value.metrics)
    || Object.entries(value.metrics).some(([key, n]) => !metricKeys.some(item => item === key) || n !== null && !count(n))) return invalid();
  return value.metrics;
}

export function registerPage(value: unknown, siteId: string, limit: number, filter: ShipmentFilter, query: string, after?: string): RegisterPage {
  if (!record(value) || Object.keys(value).length !== 4 || value.siteId !== siteId
    || !Array.isArray(value.items) || value.items.length > limit || !count(value.total) || value.total < value.items.length) return invalid();
  const seen = new Set<string>();
  for (const item of value.items) {
    if (!record(item) || Object.keys(item).length !== 4 || !identified(item)
      || !uuid(item.shipmentId) || item.shipmentId === after || seen.has(item.shipmentId)
      || !count(item.parcelCount) || !item.parcelCount || filter && filter !== 'HOLD' && item.status !== filter
          && !(item.status === 'PARTIAL' && item.parcelCount > 1 && ['DELIVERY_FAILED', 'REATTEMPT'].includes(filter))
      || query.startsWith('AP-SIM-') && query !== item.shipmentCode) return invalid();
    seen.add(item.shipmentId);
  }
  if (value.nextAfter !== null && (!uuid(value.nextAfter) || value.items.length !== limit
    || value.items.at(-1).shipmentId !== value.nextAfter)) return invalid();
  return value as RegisterPage;
}

export function registerDetail(value: unknown, siteId: string, shipmentId: string): RegisterDetail {
  if (!record(value) || Object.keys(value).length !== 7 || value.siteId !== siteId
    || value.shipmentId !== shipmentId || !identified(value) || !Array.isArray(value.parcels) || !value.parcels.length
    || !Array.isArray(value.timeline) || ![null, 'COLLECTED', 'PENDING'].includes(value.codStatus as string | null)) return invalid();
  const seen = new Set<string>();
  for (const p of value.parcels) {
    if (!record(p) || Object.keys(p).length !== 8 || !uuid(p.parcelId) || seen.has(p.parcelId)
      || p.barcode !== 'AP-P-' + p.parcelId.replaceAll('-', '')
      || p.stationCode !== null && (typeof p.stationCode !== 'string' || !/^[A-Z0-9-]{1,32}$/.test(p.stationCode))
      || p.courierId !== null && !uuid(p.courierId) || p.manifestId !== null && !uuid(p.manifestId)
      || p.pod !== null && typeof p.pod !== 'boolean' || ![null, 'SITE', 'COURIER', 'RECIPIENT', 'SENDER'].includes(p.custody as string | null)
      || ![null, 'DELIVERY_FAILED', 'HANDBACK', 'HOLD'].includes(p.exception as string | null)) return invalid();
    seen.add(p.parcelId);
  }
  for (const event of value.timeline) {
    if (!record(event) || Object.keys(event).length !== 2 || !validAssignmentTime(event.occurredAt) || !state(event.status)) return invalid();
  }
  return value as RegisterDetail;
}

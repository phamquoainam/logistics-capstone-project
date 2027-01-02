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
export const serviceNames = { ROAD_STANDARD: 'Tiêu chuẩn', ROAD_ECO: 'Tiết kiệm', ROAD_EXPRESS: 'Nhanh' };
export type ShipmentFilter = ShipmentStatus | 'HOLD' | '';
export type ShipmentRow = { shipmentId: string; shipmentCode: string; status: ShipmentStatus; parcelCount: number };
export type RegisterPage = { siteId: string; items: ShipmentRow[]; total: number; nextAfter: string | null };
type Step = { status: ShipmentStatus; occurredAt: string };
export const failureReasons = {
  UNREACHABLE: 'Không liên lạc được', RECIPIENT_ABSENT: 'Người nhận vắng mặt', RECIPIENT_RESCHEDULED: 'Người nhận hẹn lại',
  REFUSED: 'Từ chối nhận hàng', WRONG_ADDRESS: 'Sai địa chỉ', SITE_INACCESSIBLE: 'Không thể tiếp cận điểm giao',
  COD_PAYMENT_REFUSED: 'Từ chối thanh toán COD', COD_PAYMENT_UNAVAILABLE: 'Chưa thể thanh toán COD',
  INCOMPLETE_ADDRESS: 'Địa chỉ thiếu thông tin', DAMAGED: 'Hàng hư hỏng', OTHER: 'Lý do khác',
};
type FailedAttempt = { attempt: number; occurredAt: string; courierId: string | null; reason: keyof typeof failureReasons; proposedAt: string | null };
export type RegisterDetail = Omit<ShipmentRow, 'parcelCount'> & {
  siteId: string;
  serviceCode?: keyof typeof serviceNames | null;
  parcels: {
    parcelId: string; barcode: string; custody: 'SITE' | 'COURIER' | 'RECIPIENT' | 'SENDER' | null;
    stationCode: string | null; courierId: string | null; manifestId: string | null;
    pod: boolean | null; exception: 'HOLD' | 'DELIVERY_FAILED' | 'HANDBACK' | null;
    status?: ShipmentStatus; timeline?: Step[];
    tripId?: string | null; assignmentId?: string | null; pickupRequestId?: string | null;
    weightGrams?: number | null; lengthMm?: number | null; widthMm?: number | null; heightMm?: number | null;
    attempts?: FailedAttempt[] | null; nextAction?: 'REATTEMPT' | 'HANDBACK' | 'VERIFY' | null;
  }[];
  timeline: Step[];
  codStatus: 'COLLECTED' | 'PENDING' | null;
};
const metricKeys = ['inventory', 'pickup', 'eligible', 'assignments', 'incidents', 'handbacks',
  'booked', 'outForDelivery', 'delivered', 'inTransit', 'returning', 'returned', 'cancelled', 'partial',
  'sorting', 'manifests', 'awaitingDeparture', 'awaitingReceipt', 'pickingUp',
  'failed', 'reattempt', 'returns', 'hold', 'pickupOverdue', 'pickupDue', 'incidentOverdue'] as const;
export type DashboardMetrics = Partial<Record<typeof metricKeys[number], number | null>>;
export const taskStates = { ASSIGNED: 'Đã phân công', REVOKED: 'Đã thu hồi', OUT_FOR_DELIVERY: 'Đang giao',
  DELIVERED: 'Đã giao', DELIVERY_FAILED: 'Giao thất bại', PARTIAL: 'Các kiện khác trạng thái', HANDBACK: 'Trả trạm' };
export type CourierLoad = {
  courierId: string; assigned: number; held: number | null; remaining: number | null; completed: number | null; failed: number | null;
  tasks: { kind: 'DELIVERY'; id: string; status: keyof typeof taskStates; parcelCount: number; occurredAt: string }[];
};
export type DashboardSnapshot = { siteId: string; asOf?: string; metrics: DashboardMetrics; couriers?: CourierLoad[] | null };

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

export function dashboardMetrics(value: unknown, siteId: string): DashboardSnapshot {
  if (!record(value) || Object.keys(value).some(k => !['siteId', 'asOf', 'metrics', 'couriers'].includes(k))
    || Object.hasOwn(value, 'asOf') && !validAssignmentTime(value.asOf)
    || value.siteId !== siteId || !record(value.metrics)
    || Object.entries(value.metrics).some(([key, n]) => !metricKeys.some(item => item === key) || n !== null && !count(n))) return invalid();
  if (Object.hasOwn(value, 'couriers') && value.couriers !== null) {
    if (!Array.isArray(value.couriers)) return invalid();
    const seen = new Set<string>();
    for (const row of value.couriers) {
      if (!record(row) || Object.keys(row).length !== 7 || !uuid(row.courierId) || seen.has(row.courierId)
        || !count(row.assigned) || [row.held, row.remaining, row.completed, row.failed].some(n => n !== null && !count(n))
        || !Array.isArray(row.tasks)) return invalid();
      seen.add(row.courierId);
      const ids = new Set<string>();
      for (const t of row.tasks) {
        if (!record(t) || Object.keys(t).length !== 5 || t.kind !== 'DELIVERY' || !uuid(t.id) || ids.has(t.id)
          || typeof t.status !== 'string' || !Object.hasOwn(taskStates, t.status)
          || !count(t.parcelCount) || !t.parcelCount || !validAssignmentTime(t.occurredAt)) return invalid();
        ids.add(t.id);
      }
    }
  }
  return value as DashboardSnapshot;
}

export function registerPage(value: unknown, siteId: string, limit: number, filter: ShipmentFilter, query: string, after?: string): RegisterPage {
  if (!record(value) || Object.keys(value).length !== 4 || value.siteId !== siteId
    || !Array.isArray(value.items) || value.items.length > limit || !count(value.total) || value.total < value.items.length) return invalid();
  const seen = new Set<string>();
  for (const item of value.items) {
    if (!record(item) || Object.keys(item).length !== 4 || !identified(item)
      || !uuid(item.shipmentId) || item.shipmentId === after || seen.has(item.shipmentId)
      || !count(item.parcelCount) || !item.parcelCount || item.status === 'PARTIAL' && item.parcelCount < 2
      || filter && filter !== 'HOLD' && item.status !== filter && item.status !== 'PARTIAL'
      || query.startsWith('AP-SIM-') && query !== item.shipmentCode) return invalid();
    seen.add(item.shipmentId);
  }
  if (value.nextAfter !== null && (!uuid(value.nextAfter) || value.items.length !== limit
    || value.items.at(-1).shipmentId !== value.nextAfter)) return invalid();
  return value as RegisterPage;
}

function validTimeline(steps: unknown) {
  return Array.isArray(steps) && steps.every(event => record(event) && Object.keys(event).length === 2
    && validAssignmentTime(event.occurredAt) && state(event.status));
}

export function registerDetail(value: unknown, siteId: string, shipmentId: string): RegisterDetail {
  if (!record(value)) return invalid();
  const extended = Object.hasOwn(value, 'serviceCode');
  if (Object.keys(value).length !== (extended ? 8 : 7) || value.siteId !== siteId
    || extended && value.serviceCode !== null && (typeof value.serviceCode !== 'string' || !Object.hasOwn(serviceNames, value.serviceCode))
    || value.shipmentId !== shipmentId || !identified(value) || !Array.isArray(value.parcels) || !value.parcels.length
    || !validTimeline(value.timeline) || ![null, 'COLLECTED', 'PENDING'].includes(value.codStatus as string | null)) return invalid();
  const seen = new Set<string>();
  for (const p of value.parcels) {
    if (!record(p) || Object.keys(p).length !== (extended ? 19 : 8) || !uuid(p.parcelId) || seen.has(p.parcelId)
      || p.barcode !== 'AP-P-' + p.parcelId.replaceAll('-', '')
      || p.stationCode !== null && (typeof p.stationCode !== 'string' || !/^[A-Z0-9-]{1,32}$/.test(p.stationCode))
      || p.courierId !== null && !uuid(p.courierId) || p.manifestId !== null && !uuid(p.manifestId)
      || p.pod !== null && typeof p.pod !== 'boolean' || ![null, 'SITE', 'COURIER', 'RECIPIENT', 'SENDER'].includes(p.custody as string | null)
      || ![null, 'DELIVERY_FAILED', 'HANDBACK', 'HOLD'].includes(p.exception as string | null)) return invalid();
    if (extended && (!state(p.status) || p.status === 'PARTIAL' || !validTimeline(p.timeline)
      || ![null, 'REATTEMPT', 'HANDBACK', 'VERIFY'].includes(p.nextAction as string | null)
      || p.attempts !== null && (!Array.isArray(p.attempts) || p.attempts.some(a => !record(a) || Object.keys(a).length !== 5
        || !count(a.attempt) || !a.attempt || !validAssignmentTime(a.occurredAt) || a.courierId !== null && !uuid(a.courierId)
        || typeof a.reason !== 'string' || !Object.hasOwn(failureReasons, a.reason) || a.proposedAt !== null && !validAssignmentTime(a.proposedAt)))
      || [p.tripId, p.assignmentId, p.pickupRequestId].some(id => id !== null && !uuid(id))
      || [p.weightGrams, p.lengthMm, p.widthMm, p.heightMm].some(n => n !== null && (!count(n) || !n)))) return invalid();
    seen.add(p.parcelId);
  }
  if (extended) {
    const statuses = new Set(value.parcels.map(p => p.status));
    if (statuses.size > 1 ? value.status !== 'PARTIAL' : !statuses.has(value.status)) return invalid();
  }
  return value as RegisterDetail;
}

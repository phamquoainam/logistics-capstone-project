import { identityUuid } from './identity-data';

export const operatingDays = { MON: 'Thứ hai', TUE: 'Thứ ba', WED: 'Thứ tư', THU: 'Thứ năm', FRI: 'Thứ sáu', SAT: 'Thứ bảy', SUN: 'Chủ nhật' };
export function validDailyHours(intervals: unknown): intervals is string[] {
  return Array.isArray(intervals) && intervals.length <= 2 && intervals.every((interval, index) =>
    typeof interval === 'string' && /^([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-3]):[0-5][0-9]$/.test(interval)
    && interval.slice(0, 5) < interval.slice(6) && (!index || intervals[index - 1].slice(6) <= interval.slice(0, 5)));
}
export function validOperatingHours(value: unknown): value is Record<string, string[]> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.entries(value).every(([day, hours]) => Object.hasOwn(operatingDays, day) && validDailyHours(hours));
}

export const siteCapabilityCodes = ['SITE_READ', 'STATION_INTAKE', 'LINEHAUL_RECEIVING'] as const;
export type SiteCapability = typeof siteCapabilityCodes[number];
export const capabilityNames: Record<SiteCapability, string> = {
  SITE_READ: 'đọc địa điểm',
  STATION_INTAKE: 'tiếp nhận tại Station',
  LINEHAUL_RECEIVING: 'tiếp nhận đường dài',
};
export function isSiteCapabilities(value: unknown): value is SiteCapability[] {
  return Array.isArray(value) && value.length <= siteCapabilityCodes.length && new Set(value).size === value.length
    && value.every(capability => typeof capability === 'string' && (siteCapabilityCodes as readonly string[]).includes(capability));
}

export function validSiteClassification(type: unknown, state: unknown, capabilities: unknown): boolean {
  return (type === 'STATION' || type === 'HUB')
    && (state === 'ACTIVE' || state === 'INACTIVE')
    && isSiteCapabilities(capabilities)
    && (type === 'STATION' || !capabilities.includes('STATION_INTAKE'));
}

export type SiteConfiguration = { name: string; locationText: string; areaCode: string; latitude: number | null; longitude: number | null; timezone: string; operatingHours: Record<string, string[]>; capabilities: SiteCapability[]; state: 'ACTIVE' | 'INACTIVE'; effectiveFrom: string; effectiveTo: string | null };
export type LinkConfiguration = { fromSiteId: string; toSiteId: string; serviceCode: string; datasetVersion: string; areaCode: string; dropOffCode: string; effectiveFrom: string; effectiveTo: string | null };
export type SiteVersion = { id: string; code: string; type: 'STATION' | 'HUB'; version: number; configuration: SiteConfiguration; provenance: 'SIMULATION' };
export type LinkVersion = { id: string; version: number; configuration: LinkConfiguration };
export type NetworkHistory = { items: (SiteVersion | LinkVersion)[]; nextBeforeVersion: number | null };
export type NetworkWrite = { kind: 'site' | 'link' | 'coverage'; key: string; target?: string; version?: number; body: Record<string, unknown> };
export type NetworkReceipt = { operationId: string; targetId: string; operation: string; committedVersion: number; outcome: 'COMMITTED'; replayed: boolean };
const invalid = (): never => { throw new Error('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> { if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !Object.hasOwn(value, key))) return invalid();return value as Record<string, unknown>; }
const text = (v: unknown, max: number): string => typeof v === 'string' && v.length > 0 && [...v].length <= max ? v : invalid();
const version = (v: unknown): number => Number.isSafeInteger(v) && Number(v) > 0 ? Number(v) : invalid();
const time = (v: unknown): string => typeof v === 'string' && v.endsWith('Z') && Number.isFinite(Date.parse(v)) ? v : invalid();
export function parseNetworkHistory(value: unknown, kind: 'site' | 'link', id: string, before?: number): NetworkHistory {
  const page = object(value, ['items', 'nextBeforeVersion']);if (!Array.isArray(page.items) || page.items.length > 20 || page.nextBeforeVersion !== null && (!Number.isSafeInteger(page.nextBeforeVersion) || Number(page.nextBeforeVersion) < 1)) return invalid();
  let previous = before ?? Infinity;
  const items = page.items.map(value => {
    const row = object(value, kind === 'site' ? ['id', 'code', 'type', 'version', 'configuration', 'provenance'] : ['id', 'version', 'configuration']);
    if (row.id !== id || version(row.version) >= previous) return invalid();previous = Number(row.version);
    const config = object(row.configuration, kind === 'site' ? ['name', 'locationText', 'areaCode', 'latitude', 'longitude', 'timezone', 'operatingHours', 'capabilities', 'state', 'effectiveFrom', 'effectiveTo'] : ['fromSiteId', 'toSiteId', 'serviceCode', 'datasetVersion', 'areaCode', 'dropOffCode', 'effectiveFrom', 'effectiveTo']);
    time(config.effectiveFrom);if (config.effectiveTo !== null && Date.parse(time(config.effectiveTo)) <= Date.parse(String(config.effectiveFrom))) return invalid();
    if (kind === 'site') {
      text(row.code, 32);if (row.provenance !== 'SIMULATION') return invalid();
      text(config.name, 120);text(config.locationText, 500);text(config.areaCode, 32);text(config.timezone, 64);
      if (!validSiteClassification(row.type, config.state, config.capabilities) || (config.latitude === null) !== (config.longitude === null) || config.latitude !== null && (typeof config.latitude !== 'number' || !Number.isFinite(config.latitude) || Math.abs(config.latitude) > 90 || typeof config.longitude !== 'number' || !Number.isFinite(config.longitude) || Math.abs(config.longitude) > 180) || !validOperatingHours(config.operatingHours)) return invalid();
      return row as SiteVersion;
    }
    if (!identityUuid(config.fromSiteId) || !identityUuid(config.toSiteId) || config.fromSiteId === config.toSiteId) return invalid();for (const key of ['serviceCode', 'areaCode', 'dropOffCode']) text(config[key], 32);text(config.datasetVersion, 64);return row as LinkVersion;
  });
  if (page.nextBeforeVersion !== null && (items.length !== 20 || page.nextBeforeVersion !== previous)) return invalid();
  return { items, nextBeforeVersion: page.nextBeforeVersion as number | null };
}
export function parseNetworkReceipt(value: unknown, command: NetworkWrite): NetworkReceipt {
  const row = object(value, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (row.operationId !== command.key || !identityUuid(row.targetId) || command.target !== undefined && row.targetId !== command.target || row.operation !== networkOperation(command) || row.outcome !== 'COMMITTED' || typeof row.replayed !== 'boolean' || version(row.committedVersion) !== (command.version ?? 0) + 1) return invalid();return row as NetworkReceipt;
}
export function networkProblem(code: string): string {
  const messages: Record<string, string> = { ACCESS_DENIED: 'Quyền quản lý mạng lưới không còn hiệu lực.', SESSION_INVALID: 'Phiên đã hết hạn hoặc bị thu hồi. Đăng nhập lại.', VALIDATION_FAILED: 'Kiểm tra các trường, giờ hoạt động và mốc hiệu lực.', PRECONDITION_STALE: 'Đã có phiên bản mới. Tải lại lịch sử trước khi sửa.', RESOURCE_NOT_FOUND: 'Không tìm thấy địa điểm, liên kết hoặc kết quả yêu cầu.', STATE_CONFLICT: 'Mã hoặc cấu hình liên kết không phù hợp. Kiểm tra địa điểm và vùng phục vụ.', IDEMPOTENCY_CONFLICT: 'Mã yêu cầu đã được dùng cho nội dung khác.', RESOURCE_IN_USE: 'Địa điểm đang có công việc chưa kết thúc. Chưa thể áp dụng thay đổi.', OUTCOME_UNKNOWN: 'Chưa xác định kết quả. Kiểm tra kết quả hoặc thử lại yêu cầu đang giữ.', RESPONSE_INVALID: 'Phản hồi chưa hợp lệ. Không dùng dữ liệu này để chỉnh sửa.' };
  return messages[code] ?? 'Chưa kết nối được chức năng mạng lưới. Vui lòng thử lại sau.';
}


export function networkOperation(command: NetworkWrite): string { return command.kind === 'coverage' ? 'COVERAGE_' + (command.target ? 'PUBLISH' : 'CREATE') : (command.kind === 'site' ? 'SITE_' : 'LINK_') + (command.target ? 'VERSION' : 'CREATE'); }
export type CoverageConfiguration = { datasetVersion: string; serviceCode: string; fromAreaCode: string; toAreaCode: string; originSiteId: string; destinationSiteId: string; linkId: string; effectiveFrom: string; effectiveTo: string | null };
export type CoverageRevision = { id: string; version: number; state: 'DRAFT' | 'PUBLISHED'; configuration: CoverageConfiguration; provenance: 'LOCAL_TEST' };
export type CoveragePage = { items: CoverageRevision[]; nextCursor: string | null };
export function parseCoverageRevision(value: unknown, expected?: string): CoverageRevision {
  const row = object(value, ['id', 'version', 'state', 'configuration', 'provenance']);if (!identityUuid(row.id) || expected !== undefined && row.id !== expected || row.provenance !== 'LOCAL_TEST' || !(row.version === 1 && row.state === 'DRAFT' || row.version === 2 && row.state === 'PUBLISHED')) return invalid();
  const config = object(row.configuration, ['datasetVersion', 'serviceCode', 'fromAreaCode', 'toAreaCode', 'originSiteId', 'destinationSiteId', 'linkId', 'effectiveFrom', 'effectiveTo']);
  text(config.datasetVersion, 64);for (const key of ['serviceCode', 'fromAreaCode', 'toAreaCode']) text(config[key], 32);for (const key of ['originSiteId', 'destinationSiteId', 'linkId']) if (!identityUuid(config[key])) return invalid();
  if (config.originSiteId === config.destinationSiteId || config.fromAreaCode === config.toAreaCode) return invalid();time(config.effectiveFrom);if (config.effectiveTo !== null && Date.parse(time(config.effectiveTo)) <= Date.parse(String(config.effectiveFrom))) return invalid();return row as CoverageRevision;
}
export function parseCoveragePage(value: unknown, after?: string): CoveragePage {
  const page = object(value, ['items', 'nextCursor']);if (!Array.isArray(page.items) || page.items.length > 20 || page.nextCursor !== null && !identityUuid(page.nextCursor)) return invalid();
  const items = page.items.map(value => parseCoverageRevision(value));let previous = after ?? '';for (const item of items) { if (item.id <= previous) return invalid();previous = item.id; }
  if (page.nextCursor !== null && (items.length !== 20 || page.nextCursor !== previous)) return invalid();return { items, nextCursor: page.nextCursor as string | null };
}

export type PickupSlot = {
  id: string; version: number; datasetVersion: string; serviceCode: string; areaCode: string;
  startsAt: string; endsAt: string; capacity: number; booked: number;
};
export type PickupDay = {
  stationId: string; stationVersion: number; zoneId: string; date: string;
  closed: boolean; closureVersion: number; slots: PickupSlot[];
};
export type PickupWrite = {
  stationId: string; key: string;
  body: { stationVersion: number; date: string; reason: string; expectedVersion: number } & (
    { operation: 'CLOSURE'; closed: boolean } |
    { operation: 'SLOT'; slotId: string | null } & Omit<PickupSlot, 'id' | 'version' | 'booked'>
  );
};

export function stationTime(instant: string | number, timeZone: string) {
  return new Date(instant).toLocaleString('sv-SE', { timeZone, dateStyle: 'short', timeStyle: 'medium' });
}

export function pickupInstant(date: string, clock: string, zone: string) {
  const local = date + ' ' + clock + (clock.length === 5 ? ':00' : '');
  const utc = Date.parse(local.replace(' ', 'T') + 'Z');
  // Round-trip both offsets around a possible DST change. Reject skipped or ambiguous times.
  const matches = new Set<string>();
  for (const probe of [utc - 86400000, utc + 86400000]) {
    const offset = Date.parse(stationTime(probe, zone).replace(' ', 'T') + 'Z') - probe;
    const instant = new Date(utc - offset).toISOString();
    if (stationTime(instant, zone) === local) matches.add(instant);
  }
  return matches.size === 1 ? [...matches][0] : undefined;
}

export function parsePickupDay(value: unknown, stationId: string, date: string): PickupDay {
  const day = object(value, ['stationId', 'stationVersion', 'zoneId', 'date', 'closed', 'closureVersion', 'slots']);
  const zone = text(day.zoneId, 64);
  version(day.stationVersion);
  if (day.stationId !== stationId || day.date !== date || typeof day.closed !== 'boolean'
      || !Number.isSafeInteger(day.closureVersion) || Number(day.closureVersion) < (day.closed ? 1 : 0)
      || !Array.isArray(day.slots)) return invalid();
  new Intl.DateTimeFormat('vi-VN', { timeZone: zone });
  const ids = new Set<string>();
  for (const item of day.slots) {
    const slot = object(item, ['id', 'version', 'datasetVersion', 'serviceCode', 'areaCode', 'startsAt', 'endsAt', 'capacity', 'booked']);
    version(slot.version); version(slot.capacity);
    text(slot.datasetVersion, 64); text(slot.serviceCode, 32); text(slot.areaCode, 32);
    if (!identityUuid(slot.id) || ids.has(slot.id) || !Number.isSafeInteger(slot.booked) || Number(slot.booked) < 0
        || Date.parse(time(slot.startsAt)) >= Date.parse(time(slot.endsAt))
        || stationTime(String(slot.startsAt), zone).slice(0, 10) !== date) return invalid();
    ids.add(slot.id);
  }
  return day as PickupDay;
}

export function parsePickupReceipt(value: unknown, { key, body }: PickupWrite) {
  const row = object(value, ['operationId', 'targetId', 'committedVersion', 'replayed']);
  if (row.operationId !== key || !identityUuid(row.targetId) || typeof row.replayed !== 'boolean'
      || body.operation === 'SLOT' && body.slotId !== null && body.slotId !== row.targetId
      || version(row.committedVersion) !== body.expectedVersion + 1) return invalid();
  return { version: Number(row.committedVersion), replayed: row.replayed };
}

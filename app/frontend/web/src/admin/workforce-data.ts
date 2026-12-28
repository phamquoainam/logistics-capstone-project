import { identityUuid } from './identity-data';

export const workforcePurposes = { SUPPORT: 'CSKH', OPERATIONS: 'Vận hành', COURIER: 'Courier', FINANCE: 'Finance — đọc cước' } as const;
export type WorkforcePurpose = keyof typeof workforcePurposes;
export type WorkforceStaff = { accountId: string; displayName: string; maskedEmail: string; purpose: WorkforcePurpose; accountStatus: 'PENDING_ACTIVATION' | 'ACTIVE' | 'DISABLED'; version: number };
export type WorkforcePage = { items: WorkforceStaff[]; nextCursor: string | null };
export type WorkforceInvitation = { displayName: string; email: string; purpose: WorkforcePurpose; reason: string };
export type WorkforceReceipt = { operationId: string; targetId: string; operation: 'INVITE' | 'RESEND' | 'CANCEL' | 'DISABLE' | 'REACTIVATE' | 'GRANT_SITE' | 'REVOKE_SITE'; committedVersion: number; outcome: 'COMMITTED'; replayed: boolean };
export const workforceSitePermissions = { SITE_READ: 'Xem địa điểm', STATION_INTAKE: 'Tiếp nhận tại Station', STATION_INVENTORY_READ: 'Xem tồn kho Station', STATION_SORT_WRITE: 'Phân loại tại Station', STATION_MANIFEST_READ: 'Xem Manifest Station', STATION_MANIFEST_WRITE: 'Lập Manifest Draft Station', STATION_MANIFEST_SEAL: 'Niêm phong Manifest Station', TRANSFER_READ: 'Xem chuyến trung chuyển', TRANSFER_PREPARE: 'Lập và phân công chuyến', LINEHAUL_TRIP_READ: 'Đọc chuyến được giao cho Driver', TRANSFER_HANDOVER: 'Xác nhận bàn giao điểm đi', LINEHAUL_HANDOVER: 'Quét và nhận bàn giao chuyến', LINEHAUL_TRANSPORT: 'Ghi nhận khởi hành và đến nơi', RECEIVING_READ: 'Xem nhận hàng điểm đến', RECEIVING_CONFIRM: 'Xác nhận nhận hàng điểm đến', DELIVERY_ELIGIBILITY_READ: 'Xem điều kiện đưa vào Delivery Pool', DELIVERY_ASSIGNMENT_READ: 'Xem phân công giao hàng', DELIVERY_ASSIGNMENT_WRITE: 'Tạo và điều chỉnh phân công giao hàng', DELIVERY_RELEASE: 'Xác nhận bàn giao giao hàng tại Station', DELIVERY_LOAD_CONFIRM: 'Xác nhận Courier nhận tải giao hàng', DELIVERY_CONFIRM: 'Xác nhận hoàn tất giao kiện đã nhận', LINEHAUL_INCIDENT_REPORT: 'Báo trễ hoặc sự cố chuyến', TRANSFER_INCIDENT_READ: 'Xem báo cáo chuyến', TRANSFER_INCIDENT_HANDLE: 'Xử lý sự cố chuyến', TRANSFER_REROUTE: 'Đổi tuyến chuyến trung chuyển', PICKUP_RECEIVING_READ: 'Xem nhận hàng Pickup', PICKUP_RECEIVING_CONFIRM: 'Xác nhận nhận hàng Pickup', PICKUP_ASSIGNMENT_READ: 'Xem phân công Pickup', PICKUP_ASSIGNMENT_WRITE: 'Phân công Pickup', PICKUP_TASK_READ: 'Xem nhiệm vụ Pickup', PICKUP_CONFIRM: 'Xác nhận lấy hàng', PICKUP_TEAM_READ: 'Xem nhóm Pickup', COD_COLLECTION_READ: 'Xem khoản thu COD', COD_COLLECTION_CONFIRM: 'Xác nhận thu COD', COD_REMITTANCE_READ: 'Xem biên nhận nộp COD', COD_REMITTANCE_SUBMIT: 'Đề nghị nộp COD', COD_CASHIER_READ: 'Xem ca và khoản nộp COD', COD_CASHIER_COUNT: 'Kiểm đếm COD', COD_CASHIER_CLOSE: 'Đóng ca COD', COD_CASHIER_ASSIGN: 'Phân công Cashier', DELIVERY_FAILURE_CONFIRM: 'Ghi nhận giao thất bại', DELIVERY_HANDBACK_CONFIRM: 'Courier xác nhận trả trạm', STATION_HANDBACK_READ: 'Xem kiện trả trạm', STATION_HANDBACK_CONFIRM: 'Xác nhận nhận lại kiện tại trạm', RETURN_HANDOVER_CONFIRM: 'Xác nhận hoàn cho người nhận được ủy quyền' } as const;
export type WorkforceSitePermission = keyof typeof workforceSitePermissions;
const courierOnly = new Set<WorkforceSitePermission>(['LINEHAUL_TRIP_READ', 'LINEHAUL_HANDOVER', 'LINEHAUL_TRANSPORT',
  'DELIVERY_LOAD_CONFIRM', 'DELIVERY_CONFIRM', 'LINEHAUL_INCIDENT_REPORT', 'DELIVERY_FAILURE_CONFIRM',
  'DELIVERY_HANDBACK_CONFIRM', 'PICKUP_TASK_READ', 'PICKUP_CONFIRM', 'COD_COLLECTION_READ', 'COD_COLLECTION_CONFIRM',
  'COD_REMITTANCE_READ', 'COD_REMITTANCE_SUBMIT']);
const exceptionCodes = new Set<WorkforceSitePermission>(['DELIVERY_FAILURE_CONFIRM', 'DELIVERY_HANDBACK_CONFIRM', 'STATION_HANDBACK_READ', 'STATION_HANDBACK_CONFIRM']);

export function workforcePermissionsForPurpose(purpose: WorkforcePurpose, exceptions = false, returnHandover = false,
  grantablePermissions?: readonly WorkforceSitePermission[]): [WorkforceSitePermission, string][] {
  if (purpose !== 'OPERATIONS' && purpose !== 'COURIER') return [];
  return (Object.entries(workforceSitePermissions) as [WorkforceSitePermission, string][]).filter(([code]) => {
    if (code === 'PICKUP_TEAM_READ' || code.startsWith('COD_CASHIER_') && code !== 'COD_CASHIER_ASSIGN') return false;
    if (code !== 'SITE_READ' && code !== 'DELIVERY_ASSIGNMENT_READ' && (purpose === 'COURIER') !== courierOnly.has(code)) return false;
    // The v2 server publishes its active feature set. An empty catalog grants nothing.
    if (grantablePermissions !== undefined) return grantablePermissions.includes(code);
    if (code.startsWith('PICKUP_') || code.startsWith('COD_')) return false;
    if (code === 'RETURN_HANDOVER_CONFIRM') return exceptions && returnHandover;
    return exceptions || !exceptionCodes.has(code);
  });
}

export function parseWorkforceSiteCatalog(value: unknown, target: string) {
  if (!value || typeof value !== 'object' || !Object.hasOwn(value, 'grantablePermissions')) {
    return { items: parseWorkforceSites(value, target), grantablePermissions: undefined };
  }
  const page = object(value, ['items', 'grantablePermissions']);
  const codes = page.grantablePermissions;
  if (!Array.isArray(codes) || codes.length > Object.keys(workforceSitePermissions).length ||
      new Set(codes).size !== codes.length || codes.some(code => typeof code !== 'string' || !Object.hasOwn(workforceSitePermissions, code))) return invalid();
  return { items: parseWorkforceSites({ items: page.items }, target), grantablePermissions: codes as WorkforceSitePermission[] };
}
export type WorkforceSiteGrant = { id: string; accountId: string; siteId: string; permission: WorkforceSitePermission; state: 'ACTIVE' | 'REVOKED'; effectiveFrom: string; effectiveTo: string; version: number };
export type WorkforceWrite = { kind: 'invite'; key: string; body: WorkforceInvitation } | { kind: 'resend' | 'cancel' | 'disable' | 'reactivate'; key: string; target: string; version: number; reason: string } | { kind: 'grant'; key: string; target: string; version: number; body: { siteId: string; permission: WorkforceSitePermission; effectiveFrom: string; effectiveTo: string; reason: string } } | { kind: 'revoke'; key: string; target: string; grantId: string; version: number; reason: string };
const invalid = (): never => { throw new Error('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> { if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !Object.hasOwn(value, key))) return invalid();return value as Record<string, unknown>; }
function text(value: unknown, max: number): string { if (typeof value !== 'string' || !value.trim() || value.length > max) return invalid();return value; }
function version(value: unknown): number { if (!Number.isSafeInteger(value) || Number(value) < 1) return invalid();return Number(value); }
export function parseWorkforceStaff(value: unknown, expected?: string): WorkforceStaff {
  const row = object(value, ['accountId', 'displayName', 'maskedEmail', 'purpose', 'accountStatus', 'version']);
  if (!identityUuid(row.accountId) || expected !== undefined && row.accountId !== expected || !Object.hasOwn(workforcePurposes, String(row.purpose)) || !['PENDING_ACTIVATION', 'ACTIVE', 'DISABLED'].includes(String(row.accountStatus))) return invalid();
  const maskedEmail = text(row.maskedEmail, 260);if (!maskedEmail.includes('•••@')) return invalid();
  return { accountId: row.accountId, displayName: text(row.displayName, 160), maskedEmail, purpose: row.purpose as WorkforcePurpose, accountStatus: row.accountStatus as WorkforceStaff['accountStatus'], version: version(row.version) };
}
export function parseWorkforcePage(value: unknown): WorkforcePage {
  const row = object(value, ['items', 'nextCursor']);if (!Array.isArray(row.items) || row.items.length > 50 || row.nextCursor !== null && !identityUuid(row.nextCursor)) return invalid();
  const items = row.items.map(value => parseWorkforceStaff(value));if (new Set(items.map(item => item.accountId)).size !== items.length || !items.length && row.nextCursor !== null) return invalid();return { items, nextCursor: row.nextCursor as string | null };
}
export function parseWorkforceReceipt(value: unknown, key: string, target?: string): WorkforceReceipt {
  const row = object(value, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (row.operationId !== key || !identityUuid(row.targetId) || target !== undefined && row.targetId !== target || !['INVITE', 'RESEND', 'CANCEL', 'DISABLE', 'REACTIVATE', 'GRANT_SITE', 'REVOKE_SITE'].includes(String(row.operation)) || row.outcome !== 'COMMITTED' || typeof row.replayed !== 'boolean') return invalid();
  return { operationId: key, targetId: row.targetId, operation: row.operation as WorkforceReceipt['operation'], committedVersion: version(row.committedVersion), outcome: 'COMMITTED', replayed: row.replayed };
}
export function parseWorkforceSites(value: unknown, target: string): WorkforceSiteGrant[] {
  const page = object(value, ['items']);if (!Array.isArray(page.items)) return invalid();
  const items = page.items.map<WorkforceSiteGrant>(value => {
    const row = object(value, ['id', 'accountId', 'siteId', 'permission', 'state', 'effectiveFrom', 'effectiveTo', 'version']);
    if (!identityUuid(row.id) || row.accountId !== target || !identityUuid(row.siteId) || typeof row.permission !== 'string' || !Object.hasOwn(workforceSitePermissions, row.permission) || (row.state !== 'ACTIVE' && row.state !== 'REVOKED')) return invalid();
    const effectiveFrom = text(row.effectiveFrom, 40), effectiveTo = text(row.effectiveTo, 40);if (!effectiveFrom.endsWith('Z') || !effectiveTo.endsWith('Z') || !Number.isFinite(Date.parse(effectiveFrom)) || !Number.isFinite(Date.parse(effectiveTo)) || Date.parse(effectiveTo) <= Date.parse(effectiveFrom)) return invalid();
    return { id: row.id, accountId: target, siteId: row.siteId, permission: row.permission as WorkforceSiteGrant['permission'], state: row.state, effectiveFrom, effectiveTo, version: version(row.version) };
  });if (new Set(items.map(item => item.id)).size !== items.length) return invalid();return items;
}
export function workforceProblem(code: string) { const messages: Record<string, string> = { ACCESS_DENIED: 'Bạn không còn quyền quản lý Staff trong phạm vi này.', IDENTITY_CONFLICT: 'Không thể tạo danh tính với email này. Kiểm tra lại với người phụ trách.', INVALID_ACCOUNT_STATE: 'Trạng thái hiện tại không cho phép thao tác. Chỉ mở lại tài khoản đã xác minh.', STATE_CONFLICT: 'Địa điểm hoặc quyền hiện tại không phù hợp. Tải lại chi tiết để kiểm tra.', VALIDATION_FAILED: 'Kiểm tra thông tin, bộ lọc và lý do (1–500 ký tự). Trang dữ liệu cũ cần tải lại từ đầu.', PRECONDITION_STALE: 'Dữ liệu đã thay đổi. Tải lại chi tiết và xem lại quyết định.', RESOURCE_NOT_FOUND: 'Không tìm thấy tài khoản hoặc quyền trong phạm vi hiện tại.', IDEMPOTENCY_CONFLICT: 'Mã yêu cầu đã gắn với nội dung khác. Không đổi nội dung khi thử lại.', RATE_LIMITED: 'Có quá nhiều yêu cầu. Chờ trước khi thử lại.', SESSION_INVALID: 'Phiên đã hết hạn hoặc bị thu hồi. Đăng nhập lại.', OUTCOME_UNKNOWN: 'Chưa xác định kết quả. Kiểm tra kết quả hoặc thử lại đúng yêu cầu đang giữ.', SERVICE_UNAVAILABLE: 'Chức năng Staff chưa khả dụng. Thử tải lại sau.', NETWORK_UNAVAILABLE: 'Chưa kết nối được máy chủ. Thử tải lại.', RESPONSE_INVALID: 'Phản hồi chưa hợp lệ. Không sử dụng dữ liệu này để thay đổi quyền.' };return messages[code] ?? 'Chưa thực hiện được yêu cầu. Hãy thử tải lại.'; }

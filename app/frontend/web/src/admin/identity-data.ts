/** Existing Identity HTTP projections only. No role label is a delegation. */
export type IdentityGrant = { role: string; scopeType: string; scopeId: string };
export type IdentityAccount = { id: string; username: string; displayName: string; email: string; status: 'PENDING_ACTIVATION' | 'ACTIVE' | 'DISABLED'; grants: IdentityGrant[]; version: number; emailVerified: boolean };
export type IdentityPage = { items: IdentityAccount[]; nextCursor: string | null };
export type IdentityRole = { code: string; description: string };
export type IdentityScope = { id: string; type: string; displayName: string };
export type IdentityProvisionInput = { username: string; displayName: string; email: string; grants: IdentityGrant[] };
export const identityUuid = (value: unknown): value is string => typeof value === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000';
const invalid = (): never => { throw new Error('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !Object.hasOwn(value, key))) return invalid();
  return value as Record<string, unknown>;
}
function text(value: unknown, max: number): string { if (typeof value !== 'string' || !value.trim() || [...value].length > max) return invalid(); return value; }
export function parseIdentityAccount(value: unknown, expectedId?: string, realm?: string): IdentityAccount {
  const row = object(value, ['id', 'username', 'displayName', 'email', 'status', 'grants', 'version', 'emailVerified']);
  if (!identityUuid(row.id) || expectedId !== undefined && row.id !== expectedId || !['PENDING_ACTIVATION', 'ACTIVE', 'DISABLED'].includes(String(row.status)) || !Number.isSafeInteger(row.version) || Number(row.version) < 1 || typeof row.emailVerified !== 'boolean' || row.status === 'ACTIVE' && !row.emailVerified || !Array.isArray(row.grants) || row.grants.length !== 1) return invalid();
  const grants = row.grants.map(value => {
    const grant = object(value, ['role', 'scopeType', 'scopeId']);
    if (grant.role !== 'IDENTITY_MANAGEMENT' || grant.scopeType !== 'IDENTITY' || !identityUuid(grant.scopeId) || realm !== undefined && grant.scopeId !== realm) return invalid();
    return { role: grant.role, scopeType: grant.scopeType, scopeId: grant.scopeId };
  });
  const email = text(row.email, 254); if (!/^[^\s@]+@[^\s@]+$/.test(email)) return invalid();
  return { id: row.id, username: text(row.username, 80), displayName: text(row.displayName, 160), email, status: row.status as IdentityAccount['status'], grants, version: Number(row.version), emailVerified: row.emailVerified };
}
export function parseIdentityPage(value: unknown, realm: string): IdentityPage {
  const page = object(value, ['items', 'nextCursor']);
  if (!identityUuid(realm) || !Array.isArray(page.items) || page.items.length > 25 || page.nextCursor !== null && (typeof page.nextCursor !== 'string' || !/^[A-Za-z0-9_-]{1,512}$/.test(page.nextCursor))) return invalid();
  const items = page.items.map(row => parseIdentityAccount(row, undefined, realm));
  if (new Set(items.map(row => row.id)).size !== items.length || items.length === 0 && page.nextCursor !== null) return invalid();
  return { items, nextCursor: page.nextCursor as string | null };
}
export function parseIdentityRoles(value: unknown): IdentityRole[] {
  const row = object(value, ['items']);
  if (!Array.isArray(row.items) || row.items.length !== 1) return invalid();
  return row.items.map(value => { const role = object(value, ['code', 'description']); if (role.code !== 'IDENTITY_MANAGEMENT') return invalid(); return { code: role.code, description: text(role.description, 1000) }; });
}
export function parseIdentityScopes(value: unknown): IdentityScope[] {
  const row = object(value, ['items']);
  if (!Array.isArray(row.items) || row.items.length !== 1) return invalid();
  return row.items.map(value => { const scope = object(value, ['id', 'type', 'displayName']); if (!identityUuid(scope.id) || scope.type !== 'IDENTITY') return invalid(); return { id: scope.id, type: scope.type, displayName: text(scope.displayName, 160) }; });
}
export function maskIdentityEmail(email: string) { const at = email.lastIndexOf('@'); return at > 0 ? email.slice(0, 1) + '•••' + email.slice(at) : 'Đã ẩn'; }
export const identityStatus: Record<IdentityAccount['status'], string> = { ACTIVE: 'Đang hoạt động', DISABLED: 'Đã khóa', PENDING_ACTIVATION: 'Chờ kích hoạt' };
export function identityProblem(code: string) {
  const messages: Record<string, string> = {
    ACCESS_DENIED: 'Bạn chưa có quyền quản lý Identity hiện hành. Dữ liệu đặc quyền đã được đóng.',
    SESSION_INVALID: 'Phiên đã hết hạn hoặc bị thu hồi. Vui lòng đăng nhập lại.',
    PRECONDITION_STALE: 'Tài khoản đã thay đổi. Tải lại chi tiết và xem lại quyết định trước khi gửi yêu cầu mới.',
    LAST_ADMIN_PROTECTED: 'Không thể khóa quản trị viên cuối cùng. Cần duy trì người quản trị hợp lệ.',
    SELF_MANAGEMENT_FORBIDDEN: 'Không thể tự thay đổi hoặc khóa chính tài khoản đang quản trị.',
    RESOURCE_NOT_FOUND: 'Không tìm thấy tài khoản trong phạm vi bạn được quản lý.',
    INVALID_ACCOUNT_STATE: 'Trạng thái tài khoản không cho phép thao tác này.',
    USERNAME_CONFLICT: 'Tên đăng nhập đã được sử dụng. Hãy chọn tên khác trước khi gửi yêu cầu mới.',
    IDEMPOTENCY_CONFLICT: 'Mã thao tác đã gắn với một yêu cầu khác. Không gửi lại với nội dung thay đổi.',
    VALIDATION_FAILED: 'Kiểm tra tài khoản, phiên bản và lý do (1–300 ký tự).',
    RATE_LIMITED: 'Có quá nhiều yêu cầu. Hãy chờ rồi thử lại.',
    OUTCOME_UNKNOWN: 'Chưa xác định kết quả. Giữ nguyên yêu cầu; chỉ thử lại đúng thao tác hoặc liên hệ người quản trị.',
  };
  return messages[code] ?? 'Chưa tải được dữ liệu xác thực từ máy chủ. Vui lòng thử lại.';
}

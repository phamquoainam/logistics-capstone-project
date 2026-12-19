import { AdminSessionError } from './session';
import { identityUuid } from './identity-data';
import { utc } from './security-events-data';
export const administrationTypes = ['IDENTITY_ACCOUNT_PROVISIONED', 'IDENTITY_INVITATION_RESENT', 'IDENTITY_ACCOUNT_DISABLED', 'IDENTITY_ACCOUNT_REACTIVATED'] as const;
export type AdministrationType = typeof administrationTypes[number];
export const administrationLabels: Record<AdministrationType, string> = { IDENTITY_ACCOUNT_PROVISIONED: 'Cấp tài khoản', IDENTITY_INVITATION_RESENT: 'Gửi lại lời mời', IDENTITY_ACCOUNT_DISABLED: 'Khóa tài khoản', IDENTITY_ACCOUNT_REACTIVATED: 'Mở lại tài khoản' };
export const deliveryLabels: Record<string, string> = { PENDING: 'Đang chờ gửi', LEASED: 'Đang xử lý lượt gửi', SENT: 'Nhà cung cấp đã nhận yêu cầu gửi', FAILED: 'Đã kết thúc gửi với lỗi', EXPIRED: 'Không còn đủ điều kiện gửi' };
export const outcomeLabels = {
  TRANSIENT_FAILURE: 'Lỗi tạm thời',
  PERMANENT_FAILURE: 'Lỗi gửi vĩnh viễn',
  ATTEMPTS_EXHAUSTED: 'Đã hết số lần thử',
  NOT_ELIGIBLE: 'Lời mời không còn đủ điều kiện gửi',
  SENT: 'Yêu cầu gửi đã được tiếp nhận',
};
export type InvitationDelivery = { createdAt: string; expiresAt: string; status: string; attempts: number; nextAttemptAt: string; lastOutcome: keyof typeof outcomeLabels | null; finishedAt: string | null };
export type DeliveryResult = { accountId: string; observedAt: string; coverage: 'LATEST_ORDINARY_IAM_INVITATION'; invitation: InvitationDelivery | null };
export type AdministrationQuery = { from: string; to: string; type?: AdministrationType };
export type AdministrationPage = { accountId: string; scope: 'CURRENT_ACTOR_TARGET_ACCOUNT'; items: { id: string; type: AdministrationType; occurredAt: string }[]; nextCursor: string | null };
const fail = (): never => { throw new AdminSessionError('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> { if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !Object.hasOwn(value, key))) return fail(); return value as Record<string, unknown>; }
const micro = (value: string) => BigInt(Date.parse(value)) * 1000n + BigInt(value.match(/\.(\d{6})Z$/)?.[1].slice(3) ?? '0');
export function parseIamDelivery(value: unknown, target: string): DeliveryResult {
  const result = object(value, ['accountId', 'observedAt', 'coverage', 'invitation']);
  if (!identityUuid(target) || result.accountId !== target || !utc(result.observedAt) || result.coverage !== 'LATEST_ORDINARY_IAM_INVITATION') return fail();
  if (result.invitation === null) return result as DeliveryResult;
  const row = object(result.invitation, ['createdAt', 'expiresAt', 'status', 'attempts', 'nextAttemptAt', 'lastOutcome', 'finishedAt']);
  if (!utc(row.createdAt) || !utc(row.expiresAt) || !utc(row.nextAttemptAt) || row.finishedAt !== null && !utc(row.finishedAt) || typeof row.status !== 'string' || !Object.hasOwn(deliveryLabels, row.status) || !Number.isSafeInteger(row.attempts) || Number(row.attempts) < 0 || Number(row.attempts) > 10) return fail();
  if (micro(row.expiresAt) - micro(row.createdAt) !== 86400000000n || micro(row.createdAt) > micro(result.observedAt) || micro(row.nextAttemptAt) < micro(row.createdAt) || micro(row.nextAttemptAt) > micro(row.expiresAt) || row.finishedAt !== null && (micro(row.finishedAt as string) < micro(row.createdAt) || micro(row.finishedAt as string) > micro(result.observedAt))) return fail();
  const active = ['PENDING', 'LEASED'].includes(row.status);
  const validOutcome = active ? row.lastOutcome === null || row.lastOutcome === 'TRANSIENT_FAILURE' : row.status === 'SENT' ? row.lastOutcome === 'SENT' : row.status === 'FAILED' ? row.lastOutcome === 'PERMANENT_FAILURE' || row.lastOutcome === 'ATTEMPTS_EXHAUSTED' : row.lastOutcome === 'NOT_ELIGIBLE';
  if (active !== (row.finishedAt === null) || !validOutcome || ['LEASED', 'SENT', 'FAILED'].includes(row.status) && Number(row.attempts) < 1) return fail();
  return result as DeliveryResult;
}
export function parseIamAdministration(value: unknown, target: string, query: AdministrationQuery): AdministrationPage {
  const result = object(value, ['accountId', 'scope', 'items', 'nextCursor']);
  if (!identityUuid(target) || result.accountId !== target || result.scope !== 'CURRENT_ACTOR_TARGET_ACCOUNT' || !utc(query.from) || !utc(query.to) || !Array.isArray(result.items) || result.items.length > 25 || result.nextCursor !== null && (typeof result.nextCursor !== 'string' || !/^[A-Za-z0-9_-]{1,512}$/.test(result.nextCursor))) return fail();
  const seen = new Set<string>(); let previous: { at: bigint; id: string } | undefined;
  const items = result.items.map(value => {
    const row = object(value, ['id', 'type', 'occurredAt']);
    if (!identityUuid(row.id) || seen.has(row.id) || !administrationTypes.includes(row.type as AdministrationType) || query.type && row.type !== query.type || !utc(row.occurredAt)) return fail();
    const at = micro(row.occurredAt); if (at < micro(query.from) || at >= micro(query.to) || previous && (at > previous.at || at === previous.at && row.id >= previous.id)) return fail(); previous = { at, id: row.id }; seen.add(row.id);
    return row as AdministrationPage['items'][number];
  });
  if (result.nextCursor !== null && items.length === 0) return fail();
  return { accountId: target, scope: 'CURRENT_ACTOR_TARGET_ACCOUNT', items, nextCursor: result.nextCursor as string | null };
}

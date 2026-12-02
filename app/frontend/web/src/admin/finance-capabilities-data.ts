import { identityUuid } from './identity-data';

export const financeScopeKinds = { ORGANIZATION: 'Tổ chức', FACILITY: 'Cơ sở Merchant', PERSONAL_OBLIGATION: 'Khoản cước cá nhân', BUSINESS_OBLIGATION: 'Khoản cước Business' } as const;
export type FinanceScopeKind = keyof typeof financeScopeKinds;
export type FinanceCapability = { id: string; scopeKind: FinanceScopeKind; scopeId: string; organizationId: string | null; permission: 'FINANCE_CHARGES_READ'; version: number; effectiveFrom: string; effectiveTo: string };
export type FinanceCapabilityPage = { accountId: string; targetVersion: number; items: FinanceCapability[] };
export type FinanceCapabilityReceipt = { operationId: string; targetId: string; capabilityId: string; operation: 'GRANT' | 'REVOKE'; committedVersion: number; capabilityVersion: number; outcome: 'COMMITTED'; replayed: boolean };
export type FinanceCapabilityWrite = { kind: 'grant'; key: string; target: string; version: number; body: { scopeKind: FinanceScopeKind; scopeId: string; organizationId: string | null; permission: 'FINANCE_CHARGES_READ'; effectiveFrom: string; effectiveTo: string; reason: string } } | { kind: 'revoke'; key: string; target: string; version: number; capabilityId: string; capabilityVersion: number; reason: string };
const invalid = (): never => { throw new Error('RESPONSE_INVALID'); };
function object(value: unknown, keys: string[]): Record<string, unknown> { if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !Object.hasOwn(value, key))) return invalid();return value as Record<string, unknown>; }
function version(value: unknown): number { if (!Number.isSafeInteger(value) || Number(value) < 1) return invalid();return Number(value); }
function timestamp(value: unknown): string { if (typeof value !== 'string' || value.length > 40 || !/(Z|[+-]\d{2}:\d{2})$/.test(value) || !Number.isFinite(Date.parse(value))) return invalid();return value; }
export function parseFinanceCapabilities(value: unknown, target: string): FinanceCapabilityPage {
  const page = object(value, ['accountId', 'targetVersion', 'items']);
  if (page.accountId !== target || !identityUuid(page.accountId) || !Array.isArray(page.items) || page.items.length > 128) return invalid();
  const items = page.items.map(value => {
    const row = object(value, ['id', 'scopeKind', 'scopeId', 'organizationId', 'permission', 'version', 'effectiveFrom', 'effectiveTo']);
    if (!identityUuid(row.id) || !identityUuid(row.scopeId) || !Object.hasOwn(financeScopeKinds, String(row.scopeKind)) || row.permission !== 'FINANCE_CHARGES_READ' || (row.scopeKind === 'FACILITY' ? !identityUuid(row.organizationId) : row.organizationId !== null)) return invalid();
    const effectiveFrom = timestamp(row.effectiveFrom), effectiveTo = timestamp(row.effectiveTo);
    if (Date.parse(effectiveTo) <= Date.parse(effectiveFrom) || Date.parse(effectiveTo) - Date.parse(effectiveFrom) > 86400000) return invalid();
    return { id: row.id, scopeKind: row.scopeKind as FinanceScopeKind, scopeId: row.scopeId, organizationId: row.organizationId as string | null, permission: 'FINANCE_CHARGES_READ' as const, version: version(row.version), effectiveFrom, effectiveTo };
  });
  if (new Set(items.map(item => item.id)).size !== items.length) return invalid();
  return { accountId: target, targetVersion: version(page.targetVersion), items };
}
export function parseFinanceCapabilityReceipt(value: unknown, command: FinanceCapabilityWrite): FinanceCapabilityReceipt {
  const row = object(value, ['operationId', 'targetId', 'capabilityId', 'operation', 'committedVersion', 'capabilityVersion', 'outcome', 'replayed']);
  if (row.operationId !== command.key || row.targetId !== command.target || !identityUuid(row.capabilityId) || command.kind === 'revoke' && row.capabilityId !== command.capabilityId || row.operation !== (command.kind === 'grant' ? 'GRANT' : 'REVOKE') || row.committedVersion !== command.version + 1 || row.capabilityVersion !== (command.kind === 'grant' ? 1 : command.capabilityVersion + 1) || row.outcome !== 'COMMITTED' || typeof row.replayed !== 'boolean') return invalid();
  return { operationId: command.key, targetId: command.target, capabilityId: row.capabilityId, operation: row.operation as FinanceCapabilityReceipt['operation'], committedVersion: version(row.committedVersion), capabilityVersion: version(row.capabilityVersion), outcome: 'COMMITTED', replayed: row.replayed };
}

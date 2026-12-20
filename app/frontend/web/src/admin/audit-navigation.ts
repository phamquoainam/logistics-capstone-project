import { date, daysBefore, todayVietnam } from './data';
import { governanceId, type Assignment } from './governance';
import type { AuditDomain } from './audit-data';
export type AuditLocation = { domain: AuditDomain; target: string; from: string; to: string; page: number };
/** UI locations only; current Backend assignment remains the authority for every read. */
export function parseAuditLocation(params: URLSearchParams, today = todayVietnam()): AuditLocation | null {
  const keys = ['domain', 'targetId', 'from', 'to', 'page'];
  if ([...params.keys()].some(key => !keys.includes(key)) || keys.some(key => params.getAll(key).length > 1)) return null;
  const domain = params.get('domain') ?? 'MERCHANT_APPLICATION', target = params.get('targetId') ?? '', from = params.get('from') ?? daysBefore(today, 29), to = params.get('to') ?? today, page = params.get('page') ?? '0';
  if (!['MERCHANT_APPLICATION', 'MERCHANT_ORGANIZATION'].includes(domain) || params.has('targetId') && !governanceId(target) || !date(from) || !date(to) || from > to || to > today || Date.parse(to) - Date.parse(from) >= 366 * 86400000 || !/^(0|[1-9][0-9]{0,4})$/.test(page) || Number(page) > 10000) return null;
  return { domain: domain as AuditDomain, target, from, to, page: Number(page) };
}
export function auditLocationParameters(query: AuditLocation) { return new URLSearchParams({ domain: query.domain, from: query.from, to: query.to, page: String(query.page), ...(query.target ? { targetId: query.target } : {}) }); }
export function auditTargetLink(domain: AuditDomain, target: string) {
  if (!governanceId(target)) throw new Error('INVALID_AUDIT_TARGET');
  return '/admin/audit?' + new URLSearchParams({ domain, targetId: target }).toString();
}
export function auditSourceLink(domain: AuditDomain, target: string) {
  if (!governanceId(target)) throw new Error('INVALID_AUDIT_TARGET');
  return domain === 'MERCHANT_APPLICATION' ? '/admin/merchants/applications?applicationId=' + target : '/admin/merchants/organizations?organizationId=' + target;
}
export function auditApiParameters(query: AuditLocation) {
  const end = new Date(query.to + 'T00:00:00+07:00');end.setUTCDate(end.getUTCDate() + 1);
  return new URLSearchParams({ domain: query.domain, from: new Date(query.from + 'T00:00:00+07:00').toISOString(), to: end.toISOString(), page: String(query.page), size: '20', ...(query.target ? { targetId: query.target } : {}) });
}

// The Audit projection does not disclose which policy owns a row.
// Link only when the exact organization grants read or every possible audit scope covers the source.
export function canLinkAuditSource(assignments: Assignment[], domain: AuditDomain, target: string, now: number) {
  const org = domain === 'MERCHANT_ORGANIZATION';
  const permission = org ? 'org.read' : 'application.read';
  const possible = assignments.filter(a => a.permissions.includes('audit.read')
    && (a.scopeType === 'POLICY' || org && a.organizationId === target));
  if (!possible.length || possible.some(a => Date.parse(a.expiresAt) <= now)) return false;
  if (org && assignments.some(a => a.scopeType === 'ORGANIZATION' && a.organizationId === target
    && a.permissions.includes('org.read') && Date.parse(a.expiresAt) > now)) return true;
  return possible.every(a => a.permissions.includes(permission));
}

import { test, expect } from '@playwright/test';
import { auditApiParameters, auditLocationParameters, auditSourceLink, auditTargetLink, parseAuditLocation } from '../src/admin/audit-navigation';
const id = '10000000-0000-4000-8000-000000000001', today = '2026-11-27';
test('audit locations preserve applied resource domain dates and page through canonical navigation', () => {
  const query = parseAuditLocation(new URLSearchParams({ domain: 'MERCHANT_ORGANIZATION', targetId: id, from: '2026-11-01', to: today, page: '2' }), today)!;
  expect(parseAuditLocation(auditLocationParameters(query), today)).toEqual(query);
  expect(auditSourceLink(query.domain, id)).toBe('/admin/merchants/organizations?organizationId=' + id);
  expect(auditSourceLink('MERCHANT_APPLICATION', id)).toBe('/admin/merchants/applications?applicationId=' + id);
  expect(auditTargetLink('MERCHANT_APPLICATION', id)).toContain('targetId=' + id);
});
test('ambiguous unsupported foreign actor and malformed audit locations never become default broad reads', () => {
  for (const query of ['domain=UNKNOWN', 'domain=MERCHANT_APPLICATION&domain=MERCHANT_ORGANIZATION', 'targetId=', 'targetId=00000000-0000-0000-0000-000000000000', 'targetId=https://elsewhere.invalid', 'actorId=' + id, 'page=-1', 'page=01', 'page=10001', 'size=1000', 'from=2026-02-30', 'to=2026-11-28', 'from=2026-11-28&to=2026-11-27']) expect(parseAuditLocation(new URLSearchParams(query), today)).toBeNull();
  expect(() => auditSourceLink('MERCHANT_APPLICATION', '//elsewhere')).toThrow('INVALID_AUDIT_TARGET');
});
test('audit API uses Vietnam half-open day bounds and existing fixed page size without adding actor scope', () => {
  const query = parseAuditLocation(new URLSearchParams({ from: today, to: today, targetId: id }), today)!;
  expect(Object.fromEntries(auditApiParameters(query))).toEqual({ domain: 'MERCHANT_APPLICATION', from: '2026-11-26T17:00:00.000Z', to: '2026-11-27T17:00:00.000Z', page: '0', size: '20', targetId: id });
});

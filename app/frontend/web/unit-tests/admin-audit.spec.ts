import { test, expect } from '@playwright/test';
import { parseGovernanceAudit } from '../src/admin/audit-data';
import { canOpenModule } from '../src/internal/navigation';
const id = '10000000-0000-4000-8000-000000000001';
const row = { id, actorId: id, operation: 'REJECT', targetType: 'APPLICATION', targetId: id, priorVersion: 6, newVersion: 7, revision: 1, policyVersion: '1', reasonCode: 'INDEPENDENT_REJECTION', occurredAt: '2026-11-24T01:00:00Z', requestId: id };
const query = { domain: 'MERCHANT_APPLICATION', from: '2026-11-24', to: '2026-11-24', target: '', page: 0 } as const;
const page = { items: [row], page: 0, size: 20, hasNext: false };
test('audit metadata rejects private fields, foreign domain/target, duplicates and invalid pagination', () => {
  expect(parseGovernanceAudit(page, { ...query, target: id })).toEqual(page);
  for (const value of [{ ...page, items: [{ ...row, protectedPayload: 'private' }] }, { ...page, items: [row, row] }, { ...page, hasNext: true }, { ...page, items: [{ ...row, operation: 'PAYMENT_COLLECTED' }] }]) expect(() => parseGovernanceAudit(value, query)).toThrow();
  expect(() => parseGovernanceAudit(page, { ...query, domain: 'MERCHANT_ORGANIZATION' })).toThrow();
  expect(() => parseGovernanceAudit(page, { ...query, target: '20000000-0000-4000-8000-000000000001' })).toThrow();
  const organization = { ...row, operation: 'SUSPEND', targetType: 'ORGANIZATION', revision: null };
  expect(parseGovernanceAudit({ ...page, items: [organization] }, { ...query, domain: 'MERCHANT_ORGANIZATION' }).items[0].operation).toBe('SUSPEND');
});
test('audit navigation needs explicit domain capability as well as entry, never a role-title or Merchant READ inference', () => {
  expect(canOpenModule('ADM-16', ['ADMIN_DASHBOARD_READ'], ['audit.read'])).toBe(true);
  expect(canOpenModule('ADM-16', ['ADMIN_DASHBOARD_READ', 'ADMIN_MERCHANT_READ'])).toBe(false);
  expect(canOpenModule('ADM-16', [], ['audit.read'])).toBe(false);
  expect(canOpenModule('ADM-02', ['ADMIN_DASHBOARD_READ'], ['audit.read'])).toBe(false);
});
test('audit pages use the applied Vietnam day including midnight and excluding the next midnight', () => {
  const parse = (occurredAt: string) => parseGovernanceAudit({ ...page, items: [{ ...row, occurredAt }] }, query);
  for (const at of ['2026-11-23T17:00:00Z', '2026-11-24T16:59:59.999999Z']) {
    expect(parse(at).items[0].occurredAt).toBe(at);
  }
  for (const at of ['2026-11-23T16:59:59.999999Z', '2026-11-24T17:00:00Z']) {
    expect(() => parse(at)).toThrow();
  }
});
test('audit refuses a coerced operation and invalid calendar dates on the entire page', () => {
  const march = { ...query, from: '2026-03-01', to: '2026-03-01' };
  const record = { ...row, occurredAt: '2026-03-01T00:00:00Z' };
  for (const change of [{ operation: [row.operation] }, { occurredAt: '2026-02-29T00:00:00Z' }, { occurredAt: '2026-02-28T24:00:00Z' }]) {
    const second = { ...record, id: '10000000-0000-4000-8000-000000000002', ...change };
    expect(() => parseGovernanceAudit({ ...page, items: [record, second] }, march)).toThrow('RESPONSE_INVALID');
  }
});

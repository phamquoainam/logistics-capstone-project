import { test, expect } from '@playwright/test';
import { parseNotificationPage } from '../src/admin/work-notifications-data';
const query = { from: '2026-11-20T00:00:00Z', to: '2026-11-27T00:00:00Z', page: 0 };
const item = { id: 'f0000000-0000-4000-8000-000000000001', kind: 'MERCHANT_REVIEW_ASSIGNED', applicationId: '10000000-0000-4000-8000-000000000001', revision: 1, assignmentVersion: 2, occurredAt: '2026-11-26T00:00:00.123456Z', targetPath: '/admin/merchants/applications?applicationId=10000000-0000-4000-8000-000000000001' };
const page = { scope: 'CURRENT_ASSIGNEE', observedAt: query.to, items: [item], page: 0, size: 20, hasNext: false, coverage: { merchantReviewAssignments: 'CURRENT_ASSIGNMENTS_ONLY', decisionAlerts: 'SOURCE_NOT_IMPLEMENTED', securityIncidents: 'SOURCE_NOT_IMPLEMENTED', serviceNetworkChanges: 'SOURCE_NOT_IMPLEMENTED', integrationAlerts: 'SOURCE_NOT_IMPLEMENTED', readTracking: 'SOURCE_NOT_IMPLEMENTED', historicalInbox: 'SOURCE_NOT_IMPLEMENTED' } };
test('D9 binds exact source event fields coverage and canonical source link', () => {
  expect(parseNotificationPage(page, query).items[0].id).toBe(item.id);
  for (const change of [{ scope: 'ALL' }, { unread: 1 }, { size: 50 }, { page: 1 }, { hasNext: true }, { coverage: { ...page.coverage, readTracking: 'AVAILABLE' } }]) expect(() => parseNotificationPage({ ...page, ...change }, query)).toThrow('RESPONSE_INVALID');
  for (const change of [{ kind: 'SECURITY' }, { recipientId: item.id }, { revision: 0 }, { assignmentVersion: 1.5 }, { targetPath: 'https://example.invalid' }, { occurredAt: query.to }, { occurredAt: '2026-02-30T00:00:00Z' }, { occurredAt: '2026-11-26T00:00:00.1234567Z' }]) expect(() => parseNotificationPage({ ...page, items: [{ ...item, ...change }] }, query)).toThrow('RESPONSE_INVALID');
});
test('D9 rejects duplicates wrong ordering and unsigned UUID tie inversions', () => {
  expect(() => parseNotificationPage({ ...page, items: [item, item] }, query)).toThrow('RESPONSE_INVALID');
  const low = { ...item, id: '10000000-0000-4000-8000-000000000002', applicationId: '10000000-0000-4000-8000-000000000002', targetPath: '/admin/merchants/applications?applicationId=10000000-0000-4000-8000-000000000002' };
  expect(parseNotificationPage({ ...page, items: [item, low] }, query).items).toHaveLength(2);
  expect(() => parseNotificationPage({ ...page, items: [low, item] }, query)).toThrow('RESPONSE_INVALID');
  expect(() => parseNotificationPage({ ...page, items: [item, { ...low, occurredAt: '2026-11-26T00:00:00.123457Z' }] }, query)).toThrow('RESPONSE_INVALID');
});
test('D9 validates current query and observed time without unread assumptions', () => {
  expect(parseNotificationPage({ ...page, items: [] }, query).hasNext).toBe(false);
  for (const change of [{ from: query.to }, { to: '2026-11-27T00:00:00+00:00' }, { page: 101 }, { from: '2026-10-01T00:00:00Z' }]) expect(() => parseNotificationPage(page, { ...query, ...change })).toThrow('RESPONSE_INVALID');
  expect(() => parseNotificationPage({ ...page, observedAt: '2026-11-26T23:59:59.999999Z' }, query)).toThrow('RESPONSE_INVALID');
});

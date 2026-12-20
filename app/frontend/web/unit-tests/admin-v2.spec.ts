import { test, expect } from '@playwright/test';
import { adminV2Query as query, adminV2Report as report, adminAccount, adminContext, adminReport, adminRows } from '../ui-unit-tests/support/admin-data';
import { parseContextV2, parseDashboardV2, parseApplicationsV2, parseShipmentPageV2 } from '../src/admin/v2-data';
import type { DashboardV2 } from '../src/admin/v2-data';
import { parseWorkPage } from '../src/admin/MerchantWork';

test('v2 canonical metadata and safe application drill-through reject changed scope, private fields and calendar drift', () => {
  const v = report();expect(parseDashboardV2(v, adminContext(), query)).toEqual(v);
  const metric = 'APPLICATIONS_APPROVED', metadata = v.metricMetadata.filter(m => m.metricKey === metric);
  const page = { schemaVersion: v.schemaVersion, items: [{ id: '30000000-0000-4000-8000-000000000001', state: 'APPROVED', submittedAt: '2026-11-01T00:00:00Z', updatedAt: v.generatedAt }], page: 0, size: 20, hasNext: false, snapshotId: v.snapshotId, resourceScopeVersion: v.resourceScopeVersion, metricMetadata: metadata };
  expect(parseApplicationsV2(page, v, metric, 0)).toEqual(page);
  const submitted = (submittedAt: string) => parseApplicationsV2({ ...page, items: [{ ...page.items[0], submittedAt }] }, v, metric, 0);
  for (const valid of ['2026-10-31T17:00:00Z', '2026-11-02T16:59:59.999999Z']) expect(submitted(valid).items[0].submittedAt).toBe(valid);
  for (const invalid of ['2026-10-31T16:59:59.999999Z', '2026-11-02T17:00:00Z', '2026-10-32T00:00:00Z']) {
    expect(() => submitted(invalid)).toThrow('RESPONSE_INVALID');
  }
  for (const item of [{ ...page, resourceScopeVersion: '2'.repeat(64) }, { ...page, items: [{ ...page.items[0], email: 'private@example.invalid' }] }, { ...page, items: [{ ...page.items[0], state: 'REJECTED' }] }]) expect(() => parseApplicationsV2(item, v, metric, 0)).toThrow();
  const wrong = structuredClone(v);wrong.sections.find(s => s.key === 'MERCHANT')!.series[0].to = '2026-11-03';expect(() => parseDashboardV2(wrong, adminContext(), query)).toThrow();
});
test('v2 duration denominators, missing min/max, unknown schema and absent scope fail closed', () => {
  for (const mutate of [(v: DashboardV2) => { v.metricMetadata.find(m => m.metricKey === 'APPLICATION_PROCESSING_AVG_MS')!.denominator = '0'; }, (v: DashboardV2) => { v.sections.find(s => s.key === 'MERCHANT')!.metrics.pop();v.metricMetadata.pop(); }, (v: DashboardV2) => { v.resourceScopeVersion = ''; }]) { const v = report();mutate(v);expect(() => parseDashboardV2(v, adminContext(), query)).toThrow(); }
  expect(() => parseContextV2({ ...adminContext(), schemaVersion: 'ADMIN_DASHBOARD_2', resourceScopeVersion: 'a'.repeat(64), resourceScopes: [] }, adminAccount)).not.toThrow();
});
test('work projection permits only canonical navigation and actions without arbitrary tasks or deadlines', () => {
  const app = '30000000-0000-4000-8000-000000000001';const item = { id: '40000000-0000-4000-8000-000000000001', kind: 'MERCHANT_DECISION', applicationId: app, revision: 1, assignmentVersion: 1, createdAt: '2026-11-01T00:00:00Z', dueAt: null, targetPath: '/admin/merchants/applications?applicationId=' + app, allowedActions: ['APPROVE', 'REJECT'] };const page = { items: [item], page: 0, size: 20, hasNext: false };
  expect(parseWorkPage(page, 0, '')).toEqual(page);
  for (const bad of [{ ...item, dueAt: '2026-12-01' }, { ...item, targetPath: '/admin/users' }, { ...item, allowedActions: ['PAY'] }, { ...item, protectedPayload: 'private' }]) expect(() => parseWorkPage({ ...page, items: [bad] }, 0, '')).toThrow();
});

test('drill-through reconciles shipment counts and pagination without treating fees or parcels as rows', () => {
  const v = report();
  const items = adminRows(adminReport(query), 'BOOKINGS').items;
  const read = (metric: string, rows: typeof items) => parseShipmentPageV2({
    schemaVersion: v.schemaVersion, items: rows, page: 0, size: 20, hasNext: false,
    snapshotId: v.snapshotId, resourceScopeVersion: v.resourceScopeVersion,
    metricMetadata: v.metricMetadata.filter(m => m.metricKey === metric)
  }, v, metric, 0);
  expect(() => read('BOOKINGS', items.slice(0, 1))).toThrow('RESPONSE_INVALID');
  for (const key of ['BOOKINGS', 'PARCELS', 'CONFIRMED_FEES', 'UNPAID_FEES']) {
    expect(read(key, items).items).toHaveLength(3);
  }
});
test('processing time drill-through contains only decision samples from the selected cohort', () => {
  const v = report();
  const metric = 'APPLICATION_PROCESSING_AVG_MS';
  const row = { id: '30000000-0000-4000-8000-000000000001', state: 'APPROVED', submittedAt: '2026-11-01T00:00:00Z', updatedAt: v.generatedAt };
  const read = (items: typeof row[]) => parseApplicationsV2({
    schemaVersion: v.schemaVersion, items, page: 0, size: 20, hasNext: false,
    snapshotId: v.snapshotId, resourceScopeVersion: v.resourceScopeVersion,
    metricMetadata: v.metricMetadata.filter(m => m.metricKey === metric)
  }, v, metric, 0);
  expect(read([row]).items).toEqual([row]);
  for (const state of ['SUBMITTED', 'UNDER_REVIEW', 'NEEDS_INFORMATION', 'WITHDRAWN']) {
    expect(() => read([{ ...row, state }])).toThrow('RESPONSE_INVALID');
  }
  expect(() => read([])).toThrow('RESPONSE_INVALID');
});

test('all processing metrics use the same decision sample and total duration', () => {
  for (const key of ['APPLICATION_PROCESSING_MIN_MS', 'APPLICATION_PROCESSING_MAX_MS', 'APPLICATION_PROCESSING_TOTAL_MS']) {
    const v = report();
    v.metricMetadata.find(m => m.metricKey === key)!.sampleCount = '2';
    expect(() => parseDashboardV2(v, adminContext(), query)).toThrow('RESPONSE_INVALID');
  }
  const v = report();
  const total = 'APPLICATION_PROCESSING_TOTAL_MS';
  v.metricMetadata.find(m => m.metricKey === total)!.numerator = '4000';
  v.sections.flatMap(s => s.metrics).find(m => m.key === total)!.value = '4000';
  expect(() => parseDashboardV2(v, adminContext(), query)).toThrow('RESPONSE_INVALID');
});

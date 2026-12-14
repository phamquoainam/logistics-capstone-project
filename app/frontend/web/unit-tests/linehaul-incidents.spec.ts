import { test, expect } from '@playwright/test';
import { parseIncidentReport, parseIncidentInbox } from '../src/customer/linehaul-incidents';
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const site = id(1), trip = id(2);
const report = (n = 3) => ({ schemaVersion: 'LINEHAUL_INCIDENT_REPORT_1', reportId: id(n), tripId: trip, tripVersionAtReport: 3, assignmentId: id(4), assignmentVersion: 2, reportSequence: n - 2, type: 'DELAY', reason: 'Synthetic explicit Driver declaration', declarationKind: 'DRIVER_REPORTED', reporterAccountId: id(5), reportedAt: '2026-12-08T00:00:00Z', evidence: { manifestId: id(6), manifestVersion: 2, sealId: id(7), lifecycleState: 'HANDOVER_CONFIRMED', handoverId: id(8), departureEventId: null, arrivalEventId: null }, handlingPolicyStatus: 'NOT_CONFIGURED' });
test('report projection rejects private or inferred evidence and keeps declared reasons distinct from verified facts', () => {
  const row = report();expect(parseIncidentReport(row, row.reportId).reason).toBe(row.reason);
  expect(parseIncidentReport({ ...row, reason: '🚚'.repeat(1000) }).reason).toHaveLength(2000);
  for (const bad of [{ ...row, contact: 'forbidden' }, { ...row, declarationKind: 'VERIFIED' }, { ...row, handlingPolicyStatus: 'ACKNOWLEDGED' }, { ...row, reason: ' padded ' }, { ...row, reason: 'a\u0085b' }, { ...row, reason: '🚚'.repeat(1001) }, { ...row, assignmentVersion: 4 }, { ...row, evidence: { ...row.evidence, latitude: 10 } }, { ...row, evidence: { ...row.evidence, lifecycleState: 'IN_TRANSIT' } }, { ...row, evidence: { ...row.evidence, arrivalEventId: id(9) } }, { ...row, evidence: { ...row.evidence, handoverId: null } }]) expect(() => parseIncidentReport(bad)).toThrow();
  expect(() => parseIncidentReport(row, id(20))).toThrow();
  const arrival = { ...row, evidence: { ...row.evidence, lifecycleState: 'ARRIVED', departureEventId: id(9), arrivalEventId: id(10) } };
  expect(parseIncidentReport(arrival).evidence.arrivalEventId).toBe(id(10));
});
test('inbox binds exact site trip cursor ordering and bounded counts without treating unavailable payloads as empty', () => {
  const a = report(), b = report(9), page = { schemaVersion: 'LINEHAUL_INCIDENT_INBOX_1', siteId: site, items: [a], total: 2, nextAfter: a.reportId };
  expect(parseIncidentInbox(page, site, 1, undefined, trip).nextAfter).toBe(a.reportId);
  expect(parseIncidentInbox({ ...page, items: [b], nextAfter: null }, site, 1, a.reportId, trip).items[0].reportId).toBe(b.reportId);
  expect(parseIncidentInbox({ ...page, items: [], total: 0, nextAfter: null }, site, 25).total).toBe(0);
  for (const bad of [undefined, { code: 'TRANSFER_UNAVAILABLE' }, { ...page, siteId: id(20) }, { ...page, sourceAvailable: false }, { ...page, total: 0 }, { ...page, nextAfter: id(20) }, { ...page, items: [a, a], nextAfter: null }, { ...page, items: [b, a], nextAfter: null }, { ...page, items: [], nextAfter: a.reportId }]) expect(() => parseIncidentInbox(bad, site, 25)).toThrow();
  expect(() => parseIncidentInbox(page, site, 1, a.reportId)).toThrow();expect(() => parseIncidentInbox(page, site, 1, undefined, id(20))).toThrow();expect(() => parseIncidentInbox({ ...page, items: [a, b] }, site, 1)).toThrow();
});

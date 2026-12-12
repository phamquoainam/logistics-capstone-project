import { test, expect } from '@playwright/test';
import { parseHandlingReport, parseIncidentCase, parseCaseInbox, parseCaseDetail, parseCaseHistory, parseCaseResult, validCaseCommand } from '../src/customer/linehaul-incident-handling';
import { incidentId as id, site, otherSite, actor, reportId, caseId, key, created, later, report, incidentCase, acknowledged, event, ackEvent, result, inbox, detail, history } from './fixtures/linehaul-incident-handling';

test('v2 report preserves immutable original policy and explicitly projects legacy absence', () => {
  expect(parseHandlingReport(report(), reportId).handlingAtReport?.caseId).toBe(caseId);
  expect(parseHandlingReport({ ...report(), handlingPolicyStatus: 'NOT_CONFIGURED', handlingAtReport: null }, reportId).handlingAtReport).toBeNull();
  for (const bad of [undefined, { code: 'TRANSFER_UNAVAILABLE' }, { ...report(), schemaVersion: 'LINEHAUL_INCIDENT_REPORT_1' }, { ...report(), internalNote: 'forbidden' }, { ...report(), handlingAtReport: null }, { ...report(), handlingPolicyStatus: 'NOT_CONFIGURED' }, { ...report(), handlingAtReport: { ...report().handlingAtReport, policyVersion: 0 } }, { ...report(), handlingAtReport: { ...report().handlingAtReport, ackDueAt: later } }, { ...report(), handlingAtReport: { ...report().handlingAtReport, policyProfile: 'DEFAULT' } }]) expect(() => parseHandlingReport(bad, reportId)).toThrow();
  expect(() => parseHandlingReport(report(), id(100))).toThrow();
});
test('case lifecycle keeps first acknowledgment and deadlines distinct from receiving queue acknowledgment', () => {
  expect(parseIncidentCase(incidentCase()).state).toBe('NEW');expect(parseIncidentCase(acknowledged()).state).toBe('ACKNOWLEDGED');
  expect(parseIncidentCase({ ...acknowledged(), state: 'ESCALATED', version: 3, queueSiteId: otherSite, queueAcknowledgedAt: null }).firstAcknowledgedAt).toBe(later);
  expect(parseIncidentCase({ ...acknowledged(), state: 'RESOLVED', version: 3 }).state).toBe('RESOLVED');
  for (const bad of [{ ...incidentCase(), version: 0 }, { ...incidentCase(), version: 9007199254740992 }, { ...incidentCase(), state: 'PUSH_DELIVERED' }, { ...incidentCase(), firstAcknowledgedAt: later }, { ...acknowledged(), firstAcknowledgedAt: null }, { ...acknowledged(), queueAcknowledgedAt: created }, { ...acknowledged(), state: 'ESCALATED' }, { ...incidentCase(), policyProfile: 'CUR06_COMPONENT_V1' }, { ...incidentCase(), resolutionDueAt: 'not-an-instant' }]) expect(() => parseIncidentCase(bad)).toThrow();
});
test('queue paging and overdue flags bind checked site time and exact bounded source', () => {
  expect(parseCaseInbox(inbox(), site, 25).total).toBe(1);expect(parseCaseInbox({ ...inbox(), items: [], total: 0 }, site, 25).items).toEqual([]);
  for (const bad of [undefined, { code: 'TRANSFER_UNAVAILABLE' }, { ...inbox(), siteId: otherSite }, { ...inbox(), observedAt: 'invalid' }, { ...inbox(), total: 0 }, { ...inbox(), nextAfter: id(100) }, { ...inbox(), items: [...inbox().items, ...inbox().items] }, { ...inbox(), items: [{ case: incidentCase(), ackOverdue: true, resolutionOverdue: false }] }]) expect(() => parseCaseInbox(bad, site, 25)).toThrow();
  expect(() => parseCaseInbox(inbox(), site, 25, caseId)).toThrow();
});
test('current allowed actions do not grant write or escalation to another queue or an incompatible state', () => {
  expect(parseCaseDetail(detail(), site, reportId).allowedActions).toEqual(['ACKNOWLEDGE', 'ESCALATE']);expect(parseCaseDetail({ ...detail(), allowedActions: [] }, otherSite, reportId).allowedActions).toEqual([]);
  for (const bad of [{ ...detail(), allowedActions: ['RESOLVE'] }, { ...detail(), allowedActions: ['ACKNOWLEDGE', 'ACKNOWLEDGE'] }, { ...detail(), allowedActions: ['REROUTE'] }, { ...detail(), ackOverdue: true }, { ...detail(), case: { ...incidentCase(), queueSiteId: otherSite } }]) expect(() => parseCaseDetail(bad, site, reportId)).toThrow();
});
test('original result and immutable event history bind actor site original key and intent independently of later state', () => {
  const command = { reportId, expectedVersion: 1, action: 'ACKNOWLEDGE' as const, reason: ackEvent().reason };
  expect(parseCaseResult(result(), key, actor, site, command).case.version).toBe(2);
  expect(parseCaseResult({ ...result(), receipt: { ...result().receipt, replayed: true } }, key, actor, site, command).receipt.replayed).toBe(true);
  for (const bad of [{ ...result(), case: { ...acknowledged(), version: 3 } }, { ...result(), receipt: { ...result().receipt, committedVersion: 1 } }, { ...result(), event: { ...ackEvent(), actorId: id(100) } }, { ...result(), privateToken: 'forbidden' }]) expect(() => parseCaseResult(bad, key, actor, site, command)).toThrow();
  expect(() => parseCaseResult(result(), id(100), actor, site, command)).toThrow();expect(() => parseCaseResult(result(), key, actor, otherSite, command)).toThrow();expect(() => parseCaseResult(result(), key, actor, site, { ...command, reason: 'Changed intent' })).toThrow();
  expect(parseCaseHistory({ ...history(), items: [event(), ackEvent()], total: 2 }, reportId).items).toHaveLength(2);
  expect(parseCaseHistory({ ...history(), items: [ackEvent()], total: 2 }, reportId, 1).items[0].version).toBe(2);
  for (const bad of [{ ...history(), items: [ackEvent()] }, { ...history(), nextAfterVersion: 3 }, { ...history(), items: [{ ...event(), actorId: null }] }]) expect(() => parseCaseHistory(bad, reportId)).toThrow();
});
test('handling intent keeps explicit Unicode reason and rejects unsafe versions or unapproved actions', () => {
  const command = { reportId, expectedVersion: 1, action: 'ACKNOWLEDGE' as const, reason: '🚚'.repeat(1000) };expect(validCaseCommand(command)).toBe(true);
  for (const r of ['', ' padded ', 'a\u0000b', '🚚'.repeat(1001)]) expect(validCaseCommand({ ...command, reason: r })).toBe(false);
  expect(validCaseCommand({ ...command, expectedVersion: Number.MAX_SAFE_INTEGER })).toBe(false);
});

test('the queue and detail preserve the server sub-millisecond overdue decision at both cutoffs', () => {
  for (const [observedAt, ackOverdue, resolutionOverdue] of [
    ['2026-12-09T00:15:00.000000Z', false, false],
    ['2026-12-09T00:15:00.000001Z', true, false],
    ['2026-12-09T02:00:00Z', true, false],
    ['2026-12-09T02:00:00.000001Z', true, true],
  ] as const) {
    const row = { case: incidentCase(), ackOverdue, resolutionOverdue };
    expect(parseCaseInbox({ ...inbox(), observedAt, items: [row] }, site, 25).items[0]).toEqual(row);
    expect(parseCaseDetail({ ...detail(), ...row, observedAt }, site, reportId).observedAt).toBe(observedAt);
    expect(() => parseCaseDetail({ ...detail(), ...row, observedAt, ackOverdue: !ackOverdue }, site, reportId)).toThrow('RESPONSE_INVALID');
    expect(() => parseCaseDetail({ ...detail(), ...row, observedAt, resolutionOverdue: !resolutionOverdue }, site, reportId)).toThrow('RESPONSE_INVALID');
  }
});

test('incident deadlines preserve fractional seconds and reject invalid calendar dates', () => {
  const snapshot = { ...incidentCase(), createdAt: '2028-02-29T00:00:00.123456Z', updatedAt: '2028-02-29T00:00:00.123456Z',
    ackDueAt: '2028-02-29T00:15:00.123456Z', resolutionDueAt: '2028-02-29T02:00:00.123456Z' };
  expect(parseIncidentCase(snapshot)).toEqual(snapshot);
  for (const invalid of [
    { ...snapshot, ackDueAt: '2028-02-29T00:15:00.123457Z' },
    { ...snapshot, resolutionDueAt: '2028-02-29T02:00:00.123455Z' },
    { ...snapshot, updatedAt: '2028-02-29T00:00:00.123455Z' },
    { ...incidentCase(), updatedAt: '2027-02-29T00:00:00Z' },
  ]) expect(() => parseIncidentCase(invalid)).toThrow('RESPONSE_INVALID');
});

test('component deadlines cross UTC midnight without changing the original instant or policy', () => {
  const createdAt = '2028-02-29T23:59:59.999999999Z';
  const snapshot = { ...incidentCase(), policyProfile: 'CUR06_COMPONENT_V1', createdAt, updatedAt: createdAt,
    ackDueAt: '2028-03-01T00:00:01.999999999Z', resolutionDueAt: '2028-03-01T00:00:04.999999999Z' };
  expect(parseIncidentCase(snapshot)).toEqual(snapshot);
  expect(() => parseIncidentCase({ ...snapshot, policyProfile: ['CUR06_COMPONENT_V1'] })).toThrow('RESPONSE_INVALID');
  expect(() => parseIncidentCase({ ...snapshot, ackDueAt: '2028-03-01T00:00:01.999999998Z' })).toThrow('RESPONSE_INVALID');
  expect(() => parseIncidentCase({ ...snapshot, ackDueAt: '2028-03-01T00:00:01.9999999990Z' })).toThrow('RESPONSE_INVALID');
});

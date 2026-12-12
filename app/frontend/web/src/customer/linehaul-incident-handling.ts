import { CustomerApiError } from './client';
import { parseIncidentReport } from './linehaul-incidents';
import type { IncidentReport } from './linehaul-incidents';
import { tripUuid } from './linehaul-planning';

export type CaseState = 'NEW' | 'ACKNOWLEDGED' | 'ESCALATED' | 'RESOLVED';
export type CaseAction = 'ACKNOWLEDGE' | 'ESCALATE' | 'RESOLVE';
export type PolicyProfile = 'CUR06_LOCAL_V1' | 'CUR06_COMPONENT_V1';
export type AtReport = { caseId: string; policyVersion: number; policyProfile: PolicyProfile; ackDueAt: string; resolutionDueAt: string; initialQueueSiteId: string };
export type HandlingReport = Omit<IncidentReport, 'schemaVersion' | 'handlingPolicyStatus'> & { schemaVersion: 'LINEHAUL_INCIDENT_REPORT_2'; handlingPolicyStatus: 'CONFIGURED' | 'NOT_CONFIGURED'; handlingAtReport: AtReport | null };
export type IncidentCase = { schemaVersion: 'LINEHAUL_INCIDENT_CASE_2'; caseId: string; reportId: string; policyVersion: number; policyProfile: PolicyProfile; ackDueAt: string; resolutionDueAt: string; queueSiteId: string; state: CaseState; version: number; firstAcknowledgedAt: string | null; queueAcknowledgedAt: string | null; createdAt: string; updatedAt: string };
export type CaseDetail = { schemaVersion: 'LINEHAUL_INCIDENT_CASE_DETAIL_2'; case: IncidentCase; observedAt: string; ackOverdue: boolean; resolutionOverdue: boolean; allowedActions: CaseAction[] };
export type CaseInbox = { schemaVersion: 'LINEHAUL_INCIDENT_CASE_INBOX_2'; siteId: string; items: { case: IncidentCase; ackOverdue: boolean; resolutionOverdue: boolean }[]; total: number; nextAfter: string | null; observedAt: string };
export type CaseEvent = { schemaVersion: 'LINEHAUL_INCIDENT_CASE_EVENT_2'; eventId: string; caseId: string; version: number; action: CaseAction | 'REPORTED'; fromState: CaseState | null; fromSiteId: string | null; reason: string; actorId: string; siteId: string; occurredAt: string; case: IncidentCase };
export type CaseHistory = { schemaVersion: 'LINEHAUL_INCIDENT_CASE_HISTORY_2'; caseId: string; reportId: string; items: CaseEvent[]; total: number; nextAfterVersion: number | null };
export type CaseCommand = { reportId: string; expectedVersion: number; action: CaseAction; reason: string };
export type CaseResult = { schemaVersion: 'LINEHAUL_INCIDENT_CASE_RESULT_2'; case: IncidentCase; event: CaseEvent; receipt: { operationId: string; targetId: string; operation: 'LINEHAUL_INCIDENT_HANDLE'; committedVersion: number; outcome: 'COMMITTED'; replayed: boolean } };
export const caseStateLabel: Record<CaseState, string> = { NEW: 'Chờ tiếp nhận', ACKNOWLEDGED: 'Đã tiếp nhận', ESCALATED: 'Chờ đầu nhận tiếp nhận', RESOLVED: 'Đã kết thúc xử lý' };
export const caseActionLabel: Record<CaseAction, string> = { ACKNOWLEDGE: 'Tiếp nhận xử lý', ESCALATE: 'Chuyển đầu kia của chuyến', RESOLVE: 'Kết thúc xử lý báo cáo' };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const object = (value: unknown, fields: readonly string[]): Record<string, unknown> => {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== fields.length || fields.some(k => !Object.hasOwn(value, k))) return invalid();
  return value as Record<string, unknown>;
};
const positive = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v > 0;
const count = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v >= 0;
function stamp(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(value)) return false;
  const millis = Date.parse(value);
  return Number.isFinite(millis) && new Date(millis).toISOString().slice(0, 19) === value.slice(0, 19);
}

// Java Instant and PostgreSQL retain fractions below a millisecond. Only use
// Date for whole UTC seconds so the server's strict deadline comparison survives.
const nanosPerSecond = 1_000_000_000n;
function instantNanos(stamped: string): bigint {
  const seconds = Date.parse(stamped.slice(0, 19) + 'Z') / 1000;
  const fraction = stamped.slice(20, -1).padEnd(9, '0');
  return BigInt(seconds) * nanosPerSecond + BigInt(fraction);
}
const reason = (v: unknown): v is string => typeof v === 'string' && !!v && v.trim() === v && [...v].length <= 1000 && !/[\u0000-\u001f\u007f-\u009f]/.test(v);
const state = (v: unknown): v is CaseState => typeof v === 'string' && Object.hasOwn(caseStateLabel, v);
const action = (v: unknown): v is CaseAction => typeof v === 'string' && Object.hasOwn(caseActionLabel, v);
function deadlines(profile: unknown, created: unknown, ack: unknown, resolution: unknown): boolean {
  if (!stamp(created) || !stamp(ack) || !stamp(resolution) || (profile !== 'CUR06_LOCAL_V1' && profile !== 'CUR06_COMPONENT_V1')) return false;
  const start = instantNanos(created);
  return instantNanos(ack) - start === (profile === 'CUR06_LOCAL_V1' ? 900n : 2n) * nanosPerSecond
    && instantNanos(resolution) - start === (profile === 'CUR06_LOCAL_V1' ? 7200n : 5n) * nanosPerSecond;
}
const caseFields = ['schemaVersion', 'caseId', 'reportId', 'policyVersion', 'policyProfile', 'ackDueAt', 'resolutionDueAt', 'queueSiteId', 'state', 'version', 'firstAcknowledgedAt', 'queueAcknowledgedAt', 'createdAt', 'updatedAt'] as const;
export function parseIncidentCase(value: unknown): IncidentCase {
  const c = object(value, caseFields);
  if (c.schemaVersion !== 'LINEHAUL_INCIDENT_CASE_2' || !tripUuid(c.caseId) || !tripUuid(c.reportId) || !tripUuid(c.queueSiteId) || !positive(c.version) || !positive(c.policyVersion) || !state(c.state)
    || !stamp(c.createdAt) || !stamp(c.updatedAt) || instantNanos(c.updatedAt) < instantNanos(c.createdAt) || !deadlines(c.policyProfile, c.createdAt, c.ackDueAt, c.resolutionDueAt)) return invalid();
  for (const t of [c.firstAcknowledgedAt, c.queueAcknowledgedAt]) if (t !== null && (!stamp(t) || instantNanos(t) < instantNanos(c.createdAt) || instantNanos(t) > instantNanos(c.updatedAt))) return invalid();
  if (c.state === 'NEW' && (c.firstAcknowledgedAt !== null || c.queueAcknowledgedAt !== null) || c.state === 'ESCALATED' && c.queueAcknowledgedAt !== null
    || ['ACKNOWLEDGED', 'RESOLVED'].includes(c.state) && (c.firstAcknowledgedAt === null || c.queueAcknowledgedAt === null)
    || c.queueAcknowledgedAt !== null && (c.firstAcknowledgedAt === null || instantNanos(String(c.queueAcknowledgedAt)) < instantNanos(String(c.firstAcknowledgedAt)))) return invalid();
  return { ...c } as IncidentCase;
}
export function parseHandlingReport(value: unknown, id: string): HandlingReport {
  const r = object(value, ['schemaVersion', 'reportId', 'tripId', 'tripVersionAtReport', 'assignmentId', 'assignmentVersion', 'reportSequence', 'type', 'reason', 'declarationKind', 'reporterAccountId', 'reportedAt', 'evidence', 'handlingPolicyStatus', 'handlingAtReport']);
  if (r.schemaVersion !== 'LINEHAUL_INCIDENT_REPORT_2' || !['CONFIGURED', 'NOT_CONFIGURED'].includes(String(r.handlingPolicyStatus))) return invalid();
  const { handlingAtReport, ...legacy } = r;
  const base = parseIncidentReport({ ...legacy, schemaVersion: 'LINEHAUL_INCIDENT_REPORT_1', handlingPolicyStatus: 'NOT_CONFIGURED' }, id);
  if (r.handlingPolicyStatus === 'NOT_CONFIGURED') { if (handlingAtReport !== null) return invalid(); }
  else {
    const h = object(handlingAtReport, ['caseId', 'policyVersion', 'policyProfile', 'ackDueAt', 'resolutionDueAt', 'initialQueueSiteId']);
    if (!tripUuid(h.caseId) || !tripUuid(h.initialQueueSiteId) || !positive(h.policyVersion) || !deadlines(h.policyProfile, r.reportedAt, h.ackDueAt, h.resolutionDueAt)) return invalid();
  }
  return { ...base, schemaVersion: 'LINEHAUL_INCIDENT_REPORT_2', handlingPolicyStatus: r.handlingPolicyStatus, handlingAtReport } as HandlingReport;
}
function overdue(c: IncidentCase, observed: unknown, ack: unknown, resolution: unknown) {
  if (!stamp(observed)) return invalid();
  const now = instantNanos(observed);
  const ackLate = c.firstAcknowledgedAt === null && instantNanos(c.ackDueAt) < now;
  const resolutionLate = c.state !== 'RESOLVED' && instantNanos(c.resolutionDueAt) < now;
  if (ack !== ackLate || resolution !== resolutionLate) return invalid();
}
export function parseCaseInbox(value: unknown, site: string, limit: number, after?: string): CaseInbox {
  const r = object(value, ['schemaVersion', 'siteId', 'items', 'total', 'nextAfter', 'observedAt']);
  if (r.schemaVersion !== 'LINEHAUL_INCIDENT_CASE_INBOX_2' || r.siteId !== site || !Array.isArray(r.items) || r.items.length > limit || !count(r.total) || r.total < r.items.length || r.nextAfter !== null && !tripUuid(r.nextAfter)) return invalid();
  let previous = after;
  const items = r.items.map(v => { const row = object(v, ['case', 'ackOverdue', 'resolutionOverdue']); const c = parseIncidentCase(row.case); overdue(c, r.observedAt, row.ackOverdue, row.resolutionOverdue); if (c.queueSiteId !== site || previous !== undefined && c.caseId <= previous) return invalid(); previous = c.caseId; return { case: c, ackOverdue: row.ackOverdue as boolean, resolutionOverdue: row.resolutionOverdue as boolean }; });
  if (!stamp(r.observedAt) || r.nextAfter !== null && (!items.length || r.nextAfter !== items.at(-1)!.case.caseId)) return invalid();
  return { ...r, items } as CaseInbox;
}
export function parseCaseDetail(value: unknown, site: string, report: string): CaseDetail {
  const r = object(value, ['schemaVersion', 'case', 'observedAt', 'ackOverdue', 'resolutionOverdue', 'allowedActions']); const c = parseIncidentCase(r.case);
  overdue(c, r.observedAt, r.ackOverdue, r.resolutionOverdue);
  if (r.schemaVersion !== 'LINEHAUL_INCIDENT_CASE_DETAIL_2' || c.reportId !== report || !Array.isArray(r.allowedActions) || r.allowedActions.length > 2 || new Set(r.allowedActions).size !== r.allowedActions.length) return invalid();
  for (const a of r.allowedActions) if (!action(a) || c.queueSiteId !== site || a === 'ACKNOWLEDGE' && !['NEW', 'ESCALATED'].includes(c.state) || a === 'ESCALATE' && !['NEW', 'ACKNOWLEDGED'].includes(c.state) || a === 'RESOLVE' && c.state !== 'ACKNOWLEDGED') return invalid();
  return { ...r, case: c } as CaseDetail;
}
function event(value: unknown): CaseEvent {
  const e = object(value, ['schemaVersion', 'eventId', 'caseId', 'version', 'action', 'fromState', 'fromSiteId', 'reason', 'actorId', 'siteId', 'occurredAt', 'case']); const c = parseIncidentCase(e.case);
  if (e.schemaVersion !== 'LINEHAUL_INCIDENT_CASE_EVENT_2' || !tripUuid(e.eventId) || e.caseId !== c.caseId || e.version !== c.version || !reason(e.reason) || !tripUuid(e.actorId) || !tripUuid(e.siteId) || e.occurredAt !== c.updatedAt
    || (e.action === 'REPORTED' ? e.version !== 1 || e.fromState !== null || e.fromSiteId !== null || c.state !== 'NEW' : !action(e.action) || !state(e.fromState) || !tripUuid(e.fromSiteId) || c.version < 2)) return invalid();
  return { ...e, case: c } as CaseEvent;
}
export function parseCaseHistory(value: unknown, report: string, after?: number, limit = 25): CaseHistory {
  const r = object(value, ['schemaVersion', 'caseId', 'reportId', 'items', 'total', 'nextAfterVersion']);
  if (r.schemaVersion !== 'LINEHAUL_INCIDENT_CASE_HISTORY_2' || !tripUuid(r.caseId) || r.reportId !== report || !Array.isArray(r.items) || r.items.length > limit || !positive(r.total) || r.total < r.items.length) return invalid();
  let previous = after ?? 0; const items = r.items.map(v => { const e = event(v); if (e.caseId !== r.caseId || e.case.reportId !== report || e.version !== previous + 1) return invalid(); previous = e.version; return e; });
  if (r.nextAfterVersion !== null && (!items.length || r.nextAfterVersion !== previous)) return invalid();
  return { ...r, items } as CaseHistory;
}
export function validCaseCommand(c: CaseCommand): boolean { return tripUuid(c.reportId) && positive(c.expectedVersion) && c.expectedVersion < Number.MAX_SAFE_INTEGER && action(c.action) && reason(c.reason); }
export function parseCaseResult(value: unknown, key: string, actor: string, site: string, expected?: CaseCommand): CaseResult {
  const r = object(value, ['schemaVersion', 'case', 'event', 'receipt']); const c = parseIncidentCase(r.case), e = event(r.event), receipt = object(r.receipt, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (r.schemaVersion !== 'LINEHAUL_INCIDENT_CASE_RESULT_2' || caseFields.some(k => c[k] !== e.case[k]) || e.action === 'REPORTED' || e.actorId !== actor || e.siteId !== site || receipt.operationId !== key || receipt.targetId !== c.caseId || receipt.operation !== 'LINEHAUL_INCIDENT_HANDLE' || receipt.committedVersion !== c.version || receipt.outcome !== 'COMMITTED' || typeof receipt.replayed !== 'boolean'
    || expected && (c.reportId !== expected.reportId || c.version !== expected.expectedVersion + 1 || e.action !== expected.action || e.reason !== expected.reason)) return invalid();
  return { ...r, case: c, event: e, receipt } as CaseResult;
}

import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { completionInstant } from '../delivery/courierDeliveryCompletion';
import {
  incidentVersion, parseCourierIncidentHistory, parseCourierIncidentReport, parseCourierIncidentResult,
  type CourierIncidentBinding, type CourierIncidentHistory, type CourierIncidentInput,
  type CourierIncidentReport, type CourierIncidentResult,
} from './courierLinehaulIncidents';

export const INCIDENT_HANDLING_VIEW = 'INCIDENT_HANDLING_2' as const;
export interface CourierIncidentHandlingAtReport {
  caseId: string;
  policyVersion: number;
  policyProfile: 'CUR06_LOCAL_V1' | 'CUR06_COMPONENT_V1';
  ackDueAt: string;
  resolutionDueAt: string;
  initialQueueSiteId: string;
}
export type CourierIncidentReport2 = Omit<CourierIncidentReport, 'schemaVersion' | 'handlingPolicyStatus'> & {
  schemaVersion: 'LINEHAUL_INCIDENT_REPORT_2';
} & ({ handlingPolicyStatus: 'CONFIGURED'; handlingAtReport: CourierIncidentHandlingAtReport }
  | { handlingPolicyStatus: 'NOT_CONFIGURED'; handlingAtReport: null });
export interface CourierIncidentResult2 {
  report: CourierIncidentReport2;
  receipt: CourierIncidentResult['receipt'];
}
export interface CourierIncidentHistory2 {
  schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_2';
  tripId: string;
  items: CourierIncidentReport2[];
  total: number;
  nextAfterSequence: number | null;
}
export interface CourierIncidentOwnHandling {
  schemaVersion: 'LINEHAUL_INCIDENT_OWN_HANDLING_2';
  reportId: string;
  caseId: string;
  policyVersion: number;
  state: 'NEW' | 'ACKNOWLEDGED' | 'ESCALATED' | 'RESOLVED';
  version: number;
  ackDueAt: string;
  resolutionDueAt: string;
  firstAcknowledgedAt: string | null;
  updatedAt: string;
}
export type CourierIncidentReadReport = CourierIncidentReport | CourierIncidentReport2;
export type CourierIncidentReadResult = CourierIncidentResult | CourierIncidentResult2;
export type CourierIncidentReadHistory = CourierIncidentHistory | CourierIncidentHistory2;

function invalid(): never { throw new Error('INVALID_INCIDENT_HANDLING_RESPONSE'); }
function exact(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
}
const reportKeys = ['schemaVersion', 'reportId', 'tripId', 'tripVersionAtReport', 'assignmentId', 'assignmentVersion',
  'reportSequence', 'type', 'reason', 'declarationKind', 'reporterAccountId', 'reportedAt', 'evidence', 'handlingPolicyStatus'];

/** Reuse all common v1 checks; this validation-only copy is never returned or sent. */
function commonReport(value: Record<string, unknown>) {
  const common = { ...value }; delete common.handlingAtReport;
  return { ...common, schemaVersion: 'LINEHAUL_INCIDENT_REPORT_1', handlingPolicyStatus: 'NOT_CONFIGURED' };
}
export function parseCourierIncidentReport2(value: unknown, binding?: CourierIncidentBinding): CourierIncidentReport2 {
  exact(value, [...reportKeys, 'handlingAtReport']);
  if (value.schemaVersion !== 'LINEHAUL_INCIDENT_REPORT_2') invalid();
  const common = parseCourierIncidentReport(commonReport(value), binding);
  if (value.handlingPolicyStatus === 'NOT_CONFIGURED') {
    if (value.handlingAtReport !== null) invalid();
  } else if (value.handlingPolicyStatus === 'CONFIGURED') {
    const snapshot = value.handlingAtReport;
    exact(snapshot, ['caseId', 'policyVersion', 'policyProfile', 'ackDueAt', 'resolutionDueAt', 'initialQueueSiteId']);
    if (!deliveryUuid(snapshot.caseId) || !deliveryUuid(snapshot.initialQueueSiteId) || !incidentVersion(snapshot.policyVersion)
      || typeof snapshot.policyProfile !== 'string' || !['CUR06_LOCAL_V1', 'CUR06_COMPONENT_V1'].includes(snapshot.policyProfile)
      || !completionInstant(snapshot.ackDueAt) || !completionInstant(snapshot.resolutionDueAt)) invalid();
    const reported = Date.parse(common.reportedAt), ack = Date.parse(snapshot.ackDueAt), resolution = Date.parse(snapshot.resolutionDueAt);
    const standard = snapshot.policyProfile === 'CUR06_LOCAL_V1';
    if (ack - reported !== (standard ? 900_000 : 2_000) || resolution - reported !== (standard ? 7_200_000 : 5_000)) invalid();
  } else invalid();
  return value as unknown as CourierIncidentReport2;
}
export function parseCourierIncidentResult2(value: unknown, key: string, binding?: CourierIncidentBinding,
  expected?: { tripVersion: number; input: CourierIncidentInput }): CourierIncidentResult2 {
  exact(value, ['report', 'receipt']);
  const report = parseCourierIncidentReport2(value.report, binding);
  const checked = parseCourierIncidentResult({ report: commonReport(value.report as Record<string, unknown>), receipt: value.receipt }, key, binding, expected);
  return { report, receipt: checked.receipt };
}
export function parseCourierIncidentHistory2(value: unknown, tripId: string, limit: number, afterSequence?: number,
  binding?: CourierIncidentBinding): CourierIncidentHistory2 {
  exact(value, ['schemaVersion', 'tripId', 'items', 'total', 'nextAfterSequence']);
  if (value.schemaVersion !== 'LINEHAUL_INCIDENT_HISTORY_2' || !Array.isArray(value.items)) invalid();
  const reports = value.items.map(item => parseCourierIncidentReport2(item, binding));
  parseCourierIncidentHistory({ ...value, schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1',
    items: reports.map(report => commonReport(report as unknown as Record<string, unknown>)) }, tripId, limit, afterSequence, binding);
  return value as unknown as CourierIncidentHistory2;
}
/** Current handling is separate from the immutable report and its receipt. */
export function parseCourierIncidentOwnHandling(value: unknown, report: CourierIncidentReport2,
  previous?: CourierIncidentOwnHandling): CourierIncidentOwnHandling {
  exact(value, ['schemaVersion', 'reportId', 'caseId', 'policyVersion', 'state', 'version', 'ackDueAt',
    'resolutionDueAt', 'firstAcknowledgedAt', 'updatedAt']);
  if (report.handlingPolicyStatus !== 'CONFIGURED') invalid();
  const snapshot = report.handlingAtReport;
  if (value.schemaVersion !== 'LINEHAUL_INCIDENT_OWN_HANDLING_2' || value.reportId !== report.reportId
    || value.caseId !== snapshot.caseId || value.policyVersion !== snapshot.policyVersion || !incidentVersion(value.version)
    || typeof value.state !== 'string' || !['NEW', 'ACKNOWLEDGED', 'ESCALATED', 'RESOLVED'].includes(value.state)
    || !completionInstant(value.ackDueAt) || !completionInstant(value.resolutionDueAt) || !completionInstant(value.updatedAt)
    || Date.parse(value.ackDueAt) !== Date.parse(snapshot.ackDueAt) || Date.parse(value.resolutionDueAt) !== Date.parse(snapshot.resolutionDueAt)
    || Date.parse(value.updatedAt) < Date.parse(report.reportedAt)
    || value.firstAcknowledgedAt !== null && (!completionInstant(value.firstAcknowledgedAt)
      || Date.parse(value.firstAcknowledgedAt) < Date.parse(report.reportedAt) || Date.parse(value.firstAcknowledgedAt) > Date.parse(value.updatedAt))) invalid();
  if (value.state === 'NEW' && (value.version !== 1 || value.firstAcknowledgedAt !== null)
    || value.state === 'ACKNOWLEDGED' && (value.version < 2 || value.firstAcknowledgedAt === null)
    || value.state === 'RESOLVED' && (value.version < 3 || value.firstAcknowledgedAt === null)
    || value.state === 'ESCALATED' && value.version < 2) invalid();
  if (previous && (previous.reportId !== value.reportId || previous.caseId !== value.caseId
    || value.version < previous.version || Date.parse(value.updatedAt) < Date.parse(previous.updatedAt)
    || previous.firstAcknowledgedAt !== null && (value.firstAcknowledgedAt === null
      || Date.parse(value.firstAcknowledgedAt) !== Date.parse(previous.firstAcknowledgedAt))
    || previous.state === 'RESOLVED' && (value.state !== 'RESOLVED' || value.version !== previous.version)
    || value.version === previous.version && (value.state !== previous.state
      || value.firstAcknowledgedAt !== previous.firstAcknowledgedAt || value.updatedAt !== previous.updatedAt))) invalid();
  return value as unknown as CourierIncidentOwnHandling;
}

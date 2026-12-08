import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { completionInstant } from '../delivery/courierDeliveryCompletion';

export type CourierIncidentType = 'DELAY' | 'INCIDENT' | 'ROUTE_CHANGE_REQUEST';
export interface CourierIncidentInput {
  assignmentId: string;
  assignmentVersion: number;
  type: CourierIncidentType;
  reason: string;
}
export interface CourierIncidentBinding {
  tripId: string;
  assignmentId: string;
  assignmentVersion: number;
  accountId: string;
}
export interface CourierIncidentReport {
  schemaVersion: 'LINEHAUL_INCIDENT_REPORT_1';
  tripId: string;
  assignmentId: string;
  assignmentVersion: number;
  reportId: string;
  tripVersionAtReport: number;
  reportSequence: number;
  type: CourierIncidentType;
  reason: string;
  declarationKind: 'DRIVER_REPORTED';
  reporterAccountId: string;
  reportedAt: string;
  evidence: {
    manifestId: string;
    manifestVersion: number;
    sealId: string;
    lifecycleState: 'ASSIGNED' | 'HANDOVER_CONFIRMED' | 'IN_TRANSIT' | 'ARRIVED' | 'RECEIVING' | 'RECEIVED';
    handoverId: string | null;
    departureEventId: string | null;
    arrivalEventId: string | null;
  };
  handlingPolicyStatus: 'NOT_CONFIGURED';
}
export interface CourierIncidentResult {
  report: CourierIncidentReport;
  receipt: {
    operationId: string;
    targetId: string;
    operation: 'LINEHAUL_INCIDENT_REPORT';
    committedVersion: 1;
    outcome: 'COMMITTED';
    replayed: boolean;
  };
}
export interface CourierIncidentHistory {
  schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1';
  tripId: string;
  items: CourierIncidentReport[];
  total: number;
  nextAfterSequence: number | null;
}
export function incidentVersion(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value > 0;
}
export function incidentType(value: unknown): value is CourierIncidentType {
  return value === 'DELAY' || value === 'INCIDENT' || value === 'ROUTE_CHANGE_REQUEST';
}
export function incidentReason(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0 && value === value.trim()
    && Array.from(value).length <= 1000 && Array.from(value).every(character => {
      const point = character.codePointAt(0)!;
      return point > 31 && !(point >= 127 && point <= 159) && !(point >= 0xd800 && point <= 0xdfff);
    });
}
function invalid(): never { throw new Error('INVALID_INCIDENT_RESPONSE'); }
function exact(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
}
export function validIncidentInput(value: unknown): value is CourierIncidentInput {
  try {
    exact(value, ['assignmentId', 'assignmentVersion', 'type', 'reason']);
    return deliveryUuid(value.assignmentId) && incidentVersion(value.assignmentVersion)
      && incidentType(value.type) && incidentReason(value.reason);
  } catch { return false; }
}
export function parseCourierIncidentReport(value: unknown, binding?: CourierIncidentBinding): CourierIncidentReport {
  exact(value, ['schemaVersion', 'reportId', 'tripId', 'tripVersionAtReport', 'assignmentId', 'assignmentVersion',
    'reportSequence', 'type', 'reason', 'declarationKind', 'reporterAccountId', 'reportedAt', 'evidence', 'handlingPolicyStatus']);
  if (value.schemaVersion !== 'LINEHAUL_INCIDENT_REPORT_1' || value.declarationKind !== 'DRIVER_REPORTED'
    || value.handlingPolicyStatus !== 'NOT_CONFIGURED' || !completionInstant(value.reportedAt)
    || !incidentVersion(value.tripVersionAtReport) || !incidentVersion(value.reportSequence)
    || !validIncidentInput({ assignmentId: value.assignmentId, assignmentVersion: value.assignmentVersion, type: value.type, reason: value.reason })
    || ![value.reportId, value.tripId, value.reporterAccountId].every(deliveryUuid)) invalid();
  if (binding && (value.tripId !== binding.tripId || value.assignmentId !== binding.assignmentId
    || value.assignmentVersion !== binding.assignmentVersion || value.reporterAccountId !== binding.accountId)) invalid();
  const evidence = value.evidence;
  exact(evidence, ['manifestId', 'manifestVersion', 'sealId', 'lifecycleState', 'handoverId', 'departureEventId', 'arrivalEventId']);
  if (!deliveryUuid(evidence.manifestId) || !deliveryUuid(evidence.sealId) || !incidentVersion(evidence.manifestVersion)
    || typeof evidence.lifecycleState !== 'string'
    || !['ASSIGNED', 'HANDOVER_CONFIRMED', 'IN_TRANSIT', 'ARRIVED', 'RECEIVING', 'RECEIVED'].includes(evidence.lifecycleState)
    || ![evidence.handoverId, evidence.departureEventId, evidence.arrivalEventId].every(id => id === null || deliveryUuid(id))) invalid();
  return value as unknown as CourierIncidentReport;
}
/** A report receipt versions the report, never the current Trip workspace/ETag. */
export function parseCourierIncidentResult(value: unknown, key: string, binding?: CourierIncidentBinding,
  expected?: { tripVersion: number; input: CourierIncidentInput }): CourierIncidentResult {
  exact(value, ['report', 'receipt']);
  const report = parseCourierIncidentReport(value.report, binding), receipt = value.receipt;
  exact(receipt, ['operationId', 'targetId', 'operation', 'committedVersion', 'outcome', 'replayed']);
  if (!deliveryUuid(key) || !deliveryUuid(receipt.operationId) || receipt.operationId === key
    || report.reportId === key || receipt.operationId === report.reportId || receipt.targetId !== report.reportId
    || receipt.operation !== 'LINEHAUL_INCIDENT_REPORT' || receipt.committedVersion !== 1
    || receipt.outcome !== 'COMMITTED' || typeof receipt.replayed !== 'boolean') invalid();
  if (expected && (report.tripVersionAtReport !== expected.tripVersion || report.assignmentId !== expected.input.assignmentId
    || report.assignmentVersion !== expected.input.assignmentVersion || report.type !== expected.input.type || report.reason !== expected.input.reason)) invalid();
  return { report, receipt: receipt as unknown as CourierIncidentResult['receipt'] };
}
export function parseCourierIncidentHistory(value: unknown, tripId: string, limit: number, afterSequence?: number,
  binding?: CourierIncidentBinding): CourierIncidentHistory {
  exact(value, ['schemaVersion', 'tripId', 'items', 'total', 'nextAfterSequence']);
  if (value.schemaVersion !== 'LINEHAUL_INCIDENT_HISTORY_1' || value.tripId !== tripId || !deliveryUuid(tripId)
    || !Array.isArray(value.items) || value.items.length > limit || typeof value.total !== 'number'
    || !Number.isSafeInteger(value.total) || value.total < value.items.length) invalid();
  if (afterSequence === undefined && value.items.length === 0 && value.total !== 0) invalid();
  let previous = afterSequence ?? 0;
  const ids = new Set<string>();
  for (const item of value.items) {
    const report = parseCourierIncidentReport(item, binding);
    if (report.tripId !== tripId || report.reportSequence <= previous || ids.has(report.reportId)) invalid();
    previous = report.reportSequence; ids.add(report.reportId);
  }
  if (value.nextAfterSequence !== null && (!incidentVersion(value.nextAfterSequence)
    || value.items.length !== limit || value.nextAfterSequence !== previous)) invalid();
  return value as unknown as CourierIncidentHistory;
}

import { CustomerApiError } from './client';
import { tripUuid } from './linehaul-planning';

export type IncidentReport = {
  schemaVersion: 'LINEHAUL_INCIDENT_REPORT_1'; reportId: string; tripId: string; tripVersionAtReport: number;
  assignmentId: string; assignmentVersion: number; reportSequence: number; type: 'DELAY' | 'INCIDENT' | 'ROUTE_CHANGE_REQUEST'; reason: string;
  declarationKind: 'DRIVER_REPORTED'; reporterAccountId: string; reportedAt: string;
  evidence: { manifestId: string; manifestVersion: number; sealId: string; lifecycleState: 'ASSIGNED' | 'HANDOVER_CONFIRMED' | 'IN_TRANSIT' | 'ARRIVED' | 'RECEIVING' | 'RECEIVED'; handoverId: string | null; departureEventId: string | null; arrivalEventId: string | null };
  handlingPolicyStatus: 'NOT_CONFIGURED';
};
export type IncidentInbox = { schemaVersion: 'LINEHAUL_INCIDENT_INBOX_1'; siteId: string; items: IncidentReport[]; total: number; nextAfter: string | null };
export const incidentTypeLabel = { DELAY: 'Báo trễ', INCIDENT: 'Sự cố', ROUTE_CHANGE_REQUEST: 'Đề nghị đổi tuyến' } as const;
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const positive = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) > 0;
function object(value: unknown, fields: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== fields.length || fields.some(f => !Object.hasOwn(value, f))) return invalid();
  return value as Record<string, unknown>;
}
export function parseIncidentReport(value: unknown, expectedId?: string): IncidentReport {
  const r = object(value, ['schemaVersion', 'reportId', 'tripId', 'tripVersionAtReport', 'assignmentId', 'assignmentVersion', 'reportSequence', 'type', 'reason', 'declarationKind', 'reporterAccountId', 'reportedAt', 'evidence', 'handlingPolicyStatus']);
  if (r.schemaVersion !== 'LINEHAUL_INCIDENT_REPORT_1' || !tripUuid(r.reportId) || expectedId !== undefined && r.reportId !== expectedId || !tripUuid(r.tripId) || !tripUuid(r.assignmentId) || !tripUuid(r.reporterAccountId) || !positive(r.tripVersionAtReport) || !positive(r.assignmentVersion) || r.assignmentVersion > r.tripVersionAtReport || !positive(r.reportSequence) || !Object.hasOwn(incidentTypeLabel, String(r.type)) || typeof r.reason !== 'string' || !r.reason || [...r.reason].length > 1000 || r.reason.trim() !== r.reason || /[\u0000-\u001f\u007f-\u009f]/.test(r.reason) || r.declarationKind !== 'DRIVER_REPORTED' || r.handlingPolicyStatus !== 'NOT_CONFIGURED' || typeof r.reportedAt !== 'string' || !r.reportedAt.endsWith('Z') || !Number.isFinite(Date.parse(r.reportedAt))) return invalid();
  const e = object(r.evidence, ['manifestId', 'manifestVersion', 'sealId', 'lifecycleState', 'handoverId', 'departureEventId', 'arrivalEventId']);
  const phase = ['ASSIGNED', 'HANDOVER_CONFIRMED', 'IN_TRANSIT', 'ARRIVED', 'RECEIVING', 'RECEIVED'].indexOf(String(e.lifecycleState));
  if (!tripUuid(e.manifestId) || !positive(e.manifestVersion) || !tripUuid(e.sealId) || phase < 0 || (phase === 0 ? e.handoverId !== null : !tripUuid(e.handoverId)) || (phase < 2 ? e.departureEventId !== null : !tripUuid(e.departureEventId)) || (phase < 3 ? e.arrivalEventId !== null : !tripUuid(e.arrivalEventId))) return invalid();
  return { ...r, evidence: { ...e } } as IncidentReport;
}
export function parseIncidentInbox(value: unknown, site: string, limit: number, after?: string, trip?: string): IncidentInbox {
  const r = object(value, ['schemaVersion', 'siteId', 'items', 'total', 'nextAfter']);
  if (r.schemaVersion !== 'LINEHAUL_INCIDENT_INBOX_1' || r.siteId !== site || !Array.isArray(r.items) || r.items.length > limit || !Number.isSafeInteger(r.total) || Number(r.total) < r.items.length || r.nextAfter !== null && !tripUuid(r.nextAfter)) return invalid();
  const items = r.items.map(v => parseIncidentReport(v));let previous = after;
  for (const row of items) { if (previous !== undefined && row.reportId <= previous || trip !== undefined && row.tripId !== trip) return invalid(); previous = row.reportId; }
  if (r.nextAfter !== null && (!items.length || r.nextAfter !== items.at(-1)!.reportId)) return invalid();
  return { schemaVersion: 'LINEHAUL_INCIDENT_INBOX_1', siteId: site, items, total: Number(r.total), nextAfter: r.nextAfter as string | null };
}

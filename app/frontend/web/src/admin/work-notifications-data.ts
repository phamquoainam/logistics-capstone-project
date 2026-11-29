import { AdminSessionError } from './session';
import { governanceId } from './governance';
export type NotificationWindow = { from: string; to: string; page: number };
export type AssignmentNotice = { id: string; kind: 'MERCHANT_REVIEW_ASSIGNED'; applicationId: string; revision: number; assignmentVersion: number; occurredAt: string; targetPath: string };
export type NotificationPage = { scope: 'CURRENT_ASSIGNEE'; observedAt: string; items: AssignmentNotice[]; page: number; size: 20; hasNext: boolean; coverage: Record<string, string> };
const fail = (): never => { throw new AdminSessionError('RESPONSE_INVALID'); };
function shape(value: unknown, keys: string[]): Record<string, unknown> { if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || keys.some(key => !Object.hasOwn(value, key))) return fail();return value as Record<string, unknown>; }
function utc(value: unknown): value is string { return typeof value === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,6})?Z$/.test(value) && Number.isFinite(Date.parse(value)) && new Date(Date.parse(value)).toISOString().slice(0, 19) === value.slice(0, 19); }
function micros(stamp: string) { const [seconds, fraction = ''] = stamp.slice(0, -1).split('.');return BigInt(Date.parse(seconds + 'Z')) * 1000n + BigInt(fraction.padEnd(6, '0')); }
export function parseNotificationPage(value: unknown, query: NotificationWindow): NotificationPage {
  if (!utc(query.from) || !utc(query.to) || micros(query.from) >= micros(query.to) || micros(query.to) - micros(query.from) > 31n * 86400000000n || !Number.isInteger(query.page) || query.page < 0 || query.page > 100) return fail();
  const v = shape(value, ['scope', 'observedAt', 'items', 'page', 'size', 'hasNext', 'coverage']);
  if (v.scope !== 'CURRENT_ASSIGNEE' || !utc(v.observedAt) || micros(v.observedAt) < micros(query.to) || v.page !== query.page || v.size !== 20 || typeof v.hasNext !== 'boolean' || !Array.isArray(v.items) || v.items.length > 20 || v.hasNext && v.items.length !== 20) return fail();
  const coverage = shape(v.coverage, ['merchantReviewAssignments', 'decisionAlerts', 'securityIncidents', 'serviceNetworkChanges', 'integrationAlerts', 'readTracking', 'historicalInbox']);
  if (Object.entries(coverage).some(([key, status]) => status !== (key === 'merchantReviewAssignments' ? 'CURRENT_ASSIGNMENTS_ONLY' : 'SOURCE_NOT_IMPLEMENTED'))) return fail();
  const ids = new Set<string>(), applications = new Set<string>();let previous: AssignmentNotice | undefined;
  for (const raw of v.items) {
    const item = shape(raw, ['id', 'kind', 'applicationId', 'revision', 'assignmentVersion', 'occurredAt', 'targetPath']);
    if (!governanceId(item.id) || !governanceId(item.applicationId) || ids.has(item.id) || applications.has(item.applicationId) || item.kind !== 'MERCHANT_REVIEW_ASSIGNED' || !Number.isSafeInteger(item.revision) || Number(item.revision) < 1 || !Number.isSafeInteger(item.assignmentVersion) || Number(item.assignmentVersion) < 1 || !utc(item.occurredAt) || micros(item.occurredAt) < micros(query.from) || micros(item.occurredAt) >= micros(query.to) || micros(item.occurredAt) > micros(v.observedAt) || item.targetPath !== '/admin/merchants/applications?applicationId=' + item.applicationId) return fail();
    if (previous && (micros(previous.occurredAt) < micros(item.occurredAt) || micros(previous.occurredAt) === micros(item.occurredAt) && previous.id <= item.id)) return fail();
    ids.add(item.id);applications.add(item.applicationId);previous = item as AssignmentNotice;
  }
  return v as NotificationPage;
}

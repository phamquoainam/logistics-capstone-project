import { CustomerApiError } from './client';

export type AssignmentItem = { binding: { parcelId: string; shipmentId: string }; custodyVersion: number };
export type DeliveryAssignment = { id: string; siteId: string; courierId: string; version: number; state: 'ASSIGNED' | 'REVOKED'; items: AssignmentItem[]; createdAt: string; updatedAt: string };
export type AssignmentSummary = Omit<DeliveryAssignment, 'items' | 'createdAt'> & { parcelCount: number };
export type AssignmentPage = { items: AssignmentSummary[]; nextAfter: string | null };
export type AssignmentLoad = { assignment: DeliveryAssignment; labels: { parcelId: string; shipmentId: string; barcode: string }[] };
export type AssignmentCandidates = { items: { id: string; displayName: string }[]; nextAfter: string | null };

// Only fold pages reached through this station's nextAfter chain. Revoked assignments carry no load.
export function assignmentWorkload(page: AssignmentPage, previous?: ReadonlyMap<string, number>) {
  const counts = new Map(previous);
  for (const item of page.items) if (item.state === 'ASSIGNED') {
    counts.set(item.courierId, (counts.get(item.courierId) ?? 0) + item.parcelCount);
  }
  return counts;
}

export function deliveryOptions(candidates: AssignmentCandidates, counts?: ReadonlyMap<string, number>, current?: string) {
  const items = candidates.items.filter(person => person.id !== current);
  if (!counts || candidates.nextAfter) return items;
  return items.sort((a, b) => (counts.get(a.id) ?? 0) - (counts.get(b.id) ?? 0));
}
export type AssignmentCommand = { operation: 'CREATE'; courierId: string; items: AssignmentItem[] }
  | { operation: 'REASSIGN'; previous: DeliveryAssignment; courierId: string }
  | { operation: 'REVOKE'; previous: DeliveryAssignment };
export type AssignmentResult = { assignment: DeliveryAssignment; receipt: { id: string; assignmentId: string; operationKey: string; operation: AssignmentCommand['operation']; committedVersion: number; committedAt: string; replayed: boolean } };
export const assignmentUuid = (value: unknown): value is string => typeof value === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000';
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
function exact(value: unknown, names: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== names.length || !names.every(key => Object.hasOwn(value, key))) return invalid();
  return value as Record<string, unknown>;
}
const positive = (value: unknown): value is number => Number.isSafeInteger(value) && Number(value) > 0;
// Validate the local calendar day before applying an offset. Date.parse rolls
// impossible dates such as 2026-02-29 forward and would show a false receipt.
export function validAssignmentTime(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d+)?(?:Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)$/i.test(value)) return false;
  const day = value.slice(0, 10);
  return Number.isFinite(Date.parse(value)) && new Date(day).toISOString().slice(0, 10) === day;
}
function head(value: Record<string, unknown>, site: string) {
  if (!assignmentUuid(value.id) || value.siteId !== site || !assignmentUuid(value.courierId) || !positive(value.version)
    || (value.state !== 'ASSIGNED' && value.state !== 'REVOKED') || !validAssignmentTime(value.updatedAt)) invalid();
}
function full(value: unknown, site: string, id?: string): DeliveryAssignment {
  const result = exact(value, ['id', 'siteId', 'courierId', 'version', 'state', 'items', 'createdAt', 'updatedAt']); head(result, site);
  if (id !== undefined && result.id !== id || !validAssignmentTime(result.createdAt) || Date.parse(String(result.updatedAt)) < Date.parse(result.createdAt) || !Array.isArray(result.items) || !result.items.length) return invalid();
  let previous = '';
  for (const item of result.items) {
    const parsed = exact(item, ['binding', 'custodyVersion']), binding = exact(parsed.binding, ['parcelId', 'shipmentId']);
    if (!assignmentUuid(binding.parcelId) || !assignmentUuid(binding.shipmentId) || binding.parcelId <= previous || !positive(parsed.custodyVersion)) return invalid();
    previous = binding.parcelId;
  }
  return result as DeliveryAssignment;
}
function cursor(value: unknown, rows: { id: string }[], limit: number, after?: string): string | null {
  let previous = after;
  for (const row of rows) { if (previous !== undefined && row.id <= previous) return invalid(); previous = row.id; }
  if (rows.length > limit || value !== null && (!assignmentUuid(value) || rows.length !== limit || value !== previous)) return invalid();
  return value as string | null;
}
export function parseAssignmentPage(value: unknown, site: string, limit: number, after?: string): AssignmentPage {
  const page = exact(value, ['items', 'nextAfter']); if (!Array.isArray(page.items)) return invalid();
  const items = page.items.map(item => {
    const row = exact(item, ['id', 'siteId', 'courierId', 'version', 'state', 'parcelCount', 'updatedAt']); head(row, site);
    if (!positive(row.parcelCount)) return invalid(); return row as AssignmentSummary;
  });
  return { items, nextAfter: cursor(page.nextAfter, items, limit, after) };
}
export function parseAssignmentCandidates(value: unknown, limit: number, after?: string): AssignmentCandidates {
  const page = exact(value, ['items', 'nextAfter']); if (!Array.isArray(page.items)) return invalid();
  const items = page.items.map(item => {
    const row = exact(item, ['id', 'displayName']);
    if (!assignmentUuid(row.id) || typeof row.displayName !== 'string' || !row.displayName.trim() || row.displayName.length > 160 || /[\u0000-\u001f\u007f]/.test(row.displayName)) return invalid();
    return row as AssignmentCandidates['items'][number];
  });
  return { items, nextAfter: cursor(page.nextAfter, items, limit, after) };
}
export function parseAssignmentLoad(value: unknown, site: string, id: string): AssignmentLoad {
  const load = exact(value, ['assignment', 'labels']), assignment = full(load.assignment, site, id);
  if (!Array.isArray(load.labels) || load.labels.length !== assignment.items.length) return invalid();
  const labels = load.labels.map((item, index) => {
    const label = exact(item, ['parcelId', 'shipmentId', 'barcode']), binding = assignment.items[index].binding;
    if (label.parcelId !== binding.parcelId || label.shipmentId !== binding.shipmentId || label.barcode !== 'AP-P-' + binding.parcelId.replaceAll('-', '')) return invalid();
    return label as AssignmentLoad['labels'][number];
  });return { assignment, labels };
}
export function validAssignmentCommand(command: AssignmentCommand): boolean {
  if (!['CREATE', 'REASSIGN', 'REVOKE'].includes(command.operation)) return false;
  if (command.operation === 'CREATE') return assignmentUuid(command.courierId) && command.items.length > 0 && new Set(command.items.map(item => item.binding.parcelId)).size === command.items.length && command.items.every(item => assignmentUuid(item.binding.parcelId) && assignmentUuid(item.binding.shipmentId) && positive(item.custodyVersion));
  const before = command.previous;
  return before?.state === 'ASSIGNED' && assignmentUuid(before.id) && positive(before.version)
    && (command.operation === 'REVOKE' || assignmentUuid(command.courierId) && command.courierId !== before.courierId);
}
export function parseAssignmentResult(value: unknown, site: string, key: string, command: AssignmentCommand): AssignmentResult {
  const result = exact(value, ['assignment', 'receipt']), assignment = full(result.assignment, site, command.operation === 'CREATE' ? undefined : command.previous.id);
  const receipt = exact(result.receipt, ['id', 'assignmentId', 'operationKey', 'operation', 'committedVersion', 'committedAt', 'replayed']);
  if (!assignmentUuid(receipt.id) || receipt.assignmentId !== assignment.id || receipt.operationKey !== key || receipt.operation !== command.operation
    || receipt.committedVersion !== assignment.version || !validAssignmentTime(receipt.committedAt) || receipt.committedAt !== assignment.updatedAt || typeof receipt.replayed !== 'boolean'
    || assignment.version !== (command.operation === 'CREATE' ? 1 : command.previous.version + 1)
    || assignment.state !== (command.operation === 'REVOKE' ? 'REVOKED' : 'ASSIGNED')
    || command.operation !== 'REVOKE' && assignment.courierId !== command.courierId) return invalid();
  // REASSIGN and REVOKE act on the exact reviewed version, including on replay.
  // Never acknowledge a partial load or another revision of a held parcel.
  if (command.operation !== 'CREATE') {
    const before = command.previous;
    if (before.siteId !== site || before.state !== 'ASSIGNED' || assignment.createdAt !== before.createdAt
      || Date.parse(assignment.updatedAt) < Date.parse(before.updatedAt)
      || (assignment.courierId === before.courierId) !== (command.operation === 'REVOKE')) return invalid();
  }
  const expected = command.operation === 'CREATE'
    ? [...command.items].sort((a, b) => a.binding.parcelId.localeCompare(b.binding.parcelId))
    : command.previous.items;
  if (assignment.items.length !== expected.length || assignment.items.some((item, index) =>
    item.binding.parcelId !== expected[index].binding.parcelId || item.binding.shipmentId !== expected[index].binding.shipmentId
    || item.custodyVersion !== expected[index].custodyVersion)) return invalid();
  return { assignment, receipt: receipt as AssignmentResult['receipt'] };
}

export type ReattemptReceipt = { assignmentId: string; assignmentVersion: number; receiptId: string; committedAt: string };
export function parseReattemptReceipt(value: unknown, original: string): ReattemptReceipt {
  const row = exact(value, ['assignmentId', 'assignmentVersion', 'receiptId', 'committedAt']);
  if (!assignmentUuid(row.assignmentId) || row.assignmentId === original || row.assignmentVersion !== 1
      || !assignmentUuid(row.receiptId) || !validAssignmentTime(row.committedAt)) return invalid();
  return row as ReattemptReceipt;
}

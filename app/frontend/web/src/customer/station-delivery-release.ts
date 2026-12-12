import { CustomerApiError } from './client';
import { assignmentUuid } from './delivery-assignments';
import type { AssignmentLoad, AssignmentItem } from './delivery-assignments';

export type ReleaseReference = { assignmentId: string; assignmentVersion: number };
export type ReleaseWorkspace = {
  load: { reference: ReleaseReference; siteId: string; courierId: string; items: AssignmentItem[] };
  side: 'OPS'; scans: { parcelIds: string[] }; courierConfirmed: boolean; opsConfirmed: boolean;
  completed: { movementId: string; confirmedAt: string } | null; canConfirm: boolean;
};
export type ReleaseCommand = { reference: ReleaseReference; operation: 'SCAN'; scan: { parcelId: string; shipmentId: string; barcode: string } }
  | { reference: ReleaseReference; operation: 'CONFIRM'; loadChecked: true };
export type ReleaseResult = { workspace: ReleaseWorkspace; receipt: { operationId: string; assignmentId: string; operation: 'SCAN' | 'CONFIRM'; assignmentVersion: number; replayed: boolean } };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
function exact(value: unknown, keys: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) return invalid();
  return value as Record<string, unknown>;
}
const positive = (value: unknown): value is number => Number.isSafeInteger(value) && Number(value) > 0;
// Validate the local calendar day before applying an offset. Date.parse rolls
// impossible dates such as 2026-02-29 forward and would show a false receipt.
function validConfirmationTime(value: unknown): boolean {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d+)?(?:Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)$/i.test(value)) return false;
  const day = value.slice(0, 10);
  return Number.isFinite(Date.parse(value)) && new Date(day).toISOString().slice(0, 10) === day;
}
export function parseReleaseWorkspace(value: unknown, assignment: AssignmentLoad): ReleaseWorkspace {
  const row = exact(value, ['load', 'side', 'scans', 'courierConfirmed', 'opsConfirmed', 'completed', 'canConfirm']);
  const load = exact(row.load, ['reference', 'siteId', 'courierId', 'items']), reference = exact(load.reference, ['assignmentId', 'assignmentVersion']);
  const expected = assignment.assignment;
  if (row.side !== 'OPS' || reference.assignmentId !== expected.id || reference.assignmentVersion !== expected.version
    || load.siteId !== expected.siteId || load.courierId !== expected.courierId || !Array.isArray(load.items) || load.items.length !== expected.items.length || !load.items.length) return invalid();
  for (let i = 0; i < load.items.length; i++) {
    const item = exact(load.items[i], ['binding', 'custodyVersion']), binding = exact(item.binding, ['parcelId', 'shipmentId']), wanted = expected.items[i];
    if (binding.parcelId !== wanted.binding.parcelId || binding.shipmentId !== wanted.binding.shipmentId || item.custodyVersion !== wanted.custodyVersion || !positive(item.custodyVersion)) return invalid();
  }
  const progress = exact(row.scans, ['parcelIds']);
  if (!Array.isArray(progress.parcelIds) || progress.parcelIds.length > load.items.length) return invalid();
  let previous = '';
  for (const id of progress.parcelIds) {
    if (!assignmentUuid(id) || id <= previous || !expected.items.some(item => item.binding.parcelId === id)) return invalid(); previous = id;
  }
  for (const key of ['courierConfirmed', 'opsConfirmed', 'canConfirm']) if (typeof row[key] !== 'boolean') return invalid();
  if (row.opsConfirmed && !row.courierConfirmed || (row.completed !== null) !== row.opsConfirmed) return invalid();
  if (row.completed !== null) {
    const completed = exact(row.completed, ['movementId', 'confirmedAt']);
    if (!assignmentUuid(completed.movementId) || !validConfirmationTime(completed.confirmedAt) || row.canConfirm) return invalid();
  }
  if (row.canConfirm && (!row.courierConfirmed || progress.parcelIds.length !== expected.items.length || row.completed !== null)) return invalid();
  return row as ReleaseWorkspace;
}
export function validReleaseCommand(command: ReleaseCommand, assignment: AssignmentLoad): boolean {
  const expected = assignment.assignment;
  if (expected.state !== 'ASSIGNED' || command.reference.assignmentId !== expected.id || command.reference.assignmentVersion !== expected.version) return false;
  if (command.operation === 'CONFIRM') return command.loadChecked === true;
  return command.operation === 'SCAN' && assignment.labels.some(label => label.parcelId === command.scan.parcelId && label.shipmentId === command.scan.shipmentId && label.barcode === command.scan.barcode);
}
export function parseReleaseResult(value: unknown, assignment: AssignmentLoad, key: string, command: ReleaseCommand): ReleaseResult {
  const row = exact(value, ['workspace', 'receipt']), workspace = parseReleaseWorkspace(row.workspace, assignment);
  const receipt = exact(row.receipt, ['operationId', 'assignmentId', 'operation', 'assignmentVersion', 'replayed']);
  if (!assignmentUuid(key) || receipt.operationId !== key || receipt.assignmentId !== command.reference.assignmentId || receipt.operation !== command.operation
    || receipt.assignmentVersion !== command.reference.assignmentVersion || typeof receipt.replayed !== 'boolean') return invalid();
  if (command.operation === 'SCAN' && !workspace.scans.parcelIds.includes(command.scan.parcelId)
    || command.operation === 'CONFIRM' && (!workspace.opsConfirmed || workspace.completed === null)) return invalid();
  return { workspace, receipt: receipt as ReleaseResult['receipt'] };
}

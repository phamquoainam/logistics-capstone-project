import { deliveryUuid, type CourierDeliveryItem } from './courierDeliveryAssignments';

export interface CourierReleaseReference { assignmentId: string; assignmentVersion: number }
export interface CourierReleaseWorkspace {
  load: { reference: CourierReleaseReference; siteId: string; courierId: string; items: CourierDeliveryItem[] };
  side: 'COURIER';
  scans: { parcelIds: string[] };
  courierConfirmed: boolean;
  opsConfirmed: boolean;
  completed: { movementId: string; confirmedAt: string } | null;
  canConfirm: boolean;
}
export type CourierReleaseInput = { operation: 'SCAN'; body: { parcelId: string; shipmentId: string; barcode: string } }
  | { operation: 'CONFIRM'; body: { loadChecked: true } };
export interface CourierReleaseResult {
  workspace: CourierReleaseWorkspace;
  receipt: { operationId: string; assignmentId: string; operation: 'SCAN' | 'CONFIRM'; assignmentVersion: number; replayed: boolean };
}
function invalid(): never { throw new Error('INVALID_DELIVERY_RELEASE_RESPONSE'); }
function exact(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
}
export const releaseVersion = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value > 0;
export function validReleaseInput(value: unknown): value is CourierReleaseInput {
  try {
    exact(value, ['operation', 'body']);
    if (value.operation === 'CONFIRM') { exact(value.body, ['loadChecked']); return value.body.loadChecked === true; }
    if (value.operation !== 'SCAN') return false;
    exact(value.body, ['parcelId', 'shipmentId', 'barcode']);
    return deliveryUuid(value.body.parcelId) && deliveryUuid(value.body.shipmentId) && value.body.barcode === 'AP-P-' + value.body.parcelId.replace(/-/g, '');
  } catch { return false; }
}

/** Exact owning release facts. Neither assignment nor Courier confirmation proves custody. */
export function parseCourierReleaseWorkspace(value: unknown, assignmentId: string): CourierReleaseWorkspace {
  exact(value, ['load', 'side', 'scans', 'courierConfirmed', 'opsConfirmed', 'completed', 'canConfirm']);
  exact(value.load, ['reference', 'siteId', 'courierId', 'items']);
  const load = value.load;
  exact(load.reference, ['assignmentId', 'assignmentVersion']);
  if (load.reference.assignmentId !== assignmentId || !deliveryUuid(assignmentId) || !releaseVersion(load.reference.assignmentVersion)
    || !deliveryUuid(load.siteId) || !deliveryUuid(load.courierId) || !Array.isArray(load.items) || !load.items.length || value.side !== 'COURIER'
    || typeof value.courierConfirmed !== 'boolean' || typeof value.opsConfirmed !== 'boolean' || typeof value.canConfirm !== 'boolean') invalid();
  const parcels = new Set<string>();
  for (const item of load.items) {
    exact(item, ['binding', 'custodyVersion']); exact(item.binding, ['parcelId', 'shipmentId']);
    if (!deliveryUuid(item.binding.parcelId) || !deliveryUuid(item.binding.shipmentId) || !releaseVersion(item.custodyVersion) || parcels.has(item.binding.parcelId)) invalid();
    parcels.add(item.binding.parcelId);
  }
  exact(value.scans, ['parcelIds']);
  if (!Array.isArray(value.scans.parcelIds) || new Set(value.scans.parcelIds).size !== value.scans.parcelIds.length
    || value.scans.parcelIds.some(id => !deliveryUuid(id) || !parcels.has(id))) invalid();
  if (value.opsConfirmed && !value.courierConfirmed || (value.completed !== null) !== value.opsConfirmed
    || value.canConfirm && (value.completed !== null || value.scans.parcelIds.length !== parcels.size)) invalid();
  if (value.completed !== null) {
    exact(value.completed, ['movementId', 'confirmedAt']);
    if (!deliveryUuid(value.completed.movementId) || typeof value.completed.confirmedAt !== 'string' || !Number.isFinite(Date.parse(value.completed.confirmedAt))) invalid();
  }
  return value as unknown as CourierReleaseWorkspace;
}

export function parseCourierReleaseResult(value: unknown, reference: CourierReleaseReference, key: string, input: CourierReleaseInput): CourierReleaseResult {
  exact(value, ['workspace', 'receipt']);
  const workspace = parseCourierReleaseWorkspace(value.workspace, reference.assignmentId);
  exact(value.receipt, ['operationId', 'assignmentId', 'operation', 'assignmentVersion', 'replayed']);
  const receipt = value.receipt;
  if (receipt.operationId !== key || !deliveryUuid(key) || receipt.assignmentId !== reference.assignmentId
    || receipt.assignmentVersion !== reference.assignmentVersion || workspace.load.reference.assignmentVersion !== reference.assignmentVersion
    || receipt.operation !== input.operation || typeof receipt.replayed !== 'boolean'
    || input.operation === 'SCAN' && (!workspace.scans.parcelIds.includes(input.body.parcelId)
      || !workspace.load.items.some(item => item.binding.parcelId === input.body.parcelId && item.binding.shipmentId === input.body.shipmentId))
    || input.operation === 'CONFIRM' && !workspace.courierConfirmed) invalid();
  return { workspace, receipt } as CourierReleaseResult;
}

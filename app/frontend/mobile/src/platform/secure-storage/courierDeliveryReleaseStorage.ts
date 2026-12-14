import { courierOrigin } from '../api/courierOrigin';
import * as SecureStore from 'expo-secure-store';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { releaseVersion, validReleaseInput, type CourierReleaseInput, type CourierReleaseReference } from '../../features/delivery/courierDeliveryRelease';

export interface PendingCourierDeliveryRelease {
  accountId: string;
  origin: string;
  siteId: string;
  reference: CourierReleaseReference;
  idempotencyKey: string;
  input: CourierReleaseInput;
}
export interface CourierDeliveryReleaseStore {
  getPending(): Promise<PendingCourierDeliveryRelease | null>;
  setPending(value: PendingCourierDeliveryRelease): Promise<void>;
  clearPending(expected: PendingCourierDeliveryRelease): Promise<void>;
}
export function validPendingDeliveryRelease(value: unknown): value is PendingCourierDeliveryRelease {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
  const row = value as Record<string, unknown>, ref = row.reference;
  if (typeof row.origin !== 'string' || !deliveryUuid(row.siteId)) return false;
  try { if (courierOrigin(row.origin) !== row.origin) return false; } catch { return false; }
  if (Object.keys(row).length !== 6 || !deliveryUuid(row.accountId) || !deliveryUuid(row.idempotencyKey)
    || !ref || typeof ref !== 'object' || Array.isArray(ref) || !validReleaseInput(row.input)) return false;
  const reference = ref as Record<string, unknown>;
  return Object.keys(reference).length === 2 && deliveryUuid(reference.assignmentId) && releaseVersion(reference.assignmentVersion);
}
// Compare validated fields, independent of JSON property order.
export function samePendingDeliveryRelease(
  current: PendingCourierDeliveryRelease | null,
  expected: PendingCourierDeliveryRelease,
): boolean {
  if (!current || !validPendingDeliveryRelease(expected) || !validPendingDeliveryRelease(current)
    || current.accountId !== expected.accountId || current.origin !== expected.origin
    || current.siteId !== expected.siteId || current.idempotencyKey !== expected.idempotencyKey
    || current.reference.assignmentId !== expected.reference.assignmentId
    || current.reference.assignmentVersion !== expected.reference.assignmentVersion) return false;
  const { input } = current;
  if (input.operation === 'CONFIRM') return expected.input.operation === 'CONFIRM';
  return expected.input.operation === 'SCAN' && input.body.parcelId === expected.input.body.parcelId
    && input.body.shipmentId === expected.input.body.shipmentId && input.body.barcode === expected.input.body.barcode;
}

// Keep a single slot across upgrades. An older command has no proven origin or
// site. Never infer them from a later login, replay that command or erase it.
const KEY = 'argopost.courier.delivery-release.pending.v1';
async function available() {
  if (!await SecureStore.isAvailableAsync()) throw new Error('DELIVERY_RELEASE_SECURE_STORAGE_UNAVAILABLE');
}
async function readPending(): Promise<PendingCourierDeliveryRelease | null> {
  await available();
  const raw = await SecureStore.getItemAsync(KEY);
  if (raw === null) return null;
  let value: unknown;
  try { value = JSON.parse(raw); } catch { throw new Error('DELIVERY_RELEASE_PENDING_CORRUPT'); }
  if (value && typeof value === 'object' && !('origin' in value) && !('siteId' in value)) {
    throw new Error('DELIVERY_RELEASE_PENDING_UNBOUND');
  }
  if (!validPendingDeliveryRelease(value)) throw new Error('DELIVERY_RELEASE_PENDING_CORRUPT');
  return value;
}

// A previous screen may finish while a newly mounted service uses this same
// SecureStore slot. Serialize the check and write across those instances.
let tail = Promise.resolve();
function ordered<T>(work: () => Promise<T>): Promise<T> {
  const result = tail.then(work);
  tail = result.then(() => undefined, () => undefined);
  return result;
}
export class ExpoCourierDeliveryReleaseStore implements CourierDeliveryReleaseStore {
  getPending(): Promise<PendingCourierDeliveryRelease | null> {
    return ordered(readPending);
  }
  async setPending(value: PendingCourierDeliveryRelease): Promise<void> {
    if (!validPendingDeliveryRelease(value)) throw new Error('DELIVERY_RELEASE_PENDING_INVALID');
    const raw = JSON.stringify(value);
    await ordered(async () => {
      if (await readPending()) throw new Error('DELIVERY_RELEASE_PENDING_MUST_BE_RECOVERED');
      await SecureStore.setItemAsync(KEY, raw, { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY });
    });
  }
  async clearPending(expected: PendingCourierDeliveryRelease): Promise<void> {
    await ordered(async () => {
      if (!samePendingDeliveryRelease(await readPending(), expected)) throw new Error('DELIVERY_RELEASE_PENDING_CHANGED');
      await SecureStore.deleteItemAsync(KEY);
    });
  }
}

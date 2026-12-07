import * as SecureStore from 'expo-secure-store';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { releaseVersion, validReleaseInput, type CourierReleaseInput, type CourierReleaseReference } from '../../features/delivery/courierDeliveryRelease';

export interface PendingCourierDeliveryRelease {
  accountId: string;
  reference: CourierReleaseReference;
  idempotencyKey: string;
  input: CourierReleaseInput;
}
export interface CourierDeliveryReleaseStore {
  getPending(): Promise<PendingCourierDeliveryRelease | null>;
  setPending(value: PendingCourierDeliveryRelease): Promise<void>;
  clearPending(): Promise<void>;
}
export function validPendingDeliveryRelease(value: unknown): value is PendingCourierDeliveryRelease {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
  const row = value as Record<string, unknown>, ref = row.reference;
  if (Object.keys(row).length !== 4 || !deliveryUuid(row.accountId) || !deliveryUuid(row.idempotencyKey)
    || !ref || typeof ref !== 'object' || Array.isArray(ref) || !validReleaseInput(row.input)) return false;
  const reference = ref as Record<string, unknown>;
  return Object.keys(reference).length === 2 && deliveryUuid(reference.assignmentId) && releaseVersion(reference.assignmentVersion);
}
const KEY = 'argopost.courier.delivery-release.pending.v1';
async function available() {
  if (!await SecureStore.isAvailableAsync()) throw new Error('DELIVERY_RELEASE_SECURE_STORAGE_UNAVAILABLE');
}
/** Only original bounded command, never full load or credentials; independent of linehaul recovery. */
export class ExpoCourierDeliveryReleaseStore implements CourierDeliveryReleaseStore {
  async getPending(): Promise<PendingCourierDeliveryRelease | null> {
    await available(); const raw = await SecureStore.getItemAsync(KEY); if (raw === null) return null;
    let value: unknown;
    try { value = JSON.parse(raw); } catch { throw new Error('DELIVERY_RELEASE_PENDING_CORRUPT'); }
    if (!validPendingDeliveryRelease(value)) throw new Error('DELIVERY_RELEASE_PENDING_CORRUPT');
    return value;
  }
  async setPending(value: PendingCourierDeliveryRelease): Promise<void> {
    await available(); if (!validPendingDeliveryRelease(value)) throw new Error('DELIVERY_RELEASE_PENDING_INVALID');
    await SecureStore.setItemAsync(KEY, JSON.stringify(value), { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY });
  }
  async clearPending(): Promise<void> { await available(); await SecureStore.deleteItemAsync(KEY); }
}

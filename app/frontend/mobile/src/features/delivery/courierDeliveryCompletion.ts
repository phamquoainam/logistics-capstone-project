import { MAX_POD_PHOTO_BYTES, type PodPhotoMetadata } from './courierPodPhoto';
import { deliveryUuid } from './courierDeliveryAssignments';
import { releaseVersion } from './courierDeliveryRelease';

/** Exact owning Orders NativeDetail. This value is not a released authority proof. */
export interface CourierCompletionReference {
  assignmentId: string; assignmentVersion: number; parcelId: string; shipmentId: string;
}
export function sameCompletionReference(a: CourierCompletionReference, b: CourierCompletionReference): boolean {
  return a.assignmentId === b.assignmentId && a.assignmentVersion === b.assignmentVersion
    && a.parcelId === b.parcelId && a.shipmentId === b.shipmentId;
}
export interface CourierCompletionDetail extends CourierCompletionReference {
  completionVersion: 1 | 2; state: 'NONE' | 'DELIVERED';
  acceptedPodId: string | null; deliveredAt: string | null;
}
function invalid(): never { throw new Error('INVALID_COMPLETION_RESPONSE'); }
function exact(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
}
export function validCompletionReference(value: unknown): value is CourierCompletionReference {
  try {
    exact(value, ['assignmentId','assignmentVersion','parcelId','shipmentId']);
    return deliveryUuid(value.assignmentId) && releaseVersion(value.assignmentVersion) && deliveryUuid(value.parcelId) && deliveryUuid(value.shipmentId);
  } catch { return false; }
}
export function completionInstant(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(value) || !Number.isFinite(Date.parse(value))) return false;
  // Reject normalized impossible calendar dates without discarding server nanoseconds.
  return new Date(value).toISOString().slice(0,19) === value.slice(0,19);
}
export function parseCourierCompletionDetail(value: unknown, requested: CourierCompletionReference): CourierCompletionDetail {
  if (!validCompletionReference(requested)) invalid();
  exact(value, ['assignmentId','assignmentVersion','parcelId','shipmentId','completionVersion','state','acceptedPodId','deliveredAt']);
  for (const key of ['assignmentId','assignmentVersion','parcelId','shipmentId'] as const) if (value[key] !== requested[key]) invalid();
  if (value.acceptedPodId !== null && !deliveryUuid(value.acceptedPodId)) invalid();
  if (value.state === 'NONE') { if (value.completionVersion !== 1 || value.deliveredAt !== null) invalid(); }
  else if (value.state === 'DELIVERED') {
    if (value.completionVersion !== 2 || value.acceptedPodId === null || !completionInstant(value.deliveredAt)) invalid();
  } else invalid();
  return value as unknown as CourierCompletionDetail;
}

/** The address is confined to an explicit read, never a command or its journal. */
export interface CourierDeliveryAddress {
  addressLine: string;
  locality: string;
  administrativeArea: string;
}
export interface CourierDestination {
  detail: CourierCompletionDetail;
  deliveryAddress: CourierDeliveryAddress | null;
}
function addressText(value: unknown, limit: number): string {
  if (typeof value !== 'string' || !value.trim() || value.length > limit * 2) invalid();
  const chars = Array.from(value);
  if (chars.length > limit || chars.some(char => {
    const code = char.codePointAt(0)!;
    return code < 32 || (code >= 127 && code <= 159) || (code >= 0xd800 && code <= 0xdfff);
  })) invalid();
  return value;
}
export function parseCourierDestination(value: unknown, requested: CourierCompletionReference): CourierDestination {
  exact(value, ['detail', 'deliveryAddress']);
  const detail = parseCourierCompletionDetail(value.detail, requested);
  const address = value.deliveryAddress;
  if (detail.state === 'DELIVERED') {
    if (address !== null) invalid();
    return { detail, deliveryAddress: null };
  }
  return { detail, deliveryAddress: parseCourierAddress(address) };
}

/** Minimal Booking address for a single authorized detail read. */
export function parseCourierAddress(address: unknown): CourierDeliveryAddress {
  exact(address, ['addressLine', 'locality', 'administrativeArea']);
  return {
    addressLine: addressText(address.addressLine, 500),
    locality: addressText(address.locality, 160),
    administrativeArea: addressText(address.administrativeArea, 160),
  };
}

export interface CourierCompletionReceipt { operationId: string; targetId: string; committedVersion: 1 | 2; replayed: boolean; recordedAt: string }
export interface CourierPodReservation { podId: string; expiresAt: string; receipt: CourierCompletionReceipt }
export interface CourierAcceptedPod { podId: string; completionVersion: 1; acceptedAt: string; receipt: CourierCompletionReceipt }
export interface CourierCompletedDelivery { detail: CourierCompletionDetail; receipt: CourierCompletionReceipt }
export function validPodContent(value: unknown): value is PodPhotoMetadata {
  try {
    exact(value,['mime','bytes','sha256']);
    return (value.mime === 'image/jpeg' || value.mime === 'image/png') && typeof value.bytes === 'number' && Number.isSafeInteger(value.bytes)
      && value.bytes > 0 && value.bytes <= MAX_POD_PHOTO_BYTES && typeof value.sha256 === 'string' && /^[a-f0-9]{64}$/.test(value.sha256);
  } catch { return false; }
}
function receipt(value: unknown, originalKey: string, target: string, version: 1 | 2): CourierCompletionReceipt {
  exact(value,['operationId','targetId','committedVersion','replayed','recordedAt']);
  if (!deliveryUuid(originalKey) || !deliveryUuid(target) || !deliveryUuid(value.operationId) || value.operationId === originalKey
    || value.targetId !== target || value.committedVersion !== version || typeof value.replayed !== 'boolean' || !completionInstant(value.recordedAt)) invalid();
  return value as unknown as CourierCompletionReceipt;
}
export function parseCourierPodReservation(value: unknown, originalKey: string): CourierPodReservation {
  exact(value,['podId','expiresAt','receipt']);
  if (!deliveryUuid(value.podId) || !completionInstant(value.expiresAt)) invalid();
  const original = receipt(value.receipt,originalKey,value.podId,1);
  if (Date.parse(value.expiresAt) <= Date.parse(original.recordedAt)) invalid();
  return {podId:value.podId,expiresAt:value.expiresAt,receipt:original};
}
export function parseCourierAcceptedPod(value: unknown, originalKey: string, podId: string): CourierAcceptedPod {
  exact(value,['podId','completionVersion','acceptedAt','receipt']);
  if (value.podId !== podId || value.completionVersion !== 1 || !completionInstant(value.acceptedAt)) invalid();
  return {podId,completionVersion:1,acceptedAt:value.acceptedAt,receipt:receipt(value.receipt,originalKey,podId,1)};
}
export function parseCourierCompletedDelivery(value: unknown, originalKey: string, reference: CourierCompletionReference, podId: string): CourierCompletedDelivery {
  exact(value,['detail','receipt']); const detail = parseCourierCompletionDetail(value.detail,reference);
  if (detail.state !== 'DELIVERED' || detail.completionVersion !== 2 || detail.acceptedPodId !== podId || !deliveryUuid(podId)) invalid();
  return {detail,receipt:receipt(value.receipt,originalKey,reference.parcelId,2)};
}

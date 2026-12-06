import * as SecureStore from 'expo-secure-store';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { validCompletionReference, validPodContent, type CourierCompletionReference } from '../../features/delivery/courierDeliveryCompletion';
import type { PodPhotoMetadata } from '../../features/delivery/courierPodPhoto';

type PhotoInput = { fileId: string; content: PodPhotoMetadata };
export type PriorPhotoIntent = { idempotencyKey: string } & ({kind:'RESERVE';input:PhotoInput}|{kind:'UPLOAD';input:PhotoInput & {podId:string}});
export type PendingCourierCompletion = {
  accountId: string; origin: string; reference: CourierCompletionReference; idempotencyKey: string;
  prior?: PriorPhotoIntent;
} & ({ kind: 'STAGING' | 'RESERVE'; input: PhotoInput } | { kind: 'UPLOAD' | 'CLEANUP'; input: PhotoInput & { podId: string } }
  | { kind: 'COMPLETE'; input: { podId: string; delivered: true } });
export interface CourierCompletionStore {
  getPending(): Promise<PendingCourierCompletion | null>;
  setPending(value: PendingCourierCompletion): Promise<void>;
  clearPending(): Promise<void>;
}
export function completionOrigin(value: string): string {
  const parsed = new URL(value);
  if (parsed.protocol !== 'https:' || parsed.username || parsed.password || parsed.search || parsed.hash || parsed.pathname !== '/') throw new Error('COMPLETION_ENDPOINT_INVALID');
  return parsed.origin;
}
export function validPendingCompletion(value: unknown): value is PendingCourierCompletion {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
  const row = value as Record<string, unknown>;
  const hasPrior = Object.hasOwn(row,'prior');
  if (Object.keys(row).length !== (hasPrior?7:6) || typeof row.kind !== 'string' || !deliveryUuid(row.accountId) || !deliveryUuid(row.idempotencyKey) || !validCompletionReference(row.reference)
    || typeof row.origin !== 'string' || row.origin.length > 200) return false;
  try { if (completionOrigin(row.origin) !== row.origin) return false; } catch { return false; }
  if (!row.input || typeof row.input !== 'object' || Array.isArray(row.input)) return false;
  const input = row.input as Record<string, unknown>;
  if (hasPrior) {
    if (!['STAGING','RESERVE'].includes(row.kind) || !row.prior || typeof row.prior !== 'object' || Array.isArray(row.prior)) return false;
    const prior = row.prior as Record<string,unknown>, previous = prior.input as Record<string,unknown>;
    if (Object.keys(prior).length!==3 || !deliveryUuid(prior.idempotencyKey) || prior.idempotencyKey===row.idempotencyKey
      || typeof prior.kind!=='string' || !['RESERVE','UPLOAD'].includes(prior.kind) || !previous || typeof previous!=='object' || Array.isArray(previous)
      || Object.keys(previous).length!==(prior.kind==='RESERVE'?2:3) || !deliveryUuid(previous.fileId) || previous.fileId===input.fileId
      || !validPodContent(previous.content) || prior.kind==='UPLOAD'&&!deliveryUuid(previous.podId)) return false;
  }
  if (row.kind === 'COMPLETE') return Object.keys(input).length === 2 && deliveryUuid(input.podId) && input.delivered === true;
  const photoOnly = row.kind === 'STAGING' || row.kind === 'RESERVE';
  return ['STAGING','RESERVE','UPLOAD','CLEANUP'].includes(String(row.kind)) && Object.keys(input).length === (photoOnly ? 2 : 3)
    && deliveryUuid(input.fileId) && validPodContent(input.content) && (photoOnly || deliveryUuid(input.podId));
}
const KEY = 'argopost.courier.delivery-completion.pending.v1';
async function available() { if (!await SecureStore.isAvailableAsync()) throw new Error('COMPLETION_SECURE_STORAGE_UNAVAILABLE'); }
/** Original finite request only: no credentials, photo bytes, preview URI or server object. */
export class ExpoCourierCompletionStore implements CourierCompletionStore {
  async getPending(): Promise<PendingCourierCompletion | null> {
    await available(); const raw = await SecureStore.getItemAsync(KEY); if (raw === null) return null;
    let value: unknown;
    try { if (raw.length > 1800) throw new Error(); value = JSON.parse(raw); } catch { throw new Error('COMPLETION_PENDING_CORRUPT'); }
    if (!validPendingCompletion(value)) throw new Error('COMPLETION_PENDING_CORRUPT'); return value;
  }
  async setPending(value: PendingCourierCompletion): Promise<void> {
    await available(); if (!validPendingCompletion(value)) throw new Error('COMPLETION_PENDING_INVALID');
    const raw = JSON.stringify(value); if (raw.length > 1800) throw new Error('COMPLETION_PENDING_INVALID');
    await SecureStore.setItemAsync(KEY,raw,{ keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY });
  }
  async clearPending(): Promise<void> { await available(); await SecureStore.deleteItemAsync(KEY); }
}

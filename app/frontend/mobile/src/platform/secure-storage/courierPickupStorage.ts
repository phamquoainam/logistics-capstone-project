import * as Crypto from 'expo-crypto';
import * as SecureStore from 'expo-secure-store';
import { courierOrigin } from '../api/courierOrigin';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { pickupLookup, type PickupLookup, type PickupCommand } from '../../features/pickup/courierPickup';

export interface PickupOwner { accountId: string; origin: string }
export interface PendingPickup extends PickupOwner { stationId: string; lookup: PickupLookup; intent: string }

const digest = (input: unknown) => Crypto.digestStringAsync(Crypto.CryptoDigestAlgorithm.SHA256, JSON.stringify(input));

/** Compare the original selection on explicit retry. No raw label, address, token or server snapshot. */
export async function pickupIntent(command: PickupCommand): Promise<string> {
  switch (command.kind) {
    case 'SCAN': return digest(['SCAN', command.body.shipmentId, command.body.parcelId]);
    case 'COLLECT': return digest(['COLLECT', true, [...command.body.scanIds].sort()]);
    case 'FAIL': return digest(['FAIL', command.body.reason]);
  }
}

function invalid(): never { throw new Error('PICKUP_PENDING_INVALID'); }

function bounded(input: unknown, owner: PickupOwner): PendingPickup {
  if (!input || typeof input !== 'object' || Array.isArray(input) || Object.keys(input).length !== 5) invalid();
  const { accountId, origin, stationId, lookup, intent } = input as Record<string, unknown>;
  if (!deliveryUuid(accountId) || accountId !== owner.accountId || origin !== owner.origin
    || !deliveryUuid(stationId) || typeof intent !== 'string' || !/^[a-f0-9]{64}$/.test(intent)) invalid();
  return { accountId, origin, stationId, lookup: pickupLookup(lookup), intent };
}

async function location(owner: PickupOwner) {
  if (!deliveryUuid(owner.accountId) || courierOrigin(owner.origin) !== owner.origin) invalid();
  if (!await SecureStore.isAvailableAsync()) throw new Error('PICKUP_STORAGE_UNAVAILABLE');
  const suffix = await digest([owner.origin, owner.accountId]);
  if (!/^[a-f0-9]{64}$/.test(suffix)) invalid();
  return 'argopost.courier.pickup.pending.v1.' + suffix;
}

async function read(key: string, owner: PickupOwner) {
  const raw = await SecureStore.getItemAsync(key);
  if (raw === null) return null;
  try {
    if (raw.length > 1500) invalid();
    return bounded(JSON.parse(raw), owner);
  } catch { throw new Error('PICKUP_PENDING_CORRUPT'); }
}

// One serialized compare and write across screens sharing the same Native JS runtime.
let tail = Promise.resolve();
function ordered<T>(work: () => Promise<T>): Promise<T> {
  const result = tail.then(work);
  tail = result.then(() => undefined, () => undefined);
  return result;
}

export function pendingPickup(owner: PickupOwner) {
  const scope = { ...owner };
  return ordered(async () => read(await location(scope), scope));
}

// Serialize admission across both stores in this JS runtime. Only local journal
// work belongs in these callbacks. Network requests must run after the lock exits.
export function reserveQueuedScan<T>(owner: PickupOwner, enqueue: () => Promise<T>) {
  const scope = { ...owner };
  return ordered(async () => {
    if (await read(await location(scope), scope)) throw new Error('PICKUP_RECOVERY_REQUIRED');
    return enqueue();
  });
}

export function savePickup(value: PendingPickup, retry: boolean, beforeCreate: () => Promise<void>) {
  const copy = bounded(value, value);
  const raw = JSON.stringify(copy);
  if (raw.length > 1500) invalid();
  return ordered(async () => {
    const key = await location(copy);
    const existing = await read(key, copy);
    if (retry) {
      if (!existing || JSON.stringify(existing) !== raw) throw new Error('PICKUP_PENDING_CHANGED');
      return;
    }
    if (existing) throw new Error('PICKUP_RECOVERY_REQUIRED');
    await beforeCreate();
    await SecureStore.setItemAsync(key, raw, { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY });
    if (JSON.stringify(await read(key, copy)) !== raw) throw new Error('PICKUP_STORAGE_UNAVAILABLE');
  });
}

export function clearPickup(value: PendingPickup) {
  const copy = bounded(value, value);
  return ordered(async () => {
    const key = await location(copy);
    if (JSON.stringify(await read(key, copy)) !== JSON.stringify(copy)) throw new Error('PICKUP_PENDING_CHANGED');
    await SecureStore.deleteItemAsync(key);
  });
}

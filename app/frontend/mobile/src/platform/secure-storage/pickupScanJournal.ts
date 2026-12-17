import { fromByteArray, toByteArray } from 'base64-js';
import * as Crypto from 'expo-crypto';
import * as SecureStore from 'expo-secure-store';
import { openDatabaseAsync } from 'expo-sqlite';
import type { ScanJournal, ScanEntry } from '../../features/pickup/pickupScanQueue';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { courierOrigin } from '../api/courierOrigin';
import type { PickupOwner } from './courierPickupStorage';

function unavailable(): never { throw new Error('PICKUP_QUEUE_UNAVAILABLE'); }

// SDK 57 Android's fromCombined takes a native ByteArray. Keep the stored
// base64 envelope unchanged and reject malformed encodings before decryption.
function sealedBytes(encoded: string) {
  if (typeof encoded !== 'string' || !encoded || encoded.length % 4 !== 0) unavailable();
  const bytes = toByteArray(encoded);
  if (fromByteArray(bytes) !== encoded) unavailable();
  return bytes;
}

// SQLite only sees a scope digest and authenticated ciphertext. Take the writer
// lock before key creation so a concurrent connection cannot replace a key.
async function change<T>(owner: PickupOwner, work: (rows: ScanEntry[]) => T) {
  const { accountId, origin } = owner;
  if (!deliveryUuid(accountId) || courierOrigin(origin) !== origin || !await SecureStore.isAvailableAsync()) unavailable();
  const scope = await Crypto.digestStringAsync(Crypto.CryptoDigestAlgorithm.SHA256, JSON.stringify([origin, accountId]));
  if (!/^[a-f0-9]{64}$/.test(scope)) unavailable();
  const location = 'argopost.pickup.scans.v1.' + scope;
  const additionalData = new TextEncoder().encode(location);
  const db = await openDatabaseAsync('courier-pickup-v1.db', { useNewConnection: true });
  let result!: T;
  try {
    await db.execAsync('CREATE TABLE IF NOT EXISTS scans (scope TEXT PRIMARY KEY NOT NULL, sealed TEXT)');
    await db.withExclusiveTransactionAsync(async tx => {
      const inserted = await tx.runAsync('INSERT OR IGNORE INTO scans(scope) VALUES (?)', scope);
      const row = await tx.getFirstAsync<{ sealed: string | null }>('SELECT sealed FROM scans WHERE scope=?', scope);
      if (!row || (!inserted.changes && !row.sealed)) unavailable();
      let secret = await SecureStore.getItemAsync(location);
      if (secret === null) {
        if (row.sealed !== null) unavailable();
        secret = await (await Crypto.AESEncryptionKey.generate(Crypto.AESKeySize.AES256)).encoded('base64');
        await SecureStore.setItemAsync(location, secret, { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY });
        if (secret !== await SecureStore.getItemAsync(location)) unavailable();
      }
      const key = await Crypto.AESEncryptionKey.import(secret, 'base64');
      const before = row.sealed === null ? '[]' : new TextDecoder().decode(
        await Crypto.aesDecryptAsync(Crypto.AESSealedData.fromCombined(sealedBytes(row.sealed)), key, { additionalData }));
      const rows = JSON.parse(before);
      result = work(rows);
      const after = JSON.stringify(rows);
      if (row.sealed && before === after) return;
      const sealed = await Crypto.aesEncryptAsync(new TextEncoder().encode(after), key, { additionalData });
      const saved = await tx.runAsync('UPDATE scans SET sealed=? WHERE scope=?', await sealed.combined('base64'), scope);
      if (saved.changes !== 1) unavailable();
    });
    return result;
  } finally { await db.closeAsync(); }
}

let tail = Promise.resolve();
export const pickupScanJournal: ScanJournal = {
  change(owner, work) {
    const scope = { ...owner };
    const result = tail.then(() => change(scope, work));
    tail = result.then(() => undefined, () => undefined);
    return result;
  },
};

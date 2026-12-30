import { fromByteArray, toByteArray } from 'base64-js';
import * as Crypto from 'expo-crypto';
import * as SecureStore from 'expo-secure-store';
import { openDatabaseAsync } from 'expo-sqlite';

type Partition = { kind: 'PICKUP_SCAN'; origin: string; accountId: string }
  | { kind: 'COD_RECEIPT' | 'DELIVERY_RECEIPT'; origin: string; accountId: string; siteId: string };

function unavailable(cod: boolean): never { throw new Error(cod ? 'COD_STORAGE_UNAVAILABLE' : 'PICKUP_QUEUE_UNAVAILABLE'); }

// SDK 57 Android's fromCombined takes a native ByteArray. Keep the stored
// base64 envelope unchanged and reject malformed encodings before decryption.
function sealedBytes(encoded: string, cod: boolean) {
  if (typeof encoded !== 'string' || !encoded || encoded.length % 4 !== 0) unavailable(cod);
  const bytes = toByteArray(encoded);
  if (fromByteArray(bytes) !== encoded) unavailable(cod);
  return bytes;
}

// SQLite only sees a scope digest and authenticated ciphertext. Take the writer
// lock before key creation so a concurrent connection cannot replace a key.
export async function encryptedCourierRows<Row, T>(owner: Partition, work: (rows: Row[]) => T, inspect = false) {
  const { accountId, origin } = owner;
  const cod = owner.kind !== 'PICKUP_SCAN';
  const delivery = owner.kind === 'DELIVERY_RECEIPT';
  if (!await SecureStore.isAvailableAsync()) unavailable(cod);
  const keys = cod ? [origin, accountId, owner.siteId] : [origin, accountId];
  const table = cod ? 'originals' : 'scans';
  const scope = await Crypto.digestStringAsync(Crypto.CryptoDigestAlgorithm.SHA256, JSON.stringify(keys));
  if (!/^[a-f0-9]{64}$/.test(scope)) unavailable(cod);
  const location = (delivery ? 'argopost.delivery.receipt.v1.'
    : cod ? 'argopost.cod.receipt.v1.' : 'argopost.pickup.scans.v1.') + scope;
  const additionalData = new TextEncoder().encode(location);
  const db = await openDatabaseAsync(delivery ? 'courier-delivery-receipts-v1.db'
    : cod ? 'courier-cod-receipts-v1.db' : 'courier-pickup-v1.db', { useNewConnection: true });
  let result!: T;
  try {
    await db.execAsync(`CREATE TABLE IF NOT EXISTS ${table} (scope TEXT PRIMARY KEY NOT NULL, sealed TEXT)`);
    await db.withExclusiveTransactionAsync(async tx => {
      const inserted = inspect ? { changes: 0 } : await tx.runAsync(`INSERT OR IGNORE INTO ${table}(scope) VALUES (?)`, scope);
      const row = await tx.getFirstAsync<{ sealed: string | null }>(`SELECT sealed FROM ${table} WHERE scope=?`, scope);
      let secret = await SecureStore.getItemAsync(location);
      if (inspect && !row && secret === null) {
        result = work([]);
        return;
      }
      if (!row || (!inserted.changes && !row.sealed)) unavailable(cod);
      // Losing ciphertext must not authorize a fresh scan or collection.
      if (inserted.changes && secret !== null) unavailable(cod);
      if (secret === null) {
        if (row.sealed !== null) unavailable(cod);
        secret = await (await Crypto.AESEncryptionKey.generate(Crypto.AESKeySize.AES256)).encoded('base64');
      }
      const key = await Crypto.AESEncryptionKey.import(secret, 'base64');
      const before = row.sealed === null ? '[]' : new TextDecoder().decode(
        await Crypto.aesDecryptAsync(Crypto.AESSealedData.fromCombined(sealedBytes(row.sealed, cod)), key, { additionalData }));
      const rows = JSON.parse(before);
      if (!Array.isArray(rows)) unavailable(cod);
      result = work(rows);
      const after = JSON.stringify(rows);
      if (row.sealed && before === after) return;
      if (inspect) unavailable(cod);
      const sealed = await Crypto.aesEncryptAsync(new TextEncoder().encode(after), key, { additionalData });
      const saved = await tx.runAsync(`UPDATE ${table} SET sealed=? WHERE scope=?`, await sealed.combined('base64'), scope);
      if (saved.changes !== 1) unavailable(cod);
      // Keep the exclusive lock until the first key is durable. A rejected
      // operation or failed SQL update must not create a key without a row.
      if (inserted.changes) {
        await SecureStore.setItemAsync(location, secret, { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY });
        if (secret !== await SecureStore.getItemAsync(location)) unavailable(cod);
      }
    });
    return result;
  } finally { await db.closeAsync(); }
}

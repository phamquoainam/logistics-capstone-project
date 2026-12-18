import * as Crypto from 'expo-crypto';
import { encryptedCourierRows } from './encryptedCourierRows';
import { courierOrigin } from '../api/courierOrigin';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { codWireBinding } from '../../features/delivery/courierCodCollection';
import type { CodOriginal, CodPartition, CodReceiptStore } from '../../features/delivery/courierCodReceiptStore';

let tail = Promise.resolve();
function change<T>(owner: CodPartition, work: (rows: CodOriginal[]) => T, inspect = false): Promise<T> {
  const { origin, courierId, siteId } = owner;
  const result = tail.then(async () => {
    try {
      if (!deliveryUuid(courierId) || !deliveryUuid(siteId) || courierOrigin(origin) !== origin)
        throw new Error();
      return await encryptedCourierRows<CodOriginal, T>(
        { kind: 'COD_RECEIPT', accountId: courierId, origin, siteId }, rows => {
          const shipments = new Set<string>();
          for (const row of rows) {
            const { original } = codWireBinding(row);
            if (JSON.stringify(original) !== JSON.stringify(row) || shipments.has(row.shipmentId)) throw new Error();
            shipments.add(row.shipmentId);
          }
          return work(rows);
        }, inspect);
    } catch (error) {
      if (error instanceof Error && error.message === 'COD_RECEIPT_REQUIRED') throw error;
      throw new Error('COD_STORAGE_UNAVAILABLE');
    }
  });
  tail = result.then(() => undefined, () => undefined);
  return result;
}

// The journal validates canonical field order before either side of this comparison.
async function fingerprint(row: CodOriginal) {
  try {
    const hash = await Crypto.digestStringAsync(Crypto.CryptoDigestAlgorithm.SHA256, JSON.stringify(row));
    if (/^[a-f0-9]{64}$/i.test(hash)) return hash;
  } catch { /* Never expose native storage or payload details. */ }
  throw new Error('COD_STORAGE_UNAVAILABLE');
}

export const courierCodJournal: CodReceiptStore = {
  async pending(owner) {
    const saved = await change(owner, rows => rows, true);
    return Promise.all(saved.map(async row => ({ shipmentId: row.shipmentId, fingerprint: await fingerprint(row) })));
  },
  reserve(owner, request) {
    const { original } = codWireBinding(request);
    return change(owner, rows => {
      if (rows.some(row => row.shipmentId === original.shipmentId
        || row.headers['Idempotency-Key'] === original.headers['Idempotency-Key']))
        throw new Error('COD_RECEIPT_REQUIRED');
      rows.push(original);
    });
  },
  async find(owner, shipmentId, expected) {
    const original = await change(owner, rows => {
      const saved = shipmentId === undefined
        ? (rows.length === 1 ? rows[0] : undefined)
        : rows.find(row => row.shipmentId === shipmentId);
      return saved ? codWireBinding(saved).original : null;
    });
    if (original && expected !== undefined && await fingerprint(original) !== expected) return null;
    return original;
  },
  clearMatched(owner, request) {
    const { original } = codWireBinding(request);
    return change(owner, rows => {
      const index = rows.findIndex(row => row.shipmentId === original.shipmentId);
      if (index === -1) return;
      if (JSON.stringify(rows[index]) !== JSON.stringify(original)) throw new Error('COD_RECEIPT_REQUIRED');
      rows.splice(index, 1);
    });
  },
};

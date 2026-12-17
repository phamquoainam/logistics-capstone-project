import type { originalCodRequest } from './courierCodCollection';

export type CodPartition = Readonly<{ origin: string; courierId: string; siteId: string }>;
export type CodOriginal = ReturnType<typeof originalCodRequest>;

/** Only an online command's exact wire envelope. No token, image, delivery state or retry queue. */
export interface CodReceiptStore {
  pending(owner: CodPartition): Promise<readonly Pick<CodOriginal, 'shipmentId' | 'headers'>[]>;
  reserve(owner: CodPartition, request: CodOriginal): Promise<void>;
  /** Omit the shipment only when the partition contains a single unresolved command. */
  find(owner: CodPartition, shipmentId?: string): Promise<CodOriginal | null>;
  clearMatched(owner: CodPartition, original: CodOriginal): Promise<void>;
}

import type { originalCodRequest } from './courierCodCollection';

export type CodPartition = Readonly<{ origin: string; courierId: string; siteId: string }>;
export type CodOriginal = ReturnType<typeof originalCodRequest>;

/** Only an online command's exact wire envelope. No token, image, delivery state or retry queue. */
export interface CodReceiptStore {
  /** In-memory only. Bind the complete wire command without retaining its plaintext in the list. */
  pending(owner: CodPartition): Promise<readonly { shipmentId: string; fingerprint: string }[]>;
  reserve(owner: CodPartition, request: CodOriginal): Promise<void>;
  /** Omit the shipment only when the partition contains a single unresolved command. */
  find(owner: CodPartition, shipmentId?: string, fingerprint?: string): Promise<CodOriginal | null>;
  clearMatched(owner: CodPartition, original: CodOriginal): Promise<void>;
}

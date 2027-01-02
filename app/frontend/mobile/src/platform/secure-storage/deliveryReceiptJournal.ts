import { encryptedCourierRows } from './encryptedCourierRows';
import { courierOrigin } from '../api/courierOrigin';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import type { CodPartition } from '../../features/delivery/courierCodReceiptStore';
import type { FailureCommand } from '../../features/delivery/courierFailureReport';
import type { HandbackCommand, HandbackRequestCommand } from '../../features/returns/courierHandbacks';
import type { CorrectionCommand, HolderStatement, remittanceCommands } from '../../features/delivery/courierRemittanceSubmission';
import type { reviewCourierRemittance } from '../../features/delivery/courierRemittanceReview';

type Quote = Awaited<ReturnType<ReturnType<typeof remittanceCommands>['review']>>;
type ReceiptRow =
  | { kind: 'failure'; original: FailureCommand }
  | { kind: 'request'; original: HandbackRequestCommand }
  | { kind: 'confirmation'; original: HandbackCommand }
  | { kind: 'fund'; original: { key: string; quote: Quote; entries: Parameters<typeof reviewCourierRemittance>[2] };
      holders: HolderStatement[]; corrections?: CorrectionCommand[] };

// Only original lookup inputs survive. No access token, photo or cached result.
export type DeliveryJournal = <T>(owner: CodPartition, work: (rows: ReceiptRow[]) => T, inspect?: boolean) => Promise<T>;
let tail = Promise.resolve();
export const deliveryReceiptJournal: DeliveryJournal = <T>(owner: CodPartition, work: (rows: ReceiptRow[]) => T, inspect = false) => {
  const { origin, courierId, siteId } = owner;
  const result = tail.then(async () => {
    if (!deliveryUuid(siteId) || !deliveryUuid(courierId) || courierOrigin(origin) !== origin)
      throw new Error('DELIVERY_STORAGE_UNAVAILABLE');
    return encryptedCourierRows<ReceiptRow, T>({ kind: 'DELIVERY_RECEIPT', accountId: courierId, origin, siteId }, rows => {
      const keys = new Set<string>();
      for (const row of rows) {
        if (!['failure', 'request', 'confirmation', 'fund'].includes(row.kind)
          || !deliveryUuid(row.original.key) || keys.has(row.original.key))
          throw new Error('DELIVERY_STORAGE_UNAVAILABLE');
        keys.add(row.original.key);
      }
      return work(rows);
    }, inspect);
  });
  tail = result.then(() => undefined, () => undefined);
  return result;
};

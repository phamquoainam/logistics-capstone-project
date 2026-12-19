import { encryptedCourierRows } from './encryptedCourierRows';
import type { ScanJournal, ScanEntry } from '../../features/pickup/pickupScanQueue';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { courierOrigin } from '../api/courierOrigin';
import type { PickupOwner } from './courierPickupStorage';

async function change<T>(owner: PickupOwner, work: (rows: ScanEntry[]) => T) {
  const { origin, accountId } = owner;
  if (!deliveryUuid(accountId) || courierOrigin(origin) !== origin) throw new Error('PICKUP_QUEUE_UNAVAILABLE');
  return encryptedCourierRows({ kind: 'PICKUP_SCAN', origin, accountId }, work);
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

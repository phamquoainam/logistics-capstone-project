import { deliveryUuid } from './courierDeliveryAssignments';
import { fields, inShift, remittanceBody, type ReceiptLookup } from './courierRemittanceHistory';
import { releaseVersion } from './courierDeliveryRelease';
import { remittanceWindow, selectionRequest, type RemittanceShift } from './courierRemittanceSelection';

export type Holder = 'COURIER' | 'CASHIER' | 'UNKNOWN';
type Context = { courierId: string; stationId: string; shift: RemittanceShift };
export type HolderStatement = Readonly<Context & { origin: string; requestId: string; collectionId: string; holder: Holder; key: string }>;
type Post = (station: string, path: string, body: string, key?: string) => Promise<unknown>;

function invalid(): never { throw new Error('REMITTANCE_INVALID'); }

function revision({ stationId, courierId, shift }: Context) {
  if (!deliveryUuid(courierId) || !shift) invalid();
  selectionRequest(stationId, { shift, after: null });
  const { shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion } = shift;
  return { shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion };
}

export function remittanceCommands(origin: string, post: Post) {
  return {
    async review(context: Context, ids: readonly string[]) {
      const ref = revision(context);
      const collectionIds = [...ids];
      if (!collectionIds.length || !collectionIds.every(deliveryUuid)
        || new Set(collectionIds).size !== collectionIds.length) invalid();
      const { stationId, courierId, shift } = context;
      const value = await post(stationId, '/review', JSON.stringify({ ...ref, collectionIds }));
      fields(value, [...Object.keys(ref), 'cashierOpened', 'submitAuthorized', 'items']);
      if (Object.entries(ref).some(([name, v]) => value[name] !== v)
        || value.cashierOpened !== true || value.submitAuthorized !== true || !Array.isArray(value.items)) invalid();
      const scope = { stationId, courierId, ...ref };
      const remaining = new Set(collectionIds);
      let total = 0;
      const items = value.items.map(row => {
        fields(row, ['collectionId', 'assignmentVersion', 'dueVnd']);
        const { collectionId, assignmentVersion, dueVnd } = row;
        if (!deliveryUuid(collectionId) || !remaining.delete(collectionId) || !releaseVersion(assignmentVersion)
          || typeof dueVnd !== 'number' || !Number.isSafeInteger(dueVnd) || dueVnd <= 0) invalid();
        total += dueVnd;
        return Object.freeze({ collectionId, assignmentVersion, dueVnd });
      });
      if (remaining.size || !Number.isSafeInteger(total)) invalid();
      return Object.freeze({ ...scope, startsAt: shift.startsAt, endsAt: shift.endsAt,
        cashierOpened: true, submitAuthorized: true, items: Object.freeze(items) });
    },
    async submit({ bound, reader, key }: ReceiptLookup) {
      if (reader.origin !== origin) invalid();
      const original = bound(reader, key);
      const value = await post(reader.stationId, '', remittanceBody(original, reader, key), key);
      fields(value, ['requestId']);
      if (!deliveryUuid(value.requestId) || bound(reader, key) !== original) invalid();
      return value.requestId;
    },
    async holder(statement: HolderStatement, action: 'declare' | 'receipt') {
      const { key, stationId, requestId, collectionId, holder } = statement;
      if (statement.origin !== origin || !deliveryUuid(key) || !deliveryUuid(requestId) || !deliveryUuid(collectionId)
        || !['COURIER', 'CASHIER', 'UNKNOWN'].includes(holder) || !['declare', 'receipt'].includes(action)) invalid();
      const body = JSON.stringify({ ...revision(statement), requestId, collectionId, holder });
      const window = remittanceWindow(statement.shift);
      if (!window) invalid();
      const value = await post(stationId, action === 'declare' ? '/holder' : '/holder/receipt', body, key);
      fields(value, ['receiptId', 'holder', 'recordedAt']);
      if (value.holder !== holder || !deliveryUuid(value.receiptId)
        || typeof value.recordedAt !== 'string') invalid();
      inShift(value.recordedAt, window);
      return Object.freeze({ receiptId: value.receiptId, holder, recordedAt: value.recordedAt });
    },
  };
}

import { CustomerApiError } from './client';
import { financeUuid } from './finance-charges-data';
import { instant } from './cashier-journal-data';
import { shape } from './reconciliation-data';

export type Correction = Readonly<{
  caseId: string; caseRevision: 1; collectionId: string; differenceVnd: number;
  step: 'ACCEPT_SHORTAGE' | 'ISSUE_EXCESS';
}>;

export function correctionOffer(caseId: string, value: unknown): Correction {
  if (!financeUuid(caseId) || !shape(value, 'caseId caseRevision collectionId differenceVnd step')
      || value.caseId !== caseId || value.caseRevision !== 1 || !financeUuid(value.collectionId)
      || typeof value.differenceVnd !== 'number' || !Number.isSafeInteger(value.differenceVnd) || value.differenceVnd < 1
      || (value.step !== 'ACCEPT_SHORTAGE' && value.step !== 'ISSUE_EXCESS')) throw new CustomerApiError('RESPONSE_INVALID');
  return Object.freeze({ caseId, caseRevision: 1, collectionId: value.collectionId,
    step: value.step, differenceVnd: value.differenceVnd });
}

export function correctionReceipt(original: Correction, value: unknown) {
  if (!shape(value, 'item receiptId recordedAt') || !financeUuid(value.receiptId)
      || typeof value.recordedAt !== 'string' || !instant(value.recordedAt)) throw new CustomerApiError('RESPONSE_INVALID');
  const item = correctionOffer(original.caseId, value.item);
  if (item.collectionId !== original.collectionId || item.step !== original.step || item.differenceVnd !== original.differenceVnd)
    throw new CustomerApiError('RESPONSE_INVALID');
  return { item, receiptId: value.receiptId, recordedAt: value.recordedAt };
}

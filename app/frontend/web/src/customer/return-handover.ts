export type ReturnSelection = { returnId: string; returnVersion: number; shipmentId: string; stationId: string; stationVersion: number; parcelIds: string[] };
export type ReturnLookup = { accountId: string; returnId: string; shipmentId: string; parcelIds: readonly string[] };
export type ReturnHandoverCommand = { owner: ReturnLookup; selected: ReturnSelection; key: string; sourceDigest: string };
export type StationReturnCommand = ReturnHandoverCommand & { confirmationId: string };
export const stationReturnsEnabled = import.meta.env?.VITE_RETURN_HANDOVER_ENABLED === 'true'
  && import.meta.env?.VITE_PORTAL_MODE !== 'customer' && typeof window !== 'undefined'
  && window.location.protocol === 'https:' && ['127.0.0.1', 'localhost'].includes(window.location.hostname);
export type ReturnStage = 'AVAILABLE' | 'RECIPIENT_CONFIRMED' | 'RETURNED';
export type ReturnApprovalSelection = { accountId: string; stationId: string; returnId: string };
export type ReturnApprovalCommand = ReturnApprovalSelection & { key: string };
export type ReturnApprovalView = { returnId: string; returnVersion: 1 | 2; status: 'REQUESTED' | 'APPROVED'; receiptId: string | null; decidedAt: string | null };
export type ReturnCurrent = ReturnSelection & { sourceDigest: string; confirmationId: string | null; handoverReceiptId: string | null; stage: ReturnStage; canConfirmRecipient: boolean; canCompleteHandover: boolean };
export type ReturnHandoverReceipt = ReturnSelection & { confirmationId: string; confirmedAt: string; handoverReceiptId: string | null; handedOverAt: string | null; stage: Exclude<ReturnStage, 'AVAILABLE'> };
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const id = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const version = (v: unknown): v is number => Number.isSafeInteger(v) && (v as number) > 0 && (v as number) <= Number.MAX_SAFE_INTEGER;
const time = (v: unknown): v is string => typeof v === 'string' && v.endsWith('Z') && Number.isFinite(Date.parse(v));
const same = (a: readonly string[], b: readonly string[]) => a.length === b.length && [...a].sort().join() === [...b].sort().join();
const fail = (): never => { throw Error('RETURN_RESPONSE_INVALID'); };
export function parseReturnApproval(value: unknown, returnId: string): ReturnApprovalView {
  if (!object(value) || Object.keys(value).length !== 5 || !['returnId','returnVersion','status','receiptId','decidedAt'].every(k => Object.hasOwn(value,k))
      || !id(returnId) || value.returnId !== returnId) return fail();
  if (value.status === 'REQUESTED' && value.returnVersion === 1 && value.receiptId === null && value.decidedAt === null
      || value.status === 'APPROVED' && value.returnVersion === 2 && id(value.receiptId) && time(value.decidedAt)) return value as ReturnApprovalView;
  return fail();
}
export function validReturnLookup(v: ReturnLookup): boolean {
  return !!v && [v.accountId, v.returnId, v.shipmentId].every(id) && Array.isArray(v.parcelIds)
    && v.parcelIds.length > 0 && v.parcelIds.every(id) && new Set(v.parcelIds).size === v.parcelIds.length;
}
function selection(v: Record<string, unknown>, expected: ReturnLookup): ReturnSelection {
  if (!validReturnLookup(expected) || v.returnId !== expected.returnId || v.shipmentId !== expected.shipmentId
      || v.returnVersion !== 2 || !id(v.stationId) || !version(v.stationVersion) || !Array.isArray(v.parcelIds)
      || !v.parcelIds.every(id) || new Set(v.parcelIds).size !== v.parcelIds.length || !same(v.parcelIds, expected.parcelIds)) fail();
  return { returnId: expected.returnId, returnVersion: 2, shipmentId: expected.shipmentId,
    stationId: v.stationId as string, stationVersion: v.stationVersion as number, parcelIds: [...v.parcelIds as string[]] };
}
export function validReturnCommand(c: ReturnHandoverCommand): boolean {
  if (!c || !validReturnLookup(c.owner) || !id(c.key) || !/^[a-f0-9]{64}$/.test(c.sourceDigest)) return false;
  try { selection(c.selected, c.owner); return true; } catch { return false; }
}
export function parseReturnHandover(value: unknown, expected: ReturnLookup, receipt: false): ReturnCurrent;
export function parseReturnHandover(value: unknown, expected: ReturnLookup, receipt: true): ReturnHandoverReceipt;
export function parseReturnHandover(value: unknown, expected: ReturnLookup, receipt: boolean): ReturnCurrent | ReturnHandoverReceipt {
  if (!object(value)) return fail();
  const base = ['returnId', 'returnVersion', 'shipmentId', 'stationId', 'stationVersion', 'parcelIds', 'confirmationId', 'handoverReceiptId', 'stage'];
  const fields = [...base, ...(receipt ? ['confirmedAt', 'handedOverAt'] : ['sourceDigest', 'canConfirmRecipient', 'canCompleteHandover'])];
  if (fields.length !== Object.keys(value).length || !fields.every(k => Object.hasOwn(value, k))) return fail();
  const selected = selection(value, expected);
  if (!['AVAILABLE', 'RECIPIENT_CONFIRMED', 'RETURNED'].includes(String(value.stage))
      || (value.stage === 'AVAILABLE' ? value.confirmationId !== null : !id(value.confirmationId))
      || (value.stage === 'RETURNED' ? !id(value.handoverReceiptId) : value.handoverReceiptId !== null)) return fail();
  if (receipt) {
    if (value.stage === 'AVAILABLE' || !time(value.confirmedAt)
        || (value.stage === 'RETURNED' ? !time(value.handedOverAt) || Date.parse(value.handedOverAt) < Date.parse(value.confirmedAt) : value.handedOverAt !== null)) return fail();
    return { ...selected, confirmationId: value.confirmationId as string, confirmedAt: value.confirmedAt,
      handoverReceiptId: value.handoverReceiptId as string | null, handedOverAt: value.handedOverAt as string | null, stage: value.stage as ReturnHandoverReceipt['stage'] };
  }
  if (typeof value.sourceDigest !== 'string' || !/^[a-f0-9]{64}$/.test(value.sourceDigest)
      || typeof value.canConfirmRecipient !== 'boolean' || typeof value.canCompleteHandover !== 'boolean'
      || value.canConfirmRecipient && value.stage !== 'AVAILABLE'
      || value.canCompleteHandover && value.stage !== 'RECIPIENT_CONFIRMED') return fail();
  return { ...selected, sourceDigest: value.sourceDigest, confirmationId: value.confirmationId as string | null,
    handoverReceiptId: value.handoverReceiptId as string | null, stage: value.stage as ReturnStage,
    canConfirmRecipient: value.canConfirmRecipient, canCompleteHandover: value.canCompleteHandover };
}

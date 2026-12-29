import { CustomerApiError } from './client';

export type FinanceCharge = {
  id: string; ownerType: 'PERSONAL' | 'BUSINESS'; organizationId: string | null; facilityId: string | null;
  shipmentId: string; quoteId: string; amountVnd: number; currency: 'VND'; state: 'UNPAID'; payer: 'SENDER';
  method: 'CASH_ON_HANDOVER'; policyVersion: string; createdAt: string;
};
export type FinanceChargePage = { items: FinanceCharge[]; nextCursor: string | null };
type FreightBalance = { paidVnd: number; deductedVnd: number; reservedVnd: number; releasedVnd: number; outstandingVnd: number };
export type FinanceChargeDetail = { balance?: FreightBalance; charge: FinanceCharge; booking: {
  shipmentCode: string; quoteId: string; tariffVersion: string; contractId: string | null; contractVersion: number | null;
  feeLines: { parcelNumber: number; actualGrams: number; chargeableGrams: number; feeVnd: number }[];
  totalVnd: number; taxTreatment: 'SIMULATION_NOT_TAX_INVOICE';
} };
export type FinanceChargeFilter = { shipmentId?: string; ownerType?: 'PERSONAL' | 'BUSINESS'; state?: 'UNPAID'; from?: string; until?: string; size: number };
export type FinanceChargesClient = {
  list: (filter: FinanceChargeFilter, cursor?: string) => Promise<FinanceChargePage>;
  get: (id: string) => Promise<FinanceChargeDetail>;
};
const invalid = () => new CustomerApiError('RESPONSE_INVALID');
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
export const financeUuid = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const positive = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v > 0;
const text = (v: unknown, max = 80): v is string => typeof v === 'string' && !!v.trim() && v.length <= max && !/[\u0000-\u001f\u007f]/.test(v);
const exact = (v: Record<string, unknown>, keys: string[]) => Object.keys(v).length === keys.length && keys.every(k => Object.hasOwn(v, k));
export function financeCharge(v: unknown): FinanceCharge {
  if (!object(v) || !exact(v, ['id', 'ownerType', 'organizationId', 'facilityId', 'shipmentId', 'quoteId', 'amountVnd', 'currency', 'state', 'payer', 'method', 'policyVersion', 'createdAt'])
    || !financeUuid(v.id) || !financeUuid(v.shipmentId) || !financeUuid(v.quoteId) || !positive(v.amountVnd)
    || !['PERSONAL', 'BUSINESS'].includes(String(v.ownerType)) || v.currency !== 'VND' || v.state !== 'UNPAID'
    || v.payer !== 'SENDER' || v.method !== 'CASH_ON_HANDOVER' || typeof v.createdAt !== 'string' || !v.createdAt.endsWith('Z') || !Number.isFinite(Date.parse(v.createdAt))
    || (v.ownerType === 'PERSONAL' ? v.organizationId !== null || v.facilityId !== null || v.policyVersion !== 'BR13-LOCAL-PILOT-01'
      : !financeUuid(v.organizationId) || v.facilityId !== null && !financeUuid(v.facilityId) || v.policyVersion !== 'BR13-BUSINESS-LOCAL-01')) throw invalid();
  return v as FinanceCharge;
}
export function financeChargePage(v: unknown, size: number): FinanceChargePage {
  if (!object(v) || !exact(v, ['items', 'nextCursor']) || !Array.isArray(v.items) || v.items.length > size
    || v.nextCursor !== null && (typeof v.nextCursor !== 'string' || !/^[A-Za-z0-9_-]{1,512}$/.test(v.nextCursor) || v.items.length !== size)) throw invalid();
  const items = v.items.map(financeCharge);
  if (new Set(items.map(c => c.id)).size !== items.length) throw invalid();
  return { items, nextCursor: v.nextCursor as string | null };
}
export function financeChargeDetail(v: unknown, id: string): FinanceChargeDetail {
  if (!object(v) || !exact(v, Object.hasOwn(v, 'balance') ? ['charge', 'booking', 'balance'] : ['charge', 'booking']) || !object(v.booking)) throw invalid();
  const charge = financeCharge(v.charge), booking = v.booking;
  if (charge.id !== id || !exact(booking, ['shipmentCode', 'quoteId', 'tariffVersion', 'contractId', 'contractVersion', 'feeLines', 'totalVnd', 'taxTreatment'])
    || !text(booking.shipmentCode) || booking.quoteId !== charge.quoteId || !text(booking.tariffVersion)
    || booking.totalVnd !== charge.amountVnd || booking.taxTreatment !== 'SIMULATION_NOT_TAX_INVOICE'
    || (charge.ownerType === 'PERSONAL' ? booking.contractId !== null || booking.contractVersion !== null : !financeUuid(booking.contractId) || !positive(booking.contractVersion))
    || !Array.isArray(booking.feeLines) || !booking.feeLines.length || booking.feeLines.length > 100) throw invalid();
  let total = 0;
  for (const [index, line] of booking.feeLines.entries()) {
    if (!object(line) || !exact(line, ['parcelNumber', 'actualGrams', 'chargeableGrams', 'feeVnd']) || line.parcelNumber !== index + 1
      || !positive(line.actualGrams) || !positive(line.chargeableGrams) || line.chargeableGrams < line.actualGrams || !positive(line.feeVnd)) throw invalid();
    total += line.feeVnd;
    if (!Number.isSafeInteger(total)) throw invalid();
  }
  if (total !== charge.amountVnd) throw invalid();
  const detail = { charge, booking: booking as FinanceChargeDetail['booking'] };
  if (!Object.hasOwn(v, 'balance') || v.balance === null) return detail;
  const b = v.balance;
  if (!object(b) || !exact(b, ['paidVnd', 'deductedVnd', 'reservedVnd', 'releasedVnd', 'outstandingVnd'])
    || !Object.values(b).every(amount => amount === 0 || positive(amount))) throw invalid();
  const balance = b as FreightBalance;
  if (balance.paidVnd + balance.deductedVnd + balance.releasedVnd + balance.outstandingVnd !== total
    || balance.reservedVnd > balance.outstandingVnd || balance.releasedVnd && balance.releasedVnd !== total) throw invalid();
  return { ...detail, balance };
}
/** Locators and filters only: the server always reapplies current Identity grants before paging. */
export function financeChargeQuery(filter: FinanceChargeFilter, cursor?: string): string {
  const bad = () => new CustomerApiError('VALIDATION_FAILED');
  if (!Number.isInteger(filter.size) || filter.size < 1 || filter.size > 100 || Object.keys(filter).some(k => !['shipmentId', 'ownerType', 'state', 'from', 'until', 'size'].includes(k))
    || filter.shipmentId !== undefined && !financeUuid(filter.shipmentId) || filter.ownerType !== undefined && !['PERSONAL', 'BUSINESS'].includes(filter.ownerType)
    || filter.state !== undefined && filter.state !== 'UNPAID' || cursor !== undefined && !/^[A-Za-z0-9_-]{1,512}$/.test(cursor)) throw bad();
  for (const at of [filter.from, filter.until]) if (at !== undefined && (!at.endsWith('Z') || !Number.isFinite(Date.parse(at)))) throw bad();
  if (filter.from && filter.until && Date.parse(filter.from) >= Date.parse(filter.until)) throw bad();
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(filter)) if (value !== undefined) query.set(key, String(value));
  if (cursor !== undefined) query.set('cursor', cursor);
  return query.toString();
}

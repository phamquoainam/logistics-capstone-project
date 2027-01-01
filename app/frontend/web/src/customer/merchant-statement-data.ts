import { CustomerApiError } from './client';
import { financeUuid } from './finance-charges-data';

const payments = ['NOT_REQUIRED', 'APPROVED', 'AWAITING_RESULT', 'FAILED', 'PAID'] as const;
type Payment = typeof payments[number];
export type StatementSummary = Readonly<{
  organization: string | null; settlement: string; businessDate: string;
  grossVnd: string; deductionsVnd: string; netVnd: string; payment: Payment;
}>;
type Item = Readonly<{ reference: string; amountVnd: string }>;
export type StatementDetail = Readonly<{
  summary: StatementSummary; shipments: readonly Item[]; deductions: readonly Item[];
}>;
export type ShipmentCod = Readonly<{
  organization: string | null; shipment: string; amountVnd: string; collected: boolean; remitted: boolean;
  reconciliation: 'MATCHED' | 'HOLD' | 'CANCELLED' | null; settlement: string | null; businessDate: string | null; payment: Payment | null;
}>;

function malformed(): never { throw new CustomerApiError('RESPONSE_INVALID'); }
function fields(value: unknown, keys: string[]): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}
function vnd(value: unknown): value is string {
  return typeof value === 'string' && /^(0|[1-9][0-9]{0,18})$/.test(value) && BigInt(value) <= 9223372036854775807n;
}
function day(value: unknown): value is string {
  if (typeof value !== 'string' || !/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value) || value.startsWith('0000')) return false;
  const date = new Date(value + 'T00:00:00Z');
  return Number.isFinite(date.valueOf()) && date.toISOString().slice(0, 10) === value;
}

export function shipmentCod(value: unknown, organization: string | null, shipment: string): ShipmentCod {
  if (!fields(value, ['organization', 'shipment', 'amountVnd', 'collected', 'remitted', 'reconciliation', 'settlement', 'businessDate', 'payment'])
      || (organization !== null && !financeUuid(organization)) || value.organization !== organization || !financeUuid(shipment) || value.shipment !== shipment
      || !vnd(value.amountVnd) || value.amountVnd === '0'
      || typeof value.collected !== 'boolean' || typeof value.remitted !== 'boolean' || value.remitted && !value.collected
      || (value.reconciliation !== null && value.reconciliation !== 'MATCHED' && value.reconciliation !== 'HOLD' && value.reconciliation !== 'CANCELLED')
      || value.reconciliation === 'CANCELLED' && value.collected
      || value.reconciliation === 'MATCHED' && !value.remitted
      || (value.settlement === null ? value.businessDate !== null || value.payment !== null
        : !financeUuid(value.settlement) || !day(value.businessDate) || !payments.includes(value.payment as Payment)
          || value.reconciliation !== 'MATCHED')) malformed();
  return value as ShipmentCod;
}

function summary(value: unknown, organization: string | null): StatementSummary {
  if (!fields(value, ['organization', 'settlement', 'businessDate', 'grossVnd', 'deductionsVnd', 'netVnd', 'payment'])
      || (organization !== null && !financeUuid(organization)) || value.organization !== organization || !financeUuid(value.settlement)
      || !day(value.businessDate) || !vnd(value.grossVnd) || value.grossVnd === '0'
      || !vnd(value.deductionsVnd) || !vnd(value.netVnd)
      || BigInt(value.grossVnd) - BigInt(value.deductionsVnd) !== BigInt(value.netVnd)
      || !payments.includes(value.payment as Payment)
      || (value.payment === 'NOT_REQUIRED') !== (value.netVnd === '0')) malformed();
  return value as StatementSummary;
}

function items(value: unknown, expectedVnd: string): readonly Item[] {
  if (!Array.isArray(value)) malformed();
  const seen = new Set<string>();
  let total = 0n;
  for (const item of value) {
    if (!fields(item, ['reference', 'amountVnd']) || !financeUuid(item.reference)
        || seen.has(item.reference) || !vnd(item.amountVnd) || item.amountVnd === '0') malformed();
    seen.add(item.reference);
    total += BigInt(item.amountVnd);
  }
  if (total !== BigInt(expectedVnd)) malformed();
  return value;
}

export function statementList(value: unknown, organization: string | null, businessDate: string): readonly StatementSummary[] {
  if ((organization !== null && !financeUuid(organization)) || !day(businessDate) || !Array.isArray(value) || value.length > 1) malformed();
  if (!value.length) return [];
  const row = summary(value[0], organization);
  if (row.businessDate !== businessDate) malformed();
  return [row];
}

export function statementDetail(value: unknown, organization: string | null, settlement: string): StatementDetail {
  if (!fields(value, ['summary', 'shipments', 'deductions'])) malformed();
  const header = summary(value.summary, organization);
  if (header.settlement !== settlement) malformed();
  return { summary: header, shipments: items(value.shipments, header.grossVnd),
    deductions: items(value.deductions, header.deductionsVnd) };
}

export async function statementOnDate(
  read: (selector: { businessDate: string } | { settlementId: string }) => Promise<unknown>,
  organization: string | null, businessDate: string,
): Promise<StatementDetail | null> {
  if (!day(businessDate) || (organization !== null && !financeUuid(organization))) throw new CustomerApiError('VALIDATION_FAILED');
  const [row] = statementList(await read({ businessDate }), organization, businessDate);
  if (!row) return null;
  const detail = statementDetail(await read({ settlementId: row.settlement }), organization, row.settlement);
  const current = detail.summary;
  // The journal has one payout attempt. A resolved result cannot change or regress.
  if (current.payment !== row.payment && row.payment !== 'APPROVED'
      && !(row.payment === 'AWAITING_RESULT' && (current.payment === 'PAID' || current.payment === 'FAILED'))) malformed();
  if (current.businessDate !== businessDate || current.grossVnd !== row.grossVnd
      || current.deductionsVnd !== row.deductionsVnd || current.netVnd !== row.netVnd) malformed();
  return detail;
}

const totalKeys = ['collectedVnd', 'pendingReconciliationVnd', 'heldVnd', 'pendingSettlementVnd',
  'pendingPayoutVnd', 'paidVnd', 'deductionsVnd'] as const;

export type CodHistory = Readonly<{
  organization: string | null;
  totals: Record<typeof totalKeys[number], string>;
  page: number;
  total: number;
  transactions: readonly {
    recordedAt: string; shipment: string | null; grossVnd: string; reconciliation: 'MATCHED' | 'HOLD' | null;
    businessDate: string | null; payment: Payment | null; deductionsVnd: string | null; netVnd: string | null;
  }[];
}>;

export function codHistory(value: unknown, organization: string | null, page: number): CodHistory {
  if (!fields(value, ['organization', 'totals', 'page', 'total', 'transactions'])
    || (organization !== null && !financeUuid(organization)) || value.organization !== organization
    || value.page !== page || typeof value.total !== 'number' || !Number.isSafeInteger(value.total) || value.total < 0
    || !Array.isArray(value.transactions) || value.transactions.length !== Math.min(20, Math.max(0, value.total - page * 20))) malformed();
  const totals = value.totals;
  if (!fields(totals, [...totalKeys]) || !Object.values(totals).every(vnd)) malformed();
  const amounts = totals as CodHistory['totals'];
  if ((amounts.collectedVnd === '0') !== (value.total === 0)
    || BigInt(amounts.collectedVnd) !== totalKeys.slice(1).reduce((sum, key) => sum + BigInt(amounts[key]), 0n)) malformed();
  const seen = new Set<string>();
  for (const row of value.transactions) {
    if (!fields(row, ['recordedAt', 'shipment', 'grossVnd', 'reconciliation', 'businessDate', 'payment', 'deductionsVnd', 'netVnd'])
      || typeof row.recordedAt !== 'string' || !Number.isFinite(Date.parse(row.recordedAt))
      || !vnd(row.grossVnd) || row.grossVnd === '0') malformed();
    if (row.shipment === null) {
      if (row.reconciliation !== null || !day(row.businessDate) || seen.has(row.businessDate)
        || !payments.includes(row.payment as Payment) || !vnd(row.deductionsVnd) || !vnd(row.netVnd)
        || BigInt(row.grossVnd) - BigInt(row.deductionsVnd) !== BigInt(row.netVnd)
        || (row.payment === 'NOT_REQUIRED') !== (row.netVnd === '0')) malformed();
      seen.add(row.businessDate);
    } else {
      if (!financeUuid(row.shipment) || seen.has(row.shipment)
        || row.payment !== null || row.deductionsVnd !== null || row.netVnd !== null
        || row.reconciliation !== null && row.reconciliation !== 'MATCHED' && row.reconciliation !== 'HOLD'
        || row.businessDate !== null && (!day(row.businessDate) || row.reconciliation !== 'MATCHED')) malformed();
      seen.add(row.shipment);
    }
  }
  return value as CodHistory;
}

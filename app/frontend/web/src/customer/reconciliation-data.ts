import { CustomerApiError } from './client';
import { financeUuid } from './finance-charges-data';

export const outcomes = {
  MATCHED: 'Đã khớp', DISPUTE: 'Tranh chấp', FINANCIAL_HOLD: 'Tạm giữ tiền',
  RESTRICTED: 'Đang hạn chế', DELIVERY_PENDING: 'Chờ xác nhận giao hàng',
  POD_PENDING: 'Chờ bằng chứng giao hàng', COLLECTION_PENDING: 'Chờ thu tiền',
  SUBMISSION_PENDING: 'Chờ nộp tiền', COUNT_PENDING: 'Chờ kiểm đếm',
  DISCREPANCY: 'Chênh lệch', AFTER_CUTOFF: 'Sau hạn chốt',
} as const;

export type Period = Readonly<{
  periodId: string; businessDate: string; closedAt: string; lineCount: number; matchedVnd: string;
}>;
type Row = Readonly<{
  shipmentId: string; expectedVnd: string; collectionId: string | null; collectedVnd: string | null;
  countReceiptId: string | null; acceptedVnd: string | null; outcome: keyof typeof outcomes;
}>;
// Kept in memory only. Retain the prefix sums for each page, never its financial rows.
export type HistoryCursor = Readonly<{ view: HistoryView; afterShipment: string; seen: number; matched: bigint }>;
export type HistoryPage = Readonly<{
  period: Period; lines: readonly Row[]; nextShipment: string | null; continuation?: HistoryCursor;
}>;
export type HistoryQuery = Readonly<{ businessDate: string; limit: number; afterShipment?: string }>;
export type HistoryView = 'history' | 'exceptions';

const invalid = () => new CustomerApiError('RESPONSE_INVALID');
export function shape(value: unknown, names: string): value is Record<string, unknown> {
  const keys = names.split(' ');
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}
export const amount = (v: unknown): v is string => typeof v === 'string'
  && /^(0|[1-9][0-9]{0,18})$/.test(v) && BigInt(v) <= 9223372036854775807n;

export function businessDate(value: unknown): value is string {
  if (typeof value !== 'string' || !/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value) || value.startsWith('0000')) return false;
  const date = new Date(value + 'T00:00:00Z');
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0,10) === value;
}

export type ReconciliationPreview = Readonly<{
  businessDate: string; lineCount: number; matchedCount: number; matchedVnd: string; snapshotDigest: string;
  demoCutoff?: string;
}>;

export function previewSummary(value: unknown, day: string): ReconciliationPreview {
  const fields = 'businessDate lineCount matchedCount matchedVnd snapshotDigest';
  if (!businessDate(day) || !(shape(value, fields) || shape(value, fields + ' demoCutoff'))
    || value.businessDate !== day || !amount(value.matchedVnd)
    || typeof value.snapshotDigest !== 'string' || !/^[0-9a-f]{64}$/.test(value.snapshotDigest)
    || typeof value.lineCount !== 'number' || !Number.isInteger(value.lineCount)
    || value.lineCount < 1 || value.lineCount > 2147483647
    || typeof value.matchedCount !== 'number' || !Number.isInteger(value.matchedCount)
    || value.matchedCount < 0 || value.matchedCount > value.lineCount
    || BigInt(value.matchedVnd) < BigInt(value.matchedCount)
    || value.matchedCount === 0 && value.matchedVnd !== '0') throw invalid();
  if (Object.hasOwn(value, 'demoCutoff')) {
    const time = value.demoCutoff;
    if (typeof time !== 'string' || !/^\d{4}-\d\d-\d\dT(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,6})?Z$/.test(time)
      || !businessDate(time.slice(0, 10)) || new Intl.DateTimeFormat('sv-SE', {
        timeZone: 'Asia/Ho_Chi_Minh', year: 'numeric', month: '2-digit', day: '2-digit',
      }).format(new Date(time)) !== day) throw invalid();
  }
  return value as ReconciliationPreview;
}

export function historyBody(view: HistoryView, query: HistoryQuery): HistoryQuery {
  if ((view !== 'history' && view !== 'exceptions') || !businessDate(query.businessDate)
    || !Number.isInteger(query.limit) || query.limit < 1 || query.limit > 50
    || (query.afterShipment !== undefined && !financeUuid(query.afterShipment))) {
    throw new CustomerApiError('VALIDATION_FAILED');
  }
  const { businessDate: day, limit, afterShipment } = query;
  return afterShipment ? { businessDate: day, limit, afterShipment } : { businessDate: day, limit };
}

function row(value: unknown): Row {
  if (!shape(value, 'shipmentId expectedVnd collectionId collectedVnd countReceiptId acceptedVnd outcome')
    || !financeUuid(value.shipmentId) || !amount(value.expectedVnd) || value.expectedVnd === '0'
    || typeof value.outcome !== 'string' || !Object.hasOwn(outcomes, value.outcome)) throw invalid();
  const { collectionId, collectedVnd, countReceiptId, acceptedVnd, outcome } = value;
  if (collectionId === null ? collectedVnd !== null
    : !financeUuid(collectionId) || !amount(collectedVnd) || collectedVnd !== value.expectedVnd) throw invalid();
  if (countReceiptId === null ? acceptedVnd !== null
    : !financeUuid(countReceiptId) || !amount(acceptedVnd) || !amount(collectedVnd)
      || BigInt(acceptedVnd) > BigInt(collectedVnd)) throw invalid();
  if (outcome === 'COLLECTION_PENDING' && collectionId !== null
    || (outcome === 'SUBMISSION_PENDING' || outcome === 'COUNT_PENDING') && (collectionId === null || countReceiptId !== null)
    || outcome === 'DISCREPANCY' && countReceiptId === null) throw invalid();
  if (outcome === 'MATCHED' && (acceptedVnd !== value.expectedVnd || collectedVnd !== value.expectedVnd)) throw invalid();
  return value as Row;
}

export function closeReceipt(value: unknown, preview: ReconciliationPreview): Period {
  const period = periodReceipt(value, preview.businessDate);
  if (period.lineCount !== preview.lineCount || period.matchedVnd !== preview.matchedVnd) throw invalid();
  return period;
}

function periodReceipt(p: unknown, date: string): Period {
  if (!shape(p, 'periodId businessDate closedAt lineCount matchedVnd')
    || !financeUuid(p.periodId) || p.businessDate !== date || !amount(p.matchedVnd)
    || typeof p.lineCount !== 'number' || !Number.isSafeInteger(p.lineCount) || p.lineCount < 1
    || typeof p.closedAt !== 'string' || !/^\d{4}-\d\d-\d\dT(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,9})?Z$/.test(p.closedAt)
    || !businessDate(p.closedAt.slice(0,10)) || !Number.isFinite(Date.parse(p.closedAt))) throw invalid();
  return p as Period;
}

export function historyPage(raw: unknown, view: HistoryView, query: HistoryQuery,
  previous?: Period, prefix?: HistoryCursor): HistoryPage {
  if (query.afterShipment !== prefix?.afterShipment || (prefix && (!previous || prefix.view !== view))) throw invalid();
  if (!shape(raw, 'period lines nextShipment') || !Array.isArray(raw.lines) || raw.lines.length > query.limit) throw invalid();
  const p = periodReceipt(raw.period, query.businessDate);
  if (previous && Object.keys(previous).some(k => p[k as keyof Period] !== previous[k as keyof Period])) throw invalid();
  const lines = raw.lines.map(row);
  const { nextShipment } = raw;
  if (lines.length > p.lineCount || (query.afterShipment && !lines.length)
    || (nextShipment !== null && (!financeUuid(nextShipment) || nextShipment !== lines.at(-1)?.shipmentId
      || lines.length !== query.limit || lines.length >= p.lineCount))) throw invalid();
  const seen = (prefix?.seen ?? 0) + lines.length;
  if (seen > p.lineCount || (nextShipment !== null && seen >= p.lineCount)
    || (view === 'history' && nextShipment === null && seen !== p.lineCount)) throw invalid();
  let cursor = query.afterShipment;
  let matched = prefix?.matched ?? 0n;
  for (const line of lines) {
    if (cursor && cursor >= line.shipmentId) throw invalid();
    if (line.outcome === 'MATCHED') {
      if (view === 'exceptions') throw invalid();
      matched += BigInt(line.expectedVnd);
    }
    cursor = line.shipmentId;
  }
  if (matched > BigInt(p.matchedVnd)
    || (view === 'history' && nextShipment === null && matched !== BigInt(p.matchedVnd))) throw invalid();
  const page = { period: p as Period, lines, nextShipment };
  return nextShipment ? { ...page, continuation: { afterShipment: nextShipment, view, seen, matched } } : page;
}

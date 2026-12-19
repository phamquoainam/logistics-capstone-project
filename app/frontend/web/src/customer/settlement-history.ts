import { CustomerApiError } from './client';
import { financeUuid } from './finance-charges-data';
import { amount, businessDate, shape } from './reconciliation-data';

const steps = ['PREPARED', 'APPROVED', 'PAYOUT_REQUESTED'] as const;
type Stage = typeof steps[number] | 'SUCCEEDED' | 'FAILED';
type Entry = Readonly<{ reference: string; stage: Stage; recordedAt: string; resultReceipt: string | null }>;
export type Settlement = Readonly<{
  sourceDigest: string;
  periodId: string; settlementId: string; businessDate: string;
  grossVnd: string; deductionsVnd: string; netVnd: string;
  shipments: readonly { shipmentId: string; amountVnd: string }[];
  deductions: readonly { chargeId: string; evidenceId: string; version: string; amountVnd: string }[];
  events: readonly Entry[];
}>;

function invalid(): never { throw new CustomerApiError('RESPONSE_INVALID'); }

export type SettlementPreview = Readonly<{
  periodId: string; businessDate: string; shipmentCount: number; deductionCount: number;
  grossVnd: string; deductionsVnd: string; netVnd: string; sourceDigest: string;
}>;

export function settlementPreview(value: unknown, day: string): SettlementPreview {
  if (!businessDate(day) || !shape(value, 'periodId businessDate shipmentCount deductionCount grossVnd deductionsVnd netVnd sourceDigest')
      || value.businessDate !== day || !financeUuid(value.periodId)
      || typeof value.sourceDigest !== 'string' || !/^[0-9a-f]{64}$/.test(value.sourceDigest)) invalid();
  const { shipmentCount, deductionCount, grossVnd, deductionsVnd, netVnd } = value;
  if (typeof shipmentCount !== 'number' || !Number.isInteger(shipmentCount) || shipmentCount < 1 || shipmentCount > 2147483647
      || typeof deductionCount !== 'number' || !Number.isInteger(deductionCount) || deductionCount < 0 || deductionCount > 2147483647
      || !amount(grossVnd) || !amount(deductionsVnd) || BigInt(grossVnd) < shipmentCount || BigInt(deductionsVnd) < deductionCount
      || (deductionCount === 0) !== (deductionsVnd === '0')
      || netVnd !== String(BigInt(grossVnd) - BigInt(deductionsVnd))) invalid();
  return Object.freeze({ periodId: value.periodId, businessDate: day, shipmentCount, deductionCount,
    grossVnd, deductionsVnd, netVnd, sourceDigest: value.sourceDigest });
}

export type SettlementCommand = { action: 'PREPARE'; data: SettlementPreview }
  | { action: 'APPROVE' | 'PAYOUT'; data: Settlement };

// Presentation only. The validated Finance view supplies the exact approved freight
// for this calculation, never the Merchant's total debt or the amount of a command.
export function settlementFreight(data: Settlement | SettlementPreview) {
  const freight = data.deductionsVnd;
  if (!('events' in data)) {
    return { outstanding: freight, reserved: '0', deducted: '0', available: freight };
  }
  const last = data.events.at(-1);
  if (!last || (last.stage === 'SUCCEEDED' && !financeUuid(last.resultReceipt))) invalid();
  const applied = last.stage === 'SUCCEEDED' || (last.stage === 'APPROVED' && data.netVnd === '0');
  return applied
    ? { outstanding: '0', reserved: '0', deducted: freight, available: '0' }
    : { outstanding: freight, reserved: freight, deducted: '0', available: '0' };
}

export type SettlementReceipt = Readonly<{
  settlementId: string; receiptId: string; netVnd: string; businessDate: string;
  stage: Stage; resultReceipt: string | null;
}>;

export function settlementReceipt(value: unknown, command: SettlementCommand): SettlementReceipt {
  if (!shape(value, 'settlementId receiptId netVnd stage resultReceipt')
      || !financeUuid(value.settlementId) || !financeUuid(value.receiptId)
      || value.netVnd !== command.data.netVnd || !amount(value.netVnd)) invalid();
  const { stage, resultReceipt } = value;
  if (command.action !== 'PREPARE' && (value.settlementId !== command.data.settlementId
      || command.data.events.some(e => e.reference === value.receiptId))) invalid();
  if ((command.action === 'PREPARE' && stage !== 'PREPARED')
      || (command.action === 'APPROVE' && stage !== 'APPROVED')
      || (command.action === 'PAYOUT' && (value.netVnd === '0' ||
          (stage !== 'PAYOUT_REQUESTED' && stage !== 'SUCCEEDED' && stage !== 'FAILED')))) invalid();
  if (stage === 'SUCCEEDED' || stage === 'FAILED') {
    if (!financeUuid(resultReceipt)) invalid();
  } else if (resultReceipt !== null) invalid();
  return Object.freeze({ settlementId: value.settlementId, receiptId: value.receiptId,
    netVnd: value.netVnd, businessDate: command.data.businessDate, stage: stage as Stage, resultReceipt });
}

// Instant.toString() can carry sub-millisecond precision. Preserve it when comparing revisions.
function instant(input: unknown) {
  if (typeof input !== 'string') invalid();
  const match = /^(\d{4}-\d{2}-\d{2})T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.(\d{1,9}))?Z$/.exec(input);
  if (!match || !businessDate(match[1])) invalid();
  return input.slice(0,19) + (match[2] ?? '').padEnd(9, '0');
}

function verifyEvents(rows: unknown, zero: boolean) {
  if (!Array.isArray(rows) || !rows.length || rows.length > (zero ? 2 : 4)) invalid();
  const seen = new Set<string>();
  let previous = '';
  for (const [index, event] of rows.entries()) {
    if (!shape(event, 'reference stage recordedAt resultReceipt') || !financeUuid(event.reference)
        || seen.has(event.reference)) invalid();
    if (index < steps.length) {
      if (event.stage !== steps[index] || event.resultReceipt !== null) invalid();
    } else if ((event.stage !== 'SUCCEEDED' && event.stage !== 'FAILED') || !financeUuid(event.resultReceipt)) invalid();
    const at = instant(event.recordedAt);
    if (at < previous) invalid();
    previous = at;
    seen.add(event.reference);
  }
}

function verifyLines(rows: unknown, key: 'shipmentId' | 'chargeId', expected: string) {
  if (!Array.isArray(rows)) invalid();
  const ids = new Set<string>(), evidence = new Set<string>();
  let sum = 0n;
  for (const row of rows) {
    if (!shape(row, key === 'shipmentId' ? 'shipmentId amountVnd' : 'chargeId evidenceId version amountVnd')
        || !amount(row.amountVnd) || row.amountVnd === '0') invalid();
    const id = row[key];
    if (!financeUuid(id) || ids.has(id)) invalid();
    ids.add(id);
    if (key === 'chargeId') {
      if (!financeUuid(row.evidenceId) || evidence.has(row.evidenceId) || !amount(row.version) || row.version === '0') invalid();
      evidence.add(row.evidenceId);
    }
    sum += BigInt(row.amountVnd);
  }
  if (sum !== BigInt(expected)) invalid();
}

export function settlementHistory(value: unknown, day: string): Settlement {
  if (!shape(value, 'periodId settlementId businessDate shipments deductions grossVnd deductionsVnd netVnd events sourceDigest')
      || typeof value.sourceDigest !== 'string' || !/^[0-9a-f]{64}$/.test(value.sourceDigest)
      || !businessDate(day) || value.businessDate !== day || !financeUuid(value.periodId) || !financeUuid(value.settlementId)
      || !amount(value.grossVnd) || value.grossVnd === '0' || !amount(value.deductionsVnd) || !amount(value.netVnd)
      || BigInt(value.netVnd) !== BigInt(value.grossVnd) - BigInt(value.deductionsVnd)) invalid();
  verifyLines(value.shipments, 'shipmentId', value.grossVnd);
  verifyLines(value.deductions, 'chargeId', value.deductionsVnd);
  verifyEvents(value.events, value.netVnd === '0');
  const result = value as Settlement;
  for (const rows of [result.events, result.shipments, result.deductions]) {
    for (const row of rows) Object.freeze(row);
    Object.freeze(rows);
  }
  return Object.freeze(result);
}

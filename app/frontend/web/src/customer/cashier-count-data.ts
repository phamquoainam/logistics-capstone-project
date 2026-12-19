import { financeUuid } from './finance-charges-data';

// Internal view model only. The Finance adapter supplies the admitted scope and canonical
// amounts. This sheet neither issues permissions nor determines remittance or settlement.
export type CashLine = Readonly<{
  collectionId: string; assignmentVersion: number; dueVnd: number; declaredVnd: number;
}>;
export type CashDesk = Readonly<{
  environment: 'LOCAL' | 'TEST'; stationId: string; stationName: string;
  shiftId: string; shiftVersion: number; shiftAssignmentId: string; shiftAssignmentVersion: number;
  cashierId: string; courierId: string; requestId: string; policyVersion: string;
  lines: readonly CashLine[];
}>;
export type CashNote = Readonly<{ denominationVnd: number; quantity: number }>;
export type Observed = Readonly<{ collectionId: string; countedVnd: number; notes: readonly CashNote[] }>;
export type CountDraft = Readonly<{ quantities: Readonly<Record<number, string>>; zero: boolean }>;
export const denominations = [500000, 200000, 100000, 50000, 20000, 10000, 5000, 2000, 1000, 1] as const;

const natural = (value: number) => Number.isSafeInteger(value) && value >= 0;
const positive = (value: number) => natural(value) && value > 0;
export function totalVnd(values: readonly number[]): number | null {
  let sum = 0;
  for (const value of values) {
    sum += value;
    if (!natural(value) || !natural(sum)) return null;
  }
  return sum;
}

export function usableDesk(desk: CashDesk) {
  return !!desk && (desk.environment === 'TEST' || desk.environment === 'LOCAL')
    && desk.policyVersion === 'SIMULATED_VND_1'
    && [desk.stationId, desk.shiftId, desk.shiftAssignmentId, desk.cashierId, desk.courierId, desk.requestId].every(financeUuid)
    && desk.cashierId !== desk.courierId && positive(desk.shiftVersion) && positive(desk.shiftAssignmentVersion)
    && typeof desk.stationName === 'string' && !!desk.stationName.trim()
    && Array.isArray(desk.lines) && desk.lines.length > 0
    && desk.lines.every(line => !!line && financeUuid(line.collectionId) && positive(line.assignmentVersion)
      && positive(line.dueVnd) && natural(line.declaredVnd))
    && totalVnd(desk.lines.map(line => line.dueVnd)) !== null
    && totalVnd(desk.lines.map(line => line.declaredVnd)) !== null
    && new Set(desk.lines.map(line => line.collectionId)).size === desk.lines.length;
}

// Use the complete binding as a React key. Do not expose it in the DOM or persist it.
export function deskBinding(desk: CashDesk, canonical = false) {
  const lines = canonical ? [...desk.lines].sort((a, b) => a.collectionId.localeCompare(b.collectionId)) : desk.lines;
  return JSON.stringify([desk.environment, desk.stationId, desk.shiftId, desk.shiftVersion,
    desk.shiftAssignmentId, desk.shiftAssignmentVersion, desk.cashierId, desk.courierId, desk.requestId,
    desk.policyVersion, lines.map(line => [line.collectionId, line.assignmentVersion, line.dueVnd, line.declaredVnd])]);
}

export type CountResult = { error: string; denomination?: number } | { observed: Observed };

export function measure(line: CashLine, draft?: CountDraft): CountResult {
  const entries = Object.entries(draft?.quantities ?? {});
  const notes: CashNote[] = [];
  let countedVnd = 0;
  for (const [key, text] of entries) {
    const denomination = denominations.find(n => String(n) === key);
    if (!denomination) return { error: 'Mệnh giá không hợp lệ.' };
    if (text === '') continue;
    if (typeof text !== 'string' || !/^[0-9]+$/.test(text)) return { error: 'Chỉ nhập số nguyên không âm.', denomination };
    const quantity = Number(text);
    if (denomination === 1 && quantity > 999) return { error: 'Phần lẻ tối đa 999 đồng.', denomination };
    countedVnd += denomination * quantity;
    if (!natural(countedVnd)) return { error: 'Số tiền quá lớn. Hãy kiểm tra số tờ.', denomination };
    if (quantity > 0) notes.push({ denominationVnd: denomination, quantity });
  }
  if (!countedVnd && !draft?.zero) return { error: 'Nhập số tờ hoặc xác nhận chưa nhận tiền.' };
  if (countedVnd && draft?.zero) return { error: 'Đã có tiền đếm. Hãy bỏ xác nhận 0 đồng.' };
  notes.sort((a, b) => a.denominationVnd - b.denominationVnd);
  return { observed: { collectionId: line.collectionId, countedVnd, notes } };
}

export type CountOrder = Readonly<{ key: string; desk: CashDesk; counts: readonly Observed[] }>;
export type CountReadback = Readonly<{ receiptId: string; original: CountOrder }>;

// Exact notes matter even if two declarations or counts have identical totals.
export function matchesReadback(sent: CountOrder, result: CountReadback): boolean {
  if (!financeUuid(result?.receiptId) || !financeUuid(sent.key) || sent.key !== result.original?.key
      || !usableDesk(sent.desk) || !usableDesk(result.original.desk)
      || deskBinding(sent.desk, true) !== deskBinding(result.original.desk, true)
      || !Array.isArray(result.original.counts) || sent.counts.length !== sent.desk.lines.length
      || result.original.counts.length !== sent.counts.length) return false;
  const stored = new Map(result.original.counts.map(row => [row?.collectionId, row]));
  if (stored.size !== sent.counts.length) return false;
  for (const [i, row] of sent.counts.entries()) {
    const other = stored.get(row.collectionId);
    if (row.collectionId !== sent.desk.lines[i].collectionId || !other || row.countedVnd !== other.countedVnd
        || !Array.isArray(other.notes) || row.notes.length !== other.notes.length) return false;
    const quantities = new Map(other.notes.map((note: CashNote) => [note?.denominationVnd, note?.quantity]));
    if (quantities.size !== row.notes.length || row.notes.some(n => quantities.get(n.denominationVnd) !== n.quantity)) return false;
  }
  return true;
}

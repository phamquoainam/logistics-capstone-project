import { useEffect, useRef, useState, type ReactNode } from 'react';
import { financeUuid } from './finance-charges-data';
import { totalVnd } from './cashier-count-data';
import { deskKey, scopeKey, usableScope, type CashierScope, type JournalTotals, type ShiftDesk } from './cashier-journal-data';

type Block = 'denied' | 'expired';
type Result = Block | 'unknown' | Readonly<{ originalKey: string; cashierId: string; desk: ShiftDesk }>;
type Binding = Readonly<{ scope: CashierScope; originalKey: string }>;
const holders = { COURIER: 'Người giao hàng', CASHIER: 'Thu ngân', UNKNOWN: 'Chưa xác định' };
type Pending = Readonly<{ collectionId: string; holder: keyof typeof holders; dueVnd: number }>;
export function pendingLines(value: unknown): readonly Pending[] | undefined {
  if (!Array.isArray(value) || !value.length) return;
  const ids = new Set<string>();
  for (const row of value) {
    if (!row || typeof row !== 'object' || Object.keys(row).length !== 3
        || !financeUuid(row.collectionId) || ids.has(row.collectionId)
        || typeof row.holder !== 'string' || !Object.hasOwn(holders, row.holder)
        || !Number.isSafeInteger(row.dueVnd) || row.dueVnd <= 0) return;
    ids.add(row.collectionId);
  }
  return value;
}

type Review = Binding & Readonly<{
  totals: JournalTotals;
  pending: readonly Pending[];
  // The adapter retains the exact server review and persists the original binding before sending.
  close: () => Promise<Result>;
}>;

export type Closing = Binding & Readonly<{
  recover: () => Promise<Result>;
  refresh: () => Promise<void>;
  receiptOnly?: boolean;
}> & ({ mode: 'recover' } | { mode: 'ready'; review: () => Promise<Review | Block | 'unavailable'> });

export function admitted(scope: CashierScope, command?: Closing) {
  if (!command || !financeUuid(command.originalKey) || !usableScope(command.scope)
      || command.scope.state !== 'OPEN') return false;
  if (scope.state === 'CLOSED') {
    // After a reload only an authorized history lookup can resolve the previous command.
    return command.mode === 'recover' && command.scope.environment === scope.environment
      && command.scope.sessionVersion === scope.sessionVersion
      && scope.cashierId === command.scope.cashierId && closingDesk(command, scope.desk);
  }
  return scope.state === 'OPEN' && scopeKey(scope) === scopeKey(command.scope)
    && (command.mode === 'ready' || command.mode === 'recover');
}

function matches(review: Review, expected: JournalTotals, command: Closing) {
  if (!review?.scope || review.originalKey !== command.originalKey || scopeKey(review.scope) !== scopeKey(command.scope)
      || !review.totals || typeof review.close !== 'function' || !Array.isArray(review.pending)
      || !Object.keys(expected).every(k => expected[k as keyof JournalTotals] === review.totals[k as keyof JournalTotals])
      || review.pending.length !== expected.pending) return false;
  if (review.pending.length && !pendingLines(review.pending)) return false;
  return totalVnd(review.pending.map(row => row.dueVnd)) === expected.pendingVnd;
}

function recorded(command: Closing, result: Exclude<Result, string>) {
  return result?.originalKey === command.originalKey && result.cashierId === command.scope.cashierId
    && closingDesk(command, result.desk);
}

function closingDesk(command: Closing, closed: ShiftDesk) {
  const desk = command.scope.desk;
  const version = desk.shift.version + 1;
  return Number.isSafeInteger(version) && deskKey(closed) === deskKey({ ...desk, shift: { ...desk.shift, version } });
}

const money = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' });
type Phase = Review | Block | 'unavailable' | 'loading' | 'recover' | 'closed' | 'offline';
type Props = { command?: Closing; totals?: JournalTotals; back: () => void; children: ReactNode };

export default function CashierClosing({ command, totals, back, children }: Props) {
  const [phase, setPhase] = useState<Phase>(command?.mode === 'recover' ? 'recover' : 'loading');
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  const lookup = phase === 'recover' || command?.mode === 'recover';
  const done = phase === 'closed' || phase === 'offline';

  useEffect(() => {
    if (phase !== 'loading') return;
    let current = true;
    async function load() {
      if (command?.mode !== 'ready' || !totals) return;
      try {
        const review = await command.review();
        if (current) setPhase(typeof review === 'string' ? review : matches(review, totals, command) ? review : 'unavailable');
      } catch {
        if (current) setPhase('unavailable');
      }
    }
    void load();
    return () => { current = false; };
  }, [command, phase, totals]);

  async function submit() {
    if (!command || lock.current) return;
    lock.current = true;
    setBusy(true);
    try {
      if (done) return await command.refresh();
      if (!lookup && typeof phase === 'string') return;
      const result = typeof phase === 'object' && !lookup ? await phase.close() : await command.recover();
      if (result === 'denied' || result === 'expired') return setPhase(result);
      setPhase(result !== 'unknown' && recorded(command, result) ? 'closed' : 'recover');
    } catch {
      setPhase(done ? 'offline' : 'recover');
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }

  // Keep the pending phase mounted if the adapter briefly loses the original key.
  if (!command) return <p role="alert">Hãy khôi phục lệnh đóng ca ban đầu để tra cứu.</p>;
  if (phase === 'denied' || phase === 'expired') return <p role="alert">{phase === 'denied'
    ? 'Bạn không còn quyền với ca này.' : 'Ca đã hết hiệu lực.'} Hãy kiểm tra lại phân công.</p>;
  if (phase === 'loading' && !lookup) return <p role="status">Đang đối chiếu toàn bộ sổ ca…</p>;
  const review = typeof phase === 'object' && !lookup ? phase : null;
  return <section className="cc-desk" aria-label="Đóng ca thu ngân">
    {review && children}
    <div className="cc-journal">
      {done ? phase === 'offline' ? <p role="alert">Đã đóng ca nhưng chưa tải được lịch sử.</p>
        : <p role="status">{command.receiptOnly ? 'Đã đóng ca.' : 'Đã đóng ca. Xem lịch sử để kiểm tra biên nhận.'}</p>
        : lookup ? <p role="alert">Chưa rõ kết quả đóng ca. Hãy tra cứu lệnh đã gửi.</p>
        : !review ? <p role="alert">Chưa xác minh được toàn bộ sổ ca. Quay lại để tải số liệu mới.</p>
        : <>
          {review.pending.length > 0 && <table aria-label="Các khoản chờ kiểm đếm">
            <thead><tr><th scope="col">Mã khoản thu</th><th scope="col">Người giữ tiền</th><th scope="col">Phải nộp</th></tr></thead>
            <tbody>{review.pending.map(row => <tr key={row.collectionId}><th scope="row">{row.collectionId}</th>
              <td data-label="Người giữ tiền">{holders[row.holder]}</td>
              <td data-label="Phải nộp">{money.format(row.dueVnd)}</td></tr>)}</tbody>
          </table>}
          <p className="cc-warning">Sau khi đóng, ca chỉ cho phép tra cứu. Khoản chờ đếm và chênh lệch được giữ nguyên.</p>
        </>}
      <div className="cc-controls">
        {!done && !lookup && <button className="ap-secondary" type="button" disabled={busy} onClick={back}>Quay lại sổ ca</button>}
        {(review || lookup || done) && <button className="ap-primary" type="button" disabled={busy} onClick={() => void submit()}>
          {busy ? 'Đang kiểm tra…' : done ? (command.receiptOnly ? 'Xem biên nhận đóng ca' : 'Xem lịch sử ca') : lookup ? 'Tra cứu đóng ca' : 'Xác nhận đóng ca'}
        </button>}
      </div>
    </div>
  </section>;
}

import { useRef, useState } from 'react';
import { financeUuid } from './finance-charges-data';
import { scopeKey, withinDesk } from './cashier-journal-data';
import type { CashierScope, ShiftDesk } from './cashier-journal-data';

type Result = 'denied' | 'expired' | 'unknown' | Readonly<{
  originalKey: string; cashierId: string; desk: ShiftDesk; recordedAt: string;
}>;

/** Supplied only by the owning adapter after admission. Persist the original binding
 * before sending, restore recovery on remount, and never resubmit on lost response. */
export type Opening = Readonly<{
  scope: CashierScope;
  originalKey: string;
  recover: () => Promise<Result>;
  refresh: () => Promise<void>;
}> & ({ mode: 'recover' } | { mode: 'ready'; open: () => Promise<Result> });

function matches(command: Opening, result: Exclude<Result, string>) {
  const before = command.scope.desk;
  const current = result?.desk;
  return result?.originalKey === command.originalKey && result.cashierId === command.scope.cashierId
    && current?.stationId === before.stationId && current.shift?.id === before.shift.id
    && Number.isSafeInteger(current.shift.version) && current.shift.version === before.shift.version + 1
    && current.assignment?.id === before.assignment.id && current.assignment.version === before.assignment.version
    && current.start === before.start && current.end === before.end
    && withinDesk(before, result.recordedAt);
}

export default function CashierOpening({ scope, command }: { scope: CashierScope; command?: Opening }) {
  const [status, setStatus] = useState<'ready' | 'recover' | 'denied' | 'expired' | 'refresh'>(command?.mode ?? 'ready');
  const [pendingKey, setPendingKey] = useState(command?.mode === 'recover' ? command.originalKey : undefined);
  const [busy, setBusy] = useState(false);
  const [loadFailed, setLoadFailed] = useState(false);
  const lock = useRef(false);
  const time = new Intl.DateTimeFormat('vi-VN', {
    dateStyle: 'short', timeStyle: 'short', timeZone: scope.timeZone,
  });
  const zone = new Intl.DateTimeFormat('vi-VN', {
    timeZone: scope.timeZone, timeZoneName: 'shortOffset',
  }).formatToParts(new Date(scope.desk.start)).find(part => part.type === 'timeZoneName')?.value;
  const replaced = pendingKey !== undefined && pendingKey !== command?.originalKey;
  const valid = !replaced && command && financeUuid(command.originalKey) && scopeKey(command.scope) === scopeKey(scope)
    && (command.mode === 'ready' || command.mode === 'recover');
  const recover = status === 'recover' || command?.mode === 'recover';

  async function submit() {
    if (!valid || !command || lock.current || status === 'denied' || status === 'expired') return;
    lock.current = true;
    setPendingKey(command.originalKey);
    setBusy(true);
    try {
      if (status === 'refresh') {
        setLoadFailed(false);
        await command.refresh();
        return;
      }
      const result = status === 'recover' || command.mode === 'recover' ? await command.recover() : await command.open();
      if (result === 'denied' || result === 'expired') return setStatus(result);
      if (result === 'unknown' || !matches(command, result)) return setStatus('recover');
      setStatus('refresh');
    } catch {
      if (status === 'refresh') setLoadFailed(true);
      else setStatus('recover');
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }

  if (status === 'denied') return <p role="alert">Bạn không còn quyền mở ca tại trạm này. Hãy kiểm tra lại phân công.</p>;
  if (status === 'expired') return <p role="alert">Ca đã hết hiệu lực. Hãy kiểm tra phân công hiện tại.</p>;

  if (replaced) return <p role="alert">Cần khôi phục lệnh mở ca ban đầu để tra cứu. Không gửi lại lệnh.</p>;

  return <section className="cc-desk" aria-label="Ca thu ngân được phân công">
    <header>
      <div><p className="cc-context">{scope.stationName} · Thu ngân · Tiền mặt mô phỏng</p>
        <h1>Ca thu ngân</h1></div>
      <strong>{time.formatRange(new Date(scope.desk.start), new Date(scope.desk.end))} ({zone ?? scope.timeZone})</strong>
    </header>
    <div className="cc-journal">
      {!valid ? <p role="status">Ca đã phân công, chưa mở. Chỉ thu ngân được phân công và đủ quyền mới có thể mở ca.</p>
        : <div className="cc-controls">
          {loadFailed ? <p role="alert">Đã ghi nhận mở ca nhưng chưa tải được sổ. Hãy tải lại sổ ca.</p>
            : status === 'refresh' ? <p role="status">Đã ghi nhận mở ca. Tải lại sổ để kiểm tra phân công hiện tại.</p>
            : recover ? <p role="alert">Chưa xác minh được kết quả mở ca. Hãy tra cứu lệnh đã gửi.</p>
            : <p role="status">Ca đã phân công, chưa mở. Kiểm tra trạm và thời gian trước khi nhận ca.</p>}
          <button type="button" className="ap-primary" onClick={() => void submit()} disabled={busy}>
            {busy ? 'Đang kiểm tra…' : status === 'refresh' ? 'Tải sổ ca' : recover ? 'Tra cứu mở ca' : 'Mở ca'}
          </button>
        </div>}
    </div>
  </section>;
}

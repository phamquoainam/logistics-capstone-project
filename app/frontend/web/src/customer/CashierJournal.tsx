import { useEffect, useEffectEvent, useState } from 'react';
import CashierClosing, { admitted, type Closing } from './CashierClosing';
import CashierOpening, { type Opening } from './CashierOpening';
import CashierCountSheet, { type CashierCountActions } from './CashierCountSheet';
import type { CashDesk } from './cashier-count-data';
import { matchesPage, matchesPending, scopeKey, usableScope } from './cashier-journal-data';
import type { CashierScope, JournalFilter, JournalPage, JournalQuery, JournalRequest } from './cashier-journal-data';
import { financeUuid } from './finance-charges-data';
import './finance-charges.css';

type Failure = 'denied' | 'expired' | 'unavailable';
export type CashierJournalSource = Readonly<{
  reviewCount?: { preview: (id: string) => Promise<CashDesk | Failure>; actions: (request: JournalRequest) => CashierCountActions };
  list: (query: JournalQuery) => Promise<JournalPage | Failure>;
  history?: (query: JournalQuery) => Promise<JournalPage | Failure>;
  opening?: Opening;
  closing?: Closing;
} & ({ readOnly: true; first: JournalPage; reviewClosing?: Closing } | {
  readOnly?: false;
  pending: (id: string) => Promise<CashDesk | Failure>;
  actions: CashierCountActions;
})>;
type Props = { scope: CashierScope; source: CashierJournalSource };
const money = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' });
const labels = { ALL: 'Tất cả', PENDING: 'Chờ kiểm đếm', DISCREPANCY: 'Có chênh lệch', MATCHED: 'Đã khớp' };
export const initial: JournalQuery = { filter: 'ALL', courier: null, after: null, limit: 20 };

function ShiftTotals({ totals }: Pick<JournalPage, 'totals'>) {
  const hasCount = totals.collections > totals.pending;
  return <section className="cc-balance" aria-label="Tổng toàn ca">
    <div>
      <h2>Tổng toàn ca</h2>
      <span>{totals.collections} khoản · {totals.pending} chờ đếm · {totals.discrepancies} chênh lệch</span>
    </div>
    <dl>
      <div><dt>Phải nộp</dt><dd>{money.format(totals.dueVnd)}</dd></div>
      <div><dt>Đã khai</dt><dd>{money.format(totals.declaredVnd)}</dd></div>
      <div><dt>Thực đếm</dt><dd>{hasCount ? money.format(totals.countedVnd) : '—'}</dd></div>
      <div><dt>Đã phân bổ</dt><dd>{hasCount ? money.format(totals.acceptedVnd) : '—'}</dd></div>
    </dl>
    {(totals.pending > 0 || totals.discrepancies > 0) && <dl className="cc-differences">
      {totals.pending > 0 && <div><dt>Chờ đếm</dt><dd>{money.format(totals.pendingVnd)}</dd></div>}
      {totals.shortageVnd > 0 && <div><dt>Thiếu</dt><dd>{money.format(totals.shortageVnd)}</dd></div>}
      {totals.excessVnd > 0 && <div><dt>Thừa</dt><dd>{money.format(totals.excessVnd)}</dd></div>}
      {totals.discrepancies > 0 && !totals.shortageVnd && !totals.excessVnd
        && <div><dt>Khai báo lệch</dt><dd>{totals.discrepancies} khoản</dd></div>}
    </dl>}
  </section>;
}

export default function CashierJournal({ scope, source }: Props) {
  if (!usableScope(scope) || (source.readOnly && (scope.canCount || scope.state !== 'OPEN' || source.closing))) return <p role="alert">Chưa xác minh được ca thu ngân.</p>;
  if (scope.state === 'ASSIGNED') return <CashierOpening
    key={scopeKey(scope)} scope={scope} command={source.opening} />;
  return <Journal key={scopeKey(scope)} scope={scope} source={source} />;
}

function Journal({ scope, source }: Props) {
  const closeCommand = source.readOnly ? source.reviewClosing : source.closing;
  const [closingKey, setClosingKey] = useState(closeCommand?.mode === 'recover' ? closeCommand.originalKey : undefined);
  const closing = closingKey !== undefined || closeCommand?.mode === 'recover';
  const [query, setQuery] = useState(initial);
  const [pages, setPages] = useState<(string | null)[]>([]);
  const [courier, setCourier] = useState('');
  const [filter, setFilter] = useState<JournalFilter>('ALL');
  const [invalid, setInvalid] = useState(false);
  const [selected, select] = useState<JournalRequest | null>(null);
  const [data, setData] = useState<JournalPage | CashDesk | Failure | null>(() => source.readOnly
    ? matchesPage(scope, source.first, initial) ? source.first : 'unavailable'
    : null);
  const display = new Intl.DateTimeFormat('vi-VN', {
    dateStyle: 'short', timeStyle: 'short', timeZone: scope.timeZone,
  });

  const currentAdapter = useEffectEvent(() => ({ scope, source }));
  useEffect(() => {
    if (closing) return;
    if (query === initial && !selected && currentAdapter().source.readOnly) return;
    const { scope, source } = currentAdapter();
    let current = true;
    async function load() {
      try {
        if (selected) {
          const pending = source.readOnly ? source.reviewCount?.preview : source.pending;
          if (!pending) throw Error('READ_ONLY');
          const detail = await pending(selected.requestId);
          // Only the separately admitted preview can open a counting sheet from the read-only journal.
          const verified = source.readOnly && typeof detail !== 'string' ? { ...scope, canCount: true } : scope;
          if (current) setData(typeof detail === 'string' || matchesPending(verified, selected, detail) ? detail : 'unavailable');
        } else {
          const page = scope.state === 'CLOSED'
            ? await source.history?.(query) ?? 'unavailable'
            : await source.list(query);
          if (current) setData(typeof page === 'string' || matchesPage(scope, page, query) ? page : 'unavailable');
        }
      } catch {
        if (current) setData('unavailable');
      }
    }
    void load();
    return () => { current = false; };
  }, [query, selected, closing]);

  function show(next: JournalQuery, history: (string | null)[]) {
    setData(null);
    select(null);
    setPages(history);
    setQuery(next);
    setFilter(next.filter);
    setCourier(next.courier ?? '');
    setInvalid(false);
  }
  if (closing) {
    const command = closeCommand;
    const valid = command && admitted(scope, command) && command.originalKey === closingKey;
    const totals = data && typeof data === 'object' && 'totals' in data ? data.totals : undefined;
    return <CashierClosing command={valid ? command : undefined} totals={totals} back={() => {
      show({ ...query, after: null }, []);
      setClosingKey(undefined);
    }}>
      <header><div><p className="cc-context">{scope.stationName} · Thu ngân · Tiền mặt mô phỏng</p>
        <h1>Đối chiếu trước khi đóng ca</h1></div>
        <strong>{display.format(new Date(scope.desk.start))} – {display.format(new Date(scope.desk.end))}</strong>
      </header>
      {totals && <ShiftTotals totals={totals} />}
    </CashierClosing>;
  }
  if (data === 'denied' || data === 'expired') return <>
    <CashierCountSheet view={{ status: data }} />
    {source.readOnly && <button className="ap-secondary" onClick={() => show({ ...query }, pages)}>Về danh sách</button>}
  </>;
  if (typeof data === 'string') return <div>
    <p role="alert">{scope.state === 'CLOSED'
      ? 'Chưa xác minh được lịch sử ca đã đóng. Hãy tải lại để đối chiếu biên nhận.'
      : 'Không thể xác minh đề nghị trong ca này. Kiểm tra lại danh sách trước khi đếm.'}</p>
    <button className="ap-secondary" onClick={() => show({ ...query, after: null }, [])}>Tải lại danh sách</button>
  </div>;
  if (data && 'lines' in data) {
    const actions = source.readOnly ? selected && source.reviewCount?.actions(selected) : source.actions;
    if (!actions) return <p role="alert">Chưa xác minh được quyền kiểm đếm.</p>;
    return <CashierCountSheet view={{ status: 'ready', desk: data, actions }}
      onExit={() => show({ ...query }, pages)} />;
  }
  return <section className="cc-desk" aria-label="Danh sách nộp COD">
    <header>
      <div><p className="cc-context">{scope.stationName} · Thu ngân · Tiền mặt mô phỏng</p>
        <h1>Đề nghị nộp COD</h1></div>
      <div>{scope.state === 'CLOSED' ? 'Ca đã đóng · Chỉ xem lịch sử' : source.readOnly && !source.reviewCount && !closeCommand ? 'Ca đang mở · Chỉ xem' : 'Ca đang mở'}<br/><strong>{display.format(new Date(scope.desk.start))} – {display.format(new Date(scope.desk.end))}</strong></div>
    </header>
    {data && scope.state === 'OPEN' && admitted(scope, closeCommand) && (source.readOnly && data.totals.pending > 0 && import.meta.env.VITE_CASHIER_HOLDER !== 'TEST'
      ? <p className="cc-warning">Còn khoản chưa kiểm đếm. Hãy kiểm tra người giữ tiền trước khi đóng ca.</p>
      : <div className="fc-actions">
      <button className="ap-secondary" type="button" onClick={() => setClosingKey(closeCommand?.originalKey)}>
        Xem trước khi đóng ca
      </button>
    </div>)}
    {data && <ShiftTotals totals={data.totals} />}
    <div className="cc-journal">
      <form className="fc-filters" onSubmit={event => {
        event.preventDefault();
        if (courier.trim() && !financeUuid(courier.trim())) { setInvalid(true); return; }
        show({ ...initial, courier: courier.trim() || null, filter }, []);
      }}>
        <label>Mã người nộp<input placeholder="Tất cả người nộp" value={courier} autoComplete="off"
          onChange={event => { setCourier(event.target.value); setInvalid(false); }} aria-invalid={invalid} /></label>
        <label>Trạng thái<select value={filter} onChange={event => setFilter(event.target.value as JournalFilter)}>
          {Object.entries(labels).map(([id, text]) => <option key={id} value={id}>{text}</option>)}
        </select></label>
        <button className="ap-secondary" disabled={!data}>Áp dụng</button>
        <button type="button" className="ap-secondary" disabled={!data} onClick={() => show({ ...initial }, [])}>Xóa lọc</button>
      </form>
      {invalid && <p role="alert">Mã người nộp không đúng định dạng. Kiểm tra lại mã trên chứng từ.</p>}
      {!data ? <p role="status">Đang kiểm tra đề nghị…</p> : <>
        {!data.requests.length ? <p role="status">{query.filter === 'ALL' && !query.courier
          ? 'Ca này chưa có đề nghị nộp tiền.' : 'Không có đề nghị phù hợp với bộ lọc.'}</p>
          : <table aria-label="Đề nghị trong ca"><thead><tr>
            <th scope="col">Đề nghị</th><th scope="col">Phải nộp</th><th scope="col">Đã khai</th>
            <th scope="col">Thực đếm</th><th scope="col">Kết quả</th>
          </tr></thead><tbody>{data.requests.map(row => {
            const count = row.count;
            return <tr key={row.requestId}>
              <th scope="row">{display.format(new Date(row.recordedAt))}
                <details><summary>{row.collections} khoản · Chứng từ</summary>
                  <dl><dt>Đề nghị</dt><dd>{row.requestId}</dd><dt>Người nộp</dt><dd>{row.courierId}</dd>
                    {count && <><dt>Biên nhận</dt><dd>{count.receiptId}</dd>
                      <dt>Thời điểm đếm</dt><dd><time dateTime={count.recordedAt}>{display.format(new Date(count.recordedAt))}</time></dd>
                      <dt>Đã phân bổ</dt><dd>{money.format(count.acceptedVnd)}</dd></>}</dl>
                  {query.courier === null && <button type="button" onClick={() =>
                    show({ ...query, courier: row.courierId, after: null }, [])}>Lọc theo người nộp</button>}
                </details>
              </th>
              <td data-label="Phải nộp">{money.format(row.dueVnd)}</td>
              <td data-label="Đã khai">{money.format(row.declaredVnd)}</td>
              <td data-label="Thực đếm">{count ? money.format(count.countedVnd) : '—'}</td>
              <td data-label="Kết quả">{!count
                ? scope.state === 'OPEN' && (scope.canCount || source.reviewCount)
                  ? <button className="ap-secondary" onClick={() => { setData(null); select(row); }}>
                    {source.readOnly ? 'Xem phiếu đếm' : 'Kiểm đếm'}</button> : labels.PENDING
                : count.discrepancies ? <span className="cc-mismatch">{count.discrepancies} khoản lệch
                    {count.outstandingVnd > 0 && <><br/>Thiếu {money.format(count.outstandingVnd)}</>}
                    {count.excessVnd > 0 && <><br/>Thừa {money.format(count.excessVnd)}</>}</span> : labels.MATCHED}</td>
            </tr>;
          })}</tbody></table>}
        <nav className="fc-actions" aria-label="Trang đề nghị">
          <button className="ap-secondary" disabled={!pages.length}
            onClick={() => show({ ...query, after: pages.at(-1) ?? null }, pages.slice(0, -1))}>Trang trước</button>
          <span>Trang {pages.length + 1}</span>
          <button className="ap-secondary" disabled={!data.nextAfter}
            onClick={() => show({ ...query, after: data.nextAfter }, [...pages, query.after])}>Trang sau</button>
        </nav>
      </>}
    </div>
  </section>;
}

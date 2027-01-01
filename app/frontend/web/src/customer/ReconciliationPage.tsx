import { useEffect, useRef, useState, type ReactNode } from 'react';
import { useSearchParams } from 'react-router-dom';
import InternalShell from '../internal/InternalShell';
import CodOverview from './CodOverview';
import FinanceReviewActions from './FinanceReviewActions';
import { CustomerApiError } from './client';
import { financeUuid } from './finance-charges-data';
import { unifiedFinance } from './reconciliation-target';
import { reconciliationSession } from './staff-client';
import { settlementFreight } from './settlement-history';
import type { SettlementCommand, SettlementReceipt, Settlement, SettlementPreview } from './settlement-history';
import { businessDate, outcomes, type ReconciliationPreview, type HistoryCursor, type HistoryPage, type HistoryView, type Period } from './reconciliation-data';
import './finance-charges.css';
import './reconciliation.css';
import './finance-documents.css';

const amount = new Intl.NumberFormat('vi-VN');
const clock = new Intl.DateTimeFormat('vi-VN', {
  timeZone: 'Asia/Ho_Chi_Minh', day: '2-digit', month: '2-digit', year: 'numeric',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false,
});
const vnd = (money: string) => amount.format(BigInt(money)) + ' ₫';
type Selection = { date: string; view: HistoryView; cursors: HistoryCursor[]; period?: Period };
type Client = ReturnType<typeof reconciliationSession>;
type Request = Selection | { date: string; view: 'preview' } | { date: string; view: 'settlement' }
  | { date: string; view: 'settlementPreview' };
const canPreviewSettlement = import.meta.env.VITE_SETTLEMENT_PREVIEW === 'TEST' && window.location.protocol === 'https:';
const canReadSettlement = import.meta.env.VITE_SETTLEMENT_HISTORY === 'TEST' && window.location.protocol === 'https:';
const prepareEnabled = canPreviewSettlement && canReadSettlement && import.meta.env.VITE_SETTLEMENT_PREPARE === 'TEST';
const approveEnabled = canReadSettlement && import.meta.env.VITE_SETTLEMENT_APPROVE === 'TEST';
const payoutEnabled = canReadSettlement && import.meta.env.VITE_SETTLEMENT_PAYOUT === 'TEST';
const canPreview = import.meta.env.VITE_RECONCILIATION_PREVIEW === 'TEST' && window.location.protocol === 'https:';

const closeEnabled = canPreview && import.meta.env.VITE_RECONCILIATION_CLOSE === 'TEST';
const formatDay = (day: string) => day.split('-').reverse().join('/');

const stages = {
  PREPARED: 'Đã lập quyết toán', APPROVED: 'Đã duyệt', PAYOUT_REQUESTED: 'Chờ kết quả chi',
  SUCCEEDED: 'Đã chi mô phỏng', FAILED: 'Chi mô phỏng thất bại',
};

function SettlementTotals({ data }: { data: Settlement | SettlementPreview }) {
  const shipments = 'shipments' in data ? data.shipments.length : data.shipmentCount;
  const deductions = 'deductions' in data ? data.deductions.length : data.deductionCount;
  const freight = settlementFreight(data);
  return <>
    <dl className="rc-money">
      <div><dt>COD đủ điều kiện · {amount.format(shipments)} vận đơn</dt><dd>{vnd(data.grossVnd)}</dd></div>
      <div><dt>Khấu trừ đã duyệt · {amount.format(deductions)} khoản</dt><dd>{vnd(data.deductionsVnd)}</dd></div>
    </dl>
    {deductions > 0 && <section className="rc-freight" aria-label="Cước trong kỳ quyết toán">
      <h3>Cước trong kỳ quyết toán</h3>
      <dl>
        <div><dt>Dư nợ cước</dt><dd>{vnd(freight.outstanding)}</dd></div>
        <div><dt>Đang giữ chỗ</dt><dd>{vnd(freight.reserved)}</dd></div>
        <div><dt>Đã khấu trừ</dt><dd>{vnd(freight.deducted)}</dd></div>
        <div><dt>Còn có thể phân bổ</dt><dd>{vnd(freight.available)}</dd></div>
      </dl>
      <p>{freight.reserved !== '0' ? 'Dư nợ gồm cả cước đang giữ chỗ. Khoản này chưa được trừ và không thể phân bổ lại.'
        : freight.deducted !== '0' ? data.netVnd === '0' ? 'Cước đã được trừ khi duyệt quyết toán có số ròng bằng 0.'
          : 'Cước đã được trừ sau khi đối chiếu biên nhận chi thành công.'
        : 'Chỉ tính các khoản cước đã duyệt trong dự tính này. Cước sẽ được giữ chỗ khi lập quyết toán.'}</p>
    </section>}
  </>;
}

function SettlementEstimate({ data, prepare }: { data: SettlementPreview; prepare?: () => void }) {
  const [confirmed, setConfirmed] = useState(false);
  const negative = BigInt(data.netVnd) < 0n;
  return <section className="rc-period rc-settlement" aria-label="Dự tính quyết toán COD">
    <header>
      <div><h2>Dự tính quyết toán ngày {formatDay(data.businessDate)}</h2>
        <p role="status" className={negative ? 'rc-excluded' : undefined}>
          {negative ? 'Khấu trừ vượt tổng COD. Cần kiểm tra lại các khoản trước khi quyết toán.'
            : data.netVnd === '0' ? 'Số ròng bằng 0. Không phát sinh lệnh chi.'
            : canReadSettlement ? 'Tra cứu lịch sử chi để kiểm tra kết quả thực tế.' : 'Số tiền có thể thay đổi trước khi duyệt.'}
        </p>
      </div>
      <div><span>{negative ? 'Chênh lệch' : 'Dự kiến chi'}</span><strong>{vnd(data.netVnd)}</strong></div>
    </header>
    <p className="rc-reference">Mã kỳ <code>{data.periodId}</code></p>
    <SettlementTotals data={data} />
    {!negative && prepare && <div className="rc-confirm">
      <label><input type="checkbox" checked={confirmed} onChange={e => setConfirmed(e.target.checked)} />
        <span>Tôi đã kiểm tra số COD và khấu trừ ngày {formatDay(data.businessDate)}.
          Bản quyết toán sẽ chờ duyệt. Chưa phát sinh lệnh chi.</span>
      </label>
      <button type="button" className="cp-primary" disabled={!confirmed} onClick={prepare}>Lập quyết toán</button>
    </div>}
  </section>;
}

function SettlementHistory({ data, advance }: { data: Settlement; advance?: (action: 'APPROVE' | 'PAYOUT') => void }) {
  const [confirmed, setConfirmed] = useState(false);
  const payout = useRef<HTMLDialogElement>(null);
  const current = data.events.at(-1)!;
  const next = current.stage === 'PREPARED' && approveEnabled ? 'APPROVE'
    : current.stage === 'APPROVED' && data.netVnd !== '0' && payoutEnabled ? 'PAYOUT' : undefined;
  const paid = current.stage === 'SUCCEEDED';
  return <section className="rc-period rc-settlement fg-columns" aria-label="Quyết toán COD">
    <div className="fg-summary">
    <header>
      <div><h2>Quyết toán ngày {formatDay(data.businessDate)}</h2>
        <p role="status" className={paid ? 'rc-matched' : 'rc-excluded'}>{stages[current.stage]}
          {data.netVnd === '0' && ' · Không phát sinh lệnh chi'}</p>
      </div>
      <div><span>{paid ? 'Đã chi' : 'Số ròng'}</span><strong>{vnd(data.netVnd)}</strong></div>
    </header>
    <p className="rc-reference">Mã quyết toán <code>{data.settlementId}</code> · Mã kỳ <code>{data.periodId}</code></p>
    <SettlementTotals data={data} />
    </div>
    <div className="fg-lines">
    <section className="rc-events" aria-label="Lịch sử xử lý">
      <h3>Lịch sử xử lý · Giờ Việt Nam</h3>
      <ol>{data.events.map(event => <li key={event.reference}>
        <time dateTime={event.recordedAt}>{clock.format(new Date(event.recordedAt))}</time>
        <div><strong>{stages[event.stage]}</strong>
          {event.resultReceipt && <p>Biên nhận kết quả <code>{event.resultReceipt}</code></p>}
          <details><summary>Mã sự kiện</summary><code>{event.reference}</code></details>
        </div>
      </li>)}</ol>
    </section>
    {data.deductions.length > 0 && <div className="fc-table" tabIndex={0} role="region" aria-label="Các khoản khấu trừ">
      <table role="table">
        <caption>Khấu trừ đã duyệt</caption>
        <thead role="rowgroup"><tr role="row"><th scope="col">Khoản cước và chứng từ</th><th scope="col">Số tiền</th></tr></thead>
        <tbody role="rowgroup">{data.deductions.map(row => <tr key={row.chargeId} role="row">
          <th scope="row" role="rowheader"><span className="rc-label" aria-hidden="true">Khoản cước</span><code>{row.chargeId}</code>
            <details><summary>Chứng từ · Phiên bản {row.version}</summary><code>{row.evidenceId}</code></details>
          </th>
          <td role="cell"><span className="rc-label" aria-hidden="true">Khấu trừ</span>{vnd(row.amountVnd)}</td>
        </tr>)}</tbody>
      </table>
    </div>}
    <div className="fc-table" tabIndex={0} role="region" aria-label="Vận đơn quyết toán">
      <table role="table">
        <caption>COD theo vận đơn</caption>
        <thead role="rowgroup"><tr role="row"><th scope="col">Mã vận đơn</th><th scope="col">Số tiền</th></tr></thead>
        <tbody role="rowgroup">{data.shipments.map(row => <tr key={row.shipmentId} role="row">
          <th scope="row" role="rowheader"><span className="rc-label" aria-hidden="true">Mã vận đơn</span><code>{row.shipmentId}</code></th>
          <td role="cell"><span className="rc-label" aria-hidden="true">COD</span>{vnd(row.amountVnd)}</td>
        </tr>)}</tbody>
      </table>
    </div>
    </div>
    {next && advance && <div className="rc-confirm">
      <label><input type="checkbox" checked={confirmed} onChange={e => setConfirmed(e.target.checked)} />
        <span>{next === 'APPROVE'
          ? 'Tôi đã đối chiếu vận đơn và khoản khấu trừ. Duyệt số ròng ' + vnd(data.netVnd) + '.'
          : 'Tôi không phải người duyệt. Tôi xác nhận yêu cầu chi mô phỏng ' + vnd(data.netVnd) + '.'}</span>
      </label>
      <button type="button" className="cp-primary" disabled={!confirmed} onClick={() => next === 'PAYOUT' ? payout.current?.showModal() : advance(next)}>
        {next === 'APPROVE' ? 'Duyệt quyết toán' : 'Yêu cầu chi mô phỏng'}
      </button>
      {next === 'PAYOUT' && <dialog ref={payout} className="fg-dialog" aria-labelledby="payout-title">
        <h2 id="payout-title">Xác nhận chi mô phỏng</h2>
        <div className="fg-highlight">Thực chi kỳ {formatDay(data.businessDate)}<strong>{vnd(data.netVnd)}</strong></div>
        <dl className="fg-record">
          <div><dt>Mã quyết toán</dt><dd>{data.settlementId}</dd></div>
          <div><dt>Biên nhận duyệt</dt><dd>{current.reference}</dd></div>
        </dl>
        <p className="fg-warning">Không chuyển tiền thật. Nếu mất kết nối, tra biên nhận của lệnh này trước khi thao tác tiếp.</p>
        <footer><button type="button" className="ap-secondary" onClick={() => payout.current?.close()}>Quay lại</button>
          <button type="button" className="cp-primary" disabled={!confirmed} onClick={() => {
            if (payout.current?.open && confirmed) { payout.current.close(); advance('PAYOUT'); }
          }}>Chi mô phỏng</button></footer>
      </dialog>}
    </div>}
  </section>;
}

function Preview({ data, close }: { data: ReconciliationPreview; close?: () => void }) {
  const [confirmed, setConfirmed] = useState(false);
  return <section className="rc-period" aria-label="Kết quả xem trước">
    <header>
      <div><h2>Kỳ {data.businessDate.split('-').reverse().join('/')} · Chưa chốt</h2>
        <p>{amount.format(data.matchedCount)} trên {amount.format(data.lineCount)} vận đơn đủ điều kiện đối soát</p>
      </div>
      <div><span>Tổng tạm khớp</span><strong>{vnd(data.matchedVnd)}</strong></div>
    </header>
    {data.demoCutoff && <p className="rc-reference">Kỳ demo tính đến trước <time dateTime={data.demoCutoff}>
      {clock.format(new Date(data.demoCutoff))}</time> (giờ Việt Nam). Các khoản phát sinh từ mốc này chuyển sang kỳ sau.</p>}
    <p className="rc-reference">Còn {amount.format(data.lineCount - data.matchedCount)} vận đơn chưa khớp. Số liệu có thể thay đổi trước khi chốt kỳ.</p>
    {close && <div className="rc-confirm">
      <label><input type="checkbox" checked={confirmed} onChange={e => setConfirmed(e.target.checked)} />
        <span>Tôi đã kiểm tra số liệu ngày {formatDay(data.businessDate)}. Sau khi chốt, kỳ này không thể sửa.
          Các khoản chưa khớp vẫn cần đối chiếu.</span>
      </label>
      <button type="button" className="cp-primary" disabled={!confirmed} onClick={close}>Chốt kỳ</button>
    </div>}
  </section>;
}

function Ledger({ data, selection, change }: {
  data: HistoryPage; selection: Selection; change: (selection: Selection) => void;
}) {
  const { period, lines, continuation } = data;
  const [inspected, inspect] = useState<string>();
  const selected = lines.find(line => line.shipmentId === inspected);
  const { cursors, view } = selection;
  return <section className="rc-period" aria-label="Kết quả đối soát">
    <header>
      <div><h2>Kỳ {period.businessDate.split('-').reverse().join('/')}</h2>
        <p>Đã chốt lúc <time dateTime={period.closedAt}>{clock.format(new Date(period.closedAt))}</time> · Giờ Việt Nam</p>
      </div>
      <div><span>Tổng đã khớp toàn kỳ</span><strong>{vnd(period.matchedVnd)}</strong></div>
    </header>
    <p className="rc-reference">Mã kỳ <code>{period.periodId}</code> · {amount.format(period.lineCount)} vận đơn toàn kỳ</p>
    {lines.length === 0 ? <p role="status">Không có vận đơn bị loại khi chốt kỳ này.</p> : <>
      <div className="fg-columns">
      <div className="fg-lines fc-table" tabIndex={0} role="region" aria-label="Chi tiết từng vận đơn">
        <table role="table">
          <caption>{view === 'exceptions' ? 'Vận đơn bị loại tại thời điểm chốt' : 'Đối soát theo vận đơn'}</caption>
          <thead role="rowgroup"><tr role="row"><th scope="col">Mã vận đơn</th><th scope="col">Phải thu</th><th scope="col">Đã thu</th>
            <th scope="col">Quỹ chấp nhận</th><th scope="col">Kết quả</th></tr></thead>
          <tbody role="rowgroup">{lines.map(line => <tr role="row" key={line.shipmentId}>
            <th role="rowheader" scope="row"><span className="rc-label" aria-hidden="true">Mã vận đơn</span><button className="fg-inspect" aria-pressed={selected === line} onClick={() => inspect(line.shipmentId)}>{line.shipmentId}</button>
              {line.collectionId && <details><summary>Chứng từ</summary>
                <p>Thu tiền <code>{line.collectionId}</code></p>
                {line.countReceiptId && <p>Kiểm đếm <code>{line.countReceiptId}</code></p>}
              </details>}</th>
            <td role="cell"><span className="rc-label" aria-hidden="true">Phải thu</span>{vnd(line.expectedVnd)}</td>
            <td role="cell"><span className="rc-label" aria-hidden="true">Đã thu</span>{line.collectedVnd === null ? <span>Chưa có chứng từ</span> : vnd(line.collectedVnd)}</td>
            <td role="cell"><span className="rc-label" aria-hidden="true">Quỹ chấp nhận</span>{line.acceptedVnd === null ? <span>Chưa có biên nhận</span> : vnd(line.acceptedVnd)}</td>
            <td role="cell"><span className="rc-label" aria-hidden="true">Kết quả</span><span className={line.outcome === 'MATCHED' ? 'rc-matched' : 'rc-excluded'}>{outcomes[line.outcome]}</span></td>
          </tr>)}</tbody>
        </table>
      </div>
      <aside className="fg-summary">
        {selected ? <>
          <h3>{selected.outcome === 'FINANCIAL_HOLD' ? 'Khoản tạm giữ' : 'Chứng từ vận đơn'}</h3>
          <div className="fg-highlight">{outcomes[selected.outcome]}<strong>{vnd(selected.expectedVnd)}</strong></div>
          <dl className="fg-record">
            <div><dt>Vận đơn</dt><dd>{selected.shipmentId}</dd></div>
            <div><dt>Thu tiền</dt><dd>{selected.collectionId ?? 'Chưa có chứng từ'}</dd></div>
            <div><dt>Kiểm đếm</dt><dd>{selected.countReceiptId ?? 'Chưa có biên nhận'}</dd></div>
            <div><dt>Quỹ chấp nhận</dt><dd>{selected.acceptedVnd === null ? 'Chưa xác minh' : vnd(selected.acceptedVnd)}</dd></div>
          </dl>
          {selected.outcome !== 'MATCHED' && <p className="fg-warning">Khoản này chưa đủ điều kiện quyết toán tại thời điểm chốt kỳ.</p>}
          <button type="button" className="ap-secondary" onClick={() => inspect(undefined)}>Xem tổng hợp</button>
        </> : <>
          <h3>Tổng hợp kỳ</h3>
          <div className="fg-highlight">Đã khớp<strong>{vnd(period.matchedVnd)}</strong></div>
          <p>Chọn mã vận đơn để xem khoản thu và biên nhận kiểm đếm.</p>
          {view === 'history' && <button type="button" className="ap-secondary" onClick={() =>
            change({ ...selection, period, view: 'exceptions', cursors: [] })}>Xem khoản bị loại</button>}
        </>}
      </aside>
      </div>
      <nav className="fc-actions" aria-label="Phân trang đối soát">
        <button className="ap-secondary" disabled={!cursors.length}
          onClick={() => change({ ...selection, period, cursors: cursors.slice(0,-1) })}>Trang trước</button>
        <span role="status">Trang {cursors.length + 1} · {lines.length} vận đơn</span>
        <button className="ap-secondary" disabled={!continuation}
          onClick={() => continuation && change({ ...selection, period, cursors: [...cursors,continuation] })}>Trang sau</button>
      </nav>
    </>}
  </section>;
}

function History({ client, expire, tab, day }: { client: Client; expire: () => void; tab: string | null; day: string | null }) {
  const [date, setDate] = useState(businessDate(day) ? day : '');
  const [view, setView] = useState<Request['view']>(tab === 'exceptions' || (tab === 'preview' && canPreview) || (tab === 'settlement' && canReadSettlement)
    || (tab === 'settlementPreview' && canPreviewSettlement) ? tab : 'history');
  const [preview, setPreview] = useState<ReconciliationPreview>();
  const [settlement, setSettlement] = useState<Settlement | null>();
  const [estimate, setEstimate] = useState<SettlementPreview>();
  const [receipt, setReceipt] = useState<Period>();
  const [prepared, setPrepared] = useState<SettlementReceipt>();
  const [closing, setClosing] = useState<'close' | 'settlement' | 'lookup'>();
  const [operationKey, setOperationKey] = useState('');
  const issued = unifiedFinance ? operationKey.trim() : undefined;
  const keyValid = !unifiedFinance || financeUuid(issued);
  const unresolved = client.pendingSettlement();
  const pending = client.pendingDate();
  const [result, setResult] = useState<{ selection: Selection; data: HistoryPage }>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [retry, setRetry] = useState<Request>();
  const sequence = useRef(0);
  const heading = useRef<HTMLDivElement>(null);
  function clear() { setOperationKey(''); setPrepared(undefined); setReceipt(undefined); setPreview(undefined); setSettlement(undefined); setEstimate(undefined); setResult(undefined); setError(''); setRetry(undefined); }
  useEffect(() => {
    const invalidate = () => { sequence.current++; };
    const hide = () => {
      if (document.hidden) { invalidate(); setBusy(false); clear(); }
    };
    document.addEventListener('visibilitychange', hide);
    return () => { document.removeEventListener('visibilitychange', hide); invalidate(); };
  }, []);
  async function processSettlement(command?: SettlementCommand) {
    if (closing || busy || !canReadSettlement || (command?.action === 'PREPARE' && !prepareEnabled)
        || (command?.action === 'APPROVE' && !approveEnabled) || (command?.action === 'PAYOUT' && !payoutEnabled)) return;
    const serial = ++sequence.current;
    clear();
    setClosing(command ? 'settlement' : 'lookup');
    try {
      const value = await (!command ? client.recoverSettlement() : command.action === 'PREPARE'
        ? client.prepareSettlement(command.data, issued) : client.advanceSettlement(command.action, command.data, issued));
      if (serial !== sequence.current || document.hidden) return;
      if (!value) { setError('Chưa tìm thấy biên nhận. Hãy giữ trang này mở và tra lại sau.'); return; }
      setDate(value.businessDate);
      setView('settlement');
      setPrepared(value);
    } catch (failure) {
      if (serial !== sequence.current) return;
      const status = failure instanceof CustomerApiError ? failure.status : undefined;
      if (status === 401) expire();
      else if (status === 403) setError('Bạn chưa có quyền thực hiện thao tác này cho người hưởng đã chọn.');
      else if (client.pendingSettlement()) setError('Chưa xác minh được kết quả. Hãy tra biên nhận lệnh gốc.');
      else if (status === 409) setError('Dữ liệu đã thay đổi. Kiểm tra lịch sử quyết toán và tính lại số ròng.');
      else setError('Không thể xử lý quyết toán. Hãy kiểm tra lại kỳ và các khoản khấu trừ.');
    } finally {
      setClosing(undefined);
      if (serial === sequence.current) heading.current?.focus();
    }
  }
  async function finish(summary?: ReconciliationPreview) {
    if (busy || closing) return;
    const serial = ++sequence.current;
    clear();
    setClosing(summary ? 'close' : 'lookup');
    try {
      const value = await (summary ? client.close(summary, issued) : client.recover());
      if (serial === sequence.current && !document.hidden) {
        setDate(value.businessDate);
        setView('history');
        setReceipt(value);
      }
    } catch (failure) {
      if (serial !== sequence.current) return;
      const status = failure instanceof CustomerApiError ? failure.status : undefined;
      if (status === 401) { expire(); return; }
      if (status === 403) setError('Bạn không có quyền thực hiện thao tác này.');
      else if (client.pendingDate()) setError('Chưa xác minh được kết quả chốt kỳ.');
      else if (status === 409) setError('Kỳ hoặc chứng từ đã thay đổi. Kiểm tra lịch sử và xem lại số liệu trước khi chốt.');
      else setError('Không thể gửi yêu cầu. Hãy xem lại số liệu kỳ trước khi tiếp tục.');
    } finally {
      setClosing(undefined);
      if (serial === sequence.current) heading.current?.focus();
    }
  }
  async function change(selection: Request) {
    if (closing) return;
    const serial = ++sequence.current;
    setView(selection.view);
    clear(); setBusy(true);
    try {
      if (selection.view === 'settlementPreview') {
        if (!canPreviewSettlement) return;
        const summary = await client.settlementPreview(selection.date);
        if (serial === sequence.current && !document.hidden) setEstimate(summary);
        return;
      }
      if (selection.view === 'settlement') {
        if (!canReadSettlement) return;
        const record = await client.settlement(selection.date);
        if (serial === sequence.current && !document.hidden) setSettlement(record);
        return;
      }
      if (selection.view === 'preview') {
        const summary = await client.preview(selection.date);
        if (serial === sequence.current && !document.hidden) setPreview(summary);
        return;
      }
      const prefix = selection.cursors.at(-1);
      const data = await client.history(selection.view, {
        businessDate: selection.date, limit: 20, afterShipment: prefix?.afterShipment,
      }, selection.period, prefix);
      if (serial === sequence.current && !document.hidden) setResult({ selection, data });
    } catch (failure) {
      if (serial !== sequence.current) return;
      const status = failure instanceof CustomerApiError ? failure.status : undefined;
      if (status === 401) { expire(); return; }
      if (status === 403 || status === 404) setError(selection.view === 'settlement' || selection.view === 'settlementPreview'
        ? 'Không thể truy cập quyết toán. Hãy kiểm tra quyền xem của bạn cho người hưởng này.'
        : 'Bạn không có quyền xem kỳ đối soát của người hưởng này.');
      else if (status === 400 || failure instanceof CustomerApiError && failure.code === 'VALIDATION_FAILED')
        setError('Hãy chọn ngày nghiệp vụ hợp lệ.');
      else {
        setError(selection.view === 'settlementPreview' ? 'Chưa tính được số ròng. Kiểm tra ngày và kỳ đối soát đã chốt rồi thử lại.'
          : selection.view === 'settlement' ? 'Chưa xác minh được quyết toán. Hãy tra cứu lại trước khi kết luận về kết quả chi.'
          : selection.view === 'preview'
          ? 'Chưa xác minh được kỳ mở. Hãy kiểm tra chứng từ thu, nộp, đóng ca và hồ sơ kiểm soát của từng vận đơn. Nếu kỳ đã chốt, hãy tra cứu lịch sử.'
          : 'Chưa xác minh được kỳ đã chốt. Kiểm tra ngày nghiệp vụ hoặc thử lại.');
        setRetry(selection);
      }
    } finally {
      if (serial === sequence.current) {
        setBusy(false);
        heading.current?.focus();
      }
    }
  }
  return <section className="fc-workbench rc-workbench">
    <header><h1>{tab === 'settlement' ? 'Quyết toán và chi trả' : tab === 'settlementPreview' ? 'Dự tính quyết toán'
      : tab === 'exceptions' ? 'Chênh lệch và khoản tạm giữ' : tab === 'freight' ? 'Điều chỉnh cước' : tab === 'review' ? 'Hồ sơ đối chứng' : 'Đối soát COD'}</h1><p>{canPreview ? 'Xem trước kỳ mở hoặc tra cứu kỳ đã chốt theo ngày nghiệp vụ ở Việt Nam.'
      : 'Tra cứu số tiền và chứng từ tại thời điểm chốt kỳ theo ngày nghiệp vụ ở Việt Nam.'}</p></header>
    {(tab === 'review' || tab === 'freight') && <FinanceReviewActions client={client} expire={expire} view={tab} />}
    {canReadSettlement && unresolved && !closing && <section className="rc-confirm rc-pending" aria-label="Quyết toán cần xác minh">
      <p>Chờ kết quả {unresolved.action === 'PAYOUT' ? 'chi mô phỏng' : unresolved.action === 'APPROVE' ? 'duyệt quyết toán' : 'lập quyết toán'} ngày {formatDay(unresolved.date)}. Giữ trang này mở và tra lệnh gốc trước khi thao tác tiếp.</p>
      <button type="button" className="ap-secondary" disabled={busy} onClick={() => void processSettlement()}>Tra biên nhận quyết toán</button>
    </section>}
    {closeEnabled && pending && !closing && <section className="rc-confirm rc-pending" aria-label="Kỳ cần xác minh">
      <p>Đang chờ biên nhận ngày {formatDay(pending)}. Giữ trang này mở để tra cứu lệnh gốc. Không gửi lại lệnh chốt.</p>
      <button type="button" className="ap-secondary" disabled={busy} onClick={() => void finish()}>Tra biên nhận</button>
    </section>}
    <form className="fc-filters" onSubmit={event => {
      event.preventDefault();
      if (!busy && !closing) void change(view === 'history' || view === 'exceptions' ? { date, view, cursors: [] } : { date, view });
    }}>
      <label>Ngày nghiệp vụ<input type="date" required value={date} disabled={busy || !!closing} max="9999-12-31"
        onChange={e => { setDate(e.target.value); clear(); }} /></label>
      <label>Phạm vi hiển thị<select value={view} disabled={busy || !!closing}
        onChange={e => {
          const selected = e.target.value;
          if (selected === 'history' || selected === 'exceptions' || (canPreview && selected === 'preview')
              || (canPreviewSettlement && selected === 'settlementPreview')
              || (canReadSettlement && selected === 'settlement')) { setView(selected); clear(); }
        }}>
        <option value="history">{canPreview ? 'Đã chốt · Tất cả vận đơn' : 'Tất cả vận đơn'}</option>
        <option value="exceptions">Chỉ vận đơn bị loại</option>
        {canPreviewSettlement && <option value="settlementPreview">Dự tính quyết toán kỳ đã chốt</option>}
        {canReadSettlement && <option value="settlement">Quyết toán và lịch sử chi</option>}
        {canPreview && <option value="preview">Xem trước kỳ chưa chốt</option>}
      </select></label>
      <button className="cp-primary" type="submit" disabled={busy || !!closing}>Tra cứu</button>
    </form>
    {unifiedFinance && !pending && !unresolved && !closing && !busy && (
      (preview && closeEnabled) || (estimate && prepareEnabled && BigInt(estimate.netVnd) >= 0n)
      || (settlement && ((settlement.events.at(-1)?.stage === 'PREPARED' && approveEnabled)
        || (settlement.events.at(-1)?.stage === 'APPROVED' && settlement.netVnd !== '0' && payoutEnabled)))
    ) && <label className="rc-key">Mã thao tác chốt kỳ hoặc quyết toán
      <input autoComplete="off" value={operationKey} maxLength={36} aria-describedby="rc-key-hint"
        aria-invalid={!!operationKey && !keyValid} onChange={event => setOperationKey(event.target.value)} />
      <span id="rc-key-hint">{operationKey && !keyValid ? 'Mã phải là UUID gồm 36 ký tự.' : 'Nhập mã được phân công để mở thao tác xác nhận.'}</span>
    </label>}
    <div tabIndex={-1} ref={heading} aria-busy={busy || !!closing} aria-label="Kết quả tra cứu" role="region">
      {closing ? <p role="status">{closing === 'close' ? 'Đang chốt kỳ…' : closing === 'settlement' ? 'Đang xử lý quyết toán…' : 'Đang tra biên nhận…'}</p>
        : busy ? <p role="status">{view === 'settlementPreview' ? 'Đang tính số ròng…'
          : view === 'settlement' ? 'Đang tra cứu quyết toán…' : 'Đang đọc kỳ đối soát…'}</p> : error ? <>
        <p role="alert">{error}</p>{retry && <button className="ap-secondary" onClick={() => void change(retry)}>Thử lại</button>}
      </> : prepared ? <section className="rc-period" aria-label="Biên nhận quyết toán">
        <header><div><h2 role="status">{stages[prepared.stage]} · {formatDay(prepared.businessDate)}</h2>
          {prepared.stage === 'PREPARED' && <p>Chờ duyệt. Chưa phát sinh lệnh chi.</p>}
          {prepared.stage === 'APPROVED' && <p>{prepared.netVnd === '0' ? 'Không phát sinh lệnh chi.' : 'Cần người khác thực hiện chi.'}</p>}</div>
          <div><span>Số ròng</span><strong>{vnd(prepared.netVnd)}</strong></div></header>
        <p className="rc-reference">Mã quyết toán <code>{prepared.settlementId}</code></p>
        <p className="rc-reference">Biên nhận <code>{prepared.receiptId}</code></p>
        {prepared.resultReceipt && <p className="rc-reference">Biên nhận kết quả <code>{prepared.resultReceipt}</code></p>}
        <div className="rc-confirm"><button type="button" className="ap-secondary"
          onClick={() => void change({ view: 'settlement', date: prepared.businessDate })}>Xem lịch sử quyết toán</button></div>
      </section> : estimate ? <SettlementEstimate data={estimate}
        prepare={prepareEnabled && keyValid && !pending && !unresolved ? () => void processSettlement({ action: 'PREPARE', data: estimate }) : undefined} />
        : settlement === null ? <p role="status">Chưa có quyết toán cho ngày {formatDay(date)}.</p>
        : settlement ? <SettlementHistory data={settlement} advance={!keyValid || pending || unresolved ? undefined
          : action => void processSettlement({ action, data: settlement })} /> : receipt ? <section className="rc-period" aria-label="Biên nhận chốt kỳ">
        <header><div><h2><span role="status">Đã chốt kỳ {formatDay(receipt.businessDate)}</span></h2>
          <p>{clock.format(new Date(receipt.closedAt))} · {amount.format(receipt.lineCount)} vận đơn</p></div>
          <div><span>Tổng đã khớp</span><strong>{vnd(receipt.matchedVnd)}</strong></div>
        </header>
        <p className="rc-reference">Mã kỳ <code>{receipt.periodId}</code></p>
        <div className="rc-confirm"><button type="button" className="ap-secondary"
          onClick={() => void change({ view: 'history', date: receipt.businessDate, period: receipt, cursors: [] })}>
          Xem vận đơn trong kỳ</button></div>
      </section> : preview ? <Preview data={preview}
        close={closeEnabled && keyValid && !pending && !unresolved ? () => void finish(preview) : undefined} /> : result ? <Ledger key={result.selection.date + result.selection.view} {...result} change={change} /> : <p>Chọn ngày và nhấn Tra cứu để xem kết quả.</p>}
    </div>
    {tab !== 'review' && tab !== 'freight'
      && <FinanceReviewActions client={client} expire={expire} view={tab} />}
  </section>;
}

export default function ReconciliationPage({ organization, loginForm }: {
  organization: string; loginForm: (login: (email: string, password: string) => Promise<void>) => ReactNode;
}) {
  const [personal, setPersonal] = useState(false);
  const [scope, setScope] = useState(organization);
  const [target, setTarget] = useState(unifiedFinance ? '' : organization);
  if (!target) return <InternalShell portal="finance" contextLabel="FINANCE" name="Đối soát COD" path="/finance/reconciliation"
    authenticated={false} logoutLabel="Đăng xuất Finance">
    <section className="fc-workbench rc-workbench">
      <header><h1>Đối soát COD</h1><p>Chọn người hưởng theo hồ sơ được phân công trước khi đăng nhập Finance.</p></header>
      <form className="fc-filters" onSubmit={event => { event.preventDefault(); if (financeUuid(scope.trim())) setTarget(scope.trim()); }}>
        <label>Người hưởng<select value={personal ? 'PERSONAL' : 'MERCHANT'} onChange={event => {
          const selected = event.target.value === 'PERSONAL';
          setPersonal(selected);
          setScope(selected ? '' : organization);
        }}>
          <option value="MERCHANT">Doanh nghiệp</option><option value="PERSONAL">Cá nhân</option>
        </select></label>
        <label>{personal ? 'Mã người hưởng' : 'Mã tổ chức'}<input autoComplete="off" required maxLength={36}
          aria-invalid={!!scope && !financeUuid(scope.trim())} value={scope} onChange={event => setScope(event.target.value)} /></label>
        <button className="cp-primary" disabled={!financeUuid(scope.trim())} type="submit">Tiếp tục</button>
      </form>
      {scope && !financeUuid(scope.trim()) && <p role="alert">Nhập đúng mã UUID gồm 36 ký tự.</p>}
    </section>
  </InternalShell>;
  return <ScopedSession organization={target} personal={personal} loginForm={loginForm} reset={() => setTarget('')} />;
}

function ScopedSession({ organization, personal, loginForm, reset }: {
  organization: string; personal: boolean; loginForm: (login: (email: string, password: string) => Promise<void>) => ReactNode;
  reset: () => void;
}) {
  const [client] = useState(() => reconciliationSession(organization, undefined, personal));
  const [params] = useSearchParams();
  const tab = params.get('view'), day = params.get('day');
  const [expires, setExpires] = useState<number>();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  function expire() { setExpires(undefined); setError('Phiên Finance đã hết hạn. Vui lòng đăng nhập lại.'); }
  useEffect(() => {
    if (!expires) return;
    const timer = window.setTimeout(expire, Math.max(0, expires - Date.now()));
    const check = () => { if (Date.now() >= expires) expire(); };
    window.addEventListener('pageshow', check);
    return () => { clearTimeout(timer); window.removeEventListener('pageshow', check); };
  }, [expires]);
  async function login(email: string, password: string) {
    setError('');
    setExpires(await client.start({ email, password }));
  }
  async function logout() {
    setExpires(undefined); setBusy(true); setError('');
    try { await client.logout(); }
    catch { setError('Không thể xác minh đăng xuất. Đăng nhập lại để kiểm tra phiên.'); }
    finally { setBusy(false); }
  }
  return <InternalShell portal="finance" contextLabel="FINANCE" name="Đối soát COD" path="/finance/reconciliation"
    authenticated={!!expires} environment={expires ? 'TEST' : undefined} busy={busy}
    logoutLabel="Đăng xuất Finance" logout={expires ? () => void logout() : undefined}>
    {error && <p role="alert">{error}</p>}
    {unifiedFinance && <div className="rc-scope"><span>{personal ? 'Cá nhân' : 'Doanh nghiệp'} · <code>{organization}</code></span>
      {!expires && !busy && <button type="button" className="ap-secondary" onClick={reset}>Đổi người hưởng</button>}</div>}
    {busy ? <p role="status">Đang đăng xuất…</p> : expires
      ? tab === 'overview' && canPreview && !client.pendingDate() && !client.pendingSettlement() && !client.pendingReview()
        ? <CodOverview client={client} expire={expire} />
        : <History key={JSON.stringify([tab, day])} tab={tab} day={day} client={client} expire={expire} />
      : loginForm(login)}
  </InternalShell>;
}

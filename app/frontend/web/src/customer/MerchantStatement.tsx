import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import type { BusinessContext } from './business-data';
import { CustomerApiError, customerClient } from './client';
import { unifiedCod } from './merchant-statement-target';
import { shipmentDate } from './shipment-management';
import { codHistory, type CodHistory, statementOnDate, shipmentCod, statementDetail, type ShipmentCod, type StatementDetail, type StatementSummary } from './merchant-statement-data';
import './merchant-statement.css';

const payments: Record<StatementSummary['payment'], string> = {
  APPROVED: 'Đã duyệt, chờ chi', AWAITING_RESULT: 'Đang chờ kết quả chi',
  NOT_REQUIRED: 'Đã phân bổ hết, không cần chi', PAID: 'Đã chi', FAILED: 'Chi không thành công',
};
const vnd = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' });
const money = (value: string) => vnd.format(BigInt(value));

const formatDay = (day: string) => day.split('-').reverse().join('/');
type Context = BusinessContext | null;
function denied(error: unknown) {
  return error instanceof CustomerApiError
    && ([401, 403, 404].includes(error.status) || ['SESSION_CHANGED', 'SESSION_INVALID'].includes(error.code));
}

function ShipmentLink({ shipment, context }: { shipment: string; context: Context }) {
  if (context && !context.permissions.includes('shipment.draft.read')) return <>{shipment}</>;
  const path = context ? '/merchant/' + context.organizationId : '/personal';
  return <Link to={path + '/shipments/' + shipment + '?tab=fees'} state={context ? undefined : { analyticsReturn: '/personal/statements' }}>
    {unifiedCod() ? 'AP-SIM-' + shipment.replaceAll('-', '') : shipment}
  </Link>;
}

type Result = { state: 'loading' | 'empty' | 'denied' | 'unavailable' | 'invalid' }
  | { state: 'ready'; data: StatementDetail };

function Lines({ label, items, context }: { label: string; items: StatementDetail['shipments']; context?: Context }) {
  return <section className="pw-panel">
    <header className="pw-panel-heading"><h2>{label} ({items.length})</h2></header>
    {items.length ? <table aria-label={label}>
      <thead><tr><th scope="col">Mã tham chiếu</th><th scope="col">Số tiền</th></tr></thead>
      <tbody>{items.map(item => <tr key={item.reference}>
        <th scope="row">{context !== undefined
          ? <ShipmentLink context={context} shipment={item.reference} /> : item.reference}</th><td>{money(item.amountVnd)}</td>
      </tr>)}</tbody>
    </table> : <p>Kỳ này không có khoản khấu trừ.</p>}
  </section>;
}

function Breakdown({ data, context }: { data: StatementDetail; context: Context }) {
  const row = data.summary;
  return <div className="mw-split statement-detail">
    <section className="pw-panel">
      <header className="pw-panel-heading"><h2>Kỳ {formatDay(row.businessDate)}</h2>
        <strong data-payment={row.payment}>{payments[row.payment]}</strong></header>
      <dl>
        <div><dt>COD đủ điều kiện</dt><dd>{money(row.grossVnd)}</dd></div>
        <div><dt>Khấu trừ</dt><dd>{money(row.deductionsVnd)}</dd></div>
        <div><dt>{row.payment === 'PAID' ? 'Đã chi mô phỏng' : 'Số tiền sau khấu trừ'}</dt><dd>{money(row.netVnd)}</dd></div>
      </dl>
      <p>Mã quyết toán · {row.settlement}</p>
    </section>
    <div className="se-column">
      <Lines label="Vận đơn" items={data.shipments} context={context} />
      <Lines label="Khoản khấu trừ" items={data.deductions} />
    </div>
  </div>;
}

function Balances({ totals }: { totals: CodHistory['totals'] }) {
  return <section className="pw-panel cod-balances" aria-label="Đối chiếu tiền thu hộ">
    <header><h2>Tổng COD đã thu</h2><strong>{money(totals.collectedVnd)}</strong></header>
    <dl>
      <div><dt>Chờ đối soát</dt><dd>{money(totals.pendingReconciliationVnd)}</dd></div>
      <div data-held={totals.heldVnd !== '0'}><dt>Tạm giữ (HOLD)</dt><dd>{money(totals.heldVnd)}</dd></div>
      <div><dt>Chờ quyết toán</dt><dd>{money(totals.pendingSettlementVnd)}</dd></div>
      <div><dt>Đã khấu trừ</dt><dd>{money(totals.deductionsVnd)}</dd></div>
      <div><dt>Chờ chi trả</dt><dd>{money(totals.pendingPayoutVnd)}</dd></div>
      <div><dt>Đã chi trả</dt><dd>{money(totals.paidVnd)}</dd></div>
    </dl>
    <p>Tiền chờ chi và đã chi tính sau khấu trừ. Khoản chi chưa thành công vẫn nằm trong số chờ chi.</p>
  </section>;
}

function Transactions({ history, context, select, change }: {
  history: CodHistory; context: Context; select: (day: string) => void; change: (page: number) => void;
}) {
  return <section className="pw-panel cod-ledger" aria-labelledby="cod-ledger-title">
    <header className="pw-panel-heading"><h2 id="cod-ledger-title">Lịch sử giao dịch</h2>
      <span>{history.total.toLocaleString('vi-VN')} giao dịch</span></header>
    {!history.total ? <p>Chưa ghi nhận giao dịch thu hộ.</p> : <>
      <p>Mỗi vận đơn ghi nhận số tiền đã thu. Dòng quyết toán hiển thị tiền sau khấu trừ của cả kỳ.</p>
      <ul>{history.transactions.map(row => <li key={row.shipment ?? row.businessDate}>
        <div><span>{row.shipment ? 'Thu hộ' : 'Quyết toán'}</span>
          <time dateTime={row.recordedAt}>{shipmentDate(row.recordedAt)}</time></div>
        <div>{row.shipment && <ShipmentLink context={context} shipment={row.shipment} />}
          {row.businessDate && <button className="sd-link" type="button" onClick={() => select(row.businessDate!)}>
            Xem sao kê kỳ {formatDay(row.businessDate)}</button>}
        </div>
        <div className="cod-amount">
          <strong>{money(row.netVnd ?? row.grossVnd)}</strong>
          {row.deductionsVnd !== null && <small>Khấu trừ {money(row.deductionsVnd)}</small>}
          <span data-status={row.payment ?? row.reconciliation}>{row.payment ? payments[row.payment]
            : row.businessDate ? 'Đã vào sao kê' : row.reconciliation === 'HOLD' ? 'Tạm giữ'
              : row.reconciliation === 'MATCHED' ? 'Chờ quyết toán' : 'Chờ đối soát'}</span>
        </div>
      </li>)}</ul>
      {(history.total > 20 || history.page > 0) && <footer>
        <button type="button" className="pw-secondary" disabled={history.page === 0} onClick={() => change(history.page - 1)}>Trang trước</button>
        <span>Trang {history.page + 1} / {Math.ceil(history.total / 20)}</span>
        <button type="button" className="pw-secondary" disabled={(history.page + 1) * 20 >= history.total} onClick={() => change(history.page + 1)}>Trang sau</button>
      </footer>}
    </>}
  </section>;
}

export function MerchantStatement({ context }: { context: Context }) {
  const [date, setDate] = useState('');
  const [result, setResult] = useState<Result>();
  const sequence = useRef(0);
  const searchForm = useRef<HTMLFormElement>(null);
  const combined = unifiedCod();
  const hasHistory = combined && (!context || context.permissions.includes('shipment.draft.read')
    && context.permissions.includes('shipment.finance.read'));
  const organization = context?.organizationId ?? null;
  const [page, setPage] = useState(0);
  const [revision, setRevision] = useState(0);
  const [history, setHistory] = useState<CodHistory | 'denied' | 'unavailable'>();
  useEffect(() => {
    if (!hasHistory) return;
    let current = true;
    void customerClient.readStatement(context, { page }).then(value => {
      if (current) setHistory(codHistory(value, organization, page));
    }).catch(error => {
      if (current) setHistory(denied(error) ? 'denied' : 'unavailable');
    });
    return () => { current = false; };
  }, [context, hasHistory, organization, page, revision]);
  useEffect(() => () => { sequence.current++; }, []);
  function refresh(next: number) {
    sequence.current++;
    setResult(undefined);
    setHistory(undefined);
    setPage(next);
    setRevision(value => value + 1);
  }
  async function search(day = date) {
    const id = ++sequence.current;
    setResult({ state: 'loading' });
    try {
      const data = await statementOnDate(selector => {
        if (sequence.current !== id) throw new CustomerApiError('SESSION_CHANGED');
        return customerClient.readStatement(context, selector);
      }, organization, day);
      if (id === sequence.current) setResult(data ? { state: 'ready', data } : { state: 'empty' });
    } catch (error) {
      if (id !== sequence.current) return;
      if (denied(error) && hasHistory) setHistory('denied');
      setResult({ state: denied(error) ? 'denied' : error instanceof CustomerApiError
        && error.code === 'VALIDATION_FAILED' ? 'invalid' : 'unavailable' });
    }
  }
  const loading = result?.state === 'loading';
  return <section className="sd-page merchant-statement" aria-labelledby="statement-title">
    <header className="cod-heading"><div><h1 id="statement-title" tabIndex={-1}>{combined ? 'Tài chính & COD' : 'Bản kê COD'}</h1>
      <p>{context ? context.displayName + ' · Toàn doanh nghiệp' : 'Tài khoản cá nhân'}{combined && ' · Chi trả mô phỏng'}</p></div>
      {hasHistory && <button className="pw-secondary" type="button" disabled={!history} onClick={() => refresh(0)}>
        {history === 'unavailable' || history === 'denied' ? 'Thử lại' : 'Làm mới'}</button>}
    </header>
    {hasHistory && (!history ? <p role="status">Đang tải giao dịch…</p>
      : history === 'denied' ? <p role="alert">Không thể xem dữ liệu tài chính. Hãy kiểm tra quyền truy cập và phiên đăng nhập.</p>
      : history === 'unavailable' ? <p role="alert">Chưa xác minh được lịch sử giao dịch. Vui lòng thử lại.</p>
      : <Balances totals={history.totals} />)}
    <form ref={searchForm} className="pw-panel" onSubmit={event => { event.preventDefault(); if (!loading) void search(); }}>
      <label>Ngày đối soát (giờ Việt Nam)
        <input type="date" required min="0001-01-01" max="9999-12-31" value={date}
          onChange={event => { sequence.current++; setResult(undefined); setDate(event.currentTarget.value); }} />
      </label>
      <button className="pw-primary" type="submit" disabled={loading}>
        {loading ? 'Đang tra cứu…' : result?.state === 'unavailable' ? 'Thử lại' : 'Xem bản kê'}
      </button>
    </form>
    {!result && !hasHistory && <p>Chọn ngày đối soát để xem các vận đơn, khoản khấu trừ và trạng thái chi trả trong kỳ.</p>}
    <div role="status">{loading ? 'Đang kiểm tra bản kê…' : result?.state === 'empty'
      ? 'Chưa có bản kê cho ngày đã chọn.' : result?.state === 'ready'
        ? 'Đã tải bản kê cho ' + result.data.shipments.length + ' vận đơn.' : null}</div>
    {result?.state === 'invalid' && <p role="alert">Chọn một ngày đối soát hợp lệ.</p>}
    {result?.state === 'denied' && !hasHistory && <p role="alert">Không thể xem bản kê. Hãy kiểm tra phiên đăng nhập và quyền của bạn tại doanh nghiệp này.</p>}
    {result?.state === 'unavailable' && <p role="alert">Chưa xác minh được bản kê. Vui lòng thử lại.</p>}
    {result?.state === 'ready' && <Breakdown data={result.data} context={context} />}
    {typeof history === 'object' && <Transactions history={history} context={context} change={refresh} select={day => {
      setDate(day);
      searchForm.current?.querySelector('input')?.focus();
      void search(day);
    }} />}
  </section>;
}

export function ShipmentCodStatus({ context, shipment, expectedVnd }: { context: Context; shipment: string; expectedVnd?: number }) {
  const [result, setResult] = useState<{ cod: ShipmentCod; detail?: StatementDetail } | 'loading' | 'unavailable' | 'denied'>();
  const sequence = useRef(0);
  useEffect(() => () => { sequence.current++; }, []);
  async function load(includeStatement = false) {
    const id = ++sequence.current;
    setResult('loading');
    try {
      const cod = shipmentCod(await customerClient.readStatement(context, { shipment }), context?.organizationId ?? null, shipment);
      if (expectedVnd !== undefined && String(expectedVnd) !== cod.amountVnd) throw new CustomerApiError('RESPONSE_INVALID');
      if (id !== sequence.current) return;
      let detail: StatementDetail | undefined;
      if (includeStatement && cod.settlement) {
        detail = statementDetail(await customerClient.readStatement(context, { settlementId: cod.settlement }), cod.organization, cod.settlement);
        if (detail.summary.businessDate !== cod.businessDate || detail.summary.payment !== cod.payment
          || !detail.shipments.some(s => s.reference === shipment && s.amountVnd === cod.amountVnd)) {
          throw new CustomerApiError('RESPONSE_INVALID');
        }
      }
      if (id === sequence.current) setResult({ cod, detail });
    } catch (error) {
      if (id !== sequence.current) return;
      setResult(denied(error) ? 'denied' : 'unavailable');
    }
  }
  const cod = typeof result === 'object' ? result.cod : undefined;
  return <section aria-label="Đối soát COD" aria-busy={result === 'loading'}>
    <h3>Đối soát COD</h3>
    {result === 'loading' && <p role="status">Đang kiểm tra chứng từ…</p>}
    {result === 'unavailable' && <p role="alert">Chưa đối chiếu được chứng từ. Hãy tải lại.</p>}
    {result === 'denied' && <p role="status">Không có thông tin COD được phép xem cho vận đơn này.</p>}
    {cod?.reconciliation === 'CANCELLED' ? <p role="status">Đã hủy nghĩa vụ thu hộ trước khi nhận hàng.</p> : cod && <dl className="se-facts">
      <div><dt>Số tiền thu hộ</dt><dd>{money(cod.amountVnd)}</dd></div>
      <div><dt>Thu tiền</dt><dd>{cod.collected ? 'Đã thu' : 'Chưa ghi nhận thu'}</dd></div>
      <div><dt>Nộp quỹ</dt><dd>{cod.remitted ? 'Đã nộp đủ' : 'Chưa ghi nhận nộp đủ'}</dd></div>
      <div><dt>Đối soát</dt><dd>{cod.reconciliation === 'MATCHED' ? 'Đã khớp' : cod.reconciliation === 'HOLD' ? 'Tạm giữ' : 'Chưa có kết quả'}</dd></div>
      {cod.businessDate && <div><dt>Kỳ quyết toán</dt><dd>{cod.businessDate.split('-').reverse().join('/')}</dd></div>}
      {cod.payment && <div><dt>Chi trả mô phỏng</dt><dd>{payments[cod.payment]}</dd></div>}
    </dl>}
    <div className="sl-actions">
      <button type="button" className="pw-secondary" disabled={result === 'loading'} onClick={() => { void load(); }}>
        {result ? 'Tải lại thông tin COD' : 'Tra cứu COD theo vận đơn'}
      </button>
      {cod?.settlement && <button type="button" className="pw-secondary" onClick={() => { void load(true); }}>Xem bản kê cả kỳ</button>}
    </div>
    {typeof result === 'object' && result.detail && <div className="merchant-statement">
      <p>Khấu trừ và số tiền chi trả dưới đây áp dụng cho cả kỳ quyết toán.</p>
      <Breakdown data={result.detail} context={context} />
    </div>}
  </section>;
}

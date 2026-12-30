import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import type { BusinessContext } from './business-data';
import { CustomerApiError, customerClient } from './client';
import { statementOnDate, shipmentCod, statementDetail, type ShipmentCod, type StatementDetail, type StatementSummary } from './merchant-statement-data';
import './merchant-statement.css';

const payments: Record<StatementSummary['payment'], string> = {
  APPROVED: 'Đã duyệt, chờ chi', AWAITING_RESULT: 'Đang chờ kết quả chi',
  NOT_REQUIRED: 'Đã phân bổ hết, không cần chi', PAID: 'Đã chi', FAILED: 'Chi không thành công',
};
const vnd = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' });
const money = (value: string) => vnd.format(BigInt(value));

type Result = { state: 'loading' | 'empty' | 'denied' | 'unavailable' | 'invalid' }
  | { state: 'ready'; data: StatementDetail };

function Lines({ label, items, organization }: { label: string; items: StatementDetail['shipments']; organization?: string }) {
  return <section className="pw-panel">
    <header className="pw-panel-heading"><h2>{label} ({items.length})</h2></header>
    {items.length ? <table aria-label={label}>
      <thead><tr><th scope="col">Mã tham chiếu</th><th scope="col">Số tiền</th></tr></thead>
      <tbody>{items.map(item => <tr key={item.reference}>
        <th scope="row">{organization
          ? <Link to={'/merchant/' + organization + '/shipments/' + item.reference + '?tab=fees'}>{item.reference}</Link>
          : item.reference}</th><td>{money(item.amountVnd)}</td>
      </tr>)}</tbody>
    </table> : <p>Kỳ này không có khoản khấu trừ.</p>}
  </section>;
}

function Breakdown({ data, context }: { data: StatementDetail; context: BusinessContext }) {
  const row = data.summary;
  return <div className="mw-split statement-detail">
    <section className="pw-panel">
      <header className="pw-panel-heading"><h2>Kỳ {row.businessDate.split('-').reverse().join('/')}</h2>
        <strong data-payment={row.payment}>{payments[row.payment]}</strong></header>
      <dl>
        <div><dt>COD đủ điều kiện</dt><dd>{money(row.grossVnd)}</dd></div>
        <div><dt>Khấu trừ</dt><dd>{money(row.deductionsVnd)}</dd></div>
        <div><dt>{row.payment === 'PAID' ? 'Đã chi mô phỏng' : 'Số tiền sau khấu trừ'}</dt><dd>{money(row.netVnd)}</dd></div>
      </dl>
      <p>Mã quyết toán · {row.settlement}</p>
    </section>
    <div className="se-column">
      <Lines label="Vận đơn" items={data.shipments}
        organization={context.permissions.includes('shipment.draft.read') ? row.organization : undefined} />
      <Lines label="Khoản khấu trừ" items={data.deductions} />
    </div>
  </div>;
}

export function MerchantStatement({ context }: { context: BusinessContext }) {
  const [date, setDate] = useState('');
  const [result, setResult] = useState<Result>();
  const sequence = useRef(0);
  useEffect(() => () => { sequence.current++; }, []);
  async function search() {
    const id = ++sequence.current;
    setResult({ state: 'loading' });
    try {
      const data = await statementOnDate(selector => {
        if (sequence.current !== id) throw new CustomerApiError('SESSION_CHANGED');
        return customerClient.readStatement(context, selector);
      }, context.organizationId, date);
      if (id === sequence.current) setResult(data ? { state: 'ready', data } : { state: 'empty' });
    } catch (error) {
      if (id !== sequence.current) return;
      const denied = error instanceof CustomerApiError
        && ([401, 403, 404].includes(error.status) || error.code === 'SESSION_CHANGED');
      setResult({ state: denied ? 'denied' : error instanceof CustomerApiError
        && error.code === 'VALIDATION_FAILED' ? 'invalid' : 'unavailable' });
    }
  }
  const loading = result?.state === 'loading';
  return <section className="sd-page merchant-statement" aria-labelledby="statement-title">
    <header><h1 id="statement-title">Bản kê COD</h1><p>{context.displayName} · Toàn doanh nghiệp</p></header>
    <form className="pw-panel" onSubmit={event => { event.preventDefault(); if (!loading) void search(); }}>
      <label>Ngày đối soát (giờ Việt Nam)
        <input type="date" required min="0001-01-01" max="9999-12-31" value={date}
          onChange={event => { sequence.current++; setResult(undefined); setDate(event.currentTarget.value); }} />
      </label>
      <button className="pw-primary" type="submit" disabled={loading}>
        {loading ? 'Đang tra cứu…' : result?.state === 'unavailable' ? 'Thử lại' : 'Xem bản kê'}
      </button>
    </form>
    {!result && <p>Chọn ngày đối soát để xem các vận đơn, khoản khấu trừ và trạng thái chi trả trong kỳ.</p>}
    <div role="status">{loading ? 'Đang kiểm tra bản kê…' : result?.state === 'empty'
      ? 'Chưa có bản kê cho ngày đã chọn.' : result?.state === 'ready'
        ? 'Đã tải bản kê cho ' + result.data.shipments.length + ' vận đơn.' : null}</div>
    {result?.state === 'invalid' && <p role="alert">Chọn một ngày đối soát hợp lệ.</p>}
    {result?.state === 'denied' && <p role="alert">Không thể xem bản kê. Hãy kiểm tra phiên đăng nhập và quyền của bạn tại doanh nghiệp này.</p>}
    {result?.state === 'unavailable' && <p role="alert">Chưa xác minh được bản kê. Vui lòng thử lại.</p>}
    {result?.state === 'ready' && <Breakdown data={result.data} context={context} />}
  </section>;
}

export function ShipmentCodStatus({ context, shipment }: { context: BusinessContext; shipment: string }) {
  const [result, setResult] = useState<{ cod: ShipmentCod; detail?: StatementDetail } | 'loading' | 'unavailable' | 'denied'>();
  const sequence = useRef(0);
  useEffect(() => () => { sequence.current++; }, []);
  async function load(includeStatement = false) {
    const id = ++sequence.current;
    setResult('loading');
    try {
      const cod = shipmentCod(await customerClient.readStatement(context, { shipment }), context.organizationId, shipment);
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
      const denied = error instanceof CustomerApiError && ([401, 403, 404].includes(error.status) || error.code === 'SESSION_CHANGED');
      setResult(denied ? 'denied' : 'unavailable');
    }
  }
  const cod = typeof result === 'object' ? result.cod : undefined;
  return <section aria-label="Đối soát COD" aria-busy={result === 'loading'}>
    <h3>Đối soát COD</h3>
    {result === 'loading' && <p role="status">Đang kiểm tra chứng từ…</p>}
    {result === 'unavailable' && <p role="alert">Chưa đối chiếu được chứng từ. Hãy tải lại.</p>}
    {result === 'denied' && <p role="status">Không có thông tin COD được phép xem cho vận đơn này.</p>}
    {cod && <dl className="se-facts">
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
      <p>Khấu trừ và số tiền chi trả dưới đây áp dụng cho cả kỳ của doanh nghiệp.</p>
      <Breakdown data={result.detail} context={context} />
    </div>}
  </section>;
}

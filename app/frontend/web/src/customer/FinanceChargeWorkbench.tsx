import { useEffect, useId, useRef, useState } from 'react';
import { CustomerApiError } from './client';
import type { FinanceChargeDetail, FinanceChargeFilter, FinanceChargePage, FinanceChargesClient } from './finance-charges-data';
import { financeChargeQuery } from './finance-charges-data';
import './finance-charges.css';
import './charge-register.css';

function message(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 401) return 'Phiên Finance không còn hiệu lực. Đăng nhập lại để kiểm tra quyền hiện hành.';
    if (error.status === 403 || error.status === 404) return 'Không có quyền hiện hành hoặc nghĩa vụ không thuộc phạm vi được cấp.';
    if (error.code === 'CURSOR_STALE') return 'Quyền hoặc bộ lọc đã thay đổi. Tải lại danh sách từ trang đầu.';
    if (error.code === 'VALIDATION_FAILED') return 'Kiểm tra mã Shipment và khoảng thời gian UTC. Thời điểm kết thúc phải sau thời điểm bắt đầu.';
  }
  return 'Chưa thể xác minh dữ liệu cước. Tải lại khi nguồn Finance khả dụng.';
}
const shortId = (id: string) => id.slice(0, 8) + '…' + id.slice(-8);
const money = (value: number) => new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(value);
const date = (value: string) => new Date(value).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' });

/** The enclosing genuine Finance session remounts this view when current identity/permission version changes. */
export default function FinanceChargeWorkbench({ client }: { client: FinanceChargesClient }) {
  const tableCaptionId = useId();
  const [page, setPage] = useState<FinanceChargePage | null>(null), [detail, setDetail] = useState<FinanceChargeDetail | null>(null);
  const [error, setError] = useState(''), [busy, setBusy] = useState(true);
  const [shipment, setShipment] = useState(''), [owner, setOwner] = useState(''), [state, setState] = useState('');
  const [from, setFrom] = useState(''), [until, setUntil] = useState('');
  const filter = useRef<FinanceChargeFilter>({ size: 20 }), cursors = useRef<(string | undefined)[]>([undefined]);
  const epoch = useRef(0), running = useRef(false);
  const [pageNumber, setPageNumber] = useState(0);
  useEffect(() => {
    let active = true;
    const current = ++epoch.current;
    void client.list({ size: 20 }).then(value => { if (active && epoch.current === current) { setPage(value); cursors.current = [undefined, ...(value.nextCursor ? [value.nextCursor] : [])]; } })
      .catch(e => { if (active && epoch.current === current) { setPage(null); setDetail(null); setError(message(e)); } })
      .finally(() => { if (active && epoch.current === current) setBusy(false); });
    return () => { active = false; };
  }, [client]);
  async function run(work: () => Promise<void>) {
    if (running.current) return;
    running.current = true; setBusy(true); setError('');
    try { await work(); }
    catch (e) { setPage(null); setDetail(null); cursors.current = [undefined]; setPageNumber(0); setError(message(e)); }
    finally { running.current = false; setBusy(false); }
  }
  async function load(index: number, reset = false) {
    const current = ++epoch.current; setPage(null); setDetail(null);
    if (reset) { cursors.current = [undefined]; index = 0; }
    const value = await client.list(filter.current, cursors.current[index]);
    if (epoch.current !== current) return;
    setPage(value); setPageNumber(index);
    cursors.current = [...cursors.current.slice(0, index + 1), ...(value.nextCursor ? [value.nextCursor] : [])];
  }
  async function open(id: string) {
    const current = ++epoch.current; setDetail(null);
    const value = await client.get(id);
    if (epoch.current === current) setDetail(value);
  }
  function apply() {
    const utc = (value: string) => {
      if (!value) return undefined;
      const parsed = new Date(value + 'Z');
      if (!Number.isFinite(parsed.getTime())) throw new CustomerApiError('VALIDATION_FAILED');
      return parsed.toISOString();
    };
    const next: FinanceChargeFilter = { size: 20, shipmentId: shipment.trim() || undefined,
      ownerType: owner ? owner as 'PERSONAL' | 'BUSINESS' : undefined, state: state ? 'UNPAID' : undefined,
      from: utc(from), until: utc(until) };
    financeChargeQuery(next); filter.current = next;
    return load(0, true);
  }
  const balance = detail?.balance;
  const shipments = page?.items ?? [];
  return <section className="fc-workbench charge-register" aria-busy={busy}>
    <header><h1>Nghĩa vụ cước</h1><p>Cước gốc được chốt khi đặt đơn. Cần đối chiếu biên nhận hủy và chứng từ thu trước khi thu thêm.</p></header>
    {error && <p role="alert">{error}</p>}
    {busy && <p role="status">Đang kiểm tra dữ liệu và quyền hiện hành…</p>}
    {detail ? <>
      <div className="fc-actions"><button disabled={busy} onClick={() => void run(() => load(pageNumber))}>Về danh sách</button><button disabled={busy} onClick={() => void run(() => open(detail.charge.id))}>Tải lại chi tiết</button></div>
      <div className="charge-grid">
        <article><h2>{detail.booking.shipmentCode}</h2><dl className="fc-facts">
        <dt>Shipment</dt><dd>{detail.charge.shipmentId}</dd><dt>Nghĩa vụ</dt><dd>{detail.charge.id}</dd>
        <dt>Loại khách hàng</dt><dd>{detail.charge.ownerType === 'BUSINESS' ? 'Doanh nghiệp' : 'Cá nhân'}</dd>
        <dt>Organization</dt><dd>{detail.charge.organizationId ?? '—'}</dd><dt>Địa điểm Merchant</dt><dd>{detail.charge.facilityId ?? '—'}</dd>
        <dt>Cước gốc</dt><dd>{money(detail.charge.amountVnd)}</dd><dt>Khi đặt đơn</dt><dd>UNPAID · Chưa thanh toán</dd>
        <dt>Số dư cước</dt><dd>{balance ? money(balance.outstandingVnd) : 'Chưa xác minh'}</dd>
        <dt>Ngày ghi nhận</dt><dd>{date(detail.charge.createdAt)}</dd><dt>Quote</dt><dd>{detail.charge.quoteId}</dd>
        <dt>Phiên bản giá đã chốt</dt><dd>{detail.booking.tariffVersion}</dd><dt>Hợp đồng Business</dt><dd>{detail.booking.contractId ? `${detail.booking.contractId} · v${detail.booking.contractVersion}` : '—'}</dd>
      </dl>
      <div className="fc-table" role="region" aria-labelledby={tableCaptionId} tabIndex={0}>
        <table>
          <caption id={tableCaptionId}>Phí theo từng kiện tại thời điểm Booking</caption>
          <thead><tr><th>Kiện</th><th>Khối lượng thực (g)</th><th>Khối lượng tính cước (g)</th><th>Cước</th></tr></thead>
          <tbody>{detail.booking.feeLines.map(line => <tr key={line.parcelNumber}><td>{line.parcelNumber}</td><td>{line.actualGrams}</td><td>{line.chargeableGrams}</td><td>{money(line.feeVnd)}</td></tr>)}</tbody>
        </table>
      </div>
      <p>Phương thức đã chọn khi đặt đơn là bên gửi trả tiền mặt lúc bàn giao. Bảng cước này không thay thế biên nhận thu tiền hoặc hóa đơn thuế.</p>
        </article>
        <aside aria-label="Tình trạng cước">
          <h2>Đối chiếu chứng từ</h2>
          <div className="charge-amount">Cước gốc<strong>{money(detail.charge.amountVnd)}</strong></div>
          {balance ? <dl className="charge-lines">
            <dt>Đã thu</dt><dd>{money(balance.paidVnd)}</dd>
            <dt>Đã khấu trừ</dt><dd>{money(balance.deductedVnd)}</dd>
            <dt>Đã giải phóng</dt><dd>{money(balance.releasedVnd)}</dd>
            <dt>Còn phải thu</dt><dd>{money(balance.outstandingVnd)}</dd>
            <dt>Trong đó chờ khấu trừ</dt><dd>{money(balance.reservedVnd)}</dd>
          </dl> : <p>Chưa đủ chứng từ để xác định số dư. Không dùng cước gốc làm số phải thu.</p>}
          {balance && balance.reservedVnd > 0 && <p>Khoản chờ khấu trừ vẫn nằm trong số dư. Không thu lại khoản này.</p>}
        </aside>
      </div>
    </> : <div className="charge-grid"><article>
      <h2>Khoản thu theo vận đơn</h2>
      <form className="fc-filters" onSubmit={e => { e.preventDefault(); void run(apply); }}>
        <label>Shipment<input value={shipment} onChange={e => setShipment(e.target.value)} maxLength={36} autoComplete="off" placeholder="Chọn hoặc nhập ID vận đơn" list="charge-shipments" /></label>
        <datalist id="charge-shipments">{shipments.map(item => <option key={item.id} value={item.shipmentId}>{money(item.amountVnd)} · {date(item.createdAt)}</option>)}</datalist>
        <label>Khách hàng<select value={owner} onChange={e => setOwner(e.target.value)}><option value="">Tất cả</option><option value="PERSONAL">Personal</option><option value="BUSINESS">Business</option></select></label>
        <label>Trạng thái gốc<select value={state} onChange={e => setState(e.target.value)}><option value="">Tất cả</option><option value="UNPAID">UNPAID · Chưa thanh toán</option></select></label>
        <label>Từ thời điểm UTC<input type="datetime-local" value={from} onChange={e => setFrom(e.target.value)} /></label>
        <label>Trước thời điểm UTC<input type="datetime-local" value={until} onChange={e => setUntil(e.target.value)} /></label>
        <button className="cp-primary" disabled={busy} type="submit">Lọc danh sách</button><button disabled={busy} type="button" onClick={() => void run(() => load(0, true))}>Tải lại</button>
      </form>
      {page && <>
        <div className="fc-table" role="region" aria-labelledby={tableCaptionId} tabIndex={0}>
          <table>
            <caption id={tableCaptionId}>Cước trong phạm vi được cấp</caption>
            <thead><tr><th>Shipment</th><th>Khách hàng</th><th>Cước gốc</th><th>Khi đặt đơn</th><th>Ghi nhận</th><th>Chi tiết</th></tr></thead>
            <tbody>{page.items.map(charge => <tr key={charge.id}><td><code title={charge.shipmentId}>{shortId(charge.shipmentId)}</code></td><td>{charge.ownerType === 'BUSINESS' ? 'Doanh nghiệp' : 'Cá nhân'}</td><td>{money(charge.amountVnd)}</td><td><span className="charge-unpaid">UNPAID</span></td><td>{date(charge.createdAt)}</td><td><button disabled={busy} onClick={() => void run(() => open(charge.id))}>Xem chi tiết</button></td></tr>)}</tbody>
          </table>
        </div>
        {!page.items.length && <p>Không có nghĩa vụ phù hợp với bộ lọc và quyền hiện hành.</p>}
        <nav className="fc-actions" aria-label="Phân trang nghĩa vụ cước"><button disabled={busy || pageNumber === 0} onClick={() => void run(() => load(pageNumber - 1))}>Trang trước</button><span>Trang {pageNumber + 1}</span><button disabled={busy || !page.nextCursor} onClick={() => void run(() => load(pageNumber + 1))}>Trang sau</button></nav>
      </>}
      {!page && !busy && <button onClick={() => void run(() => load(0, true))}>Tải danh sách từ đầu</button>}
    </article>
    {page && <aside aria-label="Vận đơn đang xem">
      <h2>Vận đơn đang xem</h2>
      {shipments.length ? <ChargePreview key={shipments[0].id} items={shipments} busy={busy} onOpen={id => void run(() => open(id))} />
        : <p>Thay đổi bộ lọc để tìm vận đơn khác.</p>}
    </aside>}
    </div>}
  </section>;
}

function ChargePreview({ items, busy, onOpen }: {
  items: FinanceChargePage['items']; busy: boolean; onOpen: (id: string) => void;
}) {
  const [selected, setSelected] = useState(items[0].id);
  const row = items.find(item => item.id === selected) ?? items[0];
  return <>
    <label>Chọn vận đơn<select value={row.id} disabled={busy} onChange={event => setSelected(event.target.value)}>
      {items.map(item => <option key={item.id} value={item.id}>{shortId(item.shipmentId)}</option>)}
    </select></label>
    <p className="charge-ref">{row.shipmentId}</p>
    <div className="charge-amount">Cước gốc<strong>{money(row.amountVnd)}</strong></div>
    <dl className="charge-lines">
      <dt>Khách hàng</dt><dd>{row.ownerType === 'BUSINESS' ? 'Doanh nghiệp' : 'Cá nhân'}</dd>
      <dt>Bên trả cước</dt><dd>Người gửi</dd>
      <dt>Ghi nhận</dt><dd>{date(row.createdAt)}</dd>
    </dl>
    <button className="cp-primary" disabled={busy} onClick={() => onOpen(row.id)}>Đối chiếu chứng từ →</button>
  </>;
}

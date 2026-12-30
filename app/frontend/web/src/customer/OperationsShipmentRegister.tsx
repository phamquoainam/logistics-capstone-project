import { Fragment, useEffect, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { showStationHandbacks } from '../internal/handback-feature';
import { CustomerApiError } from './client';
import { hasOperationsAccess, type OperationsSite } from './operations-access';
import { operationsClient as client } from './operations-client';
import { shipmentStates, validRegisterQuery, type RegisterDetail, type RegisterPage, type ShipmentFilter } from './operations-overview';

const timestamp = new Intl.DateTimeFormat('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'short' }).format;
const custody = { SITE: 'Tại điểm', COURIER: 'Nhân viên vận chuyển', RECIPIENT: 'Người nhận', SENDER: 'Người gửi' };
const exceptions = { HOLD: 'Tạm giữ', DELIVERY_FAILED: 'Giao thất bại', HANDBACK: 'Trả trạm' };
const denied = (error: unknown) => error instanceof CustomerApiError && ([401, 403, 404].includes(error.status) || error.code === 'AUTHORITY_REQUIRED');

function nextScreen(site: OperationsSite, item: RegisterDetail): [string, string] | undefined {
  if (item.parcels.some(p => p.exception === 'HOLD')) {
    return hasOperationsAccess(site, 'delivery-eligibility') ? ['delivery-eligibility', 'Kiểm tra điều kiện phát'] : undefined;
  }
  switch (item.status) {
    case 'BOOKED':
      if (hasOperationsAccess(site, 'station')) return ['station', 'Kiểm tra tiếp nhận'];
      break;
    case 'ACCEPTED':
    case 'PARTIAL':
      if (item.parcels.some(p => p.custody === 'SITE' && p.stationCode === site.code)) return ['inventory', 'Kiểm tra tồn tại điểm'];
      break;
    case 'IN_TRANSIT':
      if (hasOperationsAccess(site, 'transfers')) return ['transfers', 'Xem chuyến vận chuyển'];
      break;
    case 'DELIVERY_FAILED':
    case 'REATTEMPT':
    case 'OUT_FOR_DELIVERY':
      if (hasOperationsAccess(site, 'delivery-assignments')) return ['delivery-assignments', 'Kiểm tra phân công giao'];
      break;
    case 'HANDBACK':
      if (showStationHandbacks(client.getSnapshot().subject?.environment) && hasOperationsAccess(site, 'handbacks')) return ['handbacks', 'Nhận lại tại trạm'];
      break;
    case 'RETURNING':
      if (client.physicalReturnsEnabled && hasOperationsAccess(site, 'returns')) return ['returns', 'Kiểm tra quy trình hoàn'];
  }
}

function ShipmentInfo({ site, item }: { site: OperationsSite; item: RegisterDetail }) {
  const next = nextScreen(site, item);
  return <section className="ops-package-info" aria-label={'Chi tiết ' + item.shipmentCode}>
    <div>
      <h2>Hành trình vận đơn</h2><code>{item.shipmentCode}</code>
      <p>{shipmentStates[item.status]} · {item.codStatus === 'PENDING' ? 'Chờ thu COD' : item.codStatus === 'COLLECTED' ? 'Đã thu COD' : 'Chưa có thông tin COD trong phạm vi xem'}</p>
      {item.timeline.length ? <ol>{item.timeline.map((event, index) => <li key={index}>
        <strong>{shipmentStates[event.status]}</strong><time dateTime={event.occurredAt}>{timestamp(Date.parse(event.occurredAt))}</time>
      </li>)}</ol> : <p>Chưa có mốc hành trình được phép xem.</p>}
      {next && <Link to={'/ops/' + next[0] + '?site=' + encodeURIComponent(site.code)}>{next[1]} ↗</Link>}
    </div>
    <div>
      <h2>Chi tiết từng kiện</h2>
      <ul>{item.parcels.map(parcel => <li key={parcel.parcelId}>
        <code>{parcel.barcode}</code>
        <strong>{parcel.custody ? custody[parcel.custody] : 'Chưa rõ bên đang giữ'}{parcel.stationCode && ' · ' + parcel.stationCode}</strong>
        {parcel.exception && <p className="ops-missing">{exceptions[parcel.exception]}</p>}
        {parcel.courierId && <p>Nhân viên vận chuyển <code>{parcel.courierId}</code></p>}
        {parcel.manifestId && <p>Bảng kê <code>{parcel.manifestId}</code></p>}
        <p>{parcel.pod === null ? 'Chưa có thông tin POD trong phạm vi xem' : parcel.pod ? 'Có bằng chứng giao hàng' : 'Chưa có bằng chứng giao hàng'}</p>
      </li>)}</ul>
    </div>
  </section>;
}

export default function OperationsShipmentRegister({ site, picker, initial }: {
  site: OperationsSite; picker: ReactNode; initial: ShipmentFilter;
}) {
  const [search, setSearch] = useState('');
  const [status, setStatus] = useState(initial);
  const [filters, setFilters] = useState({ query: '', status: initial });
  const [trail, setTrail] = useState<string[]>([]);
  const [page, setPage] = useState<RegisterPage>();
  const [error, setError] = useState('');
  const [expanded, setExpanded] = useState('');
  const [detail, setDetail] = useState<RegisterDetail>();
  const [detailError, setDetailError] = useState(false);
  const after = trail.at(-1);
  const canFilterHold = site.permissions?.includes('DELIVERY_ELIGIBILITY_READ');
  const edited = search !== filters.query || status !== filters.status;

  useEffect(() => {
    let live = true;
    void Promise.resolve().then(() => client.shipmentRegister(site, filters.query, filters.status, after))
      .then(result => { if (live) setPage(result); })
      .catch(e => { if (live) setError(denied(e) ? 'Kiểm tra lại quyền xem vận đơn tại điểm.' : 'Chưa tải được danh sách vận đơn.'); });
    return () => { live = false; };
  }, [site, filters, after]);

  useEffect(() => {
    if (!expanded) return;
    let live = true;
    void Promise.resolve().then(() => client.shipmentDetail(site, expanded))
      .then(result => { if (live) setDetail(result); })
      .catch(e => {
        if (!live) return;
        if (denied(e)) { setPage(undefined); setError('Không còn xác minh được quyền xem vận đơn. Hãy làm mới.'); }
        else setDetailError(true);
      });
    return () => { live = false; };
  }, [site, expanded]);

  function select(id: string) { setDetail(undefined); setDetailError(false); setExpanded(id); }
  function change(cursors: string[]) { select(''); setTrail(cursors); setPage(undefined); setError(''); }
  function apply(query: string, status: ShipmentFilter) { change([]); setFilters({ query, status }); }
  return <section className="ops-block ops-queue ops-shipment-list">
    <form className="ops-filter" onSubmit={event => { event.preventDefault(); if (validRegisterQuery(search)) apply(search, status); }}>
      {picker}
      <label>Mã vận đơn hoặc mã kiện<input type="search" autoCapitalize="none" autoComplete="off" spellCheck={false}
        placeholder="AP-SIM-…, AP-P-… hoặc UUID" maxLength={39} value={search} onChange={event => setSearch(event.target.value.trim())}
        aria-invalid={!validRegisterQuery(search)} aria-describedby="register-query" /></label>
      <label>Trạng thái<select value={status} onChange={event => setStatus(event.target.value as ShipmentFilter)}>
        <option value="">Tất cả trạng thái</option>
        {Object.entries(shipmentStates).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
        {canFilterHold && <option value="HOLD">Có kiện tạm giữ</option>}
      </select></label>
      <button className="ap-primary" disabled={!validRegisterQuery(search)}>Áp dụng</button>
      {(search || status || filters.query || filters.status) && <button type="button" className="ap-secondary" onClick={() => {
        setSearch(''); setStatus(''); apply('', '');
      }}>Xóa bộ lọc</button>}
    </form>
    <p id="register-query">{!validRegisterQuery(search) ? 'Nhập đầy đủ mã vận đơn, mã kiện hoặc UUID.' : edited
      ? 'Nhấn Áp dụng để tìm theo bộ lọc mới.' : 'Tra cứu cả vận đơn có kiện đã rời điểm. Thời gian hiển thị theo giờ Việt Nam.'}</p>
    {error ? <p role="alert">{error}</p> : !page ? <p role="status">Đang tải vận đơn…</p> : <>
      <p role="status">{page.total.toLocaleString('vi-VN')} vận đơn tại {site.name} · Trang {trail.length + 1}</p>
      {page.items.length ? <div className="ops-table" role="region" aria-label="Vận đơn theo điểm" tabIndex={0}>
        <table data-records=""><thead><tr><th scope="col">Mã vận đơn</th><th scope="col">Trạng thái</th>
          <th scope="col">Số kiện</th><th scope="col">Chi tiết</th></tr></thead>
          <tbody>{page.items.map(row => <Fragment key={row.shipmentId}>
            <tr><th data-label="Mã vận đơn" scope="row"><code>{row.shipmentCode}</code></th>
              <td data-label="Trạng thái">{shipmentStates[row.status]}</td>
              <td data-label="Số kiện">{row.parcelCount}</td>
              <td data-label="Chi tiết"><button className="ap-secondary" aria-expanded={expanded === row.shipmentId}
                onClick={() => select(expanded === row.shipmentId ? '' : row.shipmentId)}>{expanded === row.shipmentId ? 'Thu gọn' : 'Xem vận đơn'}</button></td>
            </tr>
            {expanded === row.shipmentId && <tr><td className="ops-register-detail" colSpan={4}>
              {detailError ? <p role="alert">Chưa tải được chi tiết. Thu gọn rồi mở lại để thử lại.</p>
                : detail ? <ShipmentInfo site={site} item={detail} /> : <p role="status">Đang tải chi tiết…</p>}
            </td></tr>}
          </Fragment>)}</tbody>
        </table></div> : <p>Không có vận đơn phù hợp trên trang này.</p>}
      {(after || page.nextAfter) && <nav aria-label="Phân trang vận đơn">
        <button disabled={!after || edited} onClick={() => change(trail.slice(0, -1))}>Trang trước</button>
        <button disabled={!page.nextAfter || edited} onClick={() => { if (page.nextAfter) change([...trail, page.nextAfter]); }}>Trang sau</button>
      </nav>}
    </>}
  </section>;
}

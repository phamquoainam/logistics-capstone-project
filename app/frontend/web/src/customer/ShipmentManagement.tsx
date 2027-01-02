import { useEffect, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { areaName, routeName, bookedService, serviceLabel } from './pilot-locations';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import type { ManagementPage } from './client';
import './management.css';
import { ShipmentDownloads } from './ShipmentDownloads';
import { intakeStatusLabel, isJourney, journeyCategories, optionalManagementColumns } from './shipment-management';
import type { ManagementColumn } from './shipment-management';

const categories = [
  ['ALL', 'Tất cả vận đơn'], ['DRAFT', 'Đơn nháp'], ['WAITING', intakeStatusLabel.WAITING_FOR_HANDOVER], ...journeyCategories, ['ACTION', 'Đơn cần xử lý'], ['SUPPORT', 'Hỗ trợ liên quan'],
] as const;
const dateOffset = (value: string, days: number) => Number.isFinite(Date.parse(value)) ? new Date(Date.parse(value) + days * 86400000).toISOString().slice(0, 10) : '';
const count = (value: string) => BigInt(value).toLocaleString('vi-VN');
const money = (value: number) => value.toLocaleString('vi-VN') + ' ₫';

function Categories({ raw, active }: { raw: URLSearchParams; active: string }) {
  function url(key: string) {
    if (key === 'DRAFT') return '/personal/shipments?tab=drafts';
    if (key === 'SUPPORT') return '/personal/support';
    if (key === 'ACTION') return '/personal/action-required';
    const p = new URLSearchParams(raw); for (const k of ['category', 'tab', 'page', 'status', 'journey']) p.delete(k);
    if (key === 'WAITING') p.set('status', 'WAITING_FOR_HANDOVER'); else if (key !== 'ALL') p.set('journey', key);
    return '/personal/shipments' + (p.size ? '?' + p : '');
  }
  return <nav className="pm-categories" aria-label="Nhóm vận đơn">{categories.map(([key, title]) => <Link key={key} to={url(key)} aria-current={active === key ? 'page' : undefined}>{title}</Link>)}</nav>;
}

function Filters({ parameters, change }: { parameters: URLSearchParams; change: (p: URLSearchParams) => void }) {
  const [from, setFrom] = useState(parameters.get('from') ?? ''), [to, setTo] = useState(parameters.has('until') ? dateOffset(parameters.get('until')!, -1) : ''), [error, setError] = useState('');
  const [expanded, setExpanded] = useState(() => [...parameters.keys()].some(key => !['search', 'page', 'size'].includes(key)));
  const today = new Date(Date.now() + 7 * 3600000).toISOString().slice(0, 10);
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setError('');
    if (from && to && (Date.parse(to) - Date.parse(from)) / 86400000 >= 366) { setError('Chọn khoảng thời gian tối đa 366 ngày.'); event.currentTarget.querySelector<HTMLInputElement>('#pm-until')?.focus(); return; }
    const fields = new FormData(event.currentTarget), p = new URLSearchParams();
    for (const key of ['search', 'recipient', 'status', 'service', 'handover', 'obligation', 'sort']) { const value = String(fields.get(key) ?? '').trim(); if (value) p.set(key, value); }
    const status = p.get('status');
    if (status && isJourney(status)) { p.delete('status'); p.set('journey', status); }
    if (from || to) { p.set('from', from); p.set('until', dateOffset(to, 1)); }
    const route = String(fields.get('route') ?? '').split('/'); if (route.length === 2) { p.set('origin', route[0]); p.set('destination', route[1]); }
    change(p);
  }
  return <form className="pm-filters" aria-label="Bộ lọc quản lý vận đơn" onSubmit={submit} onInvalid={() => setExpanded(true)}>
    <div className="pc-tools"><label htmlFor="pilot-shipment-search"><span className="ps-visually-hidden">Mã vận đơn / tham chiếu / liên hệ</span><input id="pilot-shipment-search" name="search" defaultValue={parameters.get('search') ?? ''} maxLength={160} placeholder="Mã đơn, tham chiếu hoặc liên hệ" /></label><button className="pw-secondary" aria-label="Tìm vận đơn">Tìm</button>
      <button type="button" className="pw-secondary" aria-expanded={expanded} aria-controls="pc-filters" onClick={() => setExpanded(v => !v)}>Bộ lọc</button></div>
    <div id="pc-filters" hidden={!expanded}><div className="pm-filter-grid"><label>Người nhận<input name="recipient" defaultValue={parameters.get('recipient') ?? ''} maxLength={160} placeholder="Tên hoặc số điện thoại" /></label><label>Từ ngày<input type="date" max={today} value={from} onChange={e => setFrom(e.target.value)} required={!!to} /></label><label>Đến ngày<input id="pm-until" aria-invalid={!!error} aria-describedby={error ? 'pm-date-error' : undefined} type="date" max={today} value={to} min={from} onChange={e => setTo(e.target.value)} required={!!from} /></label>
      <label htmlFor="pilot-status">Trạng thái<select id="pilot-status" name="status" aria-label="Trạng thái" defaultValue={parameters.get('status') ?? parameters.get('journey') ?? ''}><option value="">Tất cả trạng thái</option><option value="WAITING_FOR_HANDOVER">{intakeStatusLabel.WAITING_FOR_HANDOVER}</option><option value="AT_STATION">{intakeStatusLabel.AT_STATION}</option>{journeyCategories.map(([key, label]) => <option key={key} value={key}>{label}</option>)}</select></label><label>Dịch vụ<select name="service" aria-label="Dịch vụ" defaultValue={parameters.get('service') ?? ''}><option value="">Tất cả dịch vụ</option><option value="ROAD_STANDARD">Đường bộ tiêu chuẩn</option><option value="ROAD_ECO">ECO · Tiết kiệm</option><option value="ROAD_EXPRESS">EXPRESS · Nhanh</option></select></label><label>Tuyến gửi hàng<select name="route" aria-label="Tuyến gửi hàng" defaultValue={parameters.has('origin') ? parameters.get('origin') + '/' + parameters.get('destination') : ''}><option value="">Tất cả tuyến</option>{['SIM-A1/SIM-A2', 'SIM-A2/SIM-A1', 'SIM-A1/SIM-B1', 'SIM-B1/SIM-A1', 'SIM-A1/SIM-A3'].map(r => <option key={r} value={r}>{r.split('/').map(code => areaName(code)).join(' → ')}</option>)}</select></label>
      <label>Phương thức bàn giao<select name="handover" defaultValue={parameters.get('handover') ?? ''}><option value="">Tất cả</option><option value="DROP_OFF">Gửi tại điểm bàn giao</option><option value="PICKUP">Lấy tại địa chỉ người gửi</option></select></label>
      <label>Nghĩa vụ cước<select name="obligation" aria-label="Nghĩa vụ cước" defaultValue={parameters.get('obligation') ?? ''}><option value="">Tất cả nghĩa vụ</option><option value="UNPAID">UNPAID · Chưa thu tiền</option></select></label>
    </div><div className="pm-filter-bottom"><span>{from ? 'Theo ngày tạo vận đơn · Giờ Việt Nam' : 'Toàn bộ thời gian tạo vận đơn'}</span><label>Sắp xếp<select name="sort" aria-label="Sắp xếp" defaultValue={parameters.get('sort') ?? 'NEWEST'}><option value="NEWEST">Mới nhất</option><option value="OLDEST">Cũ nhất</option><option value="FEE_DESC">Cước giảm dần</option><option value="FEE_ASC">Cước tăng dần</option></select></label><button type="button" className="pw-secondary" onClick={() => change(new URLSearchParams())}>Xóa bộ lọc</button><button className="pw-primary">Áp dụng</button></div></div>
    {error && <p id="pm-date-error" role="alert">{error}</p>}
  </form>;
}

export function ShipmentManagement({ draftView, lookup = false }: { draftView?: ReactNode; lookup?: boolean }) {
  const [raw, setParameters] = useSearchParams(), category = raw.get('tab') === 'drafts' ? 'DRAFT' : raw.get('category') ?? raw.get('journey') ?? (raw.get('status') === 'WAITING_FOR_HANDOVER' ? 'WAITING' : 'ALL');
  const parameters = new URLSearchParams(raw); parameters.delete('tab'); parameters.delete('category');
  if (category === 'WAITING') parameters.set('status', 'WAITING_FOR_HANDOVER');
  const journey = isJourney(category);
  if (journey) parameters.set('journey', category);
  const query = parameters.toString(), supported = raw.getAll('journey').length <= 1
    && (journey ? !raw.has('status') && (!raw.has('journey') || raw.get('journey') === category)
      : !raw.has('journey') && ['ALL', 'WAITING'].includes(category));
  const location = useLocation();
  const columnPicker = useRef<HTMLDetailsElement>(null);
  useEffect(() => { const outside = (event: PointerEvent) => { const root = columnPicker.current; if (root && !root.contains(event.target as Node)) root.open = false; }; document.addEventListener('pointerdown', outside); return () => document.removeEventListener('pointerdown', outside); }, []);
  const [columns, setColumns] = useState<ManagementColumn[]>(() => { const saved = (location.state as { managementColumns?: unknown } | null)?.managementColumns; return Array.isArray(saved) && saved.every(k => typeof k === 'string' && Object.hasOwn(optionalManagementColumns, k)) ? [...new Set(saved)] as ManagementColumn[] : Object.keys(optionalManagementColumns) as ManagementColumn[]; });
  const returnState = { managementReturn: location.pathname + location.search, managementColumns: columns };
  const [selection, setSelection] = useState<{ source: ManagementPage; ids: string[] }>();
  const [result, setResult] = useState<{ query: string; data?: ManagementPage; error?: string }>(), [revision, setRevision] = useState(0);
  const data = result?.query === query ? result.data : undefined, error = result?.query === query ? result.error : undefined;
  const selected = selection && selection.source === data ? selection.ids : [];
  function select(id: string, checked: boolean) { if (data) setSelection({ source: data, ids: checked ? [...selected, id] : selected.filter(value => value !== id) }); }
  const visible = (column: ManagementColumn) => columns.includes(column);
  useEffect(() => {
    if (!supported) return;
    let current = true;
    customerClient.listPersonalManagement(new URLSearchParams(query)).then(data => { if (current) setResult({ query, data }); }).catch(failure => {
      if (current) setResult({ query, error: failure instanceof CustomerApiError && failure.code === 'VALIDATION_FAILED' ? 'Bộ lọc không hợp lệ. Hãy xóa bộ lọc rồi thử lại.' : journey ? 'Chưa thể đối chiếu hành trình theo bộ lọc. Hãy thử lại hoặc xem tất cả vận đơn.' : 'Không tải được vận đơn. Danh sách chưa được xác nhận. Vui lòng thử lại.' });
    }); return () => { current = false; };
  }, [query, revision, supported, journey]);
  function change(p: URLSearchParams) { setResult(undefined); if (p.toString() === query) setRevision(v => v + 1); setParameters(p); }
  function status(value: string) { const p = new URLSearchParams(parameters); p.delete('page'); p.delete('journey'); if (value) p.set('status', value); else p.delete('status'); change(p); }
  function page(offset: number) { if (!data) return; const p = new URLSearchParams(parameters); p.set('page', String(data.page + offset)); change(p); }
  const filtered = [...parameters.keys()].some(k => !['page', 'size', 'sort'].includes(k));
  const head = <div className="pw-page-heading"><div><h1 tabIndex={-1}>{lookup ? 'Tra cứu vận đơn của bạn' : 'Quản lý vận đơn'}</h1></div><Link className="pw-primary" to="/personal/create">+ Tạo vận đơn</Link></div>;
  const tabs = <Categories raw={raw} active={category} />;
  if (category === 'DRAFT' && draftView) return <section className="pm-workspace">{tabs}{draftView}</section>;
  if (!supported) return <section className="pm-workspace">{head}{tabs}<div className="pw-panel pm-dependency"><h2>Nhóm vận đơn không hợp lệ</h2><Link className="pw-secondary" to="/personal/shipments">Về tất cả vận đơn</Link></div></section>;
  return <section className="pm-workspace">{head}<div className="pc-list">{tabs}<Filters key={query} parameters={parameters} change={change} />
    {error ? <div className="pw-panel pm-error"><h2>Chưa thể hiển thị vận đơn</h2><p role="alert">{error}</p><button className="pw-secondary" onClick={() => { setResult(undefined); setRevision(v => v + 1); }}>Tải lại vận đơn</button><button className="pw-secondary" onClick={() => change(new URLSearchParams())}>Xóa bộ lọc</button></div> : !data ? <div className="pw-panel pm-loading" role="status">Đang tải vận đơn và số liệu…</div> : <>
      {!journey && <section className="pm-kpis" aria-label="KPI quản lý vận đơn">{[['', 'Tổng vận đơn', data.summary.totalShipments], ['WAITING_FOR_HANDOVER', intakeStatusLabel.WAITING_FOR_HANDOVER, data.summary.waitingForHandover], ['AT_STATION', intakeStatusLabel.AT_STATION, data.summary.atStation]].map(([key, title, amount]) => <button key={title} type="button" onClick={() => status(key)} aria-pressed={(parameters.get('status') ?? '') === key}><span><span>{title}</span><strong>{count(amount)}<small className="ps-visually-hidden">vận đơn</small></strong></span></button>)}</section>}
      <div className="pc-meta"><p className="se-hint">Cột tiếp nhận ghi nhận lần bàn giao đầu tiên. Mở Hành trình để xem từng kiện.</p><div className="pm-kpi-caption"><span>{journey ? journeyCategories.find(([id]) => id === category)?.[1] : 'Tổng hợp tiếp nhận theo bộ lọc'}</span><span>Cập nhật {new Date(data.generatedAt).toLocaleTimeString('vi-VN', { timeZone: data.timeZone })} <button type="button" className="sd-link" onClick={() => { setResult(undefined); setRevision(v => v + 1); }}>Làm mới danh sách</button></span></div></div>
      <section className="pw-panel pm-results"><div className="pm-results-heading"><div><h2>Danh sách vận đơn</h2><p>{count(data.total)} vận đơn phù hợp</p></div><div className="pm-results-options"><span className="pm-period">{parameters.has('from') ? 'Theo khoảng ngày đã chọn' : 'Toàn bộ thời gian'}</span><details className="pm-column-picker" ref={columnPicker} onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) event.currentTarget.open = false; }} onKeyDown={event => { if (event.key === 'Escape') { event.currentTarget.open = false; event.currentTarget.querySelector('summary')?.focus(); } }}><summary>Chọn cột</summary><div>{Object.entries(optionalManagementColumns).map(([key, title]) => <label key={key}><input type="checkbox" checked={visible(key as ManagementColumn)} onChange={event => setColumns(current => event.target.checked ? [...current, key as ManagementColumn] : current.filter(k => k !== key))} />{title}</label>)}</div></details></div></div><ShipmentDownloads key={query + ':' + revision + ':' + data.generatedAt} data={data} selected={selected} columns={columns} query={query} />
      {data.items.length ? <div className="pm-table-scroll" role="region" aria-label="Bảng quản lý vận đơn" tabIndex={0}><table role="table" className="pm-table" style={{ "--column-width": (620 + columns.length * 130) + "px" } as React.CSSProperties}><thead role="rowgroup"><tr role="row"><th role="columnheader" scope="col" className="pm-select"><input type="checkbox" ref={node => { if (node) node.indeterminate = selected.length > 0 && selected.length < data.items.length; }} aria-label="Chọn tất cả vận đơn trên trang" checked={data.items.length > 0 && selected.length === data.items.length} onChange={event => setSelection({ source: data, ids: event.target.checked ? data.items.map(i => i.record.shipment.id) : [] })} /></th>
        <th role="columnheader" scope="col">Mã / ngày tạo</th>{visible('contacts') && <th role="columnheader" scope="col">Người gửi / người nhận</th>}
          {visible('route') && <th role="columnheader" scope="col">Tuyến / dịch vụ</th>}
          {visible('parcels') && <th role="columnheader" scope="col">Kiện hàng</th>}
          {visible('fees') && <th role="columnheader" scope="col">Cước / nghĩa vụ</th>}<th role="columnheader" scope="col">Tiếp nhận</th>
        <th role="columnheader" scope="col">Thao tác</th>
        </tr></thead>
        <tbody role="rowgroup">{data.items.map(({ record: { shipment: s, obligation }, status }) => <tr role="row" key={s.id}><td role="cell" className="pm-select"><input type="checkbox" aria-label={'Chọn ' + s.code} checked={selected.includes(s.id)} onChange={event => select(s.id, event.target.checked)} /></td>
          <td role="cell"><span className="pm-inline-label" aria-hidden="true">Mã / ngày tạo</span><Link className="pm-code" state={returnState} to={'/personal/shipments/' + s.id} title={s.code}>{s.code}</Link><small>{new Date(s.createdAt).toLocaleString('vi-VN', { timeZone: data.timeZone, dateStyle: 'short', timeStyle: 'short' })}</small>{s.input.reference && <span className="pm-reference">{s.input.reference}</span>}</td>{visible('contacts') &&
          <td role="cell"><span className="pm-inline-label" aria-hidden="true">Người gửi / người nhận</span><div className="pm-contact"><small>Gửi</small><span>{s.input.sender.name}</span></div><div className="pm-contact"><small>Nhận</small><span>{s.input.recipient.name}<small>{s.input.recipient.phone}</small></span></div></td>}
          {visible('route') &&
          <td role="cell"><span className="pm-inline-label" aria-hidden="true">Tuyến / dịch vụ</span>{routeName(s.quote.route.originCode, s.quote.route.destinationCode)}<small>{serviceLabel(bookedService(s.quote.tariffVersion))}</small><small>{s.quote.route.dropOffCode ?? 'Lấy tại địa chỉ'}</small></td>}
          {visible('parcels') &&
          <td role="cell"><span className="pm-inline-label" aria-hidden="true">Kiện hàng</span>{s.parcels.length} kiện</td>}
          {visible('fees') &&
          <td role="cell"><span className="pm-inline-label" aria-hidden="true">Cước / nghĩa vụ</span><strong>{money(s.totalVnd)}</strong><span className="pb-unpaid">{obligation.state} · Khi đặt đơn</span></td>}
          <td role="cell"><span className="pm-inline-label" aria-hidden="true">Tiếp nhận</span><span className={'pm-status pm-status-' + status}>{intakeStatusLabel[status]}</span></td>
          <td role="cell"><span className="pm-inline-label" aria-hidden="true">Thao tác</span><Link state={returnState} to={'/personal/shipments/' + s.id}>Xem vận đơn →</Link><Link state={returnState} to={'/personal/shipments/' + s.id + '?tab=tracking'}>Hành trình</Link><Link state={returnState} to={'/personal/shipments/' + s.id + '?tab=documents'}>Nhãn & chứng từ</Link></td>
        </tr>)}</tbody></table></div> : <div className="pm-empty"><span className="pm-empty-symbol" aria-hidden="true"><svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinejoin="round"><path d="m3 7 9-4 9 4-9 4-9-4Zm0 0v10l9 4 9-4V7M12 11v10" /></svg></span><h2>{data.total !== '0' ? 'Trang này không có vận đơn' : filtered ? 'Không có vận đơn phù hợp' : 'Bạn chưa có vận đơn đã đặt'}</h2><p>{data.total !== '0' ? 'Quay về trang đầu để xem dữ liệu.' : filtered ? 'Thử thay đổi điều kiện tìm kiếm hoặc xóa bộ lọc.' : 'Bản nháp được lưu riêng. Vận đơn xuất hiện sau khi bạn xác nhận Booking thành công.'}</p>{data.total !== '0' ? <button className="pw-secondary" onClick={() => { const next = new URLSearchParams(parameters); next.delete('page'); change(next); }}>Về trang đầu</button> : <Link className="pw-secondary" to={filtered ? '/personal/shipments' : '/personal/shipments?tab=drafts'}>{filtered ? 'Xóa bộ lọc' : 'Xem đơn nháp'}</Link>}</div>}
      <nav className="pm-pagination" aria-label="Phân trang vận đơn"><span>Trang {data.page + 1} · 20 vận đơn / trang</span><button className="pw-secondary" disabled={data.page === 0} onClick={() => page(-1)}>Trang trước</button><button className="pw-secondary" disabled={!data.hasNext} onClick={() => page(1)}>Trang sau</button></nav></section>
    </>}</div>
  </section>;
}

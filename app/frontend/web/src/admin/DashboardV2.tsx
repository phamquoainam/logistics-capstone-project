import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import { adminSession, AdminSessionError } from './session';
import { parseContextV2, parseDashboardV2, parseApplicationsV2, parseShipmentPageV2, parametersV2 } from './v2-data';
import type { QueryV2, DashboardV2, MetricV2, SectionV2, ApplicationPageV2 } from './v2-data';
import { todayVietnam, daysBefore, date, displayNumber, parseDashboard, queryParameters } from './data';
import type { AdminContext, Shipment, Dashboard as LegacyDashboard } from './data';
import { stateLabels } from './governance';
import { chartAxis, chartPercent } from '../customer/chart-math';
import { adminTabs } from '../internal/navigation';
import { DashboardTabs } from './ConsoleViews';
import CarrierSites from './CarrierSites';
import ShipmentOversight from './ShipmentOversight';
import MerchantWork from './MerchantWork';
import { OperationalRisk, ServiceHealth } from './OverviewSources';
const labels: Record<string, string> = { BOOKINGS: 'Vận đơn đã đặt', WAITING_HANDOVER: 'Chờ bàn giao', ACCEPTED: 'Đã tiếp nhận', PARCELS: 'Kiện hàng', CONFIRMED_FEES: 'Cước xác nhận', UNPAID_FEES: 'Cước chưa thanh toán', APPLICATIONS_SUBMITTED: 'Hồ sơ đã nộp', APPLICATIONS_UNDER_REVIEW: 'Đang thẩm định', APPLICATIONS_NEEDS_INFORMATION: 'Cần bổ sung', APPLICATIONS_APPROVED: 'Đã duyệt', APPLICATIONS_REJECTED: 'Từ chối', APPLICATIONS_WITHDRAWN: 'Đã rút', APPLICATION_PROCESSING_TOTAL_MS: 'Tổng thời gian', APPLICATION_PROCESSING_AVG_MS: 'Thời gian xử lý trung bình', APPLICATION_PROCESSING_MIN_MS: 'Nhanh nhất', APPLICATION_PROCESSING_MAX_MS: 'Lâu nhất' };
const format = (m: MetricV2) => m.value === null ? 'Chưa có mẫu' : m.unit === 'MILLISECOND' ? `${displayNumber((BigInt(m.value) / 1000n).toString())},${(BigInt(m.value) % 1000n).toString().padStart(3, '0')} giây` : `${displayNumber(m.value)}${m.unit === 'VND' ? ' đ' : ''}`;
function problem(failure: unknown) { const code = failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE';return code === 'SNAPSHOT_EXPIRED' ? 'Số liệu hoặc phạm vi đã thay đổi. Làm mới để tiếp tục.' : code === 'ACCESS_DENIED' || code === 'RESOURCE_NOT_FOUND' ? 'Quyền hiện tại không cho phép đọc dữ liệu này.' : 'Chưa tải được dữ liệu đã xác minh. Vui lòng thử lại.'; }
function periodError(from: string, to: string, today: string) {
  if (!date(from) || !date(to)) return 'Hãy nhập đủ ngày bắt đầu và ngày kết thúc.';
  if (from > to) return 'Ngày kết thúc không được trước ngày bắt đầu.';
  if (to > today) return 'Chỉ xem được số liệu đến hôm nay.';
  if (Date.parse(to) - Date.parse(from) >= 366 * 86400000) return 'Hãy chọn tối đa 366 ngày, tính cả ngày bắt đầu và kết thúc.';
  return '';
}

function Trend({ section, disabled, choose }: { section: SectionV2; disabled: boolean; choose: (key: string, from: string, to: string) => void }) {
  const key = section.key === 'MERCHANT' ? 'APPLICATIONS_SUBMITTED' : section.key === 'FINANCE' ? 'CONFIRMED_FEES' : 'BOOKINGS', points = section.series.filter(p => p.metric === key), axis = chartAxis(points.map(p => p.value));
  return <svg className="ap-v2-trend" viewBox="0 0 700 200" role="img" aria-label={labels[key] + ' theo thời gian'}>{[0, 1, 2, 3].map(i => <line key={i} x1="20" x2="690" y1={20 + i * 50} y2={20 + i * 50} stroke="#dfe7f1" strokeDasharray="3 5" />)}{points.map((p, i) => { const width = 665 / points.length, height = chartPercent(p.value, axis.maximum) * 1.5, select = () => { if (!disabled) choose(key, p.from, new Date(Date.parse(p.to) - 86400000).toISOString().slice(0, 10)); };return <g key={p.from} role="button" tabIndex={disabled ? -1 : 0} aria-disabled={disabled} aria-label={`${p.from}: ${displayNumber(p.value)}`} onClick={select} onKeyDown={e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault();select(); } }}><rect x={20 + i * width} y="20" width={width} height="150" fill="transparent" /><rect x={20 + i * width + width * .15} y={170 - height} width={Math.max(1, width * .7)} height={height} rx="3" fill={section.key === 'MERCHANT' ? '#FF7A00' : '#0B2D5B'} /><title>{p.from}: {displayNumber(p.value)}</title></g>; })}</svg>;
}
function Detail({ row, report, context, metric, close, onFailure }: {
  row: Shipment; report: DashboardV2; metric: string; context: AdminContext;
  close: () => void; onFailure: (failure: unknown) => void;
}) {
  const [legacy, setLegacy] = useState<LegacyDashboard | null>(null);
  useEffect(() => {
    let active = true;
    // The detail API needs its own snapshot, but must retain the selected KPI.
    void adminSession.read('dashboard', queryParameters(report.query), v => parseDashboard(v, context, report.query))
      .then(value => {
        if (active) setLegacy(value);
      })
      .catch(failure => { if (active) onFailure(failure); });
    return () => { active = false; };
  }, [row.id, report, context, onFailure]);
  if (!legacy) return <p role="status">Đang xác minh chi tiết…</p>;
  const source = legacy.sections.flatMap(section => section.metrics).find(item => item.key === metric && item.drilldown);
  if (!source) return <p role="alert">Không thể xác minh chỉ số đã chọn. Hãy làm mới số liệu.</p>;
  return <ShipmentOversight row={row} report={legacy} metric={source.key} close={close} />;
}
type Listing = { key: string; applications?: ApplicationPageV2; shipments?: Shipment[]; hasNext: boolean };
export default function DashboardV2View({ context, workPolicies }: { context: AdminContext; workPolicies: readonly (string | null)[] }) {
  const [params, setParams] = useSearchParams(), today = todayVietnam(), fromKey = params.get('from'), toKey = params.get('to'), grainKey = params.get('grain'), statusKey = params.get('shipmentStatus'), appKey = params.get('applicationState'), policyKey = params.get('policyId');
  const query = useMemo<QueryV2>(() => ({ from: fromKey ?? daysBefore(today, 29), to: toKey ?? today, grain: (grainKey ?? 'DAY') as QueryV2['grain'], shipmentStatus: statusKey as QueryV2['shipmentStatus'], regionId: null, applicationState: appKey, policyId: policyKey }), [fromKey, toKey, grainKey, statusKey, appKey, policyKey, today]);
  const [report, setReport] = useState<DashboardV2 | null>(null), [error, setError] = useState(''), [refresh, setRefresh] = useState(0), [loading, setLoading] = useState(true), [clock, setClock] = useState(Date.now);
  const [scope, setScope] = useState<ReturnType<typeof parseContextV2> | null>(null), [listing, setListing] = useState<Listing | null>(null), [rowError, setRowError] = useState(''), [rowLoading, setRowLoading] = useState(false), [selected, setSelected] = useState<Shipment | null>(null);
  const canReadWork = scope?.resourceScopes.some(s => s.kind === 'MERCHANT_POLICY' && workPolicies.includes(s.id) && s.capabilities.includes('task.read') && s.capabilities.includes('application.read')) ?? false;
  const [from, setFrom] = useState(query.from), [to, setTo] = useState(query.to), queryKey = parametersV2(query).toString(), tab = params.get('tab') ?? 'overview';
  // Back and Forward change the applied period without remounting the filter form.
  useEffect(() => {
    setFrom(query.from);
    setTo(query.to);
  }, [query.from, query.to]);
  const tabs = useMemo(() => adminTabs(context.permissions), [context.permissions]);
  const tabAllowed = tabs.some(item => item.id === tab);
  const network = tab === 'network';
  const health = tab === 'platform';
  const independent = network || health;
  const rangeError = periodError(from, to, today);
  const location = useLocation();
  const defaultQueue = tab === 'merchant' && !location.state?.merchantQueueClosed;
  const activeMetric = useRef<HTMLButtonElement>(null);
  const detailFailed = useCallback((failure: unknown) => {
    setSelected(null);
    // This check reads the dashboard itself. An access or snapshot failure also
    // invalidates the previously displayed totals and contributing shipments.
    if (failure instanceof AdminSessionError && (failure.code === 'ACCESS_DENIED' || failure.code === 'SNAPSHOT_EXPIRED')) {
      setReport(null);
      setScope(null);
      setListing(null);
      setError(problem(failure));
      return;
    }
    setRowError(problem(failure));
  }, []);
  function closeListing() {
    activeMetric.current?.focus();
    const next = new URLSearchParams(params);
    next.delete('metric');
    next.delete('page');
    setParams(next, { state: tab === 'merchant' ? { merchantQueueClosed: true } : null });
  }
  const valid = tabAllowed && !periodError(query.from, query.to, today) && ['DAY', 'WEEK', 'MONTH'].includes(query.grain) && (query.shipmentStatus === null || ['BOOKED', 'AT_STATION'].includes(query.shipmentStatus)) && (query.applicationState === null || Object.hasOwn(stateLabels, query.applicationState)) && (query.policyId === null || /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(query.policyId)) && !(query.shipmentStatus && (query.applicationState || query.policyId)) && [...params.keys()].every(k => ['from', 'to', 'grain', 'shipmentStatus', 'applicationState', 'policyId', 'metric', 'page', 'tab'].includes(k)) && ['from', 'to', 'grain', 'shipmentStatus', 'applicationState', 'policyId', 'metric', 'page', 'tab'].every(k => params.getAll(k).length <= 1);
  const current = !independent && valid && report && parametersV2(report.query).toString() === queryKey ? report : null, stale = !!current && clock - Date.parse(current.generatedAt) >= 900000, metric = params.get('metric') ?? (defaultQueue ? 'APPLICATIONS_SUBMITTED' : ''), page = /^(0|[1-9][0-9]{0,4})$/.test(params.get('page') ?? '0') ? Number(params.get('page') ?? '0') : -1;
  const requested = params.has('metric') || params.has('page') || defaultQueue;
  const canList = page >= 0 && page <= 10000 && !!current?.sections.some(section =>
    section.metrics.some(item => item.key === metric && item.drilldown));
  const listKey = `${current?.snapshotId}|${metric}|${page}`, list = canList && listing?.key === listKey && !stale ? listing : null;
  useEffect(() => { const id = setInterval(() => setClock(Date.now()), 30000);return () => clearInterval(id); }, []);
  useEffect(() => {
    setError('');setReport(null);setListing(null);setSelected(null);setScope(null);
    if (independent || !valid) { setLoading(false);return; }
    let active = true;setLoading(true);
    void Promise.all([adminSession.read('context', new URLSearchParams(), v => parseContextV2(v, context.accountId), undefined, 2), adminSession.read('dashboard', parametersV2(query), v => parseDashboardV2(v, context, query), undefined, 2)]).then(([c, r]) => { if (active) { if (c.resourceScopeVersion !== r.resourceScopeVersion) { setError(problem(new AdminSessionError('SNAPSHOT_EXPIRED')));return; }setScope(c);setReport(r); } }).catch(e => { if (active) setError(problem(e)); }).finally(() => { if (active) setLoading(false); });return () => { active = false; };
  }, [context, query, valid, refresh, independent]);
  useEffect(() => {
    // Closing the list or changing its scope also invalidates the last successful response.
    setListing(null);
    setSelected(null);
    setRowError('');
    setRowLoading(false);
    if (!current || stale || !canList) return;
    let active = true;
    setRowLoading(true);
    const p = parametersV2(current.query);p.set('snapshotId', current.snapshotId);p.set('metric', metric);p.set('page', String(page));p.set('size', '20');
    const work = metric.startsWith('APPLICATION') ? adminSession.read('merchant-applications', p, v => parseApplicationsV2(v, current, metric, page), undefined, 2).then(v => { if (active) setListing({ key: listKey, applications: v, hasNext: v.hasNext }); }) : adminSession.read('shipments', p, v => parseShipmentPageV2(v, current, metric, page), undefined, 2).then(v => { if (active) setListing({ key: listKey, shipments: v.items, hasNext: v.hasNext }); });
    void work.catch(e => { if (active) { setListing(null);setRowError(problem(e)); } }).finally(() => { if (active) setRowLoading(false); });return () => { active = false; };
  }, [current, stale, canList, metric, page, tab, listKey]);
  function change(updates: Record<string, string | null>) { const next = new URLSearchParams(params);next.delete('metric');next.delete('page');for (const [key, value] of Object.entries(updates)) { if (value) next.set(key, value);else next.delete(key); }setParams(next); }
  function drill(key: string, start?: string, end?: string) { if (!current || stale) return;const next = new URLSearchParams(params);next.set('metric', key);next.delete('page');if (start && end) { next.set('from', start);next.set('to', end);setFrom(start);setTo(end); }setParams(next); }
  const sections = current?.sections ?? [], metrics = sections.flatMap(s => s.metrics), merchant = sections.find(s => s.key === 'MERCHANT'), shipping = sections.find(s => s.key === 'SHIPMENTS'), finance = sections.find(s => s.key === 'FINANCE');
  const visible = tab === 'merchant' ? merchant?.metrics.filter(m => !m.key.startsWith('APPLICATION_PROCESSING_') || m.key === 'APPLICATION_PROCESSING_AVG_MS') ?? [] : tab === 'finance' ? finance?.metrics ?? [] : metrics.filter(m => ['BOOKINGS', 'WAITING_HANDOVER', 'ACCEPTED', 'UNPAID_FEES', 'APPLICATIONS_SUBMITTED', 'APPLICATIONS_UNDER_REVIEW'].includes(m.key));
  const panels = tab === 'merchant' ? merchant ? [merchant] : [] : tab === 'finance' ? finance ? [finance] : [] : tab === 'overview' ? [shipping, merchant].filter((s): s is SectionV2 => !!s) : [];
  return <section className="ap-v2" aria-label="Dashboard v2">
    <DashboardTabs tabs={tabs} active={tab} select={id => id === 'platform' ? setParams({ tab: id }) : change({ tab: id === 'overview' ? null : id, shipmentStatus: null, applicationState: null, policyId: null })} />
    <div id="admin-tab-panel" role={tabAllowed ? 'tabpanel' : undefined} aria-labelledby={tabAllowed ? 'admin-tab-' + tab : undefined} tabIndex={0}>
    {health && valid && (params.size === 1 ? <ServiceHealth /> : <p role="alert">Bộ lọc tình trạng dịch vụ không hợp lệ.</p>)}
    {network && valid && (!params.has('metric') && !params.has('page')
      ? <CarrierSites overview /> : <p role="alert">Bộ lọc mạng lưới không hợp lệ.</p>)}
    {tabAllowed && ['overview', 'merchant', 'finance'].includes(tab) && <form className="ap-v2-filters" onSubmit={e => { e.preventDefault();if (!rangeError) change({ from, to }); }}><div className="ap-presets">{[[1, 'Hôm nay'], [7, '7 ngày'], [30, '30 ngày'], [90, '90 ngày']].map(([days, label]) => <button type="button" key={days} className={query.to === today && query.from === daysBefore(today, Number(days) - 1) ? 'active' : ''} onClick={() => { const start = daysBefore(today, Number(days) - 1);setFrom(start);setTo(today);change({ from: start, to: today }); }}>{label}</button>)}</div><label>Từ ngày<input type="date" value={from} max={today} aria-invalid={!!rangeError} aria-describedby={rangeError ? 'admin-period-error' : undefined} onChange={e => setFrom(e.target.value)} required /></label><label>Đến ngày<input type="date" value={to} max={today} aria-invalid={!!rangeError} aria-describedby={rangeError ? 'admin-period-error' : undefined} onChange={e => setTo(e.target.value)} required /></label><label>Nhóm thời gian<select value={query.grain} onChange={e => change({ grain: e.target.value })}><option value="DAY">Ngày</option><option value="WEEK">Tuần</option><option value="MONTH">Tháng</option></select></label>
      {['overview', 'finance'].includes(tab) && <label>Trạng thái vận đơn<select value={query.shipmentStatus ?? ''} onChange={e => change({ shipmentStatus: e.target.value || null, applicationState: null, policyId: null })}><option value="">Tất cả trạng thái hỗ trợ</option><option value="BOOKED">Chờ bàn giao</option><option value="AT_STATION">Đã tiếp nhận</option></select></label>}
      {tab === 'merchant' && <><label>Trạng thái hồ sơ<select value={query.applicationState ?? ''} onChange={e => change({ applicationState: e.target.value || null, shipmentStatus: null })}><option value="">Tất cả</option>{Object.entries(stateLabels).map(([key, value]) => <option key={key} value={key}>{value}</option>)}</select></label><label>Phạm vi policy<select value={query.policyId ?? ''} onChange={e => change({ policyId: e.target.value || null, shipmentStatus: null })}><option value="">Phạm vi được cấp</option>{scope?.resourceScopes.filter(s => s.kind === 'MERCHANT_POLICY' && s.capabilities.includes('application.read')).map(s => <option key={s.id} value={s.id}>{s.id}</option>)}</select></label></>}
      <button className="ap-primary" type="submit" disabled={loading}>Áp dụng</button><button className="ap-secondary" type="button" disabled={loading} onClick={() => { setListing(null);setRefresh(n => n + 1); }}>Làm mới số liệu</button>
      {rangeError && <p className="ap-error" role="alert" id="admin-period-error">{rangeError}</p>}
    </form>}
    {!valid && <p role="alert" className="ap-error">{tabAllowed ? 'Bộ lọc chưa hợp lệ.' : 'Không thể mở mục này. Hãy chọn một mục trong thanh điều hướng.'}</p>}{!independent && loading && valid && <p role="status">Đang đọc nguồn nghiệp vụ…</p>}{!independent && valid && error && <p role="alert" className="ap-error">{error}</p>}{stale && <p role="alert" className="ap-error">Snapshot đã hết hạn. Làm mới để xem danh sách khớp KPI.</p>}
    {current && <>{['overview', 'merchant', 'finance'].includes(tab) && <p className="ap-v2-cohort">{tab === 'merchant' ? 'Hồ sơ theo lần nộp đầu tiên; mỗi hồ sơ đếm một lần.' : tab === 'finance' ? 'Cước xác nhận theo cùng cohort ngày Booking.' : 'Vận đơn theo ngày Booking; hồ sơ theo lần nộp đầu tiên.'} {query.from} / {query.to} · Chốt lúc {new Date(current.generatedAt).toLocaleTimeString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })} · Asia/Ho_Chi_Minh</p>}
      {['overview', 'merchant', 'finance'].includes(tab) && <div className="ap-v2-kpis">{visible.map(m => { const meta = current.metricMetadata.find(v => v.metricKey === m.key);return <button ref={m.key === metric ? activeMetric : undefined} key={m.key} className={'ap-v2-kpi ' + (m.unit === 'VND' ? 'money' : '')} disabled={stale || !m.drilldown} onClick={() => drill(m.key)}><span>{labels[m.key] ?? m.key}</span><strong>{format(m)}</strong>{meta?.sampleCount !== null && meta?.sampleCount !== undefined && <small>{meta.sampleCount} hồ sơ có quyết định</small>}</button>; })}</div>}
      <div className="ap-v2-charts">{panels.map(section => <section className="ap-panel" key={section.key}><h2>{section.key === 'MERCHANT' ? 'Hồ sơ Merchant theo lần nộp đầu' : section.key === 'FINANCE' ? 'Cước theo Booking' : 'Sản lượng Booking'}</h2>{section.availability === 'AVAILABLE' ? <><Trend section={section} disabled={stale} choose={drill} /><div className="ap-v2-breakdown">{section.metrics.filter(m => !m.key.startsWith('APPLICATION_PROCESSING_')).map(m => <button key={m.key} disabled={!m.drilldown || stale} onClick={() => drill(m.key)}><span>{labels[m.key]}</span><strong>{format(m)}</strong></button>)}</div></> : <p>Nguồn chưa khả dụng trong phạm vi hiện tại.</p>}</section>)}</div>
      {tab === 'risk' && <OperationalRisk merchant={context.permissions.includes('ADMIN_MERCHANT_READ')} work={canReadWork} />}{tab === 'decisions' && (canReadWork ? <MerchantWork /> : <section className="ap-panel"><h2>Decisions</h2><p>Chưa có quyền công việc trong phạm vi hiện hành.</p></section>)}
      {requested && <section className="ap-panel"><div className="ap-v2-title"><h2>{canList && Object.hasOwn(labels, metric) ? labels[metric] : 'Danh sách chi tiết'}</h2><button className="ap-secondary" onClick={closeListing}>Đóng danh sách</button></div>{!canList && <p role="alert">Chỉ số hoặc trang không hợp lệ. Hãy đóng danh sách và chọn lại chỉ số.</p>}{canList && rowLoading && <p role="status">Đang đối chiếu snapshot…</p>}{canList && rowError && <p role="alert">{rowError}</p>}
        {list?.applications && <div className="ap-table-scroll"><table><thead><tr><th>Hồ sơ</th><th>Trạng thái hiện hành</th><th>Nộp lần đầu</th><th>Cập nhật</th><th>Thao tác</th></tr></thead><tbody>{list.applications.items.map(row => <tr key={row.id}><td><code>{row.id}</code></td><td>{stateLabels[row.state]}</td><td>{new Date(row.submittedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</td><td>{new Date(row.updatedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</td><td><Link to={'/admin/merchants/applications?applicationId=' + row.id}>Mở hồ sơ</Link></td></tr>)}</tbody></table>{list.applications.items.length === 0 && <p>Không có hồ sơ khớp chỉ số.</p>}</div>}
        {list?.shipments && <div className="ap-table-scroll"><table><thead><tr><th>Mã vận đơn</th><th>Trạng thái</th><th>Kiện</th><th>Thao tác</th></tr></thead><tbody>{list.shipments.map(row => <tr key={row.id}><td>{row.code}</td><td>{row.status === 'BOOKED' ? 'Chờ bàn giao' : 'Đã tiếp nhận'}</td><td>{row.parcelCount}</td><td><button className="ap-secondary" onClick={() => { setRowError(''); setSelected(row); }}>Chi tiết</button></td></tr>)}</tbody></table>{list.shipments.length === 0 && <p>Không có vận đơn khớp chỉ số.</p>}</div>}
        {list && <nav aria-label="Phân trang snapshot"><button className="ap-secondary" disabled={page === 0 || rowLoading || stale} onClick={() => setParams(p => { const n = new URLSearchParams(p);n.set('page', String(page - 1));return n; })}>Trước</button><span>Trang {page + 1}</span><button className="ap-secondary" disabled={!list.hasNext || rowLoading || stale} onClick={() => setParams(p => { const n = new URLSearchParams(p);n.set('page', String(page + 1));return n; })}>Tiếp</button></nav>}{selected && list?.shipments?.includes(selected) && <Detail key={selected.id} row={selected} metric={metric} report={current} context={context} onFailure={detailFailed} close={() => setSelected(null)} />}</section>}
      {['overview', 'merchant', 'finance'].includes(tab) && <details className="ap-sources"><summary>Định nghĩa, mẫu số và nguồn dữ liệu</summary><p>ARGO_ADMIN_METRICS_2 · Asia/Ho_Chi_Minh. Cước xác nhận và UNPAID không phải doanh thu; chưa có COD, collection hay settlement. Phạm vi vùng vận hành chưa có nguồn chính thức.</p><p>Snapshot chỉ mở drill-through trong 15 phút; thay đổi nguồn hoặc thẩm quyền buộc làm mới. Thời điểm kiểm tra nguồn không phải thời điểm sự kiện.</p><div className="ap-table-scroll"><table className="ap-v2-metadata"><thead><tr><th>Metric</th><th>Tử số / Mẫu số</th><th>Sự kiện nguồn gần nhất</th><th>Kiểm tra nguồn</th><th>Freshness</th></tr></thead><tbody>{current.metricMetadata.map(m => <tr key={m.metricKey}><td>{labels[m.metricKey] ?? m.metricKey}</td><td>{m.numerator}{m.denominator === null ? ' · count/sum' : ' / ' + m.denominator}</td><td>{m.lastSourceEventAt ? new Date(m.lastSourceEventAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' }) : 'Chưa có sự kiện đóng góp'}</td><td>{new Date(m.sourceCheckedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</td><td>{m.freshness}</td></tr>)}</tbody></table></div></details>}
    </>}
    </div>
  </section>;
}

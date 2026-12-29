import DashboardFilters from './DashboardFilters';
import Trend from './DashboardTrend';
import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { adminSession, AdminSessionError } from './session';
import { parseContextV2, parseDashboardV2, parseApplicationsV2, parseShipmentPageV2, parametersV2 } from './v2-data';
import type { QueryV2, DashboardV2, MetricV2, SectionV2, ApplicationPageV2 } from './v2-data';
import { todayVietnam, daysBefore, date, displayNumber, parseDashboard, shipmentStatusLabels, queryParameters } from './data';
import type { AdminContext, Shipment, Dashboard as LegacyDashboard } from './data';
import { stateLabels } from './governance';
import { NetworkOverview } from './CarrierSites';
import ShipmentOversight from './ShipmentOversight';
import MerchantWork from './MerchantWork';
import { OperationalRisk, ServiceHealth } from './OverviewSources';
const labels: Record<string, string> = { BOOKINGS: 'Vận đơn đã đặt', WAITING_HANDOVER: 'Chờ bàn giao', ACCEPTED: 'Đã tiếp nhận', PARCELS: 'Kiện hàng', CONFIRMED_FEES: 'Cước xác nhận', UNPAID_FEES: 'Cước chưa thanh toán khi đặt đơn', APPLICATIONS_SUBMITTED: 'Hồ sơ đã nộp', APPLICATIONS_UNDER_REVIEW: 'Đang thẩm định', APPLICATIONS_NEEDS_INFORMATION: 'Cần bổ sung', APPLICATIONS_APPROVED: 'Đã duyệt', APPLICATIONS_REJECTED: 'Từ chối', APPLICATIONS_WITHDRAWN: 'Đã rút', APPLICATION_PROCESSING_TOTAL_MS: 'Tổng thời gian', APPLICATION_PROCESSING_AVG_MS: 'Thời gian xử lý trung bình', APPLICATION_PROCESSING_MIN_MS: 'Nhanh nhất', APPLICATION_PROCESSING_MAX_MS: 'Lâu nhất' };
const format = (m: MetricV2) => m.value === null ? 'Chưa có mẫu' : m.unit === 'MILLISECOND' ? `${displayNumber((BigInt(m.value) / 1000n).toString())},${(BigInt(m.value) % 1000n).toString().padStart(3, '0')} giây` : `${displayNumber(m.value)}${m.unit === 'VND' ? ' đ' : ''}`;
function problem(failure: unknown) { const code = failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE';return code === 'SNAPSHOT_EXPIRED' ? 'Số liệu hoặc phạm vi đã thay đổi. Làm mới để tiếp tục.' : code === 'ACCESS_DENIED' || code === 'RESOURCE_NOT_FOUND' ? 'Quyền hiện tại không cho phép đọc dữ liệu này.' : 'Chưa tải được dữ liệu đã xác minh. Vui lòng thử lại.'; }
function ChartPanel({ section, stale, drill, visible }: {
  section: SectionV2;
  stale: boolean;
  drill: (key: string, from?: string, to?: string) => void;
  visible: MetricV2[];
}) {
  const key = section.key === 'MERCHANT' ? 'APPLICATIONS_SUBMITTED' : section.key === 'FINANCE' ? 'CONFIRMED_FEES' : 'BOOKINGS';
  const title = section.key === 'MERCHANT' ? 'Hồ sơ Merchant theo lần nộp đầu' : section.key === 'FINANCE' ? 'Cước theo Booking' : 'Sản lượng Booking';
  const interactive = !stale && section.metrics.some(metric => metric.key === key && metric.drilldown);
  return <section className="ap-panel">
    <h2>{title}</h2>
    {section.availability === 'AVAILABLE' ? <>
      <Trend metric={key} points={section.series} title={labels[key] + ' theo thời gian'}
        color={section.key === 'MERCHANT' ? 'var(--ap-success)' : undefined}
        choose={interactive ? drill : undefined} />
      <div className="ap-v2-breakdown">{section.metrics
        .filter(metric => !metric.key.startsWith('APPLICATION_PROCESSING_') && !visible.includes(metric))
        .map(metric => <button key={metric.key} disabled={!metric.drilldown || stale}
          onClick={() => drill(metric.key)}><span>{labels[metric.key]}</span><strong>{format(metric)}</strong></button>)}
      </div>
    </> : <p>Nguồn chưa khả dụng trong phạm vi hiện tại.</p>}
  </section>;
}
function Detail({ row, report, context, close }: { row: Shipment; report: DashboardV2; context: AdminContext; close: () => void }) {
  const [legacy, setLegacy] = useState<LegacyDashboard | null>(null), [error, setError] = useState('');
  useEffect(() => { let active = true;void adminSession.read('dashboard', queryParameters(report.query), v => parseDashboard(v, context, report.query)).then(v => { if (active) setLegacy(v); }).catch(e => { if (active) setError(problem(e)); });return () => { active = false; }; }, [row.id, report, context]);
  return <>{error && <p role="alert">{error}</p>}{!legacy && !error && <p role="status">Đang xác minh chi tiết…</p>}{legacy && <ShipmentOversight row={row} report={legacy} metric="BOOKINGS" close={close} />}</>;
}
type Listing = { key: string; applications?: ApplicationPageV2; shipments?: Shipment[]; hasNext: boolean };
export default function DashboardV2View({ context }: { context: AdminContext }) {
  const [params, setParams] = useSearchParams(), today = todayVietnam(), fromKey = params.get('from'), toKey = params.get('to'), grainKey = params.get('grain'), statusKey = params.get('shipmentStatus'), appKey = params.get('applicationState'), policyKey = params.get('policyId');
  const query = useMemo<QueryV2>(() => ({ from: fromKey ?? daysBefore(today, 29), to: toKey ?? today, grain: (grainKey ?? 'DAY') as QueryV2['grain'], shipmentStatus: statusKey as QueryV2['shipmentStatus'], regionId: null, applicationState: appKey, policyId: policyKey }), [fromKey, toKey, grainKey, statusKey, appKey, policyKey, today]);
  const [report, setReport] = useState<DashboardV2 | null>(null), [error, setError] = useState(''), [refresh, setRefresh] = useState(0), [loading, setLoading] = useState(true), [clock, setClock] = useState(Date.now);
  const [scope, setScope] = useState<ReturnType<typeof parseContextV2> | null>(null), [listing, setListing] = useState<Listing | null>(null), [rowError, setRowError] = useState(''), [rowLoading, setRowLoading] = useState(false), [selected, setSelected] = useState<Shipment | null>(null);
  const [from, setFrom] = useState(query.from), [to, setTo] = useState(query.to), queryKey = parametersV2(query).toString(), tab = params.get('tab') ?? 'overview';
  const allowedTabs = useMemo(() => ['overview', 'risk', ...(context.permissions.includes('ADMIN_MERCHANT_READ') ? ['merchant'] : []), ...(context.permissions.includes('ADMIN_NETWORK_READ') ? ['network'] : []), ...(context.permissions.includes('ADMIN_FINANCE_READ') ? ['finance'] : []), ...(context.permissions.includes('ADMIN_TECHNICAL_READ') ? ['platform'] : []), 'decisions'], [context.permissions]);
  const valid = date(query.from) && date(query.to) && query.from <= query.to && query.to <= today && Date.parse(query.to) - Date.parse(query.from) < 366 * 86400000 && ['DAY', 'WEEK', 'MONTH'].includes(query.grain) && (query.shipmentStatus === null || ['BOOKED', 'AT_STATION'].includes(query.shipmentStatus)) && (query.applicationState === null || Object.hasOwn(stateLabels, query.applicationState)) && (query.policyId === null || /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(query.policyId)) && !(query.shipmentStatus && (query.applicationState || query.policyId)) && [...params.keys()].every(k => ['from', 'to', 'grain', 'shipmentStatus', 'applicationState', 'policyId', 'metric', 'page', 'tab'].includes(k)) && ['from', 'to', 'grain', 'shipmentStatus', 'applicationState', 'policyId', 'metric', 'page', 'tab'].every(k => params.getAll(k).length <= 1);
  const standalone = tab === 'network' || tab === 'platform';
  const current = !standalone && report && parametersV2(report.query).toString() === queryKey ? report : null, stale = !!current && clock - Date.parse(current.generatedAt) >= 900000, metric = params.get('metric') ?? (tab === 'merchant' ? 'APPLICATIONS_SUBMITTED' : ''), page = /^(0|[1-9][0-9]{0,4})$/.test(params.get('page') ?? '0') ? Number(params.get('page') ?? '0') : -1;
  const listKey = `${current?.snapshotId}|${metric}|${page}`, list = listing?.key === listKey && !stale ? listing : null;
  useEffect(() => { const id = setInterval(() => setClock(Date.now()), 30000);return () => clearInterval(id); }, []);
  useEffect(() => {
    if (!valid || standalone) return;let active = true;setLoading(true);setError('');setReport(null);setListing(null);setSelected(null);
    void Promise.all([adminSession.read('context', new URLSearchParams(), v => parseContextV2(v, context.accountId), undefined, 2), adminSession.read('dashboard', parametersV2(query), v => parseDashboardV2(v, context, query), undefined, 2)]).then(([c, r]) => { if (active) { if (c.resourceScopeVersion !== r.resourceScopeVersion) { setError(problem(new AdminSessionError('SNAPSHOT_EXPIRED')));return; }setScope(c);setReport(r); } }).catch(e => { if (active) setError(problem(e)); }).finally(() => { if (active) setLoading(false); });return () => { active = false; };
  }, [context, query, valid, refresh, standalone]);
  useEffect(() => {
    if (!current || stale || !metric || page < 0 || page > 10000 || !allowedTabs.includes(tab)) return;const definition = current.sections.flatMap(s => s.metrics).find(m => m.key === metric);if (!definition?.drilldown) return;
    let active = true;setRowLoading(true);setRowError('');setSelected(null);const p = parametersV2(current.query);p.set('snapshotId', current.snapshotId);p.set('metric', metric);p.set('page', String(page));p.set('size', '20');
    const work = metric.startsWith('APPLICATION') ? adminSession.read('merchant-applications', p, v => parseApplicationsV2(v, current, metric, page), undefined, 2).then(v => { if (active) setListing({ key: listKey, applications: v, hasNext: v.hasNext }); }) : adminSession.read('shipments', p, v => parseShipmentPageV2(v, current, metric, page), undefined, 2).then(v => { if (active) setListing({ key: listKey, shipments: v.items, hasNext: v.hasNext }); });
    void work.catch(e => { if (active) { setListing(null);setRowError(problem(e)); } }).finally(() => { if (active) setRowLoading(false); });return () => { active = false; };
  }, [current, stale, metric, page, tab, allowedTabs, listKey]);
  function change(updates: Record<string, string | null>) { const next = new URLSearchParams(params);next.delete('metric');next.delete('page');for (const [key, value] of Object.entries(updates)) { if (value) next.set(key, value);else next.delete(key); }setParams(next); }
  const listTitle = useRef<HTMLHeadingElement>(null);
  const focusListing = useRef(false);
  useEffect(() => {
    if (focusListing.current && listTitle.current) {
      listTitle.current.focus();
      focusListing.current = false;
    }
  }, [current, params]);
  function drill(key: string, start?: string, end?: string) { if (!current || stale) return;focusListing.current = true;const next = new URLSearchParams(params);next.set('metric', key);next.delete('page');if (start && end) { next.set('from', start);next.set('to', end);setFrom(start);setTo(end); }setParams(next); }
  const sections = current?.sections ?? [], metrics = sections.flatMap(s => s.metrics), merchant = sections.find(s => s.key === 'MERCHANT'), shipping = sections.find(s => s.key === 'SHIPMENTS'), finance = sections.find(s => s.key === 'FINANCE');
  const visible = tab === 'merchant' ? merchant?.metrics.filter(m => !m.key.startsWith('APPLICATION_PROCESSING_') || m.key === 'APPLICATION_PROCESSING_AVG_MS') ?? [] : tab === 'finance' ? finance?.metrics ?? [] : metrics.filter(m => ['BOOKINGS', 'WAITING_HANDOVER', 'ACCEPTED', 'UNPAID_FEES', 'APPLICATIONS_SUBMITTED', 'APPLICATIONS_UNDER_REVIEW'].includes(m.key));
  const canReadWork = context.permissions.includes('ADMIN_MERCHANT_READ') && !!scope?.resourceScopes.some(s =>
    s.kind === 'MERCHANT_POLICY' && s.capabilities.includes('task.read') && s.capabilities.includes('application.read'));
  const panels = tab === 'merchant' ? merchant ? [merchant] : [] : tab === 'finance' ? finance ? [finance] : [] : tab === 'overview' ? [shipping, merchant].filter((s): s is SectionV2 => !!s) : [];
  return <section className="ap-v2" aria-label="Dashboard v2">
    <div className="iw-tabs" role="tablist" aria-label="Dashboard điều hành">{allowedTabs.map((id,index) => <button key={id} role="tab" aria-selected={tab === id}
      tabIndex={tab === id || !allowedTabs.includes(tab) && index === 0 ? 0 : -1}
      onKeyDown={event => {
        const next = event.key === 'ArrowRight' ? (index + 1) % allowedTabs.length
          : event.key === 'ArrowLeft' ? (index - 1 + allowedTabs.length) % allowedTabs.length
          : event.key === 'Home' ? 0 : event.key === 'End' ? allowedTabs.length - 1 : -1;
        if (next < 0) return;
        event.preventDefault();
        event.currentTarget.parentElement?.querySelectorAll<HTMLButtonElement>('[role="tab"]')[next]?.focus();
        change({ tab: next === 0 ? null : allowedTabs[next], shipmentStatus: null, applicationState: null, policyId: null });
      }} onClick={() => change({ tab: id === 'overview' ? null : id, shipmentStatus: null, applicationState: null, policyId: null })}>{{ risk: 'Operational Risk', overview: 'Tổng quan', merchant: 'Merchant Queue', network: 'Network & SLA', finance: 'Finance Exposure', platform: 'Platform Health', decisions: 'Decisions' }[id]}</button>)}</div>
    {['overview', 'merchant', 'finance'].includes(tab) && <form className="ap-v2-filters" onSubmit={e => { e.preventDefault();if (date(from) && date(to) && from <= to && to <= today) change({ from, to }); }}>
        <DashboardFilters today={today} from={query.from} to={query.to}
        custom={!!query.shipmentStatus || !!query.applicationState || !!query.policyId || query.grain !== 'DAY' || query.from !== from || query.to !== to}
        problem={!valid || !!error}
        apply={start => { setFrom(start);setTo(today);change({ from: start, to: today }); }}>
          <label>Từ ngày<input type="date" value={from} max={today} onChange={e => setFrom(e.target.value)} required /></label><label>Đến ngày<input type="date" value={to} min={from} max={today} onChange={e => setTo(e.target.value)} required /></label><label>Nhóm thời gian<select value={query.grain} onChange={e => change({ grain: e.target.value })}><option value="DAY">Ngày</option><option value="WEEK">Tuần</option><option value="MONTH">Tháng</option></select></label>
      {['overview', 'finance'].includes(tab) && <label>Trạng thái vận đơn<select value={query.shipmentStatus ?? ''} onChange={e => change({ shipmentStatus: e.target.value || null, applicationState: null, policyId: null })}><option value="">Tất cả trạng thái hỗ trợ</option><option value="BOOKED">Chờ bàn giao</option><option value="AT_STATION">Đã tiếp nhận</option></select></label>}
      {tab === 'merchant' && <><label>Trạng thái hồ sơ<select value={query.applicationState ?? ''} onChange={e => change({ applicationState: e.target.value || null, shipmentStatus: null })}><option value="">Tất cả</option>{Object.entries(stateLabels).map(([key, value]) => <option key={key} value={key}>{value}</option>)}</select></label><label>Phạm vi policy<select value={query.policyId ?? ''} onChange={e => change({ policyId: e.target.value || null, shipmentStatus: null })}><option value="">Phạm vi được cấp</option>{scope?.resourceScopes.filter(s => s.kind === 'MERCHANT_POLICY' && s.capabilities.includes('application.read')).map(s => <option key={s.id} value={s.id}>{s.id}</option>)}</select></label></>}
      <button className="ap-primary" type="submit" disabled={loading}>Áp dụng</button><button className="ap-secondary" type="button" disabled={loading} onClick={() => { setListing(null);setRefresh(n => n + 1); }}>Làm mới số liệu</button>
        </DashboardFilters></form>}
    {(!valid || !allowedTabs.includes(tab)) && <p role="alert" className="ap-error">Bộ lọc hoặc phân hệ chưa hợp lệ.</p>}{valid && allowedTabs.includes(tab) && tab === 'network' && <NetworkOverview />}
    {valid && allowedTabs.includes(tab) && tab === 'platform' && <ServiceHealth />}
    {!standalone && loading && valid && <p role="status">Đang đọc nguồn nghiệp vụ…</p>}{!standalone && error && <p role="alert" className="ap-error">{error}</p>}{stale && <p role="alert" className="ap-error">Snapshot đã hết hạn. Làm mới để xem danh sách khớp KPI.</p>}
    {current && allowedTabs.includes(tab) && <>{['overview', 'merchant', 'finance'].includes(tab) && <p className="ap-v2-cohort">{tab === 'merchant' ? 'Hồ sơ theo lần nộp đầu tiên; mỗi hồ sơ đếm một lần.' : tab === 'finance' ? 'Cước gốc bao gồm cả đơn đã hủy. Cần đối chiếu biên nhận trước khi thu.' : 'Tổng vận đơn bao gồm đơn đã hủy. Chờ bàn giao chỉ tính đơn chưa hủy và chưa tiếp nhận. Hồ sơ theo lần nộp đầu tiên.'} {query.from} / {query.to} · Chốt lúc {new Date(current.generatedAt).toLocaleTimeString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })} · Asia/Ho_Chi_Minh</p>}
      {['overview', 'merchant', 'finance'].includes(tab) && <div className="ap-v2-kpis">{visible.map(m => { const meta = current.metricMetadata.find(v => v.metricKey === m.key);return <button key={m.key} aria-pressed={m.key === metric} className={'ap-v2-kpi ' + (m.unit === 'VND' ? 'money' : '')} disabled={stale || !m.drilldown} onClick={() => drill(m.key)}><span className="ap-kpi-label">{labels[m.key] ?? m.key}</span><strong>{format(m)}</strong>{meta?.sampleCount !== null && meta?.sampleCount !== undefined && <small>{meta.sampleCount} hồ sơ có quyết định</small>}</button>; })}</div>}
      <div className="ap-v2-charts">{panels.map(section =>
        <ChartPanel key={section.key} section={section} stale={stale} drill={drill} visible={visible} />)}</div>
      {tab === 'risk' && <OperationalRisk merchant={context.permissions.includes('ADMIN_MERCHANT_READ')} work={canReadWork} />}{tab === 'decisions' && (canReadWork ? <MerchantWork /> : <section className="ap-panel"><h2>Decisions</h2><p>Chưa có quyền công việc trong phạm vi hiện hành.</p></section>)}
      {metric && <section className="ap-panel ap-drill"><div className="ap-v2-title"><h2 tabIndex={-1} ref={listTitle}>{labels[metric] ?? metric}</h2><button className="ap-secondary" onClick={() => change({})}>Đóng danh sách</button></div>{rowLoading && <p role="status">Đang đối chiếu snapshot…</p>}{rowError && <p role="alert">{rowError}</p>}
        {list?.applications && <div className="ap-table-scroll"><table data-records=""><thead><tr><th>Hồ sơ</th><th>Trạng thái hiện hành</th><th>Nộp lần đầu</th><th>Cập nhật</th><th>Thao tác</th></tr></thead><tbody>{list.applications.items.map(row => <tr key={row.id}><td data-label="Hồ sơ"><code>{row.id}</code></td><td data-label="Trạng thái hiện hành">{stateLabels[row.state]}</td><td data-label="Nộp lần đầu">{new Date(row.submittedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</td><td data-label="Cập nhật">{new Date(row.updatedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</td><td data-label="Thao tác"><Link to={'/admin/merchants/applications?applicationId=' + row.id}>Mở hồ sơ</Link></td></tr>)}</tbody></table>{list.applications.items.length === 0 && <p>Không có hồ sơ khớp chỉ số.</p>}</div>}
        {list?.shipments && <div className="ap-table-scroll"><table data-records=""><thead><tr><th>Mã vận đơn</th><th>Trạng thái</th><th>Kiện</th><th>Thao tác</th></tr></thead><tbody>{list.shipments.map(row => <tr key={row.id}><td data-label="Mã vận đơn">{row.code}</td><td data-label="Trạng thái">{shipmentStatusLabels[row.status]}</td><td data-label="Kiện">{row.parcelCount}</td><td data-label="Thao tác"><button className="ap-secondary" onClick={() => setSelected(row)}>Chi tiết</button></td></tr>)}</tbody></table>{list.shipments.length === 0 && <p>Không có vận đơn khớp chỉ số.</p>}</div>}
        {list && <nav aria-label="Phân trang snapshot"><button className="ap-secondary" disabled={page === 0 || rowLoading || stale} onClick={() => setParams(p => { const n = new URLSearchParams(p);n.set('page', String(page - 1));return n; })}>Trước</button><span>Trang {page + 1}</span><button className="ap-secondary" disabled={!list.hasNext || rowLoading || stale} onClick={() => setParams(p => { const n = new URLSearchParams(p);n.set('page', String(page + 1));return n; })}>Tiếp</button></nav>}{selected && list && <Detail row={selected} report={current} context={context} close={() => setSelected(null)} />}</section>}
      {['overview', 'merchant', 'finance'].includes(tab) && <details className="ap-sources"><summary>Định nghĩa, mẫu số và nguồn dữ liệu</summary><p>ARGO_ADMIN_METRICS_2 · Asia/Ho_Chi_Minh. Cước được ghi nhận khi đặt đơn, kể cả đơn đã hủy. Tổng này không phản ánh dư nợ hiện tại, tiền đã thu hoặc quyết toán COD. Phạm vi vùng vận hành chưa có nguồn chính thức.</p><p>Snapshot chỉ mở drill-through trong 15 phút; thay đổi nguồn hoặc thẩm quyền buộc làm mới. Thời điểm kiểm tra nguồn không phải thời điểm sự kiện.</p><div className="ap-table-scroll"><table className="ap-v2-metadata"><thead><tr><th>Metric</th><th>Tử số / Mẫu số</th><th>Sự kiện nguồn gần nhất</th><th>Kiểm tra nguồn</th><th>Freshness</th></tr></thead><tbody>{current.metricMetadata.map(m => <tr key={m.metricKey}><td>{labels[m.metricKey] ?? m.metricKey}</td><td>{m.numerator}{m.denominator === null ? ' · count/sum' : ' / ' + m.denominator}</td><td>{m.lastSourceEventAt ? new Date(m.lastSourceEventAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' }) : 'Chưa có sự kiện đóng góp'}</td><td>{new Date(m.sourceCheckedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</td><td>{m.freshness}</td></tr>)}</tbody></table></div></details>}
    </>}
  </section>;
}

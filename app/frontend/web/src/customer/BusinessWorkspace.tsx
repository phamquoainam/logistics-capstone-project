import { ShipmentNotificationCenter } from './ShipmentNotices';
import { OrganizationTeam } from './OrganizationTeam';
import { MerchantStatement } from './MerchantStatement';
import { showStatements } from './merchant-statement-target';
import { OrganizationSupport } from './OrganizationSupport';
import { BusinessShippingTools } from './BusinessShippingTools';
import { MerchantFacilityWorkspace } from './MerchantFacilityWorkspace';
import { OrganizationContacts } from './OrganizationContacts';
import { useEffect, useState } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { customerClient } from './client';
import type { Subject } from './client';
import { WorkspaceShell } from './WorkspaceShell';
import { businessChartTitles, businessMetrics } from './business-data';
import type { BusinessContext, BusinessReport } from './business-data';
import './business.css';
import './business-theme.css';
import { dateOffset, vietnamToday } from './business-report-navigation';
import type { OperationsReport } from './business-report-data';
import { exact, reportKg, reportMoney } from './BusinessReportWidgets';
import { chartPercent } from './chart-math';
import { intakeLabel, type OrganizationManagementPage } from './business-management-data';
import { organizationDetailLink } from './organization-management';
import { shipmentDate } from './shipment-management';
import { bookedService, serviceLabel } from './pilot-locations';
import { BusinessPreparationEditor, BusinessPreparationList } from './BusinessPreparations';
import { BusinessImportWorkspace } from './BusinessImports';
import { BusinessShipmentList, BusinessShipmentDetail } from './BusinessShipments';
import { BusinessReportingWorkspace } from './BusinessReportingWorkspace';

function message(error: unknown) {
  const code = error instanceof Error ? error.message : '';
  if (/BUSINESS_DISABLED/.test(code)) return 'Không gian doanh nghiệp chưa khả dụng.';
  if (/BUSINESS_CONTEXT_UNAVAILABLE/.test(code)) return 'Quyền truy cập doanh nghiệp không còn khả dụng. Hãy tải lại danh sách không gian làm việc.';
  return 'Chưa tải được dữ liệu doanh nghiệp. Vui lòng thử lại.';
}
const quickLabels: Record<string, string> = { CREATE: 'Tạo vận đơn', IMPORT: 'Import Excel', LABELS: 'In nhãn', MANIFEST: 'Bảng kê', PICKUP: 'Yêu cầu Pickup', ACTION_CENTER: 'Xử lý đơn' };
const roles = { OWNER: 'Chủ doanh nghiệp', MANAGER: 'Quản lý', OPERATOR: 'Nhân viên' };

function RecentShipments({ context, from, until }: { context: BusinessContext; from: string; until: string }) {
  const [data, setData] = useState<OrganizationManagementPage | null>();
  const [revision, retry] = useState(0);
  const query = new URLSearchParams({ from, until, sort: 'NEWEST' });
  useEffect(() => {
    let active = true;
    void customerClient.readOrganizationManagement(context, new URLSearchParams({ from, until, sort: 'NEWEST' }))
      .then(result => { if (active) setData(result); })
      .catch(() => { if (active) setData(null); });
    return () => { active = false; };
  }, [context, from, until, revision]);
  return <section className="mw-section mw-recent">
    <header><h2>Vận đơn gần đây</h2><Link to={'/merchant/' + context.organizationId + '/shipments?' + query}>Xem tất cả <span aria-hidden="true">↗</span></Link></header>
    {!data ? data === null ? <p role="alert">Chưa tải được vận đơn. <button className="sd-link" type="button" onClick={() => { setData(undefined); retry(v => v + 1); }}>Thử lại</button></p>
      : <p className="mw-pending" role="status">Đang tải vận đơn…</p> :
      !data.items.length ? <p>Chưa có vận đơn trong kỳ đã chọn.</p> :
      <div className="om-table-scroll"><table className="mw-list">
        <thead><tr><th>Vận đơn</th><th>Ngày tạo</th><th>Người nhận</th><th>Điểm giao</th><th>Dịch vụ</th><th>Tiếp nhận</th></tr></thead>
        <tbody>{data.items.slice(0, 5).map(item => {
          const shipment = item.record.shipment;
          return <tr key={shipment.id}>
            <td data-label="Vận đơn"><Link to={organizationDetailLink(context.organizationId, shipment.id, query)}>{shipment.code}</Link></td>
            <td data-label="Ngày tạo">{shipmentDate(shipment.createdAt)}</td>
            <td data-label="Người nhận">{shipment.input.recipient.name}</td>
            <td data-label="Điểm giao">{shipment.input.recipient.address.administrativeArea}</td>
            <td data-label="Dịch vụ">{serviceLabel(bookedService(shipment.quote.tariffVersion))}</td>
            <td data-label="Tiếp nhận"><span className="om-status" data-state={item.handling?.state}>{intakeLabel(item)}</span></td>
          </tr>;
        })}</tbody>
      </table></div>}
  </section>;
}

function Volume({ context, report }: { context: BusinessContext; report: BusinessReport }) {
  const { from, to, interval } = report.period, until = dateOffset(to, 1);
  const [data, setData] = useState<OperationsReport | null>();
  const navigate = useNavigate(), base = '/merchant/' + context.organizationId;
  const period = new URLSearchParams({ from, until, interval });
  const shipments = (start = from, end = until) => base + '/shipments?' + new URLSearchParams({ from: start, until: end });
  useEffect(() => {
    let live = true;
    void customerClient.readBusinessOperations(context, new URLSearchParams({ from, until, interval }))
      .then(value => { if (live) setData(value.period.from === from && value.period.until === until && value.period.interval === interval ? value : null); })
      .catch(() => { if (live) setData(null); });
    return () => { live = false; };
  }, [context, from, until, interval]);
  if (data === undefined) return <p className="bw-loading" role="status">Đang tải sản lượng gửi hàng…</p>;
  if (!data) return <p className="bw-panel bw-error" role="alert">Chưa đọc được báo cáo vận hành. Kiểm tra quyền và khoảng thời gian rồi chọn Làm mới.</p>;
  const { summary, trend } = data, canOpen = context.permissions.includes('shipment.draft.read');
  const fees = data.financialState === 'AVAILABLE' && context.permissions.includes('dashboard.finance.read') && context.permissions.includes('shipment.finance.read');
  const maximum = trend.reduce((max, row) => BigInt(row.shipments) > max ? BigInt(row.shipments) : max, 0n);
  const format = (date: string) => date.slice(5).split('-').reverse().join('/');
  return <>
    <div className="bw-kpi-grid">
      <article className="bw-kpi"><span>Vận đơn</span><strong>{exact(summary.shipments)}</strong></article>
      <article className="bw-kpi"><span>Kiện hàng</span><strong>{exact(summary.parcels)}</strong></article>
      <article className="bw-kpi"><span>Trọng lượng thực</span><strong>{reportKg(summary.actualGrams)}</strong></article>
      <article className="bw-kpi"><span>Chưa phân công</span><strong>{exact(summary.unassigned)}</strong></article>
    </div>
    <div className="bw-chart-grid">
      <section className="mw-section mw-volume">
        <header><h2>Đơn tạo theo {interval === 'DAY' ? 'ngày' : interval === 'WEEK' ? 'tuần' : 'tháng'}</h2>
          <Link aria-label="Mở báo cáo" to={base + '/reports?' + period}>{format(from)} – {format(to)} <span aria-hidden="true">↗</span></Link>
        </header>
        {summary.shipments === '0' ? <p className="mr-empty">Chưa có vận đơn trong khoảng thời gian này.</p> :
          <div className="mw-volumes" role="group" aria-label="Số vận đơn đã tạo theo kỳ">
            {trend.map(row => <button type="button" key={row.from}
              aria-label={row.from + ' – ' + dateOffset(row.until, -1) + ' · ' + exact(row.shipments) + ' vận đơn'}
              onClick={() => navigate(canOpen ? shipments(row.from, row.until) : base + '/reports?' + new URLSearchParams({ from: row.from, until: row.until, interval }))}>
              <span>{exact(row.shipments)}</span><i style={{ height: chartPercent(row.shipments, maximum) * 1.6 + 'px' }} />
              <small>{format(row.from)}</small>
            </button>)}
          </div>}
      </section>
      <section className="mw-section mw-summary">
        <h2>{fees ? 'Cước vận chuyển' : 'Công việc'}</h2>
        {fees && <><p>Cước đã xác nhận</p><strong>{reportMoney(summary.confirmedFeesVnd)}</strong></>}
        {canOpen && <><Link to={shipments() + '&assignee=NONE'}>Vận đơn chưa phân công</Link>
          <Link to={base + '/shipments?category=ACTION'}>Đơn cần xử lý</Link></>}
        <Link to={base + '/reports?' + period + '&panel=dimensions'}>Báo cáo theo kho và tuyến</Link>
        {context.permissions.includes('shipment.finance.read') && <Link to={base + '/finance?' + period}>Bảng kê cước</Link>}
      </section>
    </div>
  </>;
}
function Overview({ context }: { context: BusinessContext }) {
  const [range, setRange] = useState('30'), [interval, setInterval] = useState('DAY');
  const [custom, setCustom] = useState({ from: '', to: '' }), [appliedCustom, setAppliedCustom] = useState({ from: '', to: '' });
  const [revision, setRevision] = useState(0), [result, setResult] = useState<{ key: string; report?: BusinessReport; error?: string }>();
  const today = vietnamToday();
  const from = range === 'custom' ? appliedCustom.from : dateOffset(today, 1 - Number(range));
  const to = range === 'custom' ? appliedCustom.to : today;
  const query = new URLSearchParams({ from, to, interval }), key = context.organizationId + ':' + context.authorityVersion + ':' + query + ':' + revision;
  useEffect(() => {
    let active = true;
    void customerClient.businessDashboard(context, new URLSearchParams({ from, to, interval })).then(report => { if (active) setResult({ key, report }); }).catch(error => { if (active) setResult({ key, error: message(error) }); });
    return () => { active = false; };
  }, [context, from, to, interval, key]);
  const current = result?.key === key ? result : undefined, report = current?.report;
  const finance = context.permissions.includes('dashboard.finance.read');
  const operations = context.permissions.includes('shipment.reports.read');
  const base = '/merchant/' + context.organizationId;
  const draft = context.permissions.includes('shipment.draft.write'), imports = context.permissions.includes('shipment.import');
  const unavailable = report?.metrics.filter(m => !operations || !['BOOKED_SHIPMENTS', 'PARCELS', 'ACTUAL_WEIGHT_GRAMS'].includes(m.id));
  return <section className="bw-dashboard">
    <div className="bw-heading">
      <h1 tabIndex={-1}>Tổng quan doanh nghiệp</h1>
      <div className="se-heading-actions">
        <button type="button" className="pw-secondary" onClick={() => setRevision(v => v + 1)}>Làm mới</button>
        {report && imports && <Link className={draft ? 'pw-secondary' : 'pw-primary'} to={base + '/imports'}>Nhập CSV/Excel</Link>}
        {report && draft && <Link className="pw-primary" to={base + '/create'}>Tạo vận đơn <span aria-hidden="true">＋</span></Link>}
      </div>
    </div>
    <div className="bw-toolbar"><div className="bw-range" aria-label="Khoảng thời gian báo cáo">{[['1', 'Hôm nay'], ['7', '7 ngày'], ['30', '30 ngày'], ['90', '90 ngày']].map(([value, label]) => <button type="button" key={value} aria-pressed={range === value} onClick={() => setRange(value)}>{label}</button>)}<button type="button" aria-pressed={range === 'custom'} onClick={() => { setCustom({ from, to }); setAppliedCustom({ from, to }); setRange('custom'); }}>Tùy chọn</button></div><label>Thống kê theo<select value={interval} onChange={event => setInterval(event.target.value)}><option value="DAY">Ngày</option><option value="WEEK">Tuần</option><option value="MONTH">Tháng</option></select></label><span className="bw-period">{from.split('-').reverse().join('/')} – {to.split('-').reverse().join('/')}<small>Giờ Việt Nam</small></span></div>
    {range === 'custom' && <form className="bw-custom-range" onSubmit={event => { event.preventDefault(); setAppliedCustom(custom); }}><label>Từ ngày<input type="date" required min="2000-01-01" max={custom.to || today} value={custom.from} onChange={event => setCustom({ ...custom, from: event.target.value })} /></label><label>Đến ngày<input type="date" required min={custom.from} max={today} value={custom.to} onChange={event => setCustom({ ...custom, to: event.target.value })} /></label><button className="pw-secondary">Áp dụng</button><small>Tối đa 366 ngày.</small></form>}
    {!current ? <div className="pw-panel bw-loading" role="status">Đang kiểm tra quyền và tải tổng quan…</div> : current.error ? <div className="pw-panel bw-error" role="alert"><h2>Không thể hiển thị tổng quan</h2><p>{current.error}</p><button className="pw-secondary" type="button" onClick={() => window.location.reload()}>Tải lại không gian làm việc</button></div> : report && <>
      {operations ? <Volume key={key} context={context} report={report} /> : <>
        <p className="bw-source-note">Chưa có nguồn số liệu tổng quan trong phạm vi hiện tại.</p>
        <div className="bw-kpi-grid">{(['BOOKED_SHIPMENTS', 'AWAITING_HANDOVER', 'ACCEPTED_SHIPMENTS', finance ? 'OUTSTANDING_FEES' : 'PARCELS'] as const).map(id =>
          <article className="bw-kpi" key={id}><span>{businessMetrics[id][0]}</span><strong aria-label="Chưa có số liệu">—</strong></article>)}</div>
      </>}
      {context.permissions.includes('shipment.draft.read') && <RecentShipments key={key} context={context} from={from} until={dateOffset(to, 1)} />}
      <div className="mw-split mw-organization">
      <section className="mw-section"><header><h2>{context.displayName}</h2><span>{roles[context.role]}</span></header>
      <div className="bw-secondary-grid">
        {report.charts.filter(c => !operations || !['VOLUME_TREND', 'SERVICE_BREAKDOWN', 'ROUTE_BREAKDOWN', 'FACILITY_BREAKDOWN', 'CHANNEL_BREAKDOWN'].includes(c.id)).map(chart =>
          <div key={chart.id}><h2>{businessChartTitles[chart.id]}</h2><span>Chưa có nguồn</span></div>)}
      </div>
      <details className="bw-panel bw-metric-details"><summary>Phạm vi chỉ số & dịch vụ</summary>
        <div className="bw-metric-catalog">{unavailable?.map(m => <div key={m.id}><span>{businessMetrics[m.id][0]}</span><span>Chưa có nguồn</span></div>)}</div>
      </details>
      </section>
      <aside className="mw-section mw-scope">
        <h2>Quyền của bạn</h2>
        <dl>
          <div><dt>Vận đơn</dt><dd>{draft ? 'Tạo bản nháp' : context.permissions.includes('shipment.draft.read') ? 'Xem' : 'Không có quyền'}</dd></div>
          <div><dt>Nhập Excel</dt><dd>{imports ? 'Được phép' : 'Không có quyền'}</dd></div>
          <div><dt>Tổng quan tài chính</dt><dd>{finance ? 'Xem' : 'Không có quyền'}</dd></div>
        </dl>
        <Link to={base + '/team'}>Xem quyền theo phạm vi</Link>
      </aside>
      </div>
      {context.permissions.includes('shipment.draft.read') ?
        <nav className="bw-panel bw-links" aria-label="Thao tác nhanh">
          <Link to={base + '/preparations'}>Đơn nháp doanh nghiệp</Link>
          {!operations && <Link to={base + '/shipments?category=ACTION'}>Đơn cần xử lý</Link>}
          <Link to={base + '/lookup'}>Tra cứu & Báo giá</Link>
          <Link to={base + '/labels'}>In nhãn & Tiện ích</Link>
        </nav> :
        <section className="bw-panel bw-quick"><header><h2>Thao tác nhanh</h2><span>Chưa khả dụng tại tổng quan</span></header>
          <div>{report.quickActions.filter(a => !(draft && a.id === 'CREATE' || imports && a.id === 'IMPORT')).map(action => <button type="button" disabled key={action.id}>{quickLabels[action.id]}</button>)}</div>
        </section>}
    </>}
  </section>;
}
export function BusinessWorkspace({ subject }: { subject: Subject }) {
  const location = useLocation(), [retry, setRetry] = useState(0), [state, setState] = useState<{ contexts?: BusinessContext[]; error?: string }>();
  useEffect(() => { let active = true; void customerClient.businessContexts().then(contexts => { if (active) setState({ contexts }); }).catch(error => { if (active) setState({ error: message(error) }); }); return () => { active = false; }; }, [subject.accountId, subject.securityVersion, retry]);
  const match = /^\/merchant\/([a-f0-9-]+)\/(overview|create|preparations|imports|shipments|reports|finance|statements|contacts|facilities|lookup|labels|support|team|notifications)(?:\/([a-f0-9-]+))?\/?$/.exec(location.pathname);
  const selected = match && state?.contexts?.find(c => c.organizationId === match[1]);
  const context = selected || undefined;
  const statementAllowed = context && showStatements(context) && !match?.[3] && !location.search;
  if (state?.contexts?.length && ['/merchant', '/merchant/'].includes(location.pathname)) return <Navigate replace to={'/merchant/' + state.contexts[0].organizationId + '/overview'} />;
  return <div className="customer-portal cp-workspace-portal cp-business-portal"><WorkspaceShell subject={subject} business={context || undefined} noticeContextReady={!!context}>
    {context && match?.[2] === 'statements'
      ? statementAllowed
        ? <MerchantStatement key={[context.organizationId, context.membershipId, context.authorityVersion].join(':')} context={context} />
        : <section className="pw-panel bw-access-state">
            <h1>Bản kê COD không khả dụng</h1>
            <p role="alert">Kiểm tra quyền xem bản kê toàn doanh nghiệp hoặc quay lại trang tổng quan.</p>
            <Link className="pw-primary" to={'/merchant/' + context.organizationId + '/overview'}>Về tổng quan</Link>
          </section>
      : context ? match?.[2] === 'notifications' ? <ShipmentNotificationCenter subject={subject} context={context} /> : match?.[2] === 'team' ? <OrganizationTeam key={context.organizationId + ':' + context.authorityVersion} context={context} subject={subject} /> : match?.[2] === 'support' ? <OrganizationSupport key={context.organizationId + ':' + context.authorityVersion} context={context} /> : ['lookup', 'labels'].includes(match?.[2] ?? '') ? <BusinessShippingTools key={context.organizationId + ':' + context.authorityVersion + ':' + match?.[2]} context={context} labels={match?.[2] === 'labels'} /> : match?.[2] === 'facilities' ? <MerchantFacilityWorkspace key={context.organizationId + ':' + context.authorityVersion} context={context} id={match[3]} /> : match?.[2] === 'contacts' ? <OrganizationContacts key={context.organizationId + ':' + context.authorityVersion} context={context} /> : ['reports', 'finance'].includes(match?.[2] ?? '') ? <BusinessReportingWorkspace key={context.organizationId + ':' + context.authorityVersion + ':' + match?.[2]} context={context} finance={match?.[2] === 'finance'} /> : match?.[2] === 'shipments' ? match[3] ? <BusinessShipmentDetail key={context.organizationId + ':' + context.authorityVersion + ':' + match[3]} context={context} id={match[3]} /> : <BusinessShipmentList key={context.organizationId + ':' + context.authorityVersion} context={context} /> : match?.[2] === 'imports' ? <BusinessImportWorkspace key={context.organizationId + ':' + context.authorityVersion} context={context} /> : match?.[2] === 'overview' ? <Overview key={context.organizationId + ':' + context.authorityVersion} context={context} /> : match?.[2] === 'preparations' ? <BusinessPreparationList key={context.organizationId + ':' + context.authorityVersion} context={context} /> : <BusinessPreparationEditor key={context.organizationId + ':' + context.authorityVersion + ':' + location.search} context={context} /> : <section className="pw-panel bw-access-state"><span className="pw-eyebrow">ARGOPOST BUSINESS</span><h1 tabIndex={-1}>{!state ? 'Đang kiểm tra không gian làm việc…' : state.error ? 'Chưa tải được không gian làm việc' : match ? 'Không gian làm việc không khả dụng' : 'Chưa có quyền truy cập doanh nghiệp'}</h1><p role={state?.error ? 'alert' : 'status'}>{state?.error ?? (!state ? 'Đang kiểm tra doanh nghiệp và quyền thành viên.' : 'Bạn cần tư cách thành viên hợp lệ tại doanh nghiệp đang hoạt động. Bạn vẫn có thể sử dụng tài khoản cá nhân.')}</p><div><button type="button" className="pw-secondary" onClick={() => { setState(undefined); setRetry(v => v + 1); }}>Kiểm tra lại</button><Link className="pw-primary" to="/personal">Về Personal</Link></div></section>}
  </WorkspaceShell></div>;
}

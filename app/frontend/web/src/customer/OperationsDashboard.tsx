import { useEffect, useMemo, useState } from 'react';
import { createPortal } from 'react-dom';
import type { OpenPickup } from './pickup-dispatch';
import { Link, useSearchParams } from 'react-router-dom';
import { operationsClient as client } from './operations-client';
import { hasOperationsAccess, initialSite, type OperationsSite } from './operations-access';
import { CustomerApiError } from './client';
import type { AssignmentPage } from './delivery-assignments';
import type { InventoryPage } from './station-inventory';
import OperationsShipmentRegister from './OperationsShipmentRegister';
import { canReadRegister, taskStates, validRegisterFilter, type CourierLoad, type DashboardMetrics, type DashboardSnapshot, type ShipmentFilter } from './operations-overview';

const number = new Intl.NumberFormat('vi-VN').format;
const timestamp = new Intl.DateTimeFormat('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'short' }).format;
const url = (screen: string, code: string) => '/ops/' + screen + '?site=' + encodeURIComponent(code)
  + (screen === 'linehaul-incidents' ? '&view=queue' : '');
const errorText = (error: unknown) => error instanceof CustomerApiError && [401, 403, 404].includes(error.status)
  ? 'Kiểm tra lại quyền tại điểm' : 'Chưa tải được dữ liệu';

type Measure = { count: number; pickups?: OpenPickup[]; partial?: boolean; urgent?: number; assignments?: AssignmentPage; names?: Map<string, string> };
type Reading = Measure | string;
type Metric = 'inventory' | 'pickup' | 'eligible' | 'assignments' | 'incidents' | 'handbacks';
type Values = Partial<Record<Metric, Reading>>;
type Snapshot = Record<string, DashboardSnapshot | string>;
type Task = { site: OperationsSite; metric: Metric; text: string; priority: 1 | 2 | 3; to: string };
const metrics: Record<Metric, [string, string, string]> = {
  inventory: ['Kiện đang giữ', 'shipments', 'Vận đơn'],
  pickup: ['Yêu cầu chờ lấy', 'pickup-requests', 'Chờ lấy'],
  eligible: ['Kiện chờ phân công', 'delivery-eligibility', 'Kiện đủ điều kiện'],
  assignments: ['Kiện đã phân công', 'delivery-assignments', 'Tải giao'],
  incidents: ['Sự cố đang mở', 'linehaul-incidents', 'Sự cố'],
  handbacks: ['Lô chờ nhận lại', 'handbacks', 'Lô chờ nhận lại'],
};
const keys = Object.keys(metrics) as Metric[];

function assignmentCount(assignments: AssignmentPage, names?: Map<string, string>): Measure {
  return { assignments, names, partial: !!assignments.nextAfter,
    count: assignments.items.reduce((sum, item) => sum + (item.state === 'ASSIGNED' ? item.parcelCount : 0), 0) };
}

function sources(site: OperationsSite) {
  const { code } = site;
  const reads: Partial<Record<Metric, () => Promise<Measure>>> = {};
  if (hasOperationsAccess(site, 'inventory')) reads.inventory = async () => ({
    count: (await client.listInventory(code, undefined, undefined, 1)).total,
  });
  if (hasOperationsAccess(site, 'linehaul-incidents')) reads.incidents = async () => {
    const page = await client.listIncidentCases(code, undefined, 50);
    const active = page.items.filter(row => row.case.state !== 'RESOLVED');
    return { count: active.length, partial: !!page.nextAfter,
      urgent: active.filter(row => row.ackOverdue || row.resolutionOverdue).length };
  };
  if (import.meta.env.VITE_PICKUP_DISPATCH === '1' && hasOperationsAccess(site, 'pickup-requests')) reads.pickup = async () => {
    const page = await client.pickupDispatch.list({ station: site, limit: 25 });
    const now = Date.now();
    return { count: page.items.length, pickups: page.items, partial: !!page.next,
      urgent: page.items.filter(row => Date.parse(row.start) <= now && now < Date.parse(row.end)).length };
  };
  if (site.type === 'STATION' && hasOperationsAccess(site, 'delivery-eligibility')) reads.eligible = async () => {
    const page = await client.listEligibility(code, undefined, undefined, 50);
    return { count: page.items.filter(item => item.status === 'ELIGIBLE').length, partial: !!page.nextAfter };
  };
  if (import.meta.env.VITE_STATION_HANDBACK_ENABLED === 'true' && client.getSnapshot().subject?.environment === 'TEST'
    && hasOperationsAccess(site, 'handbacks')) reads.handbacks = async () => {
    const page = await client.listHandbacks(code);
    return { count: page.items.length, partial: !!page.next };
  };
  if (hasOperationsAccess(site, 'delivery-assignments')) reads.assignments = async () =>
    assignmentCount(await client.listDeliveryAssignments(code, undefined, 50));
  return reads;
}

function SiteRow({ site, values, columns, update }: {
  site: OperationsSite; values: Values; columns: Metric[]; update: (key: Metric, value: Reading) => void;
}) {
  const [open, setOpen] = useState(false);
  const { code } = site;
  const reads = sources(site);
  const assignments = typeof values.assignments === 'object' ? values.assignments : undefined;
  return <>
    <tr>
      <th data-label="Điểm" scope="row">{site.name}<small>{code} · {site.type === 'HUB' ? 'Hub' : 'Trạm'}</small></th>
      {columns.map(key => {
        const value = values[key];
        const [, screen, label] = metrics[key];
        return <td key={key} data-label={metrics[key][0]}>{!reads[key] ? <span aria-label="Ngoài phạm vi">—</span>
          : typeof value === 'string' ? <span className="ops-note">{value}</span>
          : !value ? <span aria-label="Đang tải">…</span>
          : key === 'assignments' && value.assignments ? <button type="button" className="ops-disclose" aria-expanded={open}
            aria-label={'Tải giao tại ' + code} onClick={() => setOpen(!open)}>
            {number(value.count)}{value.partial && '+'}<span aria-hidden="true">{open ? '−' : '⌄'}</span>
          </button> : <Link to={url(screen, code)} aria-label={label + ' tại ' + code + (value.partial ? ', ít nhất ' : ', ') + value.count}>
            {number(value.count)}{value.partial && '+'}</Link>}</td>;
      })}
      <td data-label="Quyền hết hạn"><time dateTime={new Date(site.until).toISOString()}>{timestamp(site.until)}</time></td>
    </tr>
    {open && assignments?.assignments && <tr><td colSpan={columns.length + 2} className="ops-workload">
      <Workload page={assignments.assignments} code={code} setPage={page =>
        update('assignments', typeof page === 'string' ? page : assignmentCount(page, assignments.names))} />
    </td></tr>}
  </>;
}

function Workload({ page, code, setPage }: { page: AssignmentPage; code: string; setPage: (page: AssignmentPage | string) => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const groups = new Map<string, number>();
  for (const item of page.items) if (item.state === 'ASSIGNED') {
    groups.set(item.courierId, (groups.get(item.courierId) ?? 0) + item.parcelCount);
  }
  async function more() {
    if (busy || !page.nextAfter) return;
    setBusy(true);
    try {
      const next = await client.listDeliveryAssignments(code, page.nextAfter, 50);
      setPage({ items: [...page.items, ...next.items], nextAfter: next.nextAfter });
    } catch (e) {
      if (e instanceof CustomerApiError && [401, 403, 404].includes(e.status)) setPage(errorText(e));
      else setError(errorText(e));
    }
    finally { setBusy(false); }
  }
  return error ? <p role="alert">{error}. Làm mới tổng quan để kiểm tra lại.</p> : <>
    <h2>Kiện theo nhân viên giao hàng · {code}</h2>
    <p>Trong {number(page.items.length)} phân công đã tải, chỉ tính phân công còn hiệu lực. Số kiện không xác nhận đã bàn giao hoặc giao thành công.</p>
    {groups.size ? <ul>{[...groups].sort((a, b) => b[1] - a[1]).map(([courier, count]) =>
      <li key={courier}><code>{courier}</code><meter aria-label="Số kiện được phân công" max={Math.max(...groups.values())} value={count} />{number(count)} kiện</li>)}</ul>
      : <p>Chưa có phân công còn hiệu lực trong dữ liệu đã tải.</p>}
    {page.nextAfter && <button className="ap-secondary" disabled={busy} onClick={() => void more()}>{busy ? 'Đang tải…' : 'Tải thêm phân công'}</button>}
    <Link to={url('delivery-assignments', code)}>Mở phân công giao hàng</Link>
  </>;
}

function TaskIcon({ kind }: { kind: Metric | 'error' }) {
  return <svg className="ops-task-icon" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinejoin="round" strokeLinecap="round">
    {kind === 'pickup' ? <><circle cx="12" cy="12" r="9" /><path d="M12 7v5l3 2" /></>
      : kind === 'incidents' || kind === 'error' ? <path d="M12 3 2 20h20L12 3Zm0 6v5m0 3h.01" />
      : <path d="M3 7l9-4 9 4v10l-9 4-9-4zM3 7l9 4 9-4M12 11v10M8 5l8 4" />}
  </svg>;
}

function queueUrl(sites: OperationsSite[], metric: Metric) {
  const eligible = sites.filter(site => sources(site)[metric]);
  const screen = metrics[metric][1];
  return eligible.length === 1 ? url(screen, eligible[0].code) : '/ops/' + screen;
}

function scopedValues(reads: ReturnType<typeof sources>, local: Values, metrics?: DashboardMetrics | string): Values {
  const result: Values = {};
  if (metrics === undefined) return result;
  for (const key of keys) {
    if (!reads[key]) continue;
    const detail = local[key];
    const count = typeof metrics === 'object' ? metrics[key] : null;
    if (typeof metrics === 'string') result[key] = metrics;
    else if (count === undefined) result[key] = 'Ngoài phạm vi';
    else if (count === null) result[key] = 'Chưa tải được dữ liệu';
    else if (typeof detail === 'string') result[key] = detail;
    else result[key] = { ...detail, count, partial: false };
  }
  return result;
}

function CourierTable({ site, rows, names }: { site: OperationsSite; rows: CourierLoad[]; names?: Map<string, string> }) {
  const labels = { assigned: 'Phân công', held: 'Thực giữ', remaining: 'Còn lại', completed: 'Đã giao', failed: 'Thất bại' };
  const columns = Object.keys(labels) as (keyof typeof labels)[];
  return <section className="ops-block ops-queue ops-couriers" aria-label={'Nhân viên giao tại ' + site.code}>
    <header><h2>Nhân viên giao tại {site.name} · {site.code}</h2>
      <Link to={url('delivery-assignments', site.code)}>Xem phân công</Link></header>
    <p>Số kiện theo từng nhân viên. Phân công có thể bao gồm kiện đã giao. Chỉ cột Thực giữ phản ánh người đang giữ kiện.</p>
    {!rows.length ? <p>Chưa có nhiệm vụ giao tại điểm này.</p> : <div className="ops-table" role="region" aria-label="Tiến độ giao theo kiện" tabIndex={0}>
      <table data-records=""><thead><tr><th scope="col">Nhân viên và nhiệm vụ</th>
        {columns.map(k => <th scope="col" key={k}>{labels[k]}</th>)}</tr></thead><tbody>
        {rows.map(row => <tr key={row.courierId}>
          <th scope="row" data-label="Nhân viên và nhiệm vụ">
            {names?.get(row.courierId)}<code>{row.courierId}</code>
            <details><summary>{number(row.tasks.length)} nhiệm vụ</summary>
              <ul>{row.tasks.map(task => <li key={task.id}>
                <Link to={url('delivery-assignments', site.code)} state={{ siteId: site.id, targetId: task.id }}>
                  {taskStates[task.status]} · {number(task.parcelCount)} kiện</Link>
                <code>{task.id}</code><time dateTime={task.occurredAt}>{timestamp(Date.parse(task.occurredAt))}</time>
              </li>)}</ul>
            </details>
          </th>
          {columns.map(k => <td key={k} data-label={labels[k]}>{row[k] === null ? 'Chưa rõ' : number(row[k])}</td>)}
        </tr>)}
      </tbody></table>
    </div>}
  </section>;
}

function SiteActivity({ site, snapshot }: { site: OperationsSite; snapshot: DashboardSnapshot }) {
  const { metrics, asOf } = snapshot;
  const rows: [string, number | null, string][] = [];
  function add(key: keyof DashboardMetrics, label: string, to: string) {
    const value = metrics[key];
    if (value !== undefined) rows.push([label, value, to]);
  }
  const shipments = (key: keyof DashboardMetrics, label: string, status: ShipmentFilter) => {
    if (canReadRegister(site)) add(key, label, url('shipments', site.code) + '&status=' + status);
  };
  shipments('booked', 'Đơn mới', 'BOOKED');
  if (sources(site).pickup) add('pickingUp', 'Yêu cầu đang lấy', url('pickup-requests', site.code));
  if (hasOperationsAccess(site, 'sorting')) add('sorting', 'Kiện chờ phân loại', url('sorting', site.code));
  if (hasOperationsAccess(site, 'manifests')) add('manifests', 'Bảng kê', url('manifests', site.code));
  if (hasOperationsAccess(site, 'transfers')) add('awaitingDeparture', 'Chuyến chờ đi', url('transfers', site.code));
  shipments('inTransit', 'Đơn đang vận chuyển', 'IN_TRANSIT');
  if (hasOperationsAccess(site, 'receiving')) add('awaitingReceipt', 'Chuyến chờ nhận', url('receiving', site.code));
  shipments('outForDelivery', 'Đơn đang giao', 'OUT_FOR_DELIVERY');
  shipments('delivered', 'Đơn đã giao', 'DELIVERED');
  if (hasOperationsAccess(site, 'delivery-assignments')) {
    shipments('failed', 'Đơn giao thất bại', 'DELIVERY_FAILED');
    shipments('reattempt', 'Đơn giao lại', 'REATTEMPT');
  }
  shipments('returning', 'Đơn đang hoàn', 'RETURNING');
  shipments('returned', 'Đơn đã hoàn', 'RETURNED');
  shipments('cancelled', 'Đơn đã hủy', 'CANCELLED');
  shipments('partial', 'Đơn có kiện khác trạng thái', 'PARTIAL');
  if (!rows.length) return null;
  return <section className="ops-block ops-activity" aria-label={'Tiến độ tại ' + site.code}>
    <header><h2>Tiến độ tại {site.name} · {site.code}</h2>
      {asOf && <time dateTime={asOf}>{timestamp(Date.parse(asOf))} · UTC+7</time>}</header>
    <dl>{rows.map(([label, value, to]) => <div key={label}>
      <dt><Link to={to}>{label}</Link></dt>
      <dd>{value === null ? <span aria-label="Thiếu dữ liệu">—</span> : number(value)}</dd>
    </div>)}</dl>
    <p>Mỗi vận đơn được tính một lần trong từng trạng thái khớp. Đơn nhiều kiện có thể xuất hiện ở nhiều trạng thái hoặc nhiều điểm.</p>
  </section>;
}

function exceptionTasks(site: OperationsSite, counts: DashboardMetrics, values: Values): Task[] {
  const tasks: Task[] = [];
  function add(metric: Metric, amount: number | null | undefined, text: string, priority: Task['priority'], to: string) {
    if (amount) tasks.push({ site, metric, text: number(amount) + ' ' + text, priority, to });
  }
  if (typeof values.pickup === 'object') {
    add('pickup', counts.pickupOverdue, 'yêu cầu quá giờ lấy', 1, url('pickup-requests', site.code));
    add('pickup', counts.pickupDue, 'yêu cầu đã đến giờ lấy', 2, url('pickup-requests', site.code));
  }
  if (typeof values.incidents === 'object') add('incidents', counts.incidentOverdue, 'sự cố quá hạn', 1, url('linehaul-incidents', site.code));
  if (canReadRegister(site) && typeof values.inventory === 'object') {
    const shipments = url('shipments', site.code) + '&status=';
    if (site.permissions?.includes('DELIVERY_ELIGIBILITY_READ')) add('inventory', counts.hold, 'vận đơn tạm giữ', 1, shipments + 'HOLD');
    if (typeof values.assignments === 'object') {
      add('assignments', counts.failed, 'vận đơn giao thất bại', 1, shipments + 'DELIVERY_FAILED');
      add('assignments', counts.reattempt, 'vận đơn giao lại', 2, shipments + 'REATTEMPT');
    }
  }
  if (client.physicalReturnsEnabled && hasOperationsAccess(site, 'returns') && site.permissions?.includes('STATION_HANDBACK_READ')) {
    add('handbacks', counts.returns, 'lô chờ hoàn', 2, url('returns', site.code));
  }
  return tasks;
}

function Summary({ sites, visible, paged, snapshot }: {
  sites: OperationsSite[]; visible: OperationsSite[]; paged: boolean; snapshot?: Snapshot;
}) {
  const [data, setData] = useState<Record<string, Values>>({});
  const [updated, setUpdated] = useState<number>();
  const aggregate = snapshot !== undefined;
  const rows = useMemo(() => sites.map(site => ({ site, reads: sources(site) })), [sites]);
  const displayed = useMemo(() => rows.filter(row => visible.includes(row.site)), [rows, visible]);
  function update(id: string, key: Metric, value: Reading) {
    setData(current => ({ ...current, [id]: { ...current[id], [key]: value } }));
    setUpdated(Date.now());
  }

  useEffect(() => {
    let live = true;
    for (const { site, reads } of displayed) void Promise.resolve().then(async () => {
      for (const key of Object.keys(reads) as Metric[]) {
        // Detail previews are bounded to the visible points. Totals come from the site aggregate.
        if (aggregate && key !== 'pickup' && key !== 'assignments') continue;
        if (!live || site.until <= Date.now()) return;
        try {
          const result = await reads[key]!();
          if (!live || site.until <= Date.now()) return;
          update(site.id, key, result);
          if (key === 'assignments' && result.count && client.canAct(site.code, 'DELIVERY_ASSIGNMENT_WRITE')) {
            const candidates = await client.deliveryAssignmentCandidates(site.code, undefined, 50).catch(error => {
              if (error instanceof CustomerApiError && [401, 403, 404].includes(error.status)) throw error;
              return undefined;
            });
            if (!candidates) continue;
            const names = new Map(candidates.items.map(c => [c.id, c.displayName]));
            if (live && site.until > Date.now()) setData(current => {
              const entry = current[site.id];
              if (typeof entry.assignments !== 'object') return current;
              return { ...current, [site.id]: { ...entry, assignments: { ...entry.assignments, names } } };
            });
          }
        } catch (error) { if (live) update(site.id, key, errorText(error)); }
      }
    });
    return () => { live = false; };
  }, [displayed, aggregate]);

  const columns = keys.filter(key => rows.some(row => row.reads[key]));
  const measures: Record<string, Values> = {};
  const incomplete = new Set<Metric>();
  const totals = new Map<Metric, number>();
  const tasks: Task[] = [];
  const loads = new Map<string, { site: OperationsSite; courier: string; name?: string; count: number; jobs: number }>();
  const couriers = new Set<string>();
  const failed = new Set<string>();
  let loading = false;
  let previewOnly = visible.length < sites.length;
  for (const { site, reads } of rows) {
    const source = snapshot?.[site.id];
    const counts = typeof source === 'object' ? source.metrics : source;
    const local = data[site.id] ?? {};
    measures[site.id] = snapshot ? scopedValues(reads, local, counts) : local;
    if (typeof counts === 'object') {
      tasks.push(...exceptionTasks(site, counts, measures[site.id]));
      if (Object.values(counts).includes(null)) failed.add(site.code);
    }
  }
  for (const { site, reads } of rows) for (const key of columns) {
    if (!reads[key]) continue;
    const value = measures[site.id][key];
    if (!value || typeof value === 'string' || value.partial) incomplete.add(key);
    if (typeof value === 'string') { failed.add(site.code); continue; }
    if (!value) { loading = true; continue; }
    if (!value.partial) totals.set(key, (totals.get(key) ?? 0) + value.count);
    if (key === 'assignments' && (value.assignments?.nextAfter || value.count && !value.assignments)) previewOnly = true;
    for (const job of value.assignments?.items ?? []) {
      if (job.state !== 'ASSIGNED') continue;
      couriers.add(job.courierId);
      const id = site.id + '/' + job.courierId;
      const load = loads.get(id) ?? { site, courier: job.courierId, name: value.names?.get(job.courierId), count: 0, jobs: 0 };
      load.count += job.parcelCount;
      load.jobs++;
      loads.set(id, load);
    }
    if (!value.count || key === 'inventory' || key === 'assignments') continue;
    const source = snapshot?.[site.id];
    if (typeof source === 'object' && (key === 'incidents' && source.metrics.incidentOverdue
      || key === 'pickup' && (source.metrics.pickupDue || source.metrics.pickupOverdue))) continue;
    const quantity = number(value.count) + (value.partial ? '+' : '');
    const text = key === 'incidents' ? (!aggregate && value.urgent ? number(value.urgent) + ' sự cố quá hạn' : quantity + ' sự cố đang mở')
      : key === 'pickup' ? (!aggregate && value.urgent ? number(value.urgent) + ' yêu cầu đã đến giờ lấy' : quantity + ' yêu cầu chờ lấy')
      : key === 'eligible' ? quantity + ' kiện đủ điều kiện giao' : quantity + ' lô chờ nhận lại';
    tasks.push({ site, metric: key, text, priority: key === 'handbacks' || !aggregate && value.urgent ? 2 : 3, to: url(metrics[key][1], site.code) });
  }
  const workload = [...loads.values()].sort((a, b) => b.count - a.count);
  const stats: { title: string; value: string }[] = [];
  for (const key of columns) {
    const total = totals.get(key);
    stats.push({ title: metrics[key][0], value: !incomplete.has(key) && total !== undefined ? number(total) : loading ? '…' : '—' });
  }
  if (!previewOnly && stats.length < 4 && totals.has('assignments') && !incomplete.has('assignments')) {
    stats.push({ title: 'Nhân viên có phân công', value: number(couriers.size) });
  }
  if (stats.length && stats.length < 4) stats.push({ title: 'Điểm vận hành', value: number(sites.length) });
  const pickups = visible.flatMap(site => {
    const batch = measures[site.id]?.pickup;
    return typeof batch === 'object' && batch.pickups ? batch.pickups.map(row => ({ site, row })) : [];
  }).sort((a, b) => Date.parse(a.row.end) - Date.parse(b.row.end));
  const queue = tasks.length > 0 || columns.some(k => k !== 'inventory' && k !== 'assignments');
  return <>
    {columns.length > 0 && <dl className="ops-kpis">{stats.slice(0, 4).map(stat =>
      <div key={stat.title}><dt>{stat.title}</dt><dd>{stat.value}</dd></div>)}</dl>}
    {(columns.includes('assignments') || queue || failed.size > 0) && <div className="ops-split">
      {columns.includes('assignments') && <section className="ops-block" aria-label="Tải giao hàng">
        <header><h2>Tải giao hàng theo nhân viên</h2>
          <Link to={queueUrl(sites, 'assignments')}>Phân công giao <span aria-hidden="true">↗</span></Link></header>
        {workload.length ? <>
          <p>Số kiện được phân công{(previewOnly || incomplete.has('assignments')) && ' trong dữ liệu đã tải trên trang này'}</p>
          <ol className="ops-loads">{workload.slice(0, 6).map(row =>
            <li key={row.site.id + row.courier}>
              <div><strong title={row.courier}>{row.name || '…' + row.courier.slice(-8)}</strong>
                <small><Link to={url('delivery-assignments', row.site.code)}>{row.site.code}</Link> · {number(row.jobs)} phân công</small></div>
              <span aria-hidden="true"><i style={{ width: row.count / Math.max(1, workload[0].count) * 100 + '%' }} /></span>
              <b>{number(row.count)} kiện</b>
            </li>)}</ol>
          {workload.length > 6 && <p>Hiển thị 6 trên {number(workload.length)} dòng. Xem chi tiết theo điểm bên dưới.</p>}
        </> : <p>{!totals.has('assignments') ? loading ? 'Đang tải phân công…' : 'Chưa tải được phân công.' : 'Chưa có phân công còn hiệu lực trong dữ liệu đã tải.'}</p>}
      </section>}
      {(queue || failed.size > 0) && <section className="ops-block ops-priorities" aria-label="Việc cần ưu tiên">
        <h2>Cần xử lý</h2>
        {tasks.length ? <ul>{tasks.sort((a, b) => a.priority - b.priority).map(task => {
          const source = snapshot?.[task.site.id];
          const at = typeof source === 'object' ? source.asOf : undefined;
          return <li key={task.site.id + task.text}><Link to={task.to}>
            <TaskIcon kind={task.metric} /><span><strong data-urgent={task.priority < 3}>{task.text}</strong><small>{['Khẩn', 'Ưu tiên', 'Thường'][task.priority - 1]} · {task.site.name} · {task.site.code}</small>
              {at && <time dateTime={at}>Ghi nhận lúc {timestamp(Date.parse(at))}</time>}</span>
          </Link></li>;
        })}</ul> : queue && <p>{loading ? 'Đang kiểm tra…' : 'Chưa thấy việc chờ xử lý trong dữ liệu đã tải.'}</p>}
        {[...failed].map(code => <p key={code} className="ops-missing"><TaskIcon kind="error" />{code} · Thiếu dữ liệu tại điểm</p>)}
      </section>}
    </div>}
    {snapshot && visible.map(site => {
      const source = snapshot[site.id];
      const assignments = measures[site.id]?.assignments;
      return typeof source === 'object' && source.asOf && <div key={site.id} className="ops-site-group">
        <SiteActivity site={site} snapshot={source} />
        {typeof assignments === 'object' && source.couriers && <CourierTable site={site} rows={source.couriers} names={assignments.names} />}
        {typeof assignments === 'object' && source.couriers === null && <p className="ops-caveat">Chưa tải được tiến độ giao tại {site.code}.</p>}
      </div>;
    })}
    {pickups.length > 0 && <section className="ops-block ops-queue">
      <header><h2>Yêu cầu chờ phân công</h2>
        <Link to={queueUrl(sites, 'pickup')}>Xem tất cả <span aria-hidden="true">↗</span></Link></header>
      <div className="ops-table" role="region" aria-label="Yêu cầu chờ phân công" tabIndex={0}>
        <table data-records=""><thead><tr><th scope="col">Khu vực lấy hàng</th><th scope="col">Điểm phụ trách</th>
          <th scope="col">Số kiện</th><th scope="col">Thời gian lấy</th><th scope="col">Trạng thái</th></tr></thead>
          <tbody>{pickups.slice(0, 5).map(({ site, row }) => <tr key={site.id + row.requestId}>
            <th scope="row" data-label="Khu vực lấy hàng">{row.locality}<small>{row.administrativeArea}</small></th>
            <td data-label="Điểm phụ trách"><Link to={url('pickup-requests', site.code)}
              state={{ siteId: site.id, targetId: row.requestId }}>{site.name}</Link></td>
            <td data-label="Số kiện">{number(row.parcelCount)}</td>
            <td data-label="Thời gian lấy">{timestamp(Date.parse(row.start))} – {timestamp(Date.parse(row.end))}</td>
            <td data-label="Trạng thái"><span className="ops-state">{updated && updated >= Date.parse(row.end)
              ? 'Quá giờ lấy' : updated && updated >= Date.parse(row.start)
              ? 'Còn ' + number(Math.ceil((Date.parse(row.end) - updated) / 60000)) + ' phút' : 'Chờ phân công'}</span></td>
          </tr>)}</tbody>
        </table>
      </div>
      <p>Ưu tiên khung giờ kết thúc sớm nhất trong dữ liệu đã tải trên trang này.</p>
    </section>}
    <section className="ops-block ops-queue">
      <header><h2>Tình trạng theo điểm</h2>
        {columns.includes('inventory') && <Link to={queueUrl(sites, 'inventory')}>Xem vận đơn <span aria-hidden="true">↗</span></Link>}</header>
    <div className="ops-table ops-sites-table" role="region" aria-label="Tổng hợp theo điểm" tabIndex={0}>
      <table data-records=""><thead><tr><th scope="col">Điểm</th>
        {columns.map(key => <th scope="col" key={key}>{metrics[key][0]}</th>)}
        <th scope="col">Quyền hết hạn</th></tr></thead>
        <tbody>{visible.map(site => <SiteRow key={site.id} site={site} columns={columns} values={measures[site.id]}
          update={(key, value) => update(site.id, key, value)} />)}</tbody>
      </table></div>
    </section>
    <div className="ops-snapshot" role="status">
      <span>{paged && !snapshot ? 'Các điểm trên trang này' : 'Phạm vi đã chọn'}{loading ? ' · Đang tải…' : ''}
        {failed.size > 0 && <strong> · Thiếu dữ liệu tại {[...failed].join(', ')}</strong>}</span>
      {updated && <time dateTime={new Date(updated).toISOString()}>Cập nhật {timestamp(updated)} · UTC+7</time>}
    </div>
    {incomplete.size > 0 && !loading && <p className="ops-caveat">Chưa tổng hợp chỉ số thiếu dữ liệu.{!snapshot && ' Dấu + ở từng điểm cho biết còn trang tiếp theo.'}</p>}
  </>;
}

function Overview({ sites, filter }: { sites: OperationsSite[]; filter: string }) {
  const [page, setPage] = useState(0);
  const [snapshot, setSnapshot] = useState<Snapshot>({});
  const aggregate = client.getSnapshot().subject?.environment === 'TEST';
  const rows = useMemo(() => filter ? sites.filter(site => site.code === filter) : sites, [sites, filter]);
  const visible = useMemo(() => rows.slice(page * 6, page * 6 + 6), [rows, page]);
  useEffect(() => {
    if (!aggregate) return;
    let live = true;
    void Promise.resolve().then(async () => {
      for (const site of rows) {
        if (!live) return;
        if (!Object.keys(sources(site)).length && !hasOperationsAccess(site, 'manifests')
          && !hasOperationsAccess(site, 'transfers') && !hasOperationsAccess(site, 'receiving')) continue;
        let result: DashboardSnapshot | string;
        try { result = await client.dashboard(site); }
        catch (error) { result = errorText(error); }
        if (live && site.until > Date.now()) setSnapshot(current => ({ ...current, [site.id]: result }));
      }
    });
    return () => { live = false; };
  }, [aggregate, rows]);
  return <>
    <Summary key={page} sites={aggregate ? rows : visible} visible={visible} paged={rows.length > 6} snapshot={aggregate ? snapshot : undefined} />
    {rows.length > 6 && <nav aria-label="Phân trang điểm">
      <button disabled={!page} onClick={() => setPage(page - 1)}>Trang trước</button>
      <span>Trang {page + 1} / {Math.ceil(rows.length / 6)}</span>
      <button disabled={(page + 1) * 6 >= rows.length} onClick={() => setPage(page + 1)}>Trang sau</button>
    </nav>}
  </>;
}

function Shipments({ sites }: { sites: OperationsSite[] }) {
  const [params, setParams] = useSearchParams();
  const code = initialSite(sites, params.toString());
  const selected = sites.find(site => site.code === code);
  const register = selected && client.getSnapshot().subject?.environment === 'TEST' && canReadRegister(selected);
  const [search, setSearch] = useState('');
  const [barcode, setBarcode] = useState('');
  const [trail, setTrail] = useState<string[]>([]);
  const [id, setId] = useState('');
  const [expanded, setExpanded] = useState('');
  const [page, setPage] = useState<InventoryPage>();
  const [error, setError] = useState('');
  const after = trail.at(-1);
  useEffect(() => {
    if (!code || register) return;
    let live = true;
    void client.listInventory(code, barcode || undefined, after, 50).then(result => {
      if (live) setPage(result);
    }).catch(e => { if (live) setError(errorText(e)); });
    return () => { live = false; };
  }, [code, barcode, after, register]);
  function reset() { setExpanded(''); setPage(undefined); setError(''); setTrail([]); setId(''); }
  const picker = <div className="ops-site"><label htmlFor="shipment-site">{register || !code && client.getSnapshot().subject?.environment === 'TEST' ? 'Điểm vận hành' : 'Điểm giữ'}</label>
    <select id="shipment-site" value={code} onChange={event => {
      reset(); setSearch(''); setBarcode(''); setParams({ site: event.target.value }, { replace: true });
    }}><option value="" disabled>Chọn điểm vận hành</option>
      {sites.map(site => <option key={site.id} value={site.code}>{site.name} · {site.code}</option>)}</select></div>;
  if (selected && register) {
    const status = params.get('status') ?? '';
    const initial = validRegisterFilter(status) && (status !== 'HOLD' || selected.permissions?.includes('DELIVERY_ELIGIBILITY_READ')) ? status : '';
    return <OperationsShipmentRegister key={initial} site={selected} picker={picker} initial={initial} />;
  }
  if (!code) return <section className="ops-block ops-shipment-list"><div className="ops-filter">{picker}</div></section>;
  const groups = new Map<string, InventoryPage['items']>();
  for (const item of page?.items ?? []) {
    if (!item.shipmentId.includes(id.trim().toLowerCase())) continue;
    const current = groups.get(item.shipmentId) ?? [];
    current.push(item);
    groups.set(item.shipmentId, current);
  }
  return <>
    <section className="ops-block ops-queue ops-shipment-list">
    <form className="ops-filter" onSubmit={event => { event.preventDefault(); if (barcode !== search || after) { reset(); setBarcode(search); } }}>
      {picker}
      <label>Mã kiện tại điểm<input className="ops-scan-input" autoCapitalize="none" enterKeyHint="search" value={search} disabled={!code} placeholder="AP-P-…" autoComplete="off" spellCheck={false}
        pattern="AP-P-[a-f0-9]{32}" title="Mã AP-P- và 32 ký tự 0–9 hoặc a–f" onChange={event => setSearch(event.target.value.trim())} /></label>
      <button className="ap-primary" disabled={!code || barcode === search && !after}>Áp dụng</button>
      {code && (barcode || search || id) && <button type="button" className="ap-secondary" onClick={() => {
        if (barcode || after) reset();
        setSearch(''); setBarcode(''); setId('');
      }}>Xóa bộ lọc</button>}
      <label>Mã vận đơn trên trang<input type="search" value={id} disabled={!page} autoComplete="off"
        placeholder="Nhập một phần mã" onChange={event => { setExpanded(''); setId(event.target.value); }} /></label>
    </form>
    <p>Phạm vi hiện tại chỉ gồm các kiện đang giữ trên từng trang tồn kho. Giờ Việt Nam.</p>
    {error ? <p role="alert">{error}. Làm mới danh sách để kiểm tra lại.</p> : code && !page ? <p role="status">Đang tải kiện tại {code}…</p> : null}
    {page && <>
      <p role="status">{number(page.total)} kiện tại {code}{barcode && ' khớp mã ' + barcode}. Đang hiển thị {groups.size} vận đơn trên trang này.</p>
      {groups.size ? <div className="ops-table" role="region" aria-label="Vận đơn theo điểm giữ" tabIndex={0}>
        <table data-records=""><thead><tr><th scope="col">Mã vận đơn</th><th scope="col">Kiện trên trang</th>
          <th scope="col">Mã kiện</th><th scope="col">Nhận ban đầu</th><th scope="col">Chi tiết</th></tr></thead>
          <tbody>{[...groups].map(([shipment, items]) => <tr key={shipment}>
            <th data-label="Mã vận đơn" scope="row"><code>{shipment}</code></th><td data-label="Kiện trên trang">{items.length}</td>
            <td data-label="Mã kiện">{items.map(item => <code key={item.parcelId}>{item.barcode}</code>)}</td>
            <td data-label="Nhận ban đầu">{items.map(item => <span key={item.parcelId}>{timestamp(Date.parse(item.lastCustody.occurredAt))}</span>)}</td>
            <td data-label="Chi tiết"><button type="button" className="ap-secondary" aria-expanded={expanded === shipment}
              onClick={() => setExpanded(expanded === shipment ? '' : shipment)}>{expanded === shipment ? 'Thu gọn' : 'Xem kiện'}</button></td>
          </tr>)}</tbody>
        </table></div> : <p>Không có kiện khớp bộ lọc trên trang này.</p>}
      {groups.has(expanded) && <section className="ops-package-info">
        <div>
          <h2>Thông tin vận đơn</h2>
          <code>{expanded}</code>
          <p>Điểm đang giữ · {code}</p>
          <Link to={url('inventory', code)}>Xem tồn kho tại điểm ↗</Link>
        </div>
        <div>
          <h2>Tiếp nhận ban đầu</h2>
          <ul>{groups.get(expanded)?.map(item => <li key={item.parcelId}>
            <strong>{'source' in item.lastCustody ? 'Nhận từ nhân viên lấy hàng' : 'Nhận tại điểm'}</strong>
            <time dateTime={item.lastCustody.occurredAt}>{timestamp(Date.parse(item.lastCustody.occurredAt))}</time>
            <code>{item.barcode}</code>
          </li>)}</ul>
        </div>
      </section>}
      {(after || page.nextAfter) && <nav aria-label="Phân trang vận đơn">
        <button disabled={!after} onClick={() => { setExpanded(''); setPage(undefined); setTrail(trail.slice(0, -1)); }}>Trang trước</button>
        <span>Trang {trail.length + 1}</span>
        <button disabled={!page.nextAfter} onClick={() => { if (page.nextAfter) { setExpanded(''); setPage(undefined); setTrail([...trail, page.nextAfter]); } }}>Trang sau</button>
      </nav>}
    </>}
    </section>
  </>;
}

export default function OperationsDashboard({ shipments }: { shipments: boolean }) {
  const [params] = useSearchParams();
  const [sites, setSites] = useState<OperationsSite[]>();
  const [error, setError] = useState('');
  const [revision, setRevision] = useState(0);
  const [selected, setSelected] = useState('');
  const [toolbar, setToolbar] = useState<HTMLElement | null>(null);
  useEffect(() => { setToolbar(document.getElementById('iw-page-tools')); }, []);
  const filter = sites?.some(site => site.code === selected) ? selected : '';
  useEffect(() => {
    let live = true;
    void Promise.resolve().then(async () => {
      if (!live) return;
      try {
        const rows = await client.loadWorkspace();
        if (live) setSites(rows.filter(site => site.permissions && (!shipments || hasOperationsAccess(site, 'inventory'))));
      } catch (e) { if (live) setError(errorText(e)); }
    });
    return () => { live = false; };
  }, [revision, shipments]);
  const selector = !shipments && sites && sites.length > 0 && <select aria-label="Điểm vận hành" value={filter} onChange={event => setSelected(event.target.value)}>
    <option value="">Tất cả ({sites.length})</option>
    {sites.map(site => <option key={site.id} value={site.code}>{site.name} · {site.code}</option>)}
  </select>;
  const scope = shipments ? [] : sites?.filter(site => !filter || site.code === filter) ?? [];
  const pickup = scope.filter(site => sources(site).pickup && client.canAct(site.code, 'PICKUP_ASSIGNMENT_WRITE'));
  const delivery = scope.filter(site => sources(site).assignments && client.canAct(site.code, 'DELIVERY_ASSIGNMENT_WRITE'));
  const assign = pickup.length ? queueUrl(pickup, 'pickup') : delivery.length ? queueUrl(delivery, 'assignments') : '';
  return <section className="ops-dashboard">
    <header><div><h1>{shipments ? 'Vận đơn tại điểm' : 'Tổng quan vận hành'}</h1></div>
      {toolbar ? createPortal(selector, toolbar) : selector}
      <button className="ap-secondary ops-reload" aria-label="Làm mới" title="Làm mới" disabled={!sites && !error}
        onClick={() => { setSites(undefined); setError(''); setRevision(n => n + 1); }}>
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" aria-hidden="true">
          <path d="M21 11a9 9 0 1 0-2 7M21 4v7h-7" />
        </svg>
      </button>
      {assign && <Link className="ap-primary ops-assign" to={assign}>Phân công <span aria-hidden="true">→</span></Link>}
    </header>
    {error ? <p role="alert">{error}. Hãy làm mới để kiểm tra lại.</p>
      : !sites ? <p role="status">Đang kiểm tra các điểm được giao…</p>
      : !sites.length ? <p role="status">Chưa có điểm với quyền đã xác minh cho màn hình này.</p>
      : shipments ? <Shipments key={initialSite(sites, params.toString())} sites={sites} /> : <Overview key={filter} sites={sites} filter={filter} />}
  </section>;
}

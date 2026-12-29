import { useEffect, useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { operationsClient as client } from './operations-client';
import { hasOperationsAccess, initialSite, type OperationsSite } from './operations-access';
import { CustomerApiError } from './client';
import type { AssignmentPage } from './delivery-assignments';
import type { InventoryPage } from './station-inventory';

const number = new Intl.NumberFormat('vi-VN').format;
const timestamp = new Intl.DateTimeFormat('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'short' }).format;
const url = (screen: string, code: string) => '/ops/' + screen + '?site=' + encodeURIComponent(code)
  + (screen === 'linehaul-incidents' ? '&view=queue' : '');
const errorText = (error: unknown) => error instanceof CustomerApiError && [401, 403, 404].includes(error.status)
  ? 'Kiểm tra lại quyền tại điểm' : 'Chưa tải được dữ liệu';

type Measure = { count: number; partial?: boolean; urgent?: number; assignments?: AssignmentPage; names?: Map<string, string> };
type Reading = Measure | string;
type Metric = 'inventory' | 'pickup' | 'eligible' | 'assignments' | 'incidents' | 'handbacks';
type Values = Partial<Record<Metric, Reading>>;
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
    return { count: page.items.length, partial: !!page.next,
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
      <th scope="row">{site.name}<small>{code} · {site.type === 'HUB' ? 'Hub' : 'Trạm'}</small></th>
      {columns.map(key => {
        const value = values[key];
        const [, screen, label] = metrics[key];
        return <td key={key}>{!reads[key] ? <span aria-label="Ngoài phạm vi">—</span>
          : typeof value === 'string' ? <span className="ops-note">{value}</span>
          : !value ? <span aria-label="Đang tải">…</span>
          : key === 'assignments' ? <button type="button" className="ops-disclose" aria-expanded={open}
            aria-label={'Tải giao tại ' + code} onClick={() => setOpen(!open)}>
            {number(value.count)}{value.partial && '+'}<span aria-hidden="true">{open ? '−' : '⌄'}</span>
          </button> : <Link to={url(screen, code)} aria-label={label + ' tại ' + code + (value.partial ? ', ít nhất ' : ', ') + value.count}>
            {number(value.count)}{value.partial && '+'}</Link>}</td>;
      })}
      <td><time dateTime={new Date(site.until).toISOString()}>{timestamp(site.until)}</time></td>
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

function Summary({ sites, paged }: { sites: OperationsSite[]; paged: boolean }) {
  const [data, setData] = useState<Record<string, Values>>({});
  const [updated, setUpdated] = useState<number>();
  const rows = useMemo(() => sites.map(site => ({ site, reads: sources(site) })), [sites]);
  function update(id: string, key: Metric, value: Reading) {
    setData(current => ({ ...current, [id]: { ...current[id], [key]: value } }));
    setUpdated(Date.now());
  }

  useEffect(() => {
    let live = true;
    for (const { site, reads } of rows) void Promise.resolve().then(async () => {
      for (const key of Object.keys(reads) as Metric[]) {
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
  }, [rows]);

  const columns = keys.filter(key => rows.some(row => row.reads[key]));
  const totals = new Map<Metric, Measure>();
  const tasks: { site: OperationsSite; metric: Metric; text: string; urgent: boolean }[] = [];
  const loads = new Map<string, { site: OperationsSite; courier: string; name?: string; count: number; jobs: number }>();
  const couriers = new Set<string>();
  const failed = new Set<string>();
  let loading = false;
  for (const { site, reads } of rows) for (const key of columns) {
    if (!reads[key]) continue;
    const value = data[site.id]?.[key];
    if (typeof value === 'string') { failed.add(site.code); continue; }
    if (!value) { loading = true; continue; }
    const previous = totals.get(key);
    totals.set(key, { count: (previous?.count ?? 0) + value.count, partial: previous?.partial || value.partial });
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
    const quantity = number(value.count) + (value.partial ? '+' : '');
    const text = key === 'incidents' ? (value.urgent ? number(value.urgent) + ' sự cố quá hạn' : quantity + ' sự cố đang mở')
      : key === 'pickup' ? (value.urgent ? number(value.urgent) + ' yêu cầu đã đến giờ lấy' : quantity + ' yêu cầu chờ lấy')
      : key === 'eligible' ? quantity + ' kiện đủ điều kiện giao' : quantity + ' lô chờ nhận lại';
    tasks.push({ site, metric: key, text, urgent: !!value.urgent });
  }
  const workload = [...loads.values()].sort((a, b) => b.count - a.count);
  const stats = [{ title: 'Điểm vận hành', value: number(sites.length) }];
  for (const key of columns) {
    const total = totals.get(key);
    stats.push({ title: metrics[key][0], value: total ? number(total.count) + (total.partial ? '+' : '') : loading ? '…' : '—' });
  }
  if (stats.length < 5 && totals.has('assignments')) stats.push({ title: 'Nhân viên có phân công',
    value: number(couriers.size) + (totals.get('assignments')?.partial ? '+' : '') });
  const partial = [...totals.values()].some(t => t.partial);
  const queue = columns.some(k => k !== 'inventory' && k !== 'assignments');
  return <>
    <div className="ops-snapshot" role="status">
      <span>{paged ? 'Các điểm trên trang này' : 'Phạm vi đã chọn'}{loading ? ' · Đang tải…' : ''}
        {failed.size > 0 && <strong> · Thiếu dữ liệu tại {[...failed].join(', ')}</strong>}</span>
      {updated && <time dateTime={new Date(updated).toISOString()}>Cập nhật {timestamp(updated)} · UTC+7</time>}
    </div>
    {columns.length > 0 && <dl className="ops-kpis">{stats.slice(0, 5).map(stat =>
      <div key={stat.title}><dt>{stat.title}</dt><dd>{stat.value}</dd></div>)}</dl>}
    {(partial || failed.size > 0 || loading) && <p className="ops-caveat">Chỉ tính dữ liệu đã tải.{partial && ' Dấu + cho biết còn trang tiếp theo.'}</p>}
    {(columns.includes('assignments') || queue || failed.size > 0) && <div className="ops-split">
      {columns.includes('assignments') && <section className="ops-block" aria-label="Tải giao hàng">
        <h2>Tải giao hàng</h2>
        {workload.length ? <>
          <p>Kiện theo nhân viên và điểm · Chỉ tính phân công còn hiệu lực</p>
          <ol className="ops-loads">{workload.slice(0, 6).map(row =>
            <li key={row.site.id + row.courier}>
              <div><strong title={row.courier}>{row.name || 'Mã …' + row.courier.slice(-8)}</strong>
                <small>{row.site.code} · {number(row.jobs)} phân công</small></div>
              {workload.length > 1 && <span aria-hidden="true"><i style={{ width: row.count / workload[0].count * 100 + '%' }} /></span>}
              <b>{number(row.count)} kiện</b>
            </li>)}</ol>
          {workload.length > 6 && <p>Hiển thị 6 trên {number(workload.length)} dòng. Xem chi tiết theo điểm bên dưới.</p>}
        </> : <p>{!totals.has('assignments') ? loading ? 'Đang tải phân công…' : 'Chưa tải được phân công.' : 'Chưa có phân công còn hiệu lực trong dữ liệu đã tải.'}</p>}
      </section>}
      {(queue || failed.size > 0) && <section className="ops-block ops-priorities" aria-label="Việc cần ưu tiên">
        <h2>Việc cần ưu tiên</h2>
        {tasks.length ? <ul>{tasks.sort((a, b) => Number(b.urgent) - Number(a.urgent)).map(task =>
          <li key={task.site.id + task.metric}><Link to={url(metrics[task.metric][1], task.site.code)}>
            <strong data-urgent={task.urgent}>{task.text}</strong><small>{task.site.name} · {task.site.code}</small>
          </Link></li>)}</ul> : queue && <p>{loading ? 'Đang kiểm tra…' : 'Chưa thấy việc chờ xử lý trong dữ liệu đã tải.'}</p>}
        {[...failed].map(code => <p key={code} className="ops-missing">{code} · Kiểm tra dữ liệu còn thiếu tại điểm</p>)}
      </section>}
    </div>}
    <h2>Tình trạng theo điểm</h2>
    <div className="ops-table ops-sites-table" role="region" aria-label="Tổng hợp theo điểm" tabIndex={0}>
      <table><thead><tr><th scope="col">Điểm</th>
        {columns.map(key => <th scope="col" key={key}>{metrics[key][0]}</th>)}
        <th scope="col">Quyền hết hạn</th></tr></thead>
        <tbody>{sites.map(site => <SiteRow key={site.id} site={site} columns={columns} values={data[site.id] ?? {}}
          update={(key, value) => update(site.id, key, value)} />)}</tbody>
      </table></div>
  </>;
}

function Overview({ sites, filter }: { sites: OperationsSite[]; filter: string }) {
  const [page, setPage] = useState(0);
  const rows = useMemo(() => filter ? sites.filter(site => site.code === filter) : sites, [sites, filter]);
  const visible = useMemo(() => rows.slice(page * 6, page * 6 + 6), [rows, page]);
  return <>
    <Summary key={page} sites={visible} paged={rows.length > 6} />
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
  const [search, setSearch] = useState('');
  const [barcode, setBarcode] = useState('');
  const [trail, setTrail] = useState<string[]>([]);
  const [id, setId] = useState('');
  const [page, setPage] = useState<InventoryPage>();
  const [error, setError] = useState('');
  const after = trail.at(-1);
  useEffect(() => {
    if (!code) return;
    let live = true;
    void client.listInventory(code, barcode || undefined, after, 50).then(result => {
      if (live) setPage(result);
    }).catch(e => { if (live) setError(errorText(e)); });
    return () => { live = false; };
  }, [code, barcode, after]);
  function reset() { setPage(undefined); setError(''); setTrail([]); setId(''); }
  const groups = new Map<string, InventoryPage['items']>();
  for (const item of page?.items ?? []) {
    if (!item.shipmentId.includes(id.trim().toLowerCase())) continue;
    const current = groups.get(item.shipmentId) ?? [];
    current.push(item);
    groups.set(item.shipmentId, current);
  }
  return <>
    <form className="ops-filter" onSubmit={event => { event.preventDefault(); if (barcode !== search || after) { reset(); setBarcode(search); } }}>
      <div className="ops-site"><label htmlFor="shipment-site">Điểm giữ</label>
      <select id="shipment-site" value={code} onChange={event => {
        reset(); setSearch(''); setBarcode(''); setParams({ site: event.target.value }, { replace: true });
      }}><option value="" disabled>Chọn điểm giữ</option>
        {sites.map(site => <option key={site.id} value={site.code}>{site.name} · {site.code}</option>)}</select></div>
      <label>Mã kiện tại điểm<input value={search} disabled={!code} placeholder="AP-P-…" autoComplete="off" spellCheck={false}
        pattern="AP-P-[a-f0-9]{32}" title="Mã AP-P- và 32 ký tự 0–9 hoặc a–f" onChange={event => setSearch(event.target.value.trim())} /></label>
      <button className="ap-primary" disabled={!code || barcode === search && !after}>Áp dụng</button>
      <label>Mã vận đơn trên trang<input type="search" value={id} disabled={!page} autoComplete="off"
        placeholder="Nhập một phần mã" onChange={event => setId(event.target.value)} /></label>
    </form>
    {error ? <p role="alert">{error}. Làm mới danh sách để kiểm tra lại.</p> : code && !page ? <p role="status">Đang tải kiện tại {code}…</p> : null}
    {page && <>
      <p role="status">{number(page.total)} kiện tại {code}{barcode && ' khớp mã ' + barcode}. Đang hiển thị {groups.size} vận đơn trên trang này.</p>
      {groups.size ? <div className="ops-table" role="region" aria-label="Vận đơn theo điểm giữ" tabIndex={0}>
        <table><thead><tr><th scope="col">Mã vận đơn</th><th scope="col">Kiện trên trang</th>
          <th scope="col">Mã kiện</th><th scope="col">Nhận ban đầu</th></tr></thead>
          <tbody>{[...groups].map(([shipment, items]) => <tr key={shipment}>
            <th scope="row"><code>{shipment}</code></th><td>{items.length}</td>
            <td>{items.map(item => <code key={item.parcelId}>{item.barcode}</code>)}</td>
            <td>{items.map(item => <span key={item.parcelId}>{timestamp(Date.parse(item.lastCustody.occurredAt))}</span>)}</td>
          </tr>)}</tbody>
        </table></div> : <p>Không có kiện khớp bộ lọc trên trang này.</p>}
      {(after || page.nextAfter) && <nav aria-label="Phân trang vận đơn">
        <button disabled={!after} onClick={() => { setPage(undefined); setTrail(trail.slice(0, -1)); }}>Trang trước</button>
        <span>Trang {trail.length + 1}</span>
        <button disabled={!page.nextAfter} onClick={() => { if (page.nextAfter) { setPage(undefined); setTrail([...trail, page.nextAfter]); } }}>Trang sau</button>
      </nav>}
    </>}
  </>;
}

export default function OperationsDashboard({ shipments }: { shipments: boolean }) {
  const [sites, setSites] = useState<OperationsSite[]>();
  const [error, setError] = useState('');
  const [revision, setRevision] = useState(0);
  const [selected, setSelected] = useState('');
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
  return <section className="ops-dashboard">
    <header><div><h1>{shipments ? 'Vận đơn tại điểm' : 'Tổng quan vận hành'}</h1>
      {shipments && <p>Gom các kiện đang giữ theo vận đơn trong từng trang tồn kho. Giờ Việt Nam.</p>}</div>
      {!shipments && sites && sites.length > 0 && <select aria-label="Điểm vận hành" value={filter} onChange={event => setSelected(event.target.value)}>
        <option value="">Tất cả điểm ({sites.length})</option>
        {sites.map(site => <option key={site.id} value={site.code}>{site.name} · {site.code}</option>)}
      </select>}
      <button className="ap-secondary" disabled={!sites && !error}
        onClick={() => { setSites(undefined); setError(''); setRevision(n => n + 1); }}>Làm mới</button></header>
    {error ? <p role="alert">{error}. Hãy làm mới để kiểm tra lại.</p>
      : !sites ? <p role="status">Đang kiểm tra các điểm được giao…</p>
      : !sites.length ? <p role="status">Chưa có điểm với quyền đã xác minh cho màn hình này.</p>
      : shipments ? <Shipments sites={sites} /> : <Overview key={filter} sites={sites} filter={filter} />}
  </section>;
}

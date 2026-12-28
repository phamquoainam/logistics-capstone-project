import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { operationsClient as client } from './operations-client';
import { hasOperationsAccess, initialSite, type OperationsSite } from './operations-access';
import { CustomerApiError } from './client';
import type { AssignmentPage } from './delivery-assignments';
import type { InventoryPage } from './station-inventory';

const number = new Intl.NumberFormat('vi-VN').format;
const timestamp = new Intl.DateTimeFormat('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'short' }).format;
const url = (screen: string, code: string) => '/ops/' + screen + '?site=' + encodeURIComponent(code);
const errorText = (error: unknown) => error instanceof CustomerApiError && [401, 403, 404].includes(error.status)
  ? 'Kiểm tra lại quyền tại điểm' : 'Chưa tải được dữ liệu';

type Count = { count: number; partial?: boolean; warning?: string } | string;
function Metric({ value, to, label }: { value?: Count; to: string; label: string }) {
  return <td>{typeof value === 'string' ? <span className="ops-note">{value}</span>
    : value ? <><Link to={to} aria-label={label + (value.partial ? ', ít nhất ' : ', ') + value.count}>
      {number(value.count)}{value.partial && '+'}
    </Link>{value.warning && <small className="ops-pending">{value.warning}</small>}</> : <span aria-label="Đang tải">…</span>}</td>;
}

function SiteRow({ site }: { site: OperationsSite }) {
  const [inventory, setInventory] = useState<Count>();
  const [pickup, setPickup] = useState<Count>();
  const [handbacks, setHandbacks] = useState<Count>();
  const [assignments, setAssignments] = useState<AssignmentPage | string>();
  const [open, setOpen] = useState(false);
  const { code } = site;
  const canInventory = hasOperationsAccess(site, 'inventory');
  const canPickup = import.meta.env.VITE_PICKUP_DISPATCH === '1' && hasOperationsAccess(site, 'pickup-requests');
  const canHandback = import.meta.env.VITE_STATION_HANDBACK_ENABLED === 'true'
    && client.getSnapshot().subject?.environment === 'TEST' && hasOperationsAccess(site, 'handbacks');
  const canAssign = hasOperationsAccess(site, 'delivery-assignments');
  useEffect(() => {
    let live = true;
    const load = async <T,>(read: () => Promise<T>, publish: (v: T | string) => void) => {
      try {
        const result = await read();
        if (live) publish(result);
      } catch (error) { if (live) publish(errorText(error)); }
    };
    // Cancel queued work when the user changes the site filter.
    void Promise.resolve().then(async () => {
      if (live && canInventory) await load(async () => ({ count: (await client.listInventory(code, undefined, undefined, 1)).total }), setInventory);
      if (live && canPickup) await load(async () => {
        const page = await client.pickupDispatch.list({ station: site, limit: 25 });
        const now = Date.now();
        const started = page.items.filter(row => Date.parse(row.start) <= now && now < Date.parse(row.end)).length;
        return { count: page.items.length, partial: !!page.next,
          warning: started ? `${started} yêu cầu đã đến giờ lấy` : undefined };
      }, setPickup);
      if (live && canHandback) await load(async () => {
        const page = await client.listHandbacks(code);
        return { count: page.items.length, partial: !!page.next,
          warning: page.items.length ? 'Chờ bàn giao tại trạm' : undefined };
      }, setHandbacks);
      if (live && canAssign) await load(() => client.listDeliveryAssignments(code, undefined, 50), setAssignments);
    });
    return () => { live = false; };
  }, [site, code, canInventory, canPickup, canHandback, canAssign]);

  const page = typeof assignments === 'object' ? assignments : undefined;
  const assigned = page?.items.filter(item => item.state === 'ASSIGNED');
  return <>
    <tr>
      <th scope="row">{site.name}<small>{code} · {site.type === 'HUB' ? 'Hub' : 'Trạm'}</small></th>
      <Metric value={canInventory ? inventory : '—'} label={'Vận đơn tại ' + code} to={url('shipments', code)} />
      <Metric value={canPickup ? pickup : '—'} label={'Chờ lấy tại ' + code} to={url('pickup-requests', code)} />
      <Metric value={canHandback ? handbacks : '—'} label={'Lô chờ nhận lại tại ' + code} to={url('handbacks', code)} />
      <td>{!canAssign ? '—' : assigned ? <button type="button" className="ops-disclose" aria-expanded={open}
        aria-label={'Tải giao tại ' + code} onClick={() => setOpen(!open)}>
        {number(assigned.reduce((count, item) => count + item.parcelCount, 0))}{page?.nextAfter && '+'}
        <span aria-hidden="true">{open ? '−' : '⌄'}</span></button> : assignments ? String(assignments) : '…'}</td>
      <td><time dateTime={new Date(site.until).toISOString()}>{timestamp(site.until)}</time></td>
    </tr>
    {page && <tr hidden={!open}><td colSpan={6} className="ops-workload"><Workload page={page} code={code} setPage={setAssignments} /></td></tr>}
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

function Overview({ sites }: { sites: OperationsSite[] }) {
  const [filter, setFilter] = useState('');
  const [page, setPage] = useState(0);
  const match = filter.trim().toLocaleLowerCase('vi');
  const rows = sites.filter(site => (site.code + ' ' + site.name).toLocaleLowerCase('vi').includes(match));
  const visible = rows.slice(page * 6, page * 6 + 6);
  return <>
    <div className="ops-filter">
      <label>Điểm vận hành<input type="search" value={filter} placeholder="Tên hoặc mã điểm"
        onChange={event => { setFilter(event.target.value); setPage(0); }} /></label>
      <span role="status">{number(rows.length)} điểm trong phạm vi</span>
    </div>
    {!visible.length ? <p role="status">Không tìm thấy điểm phù hợp. Hãy kiểm tra tên hoặc mã điểm.</p>
      : <div className="ops-table" role="region" aria-label="Tổng hợp theo điểm" tabIndex={0}>
        <table><thead><tr><th scope="col">Điểm</th><th scope="col">Kiện đang giữ</th>
          <th scope="col">Yêu cầu chờ lấy</th><th scope="col">Lô chờ nhận lại</th>
          <th scope="col">Kiện đã phân công</th><th scope="col">Kiểm tra lại quyền lúc</th></tr></thead>
          <tbody>{visible.map(site => <SiteRow key={site.id} site={site} />)}</tbody>
        </table></div>}
    {rows.length > 6 && <nav aria-label="Phân trang điểm">
      <button disabled={!page} onClick={() => setPage(page - 1)}>Trang trước</button>
      <span>Trang {page + 1} / {Math.ceil(rows.length / 6)}</span>
      <button disabled={(page + 1) * 6 >= rows.length} onClick={() => setPage(page + 1)}>Trang sau</button>
    </nav>}
    <p className="ops-note">Dấu + cho biết còn trang chưa tải. Dấu — chỉ nghiệp vụ chưa mở tại điểm. Chọn số kiện đã phân công để xem tải của từng nhân viên.</p>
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
      <p>{shipments ? 'Gom các kiện đang giữ theo vận đơn trong từng trang tồn kho.' : 'Đối chiếu tồn kho và công việc còn chờ tại các điểm được giao.'} Giờ Việt Nam.</p></div>
      <button className="ap-secondary" disabled={!sites && !error}
        onClick={() => { setSites(undefined); setError(''); setRevision(n => n + 1); }}>Làm mới</button></header>
    {error ? <p role="alert">{error}. Hãy làm mới để kiểm tra lại.</p>
      : !sites ? <p role="status">Đang kiểm tra các điểm được giao…</p>
      : !sites.length ? <p role="status">Chưa có điểm với quyền đã xác minh cho màn hình này.</p>
      : shipments ? <Shipments sites={sites} /> : <Overview sites={sites} />}
  </section>;
}

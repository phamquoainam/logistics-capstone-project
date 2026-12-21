import { useEffect, useRef, useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import { Link } from 'react-router-dom';
import { SourceState } from '../internal/InternalShell';
import NetworkEditor from './NetworkEditor';
import { capabilityNames, validSiteClassification } from './network-data';
import type { SiteCapability } from './network-data';

type Site = { id: string; code: string; name: string; type: 'STATION' | 'HUB'; state: 'ACTIVE' | 'INACTIVE'; version: number; locationText: string; areaCode: string; timezone: string; capabilities: SiteCapability[]; provenance: 'SIMULATION'; outgoing: { id: string; toSiteId: string; serviceCode: string; datasetVersion: string; dropOffCode: string }[] };
type Page = { items: Site[]; total: number; page: number; size: number };
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
function site(v: unknown): Site {
  if (!object(v) || typeof v.id !== 'string' || !/^[a-f0-9-]{36}$/.test(v.id) || !validSiteClassification(v.type, v.state, v.capabilities) || !Number.isSafeInteger(v.version) || Number(v.version) < 1 || !['code', 'name', 'locationText', 'areaCode', 'timezone'].every(k => typeof v[k] === 'string') || v.provenance !== 'SIMULATION' || !Array.isArray(v.outgoing) || !v.outgoing.every(l => object(l) && ['id', 'toSiteId', 'serviceCode', 'datasetVersion', 'dropOffCode'].every(k => typeof l[k] === 'string'))) throw new Error('RESPONSE_INVALID');
  return v as Site;
}
function errorCode(failure: unknown) { return failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE'; }
function denied(code: string) { return code === 'ACCESS_DENIED' || code === 'SESSION_INVALID'; }
export default function CarrierSites({ overview = false }: { overview?: boolean }) {
  const [type, setType] = useState(''), [state, setState] = useState(''), [area, setArea] = useState(''), [query, setQuery] = useState(new URLSearchParams({ page: '0', size: '20' })), [data, setData] = useState<Page>(), [error, setError] = useState(''), [selected, setSelected] = useState<Site>(), [busy, setBusy] = useState(false);
  const epoch = useRef(0);
  useEffect(() => {
    let active = true; const generation = epoch, expected = ++generation.current; void adminSession.read('carrier-sites', query, value => {
      if (!object(value) || !Array.isArray(value.items) || !Number.isSafeInteger(value.total) || Number(value.total) < 0 || value.page !== Number(query.get('page')) || value.size !== 20) throw new Error('RESPONSE_INVALID');
      return { items: value.items.map(site), total: Number(value.total), page: Number(value.page), size: 20 };
    }).then(v => { if (active && expected === epoch.current) setData(v); }).catch(e => { if (active && expected === epoch.current) setError(errorCode(e)); }); return () => { active = false; generation.current++; };
  }, [query]);
  function reload(parameters: URLSearchParams) { epoch.current++; setBusy(false); setError(''); setData(undefined); setSelected(undefined); setQuery(parameters); }
  function move(page: number) {
    const next = new URLSearchParams(query);
    next.set('page', String(page));
    reload(next);
  }
  function applyFilters() { reload(new URLSearchParams({ page: '0', size: '20', ...(type ? { type } : {}), ...(state ? { state } : {}), ...(area ? { areaCode: area } : {}) })); }
  async function detail(id: string) {
    const expected = ++epoch.current; setBusy(true); setError(''); setSelected(undefined);
    try {
      const value = await adminSession.read('carrier-site', new URLSearchParams(), v => { const result = site(v); if (result.id !== id) throw new AdminSessionError('RESPONSE_INVALID'); return result; }, id);
      if (expected === epoch.current) setSelected(value);
    } catch (failure) {
      if (expected === epoch.current) { const code = errorCode(failure); setError(code); if (denied(code)) setData(undefined); }
    } finally { if (expected === epoch.current) setBusy(false); }
  }
  return <section className="ap-panel ap-site-directory">
    {overview ? <>
      <div className="ap-v2-title">
        <h2>Mạng lưới trạm và trung tâm</h2>
        {!denied(error) && <Link className="ap-secondary" to="/admin/network">Mở danh mục mạng lưới</Link>}
      </div>
      <p className="ap-site-caption">Dữ liệu mô phỏng theo cấu hình hiện tại. Chọn một điểm để xem địa chỉ và các tuyến đi.</p>
    </> : <><h2>Danh mục Station & Hub</h2><p>Địa điểm Carrier theo phiên bản và hiệu lực. Kho Merchant là danh mục riêng.</p></>}
    <form className="ap-filters" aria-label="Lọc trạm và trung tâm" onSubmit={e => { e.preventDefault(); applyFilters(); }}><label>Loại điểm<select value={type} onChange={e => setType(e.target.value)}><option value="">Tất cả</option><option value="STATION">Trạm (Station)</option><option value="HUB">Trung tâm (Hub)</option></select></label><label>Trạng thái<select value={state} onChange={e => setState(e.target.value)}><option value="">Tất cả</option><option value="ACTIVE">Đang hoạt động</option><option value="INACTIVE">Ngừng hoạt động</option></select></label><label>Mã vùng<input value={area} pattern="[A-Z0-9-]{1,32}" maxLength={32} onChange={e => setArea(e.target.value)} /></label><button className="ap-secondary">Áp dụng</button></form>
    {error && <div role="alert"><p>{denied(error) ? 'Quyền đọc mạng lưới không còn hiệu lực.' : 'Chưa tải được dữ liệu địa điểm. Vui lòng thử lại.'}</p><button className="ap-secondary" onClick={() => reload(new URLSearchParams(query))}>Thử lại</button></div>}{!data && !error && <p role="status">Đang tải địa điểm…</p>}{busy && <p role="status">Đang tải chi tiết địa điểm…</p>}
    {data && <>
      <p className="ap-site-count" role="status">{data.total} địa điểm trong phạm vi hiện tại</p>
      <div className="ap-table-scroll">
        <table aria-label="Trạm và trung tâm trong phạm vi truy cập">
          <thead><tr><th scope="col">Địa điểm</th><th scope="col">Loại</th><th scope="col">Vùng</th>
            <th scope="col">Trạng thái</th><th scope="col">Phiên bản</th><th scope="col">Chi tiết</th></tr></thead>
          <tbody>{data.items.map(s => <tr key={s.id}>
            <td><strong>{s.code}</strong><span>{s.name}</span></td>
            <td>{s.type === 'STATION' ? 'Trạm' : 'Trung tâm'}</td>
            <td>{s.areaCode}</td>
            <td><span className="ap-site-state" data-active={s.state === 'ACTIVE'}>{s.state === 'ACTIVE' ? 'Đang hoạt động' : 'Ngừng hoạt động'}</span></td>
            <td data-label="Phiên bản">{s.version}</td>
            <td><button type="button" className="ap-secondary" disabled={busy}
              aria-expanded={selected?.id === s.id} onClick={() => { void detail(s.id); }}>Xem {s.code}</button></td>
          </tr>)}</tbody>
        </table>
      </div>
      {data.items.length === 0 && <p>Không có địa điểm phù hợp. Hãy thử đổi bộ lọc.</p>}
      {(data.page > 0 || data.total > data.size) && <nav aria-label="Phân trang địa điểm">
        <button className="ap-secondary" disabled={data.page === 0} onClick={() => move(data.page - 1)}>Trang trước</button>
        <span>Trang {data.page + 1}</span>
        <button className="ap-secondary" disabled={(data.page + 1) * data.size >= data.total} onClick={() => move(data.page + 1)}>Trang sau</button>
      </nav>}
    </>}
    {selected && <section className="ap-site-detail" aria-label="Chi tiết điểm Carrier" aria-live="polite">
      <h3>{selected.name} · {selected.code}</h3>
      <p>{selected.locationText} · {selected.areaCode} · {selected.timezone}</p>
      <p>Chức năng được cấu hình · {selected.capabilities.map(code => capabilityNames[code]).join(', ') || 'Chưa mở xử lý kiện'}</p>
      <h4>Liên kết cấu hình</h4>
      {selected.outgoing.length ? <ul>{selected.outgoing.map(l => <li key={l.id}>{l.serviceCode} · {l.datasetVersion} · {l.dropOffCode} → {l.toSiteId}</li>)}</ul> : <p>Chưa có liên kết.</p>}
      <p>Dữ liệu mô phỏng. Liên kết chỉ thể hiện tuyến cấu hình, chưa xác nhận việc bàn giao hay vận chuyển.</p>
    </section>}
    {overview && !denied(error) && <SourceState state="UNAVAILABLE" title="Thời gian phục vụ">
      Chưa có chính sách SLA để tính tỷ lệ đúng hạn. Các điểm mô phỏng như SIM-DROP không dùng để đánh giá mạng lưới thương mại.
    </SourceState>}
    {!overview && !denied(error) && <NetworkEditor selectedId={selected?.id} changed={() => reload(new URLSearchParams(query))} />}
  </section>;
}

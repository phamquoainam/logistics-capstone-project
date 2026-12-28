import { useEffect, useRef, useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import NetworkEditor from './NetworkEditor';
import { validSiteClassification } from './network-data';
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
export function NetworkOverview() {
  return <>
    <p className="iw-scope-note">Mạng lưới thử nghiệm tại thời điểm tra cứu. Bộ lọc ngày đặt đơn không áp dụng cho danh mục này. Chưa có số liệu về đối tác hoặc mức độ đáp ứng SLA.</p>
    <CarrierSites readOnly />
  </>;
}
export default function CarrierSites({ readOnly = false }: { readOnly?: boolean }) {
  const [type, setType] = useState(''), [state, setState] = useState(''), [area, setArea] = useState(''), [query, setQuery] = useState(new URLSearchParams({ page: '0', size: '20' })), [data, setData] = useState<Page>(), [error, setError] = useState(''), [selected, setSelected] = useState<Site>(), [busy, setBusy] = useState(false);
  const epoch = useRef(0);
  const [failedDetail, setFailedDetail] = useState<string>();
  useEffect(() => {
    let active = true; const generation = epoch, expected = ++generation.current; void adminSession.read('carrier-sites', query, value => {
      if (!object(value) || !Array.isArray(value.items) || !Number.isSafeInteger(value.total) || Number(value.total) < 0 || value.page !== Number(query.get('page')) || value.size !== 20) throw new Error('RESPONSE_INVALID');
      return { items: value.items.map(site), total: Number(value.total), page: Number(value.page), size: 20 };
    }).then(v => { if (active && expected === epoch.current) setData(v); }).catch(e => { if (active && expected === epoch.current) setError(errorCode(e)); }); return () => { active = false; generation.current++; };
  }, [query]);
  function reload(parameters: URLSearchParams) { epoch.current++; setBusy(false); setError(''); setFailedDetail(undefined); setData(undefined); setSelected(undefined); setQuery(parameters); }
  function load(page: number) { reload(new URLSearchParams({ page: String(page), size: '20', ...(type ? { type } : {}), ...(state ? { state } : {}), ...(area ? { areaCode: area } : {}) })); }
  async function detail(id: string) {
    const expected = ++epoch.current; setBusy(true); setError(''); setFailedDetail(undefined); setSelected(undefined);
    try {
      const value = await adminSession.read('carrier-site', new URLSearchParams(), v => { const result = site(v); if (result.id !== id) throw new AdminSessionError('RESPONSE_INVALID'); return result; }, id);
      if (expected === epoch.current) setSelected(value);
    } catch (failure) {
      if (expected === epoch.current) { const code = errorCode(failure); setError(code); if (denied(code)) setData(undefined); else setFailedDetail(id); }
    } finally { if (expected === epoch.current) setBusy(false); }
  }
  return <section className="ap-panel"><h2>Danh mục Station & Hub</h2><p>Địa điểm Carrier theo phiên bản và hiệu lực. Kho Merchant là danh mục riêng.</p>
    <form className="ap-filters" onSubmit={e => { e.preventDefault(); load(0); }}><label>Loại điểm<select value={type} onChange={e => setType(e.target.value)}><option value="">Tất cả</option><option>STATION</option><option>HUB</option></select></label><label>Trạng thái<select value={state} onChange={e => setState(e.target.value)}><option value="">Tất cả</option><option>ACTIVE</option><option>INACTIVE</option></select></label><label>Mã vùng<input value={area} pattern="[A-Z0-9-]{1,32}" maxLength={32} onChange={e => setArea(e.target.value)} /></label><button className="ap-secondary">Áp dụng</button></form>
    {error && <div role="alert"><p>{denied(error) ? 'Quyền đọc mạng lưới không còn hiệu lực.' : 'Chưa tải được dữ liệu địa điểm. Vui lòng thử lại.'}</p><button className="ap-secondary" onClick={() => failedDetail ? void detail(failedDetail) : reload(new URLSearchParams(query))}>Thử lại</button></div>}{!data && !error && <p role="status">Đang tải địa điểm…</p>}{busy && <p role="status">Đang tải chi tiết địa điểm…</p>}
    {data && <><p>{data.total} địa điểm trong phạm vi hiện tại</p><div className="ap-table-scroll"><table><thead><tr><th>Mã điểm</th><th>Tên</th><th>Loại</th><th>Vùng</th><th>Trạng thái</th><th>Phiên bản</th><th>Chi tiết</th></tr></thead><tbody>{data.items.map(s => <tr key={s.id}><td>{s.code}</td><td>{s.name}</td><td>{s.type}</td><td>{s.areaCode}</td><td>{s.state}</td><td>{s.version}</td><td><button className="ap-secondary" disabled={busy} onClick={() => { void detail(s.id); }}>Xem {s.code}</button></td></tr>)}</tbody></table></div>{data.items.length === 0 && <p>Chưa có địa điểm phù hợp. Không tự tạo điểm hoặc khả năng vận hành.</p>}<nav aria-label="Phân trang địa điểm"><button disabled={data.page === 0} onClick={() => load(data.page - 1)}>Trang trước</button><span> Trang {data.page + 1} </span><button disabled={(data.page + 1) * data.size >= data.total} onClick={() => load(data.page + 1)}>Trang sau</button></nav></>}
    {selected && <section aria-label="Chi tiết điểm Carrier">
      <h3>{selected.name} · {selected.code}</h3>
      <p>Mã định danh địa điểm <code>{selected.id}</code></p>
      <p>{selected.locationText} · {selected.areaCode} · {selected.timezone}</p>
      <p>Capability: {selected.capabilities.join(', ') || 'Chưa mở xử lý kiện'}</p>
      <p>Nguồn: Local/Test Simulation · không phải mạng lưới thương mại.</p>
      <h4>Liên kết cấu hình</h4>
      {selected.outgoing.length ? <ul>{selected.outgoing.map(l => <li key={l.id}>
        {l.serviceCode} · {l.datasetVersion} · {l.dropOffCode} → {l.toSiteId}
        <br />Mã liên kết <code>{l.id}</code>
      </li>)}</ul> : <p>Chưa có liên kết.</p>}
      <p>Liên kết không phải bằng chứng đã bàn giao hoặc vận chuyển.</p>
    </section>}
    {!readOnly && !denied(error) && <NetworkEditor selectedId={selected?.id} changed={() => reload(new URLSearchParams(query))} />}
  </section>;
}

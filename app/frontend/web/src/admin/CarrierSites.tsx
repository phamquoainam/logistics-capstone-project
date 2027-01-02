import { useEffect, useRef, useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import SiteReadiness from './SiteReadiness';
import NetworkEditor from './NetworkEditor';
import { capabilityNames, operatingDays, validOperatingHours, validSiteClassification } from './network-data';
import type { SiteCapability } from './network-data';

export type Site = { operatingHours?: Record<string, string[]>; id: string; code: string; name: string; type: 'STATION' | 'HUB'; state: 'ACTIVE' | 'INACTIVE'; version: number; locationText: string; areaCode: string; timezone: string; capabilities: SiteCapability[]; provenance: 'SIMULATION'; outgoing: { id: string; toSiteId: string; serviceCode: string; datasetVersion: string; dropOffCode: string; version?: number }[] };
type Page = { items: Site[]; total: number; page: number; size: number };
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
function site(v: unknown): Site {
  if (!object(v) || typeof v.id !== 'string' || !/^[a-f0-9-]{36}$/.test(v.id) || v.operatingHours !== undefined && !validOperatingHours(v.operatingHours) || !validSiteClassification(v.type, v.state, v.capabilities) || !Number.isSafeInteger(v.version) || Number(v.version) < 1 || !['code', 'name', 'locationText', 'areaCode', 'timezone'].every(k => typeof v[k] === 'string') || v.provenance !== 'SIMULATION' || !Array.isArray(v.outgoing) || !v.outgoing.every(l => object(l) && ['id', 'toSiteId', 'serviceCode', 'datasetVersion', 'dropOffCode'].every(k => typeof l[k] === 'string'))) throw new Error('RESPONSE_INVALID');
  return v as Site;
}
function errorCode(failure: unknown) { return failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE'; }
function denied(code: string) { return code === 'ACCESS_DENIED' || code === 'SESSION_INVALID'; }
function readSite(id: string) {
  return adminSession.read('carrier-site', new URLSearchParams(), v => {
    const result = site(v);
    if (result.id !== id) throw new AdminSessionError('RESPONSE_INVALID');
    return result;
  }, id);
}
export function NetworkOverview() {
  return <>
    <p className="iw-scope-note">Mạng lưới thử nghiệm tại thời điểm tra cứu. Bộ lọc ngày đặt đơn không áp dụng cho danh mục này. Chưa có số liệu về đối tác hoặc mức độ đáp ứng SLA.</p>
    <CarrierSites readOnly />
  </>;
}
export default function CarrierSites({ readOnly = false }: { readOnly?: boolean }) {
  const [type, setType] = useState(''), [state, setState] = useState(''), [area, setArea] = useState(''), [query, setQuery] = useState(new URLSearchParams({ page: '0', size: '20' })), [data, setData] = useState<Page>(), [error, setError] = useState(''), [selected, setSelected] = useState<Site>(), [busy, setBusy] = useState(false);
  const epoch = useRef(0);
  const detailTitle = useRef<HTMLHeadingElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  useEffect(() => { if (selected) detailTitle.current?.focus(); }, [selected]);
  const [failedDetail, setFailedDetail] = useState<string>();
  useEffect(() => {
    let active = true; const generation = epoch, expected = ++generation.current; void adminSession.read('carrier-sites', query, value => {
      if (!object(value) || !Array.isArray(value.items) || !Number.isSafeInteger(value.total) || Number(value.total) < 0 || value.page !== Number(query.get('page')) || value.size !== 20) throw new Error('RESPONSE_INVALID');
      return { items: value.items.map(site), total: Number(value.total), page: Number(value.page), size: 20 };
    }).then(v => { if (active && expected === epoch.current) setData(v); }).catch(e => { if (active && expected === epoch.current) setError(errorCode(e)); }); return () => { active = false; generation.current++; };
  }, [query]);
  function reload(parameters: URLSearchParams) { epoch.current++; setBusy(false); setError(''); setFailedDetail(undefined); setData(undefined); setSelected(undefined); setQuery(parameters); }
  function load(page: number, apply = false) {
    const parameters = apply ? new URLSearchParams({ size: '20', ...(type ? { type } : {}), ...(state ? { state } : {}), ...(area ? { areaCode: area } : {}) }) : new URLSearchParams(query);
    parameters.set('page', String(page));
    reload(parameters);
  }
  async function detail(id: string) {
    const expected = ++epoch.current; setBusy(true); setError(''); setFailedDetail(undefined); setSelected(undefined);
    try {
      const value = await readSite(id);
      if (expected === epoch.current) setSelected(value);
    } catch (failure) {
      if (expected === epoch.current) { const code = errorCode(failure); setError(code); if (denied(code)) setData(undefined); else setFailedDetail(id); }
    } finally { if (expected === epoch.current) setBusy(false); }
  }
  return <div className="ap-network-workspace">
    {error && <div role="alert"><p>{denied(error) ? 'Quyền đọc mạng lưới không còn hiệu lực.' : 'Chưa tải được dữ liệu địa điểm. Vui lòng thử lại.'}</p><button className="ap-secondary" onClick={() => failedDetail ? void detail(failedDetail) : reload(new URLSearchParams(query))}>Thử lại</button></div>}{!data && !error && <p role="status">Đang tải địa điểm…</p>}{busy && <p role="status">Đang tải chi tiết địa điểm…</p>}
    {selected && <section aria-label="Chi tiết điểm Carrier" className="ap-panel ap-site-detail">
      <div className="ap-v2-title"><h3 ref={detailTitle} tabIndex={-1}>{selected.name} · {selected.code}</h3>
        <button className="ap-secondary" type="button" onClick={() => { setSelected(undefined); trigger.current?.focus(); }}>Đóng chi tiết</button>
      </div>
      <div className="ap-network-columns">
        <div>
      <dl className="ap-site-facts">
        <div><dt>Địa chỉ</dt><dd>{selected.locationText}</dd></div>
        <div><dt>Vùng · Múi giờ</dt><dd>{selected.areaCode} · {selected.timezone}</dd></div>
        <div><dt>Mã định danh địa điểm</dt><dd><code>{selected.id}</code></dd></div>
        <div><dt>Chức năng</dt><dd>{selected.capabilities.map(capability => capabilityNames[capability]).join(', ') || 'Chưa mở xử lý kiện'}</dd></div>
      </dl>
        </div>
        <div>
      {selected.operatingHours && <><h4>Giờ hoạt động</h4><dl className="ap-site-hours">{Object.entries(operatingDays).map(([day, label]) =>
        <div key={day}><dt>{label}</dt><dd>{selected.operatingHours?.[day]?.join(' · ') || 'Đóng cửa'}</dd></div>)}</dl></>}
      <h4>Liên kết cấu hình</h4>
      {selected.outgoing.length ? <ul className="ap-route-links">{selected.outgoing.map(l => {
        const destination = data?.items.find(item => item.id === l.toSiteId);
        return <li key={l.id}>
          <div className="ap-route-pair"><strong>{selected.name}</strong><span aria-label="đến">→</span><strong>{destination?.name ?? 'Điểm ngoài trang này'}</strong></div>
          <details>
            <summary>Mã tuyến và điểm gửi</summary>
            <div>Điểm đi <code>{selected.code}</code> · Điểm đến <code>{destination?.code ?? l.toSiteId}</code></div>
            {destination && <div>Định danh điểm đến <code>{l.toSiteId}</code></div>}
            <div>Dịch vụ <code>{l.serviceCode}</code> · Phiên bản <code>{l.datasetVersion}</code></div>
            <div>Điểm gửi <code>{l.dropOffCode}</code> · Mã liên kết <code>{l.id}</code></div>
          </details>
          <button className="ap-secondary" type="button" disabled={busy} onClick={() => void detail(l.toSiteId)}>Xem điểm đến</button>
        </li>;
      })}</ul> : <p>Chưa có liên kết.</p>}
      <p>Liên kết không phải bằng chứng đã bàn giao hoặc vận chuyển.</p>
        </div>
      </div>
      {!readOnly && adminSession.hasNetworkRead() && <SiteReadiness key={selected.id} site={selected} readSite={readSite} sites={data?.items ?? []}
        denied={() => { setSelected(undefined); setData(undefined); setError('ACCESS_DENIED'); }} />}
    </section>}
    {!readOnly && !denied(error) && <NetworkEditor selectedId={selected?.id} sites={data?.items ?? []} outgoing={selected?.outgoing ?? []} changed={() => reload(new URLSearchParams(query))} />}
    <section className="ap-panel ap-sites"><h2>Danh mục Station & Hub</h2>
    <form className="ap-filters" onSubmit={e => { e.preventDefault(); load(0, true); }}><label>Loại điểm<select value={type} onChange={e => setType(e.target.value)}><option value="">Tất cả</option><option value="STATION">Bưu cục · Station</option><option value="HUB">Trung tâm · Hub</option></select></label><label>Trạng thái<select value={state} onChange={e => setState(e.target.value)}><option value="">Tất cả</option><option value="ACTIVE">Hoạt động</option><option value="INACTIVE">Ngừng hoạt động</option></select></label><label>Mã vùng<input value={area} pattern="[A-Z0-9-]{1,32}" maxLength={32} onChange={e => setArea(e.target.value)} /></label><button className="ap-secondary">Áp dụng</button></form>
    {data && <><p>{data.total} địa điểm trong phạm vi hiện tại</p><div className="ap-table-scroll"><table data-records=""><thead><tr><th>Mã điểm</th><th>Tên</th><th>Loại</th><th>Vùng</th><th>Trạng thái</th><th>Phiên bản</th><th>Chi tiết</th></tr></thead><tbody>{data.items.map(s => <tr key={s.id} aria-selected={selected?.id === s.id}><td data-label="Mã điểm"><strong>{s.code}</strong></td><td data-label="Tên">{s.name}</td><td data-label="Loại">{s.type}</td><td data-label="Vùng">{s.areaCode}</td><td data-label="Trạng thái"><span className="ap-site-state" data-state={s.state}>{s.state === 'ACTIVE' ? 'Hoạt động' : 'Ngừng hoạt động'}</span></td><td data-label="Phiên bản">{s.version}</td><td data-label="Chi tiết"><button className="ap-secondary" disabled={busy} onClick={event => { trigger.current = event.currentTarget; void detail(s.id); }}>Xem {s.code}</button></td></tr>)}</tbody></table></div>{data.items.length === 0 && <p>Chưa có địa điểm phù hợp. Hãy thử thay đổi bộ lọc.</p>}<nav className="ap-pagination" aria-label="Phân trang địa điểm"><button className="ap-secondary" disabled={data.page === 0} onClick={() => load(data.page - 1)}>Trang trước</button><span> Trang {data.page + 1} / {Math.max(1, Math.ceil(data.total / data.size))}</span><button className="ap-secondary" disabled={(data.page + 1) * data.size >= data.total} onClick={() => load(data.page + 1)}>Trang sau</button></nav></>}
    </section>
  </div>;
}

import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useLocation } from 'react-router-dom';
import PublicNetworkLookup from './PublicNetworkLookup';
import { areaName, roadServices as services } from './pilot-locations';

type Parcel = { weightGrams: string; lengthMm: string; widthMm: string; heightMm: string };
type Area = { code: string; label: string };
type Service = keyof typeof services;
type Comparison = { code: Service; estimate?: Estimate };
type Catalog = { comparisonServices?: Service[]; coverage: { areas: Area[]; routes: { originCode: string; destinationCode: string }[] }; tariff: { maxParcels: number; maxActualGrams: number; maxDimensionMm: number; maxGirthMm: number } };
type Estimate = { kind: 'PUBLIC_ESTIMATE'; tariffVersion: string; totalVnd: number; currency: 'VND'; bookingAllowed: false; taxTreatment: 'SIMULATION_NOT_TAX_INVOICE'; serverTime: string; expiresAt: string; feeLines: { parcelNumber: number; actualGrams: number; chargeableGrams: number; feeVnd: number }[] };
const emptyParcel = (): Parcel => ({ weightGrams: '', lengthMm: '', widthMm: '', heightMm: '' });
const money = (amount: number) => new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(amount);
const record = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null && !Array.isArray(value);
const integer = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value > 0;
function catalogResponse(value: unknown): value is Catalog {
  if (!record(value) || value.kind !== 'PUBLIC_SIMULATION_CATALOG' || value.simulation !== true || value.bookingAllowed !== false || !record(value.coverage) || !record(value.tariff)) return false;
  const { coverage, tariff, comparisonServices } = value;
  if (comparisonServices !== undefined && (!Array.isArray(comparisonServices) || !comparisonServices.length
    || new Set(comparisonServices).size !== comparisonServices.length
    || !comparisonServices.every(code => code === 'ROAD_ECO' || code === 'ROAD_EXPRESS'))) return false;
  return Array.isArray(coverage.areas) && coverage.areas.length > 0 && coverage.areas.every(a => record(a) && typeof a.code === 'string' && typeof a.label === 'string')
    && Array.isArray(coverage.routes) && coverage.routes.every(r => record(r) && typeof r.originCode === 'string' && typeof r.destinationCode === 'string')
    && ['maxParcels', 'maxActualGrams', 'maxDimensionMm', 'maxGirthMm'].every(k => integer(tariff[k]));
}
function estimateResponse(value: unknown, selected: Service): value is Estimate {
  if (!record(value) || value.serviceCode !== selected || value.kind !== 'PUBLIC_ESTIMATE' || value.currency !== 'VND' || value.bookingAllowed !== false
    || value.taxTreatment !== 'SIMULATION_NOT_TAX_INVOICE' || typeof value.tariffVersion !== 'string' || !integer(value.totalVnd)
    || typeof value.serverTime !== 'string' || typeof value.expiresAt !== 'string'
    || !Number.isFinite(Date.parse(value.serverTime)) || !Number.isFinite(Date.parse(value.expiresAt)) || Date.parse(value.expiresAt) <= Date.parse(value.serverTime)
    || !Array.isArray(value.feeLines) || value.feeLines.length === 0) return false;
  return value.feeLines.every(l => record(l) && ['parcelNumber', 'actualGrams', 'chargeableGrams', 'feeVnd'].every(k => integer(l[k])))
    && value.feeLines.reduce((sum, line) => sum + line.feeVnd, 0) === value.totalVnd;
}
async function request(path: 'catalog' | 'estimates', signal: AbortSignal, body?: unknown): Promise<unknown> {
  const response = await fetch('/api/v1/public/shipping/' + path, { method: body ? 'POST' : 'GET', credentials: 'omit', cache: 'no-store', redirect: 'error', signal,
    ...(body ? { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) } : {}) });
  if (!response.ok) {
    if (response.status === 400 || response.status === 409) throw Error('Thông tin tuyến hoặc kiện chưa hợp lệ. Hãy kiểm tra lại điều kiện dịch vụ.');
    throw Error('Chưa lấy được bảng giá mô phỏng. Vui lòng thử lại.');
  }
  if (response.headers.get('Content-Type')?.split(';')[0] !== 'application/json') throw Error('Phản hồi chưa hợp lệ. Vui lòng thử lại.');
  return response.json();
}

export default function PublicEstimate({ network }: { network?: 'route' | 'stations' }) {
  const hint: unknown = useLocation().state;
  const requested = hint && typeof hint === 'object' && 'service' in hint
    && typeof hint.service === 'string' && Object.hasOwn(services, hint.service) ? hint.service as Service : 'ROAD_STANDARD';
  const [catalog, setCatalog] = useState<Catalog>(), [revision, setRevision] = useState(0);
  const [loading, setLoading] = useState(true), [busy, setBusy] = useState(false), [error, setError] = useState('');
  const [from, setFrom] = useState(''), [to, setTo] = useState(''), [ordinary, setOrdinary] = useState(false);
  const [service, setService] = useState<Service>('ROAD_STANDARD');
  const [parcels, setParcels] = useState<Parcel[]>([emptyParcel()]), [estimate, setEstimate] = useState<Estimate>();
  const [comparison, setComparison] = useState<Comparison[]>(), [deadline, setDeadline] = useState(0);
  const [remaining, setRemaining] = useState(0), pending = useRef<AbortController | undefined>(undefined), running = useRef(false);
  useEffect(() => {
    let active = true;
    const controller = new AbortController(); const timer = window.setTimeout(() => controller.abort(), 15000);
    setLoading(true); setCatalog(undefined); setError('');
    void request('catalog', controller.signal).then(value => {
      if (!catalogResponse(value)) throw Error('Dữ liệu dịch vụ chưa hợp lệ. Vui lòng thử lại.');
      if (!controller.signal.aborted) {
        const areas = value.coverage.areas.map(area => ({ ...area, label: areaName(area.code, area.label) }));
        setService(value.comparisonServices?.includes(requested) ? requested : 'ROAD_STANDARD');
        setCatalog({ ...value, coverage: { ...value.coverage, areas } });
      }
    }).catch(() => { if (active) setError('Chưa lấy được bảng giá mô phỏng. Vui lòng thử lại.'); })
      .finally(() => { window.clearTimeout(timer); if (active) setLoading(false); });
    return () => { active = false; window.clearTimeout(timer); controller.abort(); };
  }, [requested, revision]);
  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    if (!deadline) return;
    const tick = () => setRemaining(Math.max(0, Math.ceil((deadline - performance.now()) / 1000)));
    tick(); const timer = window.setInterval(tick, 1000); return () => window.clearInterval(timer);
  }, [deadline]);
  const destinations = catalog?.coverage.areas.filter(a => catalog.coverage.routes.some(r => r.originCode === from && r.destinationCode === a.code)) ?? [];
  function changed() { setEstimate(undefined); setComparison(undefined); setDeadline(0); setRemaining(0); setError(''); }
  function update(index: number, field: keyof Parcel, value: string) { changed(); setParcels(values => values.map((p, n) => n === index ? { ...p, [field]: value } : p)); }
  async function submit(event: FormEvent) {
    event.preventDefault(); if (running.current || !catalog) return;
    const facts = parcels.map(p => Object.fromEntries(Object.entries(p).map(([k, v]) => [k, Number(v)])));
    if (facts.some(p => Object.values(p).some(v => !Number.isSafeInteger(v) || v < 1))) { setError('Nhập số nguyên dương theo đơn vị g và mm.'); return; }
    running.current = true; setBusy(true); changed();
    const controller = new AbortController(); pending.current = controller;
    const timer = window.setTimeout(() => controller.abort(), 15000);
    const started = performance.now();
    async function estimateFor(code: Service) {
      const value = await request('estimates', controller.signal, { originCode: from, destinationCode: to, ordinaryGoodsConfirmed: ordinary, parcels: facts,
        ...(code === 'ROAD_STANDARD' ? {} : { serviceCode: code }) });
      if (!estimateResponse(value, code) || value.feeLines.length !== parcels.length
          || !value.feeLines.every((line, i) => line.parcelNumber === i + 1 && line.actualGrams === facts[i].weightGrams))
        throw Error('Kết quả ước tính chưa hợp lệ. Vui lòng thử lại.');
      return value;
    }
    const expiry = (row: Estimate) => started + (Date.parse(row.expiresAt) - Date.parse(row.serverTime));
    try {
      if ((event.nativeEvent as SubmitEvent).submitter?.getAttribute('value') === 'compare' && catalog.comparisonServices) {
        const codes: Service[] = ['ROAD_STANDARD', ...catalog.comparisonServices];
        const results = await Promise.allSettled(codes.map(estimateFor));
        const valid = results.flatMap(r => r.status === 'fulfilled' ? [r.value] : []);
        if (!valid.length || controller.signal.aborted) throw Error('Chưa lấy được cước cho các dịch vụ. Hãy thử lại.');
        setDeadline(Math.min(...valid.map(expiry)));
        setComparison(results.map((r, index) => ({ code: codes[index], estimate: r.status === 'fulfilled' ? r.value : undefined })));
      } else {
        const value = await estimateFor(service);
        if (!controller.signal.aborted) { setDeadline(expiry(value)); setEstimate(value); }
      }
    } catch (failure) { if (pending.current === controller) setError(controller.signal.aborted ? 'Kết nối quá thời gian chờ. Vui lòng tính lại.' : failure instanceof Error ? failure.message : 'Không thể tính cước lúc này.'); }
    finally { window.clearTimeout(timer); running.current = false; setBusy(false); }
  }
  if (network) {
    const stations = network === 'stations';
    return <section className="ps-inner-page ps-container ps-network">
      <span className="ps-eyebrow">Mạng lưới thử nghiệm</span>
      <h1>{stations ? 'Tìm bưu cục' : 'Vùng phục vụ'}</h1>
      <p className="ps-inner-lead">{stations ? 'Tra cứu địa điểm và giờ hoạt động đã công bố. Không dùng địa chỉ thử nghiệm để gửi hàng thực tế.' : 'Kiểm tra khả năng phục vụ theo nơi gửi, nơi nhận và dịch vụ.'}</p>
      {loading ? <p role="status">Đang tải danh mục khu vực…</p> : <>
        {!catalog && <div className="pc-card pc-illustrated"><div><h2>Chưa tải được danh mục</h2><p role="status">Chưa tải được danh mục khu vực. Bạn vẫn có thể tra cứu theo mã.</p>
          <button className="pe-secondary" type="button" onClick={() => setRevision(n => n + 1)}>Tải lại danh mục</button></div><img alt="" src="/media/argo/parcel.png" /></div>}
        <PublicNetworkLookup areas={catalog?.coverage.areas} mode={network} initialService={requested} />
      </>}
      <nav className="ps-info-actions" aria-label="Tra cứu liên quan"><Link className="ps-text-link" to={stations ? '/coverage' : '/stations'}>{stations ? 'Kiểm tra vùng phục vụ' : 'Tìm bưu cục'}</Link><Link className="ps-text-link" to="/quote">Ước tính cước</Link></nav>
    </section>;
  }
  return <section className="ps-inner-page ps-container ps-estimate"><span className="ps-eyebrow">ƯỚC TÍNH CÔNG KHAI</span><h1>Ước tính cước phí</h1>
    <p className="ps-inner-lead">Đường bộ · Tuyến mô phỏng dành cho thử nghiệm. Không phải vùng phục vụ hoặc cam kết thương mại thực tế.</p>
    <p>Không nhập địa chỉ hoặc thông tin cá nhân. Kết quả chưa phải Báo giá để tạo đơn; đăng nhập để nhận Báo giá gắn với tài khoản.</p>
    {loading && <p role="status">Đang tải dịch vụ và tuyến mô phỏng…</p>}
    {error && <p className="pe-error" role="alert">{error}</p>}
    {!loading && !catalog && <button className="ps-button ps-button-dark" type="button" onClick={() => setRevision(n => n + 1)}>Tải lại bảng giá</button>}
    <div className="pe-layout">
    {catalog && <form onSubmit={event => { void submit(event); }}><fieldset disabled={busy}><legend>Tuyến và kiện hàng</legend>
      <div className="pe-route"><label htmlFor="estimate-origin">Khu vực gửi (mô phỏng)<select id="estimate-origin" required value={from} onChange={e => { changed(); setFrom(e.target.value); setTo(''); }}><option value="">Chọn khu vực gửi</option>{catalog.coverage.areas.map(a => <option key={a.code} value={a.code}>{a.label}</option>)}</select></label>
        <label htmlFor="estimate-destination">Khu vực nhận (mô phỏng)<select id="estimate-destination" required disabled={!from} value={to} onChange={e => { changed(); setTo(e.target.value); }}><option value="">Chọn khu vực nhận</option>{destinations.map(a => <option key={a.code} value={a.code}>{a.label}</option>)}</select></label></div>
      {requested !== 'ROAD_STANDARD' && !catalog.comparisonServices?.includes(requested)
        && <p role="status">Chưa có {services[requested]} trong danh mục ước tính. Hãy kiểm tra dịch vụ trước khi tính cước.</p>}
      {catalog.comparisonServices && <div className="pe-route">
        <label htmlFor="estimate-service">Dịch vụ đường bộ
          <select id="estimate-service" value={service} aria-describedby="estimate-service-note" onChange={e => { changed(); setService(e.target.value as Service); }}>
            <option value="ROAD_STANDARD">{services.ROAD_STANDARD}</option>
            {catalog.comparisonServices.map(code => <option key={code} value={code}>{services[code]}</option>)}
          </select>
        </label>
        <p id="estimate-service-note">Bạn có thể so sánh cước cho cùng tuyến và bộ kiện. Đăng nhập để kiểm tra dịch vụ có thể đặt cho tài khoản của bạn.</p>
      </div>}
      <p>Tối đa {catalog.tariff.maxParcels} kiện; {catalog.tariff.maxActualGrams.toLocaleString('vi-VN')}g/kiện; mỗi chiều ≤{catalog.tariff.maxDimensionMm}mm; dài + 2 × (rộng + cao) ≤{catalog.tariff.maxGirthMm}mm.</p>
      {parcels.map((p, index) => <fieldset className="pe-parcel" key={index}><legend>Kiện {index + 1}</legend><div className="pe-parcel-grid">{([
        ['weightGrams', 'Khối lượng (g)', catalog.tariff.maxActualGrams], ['lengthMm', 'Dài (mm)', catalog.tariff.maxDimensionMm], ['widthMm', 'Rộng (mm)', catalog.tariff.maxDimensionMm], ['heightMm', 'Cao (mm)', catalog.tariff.maxDimensionMm],
      ] as const).map(([field, label, maximum]) => <label key={field} htmlFor={`estimate-${index}-${field}`}>{label}<input id={`estimate-${index}-${field}`} type="number" inputMode="numeric" min="1" max={maximum} step="1" required value={p[field]} onChange={e => update(index, field, e.target.value)} /></label>)}</div>
        {parcels.length > 1 && <button className="pe-secondary" type="button" onClick={() => { changed(); setParcels(values => values.filter((_, n) => n !== index)); }}>Xóa kiện {index + 1}</button>}</fieldset>)}
      {parcels.length < catalog.tariff.maxParcels && <button className="pe-secondary" type="button" onClick={() => { changed(); setParcels(values => [...values, emptyParcel()]); }}>Thêm kiện</button>}
      <label className="pe-check"><input type="checkbox" required checked={ordinary} onChange={e => { changed(); setOrdinary(e.target.checked); }} />Tôi chỉ gửi hàng thông thường, không thuộc hàng cấm/nguy hiểm/dễ hỏng hoặc cần xử lý đặc biệt.</label>
      <button className="ps-button ps-button-dark" type="submit" disabled={busy}>{busy ? 'Đang tính cước…' : 'Tính cước mô phỏng'}</button>
      {catalog.comparisonServices && <button className="pe-secondary" type="submit" value="compare" disabled={busy}>So sánh cước các dịch vụ</button>}
    </fieldset></form>}
    {catalog && !estimate && !comparison && <aside className="pe-overview" aria-label="Thông tin ước tính">
      <h2>Thông tin ước tính</h2>
      <dl><div><dt>Khu vực gửi</dt><dd>{catalog.coverage.areas.find(area => area.code === from)?.label ?? 'Chưa chọn'}</dd></div>
        <div><dt>Khu vực nhận</dt><dd>{destinations.find(area => area.code === to)?.label ?? 'Chưa chọn'}</dd></div>
        <div><dt>Dịch vụ</dt><dd>{services[service]}</dd></div>
        <div><dt>Số kiện</dt><dd>{parcels.length}</dd></div></dl>
      <p>{busy ? 'Đang tính cước…' : 'Nhập kích thước và khối lượng từng kiện để tính cước.'}</p>
    </aside>}
    {comparison && <section className="pe-overview" aria-label="So sánh cước">
      <h2>So sánh cước mô phỏng</h2>
      {remaining > 0 ? <>
        <dl>{comparison.map(row => <div key={row.code}><dt>{services[row.code]}</dt>
          <dd>{row.estimate ? money(row.estimate.totalVnd) : 'Chưa có kết quả'}</dd></div>)}</dl>
        <p>Cùng tuyến và {parcels.length} kiện. Bảng hết hiệu lực khi ước tính đầu tiên hết hạn.</p>
        <Link className="ps-text-link" to="/login">Đăng nhập để lấy báo giá</Link>
      </> : <p role="status">Bảng so sánh đã hết hiệu lực. Hãy tính lại.</p>}
    </section>}
    {estimate && <section className="pe-result" aria-label="Kết quả ước tính" aria-live="polite">
      {catalog?.comparisonServices && <strong>{services[service]}</strong>}
      <h2>{remaining > 0 ? money(estimate.totalVnd) : 'Ước tính đã hết hiệu lực'}</h2>
      {remaining > 0 ? <><p>Cước mô phỏng; không phải hóa đơn thuế, biên nhận thanh toán hoặc Báo giá dùng tạo đơn.</p><ul>{estimate.feeLines.map(line => <li key={line.parcelNumber}>Kiện {line.parcelNumber}: khối lượng tính cước {line.chargeableGrams.toLocaleString('vi-VN')}g · {money(line.feeVnd)}</li>)}</ul><p>Còn {Math.floor(remaining / 60)}:{String(remaining % 60).padStart(2, '0')} · Phiên bản {estimate.tariffVersion}</p><Link className="ps-text-link" to="/login">Đăng nhập để tạo đơn bằng Báo giá của tài khoản</Link></> : <p>Chọn “Tính cước mô phỏng” để lấy kết quả mới. Giá cũ không được dùng tạo đơn.</p>}
    </section>}
    </div>
    <PublicNetworkLookup areas={catalog?.coverage.areas} initialService={requested} />
  </section>;
}

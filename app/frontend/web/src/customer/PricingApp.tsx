import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { Link, useLocation } from 'react-router-dom';
import InternalShell from '../internal/InternalShell';
import { CustomerApiError } from './client';
import { pricingClient } from './pricing-client';
import type { PricingSubject } from './staff-client';
import type { PricingPending } from './pricing-client';
import { areaName, roadServices } from './pilot-locations';
import type { PricingDraft, PricingRates, PricingService } from './pricing-data';
import './customer.css';
import './staff.css';
import './pricing.css';

function message(e: unknown) {
  if (e instanceof CustomerApiError) {
    if (e.code === 'VALIDATION_FAILED') return 'Nhập giá nguyên dương theo VND và chọn thời điểm hiệu lực trong tương lai.';
    if (e.code === 'OUTCOME_UNKNOWN' || e.status === 503) return 'Chưa xác định được kết quả. Kiểm tra biên nhận hoặc gửi lại đúng yêu cầu; không tạo thao tác mới.';
    if (e.status === 401) return 'Phiên Pricing không còn hiệu lực. Vui lòng đăng nhập lại.';
    if (e.status === 403 || e.status === 404) return 'Không có quyền hiện hành trên đầy đủ tuyến bị ảnh hưởng, hoặc tài nguyên không còn khả dụng.';
    if (e.status === 412) return 'Bản nháp đã đổi phiên bản. Tải lại trước khi chỉnh sửa.';
    if (e.code === 'EFFECTIVE_DATE_CONFLICT') return 'Đã có bảng giá cùng dịch vụ và thời điểm hiệu lực. Chọn thời điểm khác trong bản nháp.';
    if (e.code === 'ALREADY_PUBLISHED') return 'Phiên bản đã công bố và không thể chỉnh sửa.';
    if (e.code === 'INVALID_CREDENTIALS') return 'Thông tin đăng nhập không hợp lệ hoặc tài khoản chưa được kích hoạt.';
  }
  return 'Chưa thể hoàn tất. Kiểm tra dữ liệu nhập và cấu hình Local/Test rồi thử lại.';
}
function PricingLogin() {
  const [email, setEmail] = useState(''), [password, setPassword] = useState(''), [proofId, setProofId] = useState(''), [token, setToken] = useState('');
  const [confirmation, setConfirmation] = useState(''), [activate, setActivate] = useState(false), [busy, setBusy] = useState(false), [error, setError] = useState('');
  const pending = useRef<{ password: string; key: string; proof: { proofId: string; token: string } } | null>(null), running = useRef(false);
  const [uncertain, setUncertain] = useState(false);
  async function submit() {
    if (running.current) return; running.current = true; setBusy(true); setError('');
    try {
      if (activate) {
        if (!pending.current) {
          if (password !== confirmation || [...password].length < 15 || new TextEncoder().encode(password).length > 72) throw new CustomerApiError('VALIDATION_FAILED');
          pending.current = { password, key: crypto.randomUUID(), proof: { proofId, token } };
        }
        await pricingClient.accept(pending.current.password, pending.current.key, pending.current.proof);
        pending.current = null; setProofId(''); setToken(''); setActivate(false); setUncertain(false);
      } else await pricingClient.login(email, password);
    } catch (e) {
      const unknown = e instanceof CustomerApiError && (e.code === 'OUTCOME_UNKNOWN' || e.status === 503);
      setUncertain(activate && unknown); if (!unknown) pending.current = null; setError(message(e));
    } finally { setPassword(''); setConfirmation(''); setBusy(false); running.current = false; }
  }
  return <section className="staff-auth-card"><h1>{activate ? 'Kích hoạt nhân viên Pricing' : 'Đăng nhập Pricing'}</h1><p>Context PRICING riêng, dùng Identity System hiện có. Tài khoản Customer, CSKH, Operations hoặc Admin không thay thế quyền Pricing.</p><p>Chỉ LOCAL/TEST được mở rõ ràng. Không có tự đăng ký hoặc tự cấp quyền.</p>
    <form onSubmit={e => { e.preventDefault(); void submit(); }}><fieldset disabled={busy || uncertain}>
      {activate ? <><label>Mã proofId từ email<input required value={proofId} onChange={e => setProofId(e.target.value)} autoComplete="off" /></label><label>Token lời mời<input required type="password" value={token} onChange={e => setToken(e.target.value)} autoComplete="off" /></label></> : <label>Email nhân viên<input required type="email" value={email} onChange={e => setEmail(e.target.value)} autoComplete="username" /></label>}
      <label>{activate ? 'Mật khẩu mới (15 ký tự, tối đa 72 byte)' : 'Mật khẩu'}<input required type="password" maxLength={256} value={password} onChange={e => setPassword(e.target.value)} autoComplete={activate ? 'new-password' : 'current-password'} /></label>
      {activate && <label>Nhập lại mật khẩu<input required type="password" value={confirmation} onChange={e => setConfirmation(e.target.value)} autoComplete="new-password" /></label>}
    </fieldset>{error && <p role="alert">{error}</p>}<button className="cp-primary" disabled={busy} type="submit">{busy ? 'Đang xử lý…' : uncertain ? 'Gửi lại đúng yêu cầu kích hoạt' : activate ? 'Kích hoạt' : 'Đăng nhập'}</button></form>
    {!uncertain && <button className="ap-secondary" disabled={busy} onClick={() => { setActivate(!activate); setError(''); setPassword(''); setConfirmation(''); pending.current = null; }}>{activate ? 'Quay lại đăng nhập' : 'Có lời mời Pricing'}</button>}
  </section>;
}
const classes = { LOCAL: 'Nội tỉnh', INTRA: 'Nội vùng', INTER: 'Liên vùng' };
const names = { localFirstVnd: 'Nội tỉnh · bước đầu (VND)', localStepVnd: 'Nội tỉnh · bước tiếp (VND)', intraFirstVnd: 'Nội vùng · bước đầu (VND)', intraStepVnd: 'Nội vùng · bước tiếp (VND)', interFirstVnd: 'Liên vùng · bước đầu (VND)', interStepVnd: 'Liên vùng · bước tiếp (VND)' };
type RateKey = keyof typeof names;
function rateInputs(source?: PricingRates) {
  return {
    localFirstVnd: String(source?.local?.firstVnd ?? ''), localStepVnd: String(source?.local?.stepVnd ?? ''),
    intraFirstVnd: String(source?.intraFirstVnd ?? ''), intraStepVnd: String(source?.intraStepVnd ?? ''),
    interFirstVnd: String(source?.interFirstVnd ?? ''), interStepVnd: String(source?.interStepVnd ?? ''),
  };
}
type Page = Awaited<ReturnType<typeof pricingClient.list>>;
function Workbench({ permissions }: { permissions: PricingSubject['permissions'] }) {
  const services = (Object.keys(roadServices) as PricingService[]).filter(code =>
    permissions.some(grant => grant.permission === 'TARIFF_DRAFT' && grant.scope.serviceCode === code));
  const [data, setData] = useState<Page | null>(null), [draft, setDraft] = useState<PricingDraft | null>(null);
  const [service, setService] = useState<PricingService>(services[0] ?? 'ROAD_STANDARD');
  const [rates, setRates] = useState(rateInputs());
  const canPublish = data?.catalog.routes.every(({ scope }) => permissions.some(grant =>
    grant.permission === 'TARIFF_PUBLISH' && grant.scope.serviceCode === service &&
    grant.scope.datasetVersion === scope.datasetVersion && grant.scope.originCode === scope.originCode &&
    grant.scope.destinationCode === scope.destinationCode));
  const local = Boolean((draft?.catalog ?? data?.catalog)?.policy.local);
  const keys = (Object.keys(names) as RateKey[]).filter(k => local || !k.startsWith('local'));
  const [effective, setEffective] = useState(''), [dirty, setDirty] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState(''), [busy, setBusy] = useState(false);
  const [pending, setPending] = useState<PricingPending | null>(null), [route, setRoute] = useState('0'), [preview, setPreview] = useState('');
  const [parcel, setParcel] = useState({ weightGrams: '700', lengthMm: '100', widthMm: '100', heightMm: '100' });
  const running = useRef(false), epoch = useRef(0);
  useEffect(() => { const id = ++epoch.current; let active = true; void pricingClient.list(0, service).then(value => { if (active && epoch.current === id) { setData(value); setRates(rateInputs(value.catalog.policy)); } }).catch(e => { if (active && epoch.current === id) setError(message(e)); }); return () => { active = false; }; }, [service]);
  useEffect(() => { if (!dirty && !pending) return; const guard = (e: BeforeUnloadEvent) => { e.preventDefault(); }; window.addEventListener('beforeunload', guard); return () => window.removeEventListener('beforeunload', guard); }, [dirty, pending]);
  function select(value: PricingDraft | null) {
    setDraft(value); const source = value?.change.rates ?? data?.catalog.policy;
    setRates(rateInputs(source)); setRoute('0');
    setEffective(value?.change.effectiveFrom.replace(/Z$/, '') ?? ''); setDirty(false); setPreview(''); setNotice('');
  }
  function leave() { return !pending && (!dirty || window.confirm('Bỏ thay đổi chưa lưu?')); }
  function failed(e: unknown, readWarning?: string) {
    if (e instanceof CustomerApiError && [401, 403, 404].includes(e.status ?? 0)) {
      setData(null);
      select(null);
      setPending(null);
      setError(message(e));
      return;
    }
    setError(readWarning ?? message(e));
  }
  async function refreshConfirmedList() {
    try {
      setData(await pricingClient.list(data?.page ?? 0, service));
    } catch (e) {
      failed(e, 'Chưa tải lại được danh sách bảng giá. Chọn Tải lại để cập nhật danh sách.');
    }
  }
  async function run(work: () => Promise<void>) {
    if (running.current) return; running.current = true; setBusy(true); setError('');
    try { await work(); } catch (e) { failed(e); } finally { running.current = false; setBusy(false); }
  }
  async function mutate(publish = false) {
    let command = pending;
    if (!command) {
      if (publish) { if (!draft || dirty || !window.confirm('Công bố bảng giá cho tất cả tuyến hiển thị? Chỉ báo giá mới dùng giá mới khi đến thời điểm hiệu lực.')) return; command = { service, operation: 'PUBLISH', id: draft.id, version: draft.version, key: crypto.randomUUID() }; }
      else {
        if (!effective || !keys.every(k => /^[1-9]\d*$/.test(rates[k]) && Number.isSafeInteger(Number(rates[k])))) throw new CustomerApiError('VALIDATION_FAILED');
        const values: PricingRates = {
          intraFirstVnd: Number(rates.intraFirstVnd), intraStepVnd: Number(rates.intraStepVnd),
          interFirstVnd: Number(rates.interFirstVnd), interStepVnd: Number(rates.interStepVnd),
        };
        if (local) values.local = { firstVnd: Number(rates.localFirstVnd), stepVnd: Number(rates.localStepVnd) };
        const at = new Date(effective + 'Z'); if (!Number.isFinite(at.getTime()) || at.getTime() <= Date.now()) throw new CustomerApiError('VALIDATION_FAILED');
        command = { service, operation: draft ? 'UPDATE' : 'CREATE', id: draft?.id, version: draft?.version, key: crypto.randomUUID(), change: { effectiveFrom: at.toISOString(), rates: values } };
      }
      setPending(command);
    }
    let result: PricingDraft;
    try {
      result = await pricingClient.mutate(command);
    } catch (e) {
      if (!(e instanceof CustomerApiError) || e.code !== 'OUTCOME_UNKNOWN' && e.status !== 503) setPending(null);
      throw e;
    }
    setPending(null);
    select(result);
    setNotice(result.publishedVersion ? 'Đã công bố. Báo giá cũ giữ nguyên giá đã chốt.' : 'Đã lưu bản nháp.');
    await refreshConfirmedList();
  }
  return <section className="pricing-workbench"><header><h1>Bảng giá dịch vụ</h1><p>Giá công khai theo dịch vụ. Giá hợp đồng doanh nghiệp được quản lý riêng.</p></header>
    <label className="pricing-service">Dịch vụ
      <select value={service} disabled={busy || !!pending || services.length < 2} onChange={e => {
        if (!leave()) return;
        setService(e.target.value as PricingService); select(null); setData(null); setError('');
      }}>{services.map(code => <option key={code} value={code}>{roadServices[code]}</option>)}</select>
    </label>
    {error && <p role="alert">{error}</p>}{notice && <p role="status">{notice}</p>}
    {!data ? <><p role="status">{error ? 'Cần quyền soạn giá cho toàn bộ tuyến của dịch vụ.' : 'Đang tải bảng giá…'}</p><button disabled={busy} onClick={() => void run(async () => { const fresh = await pricingClient.list(0, service); setData(fresh); setRates(rateInputs(fresh.catalog.policy)); })}>Tải bảng giá</button></> : <>
      <p>Phiên bản hiện hành <strong>{data.catalog.policy.version}</strong> · Tối đa {data.catalog.policy.maxParcels} kiện · Báo giá có hiệu lực {data.catalog.policy.ttlSeconds} giây</p>
      <details><summary>Các tuyến chịu ảnh hưởng</summary><ul>{data.catalog.routes.map(r => <li key={r.scope.originCode + ':' + r.scope.destinationCode}>{areaName(r.scope.originCode)} → {areaName(r.scope.destinationCode)} · {classes[r.classification]}</li>)}</ul></details>
      <div className="pricing-toolbar"><button disabled={busy || !!pending} onClick={() => { if (leave()) select(null); }}>Tạo bản nháp</button><button disabled={busy || !!pending} onClick={() => { if (leave()) void run(async () => { setData(await pricingClient.list(data.page, service)); if (draft) select(await pricingClient.get(draft.id, service)); }); }}>Tải lại</button></div>
      <div className="pricing-table"><table><caption>Lịch sử bản nháp và công bố</caption><thead><tr><th>Phiên bản</th><th>Hiệu lực UTC</th><th>Trạng thái</th><th>Chi tiết</th></tr></thead><tbody>{data.items.map(d => <tr key={d.id}><td>{d.version}</td><td>{d.change.effectiveFrom}</td><td>{d.publishedVersion ? 'Đã công bố · bất biến' : 'Bản nháp'}</td><td><button disabled={busy || !!pending} onClick={() => { if (leave()) void run(async () => select(await pricingClient.get(d.id, service))); }}>Mở {d.id.slice(0, 8)}</button></td></tr>)}</tbody></table></div>
      {!data.items.length && <p>Chưa có bản nháp.</p>}<nav aria-label="Phân trang bảng giá"><button disabled={busy || !!pending || data.page === 0} onClick={() => { if (leave()) void run(async () => { setData(await pricingClient.list(data.page - 1, service)); select(null); }); }}>Trang trước</button><span>Trang {data.page + 1}</span><button disabled={busy || !!pending || !data.hasNext} onClick={() => { if (leave()) void run(async () => { setData(await pricingClient.list(data.page + 1, service)); select(null); }); }}>Trang sau</button></nav>
      <form onSubmit={e => { e.preventDefault(); void run(() => mutate()); }}><h2>{draft ? 'Bản nháp · phiên bản ' + draft.version : 'Bản nháp mới'}</h2>{draft?.publishedVersion && <p>Publication: {draft.publishedVersion}. Giá đã công bố không thể sửa hoặc xóa.</p>}<fieldset disabled={busy || !!pending || !!draft?.publishedVersion}><legend>Giá {data.catalog.policy.stepGrams} g đầu và mỗi {data.catalog.policy.stepGrams} g tiếp theo</legend><div className="pricing-fields pricing-bands">{keys.map(k => <label key={k}>{names[k]}<input required type="number" min="1" step="1" value={rates[k]} onChange={e => { setRates({ ...rates, [k]: e.target.value }); setDirty(true); setPreview(''); }} /></label>)}<label>Thời điểm hiệu lực UTC<input required type="datetime-local" step="1" value={effective} onChange={e => { setEffective(e.target.value); setDirty(true); setPreview(''); }} /></label></div></fieldset><button className="cp-primary" type="submit" disabled={busy || !!pending || !!draft?.publishedVersion}>Lưu bản nháp</button></form>
      {draft && !pending && <section><h2>Preview bản đã lưu</h2><p>Lưu thay đổi trước khi tính thử. Kết quả không tạo báo giá hoặc đơn hàng.</p><label>Tuyến<select value={route} onChange={e => { setRoute(e.target.value); setPreview(''); }}>{draft.catalog.routes.map((r, i) => <option value={i} key={i}>{areaName(r.scope.originCode)} → {areaName(r.scope.destinationCode)} · {classes[r.classification]}</option>)}</select></label><div className="pricing-fields">{(Object.keys(parcel) as (keyof typeof parcel)[]).map(k => <label key={k}>{({ weightGrams: 'Khối lượng (g)', lengthMm: 'Dài (mm)', widthMm: 'Rộng (mm)', heightMm: 'Cao (mm)' })[k]}<input type="number" min="1" step="1" value={parcel[k]} onChange={e => { setParcel({ ...parcel, [k]: e.target.value }); setPreview(''); }} /></label>)}</div><button disabled={busy || dirty} onClick={() => void run(async () => { const facts = Object.fromEntries(Object.entries(parcel).map(([k, v]) => [k, Number(v)])) as Record<keyof typeof parcel, number>; const value = await pricingClient.preview(draft.id, draft.catalog.routes[Number(route)]?.scope, facts); setPreview(value.totalVnd.toLocaleString('vi-VN') + ' VND'); })}>Tính preview</button>{preview && <p role="status">Preview: {preview}</p>}<button className="cp-primary" disabled={busy || dirty || !canPublish || !!draft.publishedVersion} onClick={() => void run(() => mutate(true))}>Công bố bảng giá</button></section>}
    </>}
    {pending && <section role="status"><h2>Yêu cầu {pending.operation} đang chờ xác định kết quả</h2><p>Kiểm tra biên nhận trước khi gửi lại yêu cầu.</p><button disabled={busy} onClick={() => void run(async () => { const receipt = await pricingClient.recover(pending); const current = await pricingClient.get(receipt.id, service); setPending(null); select(current); setNotice('Biên nhận xác nhận thao tác đã commit.'); await refreshConfirmedList(); })}>Kiểm tra biên nhận</button><button disabled={busy} onClick={() => void run(() => mutate())}>Gửi lại đúng yêu cầu</button></section>}
  </section>;
}
export default function PricingApp() {
  const session = useSyncExternalStore(pricingClient.subscribe, pricingClient.getSnapshot, pricingClient.getSnapshot), location = useLocation();
  const [error, setError] = useState('');
  useEffect(() => { void pricingClient.initialize(); }, []);
  return <InternalShell portal="finance" contextLabel="PRICING" name={session.subject ? 'Pricing · …' + session.subject.accountId.slice(-8) : 'Nhân viên Pricing'} environment={session.subject?.environment} authenticated={session.status === 'authenticated'} path={location.pathname} logoutLabel="Đăng xuất Pricing" logout={session.status === 'authenticated' ? () => { if (window.confirm('Đăng xuất Pricing? Các dữ liệu form chưa lưu sẽ mất.')) void pricingClient.logout().catch(e => setError(message(e))); } : undefined}>
    <p><Link to="/finance">CSKH</Link> dùng phiên SUPPORT riêng; quyền Pricing không mở thu tiền, ledger, COD hoặc payout.</p>{error && <p role="alert">{error}</p>}{session.status === 'loading' ? <p role="status">Đang kiểm tra phiên Pricing…</p> : session.status === 'authenticated' ? <Workbench key={session.subject?.accountId} permissions={session.subject?.permissions ?? []} /> : <PricingLogin />}
  </InternalShell>;
}

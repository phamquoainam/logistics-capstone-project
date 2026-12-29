import { useEffect, useRef, useState } from 'react';
import { publicNetwork, PublicNetworkError } from './public-network';
import type { PublicDecision, PublicStations } from './public-network';
import './public-network.css';

const days: Record<string, string> = { MON: 'Thứ hai', TUE: 'Thứ ba', WED: 'Thứ tư', THU: 'Thứ năm', FRI: 'Thứ sáu', SAT: 'Thứ bảy', SUN: 'Chủ nhật' };
export default function PublicNetworkLookup({ areas, mode, initialService = 'ROAD_STANDARD' }: { mode?: 'route' | 'stations'; areas?: { code: string; label: string }[]; initialService?: string }) {
  const [from, setFrom] = useState(''), [to, setTo] = useState(''), [service, setService] = useState(initialService), [area, setArea] = useState('');
  const [decision, setDecision] = useState<PublicDecision>(), [stations, setStations] = useState<PublicStations>(), [error, setError] = useState(''), [busy, setBusy] = useState(false);
  const [applied, setApplied] = useState<{ area: string; service: string }>(), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0);
  const [route, setRoute] = useState<{ from: string; to: string; service: string }>();
  const generation = useRef(0), lifetime = useRef({ active: true });
  useEffect(() => { const owner = { active: true };lifetime.current = owner;return () => { owner.active = false; }; }, []);
  async function lookup(kind: 'route' | 'stations', after?: string, nextIndex = 0, reset = true) {
    const owner = lifetime.current, epoch = ++generation.current;setBusy(true);setError('');setDecision(undefined);setStations(undefined);
    try {
      if (kind === 'route') { const filters = { from, to, service };const value = await publicNetwork.coverage(from, to, service);if (owner.active && epoch === generation.current) { setRoute(filters);setDecision(value); } }
      else { const filters = reset ? { area, service } : applied!;const value = await publicNetwork.stations(filters.area, filters.service, after);if (owner.active && epoch === generation.current) { setApplied(filters);setStations(value);setIndex(nextIndex);if (reset) setCursors([undefined]); } }
    } catch (failure) { if (owner.active && epoch === generation.current) setError(failure instanceof PublicNetworkError ? failure.code : 'SOURCE_UNAVAILABLE'); }
    finally { if (owner.active && epoch === generation.current) setBusy(false); }
  }
  const serviceField = <label>Mã dịch vụ tra cứu<input required pattern="[A-Z0-9][A-Z0-9_-]{0,31}" maxLength={32} value={service} onChange={event => setService(event.target.value)} /></label>;
  return <section aria-label="Tra cứu mạng lưới công khai" className="public-network-lookup">{!mode && <><h3>Vùng phục vụ và điểm gửi hiện hành</h3><p>Tra cứu cấu hình đã công bố trong môi trường thử nghiệm. Kết quả kiểm tra vùng và bảng giá không tạo báo giá hoặc xác nhận đơn hàng.</p></>}
    {mode !== 'stations' && <form onSubmit={event => { event.preventDefault();void lookup('route'); }}><fieldset disabled={busy}><legend>Kiểm tra tuyến gửi</legend><label>Khu vực gửi{areas ? <select aria-label="Khu vực gửi" required value={from} onChange={event => setFrom(event.target.value)}><option value="">Chọn khu vực gửi</option>{areas.map(a => <option key={a.code} value={a.code}>{a.label}</option>)}</select> : <input aria-label="Khu vực gửi" required pattern="[A-Z0-9][A-Z0-9-]{0,31}" maxLength={32} value={from} onChange={event => setFrom(event.target.value)} />}</label><label>Khu vực nhận{areas ? <select aria-label="Khu vực nhận" required value={to} onChange={event => setTo(event.target.value)}><option value="">Chọn khu vực nhận</option>{areas.map(a => <option key={a.code} value={a.code}>{a.label}</option>)}</select> : <input aria-label="Khu vực nhận" required pattern="[A-Z0-9][A-Z0-9-]{0,31}" maxLength={32} value={to} onChange={event => setTo(event.target.value)} />}</label>{serviceField}</fieldset><button className="pn-secondary" disabled={busy}>Kiểm tra tuyến công khai</button></form>}
    {mode !== 'route' && <form onSubmit={event => { event.preventDefault();void lookup('stations'); }}><fieldset disabled={busy}><legend>Tìm điểm phục vụ</legend><label>Lọc điểm theo khu vực{areas ? <select aria-label="Lọc điểm theo khu vực" value={area} onChange={event => setArea(event.target.value)}><option value="">Tất cả khu vực</option>{areas.map(a => <option key={a.code} value={a.code}>{a.label}</option>)}</select> : <input aria-label="Lọc điểm theo khu vực" maxLength={32} pattern="[A-Z0-9][A-Z0-9-]{0,31}" value={area} onChange={event => setArea(event.target.value)} />}</label>{mode === 'stations' && serviceField}</fieldset><button className="pn-secondary" disabled={busy}>Tìm điểm phục vụ</button></form>}
    {busy && <p role="status">Đang kiểm tra mạng lưới…</p>}{error && <p role="alert">{error === 'VALIDATION_FAILED' ? 'Kiểm tra mã vùng và dịch vụ đã nhập.' : error === 'RATE_LIMITED' ? 'Đã vượt giới hạn tra cứu. Vui lòng thử lại sau.' : 'Chưa xác nhận được nguồn mạng lưới hoặc bảng giá. Vui lòng thử lại; chưa thể kết luận có thể gửi hàng.'}</p>}
    {decision && <section aria-label="Kết quả vùng phục vụ" className="pc-illustrated"><div><h4>{route?.from} → {route?.to} · {route?.service}</h4><p>{decision.quoteEligible ? 'Đã có tuyến và nguồn bảng giá phù hợp. Báo giá thực tế vẫn kiểm tra thông tin kiện hàng và điều kiện gửi.' : decision.reasonCode === 'NOT_COVERED' ? 'Chưa có vùng phục vụ đã công bố cho tuyến này.' : decision.reasonCode === 'TARIFF_NOT_PUBLISHED' ? 'Đã có cấu hình tuyến nhưng chưa có bảng giá được công bố.' : 'Cấu hình mạng lưới hiện chưa đáp ứng tuyến này.'}</p></div><img alt="" src={decision.quoteEligible ? '/media/argo/van.svg' : '/media/argo/parcel.png'} /></section>}
    {stations && <section aria-label="Kết quả điểm phục vụ"><h4>{applied?.area || 'Tất cả khu vực'} · {applied?.service || 'Tất cả dịch vụ'}</h4>{stations.items.length ? <div className="pc-stations">{stations.items.map(site => <details key={site.id}>
        <summary><strong>{site.name}</strong><span>{site.locationText}</span><span>{site.code}</span></summary>
        <div className="pc-pair">
          <section><h3>Thông tin điểm gửi</h3><p>{site.type} · {site.locationText} · {site.areaCode}</p><p>Múi giờ: {site.timezone}</p></section>
          <section><h3>Giờ nhận hàng</h3>{Object.entries(site.operatingHours).map(([day, hours]) => <div key={day} className="pc-row"><span>{days[day]}</span>{hours.join(', ') || 'Không mở'}</div>)}</section>
        </div>
      </details>)}</div> : <p>Chưa có điểm đang hoạt động trong vùng phục vụ đã công bố phù hợp.</p>}<nav aria-label="Phân trang điểm phục vụ"><button className="pn-secondary" disabled={busy || index === 0} onClick={() => { void lookup('stations', cursors[index - 1], index - 1, false); }}>Điểm trước</button><button className="pn-secondary" disabled={busy || !stations.nextCursor} onClick={() => { setCursors(values => [...values.slice(0, index + 1), stations.nextCursor!]);void lookup('stations', stations.nextCursor!, index + 1, false); }}>Điểm tiếp</button></nav></section>}
  </section>;
}

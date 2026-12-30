import { useEffect, useRef, useState } from 'react';
import { publicNetwork } from '../customer/public-network';
import { serviceLabel } from '../customer/pilot-locations';
import { AdminSessionError } from './session';
import PickupCalendar from './PickupCalendar';
import type { PickupDay } from './network-data';
import type { Site } from './CarrierSites';
import { locationChecks, pickupCheck, routeChecks } from './site-readiness';
import type { Check, Inspection } from './site-readiness';

const status = { READY: 'Sẵn sàng', BLOCKED: 'Bị chặn', MISSING: 'Còn thiếu', UNKNOWN: 'Chưa xác minh' };

type Props = { site: Site; sites: Site[]; readSite: (id: string) => Promise<Site>; denied: () => void };

export default function SiteReadiness({ site, sites, readSite, denied }: Props) {
  const [selected, setSelected] = useState(site.outgoing[0]?.id);
  const [inspection, setInspection] = useState<Inspection>();
  const [day, setDay] = useState<PickupDay>();
  const [busy, setBusy] = useState(false), [problem, setProblem] = useState('');
  const [stale, setStale] = useState(false);
  const active = useRef(true);
  useEffect(() => { active.current = true; return () => { active.current = false; }; }, []);
  if (stale) return <section className="ap-network-editor" aria-label="Điều kiện vận hành">
    <p role="alert">Cấu hình đã thay đổi. Mở lại chi tiết điểm trước khi kiểm tra.</p>
  </section>;
  const link = site.outgoing.find(item => item.id === selected);
  const station = site.type === 'STATION';
  const calendar = station && import.meta.env.VITE_PICKUP_CALENDAR === '1' && site.state === 'ACTIVE'
    && site.capabilities.includes('SITE_READ');
  const rows: Check[] = [...locationChecks(site), ...routeChecks(site, link, inspection)];
  if (station) {
    const pickup = pickupCheck(site, link, day, Date.now());
    if (!calendar && pickup.state === 'UNKNOWN') pickup.note = 'Lịch lấy hàng chưa được bật trong phiên này.';
    rows.push(pickup);
  }
  rows.push({ title: 'Nhân sự và quyền tại điểm', state: 'UNKNOWN', note: station
    ? 'Đối chiếu quyền tiếp nhận, phân loại và điều phối trong phiên Identity.'
    : 'Đối chiếu quyền nhận liên trạm, phân loại và bàn giao trong phiên Identity.' });

  async function inspect() {
    if (!link || busy) return;
    setBusy(true); setProblem(''); setInspection(undefined);
    try {
      const destination = await readSite(link.toSiteId);
      if (!active.current) return;
      const coverage = await publicNetwork.coverage(site.areaCode, destination.areaCode, link.serviceCode).catch(() => undefined);
      if (!active.current) return;
      const current = await readSite(site.id);
      if (!active.current) return;
      if (site.version !== current.version || !current.outgoing.some(row => row.id === link.id && row.version === link.version
          && row.serviceCode === link.serviceCode && row.toSiteId === link.toSiteId && row.datasetVersion === link.datasetVersion)) {
        setStale(true);
        return;
      }
      setInspection({ destination, coverage });
      if (!coverage) setProblem('Chưa đọc được vùng phục vụ hoặc bảng giá. Hãy thử kiểm tra lại.');
    } catch (error) {
      if (active.current && error instanceof AdminSessionError && ['ACCESS_DENIED', 'SESSION_INVALID'].includes(error.code)) {
        denied(); return;
      }
      setProblem('Chưa xác minh được cấu hình tuyến. Hãy thử kiểm tra lại.');
    } finally { setBusy(false); }
  }

  return <>
    <section className="ap-network-editor ap-readiness" aria-label="Điều kiện vận hành">
      <h4>Điều kiện vận hành</h4>
      {link && <div className="ap-filters">
        <label>Tuyến cần kiểm tra
          <select value={selected} disabled={busy} onChange={event => { setSelected(event.target.value); setInspection(undefined); setProblem(''); }}>
            {site.outgoing.map((item, index) => <option key={item.id} value={item.id}>
              {index + 1}. {serviceLabel(item.serviceCode)} → {inspection?.destination.id === item.toSiteId
                ? inspection.destination.name : sites.find(s => s.id === item.toSiteId)?.name ?? item.toSiteId}
            </option>)}
          </select>
        </label>
        <button type="button" className="ap-secondary" disabled={busy} onClick={() => void inspect()}>Kiểm tra tuyến</button>
      </div>}
      {busy && <p role="status">Đang đối chiếu điểm đến, vùng và giá…</p>}
      {problem && <p role="alert">{problem}</p>}
      <dl aria-live="polite">
        {rows.map(row => <div key={row.title}>
          <dt>{row.title}</dt>
          <dd><span data-state={row.state} className="ap-site-state">{status[row.state]}</span></dd>
          <dd>{row.note}</dd>
        </div>)}
      </dl>
      <nav aria-label="Mở cấu hình liên quan">
        <a href="#network-editor">Cấu hình mạng lưới</a>
        {calendar && <a href="#pickup-calendar">Xem lịch lấy hàng</a>}
        <a href="/finance/pricing" target="_blank" rel="noopener noreferrer">Bảng giá ↗</a>
        <a href="/admin/login?context=identity" target="_blank" rel="noopener noreferrer">Nhân sự và quyền ↗</a>
      </nav>
    </section>
    {calendar && <PickupCalendar station={site} day={day} setDay={setDay} denied={denied} />}
  </>;
}

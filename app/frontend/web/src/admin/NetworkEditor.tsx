import { useEffect, useId, useRef, useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import NetworkCoverage from './NetworkCoverage';
import { identityUuid } from './identity-data';
import { operatingDays as days, validDailyHours, networkProblem, parseNetworkHistory, parseNetworkReceipt, siteCapabilityCodes } from './network-data';
import type { LinkVersion, NetworkHistory, NetworkWrite, SiteCapability, SiteVersion } from './network-data';

const capabilityNames: Record<SiteCapability, string> = {
  SITE_READ: 'đọc địa điểm',
  STATION_INTAKE: 'tiếp nhận tại Station',
  LINEHAUL_RECEIVING: 'tiếp nhận đường dài',
};
const localTime = (value: number) => new Date(value - new Date(value).getTimezoneOffset() * 60000).toISOString().slice(0, 19);
const dateText = (value: string) => new Date(value).toLocaleString('vi-VN');
const codeOf = (error: unknown) => error instanceof AdminSessionError ? error.code : 'SERVICE_UNAVAILABLE';

/** Configuration only. Pending non-secret commands stay in the private session's memory across SPA navigation. */
export default function NetworkEditor({ selectedId, sites, outgoing, changed }: {
  selectedId?: string; sites: { id: string; name: string; code: string }[];
  outgoing: { id: string; toSiteId: string; serviceCode: string }[]; changed: () => void;
}) {
  const [kind, setKind] = useState<'site' | 'link' | 'coverage'>(() => adminSession.pendingNetwork()?.kind ?? 'site'), [target, setTarget] = useState<string>(), [history, setHistory] = useState<NetworkHistory>(), [historyId, setHistoryId] = useState(''), [historyBefore, setHistoryBefore] = useState<number>();
  const [editing, setEditing] = useState<{ id?: string; version?: number; capabilities?: SiteCapability[] }>(), [pending, setPending] = useState<NetworkWrite | undefined>(() => adminSession.pendingNetwork());
  const [coverageRevision, setCoverageRevision] = useState(0), [coverageTarget, setCoverageTarget] = useState<string>();
  const [busy, setBusy] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [siteType, setSiteType] = useState<'STATION' | 'HUB'>('STATION'), [code, setCode] = useState(''), [name, setName] = useState(''), [location, setLocation] = useState(''), [area, setArea] = useState(''), [zone, setZone] = useState('Asia/Ho_Chi_Minh');
  const [latitude, setLatitude] = useState(''), [longitude, setLongitude] = useState(''), [hours, setHours] = useState<Record<string, string>>({}), [siteRead, setSiteRead] = useState(true), [intake, setIntake] = useState(false), [receiving, setReceiving] = useState(false), [state, setState] = useState('ACTIVE');
  const [from, setFrom] = useState(''), [to, setTo] = useState(''), [service, setService] = useState(''), [dataset, setDataset] = useState(''), [dropOff, setDropOff] = useState('');
  const [effectiveFrom, setEffectiveFrom] = useState(() => localTime(Date.now() + 300000)), [effectiveTo, setEffectiveTo] = useState(''), [reason, setReason] = useState(''), [confirmed, setConfirmed] = useState(false);
  const active = useRef(true), generation = useRef(0), running = useRef(false), locked = busy || !!pending, writable = adminSession.hasNetworkWrite();
  const enabledCapabilities: Record<SiteCapability, boolean> = { SITE_READ: siteRead, STATION_INTAKE: siteType === 'STATION' && intake, LINEHAUL_RECEIVING: receiving };
  const selectedCapabilities = siteCapabilityCodes.filter(capability => enabledCapabilities[capability]);
  const impactId = useId();
  const optionsId = useId();
  const editTitle = useRef<HTMLHeadingElement>(null);
  useEffect(() => { if (editing) editTitle.current?.focus(); }, [editing]);
  const hoursByDay = Object.fromEntries(Object.entries(hours).filter(([, value]) => value.trim()).map(([day, value]) => [day, value.split(',').map(time => time.trim())]));
  const invalidHours = Object.keys(hoursByDay).filter(day => !validDailyHours(hoursByDay[day]));
  const invalidLink = kind === 'link' && (!identityUuid(from) || !identityUuid(to) || from === to);
  const removed = editing?.capabilities?.filter(capability => !selectedCapabilities.includes(capability)) ?? [];
  const destructive = kind === 'site' && (state === 'INACTIVE' || removed.length > 0);
  const id = target ?? (kind === 'site' ? selectedId : undefined) ?? '';
  useEffect(() => { const epoch = generation;active.current = true;return () => { active.current = false;epoch.current++; }; }, []);
  useEffect(() => { if (!locked) return;const warn = (event: BeforeUnloadEvent) => event.preventDefault();window.addEventListener('beforeunload', warn);return () => window.removeEventListener('beforeunload', warn); }, [locked]);
  async function load(targetId: string, before?: number) {
    if (kind === 'coverage') return;
    if (running.current) return;const epoch = ++generation.current;setBusy(true);setHistory(undefined);setError('');setEditing(undefined);
    try { const value = await adminSession.networkRead(kind, targetId, value => parseNetworkHistory(value, kind, targetId, before), before);if (active.current && generation.current === epoch) { setHistory(value);setHistoryId(targetId);setHistoryBefore(before); } }
    catch (failure) { if (active.current && generation.current === epoch) setError(codeOf(failure)); }
    finally { if (active.current && generation.current === epoch) setBusy(false); }
  }
  function start(value?: SiteVersion | LinkVersion) {
    if (kind === 'coverage') return;
    setError('');setNotice('');setReason('');setConfirmed(false);setEffectiveFrom(localTime(Math.max(Date.now() + 300000, value ? Date.parse(value.configuration.effectiveFrom) + 60000 : 0)));setEffectiveTo('');setEditing(value ? { id: value.id, version: value.version, ...('code' in value ? { capabilities: value.configuration.capabilities } : {}) } : {});
    if (kind === 'site') {
      const site = value as SiteVersion | undefined, config = site?.configuration;
      setCode(site?.code ?? '');setSiteType(site?.type ?? 'STATION');setName(config?.name ?? '');setLocation(config?.locationText ?? '');setArea(config?.areaCode ?? '');setZone(config?.timezone ?? 'Asia/Ho_Chi_Minh');setLatitude(config?.latitude == null ? '' : String(config.latitude));setLongitude(config?.longitude == null ? '' : String(config.longitude));setHours(Object.fromEntries(Object.entries(config?.operatingHours ?? {}).map(([day, times]) => [day, times.join(', ')])));setSiteRead(config?.capabilities.includes('SITE_READ') ?? true);setIntake(config?.capabilities.includes('STATION_INTAKE') ?? false);setReceiving(config?.capabilities.includes('LINEHAUL_RECEIVING') ?? false);setState(config?.state ?? 'ACTIVE');
    } else { const config = (value as LinkVersion | undefined)?.configuration;setFrom(config?.fromSiteId ?? selectedId ?? '');setTo(config?.toSiteId ?? '');setService(config?.serviceCode ?? '');setDataset(config?.datasetVersion ?? '');setArea(config?.areaCode ?? '');setDropOff(config?.dropOffCode ?? ''); }
  }
  async function finish(command: NetworkWrite, targetId: string) {
    adminSession.resolveNetwork(command.key);setPending(undefined);setEditing(undefined);setHistory(undefined);setTarget(targetId);setNotice('Đã ghi nhận phiên bản. Mã yêu cầu: ' + command.key);if (command.kind === 'coverage') { setCoverageTarget(targetId);setCoverageRevision(value => value + 1); } else changed();
  }
  async function send(command: NetworkWrite) {
    if (running.current) return;running.current = true;setBusy(true);setError('');setNotice('');setPending(command);
    try { const receipt = await adminSession.networkWrite(command, value => parseNetworkReceipt(value, command));if (active.current) await finish(command, receipt.targetId); }
    catch (failure) { if (active.current) { const code = codeOf(failure);setError(code);if (!['OUTCOME_UNKNOWN', 'SESSION_INVALID'].includes(code)) setPending(undefined);if (['ACCESS_DENIED', 'SESSION_INVALID'].includes(code)) { setHistory(undefined);setEditing(undefined); } } }
    finally { running.current = false;if (active.current) setBusy(false); }
  }
  async function inspect() {
    if (!pending || running.current) return;const command = pending;running.current = true;setBusy(true);setError('');
    try { const receipt = await adminSession.networkRead('receipt', command.key, value => parseNetworkReceipt(value, command));if (active.current) await finish(command, receipt.targetId); }
    catch (failure) { if (active.current) { const code = codeOf(failure);setError(code);if (['ACCESS_DENIED', 'SESSION_INVALID'].includes(code)) { setHistory(undefined);setEditing(undefined); } } }
    finally { running.current = false;if (active.current) setBusy(false); }
  }
  function submit() {
    try {
      if (kind === 'coverage' || !editing || !reason.trim() || invalidLink || kind === 'site' && invalidHours.length) throw new AdminSessionError('VALIDATION_FAILED');
      const start = new Date(effectiveFrom).toISOString(), end = effectiveTo ? new Date(effectiveTo).toISOString() : null;
      if (Date.parse(start) <= Date.now() || end && Date.parse(end) <= Date.parse(start) || (destructive && !confirmed)) throw new AdminSessionError('VALIDATION_FAILED');
      const body = kind === 'site' ? { ...(editing.id ? {} : { code, type: siteType }), name, locationText: location, areaCode: area, latitude: latitude === '' ? null : Number(latitude), longitude: longitude === '' ? null : Number(longitude), timezone: zone, operatingHours: hoursByDay, capabilities: selectedCapabilities, state, effectiveFrom: start, effectiveTo: end, reason } : { fromSiteId: from, toSiteId: to, serviceCode: service, datasetVersion: dataset, areaCode: area, dropOffCode: dropOff, effectiveFrom: start, effectiveTo: end, reason };
      void send({ kind, key: crypto.randomUUID(), ...(editing.id ? { target: editing.id, version: editing.version } : {}), body });
    } catch { setError('VALIDATION_FAILED'); }
  }
  return <section id="network-editor" tabIndex={-1} aria-label="Cấu hình và lịch sử mạng lưới" className="ap-panel ap-network-editor">
    <div className="ap-editor-heading"><h3>Cấu hình và lịch sử</h3>{writable && kind !== 'coverage' && !editing && <button className="ap-primary" disabled={locked} onClick={() => start()}>{kind === 'site' ? 'Tạo điểm' : 'Tạo liên kết'}</button>}</div>
    <datalist id={optionsId}>{sites.map(site => <option key={site.id} value={site.id}>{site.code} · {site.name}</option>)}</datalist>
    <datalist id={optionsId + '-links'}>{outgoing.map(link => <option key={link.id} value={link.id}>{link.serviceCode} → {sites.find(site => site.id === link.toSiteId)?.code ?? link.toSiteId}</option>)}</datalist>
    {error && <p role="alert" data-error-code={error}>{networkProblem(error)}</p>}{notice && <p role="status">{notice}</p>}{busy && <p role="status">Đang xử lý yêu cầu mạng lưới…</p>}
    {pending && <section aria-label="Yêu cầu mạng lưới chưa xác nhận"><h4>Chưa xác định kết quả</h4><p>Mã yêu cầu: {pending.key}</p><p>{pending.kind === 'site' ? 'Địa điểm' : pending.kind === 'link' ? 'Liên kết' : 'Vùng phục vụ'} · {pending.target ?? 'Tạo mới'}</p><p>Giữ mã này nếu cần đăng nhập lại. Chỉ thử lại cùng nội dung và mã yêu cầu đang giữ.</p><button className="ap-secondary" disabled={busy || !writable} onClick={() => { void inspect(); }}>Kiểm tra kết quả</button><button className="ap-secondary" disabled={busy || !writable} onClick={() => { void send(pending); }}>Thử lại cùng yêu cầu</button></section>}
    <form className="ap-filters" onSubmit={event => { event.preventDefault();void load(id); }}><fieldset disabled={locked}><label>Loại cấu hình<select aria-label="Loại cấu hình" value={kind} onChange={event => { generation.current++;setKind(event.target.value as 'site' | 'link' | 'coverage');setTarget(undefined);setHistory(undefined);setEditing(undefined);setError(''); }}><option value="site">Địa điểm</option><option value="link">Liên kết</option><option value="coverage">Vùng phục vụ</option></select></label>{kind !== 'coverage' && <label>Mã định danh cấu hình<input required list={kind === 'site' ? optionsId : optionsId + '-links'} value={id} onChange={event => setTarget(event.target.value)} placeholder="UUID từ chi tiết hoặc kết quả tạo" /></label>}{kind !== 'coverage' && <button className="ap-secondary" disabled={!identityUuid(id)}>Đọc lịch sử</button>}</fieldset></form>

    {history && <section aria-label="Lịch sử cấu hình"><h4>{historyId}</h4>{history.items.map((item, index) => <article key={item.version}><h5>Phiên bản {item.version}{'code' in item ? ' · ' + item.code : ''}</h5><p>Hiệu lực: {dateText(item.configuration.effectiveFrom)} → {item.configuration.effectiveTo ? dateText(item.configuration.effectiveTo) : 'Không ấn định kết thúc'}</p>{'name' in item.configuration ? <p>{item.configuration.name} · {item.configuration.locationText} · {item.configuration.state}</p> : <p>{item.configuration.fromSiteId} → {item.configuration.toSiteId} · {item.configuration.serviceCode}</p>}{writable && historyBefore === undefined && index === 0 && <button className="ap-secondary" disabled={locked} onClick={() => start(item)}>Tạo phiên bản từ cấu hình này</button>}</article>)}{history.nextBeforeVersion && <button className="ap-secondary" disabled={locked} onClick={() => { void load(historyId, history.nextBeforeVersion!); }}>Các phiên bản trước</button>}</section>}
    {editing && writable && kind !== 'coverage' && <div className="ap-network-columns"><form aria-label="Chỉnh sửa cấu hình mạng lưới" onSubmit={event => { event.preventDefault();submit(); }}><h4 ref={editTitle} tabIndex={-1}>{editing.id ? 'Phiên bản tiếp theo của ' + editing.id : kind === 'site' ? 'Địa điểm mới' : 'Liên kết mới'}</h4><fieldset disabled={locked} onChange={() => setConfirmed(false)}>
      <legend>{kind === 'site' ? 'Thông tin địa điểm' : 'Tuyến và dịch vụ'}</legend>
      {kind === 'site' && siteType === 'STATION' && !editing.id && <p>
        Để nhận đơn gửi tại quầy, dùng mã điểm gửi còn trống trong danh mục. Mã điểm không thể đổi sau khi lưu.
        Kiểm tra tuyến, vùng phục vụ và bảng giá trước khi nhận đơn. Lịch lấy hàng cần được thiết lập riêng.
      </p>}
      {kind === 'site' ? <><label>Mã điểm<input required pattern="[A-Z0-9][A-Z0-9-]{0,31}" maxLength={32} value={code} disabled={!!editing.id} onChange={event => setCode(event.target.value)} /></label><label>Loại địa điểm<select aria-label="Loại địa điểm" value={siteType} disabled={!!editing.id} onChange={event => { setSiteType(event.target.value as 'STATION' | 'HUB');setIntake(false); }}><option>STATION</option><option>HUB</option></select></label><label>Tên địa điểm<input required maxLength={120} value={name} onChange={event => setName(event.target.value)} /></label><label>Địa chỉ công khai<textarea required maxLength={500} value={location} onChange={event => setLocation(event.target.value)} /></label><label>Múi giờ IANA<input required maxLength={64} value={zone} onChange={event => setZone(event.target.value)} /></label><label>Vĩ độ<input type="number" step="any" min={-90} max={90} value={latitude} onChange={event => setLatitude(event.target.value)} required={longitude !== ''} /></label><label>Kinh độ<input type="number" step="any" min={-180} max={180} value={longitude} onChange={event => setLongitude(event.target.value)} required={latitude !== ''} /></label><fieldset><legend>Giờ hoạt động</legend><p>Nhập HH:mm-HH:mm; tối đa hai khoảng mỗi ngày, ngăn bằng dấu phẩy. Để trống ngày không mở.</p>{Object.entries(days).map(([day, label]) => <label key={day}>{label}<input aria-invalid={invalidHours.includes(day)} maxLength={25} placeholder="08:00-17:00" value={hours[day] ?? ''} onChange={event => setHours({ ...hours, [day]: event.target.value })} /></label>)}
        {invalidHours.length > 0 && <p role="alert">Mỗi khoảng cần giờ mở trước giờ đóng. Nhập tối đa hai khoảng theo thứ tự, không chồng lấn.</p>}
      </fieldset>
      <fieldset><legend>Chức năng tại điểm</legend>
      <label><input type="checkbox" checked={siteRead} onChange={event => setSiteRead(event.target.checked)} />Cho phép đọc địa điểm</label>{siteType === 'STATION' && <label><input type="checkbox" checked={intake} onChange={event => setIntake(event.target.checked)} />Cho phép tiếp nhận tại Station</label>}<label><input type="checkbox" checked={receiving} onChange={event => setReceiving(event.target.checked)} />Cho phép tiếp nhận đường dài</label></fieldset>
      <label>Trạng thái cấu hình<select aria-label="Trạng thái cấu hình" value={state} onChange={event => setState(event.target.value)}><option value="ACTIVE">Hoạt động</option><option value="INACTIVE">Ngừng hoạt động</option></select></label></> : <><label>Địa điểm đi<input list={optionsId} required value={from} disabled={!!editing.id} onChange={event => setFrom(event.target.value)} /></label><label>Địa điểm đến<input list={optionsId} required value={to} disabled={!!editing.id} onChange={event => setTo(event.target.value)} /></label><label>Mã dịch vụ<input required maxLength={32} value={service} onChange={event => setService(event.target.value)} /></label><label>Phiên bản danh mục vùng<input required maxLength={64} value={dataset} onChange={event => setDataset(event.target.value)} /></label><label>Mã điểm gửi trong danh mục<input required maxLength={32} value={dropOff} onChange={event => setDropOff(event.target.value)} /></label></>}
      <fieldset><legend>Phạm vi và hiệu lực</legend>
      <label>Vùng cấu hình<input required pattern="[A-Z0-9-]{1,32}" maxLength={32} value={area} onChange={event => setArea(event.target.value)} /></label><label>Bắt đầu hiệu lực<input required type="datetime-local" step="1" value={effectiveFrom} onChange={event => setEffectiveFrom(event.target.value)} /></label><label>Kết thúc hiệu lực<input type="datetime-local" step="1" value={effectiveTo} onChange={event => setEffectiveTo(event.target.value)} /></label><label>Lý do thay đổi<textarea required maxLength={500} value={reason} onChange={event => setReason(event.target.value)} /></label>
      </fieldset>
    </fieldset>
    <p>Mốc hiệu lực theo giờ thiết bị · {Intl.DateTimeFormat().resolvedOptions().timeZone}</p>
    {invalidLink && from && to && <p role="alert">Chọn hai mã địa điểm UUID hợp lệ và khác nhau.</p>}
    {destructive && <div className="ap-network-impact">
      <p id={impactId} role="status">
        <strong>{code}</strong>
        {state === 'INACTIVE' && ' sẽ ngừng hoạt động.'}
        {removed.length > 0 && <> Tắt chức năng {removed.map(capability => capabilityNames[capability]).join(', ')}.</>}
      </p>
      <label><input type="checkbox" checked={confirmed} disabled={locked} required aria-describedby={impactId}
        onChange={event => setConfirmed(event.target.checked)} />Tôi đã kiểm tra ảnh hưởng của cấu hình. Hệ thống sẽ chặn thay đổi nếu còn công việc đang mở.</label>
    </div>}
    <button className="ap-primary" disabled={locked || invalidLink || kind === 'site' && invalidHours.length > 0}>Lưu phiên bản</button><button className="ap-secondary" type="button" disabled={locked} onClick={() => setEditing(undefined)}>Hủy chỉnh sửa</button></form>
      <aside><h4>Phạm vi cấu hình</h4><p>Phiên bản mới áp dụng theo thời điểm hiệu lực. Liên kết cấu hình không xác nhận vận chuyển hoặc bàn giao hàng.</p>
        <dl className="ap-org-facts"><dt>Loại</dt><dd>{kind === 'site' ? 'Địa điểm' : 'Liên kết'}</dd>
          {kind === 'site' ? <><dt>Mã điểm</dt><dd>{code || 'Chưa nhập'}</dd></> :
            <><dt>Điểm đi</dt><dd>{sites.find(site => site.id === from)?.code || from || 'Chưa chọn'}</dd>
              <dt>Điểm đến</dt><dd>{sites.find(site => site.id === to)?.code || to || 'Chưa chọn'}</dd></>}
          <dt>Trạng thái</dt><dd>{state === 'ACTIVE' ? 'Hoạt động' : 'Ngừng hoạt động'}</dd>
        </dl>
      </aside>
    </div>}
    {kind === 'coverage' && <NetworkCoverage writable={writable} locked={locked} revision={coverageRevision} lastTarget={coverageTarget} send={command => { void send(command); }} />}
  </section>;
}

import { initialSite } from './operations-access';
import { useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import { roadServices, routeName } from './pilot-locations';
import type { Station, StationView, CarrierStationView, Subject, StationMeasurement } from './client';
import type { IntakeHistory, IntakeReceiptDetail } from './station-history';
import { PublicBrand } from './PublicWebsite';
import { PrivateLabel } from './ShipmentHandling';
import './station.css';

type StationRead = StationView | CarrierStationView;
const cargoId = (v: StationRead) => 'shipment' in v.cargo ? v.cargo.shipment.id : v.cargo.shipmentId;
export type StationOperationsClient = Pick<typeof customerClient, 'scanStationParcel' | 'stationReceipt' | 'downloadPilotLabel' | 'logout'> & {
  listStations(): Promise<{ code: string }[]>;
  lookupStationParcel(code: string, barcode: string): Promise<StationRead>;
  readStationShipment(code: string, id: string): Promise<StationRead>;
  readStationHistory?(code: string, id: string): Promise<IntakeHistory>;
  acceptStationShipment(code: string, id: string, scans: string[], version: number, key: string, measurements?: StationMeasurement[]): Promise<StationRead>;
};
type Pending = { operation: 'SCAN' | 'ACCEPT'; key: string; station: string; shipmentId: string };
type IntakeReceipt = Awaited<ReturnType<StationOperationsClient['stationReceipt']>>;
async function readHistory(client: StationOperationsClient, code: string, view: StationRead) {
  if (!client.readStationHistory) return undefined;
  const h = await client.readStationHistory(code, cargoId(view));
  if (h.shipmentId !== cargoId(view) || h.stationCode !== code) throw new CustomerApiError('RESPONSE_INVALID');
  const a = h.acceptance;
  if (a && (view.cargo.handling.state !== 'AT_STATION' || a.parcels.length !== view.cargo.handling.parcels.length || !a.parcels.every(p => view.cargo.handling.parcels.some(v => v.parcelId === p.parcelId) && view.scans.some(s => s.id === p.scanId && s.parcelId === p.parcelId)))) throw new CustomerApiError('RESPONSE_INVALID');
  return a ?? undefined;
}
function failure(e: unknown) {
  if (e instanceof CustomerApiError) {
    if (e.code === 'INSPECTION_MISMATCH') return 'Số đo làm thay đổi nấc cước hoặc vượt giới hạn. Dừng tiếp nhận và đối chiếu lại với người gửi.';
    if (e.status === 401) return 'Phiên Operations đã hết hiệu lực. Đăng nhập lại để kiểm tra dữ liệu đã lưu.';
    if (e.status === 403) return 'Quyền Station không còn hiệu lực. Không thể tiếp tục tác nghiệp.';
    if (e.status === 404) return 'Không tìm thấy kiện thuộc điểm tiếp nhận được phân công.';
    if ([409, 412].includes(e.status ?? 0)) return 'Dữ liệu hoặc trạng thái đã thay đổi. Đọc lại dữ liệu đã lưu và đối chiếu đủ kiện trước khi tiếp nhận.';
  }
  return 'Yêu cầu chưa hoàn tất. Không coi đây là tiếp nhận thành công.';
}
export default function StationOperations({ subject, client = customerClient, embedded = false }: { subject: Pick<Subject, 'displayName'>; client?: StationOperationsClient; embedded?: boolean }) {
  const [stations, setStations] = useState<Pick<Station, 'code'>[]>(), [station, setStation] = useState(''), [barcode, setBarcode] = useState(''), [view, setView] = useState<StationRead>(), [error, setError] = useState(''), [working, setWorking] = useState(false), [unknown, setUnknown] = useState(false), [matched, setMatched] = useState(false), [success, setSuccess] = useState(''), [revision, setRevision] = useState(0);
  const [, setSearchParams] = useSearchParams();
  const measurementsForm = useRef<HTMLFormElement>(null);
  const [needsRefresh, setNeedsRefresh] = useState(false);
  const [receipt, setReceipt] = useState<IntakeReceipt>();
  const [checkingReceipt, setCheckingReceipt] = useState<string>();
  const [detail, setDetail] = useState<IntakeReceiptDetail>();
  const [loggingOut, setLoggingOut] = useState(false);
  const busy = working || loggingOut;
  const pending = useRef<Pending | undefined>(undefined), running = useRef(false), field = useRef<HTMLInputElement>(null);
  useEffect(() => {
    let active = true;
    const query = new URLSearchParams(window.location.search), requestedStation = query.get('station'), requestedShipment = query.get('shipment');
    client.listStations().then(async v => {
      if (!active) return;
      setStations(v);setNeedsRefresh(false);setView(undefined);setMatched(false);setReceipt(undefined);setDetail(undefined);setError('');setWorking(false);
      const selected = requestedStation && v.some(s => s.code === requestedStation) ? requestedStation : embedded ? initialSite(v) : v[0]?.code ?? '';
      setStation(selected);
      if (!requestedStation && !requestedShipment) return;
      if (query.getAll('station').length !== 1 || query.getAll('shipment').length !== 1 || !requestedStation || !v.some(s => s.code === requestedStation) || !requestedShipment || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(requestedShipment) || requestedShipment === '00000000-0000-0000-0000-000000000000') {
        setError('Không thể đọc lần tiếp nhận này. Kiểm tra mã vận đơn và phân công Station hiện hành.');return;
      }
      setWorking(true);
      try { const actual = await client.readStationShipment(requestedStation, requestedShipment);const saved = await readHistory(client, requestedStation, actual);if (active) { setView(actual);setDetail(saved);setReceipt(saved?.receipt);setSuccess('Đã đọc lại dữ liệu tiếp nhận đã lưu.'); } }
      catch (e) { if (active) setError(failure(e)); }
      finally { if (active) setWorking(false); }
    }).catch(e => { if (active) { setView(undefined);setMatched(false);setReceipt(undefined);setDetail(undefined);setWorking(false);setError(e instanceof CustomerApiError && e.status === 403 ? 'Bạn chưa có permission và phân công Station hiện hành. Tài khoản cá nhân không tự có quyền Carrier.' : 'Không thể tải ngữ cảnh Station. Hãy kiểm tra phiên và thử lại.'); } });
    return () => { active = false; };
  }, [revision, client, embedded]);
  function remember(code: string, id?: string) {
    // Navigation hints only. Current site admission and source reads still authorize every reload.
    setSearchParams(id ? { station: code, shipment: id } : {}, { replace: true });
  }
  function invalidateView(e: unknown) {
    if (e instanceof CustomerApiError && [409, 412].includes(e.status ?? 0) && (view || pending.current)) {
      setMatched(false);
      setNeedsRefresh(true);
    }
    if (e instanceof CustomerApiError && [401, 403, 404].includes(e.status ?? 0)) { setView(undefined);setMatched(false);setReceipt(undefined);setDetail(undefined); }
  }
  function uncertain(e: unknown) { return e instanceof CustomerApiError && (['OUTCOME_UNKNOWN', 'NETWORK_UNAVAILABLE', 'RESPONSE_INVALID'].includes(e.code) || e.status === 503); }
  async function scan() {
    if (!station || running.current || unknown || (needsRefresh && view)) return;running.current = true;setWorking(true);setError('');setSuccess('');
    try { const supplied = barcode.trim(), lookup = /^AP-SIM-[a-f0-9]{32}$/.test(supplied), raw = supplied.slice(7);
      const found = lookup ? await client.readStationShipment(station, [raw.slice(0, 8), raw.slice(8, 12), raw.slice(12, 16), raw.slice(16, 20), raw.slice(20)].join('-')) : await client.lookupStationParcel(station, supplied);
      if (!lookup && view && view.cargo.handling.state !== 'AT_STATION' && cargoId(found) !== cargoId(view)) { setMatched(false);setError('Kiện không thuộc vận đơn đang đối chiếu. Kiểm tra mã kiện hoặc chọn tra cứu vận đơn khác.');return; }
      setView(found);setMatched(false);setReceipt(undefined);setDetail(undefined);remember(station, cargoId(found));
      if (found.cargo.handling.state === 'AT_STATION') { const saved = await readHistory(client, station, found);setDetail(saved);setReceipt(saved?.receipt);setSuccess('Vận đơn đã được tiếp nhận; không ghi scan mới.');return; }
      if (lookup) { setBarcode('');setSuccess('Đã tra cứu vận đơn. Scan từng mã kiện để đối chiếu; tra cứu không xác nhận đã scan.');field.current?.focus();return; }
      if (found.scans.some(s => s.barcode === supplied)) { setBarcode('');setSuccess('Kiện này đã được scan trong ngữ cảnh của bạn. Tiến độ giữ nguyên; không ghi scan trùng.');field.current?.focus();return; }
      pending.current = { operation: 'SCAN', key: crypto.randomUUID(), station, shipmentId: cargoId(found) };await client.scanStationParcel(station, barcode.trim(), pending.current.key);setView(await client.readStationShipment(station, cargoId(found)));pending.current = undefined;setBarcode('');setSuccess('Đã ghi nhận scan. Chưa xác nhận tiếp nhận.');field.current?.focus();
    } catch (e) { invalidateView(e);setError(failure(e));if (pending.current && uncertain(e)) setUnknown(true);else pending.current = undefined; } finally { running.current = false;setWorking(false); }
  }
  function chooseAnother() {
    if (running.current || busy || unknown) return;
    setNeedsRefresh(false);setView(undefined);setReceipt(undefined);setDetail(undefined);setMatched(false);setBarcode('');setError('');setSuccess('');remember(station);field.current?.focus();
  }
  async function checkAcceptance(code: string, actual: StationRead, result: IntakeReceipt) {
    if (result.operation !== 'ACCEPT' || result.outcome !== 'COMMITTED' ||
        result.shipmentId !== cargoId(actual) || actual.cargo.handling.state !== 'AT_STATION') {
      throw new CustomerApiError('RESPONSE_INVALID');
    }
    if (!client.readStationHistory) return undefined;
    setCheckingReceipt(result.targetId);
    try {
      const saved = await readHistory(client, code, actual);
      if (!saved || saved.receipt.targetId !== result.targetId) throw new CustomerApiError('RESPONSE_INVALID');
      return saved;
    } finally {
      setCheckingReceipt(undefined);
    }
  }
  async function accept() {
    if (!view || !matched || needsRefresh || running.current || unknown) return;
    let measurements: StationMeasurement[] | undefined;
    if ('serviceCode' in view && view.serviceCode) {
      const form = measurementsForm.current;
      if (!form || !form.reportValidity()) return;
      const values = new FormData(form);
      measurements = view.scans.map(({ id }) => ({
        scanId: id, weightGrams: Number(values.get(id + '-g')), lengthMm: Number(values.get(id + '-l')),
        widthMm: Number(values.get(id + '-w')), heightMm: Number(values.get(id + '-h')),
      }));
    }
    running.current = true;setWorking(true);setError('');setSuccess('');pending.current = { operation: 'ACCEPT', key: crypto.randomUUID(), station, shipmentId: cargoId(view) };
    let committed = false;
    try {
      const next = await client.acceptStationShipment(station, cargoId(view), view.scans.map(s => s.id), view.cargo.handling.version, pending.current.key, measurements);setView(next);setMatched(false);committed = true;
      const actualReceipt = await client.stationReceipt(station, pending.current.key);
      const saved = await checkAcceptance(station, next, actualReceipt);
      setDetail(saved);setReceipt(actualReceipt);pending.current = undefined;
      setSuccess('Đã tiếp nhận đủ kiện và xác nhận biên nhận đã lưu. Nghĩa vụ vẫn UNPAID.');
    }
    catch (e) { invalidateView(e);setError(committed ? 'Đã lưu lượt tiếp nhận nhưng chưa đối chiếu được biên nhận. Kiểm tra kết quả đã lưu trước khi tiếp tục.' : failure(e));if (committed || uncertain(e)) setUnknown(true);else pending.current = undefined; } finally { running.current = false;setWorking(false); }
  }
  async function logout() {
    if (running.current || busy) return;
    running.current = true; setWorking(true); setLoggingOut(true); setError('');
    try { await client.logout(); }
    catch { setError('Chưa xác nhận đăng xuất. Vui lòng thử lại.'); }
    finally { running.current = false; setWorking(false); setLoggingOut(false); }
  }
  async function resolve() {
    if (!pending.current || running.current) return;running.current = true;setWorking(true);setError('');const command = pending.current;
    try { const actualReceipt = await client.stationReceipt(command.station, command.key);if (actualReceipt.operation !== command.operation || actualReceipt.shipmentId !== command.shipmentId) throw new Error();const actual = await client.readStationShipment(command.station, command.shipmentId);if (command.operation === 'SCAN' && !actual.scans.some(s => s.id === actualReceipt.targetId)) throw new Error();
      const saved = command.operation === 'ACCEPT'
        ? await checkAcceptance(command.station, actual, actualReceipt)
        : await readHistory(client, command.station, actual);
      setView(actual);setDetail(saved);setReceipt(command.operation === 'ACCEPT' ? actualReceipt : undefined);pending.current = undefined;setUnknown(false);setNeedsRefresh(false);setMatched(false);setBarcode('');setSuccess(command.operation === 'ACCEPT' ? 'Đã xác nhận tiếp nhận từ dữ liệu đã commit. UNPAID không thay đổi.' : 'Đã tìm thấy scan đã commit. Chưa xác nhận Carrier tiếp nhận.'); }
    catch (e) { invalidateView(e);setError('Chưa xác nhận được kết quả. Giữ nguyên yêu cầu và kiểm tra lại; không gửi lại Acceptance.'); } finally { running.current = false;setWorking(false); }
  }
  const shipment = view ? ('shipment' in view.cargo ? { id: view.cargo.shipment.id, code: view.cargo.shipment.code, input: view.cargo.shipment.input, route: view.cargo.shipment.quote.route, parcels: view.cargo.shipment.parcels } : { id: view.cargo.shipmentId, code: view.cargo.shipmentCode, input: view.cargo.input, route: view.cargo.route, parcels: view.cargo.parcels }) : undefined;
  const all = !!view && view.cargo.handling.parcels.length === view.scans.length && view.cargo.handling.parcels.every(p => view.scans.some(s => s.parcelId === p.parcelId));
  return <div className={embedded ? 'so-portal' : 'so-portal so-standalone'}>{!embedded && <header className="so-header"><PublicBrand /><strong>Station Operations</strong><span>{subject.displayName}</span><Link to="/personal">Tài khoản cá nhân</Link><button aria-label="Đăng xuất" aria-busy={loggingOut} disabled={busy} onClick={() => { void logout(); }}>{loggingOut ? 'Đang đăng xuất…' : 'Đăng xuất'}</button></header>}<main className="so-main" aria-busy={busy}><div className="so-heading"><div>{!embedded && <p className="pw-eyebrow">ARGOPOST · LOCAL/TEST SIMULATION</p>}<h1 tabIndex={-1}>Tiếp nhận tại Station</h1><p>{embedded ? 'Quét từng kiện và đối chiếu với vận đơn trước khi nhận hàng.' : 'Scan đủ từng kiện, đối chiếu và xác nhận bàn giao. Pickup và thu tiền chưa được mở.'}</p></div>{!embedded && <span className="pw-tag">Station được phân công</span>}</div>
    {error && <div className="cp-notice cp-error" role="alert">{error}{stations && stations.length > 0 && !view && <button className="pw-secondary" disabled={busy || unknown} onClick={() => setRevision(v => v + 1)}>Đọc lại dữ liệu đã lưu</button>}</div>}{success && <p className="cp-notice" role="status">{success}</p>}{!stations ? <div className="pw-panel"><p>{error ? 'Không có quyền tác nghiệp được xác nhận.' : 'Đang kiểm tra phân công Station…'}</p><button className="pw-secondary" onClick={() => setRevision(v => v + 1)}>Kiểm tra lại phân công</button></div> : stations.length === 0 ? <section className="pw-panel"><p role="status">Chưa có Station được phân công còn hiệu lực. Không thể scan hoặc tiếp nhận kiện.</p><button className="pw-secondary" onClick={() => setRevision(v => v + 1)}>Kiểm tra lại phân công</button></section> : <div className="so-desk">
    <div className="so-lookup">
    <section className="pw-panel so-scan"><h2>Quét kiện tại quầy</h2><form onSubmit={e => { e.preventDefault();void scan(); }}><fieldset disabled={busy || unknown || (needsRefresh && !!view)}><label htmlFor="intake-station">Station được phân công</label><select id="intake-station" value={station} onChange={e => { setStation(e.target.value);setNeedsRefresh(false);setView(undefined);setMatched(false);setReceipt(undefined);setDetail(undefined);remember(e.target.value);setBarcode('');setError('');setSuccess(''); }}>{!station && <option value="" disabled>Chọn trạm tiếp nhận</option>}{stations.map(s => <option key={s.code} value={s.code}>{s.code}{!embedded && ' · Drop-off mô phỏng'}</option>)}</select><label htmlFor="intake-barcode">Scan hoặc nhập mã kiện</label><input ref={field} disabled={!station} id="intake-barcode" className="ops-scan-input" autoCapitalize="none" enterKeyHint="go" aria-describedby="intake-code-help" autoComplete="off" spellCheck={false} inputMode="text" pattern="(?:AP-P-|AP-SIM-)[a-f0-9]{32}" required maxLength={39} placeholder="AP-P-… hoặc AP-SIM-…" value={barcode} onChange={e => setBarcode(e.target.value)} /><button className="pw-primary" disabled={!station}>{busy ? 'Đang kiểm tra…' : barcode.trim().startsWith('AP-SIM-') ? 'Tra cứu vận đơn' : 'Scan & đối chiếu kiện'}</button></fieldset></form><p id="intake-code-help">Nhập mã vận đơn AP-SIM để tra cứu hoặc scan từng mã kiện AP-P. Chỉ dữ liệu thuộc Station được phân công được hiển thị. Barcode không chứa thông tin cá nhân.</p></section>
    {checkingReceipt && <p role="status" className="cp-notice">Đã nhận mã biên nhận <code className="sl-code">{checkingReceipt}</code>. Đang đối chiếu lịch sử tiếp nhận và từng kiện. Không gửi lại yêu cầu.</p>}
    {unknown && <section className="pw-panel"><h2>Kết quả chưa xác định</h2><p>Không scan hoặc xác nhận lại khi chưa biết kết quả. Kiểm tra receipt của đúng yêu cầu vừa gửi.</p><button className="pw-secondary" disabled={busy} onClick={() => { void resolve(); }}>Kiểm tra kết quả đã lưu</button></section>}
    </div>
    {!view && !unknown && <aside className="pw-panel so-checkpoints">
      <h2>Đối chiếu khi tiếp nhận</h2>
      <ol>
        <li>Kiểm tra đúng trạm và mã vận đơn.</li>
        <li>Quét đủ từng kiện, đối chiếu hàng hóa, bao bì và cân đo.</li>
        <li>Chỉ xác nhận khi thông tin khớp và đã nhận đủ kiện.</li>
      </ol>
    </aside>}
    {view && shipment && <section className="pw-panel so-intake"><div className="so-heading"><div><h2 className="sl-code">{shipment.code}</h2><p>{routeName(shipment.route.originCode, shipment.route.destinationCode)} · {station}</p></div><span className="pw-tag">{view.cargo.handling.state === 'AT_STATION' ? 'Đã tiếp nhận tại Station' : 'Chưa tiếp nhận'}</span></div><div className="sl-actions"><button className="pw-secondary" disabled={busy || unknown} onClick={() => { setWorking(true);setSuccess('');setRevision(v => v + 1); }}>Đọc lại dữ liệu đã lưu</button><button className="pw-secondary" disabled={busy || unknown} onClick={chooseAnother}>Tra cứu vận đơn khác</button></div><div className="so-contacts"><div><h3>Người gửi · Thông tin đã chốt</h3><p>{shipment.input.sender.name} · {shipment.input.sender.phone}</p></div><div><h3>Người nhận · Thông tin đã chốt</h3><p>{shipment.input.recipient.name} · {shipment.input.recipient.phone}</p></div></div><h3>Kiện hàng trong lần tiếp nhận</h3>
      <progress aria-label="Tiến độ quét trong lần tiếp nhận" max={view.cargo.handling.parcels.length} value={view.scans.length} />
      <p><strong>{view.scans.length}/{view.cargo.handling.parcels.length} kiện đã scan trong ngữ cảnh của bạn</strong> · UNPAID · Không thu tiền</p><div className="so-parcels">{view.cargo.handling.parcels.map(p => { const facts = shipment.parcels.find(item => item.id === p.parcelId)!.facts;return <article key={p.parcelId}><div><h3>Kiện {p.parcelNumber} · {facts.description}</h3><code className="sl-code">{p.barcode}</code><p>{facts.weightGrams} g · {facts.lengthMm} × {facts.widthMm} × {facts.heightMm} mm · {facts.quantity} đơn vị</p>{detail?.parcels.some(item => item.parcelId === p.parcelId && item.stationCode === station) && <p>Đang giữ tại Station · {station}</p>}</div><span className="pw-tag" data-checked={p.state === 'AT_STATION' || view.scans.some(s => s.parcelId === p.parcelId)}>{p.state === 'AT_STATION' ? 'Đã nhận' : view.scans.some(s => s.parcelId === p.parcelId) ? 'Đã scan' : 'Chưa scan'}</span></article>; })}</div><p>Không chỉnh sửa cân nặng, kích thước hoặc giá chốt ở màn hình này. Khi sai lệch, dừng tiếp nhận và giải quyết theo quy trình có thẩm quyền.</p>
      {'firstAttemptDue' in view && view.firstAttemptDue && view.serviceCode &&
        <p>{roadServices[view.serviceCode]} · Mục tiêu phát lần đầu trước {new Date(view.firstAttemptDue)
          .toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh', timeStyle: 'short', dateStyle: 'short' })} (giờ Việt Nam)</p>}
      {'serviceCode' in view && view.serviceCode && all && view.cargo.handling.state === 'WAITING_FOR_HANDOVER' &&
        <form ref={measurementsForm} key={shipment.id} onSubmit={e => e.preventDefault()} onChange={() => setMatched(false)}>
          <h3>Đo tại quầy · {roadServices[view.serviceCode]}</h3>
          <p>Nhập số cân và kích thước thực tế. Chỉ tiếp nhận khi mọi kiện giữ nguyên nấc cước.</p>
          {shipment.parcels.map(p => {
            const scan = view.scans.find(s => s.parcelId === p.id)!;
            return <fieldset key={scan.id} disabled={busy || unknown || needsRefresh}>
              <legend>Kiện {p.parcelNumber} · {scan.barcode}</legend>
              <div className="pb-route">
                {([['g', 'Khối lượng (g)'], ['l', 'Dài (mm)'], ['w', 'Rộng (mm)'], ['h', 'Cao (mm)']] as const).map(([field, label]) =>
                  <label key={field}>{label}<input type="number" name={scan.id + '-' + field}
                    min={1} max={field === 'g' ? 20000 : 1000} required step={1} inputMode="numeric" autoComplete="off" /></label>)}
              </div>
            </fieldset>;
          })}
        </form>}
      {receipt && receipt.shipmentId === shipment.id && view.cargo.handling.state === 'AT_STATION' && <section className="so-receipt" aria-label="Receipt tiếp nhận"><h3>Receipt tiếp nhận</h3><p>Đã xác nhận kết quả đã lưu · COMMITTED</p>{detail && detail.receipt.targetId === receipt.targetId && <><p>Tiếp nhận bởi bạn · {subject.displayName} · {station}</p><p><time dateTime={detail.occurredAt}>{new Date(detail.occurredAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</time></p><p>Đã nhận đủ {detail.parcels.length} kiện tại Station này.</p></>}<dl><dt>Mã tiếp nhận</dt><dd><code className="sl-code">{receipt.targetId}</code></dd></dl></section>}
      {view.cargo.handling.events.length > 0 && <section aria-label="Sự kiện tiếp nhận đã lưu"><h3>Sự kiện tiếp nhận đã lưu</h3>{view.cargo.handling.events.map(event => <p key={event.id}><code className="sl-code">{event.id}</code> · {event.stationCode} · <time dateTime={event.occurredAt}>{new Date(event.occurredAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</time></p>)}</section>}
      {view.cargo.handling.state !== 'AT_STATION' && <fieldset disabled={busy || unknown || needsRefresh}><label className="so-check"><input type="checkbox" checked={matched} disabled={!all} onChange={e => setMatched(e.target.checked)} /><span>Tôi đã đối chiếu đủ kiện, định danh, hàng hóa, bao bì và cân đo khớp thông tin đã chốt; không có sai lệch.</span></label><button className="pw-primary" disabled={!all || !matched} onClick={() => { void accept(); }}>Xác nhận tiếp nhận đủ kiện</button>{!all && <p>Chưa đủ scan; không thể tiếp nhận một phần Shipment.</p>}</fieldset>}
      <PrivateLabel shipment={shipment.id} station={station} load={client.downloadPilotLabel} /><p className="so-boundary">Carrier Accepted tại Station mô phỏng ≠ In Transit ≠ Delivered. Nghĩa vụ UNPAID được giữ nguyên.</p></section>}
    </div>}
  </main></div>;
}

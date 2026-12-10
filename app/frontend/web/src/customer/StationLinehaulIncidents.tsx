import LinehaulIncidentHandlingPanel from './LinehaulIncidentHandlingPanel';
import { useCallback, useEffect, useRef, useState } from 'react';
import { CustomerApiError } from './client';
import { operationsClient } from './operations-client';
import { incidentTypeLabel } from './linehaul-incidents';
import type { IncidentInbox, IncidentReport } from './linehaul-incidents';
import { lifecycleStateLabel, tripUuid } from './linehaul-planning';
import './station-inventory.css';
import './station-manifest.css';
import './station-transfers.css';
import './linehaul-incidents.css';

const time = (value: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(value));
function message(error: unknown): string {
  if (error instanceof CustomerApiError) {
    if (error.status === 401) return 'Phiên Operations hết hiệu lực. Đăng nhập lại để tiếp tục.';
    if (error.status === 403) return 'Bạn không có quyền xem báo cáo tại địa điểm này. Dữ liệu đã được xóa khỏi màn hình.';
    if (error.status === 404) return 'Không tìm thấy chuyến hoặc báo cáo trong phạm vi địa điểm này.';
    if (error.status === 400) return 'Kiểm tra ID chuyến trước khi lọc.';
  }
  return 'Nguồn báo cáo chưa khả dụng. Tải lại để kiểm tra.';
}
function IncidentReportHistory() {
  const [sites, setSites] = useState<{ code: string }[]>([]), [site, setSite] = useState('');
  const [tripInput, setTripInput] = useState(''), [trip, setTrip] = useState<string>();
  const [page, setPage] = useState<IncidentInbox>(), [detail, setDetail] = useState<IncidentReport>();
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [position, setPosition] = useState(0);
  const [reading, setReading] = useState(true), [error, setError] = useState('');
  const generation = useRef(0), lifetime = useRef({ active: true });
  const load = useCallback(async (code: string, filter: string | undefined, pages: (string | undefined)[], index: number) => {
    const owner = lifetime.current, turn = ++generation.current;setReading(true);setError('');setPage(undefined);setDetail(undefined);
    try { const result = await operationsClient.listLinehaulIncidents(code, filter, pages[index]);if (owner.active && turn === generation.current) {setPage(result);setTrip(filter);setCursors(pages);setPosition(index);} }
    catch (error) {if (owner.active && turn === generation.current) setError(message(error));}
    finally {if (owner.active && turn === generation.current) setReading(false);}
  }, []);
  useEffect(() => {
    const owner = { active: true };lifetime.current = owner;
    void operationsClient.listIncidentSites().then(items => {if (owner.active) {setSites(items);const first = items[0]?.code ?? '';setSite(first);if (first) void load(first, undefined, [undefined], 0);else setReading(false);}}).catch(error => {if (owner.active) {setError(message(error));setReading(false);}});
    return () => {owner.active = false;};
  }, [load]);
  async function open(id: string) {
    const owner = lifetime.current, turn = ++generation.current;setReading(true);setError('');setDetail(undefined);
    try {const result = await operationsClient.readLinehaulIncident(site, id);if (owner.active && turn === generation.current) setDetail(result);}
    catch (error) {if (owner.active && turn === generation.current) {setPage(undefined);setError(message(error));}}
    finally {if (owner.active && turn === generation.current) setReading(false);}
  }
  return <section className="si-page sm-page st-page" aria-labelledby="linehaul-incidents-title">
    <header><h1 id="linehaul-incidents-title">Báo cáo chuyến</h1><p>Lời báo trễ, sự cố hoặc đề nghị đổi tuyến do tài xế được phân công gửi.</p></header>
    <form className="si-filters" onSubmit={event => {event.preventDefault();const value = tripInput.trim();if (value && !tripUuid(value)) {setError('ID chuyến chưa hợp lệ.');return;}void load(site, value || undefined, [undefined], 0);}}>
      <label>Địa điểm<select value={site} disabled={reading} onChange={event => {setSite(event.target.value);setTripInput('');void load(event.target.value, undefined, [undefined], 0);}}><option value="" disabled>Chọn địa điểm</option>{sites.map(s => <option key={s.code} value={s.code}>{s.code}</option>)}</select></label>
      <label>ID chuyến<input value={tripInput} maxLength={36} disabled={reading} onChange={event => setTripInput(event.target.value)} /></label>
      <button disabled={reading || !site}>Lọc</button><button type="button" disabled={reading || !site} onClick={() => void load(site, trip, cursors, position)}>Tải lại</button>
    </form>
    {error && <p role="alert">{error}</p>}{reading && <p role="status">Đang tải báo cáo hiện hành…</p>}
    {!reading && !error && !sites.length && <p>Chưa có địa điểm trong phạm vi được cấp.</p>}
    {page && <><p>{page.total} báo cáo trong phạm vi địa điểm.</p><div className="si-table"><table><caption>Báo cáo do tài xế gửi</caption><thead><tr><th>Thời gian</th><th>Chuyến</th><th>Loại báo cáo</th><th>Lý do</th><th>Chi tiết</th></tr></thead><tbody>{page.items.map(row => <tr key={row.reportId}><td>{time(row.reportedAt)}</td><td>{'AP-T-' + row.tripId.replaceAll('-', '')}</td><td>{incidentTypeLabel[row.type]}</td><td>{row.reason}</td><td><button disabled={reading} onClick={() => void open(row.reportId)}>Xem báo cáo {row.reportSequence}</button></td></tr>)}</tbody></table></div>
      {!page.items.length && <p>Chưa có báo cáo phù hợp trong phạm vi đã kiểm tra.</p>}
      <nav aria-label="Trang báo cáo"><button disabled={reading || position === 0} onClick={() => void load(site, trip, cursors, position - 1)}>Trang trước</button><button disabled={reading || !page.nextAfter} onClick={() => {if (page.nextAfter) void load(site, trip, [...cursors.slice(0, position + 1), page.nextAfter], position + 1);}}>Trang sau</button></nav></>}
    {detail && <section aria-labelledby="incident-detail"><h2 id="incident-detail">{incidentTypeLabel[detail.type]}</h2><p>{detail.reason}</p><dl><dt>Thời gian gửi</dt><dd>{time(detail.reportedAt)}</dd><dt>Mã chuyến</dt><dd>{'AP-T-' + detail.tripId.replaceAll('-', '')}</dd><dt>Trạng thái lúc báo cáo</dt><dd>{lifecycleStateLabel(detail.evidence.lifecycleState)}</dd><dt>Phiên bản chuyến</dt><dd>{detail.tripVersionAtReport}</dd><dt>Mã Manifest</dt><dd>{detail.evidence.manifestId}</dd><dt>Mã Seal</dt><dd>{detail.evidence.sealId}</dd></dl><p>Đây là lời báo của tài xế. Báo cáo này chưa có hồ sơ xử lý hay hạn tiếp nhận được gắn hồi tố. Đề nghị đổi tuyến chưa phải phê duyệt đổi tuyến.</p></section>}
  </section>;
}


export default function StationLinehaulIncidents() {
  const [handling, setHandling] = useState(false), [busy, setBusy] = useState(false);
  return <div className="st-page"><nav className="iw-tabs" aria-label="Chế độ báo cáo chuyến"><button type="button" aria-pressed={!handling} disabled={busy} onClick={() => setHandling(false)}>Lịch sử báo cáo</button><button type="button" aria-pressed={handling} disabled={busy} onClick={() => setHandling(true)}>Xử lý báo cáo</button></nav>{handling ? <LinehaulIncidentHandlingPanel onBusy={setBusy} /> : <IncidentReportHistory />}</div>;
}

import LinehaulIncidentHandlingPanel from './LinehaulIncidentHandlingPanel';
import { useEffect, useRef, useState } from 'react';
import { useLinehaulSites } from './useLinehaulSites';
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
const invalidTrip = 'ID chuyến chưa hợp lệ. Nhập UUID gồm 36 ký tự hoặc để trống để xem tất cả chuyến.';
function IncidentReportHistory() {
  const tripField = useRef<HTMLInputElement>(null);

  const [tripInput, setTripInput] = useState(''), [trip, setTrip] = useState<string>();
  const [page, setPage] = useState<IncidentInbox>(), [detail, setDetail] = useState<IncidentReport>();
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [position, setPosition] = useState(0);
  const [reading, setReading] = useState(true), [error, setError] = useState('');
  const generation = useRef(0);
  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    operationsClient.listIncidentSites,
    code => { if (code) void load(code, undefined, [undefined], 0); else setReading(false); },
    failure => { report(failure); setReading(false); },
  );
  useEffect(() => () => { ++generation.current; }, []);

  function report(failure: unknown) {
    setError(message(failure));
    if (failure instanceof CustomerApiError && (failure.status === 401 || failure.status === 403)) {
      clearSites();
      setTripInput('');
      setTrip(undefined);
      setCursors([undefined]);
      setPosition(0);
      setPage(undefined);
      setDetail(undefined);
    }
  }

  async function load(code: string, filter: string | undefined, pages: (string | undefined)[], index: number) {
    const turn = ++generation.current;
    setReading(true);
    setError('');
    setPage(undefined);
    setDetail(undefined);
    // A retry must repeat the submitted query, even when the first read fails.
    setTrip(filter);
    setTripInput(filter ?? '');
    setCursors(pages);
    setPosition(index);
    try {
      const result = await operationsClient.listLinehaulIncidents(code, filter, pages[index]);
      if (turn === generation.current) setPage(result);
    } catch (failure) {
      if (turn === generation.current) report(failure);
    } finally {
      if (turn === generation.current) setReading(false);
    }
  }

  function reload() {
    if (site) return void load(site, trip, cursors, position);
    setReading(true);
    setError('');
    retrySites();
  }

  async function open(id: string) {
    const turn = ++generation.current;
    setReading(true);
    setError('');
    setDetail(undefined);
    try {
      const result = await operationsClient.readLinehaulIncident(site, id);
      if (turn === generation.current) setDetail(result);
    } catch (failure) {
      if (turn === generation.current) {
        setPage(undefined);
        report(failure);
      }
    } finally {
      if (turn === generation.current) setReading(false);
    }
  }
  return <section className="si-page sm-page st-page" aria-labelledby="linehaul-incidents-title">
    <header><h1 id="linehaul-incidents-title">Báo cáo chuyến</h1><p>Lời báo trễ, sự cố hoặc đề nghị đổi tuyến do tài xế được phân công gửi.</p></header>
    <form className="si-filters" onSubmit={event => {event.preventDefault();if (reading || !site) return;const value = tripInput;if (value && !tripUuid(value)) {setError(invalidTrip);tripField.current?.focus();return;}void load(site, value || undefined, [undefined], 0);}}>
      <label>Địa điểm<select value={site} disabled={reading || !sites.length} onChange={event => {setSite(event.target.value);void load(event.target.value, undefined, [undefined], 0);}}><option value="" disabled>Chọn địa điểm</option>{sites.map(s => <option key={s.code} value={s.code}>{s.code}</option>)}</select></label>
      <label>ID chuyến<input ref={tripField} value={tripInput} disabled={reading || !site}
        autoComplete="off" spellCheck={false} autoCapitalize="none" aria-invalid={error === invalidTrip}
        aria-describedby={error === invalidTrip ? 'incident-history-error' : undefined}
        onChange={event => { if (error === invalidTrip) setError(''); setTripInput(event.target.value); }} /></label>
      <button disabled={reading || !site}>Lọc</button><button type="button" disabled={reading} onClick={reload}>Tải lại</button>
    </form>
    {error && <p role="alert" id="incident-history-error">{error}</p>}{reading && <p role="status">Đang tải báo cáo hiện hành…</p>}
    {!reading && !error && !sites.length && <p>Chưa có địa điểm trong phạm vi được cấp.</p>}
    {page && <><p>{page.total} báo cáo trong phạm vi địa điểm.</p><div className="si-table"><table data-records=""><caption>Báo cáo do tài xế gửi</caption><thead><tr><th>Thời gian</th><th>Chuyến</th><th>Loại báo cáo</th><th>Lý do</th><th>Chi tiết</th></tr></thead><tbody>{page.items.map(row => <tr key={row.reportId}><td data-label="Thời gian">{time(row.reportedAt)}</td><td data-label="Chuyến">{'AP-T-' + row.tripId.replaceAll('-', '')}</td><td data-label="Loại báo cáo">{incidentTypeLabel[row.type]}</td><td data-label="Lý do">{row.reason}</td><td data-label="Chi tiết"><button disabled={reading} onClick={() => void open(row.reportId)}>Xem báo cáo {row.reportSequence}</button></td></tr>)}</tbody></table></div>
      {!page.items.length && <p>Chưa có báo cáo phù hợp trong phạm vi đã kiểm tra.</p>}
      <nav aria-label="Trang báo cáo"><button disabled={reading || position === 0} onClick={() => void load(site, trip, cursors, position - 1)}>Trang trước</button><button disabled={reading || !page.nextAfter} onClick={() => {if (page.nextAfter) void load(site, trip, [...cursors.slice(0, position + 1), page.nextAfter], position + 1);}}>Trang sau</button></nav></>}
    {detail && <section aria-labelledby="incident-detail"><h2 id="incident-detail">{incidentTypeLabel[detail.type]}</h2><p>{detail.reason}</p><dl><dt>Thời gian gửi</dt><dd>{time(detail.reportedAt)}</dd><dt>Mã chuyến</dt><dd>{'AP-T-' + detail.tripId.replaceAll('-', '')}</dd><dt>Trạng thái lúc báo cáo</dt><dd>{lifecycleStateLabel(detail.evidence.lifecycleState)}</dd><dt>Phiên bản chuyến</dt><dd>{detail.tripVersionAtReport}</dd><dt>Mã Manifest</dt><dd>{detail.evidence.manifestId}</dd><dt>Mã Seal</dt><dd>{detail.evidence.sealId}</dd></dl><p>Đây là lời báo của tài xế. Báo cáo này chưa có hồ sơ xử lý hay hạn tiếp nhận được gắn hồi tố. Đề nghị đổi tuyến chưa phải phê duyệt đổi tuyến.</p></section>}
  </section>;
}


export default function StationLinehaulIncidents() {
  const [handling, setHandling] = useState(() => new URLSearchParams(window.location.search).get('view') === 'queue'), [busy, setBusy] = useState(false);
  return <div className="st-page"><nav className="iw-tabs" aria-label="Chế độ báo cáo chuyến"><button type="button" aria-pressed={!handling} disabled={busy} onClick={() => setHandling(false)}>Lịch sử báo cáo</button><button type="button" aria-pressed={handling} disabled={busy} onClick={() => setHandling(true)}>Xử lý báo cáo</button></nav>{handling ? <LinehaulIncidentHandlingPanel onBusy={setBusy} /> : <IncidentReportHistory />}</div>;
}

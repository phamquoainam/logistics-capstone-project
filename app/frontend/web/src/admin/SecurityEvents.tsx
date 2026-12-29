import { useEffect, useRef, useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import { canonicalTime, eventLabels, eventParameters, eventTypes, parseOwnEventPage } from './security-events-data';
import type { EventPage, EventQuery, SecurityEventType } from './security-events-data';
import { identityProblem } from './identity-data';

const local = (value: string) => { const d = new Date(value); return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 19); };
function initial(): EventQuery { const end = Date.now(); return { from: canonicalTime(end - 7 * 86400000), to: canonicalTime(end) }; }
export default function SecurityEvents() {
  const [query, setQuery] = useState(initial), [from, setFrom] = useState(() => local(query.from)), [to, setTo] = useState(() => local(query.to)), [type, setType] = useState('');
  const [page, setPage] = useState<EventPage>(), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [attempt, setAttempt] = useState(0);
  const [loading, setLoading] = useState(true), [error, setError] = useState(''), [formError, setFormError] = useState('');
  const generation = useRef(0), after = cursors[index];
  useEffect(() => {
    let active = true; const current = ++generation.current; setPage(undefined); setError(''); setLoading(true);
    void adminSession.securityEventsRead(eventParameters(query, after), value => parseOwnEventPage(value, query)).then(result => { if (active && generation.current === current) setPage(result); }).catch(failure => { if (active && generation.current === current) setError(failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE'); }).finally(() => { if (active && generation.current === current) setLoading(false); });
    return () => { active = false; };
  }, [query, after, attempt]);
  function apply() {
    const start = Date.parse(from), end = Date.parse(to);
    if (!Number.isFinite(start) || !Number.isFinite(end) || start >= end || end > Date.now() || end - start > 31 * 86400000 || type && !eventTypes.includes(type as SecurityEventType)) { setFormError('Chọn khoảng thời gian hợp lệ, tối đa 31 ngày và không ở tương lai.'); return; }
    generation.current++; setPage(undefined); setCursors([undefined]); setIndex(0); setFormError(''); setQuery({ from: canonicalTime(start), to: canonicalTime(end), ...(type ? { type: type as SecurityEventType } : {}) });
  }
  const unavailable = ['SERVICE_UNAVAILABLE', 'NETWORK_UNAVAILABLE'].includes(error);
  return <section className="ap-panel ps-directory" aria-labelledby="security-events-title"><div className="ps-list-heading"><h2 id="security-events-title">Sự kiện bảo mật của tôi</h2><button className="ap-secondary" disabled={loading} onClick={() => { setPage(undefined); setAttempt(value => value + 1); }}>Làm mới sự kiện</button></div>
    <p>Chỉ lịch sử phiên SYSTEM của tài khoản đang đăng nhập. Không có dữ liệu người khác, IP, thiết bị hoặc nội dung audit gốc.</p>
    <div className="ps-scope"><strong>Phạm vi nguồn hiện có</strong><p>Có đăng nhập, làm mới phiên, phát hiện refresh replay và đăng xuất. Chưa có nguồn đăng nhập thất bại, thay đổi đặc quyền, xuất dữ liệu bất thường hoặc hồ sơ sự cố. Danh sách rỗng không có nghĩa hệ thống an toàn.</p></div>
    <form className="ap-filters" onSubmit={event => { event.preventDefault(); apply(); }}><label>Từ (giờ máy bạn)<input type="datetime-local" step="1" required value={from} onChange={event => setFrom(event.target.value)} /></label><label>Đến (giờ máy bạn)<input type="datetime-local" step="1" required value={to} onChange={event => setTo(event.target.value)} /></label><label htmlFor="security-event-type">Loại sự kiện<select aria-label="Loại sự kiện" id="security-event-type" value={type} onChange={event => setType(event.target.value)}><option value="">Tất cả loại hiện có</option>{eventTypes.map(type => <option key={type} value={type}>{eventLabels[type]}</option>)}</select></label><button className="ap-primary" type="submit">Áp dụng bộ lọc</button></form>
    {formError && <p role="alert" className="ap-error">{formError}</p>}
    {loading && <p role="status">Đang tải sự kiện phiên của bạn…</p>}
    {error && <div role="alert" className="ap-error"><h3>{unavailable ? 'Nguồn sự kiện chưa khả dụng' : 'Chưa thể tải sự kiện'}</h3><p>{unavailable ? 'Chưa đọc được nguồn sự kiện trong môi trường này. Bạn có thể thử làm mới.' : identityProblem(error)}</p></div>}
    {page && !error && <><p>{page.items.length} sự kiện trong trang {index + 1}. Khoảng đang xem: {new Date(query.from).toLocaleString('vi-VN')} — {new Date(query.to).toLocaleString('vi-VN')}.</p>{page.items.length ? <div className="ap-table-scroll"><table data-records=""><thead><tr><th>Thời điểm</th><th>Sự kiện</th><th>Mã sự kiện</th></tr></thead><tbody>{page.items.map(row => <tr key={row.id}><td data-label="Thời điểm">{new Date(row.occurredAt).toLocaleString('vi-VN')}</td><td data-label="Sự kiện">{eventLabels[row.type]}</td><td data-label="Mã sự kiện"><code>{row.id}</code></td></tr>)}</tbody></table></div> : <p>Không có sự kiện phiên của bạn trong khoảng đã chọn.</p>}<div className="ap-pagination"><button className="ap-secondary" disabled={index === 0 || loading} onClick={() => { setPage(undefined); setIndex(value => value - 1); }}>Trang sự kiện trước</button><span>Trang {index + 1}</span><button className="ap-secondary" disabled={!page.nextCursor || loading} onClick={() => { setPage(undefined); setCursors(previous => [...previous.slice(0, index + 1), page.nextCursor!]); setIndex(value => value + 1); }}>Trang sự kiện sau</button></div></>}
  </section>;
}

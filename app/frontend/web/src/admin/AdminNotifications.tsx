import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { adminSession, AdminSessionError } from './session';
import { parseNotificationPage } from './work-notifications-data';
import type { NotificationPage, NotificationWindow } from './work-notifications-data';

const local = (date: Date) => new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
export default function AdminNotifications() {
  const [initial] = useState(() => { const end = new Date();return { from: local(new Date(end.getTime() - 7 * 86400000)), to: local(end), until: end.toISOString() }; });
  const [from, setFrom] = useState(initial.from), [to, setTo] = useState(initial.to), [query, setQuery] = useState<NotificationWindow>(() => ({ from: new Date(initial.from).toISOString(), to: initial.until, page: 0 }));
  const [result, setResult] = useState<NotificationPage | null>(null), [error, setError] = useState(''), [loading, setLoading] = useState(true), [refresh, setRefresh] = useState(0);
  useEffect(() => {
    let active = true;setResult(null);setError('');setLoading(true);
    void adminSession.read('notifications', new URLSearchParams({ from: query.from, to: query.to, page: String(query.page) }), raw => parseNotificationPage(raw, query)).then(value => { if (active) setResult(value); }).catch(failure => { if (active) setError(failure instanceof AdminSessionError && failure.code === 'ACCESS_DENIED' ? 'Bạn chưa có quyền xem thông báo phân công trong phạm vi hiện hành.' : failure instanceof AdminSessionError && failure.code === 'SNAPSHOT_EXPIRED' ? 'Phân công hoặc quyền đã thay đổi. Hãy làm mới thông báo.' : 'Chưa đọc được thông báo phân công. Vui lòng thử lại.'); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [query, refresh]);
  function apply() {
    setResult(null);setError('');const start = new Date(from), end = new Date(to);
    if (!Number.isFinite(start.getTime()) || !Number.isFinite(end.getTime()) || start >= end || end.getTime() > Date.now() || end.getTime() - start.getTime() > 31 * 86400000) { setError('Chọn khoảng thời gian hợp lệ, tối đa 31 ngày và không vượt hiện tại.');return; }
    setQuery({ from: start.toISOString(), to: end.toISOString(), page: 0 });
  }
  return <section className="ap-panel" aria-label="Thông báo phân công của bạn"><div className="ap-panel-heading"><h2>Thông báo phân công của bạn</h2><button className="ap-secondary" disabled={loading} onClick={() => { setResult(null);setQuery(q => ({ ...q, page: 0 }));setRefresh(n => n + 1); }}>Làm mới thông báo</button></div>
    <p>Hiển thị sự kiện phân công hiện hành cho bạn trong khoảng đã chọn. Khi chuyển người phụ trách hoặc thay phiên bản hồ sơ, thông báo cũ có thể rời danh sách. Đây không phải toàn bộ lịch sử thông báo.</p>
    <form className="ap-configuration-filters" onSubmit={event => { event.preventDefault();apply(); }}><div><label htmlFor="notice-from">Từ thời điểm</label><input type="datetime-local" id="notice-from" required value={from} onChange={event => setFrom(event.target.value)} /></div><div><label htmlFor="notice-to">Đến trước thời điểm</label><input type="datetime-local" id="notice-to" required value={to} onChange={event => setTo(event.target.value)} /></div><button className="ap-secondary" type="submit" disabled={loading}>Lọc thông báo</button></form>
    {loading && <p role="status">Đang đọc thông báo…</p>}{error && <p role="alert">{error}</p>}
    {result && <><p>Máy chủ đọc lúc {new Date(result.observedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })} · Trang {result.page + 1}</p><ul>{result.items.map(item => <li key={item.id}><p>Bạn được phân công thẩm định hồ sơ <code>{item.applicationId}</code>.</p><p>Phiên bản hồ sơ {item.revision} · Lần phân công {item.assignmentVersion} · <time dateTime={item.occurredAt}>{new Date(item.occurredAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</time></p><Link to={item.targetPath}>Mở hồ sơ được phân công</Link></li>)}</ul>{result.items.length === 0 && <p>Không có thông báo phân công hiện hành trong khoảng đã chọn.</p>}<nav className="ap-pagination" aria-label="Trang thông báo"><button className="ap-secondary" disabled={result.page === 0} onClick={() => { setResult(null);setQuery(q => ({ ...q, page: q.page - 1 })); }}>Trang trước</button><button className="ap-secondary" disabled={!result.hasNext || result.page >= 100} onClick={() => { setResult(null);setQuery(q => ({ ...q, page: q.page + 1 })); }}>Trang sau</button></nav></>}
    <p>Thông báo quyết định, sự cố bảo mật, thay đổi dịch vụ/mạng lưới và tích hợp: chưa có nguồn. Trạng thái đã đọc và hộp thư lịch sử: chưa có nguồn.</p>
  </section>;
}

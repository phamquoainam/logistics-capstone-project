import { useEffect, useState } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import InternalShell, { SourceState } from '../internal/InternalShell';
import { adminSession, AdminSessionError } from './session';
import { identityProblem, identityUuid } from './identity-data';
import { canonicalTime } from './security-events-data';
import { administrationLabels, administrationTypes, deliveryLabels, outcomeLabels, parseIamAdministration, parseIamDelivery } from './iam-operations-data';
import type { AdministrationPage, AdministrationQuery, AdministrationType, DeliveryResult } from './iam-operations-data';

const localTime = (value: string) => { const date = new Date(value); return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 19); };
const display = (value: string) => new Date(value).toLocaleString('vi-VN');
export default function IamOperations({ subject, logout, logoutBusy }: { subject: { id: string; displayName: string }; logout: () => void; logoutBusy: boolean }) {
  const location = useLocation(), [parameters, setParameters] = useSearchParams(), target = parameters.get('accountId') ?? '', deliveryMode = location.pathname === '/admin/platform/iam-invitations', permitted = adminSession.hasIdentityManagement();
  const valid = [...parameters.keys()].every(key => key === 'accountId') && parameters.getAll('accountId').length <= 1 && (!target || identityUuid(target));
  const [input, setInput] = useState(target), [query, setQuery] = useState<AdministrationQuery>(() => { const now = Date.now(); return { from: canonicalTime(now - 7 * 86400000), to: canonicalTime(now) }; });
  const [from, setFrom] = useState(() => localTime(query.from)), [to, setTo] = useState(() => localTime(query.to)), [type, setType] = useState('');
  const [delivery, setDelivery] = useState<DeliveryResult>(), [page, setPage] = useState<AdministrationPage>(), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [attempt, setAttempt] = useState(0), [loading, setLoading] = useState(false), [error, setError] = useState(''), [formError, setFormError] = useState('');
  const before = cursors[index], editing = input !== target;
  useEffect(() => {
    let active = true; setDelivery(undefined); setPage(undefined); setError('');
    if (!permitted || !valid || !target) { setLoading(false); return; }
    setLoading(true);
    const params = deliveryMode ? new URLSearchParams() : new URLSearchParams({ from: query.from, to: query.to, limit: '25', ...(query.type ? { type: query.type } : {}), ...(before ? { before } : {}) });
    const read = deliveryMode ? adminSession.iamOperationsRead(target, 'delivery', params, value => parseIamDelivery(value, target)).then(result => { if (active) setDelivery(result); }) : adminSession.iamOperationsRead(target, 'events', params, value => parseIamAdministration(value, target, query)).then(result => { if (active) setPage(result); });
    void read.catch(failure => { if (active) setError(failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE'); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [permitted, valid, target, deliveryMode, query, before, attempt]);
  function apply() {
    const start = Date.parse(from), end = Date.parse(to);
    if (!Number.isFinite(start) || !Number.isFinite(end) || start >= end || end > Date.now() || end - start > 31 * 86400000 || type && !administrationTypes.includes(type as AdministrationType)) { setFormError('Chọn thời gian hợp lệ, tối đa 31 ngày và không ở tương lai.'); return; }
    setPage(undefined); setCursors([undefined]); setIndex(0); setFormError(''); setQuery({ from: canonicalTime(start), to: canonicalTime(end), ...(type ? { type: type as AdministrationType } : {}) });
  }
  const link = (path: string) => path + (target ? '?accountId=' + target : '');
  return <InternalShell portal="admin" name={subject.displayName} path={location.pathname} identityManagement={permitted} authenticated logout={logout} busy={logoutBusy}>
    <header className="ap-v2-title"><div><span className="ap-eyebrow">{deliveryMode ? 'ADM-14 · IAM' : 'ADM-16 · IAM'}</span><h1>{deliveryMode ? 'Trạng thái lời mời IAM' : 'Thao tác IAM của tôi'}</h1><p>SYSTEM · Chỉ tài khoản IAM thường trong phạm vi quản lý hiện hành.</p></div></header>
    <nav className="iw-tabs" aria-label="Luồng quản trị IAM"><Link to="/admin/security/staff">Danh bạ IAM</Link><Link to={link('/admin/platform/iam-invitations')} aria-current={deliveryMode ? 'page' : undefined}>Lời mời IAM</Link><Link to={link('/admin/audit/iam')} aria-current={!deliveryMode ? 'page' : undefined}>Thao tác của tôi</Link><Link to="/admin/account">Tài khoản của tôi</Link></nav>
    {!permitted ? <SourceState state="FORBIDDEN" title="Cần quyền quản lý Identity">Quyền Dashboard, Technical hoặc audit Merchant không cấp quyền đọc hoạt động IAM này.</SourceState> : !valid ? <SourceState state="FORBIDDEN" title="Đường dẫn IAM không hợp lệ">Chỉ chọn mã tài khoản IAM thường từ danh bạ hoặc nhập mã UUID hợp lệ.</SourceState> : <>
      <form className="ap-panel ap-filters" onSubmit={event => { event.preventDefault(); if (!identityUuid(input)) { setFormError('Nhập mã UUID tài khoản hợp lệ.'); return; } setFormError(''); if (input === target) setAttempt(value => value + 1); else setParameters({ accountId: input }); }}><label>Mã tài khoản IAM<input required value={input} maxLength={36} onChange={event => setInput(event.target.value)} /></label><button className="ap-primary" type="submit">Tra cứu tài khoản IAM</button></form>
      {formError && <p role="alert">{formError}</p>}
      {!target && <p>Chọn tài khoản thường cần kiểm tra. Không dùng mã tài khoản đang đăng nhập, Root, Admin chuyên biệt hoặc Staff.</p>}
      {!editing && target && <>
        {!deliveryMode && <form className="ap-filters" onSubmit={event => { event.preventDefault(); apply(); }}><label>Từ (giờ máy bạn)<input type="datetime-local" step="1" required value={from} onChange={event => setFrom(event.target.value)} /></label><label>Đến (giờ máy bạn)<input type="datetime-local" step="1" required value={to} onChange={event => setTo(event.target.value)} /></label><label htmlFor="iam-administration-type">Loại thao tác<select id="iam-administration-type" aria-label="Loại thao tác" value={type} onChange={event => setType(event.target.value)}><option value="">Tất cả thao tác hiện có</option>{administrationTypes.map(value => <option key={value} value={value}>{administrationLabels[value]}</option>)}</select></label><button className="ap-primary" type="submit">Áp dụng bộ lọc</button></form>}
        <button className="ap-secondary" disabled={loading} onClick={() => { setDelivery(undefined); setPage(undefined); setAttempt(value => value + 1); }}>Làm mới kết quả IAM</button>
        {loading && <p role="status">Đang đọc nguồn IAM hiện hành…</p>}
        {error && <section className="ap-panel" role="alert"><h2>Chưa đọc được nguồn IAM</h2><p>{identityProblem(error)}</p></section>}
        {delivery && !error && <section className="ap-panel iw-account">
          <h2>Trạng thái gửi được ghi nhận</h2>
          <p>Dữ liệu lúc {display(delivery.observedAt)}. Bản ghi gần nhất không xác nhận email đã tới hộp thư, đã được mở hoặc tài khoản đã kích hoạt.</p>
          {delivery.invitation ? <>
            <dl>
              <dt>Trạng thái</dt><dd>{deliveryLabels[delivery.invitation.status]}</dd>
              <dt>Tạo lúc</dt><dd>{display(delivery.invitation.createdAt)}</dd>
              <dt>Hạn lời mời</dt><dd>{display(delivery.invitation.expiresAt)}</dd>
              <dt>Số lượt nhận xử lý</dt><dd>{delivery.invitation.attempts}</dd>
              {delivery.invitation.status === 'PENDING' && <>
                <dt>Mốc thử tiếp theo đã lưu</dt><dd>{display(delivery.invitation.nextAttemptAt)} · Thời điểm gửi thực tế có thể thay đổi</dd>
              </>}
              <dt>Kết quả gần nhất</dt><dd>{delivery.invitation.lastOutcome ? outcomeLabels[delivery.invitation.lastOutcome] : 'Chưa có kết quả'}</dd>
              {delivery.invitation.finishedAt && <><dt>Kết thúc xử lý</dt><dd>{display(delivery.invitation.finishedAt)}</dd></>}
            </dl>
            {delivery.invitation.status === 'FAILED' && <p>Lượt gửi đã dừng. Kiểm tra tài khoản trong <Link to="/admin/security/staff">danh bạ IAM</Link> trước khi cấp lại lời mời.</p>}
          </> : <p>Không có bản ghi lời mời IAM thường trong phạm vi. Kết quả này không chứng minh tài khoản chưa từng nhận lời mời.</p>}
          <p>Trạng thái có thể thay đổi sau khi đọc. Kết quả chỉ áp dụng cho lời mời này.</p>
        </section>}
        {page && !error && <section className="ap-panel"><h2>Lịch sử thao tác của tôi trên tài khoản</h2><p>Chỉ cấp tài khoản, gửi lại lời mời, khóa và mở lại do chính bạn thực hiện. Không có thao tác của người khác hoặc lý do audit gốc.</p>{page.items.length ? <div className="ap-table-scroll"><table><thead><tr><th>Thời điểm</th><th>Thao tác</th><th>Mã sự kiện</th></tr></thead><tbody>{page.items.map(row => <tr key={row.id}><td>{display(row.occurredAt)}</td><td>{administrationLabels[row.type]}</td><td><code>{row.id}</code></td></tr>)}</tbody></table></div> : <p>Không có thao tác của bạn trong khoảng đã chọn. Người khác vẫn có thể đã thực hiện thao tác trên tài khoản này.</p>}<div className="ap-pagination"><button className="ap-secondary" disabled={index === 0 || loading} onClick={() => { setPage(undefined); setIndex(value => value - 1); }}>Trang thao tác trước</button><span>Trang {index + 1}</span><button className="ap-secondary" disabled={!page.nextCursor || loading} onClick={() => { setPage(undefined); setCursors(previous => [...previous.slice(0, index + 1), page.nextCursor!]); setIndex(value => value + 1); }}>Trang thao tác sau</button></div></section>}
        <p>Quan sát trạng thái không xác nhận một yêu cầu ghi chưa rõ kết quả đã thành công. Không gửi lại thao tác với mã mới chỉ dựa trên màn hình này.</p>
      </>}
    </>}
  </InternalShell>;
}

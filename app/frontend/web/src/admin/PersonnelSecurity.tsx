import { useEffect, useRef, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import InternalShell, { SourceState } from '../internal/InternalShell';
import { adminSession, AdminSessionError } from './session';
import { identityProblem, identityStatus, maskIdentityEmail, parseIdentityAccount, parseIdentityPage, parseIdentityRoles, parseIdentityScopes } from './identity-data';
import type { IdentityAccount, IdentityPage, IdentityRole, IdentityScope } from './identity-data';
import './personnel-security.css';
import ProvisionIdentity from './ProvisionIdentity';
import StaffDirectory from './StaffDirectory';
import SecurityEvents from './SecurityEvents';
import IamOperationLinks from './IamOperationLinks';
import Workforce from './Workforce';

const entries = [
  { id: 'directory', label: 'Danh bạ IAM', path: '/admin/security/staff' },
  { id: 'workforce', label: 'Staff & Địa điểm', path: '/admin/security/staff?tab=workforce' },
  { id: 'staff-directory', label: 'Staff CSKH', path: '/admin/security/staff?tab=staff-directory' },
  { id: 'provisioning', label: 'Cấp tài khoản', path: '/admin/security/staff?tab=provisioning' },
  { id: 'roles', label: 'Vai trò & Phạm vi', path: '/admin/security/staff?tab=roles' },
  { id: 'incidents', label: 'Sự cố bảo mật', path: '/admin/security' },
  { id: 'events', label: 'Sự kiện của tôi', path: '/admin/security?tab=events' },
  { id: 'reviews', label: 'Rà soát đặc quyền', path: '/admin/security?tab=reviews' },
  { id: 'privacy', label: 'Quyền riêng tư', path: '/admin/compliance/privacy' },
  { id: 'retention', label: 'Lưu giữ & Legal hold', path: '/admin/compliance/privacy?tab=retention' },
] as const;
const dependencies: Record<string, { title: string; reason: string; owner: string }> = {
  incidents: { title: 'Sự cố bảo mật', reason: 'Chưa có nguồn sự cố và quy trình phân công, xử lý, đóng sự cố được phê duyệt. Không có số liệu hoặc tình trạng an toàn nào được suy ra từ danh bạ tài khoản.', owner: 'Identity / Security · ADM-15' },
  reviews: { title: 'Rà soát đặc quyền', reason: 'Chưa có quy trình xác nhận lại quyền, quản lý MFA hoặc phê duyệt quyền khẩn cấp. Danh mục role hiện hành được xem tại Vai trò & Phạm vi.', owner: 'Identity / Security · ADM-15' },
  privacy: { title: 'Yêu cầu quyền riêng tư', reason: 'Chưa có chính sách xác minh người yêu cầu, phạm vi tiết lộ và API xử lý được phê duyệt. Màn hình này không mở quyền xem hay xuất dữ liệu cá nhân.', owner: 'Privacy / Security · ADM-23' },
  retention: { title: 'Lưu giữ dữ liệu và Legal hold', reason: 'Cần chính sách theo từng loại hồ sơ, thời hạn và điều kiện legal hold được phê duyệt. Chưa có thao tác xóa, ẩn hoặc thay đổi dữ liệu được mở.', owner: 'Privacy / domain owner · ADM-23' },
};
type Pending = { id: string; version: number; key: string; reason: string; operation: 'disable' | 'reactivate' | 'resend' };
const errorCode = (error: unknown) => error instanceof AdminSessionError ? error.code : 'SERVICE_UNAVAILABLE';
export default function PersonnelSecurity({ subject, logout, logoutBusy }: { subject: { id: string; displayName: string }; logout: () => void; logoutBusy: boolean }) {
  const location = useLocation(), query = new URLSearchParams(location.search);
  const tab = location.pathname === '/admin/compliance/privacy' ? query.get('tab') ?? 'privacy' : location.pathname === '/admin/security' ? query.get('tab') ?? 'incidents' : query.get('tab') ?? 'directory';
  const valid = entries.some(entry => entry.id === tab && entry.path.split('?')[0] === location.pathname) && [...query.keys()].every(key => key === 'tab') && query.getAll('tab').length <= 1;
  const permitted = adminSession.hasIdentityManagement();
  const [page, setPage] = useState<IdentityPage>(), [roles, setRoles] = useState<IdentityRole[]>(), [scopes, setScopes] = useState<IdentityScope[]>();
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [revision, setRevision] = useState(0);
  const [filter, setFilter] = useState(''), [status, setStatus] = useState('ALL'), [selected, setSelected] = useState<IdentityAccount>();
  const [loading, setLoading] = useState(false), [busy, setBusy] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState(''), [reason, setReason] = useState('');
  const [pending, setPending] = useState<Pending>(), [uncertain, setUncertain] = useState(false);
  const [provisionBlocked, setProvisionBlocked] = useState(false);
  const running = useRef(false), detailRequest = useRef(0), lifetime = useRef({ active: true });
  const cursor = cursors[index];
  useEffect(() => {
    let active = true; const owner = { active: true }; lifetime.current = owner; detailRequest.current++; setPage(undefined); setSelected(undefined); setRoles(undefined); setScopes(undefined); setError(''); setReason('');
    if (!permitted || !valid || !['directory', 'roles', 'provisioning'].includes(tab)) return () => { owner.active = false; };
    setLoading(true);
    void Promise.all([adminSession.identityRead('roles', parseIdentityRoles), adminSession.identityRead('scopes', parseIdentityScopes)]).then(async ([currentRoles, currentScopes]) => {
      if (!active) return;
      const currentPage = tab === 'directory' ? await adminSession.identityRead('users', value => parseIdentityPage(value, currentScopes[0].id), undefined, cursor) : undefined;
      if (active) { setRoles(currentRoles); setScopes(currentScopes); setPage(currentPage); }
    }).catch(failure => { if (active) setError(errorCode(failure)); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; owner.active = false; };
  }, [cursor, revision, permitted, valid, tab]);
  async function detail(id: string) {
    if (running.current || uncertain || !scopes) return;
    const request = ++detailRequest.current, owner = lifetime.current; setSelected(undefined); setError(''); setNotice(''); setReason(''); setBusy(true); running.current = true;
    try { const account = await adminSession.identityRead('user', value => parseIdentityAccount(value, id, scopes[0].id), id); if (owner.active && request === detailRequest.current) setSelected(account); }
    catch (failure) { if (owner.active && request === detailRequest.current) { setError(errorCode(failure)); if (errorCode(failure) === 'ACCESS_DENIED') { setPage(undefined); setRoles(undefined); setScopes(undefined); } } }
    finally { running.current = false; if (owner.active && request === detailRequest.current) setBusy(false); }
  }
  async function change() {
    if (running.current || !selected || !scopes || selected.id === subject.id) return;
    const command = pending ?? { id: selected.id, version: selected.version, key: crypto.randomUUID(), reason: reason.trim(), operation: selected.status === 'PENDING_ACTIVATION' ? 'resend' as const : selected.status === 'ACTIVE' ? 'disable' as const : 'reactivate' as const };
    if (!command.reason || [...command.reason].length > 300) return;
    setPending(command); running.current = true; setBusy(true); setError(''); setNotice(''); const request = ++detailRequest.current, owner = lifetime.current;
    try {
      const updated = command.operation === 'resend' ? (await adminSession.identityResend(command.id, command.version, command.key, command.reason), undefined) : await adminSession.identityWrite(command.operation, command.id, command.version, command.key, command.reason, value => parseIdentityAccount(value, command.id, scopes[0].id));
      if (!owner.active || request !== detailRequest.current) return;
      setSelected(updated); if (updated) setPage(previous => previous && { ...previous, items: previous.items.map(row => row.id === updated.id ? updated : row) }); else setRevision(value => value + 1); setPending(undefined); setUncertain(false); setReason('');
      setNotice(updated ? 'Máy chủ đã xác nhận yêu cầu. Trạng thái hiện hành: ' + identityStatus[updated.status] + '.' : 'Máy chủ đã nhận yêu cầu gửi lại lời mời. Chưa xác nhận email đã được gửi; tài khoản vẫn cần được kích hoạt.');
    } catch (failure) {
      if (!owner.active || request !== detailRequest.current) return;
      const code = errorCode(failure); setError(code);
      if (code === 'OUTCOME_UNKNOWN') setUncertain(true);
      else { setPending(undefined); setUncertain(false); if (['PRECONDITION_STALE', 'RESOURCE_NOT_FOUND', 'ACCESS_DENIED'].includes(code)) setSelected(undefined); if (code === 'ACCESS_DENIED') { setPage(undefined); setRoles(undefined); setScopes(undefined); } }
    } finally { running.current = false; if (owner.active && request === detailRequest.current) setBusy(false); }
  }
  const blocked = busy || uncertain || provisionBlocked, rows = page?.items.filter(row => (status === 'ALL' || row.status === status) && `${row.username} ${row.displayName}`.toLocaleLowerCase('vi').includes(filter.toLocaleLowerCase('vi')));
  return <InternalShell portal="admin" name={subject.displayName} path={location.pathname} identityManagement={permitted} authenticated logout={logout} busy={logoutBusy}>
    <div className="ps-workspace"><header className="ps-heading"><div><h1>Nhân sự & Bảo mật</h1></div><span className="ps-context">SYSTEM · {permitted ? 'IDENTITY_MANAGEMENT' : 'Chưa có quyền IAM'}</span></header>
    <nav className="ps-tabs" aria-label="Chức năng Nhân sự và Bảo mật">{entries.map(entry => blocked ? <button key={entry.id} disabled aria-current={tab === entry.id ? 'page' : undefined}>{entry.label}</button> : <Link key={entry.id} to={entry.path} aria-current={tab === entry.id ? 'page' : undefined}>{entry.label}</Link>)}</nav>
    {!permitted ? <SourceState state="FORBIDDEN" title="Cần quyền quản lý Identity"><>Quyền đọc Dashboard không cấp quyền quản lý tài khoản. Đăng nhập bằng tài khoản IAM được cấp riêng hoặc liên hệ người phụ trách. <Link to="/admin">Về Tổng quan</Link></></SourceState> : !valid ? <SourceState state="FORBIDDEN" title="Đường dẫn không hợp lệ">Chọn chức năng từ thanh điều hướng.</SourceState> : tab === 'events' ? <SecurityEvents /> : tab === 'staff-directory' ? <StaffDirectory /> : tab === 'workforce' ? <Workforce block={setProvisionBlocked} /> : dependencies[tab] ? <section className="ps-dependency"><SourceState state="UNAVAILABLE" title={dependencies[tab].title}>{dependencies[tab].reason}</SourceState><p>Phụ thuộc: {dependencies[tab].owner}</p></section> : <>
      <details className="ps-scope"><summary>Phạm vi IAM hiện hành</summary><p>Danh bạ này chỉ gồm tài khoản quản lý IAM. Để cấp quyền theo địa điểm, chọn Staff & Địa điểm. Tài khoản chuyên quản trị mạng lưới và tài khoản Pricing được cấp riêng.</p></details>
      {loading && <p role="status" className="ap-loading">Đang tải dữ liệu Identity…</p>}
      {error && <p role="alert" className="ap-error">{identityProblem(error)}</p>}{notice && <p role="status" className="ps-success">{notice}</p>}
      {!loading && !page && !roles && <button className="ap-secondary" onClick={() => setRevision(value => value + 1)} disabled={blocked}>Thử tải lại</button>}
      {tab === 'provisioning' && scopes && roles && <ProvisionIdentity scope={scopes[0]} block={setProvisionBlocked} />}
      {tab === 'roles' && roles && scopes && <section className="ap-panel"><h2>Vai trò & Phạm vi được phép</h2><p>Danh mục do Identity cung cấp. Chức danh R28–R32 không tự cấp quyền; màn hình này không mở rộng quyền hiện hành.</p><div className="ps-catalog">{roles.map(role => <article key={role.code}><h3>{role.code}</h3><p>{role.description}</p></article>)}{scopes.map(scope => <article key={scope.id}><h3>{scope.displayName}</h3><p>{scope.type}</p><code>{scope.id}</code></article>)}</div><p>Vai trò IAM chỉ cấp quyền quản lý danh tính. Nhân viên vận hành, giao hàng và tài chính nhận từng quyền nghiệp vụ riêng.</p></section>}
      {tab === 'directory' && page && <>
      {selected && <section className="ap-panel ps-detail" aria-labelledby="identity-detail-title"><div className="ps-list-heading"><h2 id="identity-detail-title">{selected.displayName}</h2><button className="ap-secondary" disabled={blocked} onClick={() => { setSelected(undefined); setReason(''); }}>Đóng chi tiết</button></div><dl><div><dt>Tên đăng nhập</dt><dd>{selected.username}</dd></div><div><dt>Trạng thái</dt><dd>{identityStatus[selected.status]}</dd></div><div><dt>Email đã ẩn</dt><dd>{maskIdentityEmail(selected.email)}</dd></div><div><dt>Phiên bản hiện hành</dt><dd>v{selected.version}</dd></div><div><dt>Mã tài khoản</dt><dd><code>{selected.id}</code></dd></div><div><dt>Vai trò / Phạm vi</dt><dd>{selected.grants.map(grant => <span key={grant.scopeId}>{grant.role} · {grant.scopeType}<code>{grant.scopeId}</code></span>)}</dd></div></dl>
        {selected.id === subject.id ? <p>Không thể tự khóa hoặc sửa quyền của tài khoản đang quản trị.</p> : <form className="ps-action" onSubmit={event => { event.preventDefault(); void change(); }}><h3>{selected.status === 'PENDING_ACTIVATION' ? 'Gửi lại lời mời' : selected.status === 'ACTIVE' ? 'Khóa tài khoản' : 'Mở lại tài khoản'}</h3><p>{selected.status === 'PENDING_ACTIVATION' ? 'Gửi lại sẽ thu hồi lời mời chưa dùng trước đó và tạo lời mời mới có hiệu lực 24 giờ. Tài khoản chỉ hoạt động sau khi người nhận xác minh và đặt mật khẩu.' : selected.status === 'ACTIVE' ? 'Khóa tài khoản sẽ chặn truy cập theo chính sách Identity. Máy chủ kiểm tra quyền hiện hành và bảo vệ quản trị viên cuối cùng.' : 'Mở lại tài khoản giữ nguyên quyền hiện có; không tự tạo quyền hoặc phiên đăng nhập mới.'}</p><label htmlFor="identity-action-reason">Lý do bắt buộc<textarea id="identity-action-reason" required maxLength={300} rows={3} value={pending?.reason ?? reason} disabled={blocked} onChange={event => setReason(event.target.value)} /></label>{uncertain && <p role="alert">Chưa xác định kết quả. Nội dung, phiên bản và mã yêu cầu đã được giữ nguyên trong phiên này. Không đóng hoặc tải lại trang; chỉ thử lại đúng yêu cầu. Thao tác không được tự động gửi lại.</p>}<button className="ap-primary" type="submit" disabled={busy || !reason.trim() && !pending}>{busy ? 'Đang xử lý…' : uncertain ? 'Thử lại đúng yêu cầu' : selected.status === 'PENDING_ACTIVATION' ? 'Xác nhận gửi lại lời mời' : selected.status === 'ACTIVE' ? 'Xác nhận khóa tài khoản' : 'Xác nhận mở tài khoản'}</button></form>}
      {!blocked && selected.id !== subject.id && <IamOperationLinks key={selected.id} target={selected.id} />}
      </section>}
      <section className="ap-panel"><div className="ps-list-heading"><h2>Danh bạ tài khoản IAM</h2><button className="ap-secondary" disabled={blocked} onClick={() => { setFilter(''); setRevision(value => value + 1); }}>Làm mới</button></div><div className="ps-filters"><label>Tìm trong trang hiện tại<input value={filter} disabled={blocked} maxLength={160} placeholder="Tên hoặc tên đăng nhập" onChange={event => setFilter(event.target.value)} /></label><label>Trạng thái trong trang<select value={status} disabled={blocked} onChange={event => setStatus(event.target.value)}><option value="ALL">Tất cả trạng thái</option>{Object.entries(identityStatus).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label></div>
        <p className="ps-muted">{page.items.length} tài khoản do máy chủ trả về ở trang {index + 1}. Không phải tổng số nhân viên.</p>
        {rows?.length ? <div className="ps-table"><table data-records=""><caption className="ps-sr-only">Tài khoản Identity trong trang hiện tại</caption><thead><tr><th>Tài khoản</th><th>Email</th><th>Trạng thái</th><th>Phiên bản</th><th>Thao tác</th></tr></thead><tbody>{rows.map(row => <tr key={row.id}><td data-label="Tài khoản"><strong>{row.displayName}</strong><small>{row.username}</small></td><td data-label="Email">{maskIdentityEmail(row.email)}<small>{row.emailVerified ? 'Email đã xác minh' : 'Chưa xác minh email'}</small></td><td data-label="Trạng thái"><span className={'ps-badge ps-' + row.status.toLowerCase()}>{identityStatus[row.status]}</span></td><td data-label="Phiên bản">v{row.version}</td><td data-label="Thao tác"><button className="ap-secondary" disabled={blocked} onClick={() => { void detail(row.id); }} aria-label={'Xem ' + row.displayName}>Chi tiết</button></td></tr>)}</tbody></table></div> : <p className="ps-empty">{page.items.length ? 'Không có kết quả trong trang hiện tại. Hãy đổi bộ lọc hoặc chuyển trang.' : 'Không có tài khoản nào trong phạm vi được máy chủ trả về.'}</p>}
        <nav className="ps-pagination" aria-label="Phân trang danh bạ"><button className="ap-secondary" disabled={blocked || index === 0} onClick={() => { setIndex(value => value - 1); setFilter(''); }}>Trang trước</button><span>Trang {index + 1}</span><button className="ap-secondary" disabled={blocked || !page.nextCursor} onClick={() => { setCursors(previous => [...previous.slice(0, index + 1), page.nextCursor!]); setIndex(value => value + 1); setFilter(''); }}>Trang sau</button></nav>
      </section>

      </>}
    </>}
    </div>
  </InternalShell>;
}

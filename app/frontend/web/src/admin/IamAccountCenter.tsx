import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import InternalShell, { SourceState } from '../internal/InternalShell';
import { adminSession, AdminSessionError } from './session';
import type { OwnAdminProfile } from './session';
import { identityProblem } from './identity-data';

const tabs = [{ id: 'queue', label: 'My Queue' }, { id: 'approvals', label: 'Approvals' }, { id: 'notifications', label: 'Notifications' }, { id: 'profile', label: 'My Profile' }, { id: 'security', label: 'MFA & Sessions' }, { id: 'preferences', label: 'Preferences' }, { id: 'help', label: 'Help' }];
/** ADM-17 own account via accepted /auth/me; independent work capabilities stay separate. */
export default function IamAccountCenter({ subject, logout, logoutBusy }: { subject: { id: string; displayName: string; authorizationVersion: number }; logout: () => void; logoutBusy: boolean }) {
  const [params] = useSearchParams(), tab = params.get('tab') ?? 'profile';
  const valid = [...params.keys()].every(key => key === 'tab') && params.getAll('tab').length <= 1 && tabs.some(item => item.id === tab);
  const [profile, setProfile] = useState<OwnAdminProfile>(), [error, setError] = useState(''), [loading, setLoading] = useState(true), [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let active = true; setProfile(undefined); setError(''); setLoading(true);
    if (!valid) { setLoading(false); return; }
    void adminSession.ownProfile().then(value => { if (active) setProfile(value); }).catch(failure => { if (active) setError(failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE'); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [subject.id, subject.authorizationVersion, attempt, valid]);
  return <InternalShell portal="admin" name={subject.displayName} path="/admin/account" identityManagement authenticated logout={logout} busy={logoutBusy}>
    <header className="ap-v2-title"><div><span className="ap-eyebrow">ADM-17</span><h1>Tài khoản & Công việc</h1><p>SYSTEM · Administration Console · quyền và phạm vi của tài khoản đang đăng nhập.</p></div></header>
    <nav className="iw-tabs" aria-label="Công việc và tài khoản">{tabs.map(item => <Link key={item.id} to={'/admin/account?tab=' + item.id} aria-current={tab === item.id ? 'page' : undefined}>{item.label}</Link>)}</nav>
    <p className="ap-work-links"><Link to="/admin/platform/iam-invitations">Kiểm tra lời mời IAM</Link><Link to="/admin/audit/iam">Xem thao tác IAM của tôi</Link></p>
    {!valid ? <SourceState state="FORBIDDEN" title="Mục tài khoản không hợp lệ">Chọn chức năng từ thanh điều hướng.</SourceState> : <>
      {loading && <p role="status">Đang xác minh tài khoản hiện hành…</p>}
      {error && <section className="ap-panel"><p role="alert">{identityProblem(error)}</p><button className="ap-secondary" onClick={() => setAttempt(value => value + 1)}>Thử tải lại tài khoản</button></section>}
      {profile && !error && <>
        {tab === 'profile' && <div className="ap-review-layout"><section className="ap-panel iw-account"><div className="ap-v2-title"><h2>Tài khoản & Quyền hiện hành</h2><button className="ap-secondary" onClick={() => setAttempt(value => value + 1)}>Làm mới tài khoản</button></div><dl><dt>Tên hiển thị</dt><dd>{profile.displayName}</dd><dt>Tên đăng nhập</dt><dd>{profile.username}</dd><dt>Email đã ẩn</dt><dd>{profile.emailMasked}</dd><dt>Mã tài khoản</dt><dd><code>{profile.id}</code></dd><dt>Context</dt><dd>SYSTEM · Administration Console</dd><dt>Môi trường</dt><dd>Chưa được API tài khoản cung cấp</dd></dl></section><aside className="ap-panel ap-review-archive"><h3>Vai trò & Phạm vi hiện hành</h3><ul>{profile.grants.map(grant => <li key={grant.role}><strong>{grant.role}</strong> · {grant.scopeType}<p><code>{grant.scopeId}</code></p></li>)}</ul><p>Thông tin lấy từ phiên hiện hành. Không có thông tin đơn vị, chức danh hoặc Station/Hub trong nguồn này.</p><Link to="/admin/security/staff">Mở Nhân sự & Bảo mật</Link></aside></div>}
        {['queue', 'approvals'].includes(tab) && <SourceState state="FORBIDDEN" title="Chưa có quyền công việc">Tài khoản IAM hiện tại chưa có capability công việc và xét duyệt Merchant. Cần quyền được Backend cấp riêng theo phạm vi; quyền quản lý Identity không cấp quyền Operations hoặc Finance.</SourceState>}
        {tab === 'notifications' && <SourceState state="UNAVAILABLE" title="Thông báo Admin chưa có nguồn">Email kích hoạt tài khoản không phải hộp thông báo Admin. Chưa có API hộp thông báo theo tài khoản hiện hành.</SourceState>}
        {tab === 'security' && <section className="ap-panel"><h2>Bảo mật phiên quản trị</h2><p>Đăng xuất ở header thu hồi phiên hiện tại. Máy chủ kiểm tra lại hiệu lực phiên và quyền khi gọi API.</p><Link to="/admin/security?tab=events">Xem sự kiện phiên của tôi</Link><SourceState state="UNAVAILABLE" title="MFA & danh sách phiên">Chưa có API SYSTEM cho đăng ký MFA, đổi mật khẩu, danh sách thiết bị hoặc đăng xuất phiên khác.</SourceState></section>}
        {tab === 'preferences' && <section className="ap-panel"><h2>Tùy chọn hiển thị</h2><dl><dt>Ngôn ngữ</dt><dd>Tiếng Việt</dd><dt>Múi giờ hiển thị chung</dt><dd>Giờ Việt Nam · UTC+07:00; bộ lọc sự kiện ghi rõ giờ máy bạn</dd><dt>Chuyển động</dt><dd>Theo tùy chọn giảm chuyển động của hệ điều hành</dd></dl><p>Chưa có nguồn lưu tùy chọn cá nhân hoặc thông báo.</p></section>}
        {tab === 'help' && <section className="ap-panel"><h2>Trợ giúp tài khoản quản trị</h2><p>Kiểm tra vai trò và phạm vi trong My Profile trước khi xử lý công việc. Khi thiếu quyền, liên hệ người phụ trách cấp quyền của nhóm.</p><p>Nếu phiên hết hạn hoặc bị thu hồi, đăng nhập lại. Không gửi mật khẩu, token hay đường dẫn kích hoạt khi báo lỗi.</p><Link to="/admin/account?tab=profile">Xem tài khoản và quyền của tôi</Link></section>}
      </>}
    </>}
  </InternalShell>;
}

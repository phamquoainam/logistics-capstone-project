import { useSearchParams, Link } from 'react-router-dom';
import type { AdminContext } from './data';
import { AccountContext } from './ConsoleViews';
import MerchantWork from './MerchantWork';
import AdminNotifications from './AdminNotifications';
import { SourceState } from '../internal/InternalShell';

import type { merchantWorkAccess } from './governance';

export default function AdminWorkCenter({ context, capabilities, work, loading, notificationScope = '' }: {
  context: AdminContext; capabilities: readonly string[]; work: ReturnType<typeof merchantWorkAccess>;
  loading: boolean; notificationScope?: string;
}) {
  const [params, setParams] = useSearchParams(), tab = params.get('tab') ?? 'queue';
  const allowed = tab === 'approvals' ? work.canApprove : work.canRead;
  const tabs = [{ id: 'queue', label: 'My Queue' }, { id: 'approvals', label: 'Approvals' }, { id: 'notifications', label: 'Notifications' }, { id: 'profile', label: 'Profile' }, { id: 'security', label: 'MFA & Sessions' }, { id: 'preferences', label: 'Preferences' }, { id: 'help', label: 'Help' }];
  const valid = [...params.keys()].every(key => key === 'tab') && params.getAll('tab').length <= 1 && tabs.some(item => item.id === tab);
  return <section className="ap-work-center" aria-label="Trung tâm công việc Admin">
    <div className="iw-tabs" role="tablist" aria-label="Công việc và tài khoản">{tabs.map((item, index) => <button key={item.id} id={'admin-account-tab-' + item.id} type="button" role="tab" aria-selected={valid && tab === item.id} aria-controls="admin-account-panel" tabIndex={valid ? tab === item.id ? 0 : -1 : index === 0 ? 0 : -1} onClick={() => setParams({ tab: item.id })} onKeyDown={event => {
      const next = event.key === 'ArrowRight' ? (index + 1) % tabs.length : event.key === 'ArrowLeft' ? (index - 1 + tabs.length) % tabs.length : event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length - 1 : -1;
      if (next < 0) return; event.preventDefault(); event.currentTarget.parentElement?.querySelectorAll<HTMLButtonElement>('[role="tab"]')[next]?.focus(); setParams({ tab: tabs[next].id });
    }}>{item.label}</button>)}</div>
    {!valid ? <p role="alert">Mục tài khoản không hợp lệ.</p> : <div id="admin-account-panel" role="tabpanel" aria-labelledby={'admin-account-tab-' + tab} tabIndex={0}>
    {['queue', 'approvals'].includes(tab) && (loading ? <p role="status">Đang kiểm tra phạm vi công việc…</p> : allowed ? <MerchantWork key={tab} initialKind={tab === 'approvals' ? 'MERCHANT_DECISION' : ''} /> : <SourceState state="FORBIDDEN" title="Chưa có quyền công việc">{tab === 'approvals' ? 'Cần quyền đọc công việc, đọc hồ sơ và ra quyết định trong cùng một chính sách còn hiệu lực.' : 'Cần quyền đọc công việc và đọc hồ sơ trong cùng một chính sách còn hiệu lực.'}</SourceState>)}
    {['queue', 'approvals'].includes(tab) && capabilities.length > 0 && <p className="ap-work-links"><Link to="/admin/governance/authority">Quyền xét duyệt & nguyên tắc độc lập</Link>{capabilities.includes('audit.read') && <Link to="/admin/audit">Lịch sử quản trị</Link>}</p>}
    {tab === 'notifications' && (context.permissions.includes('ADMIN_MERCHANT_READ') && notificationScope ? <AdminNotifications key={context.accountId + ':' + context.environment + ':' + notificationScope} /> : <SourceState state="FORBIDDEN" title="Chưa có quyền thông báo phân công">Cần quyền đọc Merchant và phạm vi công việc, đọc hồ sơ, thẩm định hiện hành. Thông báo bảo mật, mạng lưới và tích hợp chưa có nguồn.</SourceState>)}
    {tab === 'profile' && <AccountContext context={context} />}
    {tab === 'help' && <section className="ap-panel"><h2>Trợ giúp tài khoản quản trị</h2><p>Kiểm tra quyền hiện hành trong Profile và chỉ xử lý công việc trong phạm vi được giao. Khi thiếu quyền hoặc cần hỗ trợ, liên hệ người phụ trách của nhóm.</p><p>Không gửi mật khẩu, token hay đường dẫn kích hoạt khi báo lỗi. Phiên hết hạn hoặc bị thu hồi cần đăng nhập lại.</p></section>}
    {tab === 'security' && <section className="ap-panel"><h2>Bảo mật phiên quản trị</h2><dl><dt>Context đang dùng</dt><dd>SYSTEM · Administration Console</dd><dt>Phiên hiện tại</dt><dd>Đã được Backend xác thực; kiểm tra lại quyền khi gọi API.</dd></dl><p>Đăng xuất ở header thu hồi phiên hiện tại. Thay đổi quyền làm mất hiệu lực phiên theo Identity policy.</p><SourceState state="UNAVAILABLE" title="MFA & danh sách phiên">Chưa có API Admin cho đăng ký MFA, liệt kê thiết bị, đổi mật khẩu hoặc đăng xuất phiên khác. Không sử dụng luồng Customer để thay đổi credential SYSTEM.</SourceState></section>}
    {tab === 'preferences' && <section className="ap-panel"><h2>Tùy chọn hiển thị</h2><dl><dt>Ngôn ngữ</dt><dd>Tiếng Việt</dd><dt>Múi giờ thống kê</dt><dd>{context.timeZone}</dd><dt>Chuyển động</dt><dd>Theo tùy chọn giảm chuyển động của hệ điều hành.</dd></dl><p>Chưa lưu tùy chọn thông báo hoặc dashboard vào tài khoản khi chưa có contract AccountPreference.</p></section>}
    </div>}
  </section>;
}

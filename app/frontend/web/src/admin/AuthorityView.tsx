import { Link } from 'react-router-dom';
import type { Assignment } from './governance';
import { SourceState } from '../internal/InternalShell';

/** Own current authority only, read through the approved governance-context API. */
export default function AuthorityView({ assignments, canApprove, onRefresh }: {
  assignments: readonly Assignment[];
  canApprove: boolean;
  onRefresh: () => void;
}) {
  return <section className="ap-authority" aria-label="Thẩm quyền xét duyệt hiện hành">
    <div className="ap-v2-title"><div><h2>Authority Matrix</h2><p>Quyền xét duyệt còn hiệu lực của bạn theo từng phạm vi.</p></div><button className="ap-secondary" onClick={onRefresh}>Đối chiếu quyền hiện hành</button></div>
    <section className="ap-panel"><div className="ap-table-scroll"><table data-records=""><thead><tr><th>Phạm vi</th><th>Định danh</th><th>Quyền</th><th>Phiên bản</th><th>Hiệu lực đến</th></tr></thead><tbody>{assignments.map(a => <tr key={a.id}><td data-label="Phạm vi">{a.scopeType === 'POLICY' ? 'Merchant Policy' : 'Organization'}</td><td data-label="Định danh"><code>{a.policyId ?? a.organizationId}</code></td><td data-label="Quyền">{a.permissions.map(p => <span className="ap-capability" key={p}>{p}</span>)}</td><td data-label="Phiên bản">{a.version}</td><td data-label="Hiệu lực đến">{new Date(a.expiresAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</td></tr>)}</tbody></table></div></section>
    <section className="ap-panel"><h2>Maker–Checker · Merchant Application</h2><ol className="ap-authority-steps"><li>Customer nộp revision với liên hệ và bằng chứng đã xác minh.</li><li>Reviewer được phân công thực hiện checklist trên đúng revision.</li><li>Decider độc lập, có scope hiện hành, xác thực lại trước quyết định.</li><li>Backend kiểm tra version, xung đột và authority; activation Organization/Owner phải nguyên tử.</li></ol><p>Không tự duyệt hồ sơ của mình. Người thẩm định phải còn quyền tại thời điểm xét duyệt. Approval không cấp quyền Carrier, Finance hoặc Identity Management.</p>{canApprove && <Link className="ap-secondary" to="/admin/account?tab=approvals">Xem quyết định đang chờ của tôi</Link>}</section>
    <SourceState state="UNAVAILABLE" title="Delegated Authority & Approval Policy Management">Registry loại quyết định, hạn mức, ủy quyền có thời hạn và phát hành policy cho Pricing, Claims, Finance, IAM hoặc Release chưa có technical contract được duyệt. Trang này chỉ hiển thị quyền hiện hành.</SourceState>
  </section>;
}

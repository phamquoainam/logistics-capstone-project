import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { adminSession, AdminSessionError } from './session';
import { identityProblem, identityStatus, maskIdentityEmail, parseIdentityAccount } from './identity-data';
import type { IdentityAccount, IdentityProvisionInput, IdentityScope } from './identity-data';

export default function ProvisionIdentity({ scope, block }: { scope: IdentityScope; block: (blocked: boolean) => void }) {
  const [username, setUsername] = useState(''), [displayName, setDisplayName] = useState(''), [email, setEmail] = useState(''), [confirmed, setConfirmed] = useState(false);
  const [busy, setBusy] = useState(false), [error, setError] = useState(''), [uncertain, setUncertain] = useState(false), [created, setCreated] = useState<IdentityAccount>();
  const pending = useRef<{ input: IdentityProvisionInput; key: string } | undefined>(undefined), running = useRef(false);
  const lifetime = useRef({ active: true });
  useEffect(() => { const owner = { active: true }; lifetime.current = owner; return () => { owner.active = false; }; }, []);
  useEffect(() => { block(busy || uncertain); return () => block(false); }, [block, busy, uncertain]);
  useEffect(() => { if (!uncertain) return; const warn = (event: BeforeUnloadEvent) => event.preventDefault(); window.addEventListener('beforeunload', warn); return () => window.removeEventListener('beforeunload', warn); }, [uncertain]);
  async function submit() {
    if (running.current || !confirmed) return;
    const command = pending.current ?? { key: crypto.randomUUID(), input: { username, displayName, email, grants: [{ role: 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: scope.id }] } };
    pending.current = command; running.current = true; setBusy(true); setError(''); setCreated(undefined); const owner = lifetime.current;
    try {
      const result = await adminSession.identityProvision(command.input, command.key, value => parseIdentityAccount(value, undefined, scope.id));
      if (!owner.active) return;
      setCreated(result); pending.current = undefined; setUncertain(false); setUsername(''); setDisplayName(''); setEmail(''); setConfirmed(false);
    } catch (failure) {
      if (!owner.active) return;
      const code = failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE'; setError(code);
      if (code === 'OUTCOME_UNKNOWN') setUncertain(true); else { pending.current = undefined; setUncertain(false); }
    } finally { running.current = false; if (owner.active) setBusy(false); }
  }
  return <div className="ap-review-layout"><section className="ap-panel ps-provision" aria-labelledby="iam-provision-title">
    <h2 id="iam-provision-title">Cấp tài khoản quản trị IAM</h2>

    <form onSubmit={event => { event.preventDefault(); void submit(); }}>
      <fieldset disabled={busy || uncertain}>
        <label htmlFor="iam-username">Tên đăng nhập</label><input id="iam-username" autoComplete="off" autoCapitalize="none" spellCheck={false} required value={username} onChange={event => setUsername(event.target.value)} />
        <label htmlFor="iam-display-name">Tên hiển thị</label><input id="iam-display-name" autoComplete="off" required value={displayName} onChange={event => setDisplayName(event.target.value)} />
        <label htmlFor="iam-email">Email nhận lời mời</label><input id="iam-email" type="email" autoComplete="off" required maxLength={254} value={email} onChange={event => setEmail(event.target.value)} />

        <label className="ps-confirm"><input type="checkbox" checked={confirmed} required onChange={event => setConfirmed(event.target.checked)} />Tôi xác nhận cấp quyền quản trị IAM trong phạm vi trên cho tài khoản này.</label>
      </fieldset>
      {error && <p role="alert" className="ap-error">{identityProblem(error)}</p>}
      {uncertain && <p role="alert">Chưa xác định kết quả. Nội dung và mã yêu cầu được giữ nguyên trong phiên này; chỉ thử lại đúng yêu cầu, không tải lại hoặc đóng trang.</p>}
      <button className="ap-primary" type="submit" disabled={busy || !confirmed}>{busy ? 'Đang cấp tài khoản…' : uncertain ? 'Thử lại đúng yêu cầu cấp tài khoản' : 'Xác nhận cấp tài khoản IAM'}</button>
    </form>
    {created && <div className="ps-success" role="status"><strong>Máy chủ đã xác nhận yêu cầu cấp tài khoản.</strong><p>{created.displayName} · {created.username} · {maskIdentityEmail(created.email)}</p><p>Trạng thái hiện hành: {identityStatus[created.status]}. {created.status === 'PENDING_ACTIVATION' ? 'Lời mời đã được đưa vào hàng đợi; chưa xác nhận email đã được gửi.' : 'Phản hồi này không tạo thêm phiên đăng nhập.'}</p><Link to="/admin/security/staff">Mở danh bạ IAM</Link></div>}
  </section>
    <aside className="ap-panel ap-review-archive">
      <h3>Quyền được cấp</h3>
        <div className="ps-scope"><strong>IDENTITY_MANAGEMENT · IDENTITY</strong><p>{scope.displayName}</p><code>{scope.id}</code></div>
    <p>Chỉ cấp quyền quản trị Identity trong cùng SYSTEM realm. Tài khoản mới chờ người nhận xác minh email và đặt mật khẩu; chưa có phiên đăng nhập.</p>
    </aside>
  </div>;
}

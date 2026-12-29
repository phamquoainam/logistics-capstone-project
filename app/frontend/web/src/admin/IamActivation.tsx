import ArgoBrand from '../Brand';
import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { acceptIamInvitation, clearIamInvitation, hasIamInvitation, IamInvitationError } from './iam-invitation';

export default function IamActivation() {
  const navigate = useNavigate(), running = useRef(false), pending = useRef<{ password: string; key: string } | undefined>(undefined);
  const [password, setPassword] = useState(''), [confirmation, setConfirmation] = useState(''), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState('');
  const available = hasIamInvitation() && location.protocol === 'https:';
  const lifetime = useRef({ active: true });
  useEffect(() => { const owner = { active: true }; lifetime.current = owner; return () => { owner.active = false; pending.current = undefined; }; }, []);
  useEffect(() => { if (!uncertain) return; const warn = (event: BeforeUnloadEvent) => event.preventDefault(); window.addEventListener('beforeunload', warn); return () => window.removeEventListener('beforeunload', warn); }, [uncertain]);
  const messages: Record<string, string> = {
    PASSWORD_MISMATCH: 'Hai mật khẩu chưa trùng khớp.', PASSWORD_INVALID: 'Mật khẩu cần ít nhất 15 ký tự và tối đa 72 byte UTF-8.',
    TOKEN_INVALID_OR_EXPIRED: 'Lời mời không còn hợp lệ. Hãy liên hệ quản trị viên để gửi lại lời mời.',
    RATE_LIMITED: 'Có quá nhiều yêu cầu. Hãy chờ rồi thử lại.', NETWORK_UNAVAILABLE: 'Chưa lấy được thông tin xác minh. Hãy thử lại.',
    OUTCOME_UNKNOWN: 'Chưa xác định kết quả. Giữ nguyên trang này và chỉ thử lại đúng yêu cầu; không đổi mật khẩu hoặc tải lại trang.',
    ACCESS_DENIED: 'Yêu cầu bị từ chối. Hãy mở lời mời bằng phiên trình duyệt riêng cho quản trị IAM.',
    IDEMPOTENCY_CONFLICT: 'Yêu cầu không khớp lần gửi trước. Liên hệ quản trị viên để kiểm tra.',
  };
  async function submit() {
    if (running.current || !available) return;
    if (!pending.current && password !== confirmation) { setError('PASSWORD_MISMATCH'); return; }
    const command = pending.current ?? { password, key: crypto.randomUUID() }; pending.current = command;
    running.current = true; setBusy(true); setError(''); const owner = lifetime.current;
    try {
      await acceptIamInvitation(command.password, command.key);
      if (owner.active) { pending.current = undefined; setPassword(''); setConfirmation(''); navigate('/admin/login', { replace: true, state: { activated: true } }); }
    } catch (failure) {
      if (!owner.active) return;
      const code = failure instanceof IamInvitationError ? failure.code : 'OUTCOME_UNKNOWN'; setError(code);
      if (code === 'OUTCOME_UNKNOWN') setUncertain(true);
      else { pending.current = undefined; setUncertain(false); setPassword(''); setConfirmation(''); if (['TOKEN_INVALID_OR_EXPIRED', 'IDEMPOTENCY_CONFLICT'].includes(code)) clearIamInvitation(); }
    } finally { running.current = false; if (owner.active) setBusy(false); }
  }
  return <main className="iw-admin ap-root ap-login">
    <header><Link className="ap-brand" to="/admin/login" onClick={clearIamInvitation}><ArgoBrand /><span>Quản trị danh tính</span></Link></header>
    <section className="ap-login-card ap-activation" aria-labelledby="iam-activation-title">
    <h1 id="iam-activation-title">Kích hoạt tài khoản IAM</h1>
    {available ? <><p>Xác minh email và đặt mật khẩu cho tài khoản quản trị IAM. Hoàn tất bước này rồi đăng nhập riêng.</p><form onSubmit={event => { event.preventDefault(); void submit(); }}>
      <fieldset disabled={busy || uncertain}><label htmlFor="iam-new-password">Mật khẩu mới</label><input id="iam-new-password" type="password" autoComplete="new-password" required value={password} onChange={event => setPassword(event.target.value)} /><label htmlFor="iam-confirm-password">Nhập lại mật khẩu</label><input id="iam-confirm-password" type="password" autoComplete="new-password" required value={confirmation} onChange={event => setConfirmation(event.target.value)} /></fieldset>
      <p className="ap-access-help">Ít nhất 15 ký tự, tối đa 72 byte UTF-8. Không chia sẻ mật khẩu hoặc liên kết này.</p>
      <button className="ap-primary" type="submit" disabled={busy}>{busy ? 'Đang xác minh…' : uncertain ? 'Thử lại đúng yêu cầu kích hoạt' : 'Xác minh và đặt mật khẩu IAM'}</button>
    </form></> : <p>Chưa có lời mời IAM hợp lệ. Hãy mở liên kết HTTPS mới nhất; lời mời kiểu cũ cần được quản trị viên gửi lại.</p>}
    {error && <p role="alert" className="ap-error">{messages[error] ?? 'Chưa thể xác minh lời mời IAM. Hãy liên hệ quản trị viên.'}</p>}
    {uncertain ? <p>Yêu cầu và mật khẩu chỉ được giữ tạm trong bộ nhớ để thử lại.</p> : <Link to="/admin/login" onClick={clearIamInvitation}>Về đăng nhập</Link>}
  </section></main>;
}

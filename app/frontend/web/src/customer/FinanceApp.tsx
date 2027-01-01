import ReconciliationPage from './ReconciliationPage';
import { reconciliationTarget, reconciliationEnabled } from './reconciliation-target';
import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { useLocation } from 'react-router-dom';
import InternalShell from '../internal/InternalShell';
import { CustomerApiError } from './client';
import { financeChargesClient } from './finance-charges-client';
import FinanceChargeWorkbench from './FinanceChargeWorkbench';
import { clearFinanceInvitation, hasFinanceInvitation, withFinanceInvitation } from './finance-invitation-proof';
import CashierDeskPage from './CashierDeskPage';
import { journalTarget } from './cashier-target';
import './customer.css';
import './staff.css';

function message(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.code === 'OUTCOME_UNKNOWN' || error.status === 503) return 'Chưa xác định được kết quả. Kiểm tra nguồn hoặc gửi lại đúng yêu cầu kích hoạt ban đầu.';
    if (error.status === 403 || error.status === 404) return 'Chưa có quyền FINANCE_CHARGES_READ hiện hành. Kích hoạt tài khoản không tự cấp quyền xem cước.';
    if (error.status === 401 || error.code === 'INVALID_CREDENTIALS') return 'Thông tin đăng nhập không hợp lệ hoặc phiên Finance đã hết hiệu lực.';
  }
  return 'Kiểm tra thông tin và cấu hình LOCAL/TEST rồi thử lại.';
}
function FinanceLogin({ signIn, cashier = false }: { cashier?: boolean; signIn?: (email: string, password: string) => Promise<void> }) {
  const [email, setEmail] = useState(''), [password, setPassword] = useState(''), [confirmation, setConfirmation] = useState('');
  const [activate, setActivate] = useState(signIn ? false : hasFinanceInvitation), [proofId, setProofId] = useState(''), [token, setToken] = useState('');
  const [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const pending = useRef<{ password: string; key: string; proof: { proofId: string; token: string } } | null>(null), running = useRef(false);
  async function submit() {
    if (running.current) return;
    running.current = true; setBusy(true); setError(''); setNotice('');
    try {
      if (activate) {
        if (!pending.current) {
          if (password !== confirmation || [...password].length < 15 || new TextEncoder().encode(password).length > 72) throw new CustomerApiError('VALIDATION_FAILED');
          const invitation = hasFinanceInvitation() ? withFinanceInvitation((proofId, token) => ({ proofId, token })) : { proofId, token };
          pending.current = { password, key: crypto.randomUUID(), proof: invitation };
        }
        await financeChargesClient.accept(pending.current.password, pending.current.key, pending.current.proof);
        pending.current = null; clearFinanceInvitation(); setProofId(''); setToken(''); setActivate(false); setUncertain(false);
        setNotice('Đã kích hoạt. Đăng nhập bằng tài khoản được mời; quyền xem cước cần grant hiện hành.');
      } else await (signIn ?? financeChargesClient.login)(email, password);
    } catch (e) {
      const unknown = e instanceof CustomerApiError && (e.code === 'OUTCOME_UNKNOWN' || e.status === 503);
      setUncertain(activate && unknown); if (!unknown) pending.current = null; setError(cashier
        ? (e instanceof CustomerApiError && e.status === 401 ? message(e) : 'Không thể xác minh phiên thu ngân. Kiểm tra thông tin đăng nhập.')
        : signIn ? 'Không thể đăng nhập. Kiểm tra tài khoản Finance và thử lại.' : message(e));
    } finally { setPassword(''); setConfirmation(''); running.current = false; setBusy(false); }
  }
  return <section className="staff-auth-card"><h1>{activate ? 'Kích hoạt nhân viên Finance' : 'Đăng nhập Finance'}</h1>
    {cashier ? <p>Dùng tài khoản Finance được phân công tại trạm để xem sổ nộp COD của ca đang mở.</p>
      : signIn ? <p>Đăng nhập để tra cứu các kỳ đối soát COD được phân công.</p> : <p>Phiên Finance riêng cho nghĩa vụ cước được cấp quyền. Tài khoản Customer, CSKH, Operations, Pricing hoặc Admin không thay thế quyền Finance.</p>}
    <form onSubmit={e => { e.preventDefault(); void submit(); }}><fieldset disabled={busy || uncertain}>
      {activate ? hasFinanceInvitation() ? <p>Đã nhận lời mời Finance trong bộ nhớ tạm. Nội dung proof đã được xóa khỏi địa chỉ trang.</p> : <><label>Mã proofId từ email<input required autoComplete="off" value={proofId} onChange={e => setProofId(e.target.value)} /></label><label>Token lời mời<input required type="password" autoComplete="off" value={token} onChange={e => setToken(e.target.value)} /></label></>
        : <label>Email nhân viên<input required type="email" autoComplete="username" value={email} onChange={e => setEmail(e.target.value)} /></label>}
      <label>{activate ? 'Mật khẩu mới (15 ký tự, tối đa 72 byte)' : 'Mật khẩu'}<input required type="password" maxLength={256} autoComplete={activate ? 'new-password' : 'current-password'} value={password} onChange={e => setPassword(e.target.value)} /></label>
      {activate && <label>Nhập lại mật khẩu<input required type="password" autoComplete="new-password" value={confirmation} onChange={e => setConfirmation(e.target.value)} /></label>}
    </fieldset>{error && <p role="alert">{error}</p>}{notice && <p role="status">{notice}</p>}
      <button className="cp-primary" disabled={busy} type="submit">{busy ? 'Đang xử lý…' : uncertain ? 'Gửi lại đúng yêu cầu kích hoạt' : activate ? 'Kích hoạt' : 'Đăng nhập'}</button>
    </form>
    {!signIn && !uncertain && <button className="ap-secondary" disabled={busy} onClick={() => { setActivate(!activate); setPassword(''); setConfirmation(''); setError(''); setNotice(''); }}>{activate ? 'Quay lại đăng nhập' : 'Có lời mời Finance'}</button>}
  </section>;
}
export default function FinanceApp() {
  const { pathname } = useLocation();
  if (pathname === '/finance/cashier' && journalTarget)
    return <CashierDeskPage target={journalTarget} loginForm={login => <FinanceLogin cashier signIn={login} />} />;
  if (pathname === '/finance/reconciliation' && reconciliationEnabled)
    return <ReconciliationPage organization={reconciliationTarget ?? ''}
      loginForm={signIn => <FinanceLogin signIn={signIn} />} />;
  return <FinanceChargesPage />;
}

function FinanceChargesPage() {
  const session = useSyncExternalStore(financeChargesClient.subscribe, financeChargesClient.getSnapshot, financeChargesClient.getSnapshot), location = useLocation();
  const [error, setError] = useState('');
  useEffect(() => { void financeChargesClient.initialize(); }, []);
  return <InternalShell portal="finance" contextLabel="FINANCE" name="Nhân viên Finance" path={location.pathname} environment={session.subject?.environment}
    authenticated={session.status === 'authenticated'} logoutLabel="Đăng xuất Finance"
    logout={session.status === 'authenticated' ? () => { void financeChargesClient.logout().catch(e => setError(message(e))); } : undefined}>
    {error && <p role="alert">{error}</p>}{session.status === 'loading' ? <p role="status">Đang kiểm tra phiên Finance…</p>
      : session.status === 'authenticated' && session.subject ? <FinanceChargeWorkbench key={session.subject.accountId + ':' + session.subject.realmId + ':' + session.subject.permissionVersion} client={financeChargesClient} /> : <FinanceLogin />}
  </InternalShell>;
}

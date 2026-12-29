import ArgoBrand from '../Brand';
import StationCounter from './StationCounter';
import StationReturns from './StationReturns';
import StationHandbacks from './StationHandbacks';
import { showStationHandbacks } from '../internal/handback-feature';
import StationPickupDispatch from './StationPickupDispatch';
import StationPickupReceiving from './StationPickupReceiving';
import CashierAssignmentPage from './CashierAssignmentPage';
import { assignmentEnabled } from './cashier-assignment-data';
import StationDeliveryAssignments from './StationDeliveryAssignments';
import StationDeliveryEligibility from './StationDeliveryEligibility';
import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import type { ReactNode } from 'react';
import { Link, Navigate, Route, Routes, useNavigate } from 'react-router-dom';
import { operationsClient } from './operations-client';
import { clearOperationsInvitation, hasOperationsInvitation } from './operations-invitation-proof';
import StationOperations from './StationOperations';
import StationInventory from './StationInventory';
import StationSorting from './StationSorting';
import StationManifests from './StationManifests';
import StationTransfers from './StationTransfers';
import StationLinehaulIncidents from './StationLinehaulIncidents';
import StationHandovers from './StationHandovers';
import StationReceiving from './StationReceiving';
import { CustomerApiError } from './client';
import InternalShell from '../internal/InternalShell';
import './customer.css';
import './staff.css';
import { hasOperationsAccess, operationsScreens, type OperationsScreen } from './operations-access';
import OperationsDashboard from './OperationsDashboard';
import './operations.css';

function errorText(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.code === 'INVALID_CREDENTIALS') return 'Email hoặc mật khẩu chưa đúng, hoặc tài khoản Operations chưa được kích hoạt.';
    if (error.code === 'TOKEN_INVALID_OR_EXPIRED') return 'Lời mời đã hết hạn hoặc không còn hiệu lực. Liên hệ người quản trị lời mời.';
    if (error.code === 'OUTCOME_UNKNOWN') return 'Chưa xác định được kết quả. Chỉ thử lại đúng yêu cầu vừa gửi; không thay đổi mật khẩu.';
    if (error.status === 429) return 'Bạn đã gửi quá nhiều yêu cầu. Vui lòng chờ rồi thử lại.';
  }
  return 'Chưa thể hoàn tất. Kiểm tra cấu hình Local/Test hoặc liên hệ người quản trị.';
}
function Frame({ title, children }: { title: string; children: ReactNode }) {
  return <main className="cp-app staff-page iw-ops ops-access"><header className="staff-header"><Link to="/ops/login"><ArgoBrand /></Link><span>Không gian Operations</span></header><section className="staff-auth-card"><h1>{title}</h1>{children}</section></main>;
}
function StaffLogin() {
  const session = useSyncExternalStore(operationsClient.subscribe, operationsClient.getSnapshot, operationsClient.getSnapshot);
  const [email, setEmail] = useState(''), [password, setPassword] = useState(''), [error, setError] = useState(''), [busy, setBusy] = useState(false);
  const running = useRef(false);
  const [visible, setVisible] = useState(false);
  if (session.status === 'authenticated') return <Navigate to="/ops/station" replace />;
  return <Frame title="Đăng nhập Operations"><p>Dành cho tài khoản nhân viên đã được xác minh.</p><form onSubmit={event => { event.preventDefault(); if (running.current) return; running.current = true; setBusy(true); setError(''); void operationsClient.login(email, password).catch(e => setError(errorText(e))).finally(() => { setPassword(''); setVisible(false); setBusy(false); running.current = false; }); }}><fieldset disabled={busy}><label htmlFor="staff-email">Email nhân viên</label><input id="staff-email" type="email" required autoComplete="username" maxLength={254} value={email} onChange={e => setEmail(e.target.value)} /><label htmlFor="staff-password">Mật khẩu</label><div className="ap-password"><input id="staff-password" type={visible ? 'text' : 'password'} required autoComplete="current-password" maxLength={256} value={password} onChange={e => setPassword(e.target.value)} />
    <button type="button" aria-label={visible ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'} aria-pressed={visible}
      onClick={() => setVisible(current => !current)}>{visible ? 'Ẩn' : 'Hiện'}</button></div></fieldset>{error && <p role="alert">{error}</p>}<button className="cp-primary" disabled={busy} type="submit">{busy ? 'Đang đăng nhập…' : 'Đăng nhập'}</button></form></Frame>;
}
function StaffActivate() {
  const navigate = useNavigate(), [available] = useState(hasOperationsInvitation);
  const [password, setPassword] = useState(''), [confirmation, setConfirmation] = useState(''), [error, setError] = useState(''), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false);
  const running = useRef(false), pending = useRef<{ password: string; key: string } | undefined>(undefined);
  useEffect(() => () => { pending.current = undefined; }, []);
  async function submit() {
    if (running.current) return;
    if (!pending.current) { if (password !== confirmation || [...password].length < 15 || new TextEncoder().encode(password).length > 72) { setError('Mật khẩu cần ít nhất 15 ký tự, tối đa 72 byte và nhập lại trùng khớp.'); return; } pending.current = { password, key: crypto.randomUUID() }; }
    running.current = true; setBusy(true); setError('');
    try { await operationsClient.accept(pending.current.password, pending.current.key); pending.current = undefined; navigate('/ops/login', { replace: true }); }
    catch (e) { const unknown = e instanceof CustomerApiError && (e.code === 'OUTCOME_UNKNOWN' || e.status === 503); setUncertain(unknown); if (!unknown) pending.current = undefined; setError(errorText(e)); }
    finally { setPassword(''); setConfirmation(''); setBusy(false); running.current = false; }
  }
  return <Frame title="Kích hoạt tài khoản Operations">{!available ? <p role="alert">Mở liên kết lời mời còn hiệu lực trong email để tiếp tục.</p> : <><p>Xác minh email và đặt mật khẩu cho tài khoản nhân viên. Lời mời có hiệu lực 24 giờ và chỉ dùng một lần.</p><form onSubmit={e => { e.preventDefault(); void submit(); }}><fieldset disabled={busy || uncertain}><label htmlFor="staff-new-password">Mật khẩu mới</label><input id="staff-new-password" type="password" autoComplete="new-password" required maxLength={72} value={password} onChange={e => setPassword(e.target.value)} /><label htmlFor="staff-confirm-password">Nhập lại mật khẩu</label><input id="staff-confirm-password" type="password" autoComplete="new-password" required maxLength={72} value={confirmation} onChange={e => setConfirmation(e.target.value)} /></fieldset>{error && <p role="alert">{error}</p>}<button className="cp-primary" disabled={busy} type="submit">{busy ? 'Đang xác minh…' : uncertain ? 'Thử lại đúng yêu cầu' : 'Kích hoạt tài khoản'}</button></form></>}<Link to="/ops/login" onClick={clearOperationsInvitation}>Về đăng nhập Operations</Link></Frame>;
}
const counterEnabled = import.meta.env.VITE_STATION_COUNTER === 'true';

type Screen = OperationsScreen | 'dashboard' | 'shipments';
function enabled(screen: Screen, environment: 'TEST' | 'LOCAL') {
  switch (screen) {
    case 'counter': return counterEnabled && environment === 'TEST';
    case 'cashier-shifts': return assignmentEnabled && environment === 'TEST';
    case 'returns': return operationsClient.physicalReturnsEnabled && environment === 'TEST';
    case 'handbacks': return showStationHandbacks(environment);
    case 'pickup-requests': return import.meta.env.VITE_PICKUP_DISPATCH === '1';
    case 'pickup-receiving': return import.meta.env.VITE_PICKUP_RECEIVING_ENABLED === 'true';
    default: return true;
  }
}

function OperationsStation({ screen }: { screen: Screen }) {
  const state = useSyncExternalStore(operationsClient.subscribe, operationsClient.getSnapshot);
  if (state.status === 'loading') return <Frame title="Đang kiểm tra phiên đăng nhập"><p role="status">Vui lòng chờ trong giây lát…</p></Frame>;
  if (state.status !== 'authenticated' || !state.subject) return <Navigate to="/ops/login" replace />;
  if (!enabled(screen, state.subject.environment)) return <Navigate to="/ops/station" replace />;
  return <Workspace key={[state.subject.accountId, screen].join('/')} screen={screen} subject={state.subject} />;
}

function Workspace({ screen, subject }: { screen: Screen; subject: { displayName: string; environment: 'TEST' | 'LOCAL' } }) {
  const [error, setError] = useState('');
  const [revision, setRevision] = useState(0);
  const [initial, setInitial] = useState(operationsClient.currentSites);
  const rows = useSyncExternalStore(operationsClient.observeSites, operationsClient.currentSites);
  // Every view reads its own directory before selecting a site. Ignore the previous route's snapshot.
  const verified = initial !== rows;
  const until = verified ? Math.min(...rows.map(site => site.until)) : Infinity;
  useEffect(() => {
    if (!Number.isFinite(until)) return;
    let timer: number;
    function check() {
      window.clearTimeout(timer);
      const left = until - Date.now();
      if (left > 0) timer = window.setTimeout(check, Math.min(2147483647, left));
      else {
        setInitial(rows);
        setRevision(n => n + 1);
      }
    }
    check();
    window.addEventListener('focus', check);
    document.addEventListener('visibilitychange', check);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener('focus', check);
      document.removeEventListener('visibilitychange', check);
    };
  }, [until, rows]);
  const paths = ['/ops/dashboard'];
  if (verified) for (const page of operationsScreens) {
    if (enabled(page, subject.environment) && rows.some(site => hasOperationsAccess(site, page))) paths.push('/ops/' + page);
  }
  if (verified && rows.some(site => site.permissions && hasOperationsAccess(site, 'inventory'))) paths.push('/ops/shipments');
  const path = '/ops/' + screen;
  const denied = verified && rows.some(site => site.permissions) && !paths.includes(path);
  return <InternalShell portal="ops" authenticated opsPaths={paths} path={path} name={subject.displayName} environment={subject.environment}
    logout={() => { void operationsClient.logout().catch(e => setError(errorText(e))); }}>
    {error && <p role="alert">{error}</p>}
    <div className="ops-view" key={revision}>
      {denied ? <section className="ops-unavailable">
        <h1>{screen === 'station' ? 'Tiếp nhận tại Station' : 'Chưa có quyền tác nghiệp'}</h1>
        <p role="alert">Không có điểm nào được cấp đủ quyền cho thao tác này. Kiểm tra lại phân công hoặc chọn công việc khác.</p>
        <Link to="/ops/dashboard" className="ap-primary">Tổng quan vận hành</Link>
        <button className="ap-secondary" onClick={() => { setInitial(rows); setRevision(n => n + 1); }}>Kiểm tra lại phân công</button>
      </section> : screen === 'dashboard' || screen === 'shipments' ? <OperationsDashboard shipments={screen === 'shipments'} /> : <>{screen === 'counter' ? <StationCounter /> : screen === 'returns' ? <StationReturns /> : screen === 'handbacks' ? <StationHandbacks /> : screen === 'pickup-requests' ? <StationPickupDispatch /> : screen === 'pickup-receiving' ? <StationPickupReceiving /> : screen === 'cashier-shifts' ? <CashierAssignmentPage /> : screen === 'linehaul-incidents' ? <StationLinehaulIncidents /> : screen === 'delivery-assignments' ? <StationDeliveryAssignments /> : screen === 'delivery-eligibility' ? <StationDeliveryEligibility /> : screen === 'inventory' ? <StationInventory /> : screen === 'sorting' ? <StationSorting /> : screen === 'manifests' ? <StationManifests /> : screen === 'transfers' ? <StationTransfers /> : screen === 'handovers' ? <StationHandovers /> : screen === 'receiving' ? <StationReceiving /> : <StationOperations subject={subject} client={operationsClient} embedded />}</>}
    </div>
  </InternalShell>;
}

export default function OperationsApp() {
  useEffect(() => { void operationsClient.initialize(); }, []);
  return <Routes>
    <Route path="/ops/login" element={<StaffLogin />} />
    <Route path="/ops/activate" element={<StaffActivate />} />
    <Route path="/ops" element={<Navigate to="/ops/dashboard" replace />} />
    <Route path="/ops/shipments" element={<OperationsStation screen="shipments" />} />
    <Route path="/ops/dashboard" element={<OperationsStation screen="dashboard" />} />
    {operationsScreens.map(screen => <Route key={screen} path={'/ops/' + screen} element={<OperationsStation screen={screen} />} />)}
    <Route path="*" element={<Navigate to="/ops/station" replace />} />
  </Routes>;
}

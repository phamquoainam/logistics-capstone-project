import { historyOnlyPermission, pickupDependencies, workforceGrantStatus, workforceSitePermissions, workforcePermissionsForPurpose } from './workforce-data';
import type { WorkforceSitePermission } from './workforce-data';
import { useCallback, useEffect, useRef, useState } from 'react';
import FinanceCapabilities from './FinanceCapabilities';
import { adminSession, AdminSessionError, workforceOperations } from './session';
import { identityStatus, identityUuid } from './identity-data';
import { parseWorkforcePage, parseWorkforceReceipt, parseWorkforceSites, parseWorkforceStaff, workforceProblem, workforcePurposes } from './workforce-data';
import type { WorkforcePage, WorkforcePurpose, WorkforceSiteGrant, WorkforceStaff, WorkforceWrite } from './workforce-data';

const localTime = (time: number) => { const date = new Date(time);return new Date(time - date.getTimezoneOffset() * 60000).toISOString().slice(0, 19); };
const errorCode = (failure: unknown) => failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE';
const dateText = (value: string) => new Date(value).toLocaleString('vi-VN');
/** Only the loaded Workforce records are known here. The server still decides effective access. */
function UnchangedSiteGrants({ id, rows, now }: { id: string; rows: WorkforceSiteGrant[]; now: number }) {
  if (!rows.length) return null;
  return <div id={id} className="ps-scope">
    <strong>Các quyền tại điểm này không thay đổi</strong>
    <ul>{rows.map(row => <li key={row.id}>
      {workforceSitePermissions[row.permission]} · {workforceGrantStatus(row, now)} · đến {dateText(row.effectiveTo)}
    </li>)}</ul>
    <p>Danh sách chỉ gồm các quyền đã tải từ hồ sơ nhân viên. Hệ thống kiểm tra quyền thực tế khi sử dụng.</p>
  </div>;
}

export default function Workforce({ block }: { block: (value: boolean) => void }) {
  const [page, setPage] = useState<WorkforcePage>(), [selected, setSelected] = useState<WorkforceStaff>(), [sites, setSites] = useState<WorkforceSiteGrant[]>();
  const [purpose, setPurpose] = useState(''), [state, setState] = useState(''), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [revision, setRevision] = useState(0);
  const [loading, setLoading] = useState(false), [busy, setBusy] = useState(false), [unknown, setUnknown] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [inviting, setInviting] = useState(false), [displayName, setDisplayName] = useState(''), [email, setEmail] = useState(''), [invitePurpose, setInvitePurpose] = useState<WorkforcePurpose>('SUPPORT'), [inviteReason, setInviteReason] = useState('');
  const [action, setAction] = useState<'resend' | 'cancel' | 'disable' | 'reactivate'>('resend'), [reason, setReason] = useState(''), [confirmed, setConfirmed] = useState(false);
  const [siteId, setSiteId] = useState(''), [permission, setPermission] = useState<WorkforceSitePermission>('SITE_READ'), [effectiveFrom, setEffectiveFrom] = useState(() => localTime(Date.now())), [effectiveTo, setEffectiveTo] = useState(() => localTime(Date.now() + 86400000)), [siteReason, setSiteReason] = useState('');
  const [revoking, setRevoking] = useState<WorkforceSiteGrant>(), [revokeReason, setRevokeReason] = useState(''), [revokeConfirmed, setRevokeConfirmed] = useState(false);
  const [observedAt, setObservedAt] = useState(Date.now);
  useEffect(() => {
    if (!sites?.length) return;
    const next = Math.min(...sites.filter(site => site.state === 'ACTIVE')
      .flatMap(site => [Date.parse(site.effectiveFrom), Date.parse(site.effectiveTo)]).filter(time => time > observedAt));
    if (!Number.isFinite(next)) return;
    const timer = window.setTimeout(() => setObservedAt(Date.now()), Math.min(2_147_483_647, Math.max(1, next - Date.now())));
    return () => window.clearTimeout(timer);
  }, [sites, observedAt]);
  const [financeLocked, setFinanceLocked] = useState(false);
  const pending = useRef<WorkforceWrite | undefined>(undefined), running = useRef(false), detailGeneration = useRef(0), lifetime = useRef({ active: true });
  const cursor = cursors[index], locked = busy || unknown || financeLocked, destructive = action === 'disable' || action === 'cancel';
  const financeUpdated = useCallback((version: number) => setSelected(item => item ? { ...item, version } : item), []);
  const clearStaff = useCallback(() => {
    detailGeneration.current++;
    setSelected(undefined);
    setSites(undefined);
    setPage(undefined);
    setRevoking(undefined);
    setRevokeReason('');
    setRevokeConfirmed(false);
    setSiteId('');
    setSiteReason('');
    setReason('');
    setConfirmed(false);
    setInviting(false);
    setDisplayName('');
    setEmail('');
    setInviteReason('');
  }, []);
  useEffect(() => { const owner = { active: true };lifetime.current = owner;return () => { owner.active = false; }; }, []);
  useEffect(() => { block(locked);return () => block(false); }, [block, locked]);
  useEffect(() => { if (!unknown) return;const warn = (event: BeforeUnloadEvent) => event.preventDefault();window.addEventListener('beforeunload', warn);return () => window.removeEventListener('beforeunload', warn); }, [unknown]);
  useEffect(() => {
    let active = true;setLoading(true);setPage(undefined);setError('');
    void adminSession.workforceRead('list', parseWorkforcePage, { ...(purpose ? { purpose } : {}), ...(state ? { state } : {}), ...(cursor ? { after: cursor } : {}) }).then(value => { if (active) setPage(value); }).catch(failure => { if (active) { setError(errorCode(failure));setSelected(undefined);setSites(undefined); } }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [purpose, state, cursor, revision]);
  function firstPage() { setIndex(0);setCursors([undefined]);setRevision(value => value + 1); }
  function changeList() {
    clearStaff();
    setNotice('');
    setInvitePurpose('SUPPORT');
  }
  async function detail(id: string) {
    const generation = ++detailGeneration.current, owner = lifetime.current;setSelected(undefined);setSites(undefined);setError('');setBusy(true);setInviting(false);setReason('');setConfirmed(false);setRevoking(undefined);
    try {
      const item = await adminSession.workforceRead('detail', value => parseWorkforceStaff(value, id), { target: id });
      const grants = item.purpose === 'FINANCE' ? [] : await adminSession.workforceRead('sites', value => parseWorkforceSites(value, id), { target: id });
      if (owner.active && detailGeneration.current === generation) { setSelected(item);setObservedAt(Date.now());setSites(grants);setAction(item.accountStatus === 'PENDING_ACTIVATION' ? 'resend' : item.accountStatus === 'ACTIVE' ? 'disable' : 'reactivate');setPermission('SITE_READ');setSiteId('');setSiteReason('');setEffectiveFrom(localTime(Date.now()));setEffectiveTo(localTime(Date.now() + 86400000)); }
    } catch (failure) { if (owner.active && detailGeneration.current === generation) { const code = errorCode(failure);setError(code);if (code === 'ACCESS_DENIED') setPage(undefined); } }
    finally { if (owner.active && detailGeneration.current === generation) setBusy(false); }
  }
  async function finish(command: WorkforceWrite, target: string) {
    pending.current = undefined;setUnknown(false);setNotice('Đã ghi nhận thao tác. Mã yêu cầu: ' + command.key);setInviting(false);setDisplayName('');setEmail('');setInviteReason('');setReason('');setRevoking(undefined);firstPage();await detail(target);
  }
  async function submit(command: WorkforceWrite) {
    if (running.current) return;const current = pending.current ?? structuredClone(command), owner = lifetime.current;pending.current = current;running.current = true;setBusy(true);setError('');setNotice('');
    try {
      const receipt = await adminSession.workforceWrite(current, value => parseWorkforceReceipt(value, current.key, current.kind === 'invite' ? undefined : current.target));
      if (owner.active) await finish(current, receipt.targetId);
    } catch (failure) {
      if (owner.active) { const code = errorCode(failure);setError(code);if (code === 'OUTCOME_UNKNOWN') setUnknown(true);else { pending.current = undefined;setUnknown(false);if (['ACCESS_DENIED', 'RESOURCE_NOT_FOUND', 'PRECONDITION_STALE'].includes(code)) { setSelected(undefined);setSites(undefined); }if (code === 'ACCESS_DENIED') clearStaff(); } }
    } finally { running.current = false;if (owner.active) setBusy(false); }
  }
  async function lookupOutcome() {
    if (running.current || !pending.current) return;const current = pending.current, owner = lifetime.current;running.current = true;setBusy(true);setError('');
    try {
      const receipt = await adminSession.workforceRead('receipt', value => {
        const result = parseWorkforceReceipt(value, current.key, current.kind === 'invite' ? undefined : current.target);
        if (!result.replayed || result.operation !== workforceOperations[current.kind]) {
          throw new AdminSessionError('RESPONSE_INVALID');
        }
        return result;
      }, { key: current.key });
      if (owner.active) await finish(current, receipt.targetId);
    } catch (failure) {
      if (!owner.active) return;
      const code = errorCode(failure);
      setError(code);
      if (code === 'ACCESS_DENIED' || code === 'SESSION_INVALID') {
        pending.current = undefined;
        setUnknown(false);
        clearStaff();
      }
    } finally {
      running.current = false;
      if (owner.active) setBusy(false);
    }
  }
  const active = (sites ?? []).filter(row => row.state === 'ACTIVE' && row.accountId === selected?.accountId);
  // An unrevoked row reserves its exact (account, site, permission), even outside its effective period.
  const duplicate = active.find(row => row.siteId === siteId && row.permission === permission);
  const pickupOptions = import.meta.env.VITE_WORKFORCE_PICKUP_RECEIVING_ENABLED === 'true';
  const options = selected ? workforcePermissionsForPurpose(selected.purpose, pickupOptions) : [];
  const pickup = permission === 'PICKUP_RECEIVING_READ' || permission === 'PICKUP_RECEIVING_CONFIRM';
  const validGrant = !duplicate && identityUuid(siteId) && Date.parse(effectiveFrom) < Date.parse(effectiveTo);
  const dependencies = validGrant && selected
    ? pickupDependencies(permission, selected.accountId, siteId, Date.parse(effectiveFrom), Date.parse(effectiveTo), active)
    : [];
  const retained = (site: string, exclude?: string) => active.filter(row =>
    row.siteId === site && row.id !== exclude && Date.parse(row.effectiveTo) > observedAt);
  const afterRevoke = revoking ? retained(revoking.siteId, revoking.id) : [];
  function grant() {
    if (!selected || !validGrant || !siteReason.trim() || !options.some(([code]) => code === permission)) { setError('VALIDATION_FAILED');return; }
    try { const from = new Date(effectiveFrom).toISOString(), to = new Date(effectiveTo).toISOString();if (Date.parse(to) <= Date.parse(from)) throw new Error();void submit({ kind: 'grant', target: selected.accountId, version: selected.version, key: crypto.randomUUID(), body: { siteId, permission, effectiveFrom: from, effectiveTo: to, reason: siteReason.trim() } }); }
    catch { setError('VALIDATION_FAILED'); }
  }
  return <section className="wf-workspace" aria-labelledby="workforce-heading">
    <div className="ps-list-heading"><div><h2 id="workforce-heading">Staff & Địa điểm</h2><p>Mời nhân viên xác minh tài khoản, quản lý truy cập và quyền tại Station/Hub.</p></div>{page && <button className="ap-primary" disabled={locked || loading} onClick={() => { setInviting(true);setSelected(undefined);setSites(undefined);setError('');setNotice(''); }}>Mời Staff</button>}</div>
    {error && <p role="alert" className="ap-error">{unknown && error === 'RESOURCE_NOT_FOUND' ? 'Không tìm thấy biên nhận. Chưa xác định được kết quả của yêu cầu này.' : workforceProblem(error)}</p>}{notice && <p role="status" className="ps-success">{notice}{loading && ' Đang tải lại danh sách nhân viên…'}</p>}
    {unknown && pending.current && <section className="ap-panel"><h3>Chưa xác định kết quả</h3><p>Giữ nguyên nội dung và mã <code>{pending.current.key}</code>. Chưa tạo yêu cầu mới hoặc tải lại trang.</p><div className="ap-filters"><button className="ap-secondary" disabled={busy} onClick={() => { void lookupOutcome(); }}>Kiểm tra kết quả</button><button className="ap-primary" disabled={busy} onClick={() => { if (pending.current) void submit(pending.current); }}>Thử lại đúng yêu cầu</button></div></section>}
    {!unknown && <div className="ap-filters"><label>Nhóm nghiệp vụ<select value={purpose} disabled={locked} onChange={event => { changeList();setPurpose(event.target.value);firstPage(); }}><option value="">Tất cả nhóm</option>{Object.entries(workforcePurposes).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label><label>Trạng thái tài khoản<select value={state} disabled={locked} onChange={event => { changeList();setState(event.target.value);firstPage(); }}><option value="">Tất cả trạng thái</option>{Object.entries(identityStatus).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label><button className="ap-secondary" disabled={locked || loading} onClick={() => { changeList();firstPage(); }}>Tải lại từ trang đầu</button></div>}
    {loading && !notice && <p role="status">Đang tải Staff…</p>}
    {page && !loading && <section className="ap-panel"><p className="ps-muted">{page.items.length} tài khoản trong trang {index + 1}.</p>{page.items.length ? <div className="ps-table"><table><caption className="ps-sr-only">Staff được phép quản lý</caption><thead><tr><th>Tên hiển thị</th><th>Email đã ẩn</th><th>Nhóm nghiệp vụ</th><th>Trạng thái</th><th>Thao tác</th></tr></thead><tbody>{page.items.map(row => <tr key={row.accountId}><td>{row.displayName}</td><td>{row.maskedEmail}</td><td>{workforcePurposes[row.purpose]}</td><td>{identityStatus[row.accountStatus]}</td><td><button className="ap-secondary" disabled={locked} onClick={() => { void detail(row.accountId); }}>Chi tiết</button></td></tr>)}</tbody></table></div> : <p>Chưa có Staff phù hợp. Bạn có thể đổi bộ lọc hoặc mời Staff mới.</p>}<nav className="ps-pagination" aria-label="Phân trang Staff"><button className="ap-secondary" disabled={locked || index === 0} onClick={() => { changeList();setIndex(value => value - 1); }}>Trang trước</button><span>Trang {index + 1}</span><button className="ap-secondary" disabled={locked || !page.nextCursor} onClick={() => { changeList();setCursors(previous => [...previous.slice(0, index + 1), page.nextCursor!]);setIndex(value => value + 1); }}>Trang sau</button></nav></section>}
    {inviting && page && <section className="ap-panel ps-provision"><h3>Mời Staff</h3><p>Người nhận xác minh email và đặt mật khẩu trước khi đăng nhập. Lời mời chưa cấp quyền địa điểm hoặc đọc cước.</p><form onSubmit={event => { event.preventDefault();void submit({ kind: 'invite', key: crypto.randomUUID(), body: { displayName: displayName.trim(), email, purpose: invitePurpose, reason: inviteReason.trim() } }); }}><fieldset disabled={locked}><label htmlFor="workforce-name">Tên hiển thị</label><input id="workforce-name" required maxLength={120} value={displayName} onChange={event => setDisplayName(event.target.value)} /><label htmlFor="workforce-email">Email nhận lời mời</label><input id="workforce-email" required type="email" maxLength={254} autoComplete="off" autoCapitalize="none" value={email} onChange={event => setEmail(event.target.value)} /><label htmlFor="workforce-purpose">Nhóm nghiệp vụ</label><select id="workforce-purpose" value={invitePurpose} onChange={event => setInvitePurpose(event.target.value as WorkforcePurpose)}>{Object.entries(workforcePurposes).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select><label htmlFor="workforce-invite-reason">Lý do mời</label><textarea id="workforce-invite-reason" required maxLength={500} value={inviteReason} onChange={event => setInviteReason(event.target.value)} /></fieldset><button type="submit" className="ap-primary" disabled={locked || !displayName.trim() || !email || !inviteReason.trim()}>Gửi lời mời</button><button type="button" className="ap-secondary" disabled={locked} onClick={() => setInviting(false)}>Đóng form mời</button></form></section>}
    {selected && <section className="ap-panel ps-detail"><div className="ps-list-heading"><h3>{selected.displayName}</h3><button className="ap-secondary" disabled={locked} onClick={() => { setSelected(undefined);setSites(undefined); }}>Đóng chi tiết</button></div><dl><div><dt>Email đã ẩn</dt><dd>{selected.maskedEmail}</dd></div><div><dt>Nhóm nghiệp vụ</dt><dd>{workforcePurposes[selected.purpose]}</dd></div><div><dt>Trạng thái tài khoản</dt><dd>{identityStatus[selected.accountStatus]}</dd></div><div><dt>Mã tài khoản / Phiên bản</dt><dd><code>{selected.accountId}</code> · v{selected.version}</dd></div></dl>
      <form className="ps-action" onSubmit={event => { event.preventDefault();if (!destructive || confirmed) void submit({ kind: action, target: selected.accountId, version: selected.version, key: crypto.randomUUID(), reason: reason.trim() }); }}><h4>Quản lý truy cập</h4><fieldset disabled={locked}><label htmlFor="workforce-action">Thao tác</label><select id="workforce-action" value={action} onChange={event => { setAction(event.target.value as typeof action);setConfirmed(false); }}>{selected.accountStatus === 'PENDING_ACTIVATION' ? <><option value="resend">Gửi lại lời mời</option><option value="cancel">Hủy lời mời</option></> : selected.accountStatus === 'ACTIVE' ? <option value="disable">Khóa và thu hồi phiên</option> : <option value="reactivate">Mở lại tài khoản đã xác minh</option>}</select><label htmlFor="workforce-action-reason">Lý do thao tác</label><textarea id="workforce-action-reason" required maxLength={500} value={reason} onChange={event => setReason(event.target.value)} />{destructive && <label className="ps-confirm"><input type="checkbox" required checked={confirmed} onChange={event => setConfirmed(event.target.checked)} />Xác nhận {action === 'disable' ? 'khóa truy cập và thu hồi các phiên hiện tại' : 'hủy lời mời chưa dùng'}.</label>}</fieldset><button className="ap-primary" disabled={locked || !reason.trim() || destructive && !confirmed}>Xác nhận thao tác</button></form>
      {selected.purpose === 'FINANCE' ? <FinanceCapabilities staff={selected} disabled={busy || unknown} block={setFinanceLocked} updated={financeUpdated} denied={clearStaff} /> : <>
      <h4 id="workforce-sites">Quyền địa điểm</h4>
      {sites?.length ? <div className="ps-table" role="region" aria-labelledby="workforce-sites" tabIndex={0}>
        <table>
          <caption className="ps-sr-only">Lịch sử quyền địa điểm của Staff</caption>
          <thead><tr><th scope="col">Địa điểm</th><th scope="col">Quyền</th><th scope="col">Hiệu lực</th><th scope="col">Trạng thái</th><th scope="col">Thao tác</th></tr></thead>
          <tbody>{sites.map(site => <tr key={site.id}>
            <td id={'station-' + site.id}><code>{site.siteId}</code></td>
            <th scope="row" id={'permission-' + site.id}>{workforceSitePermissions[site.permission]}</th>
            <td>{dateText(site.effectiveFrom)}<small>đến {dateText(site.effectiveTo)}</small></td>
            <td>{workforceGrantStatus(site, observedAt)} · v{site.version}</td>
            <td>{historyOnlyPermission(site.permission) ? 'Chỉ xem' : site.state === 'ACTIVE' && <button className="ap-secondary" disabled={locked}
              aria-describedby={'permission-' + site.id + ' station-' + site.id}
              onClick={() => { setRevoking(site);setRevokeReason('');setRevokeConfirmed(false); }}>Thu hồi</button>}</td>
          </tr>)}</tbody>
        </table>
      </div> : <p>Chưa có quyền địa điểm.</p>}
      {revoking && <form className="ps-action" onSubmit={event => { event.preventDefault();if (revokeConfirmed) void submit({ kind: 'revoke', target: selected.accountId, grantId: revoking.id, version: revoking.version, key: crypto.randomUUID(), reason: revokeReason.trim() }); }}><h4>Thu hồi quyền địa điểm</h4>
        <p id="workforce-revoke-summary" aria-live="polite" style={{ overflowWrap: 'anywhere' }}>
          <strong>{workforceSitePermissions[revoking.permission]}</strong> của {selected.displayName} tại <code>{revoking.siteId}</code>
          <br />Từ {dateText(revoking.effectiveFrom)} đến {dateText(revoking.effectiveTo)}
          {revoking.permission === 'SITE_READ' && afterRevoke.length > 0 &&
            <strong> Các thao tác cần quyền xem địa điểm sẽ không dùng được nếu thiếu quyền này.</strong>}
          {revoking.permission === 'PICKUP_RECEIVING_READ' && afterRevoke.some(row => row.permission === 'PICKUP_RECEIVING_CONFIRM') &&
            <strong> Xác nhận nhận hàng từ Courier cũng cần quyền xem hàng lấy về trạm.</strong>}
        </p>
        <UnchangedSiteGrants id="workforce-revoke-unchanged" rows={afterRevoke} now={observedAt} />
        <fieldset disabled={locked}><label htmlFor="workforce-revoke-reason">Lý do thu hồi</label><textarea id="workforce-revoke-reason" aria-describedby="workforce-revoke-summary" required maxLength={500} value={revokeReason} onChange={event => setRevokeReason(event.target.value)} /><label className="ps-confirm"><input type="checkbox" required checked={revokeConfirmed} onChange={event => setRevokeConfirmed(event.target.checked)} />Xác nhận thu hồi quyền và các phiên hiện tại; giữ lịch sử quyền.</label></fieldset><button className="ap-primary" disabled={locked || !revokeReason.trim() || !revokeConfirmed}>Xác nhận thu hồi</button><button type="button" className="ap-secondary" disabled={locked} onClick={() => setRevoking(undefined)}>Đóng thu hồi</button></form>}
      {(selected.purpose === 'OPERATIONS' || selected.purpose === 'COURIER') && selected.accountStatus === 'ACTIVE' ? <form className="ps-action wf-site-grant" onSubmit={event => { event.preventDefault();grant(); }}><h4>Cấp quyền địa điểm</h4><fieldset disabled={locked}><label htmlFor="workforce-site">{pickup ? 'Mã trạm nhận hàng' : 'Mã Station/Hub'}</label><input id="workforce-site" aria-invalid={!!duplicate} aria-describedby={duplicate ? 'workforce-duplicate' : undefined} required maxLength={36} autoComplete="off" value={siteId} onChange={event => setSiteId(event.target.value)} /><label htmlFor="workforce-permission">Quyền được cấp</label><select id="workforce-permission" aria-describedby={pickup ? 'workforce-pickup-note' : undefined} value={permission} onChange={event => setPermission(event.target.value as typeof permission)}>{options.map(([code, label]) => <option key={code} value={code}>
            {code === 'PICKUP_RECEIVING_READ' ? 'Xem lô lấy về và biên nhận'
              : code === 'PICKUP_RECEIVING_CONFIRM' ? 'Quét và nhận lô lấy về' : label}
          </option>)}</select><label htmlFor="workforce-from">Hiệu lực từ</label><input id="workforce-from" required type="datetime-local" step="1" value={effectiveFrom} onChange={event => setEffectiveFrom(event.target.value)} /><label htmlFor="workforce-to">Hiệu lực đến</label><input id="workforce-to" required type="datetime-local" step="1" value={effectiveTo} onChange={event => setEffectiveTo(event.target.value)} /><label htmlFor="workforce-site-reason">Lý do cấp quyền</label><textarea id="workforce-site-reason" aria-describedby={validGrant ? 'workforce-grant-summary' : undefined} required maxLength={500} value={siteReason} onChange={event => setSiteReason(event.target.value)} /></fieldset>
        {pickup && <div id="workforce-pickup-note" className="ps-scope" role="status">
          <strong>{workforceSitePermissions[permission]}</strong>
          <p>Chỉ cấp quyền này tại trạm nhận hàng.</p>
          {dependencies.length > 0 && <>
            <p>Các quyền sau chưa bao phủ toàn bộ thời gian đã chọn tại trạm này.</p>
            <ul>{dependencies.map(label => <li key={label}>{label}</li>)}</ul>
          </>}
        </div>}
        {duplicate && <p className="ap-error" role="alert" id="workforce-duplicate">
          Chưa thể cấp trùng quyền “{workforceSitePermissions[duplicate.permission]}” tại điểm này.
          {' '}Bản ghi chưa thu hồi. Thời hạn đến {dateText(duplicate.effectiveTo)}. Kiểm tra lịch sử quyền địa điểm trước khi tiếp tục.
        </p>}
        {validGrant && <p id="workforce-grant-summary" style={{ overflowWrap: 'anywhere' }}>
          Cấp <strong>{workforceSitePermissions[permission]}</strong> cho {selected.displayName} ({selected.maskedEmail}) tại <code>{siteId}</code>
          <br />Từ {dateText(effectiveFrom)} đến {dateText(effectiveTo)} theo giờ địa phương
        </p>}
        {validGrant && <UnchangedSiteGrants id="workforce-grant-unchanged" rows={retained(siteId)} now={observedAt} />}
        {effectiveFrom && effectiveTo && Date.parse(effectiveFrom) >= Date.parse(effectiveTo) &&
          <p role="alert" className="ap-error">Thời điểm kết thúc phải sau thời điểm bắt đầu.</p>}
        {!pickup && <p>Nhập mã địa điểm được cung cấp. Driver cần quyền xem địa điểm và đọc chuyến ở cả hai đầu, cùng chuyến thực sự được giao. Quyền của Vận hành được cấp riêng, không bao hàm nhau.</p>}<button className="ap-primary" disabled={locked || !validGrant || !siteReason.trim()}>Cấp quyền địa điểm</button></form> : <p>{selected.purpose === 'SUPPORT' ? 'Quyền nghiệp vụ CSKH được quản lý riêng; không cấp quyền Station/Hub tại đây.' : 'Chỉ cấp địa điểm sau khi tài khoản đã xác minh và đang hoạt động.'}</p>}
      </>}
    </section>}
  </section>;
}

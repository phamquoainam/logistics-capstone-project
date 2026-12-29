import { workforceSitePermissions, workforcePermissionsForPurpose } from './workforce-data';
import type { WorkforceSitePermission } from './workforce-data';
import { useCallback, useEffect, useRef, useState } from 'react';
import FinanceCapabilities from './FinanceCapabilities';
import { adminSession, AdminSessionError, workforceOperations } from './session';
import { identityStatus, identityUuid } from './identity-data';
import { parseWorkforcePage, parseWorkforceReceipt, parseWorkforceSiteCatalog, parseWorkforceStaff, workforceProblem, workforcePurposes } from './workforce-data';
import type { WorkforcePage, WorkforcePurpose, WorkforceSiteGrant, WorkforceStaff, WorkforceWrite } from './workforce-data';

const choices = (purpose: WorkforcePurpose, codes?: readonly WorkforceSitePermission[]) =>
  workforcePermissionsForPurpose(purpose, import.meta.env.VITE_WORKFORCE_EXCEPTIONS_ENABLED === 'true',
    import.meta.env.VITE_RETURN_HANDOVER_ENABLED === 'true', codes);
const localTime = (time: number) => { const date = new Date(time);return new Date(time - date.getTimezoneOffset() * 60000).toISOString().slice(0, 19); };
const errorCode = (failure: unknown) => failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE';
const dateText = (value: string) => new Date(value).toLocaleString('vi-VN');
export default function Workforce({ block }: { block: (value: boolean) => void }) {
  const [page, setPage] = useState<WorkforcePage>(), [selected, setSelected] = useState<WorkforceStaff>(), [sites, setSites] = useState<WorkforceSiteGrant[]>();
  const [grantable, setGrantable] = useState<WorkforceSitePermission[]>();
  const [clock, setClock] = useState(Date.now);
  const [purpose, setPurpose] = useState(''), [state, setState] = useState(''), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [revision, setRevision] = useState(0);
  const [loading, setLoading] = useState(false), [busy, setBusy] = useState(false), [unknown, setUnknown] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [inviting, setInviting] = useState(false), [displayName, setDisplayName] = useState(''), [email, setEmail] = useState(''), [invitePurpose, setInvitePurpose] = useState<WorkforcePurpose>('SUPPORT'), [inviteReason, setInviteReason] = useState('');
  const [action, setAction] = useState<'resend' | 'cancel' | 'disable' | 'reactivate'>('resend'), [reason, setReason] = useState(''), [confirmed, setConfirmed] = useState(false);
  const [siteId, setSiteId] = useState(''), [permission, setPermission] = useState<WorkforceSitePermission>('SITE_READ'), [effectiveFrom, setEffectiveFrom] = useState(() => localTime(Date.now())), [effectiveTo, setEffectiveTo] = useState(() => localTime(Date.now() + 86400000)), [siteReason, setSiteReason] = useState('');
  const [revoking, setRevoking] = useState<WorkforceSiteGrant>(), [revokeReason, setRevokeReason] = useState(''), [revokeConfirmed, setRevokeConfirmed] = useState(false);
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
  async function detail(id: string) {
    const generation = ++detailGeneration.current, owner = lifetime.current;setSelected(undefined);setSites(undefined);setError('');setBusy(true);setInviting(false);setReason('');setConfirmed(false);setRevoking(undefined);
    try {
      const item = await adminSession.workforceRead('detail', value => parseWorkforceStaff(value, id), { target: id });
      const grants = item.purpose === 'FINANCE' ? { items: [], grantablePermissions: [] } :
        await adminSession.workforceRead('sites', value => parseWorkforceSiteCatalog(value, id), { target: id });
      if (owner.active && detailGeneration.current === generation) { setSelected(item);setSites(grants.items);setGrantable(grants.grantablePermissions);setClock(Date.now());setAction(item.accountStatus === 'PENDING_ACTIVATION' ? 'resend' : item.accountStatus === 'ACTIVE' ? 'disable' : 'reactivate');setPermission(choices(item.purpose, grants.grantablePermissions)[0]?.[0] ?? 'SITE_READ');setSiteId('');setSiteReason('');setEffectiveFrom(localTime(Date.now()));setEffectiveTo(localTime(Date.now() + 86400000)); }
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
  const availablePermissions = selected ? choices(selected.purpose, grantable) : [];
  const duplicate = sites?.some(site => site.state === 'ACTIVE' && site.siteId === siteId && site.permission === permission);
  const localFrom = Date.parse(effectiveFrom), localTo = Date.parse(effectiveTo);
  const timeProblem = !Number.isFinite(localFrom) || !Number.isFinite(localTo) ? 'Nhập đủ hai mốc hiệu lực.'
    : localTo <= localFrom ? 'Thời điểm kết thúc phải sau thời điểm bắt đầu.'
    : localTo <= clock ? 'Thời điểm kết thúc phải ở tương lai.' : '';
  const blockedGrant = locked || !identityUuid(siteId) || !siteReason.trim() || duplicate || !!timeProblem ||
    !availablePermissions.some(([code]) => code === permission);
  useEffect(() => {
    if (!selected) return;
    const timer = window.setInterval(() => setClock(Date.now()), 10000);
    return () => window.clearInterval(timer);
  }, [selected]);
  function grant() {
    if (!selected || blockedGrant || localTo <= Date.now()) { setError('VALIDATION_FAILED');return; }
    void submit({ kind: 'grant', target: selected.accountId, version: selected.version, key: crypto.randomUUID(),
      body: { siteId, permission, effectiveFrom: new Date(localFrom).toISOString(), effectiveTo: new Date(localTo).toISOString(), reason: siteReason.trim() } });
  }
  return <section className="wf-workspace" aria-labelledby="workforce-heading">
    <div className="ps-list-heading"><div><h2 id="workforce-heading">Staff & Địa điểm</h2><p>Quản lý nhân viên theo nhóm nghiệp vụ và địa điểm. Tài khoản Admin và quyền quản lý IAM được cấp riêng.</p></div>{page && <button className="ap-primary" disabled={locked || loading} onClick={() => { setInviting(true);setSelected(undefined);setSites(undefined);setError('');setNotice(''); }}>Mời Staff</button>}</div>
    {error && <p role="alert" className="ap-error">{unknown && error === 'RESOURCE_NOT_FOUND' ? 'Không tìm thấy biên nhận. Chưa xác định được kết quả của yêu cầu này.' : workforceProblem(error)}</p>}{notice && <p role="status" className="ps-success">{notice}</p>}
    {unknown && pending.current && <section className="ap-panel"><h3>Chưa xác định kết quả</h3><p>Giữ nguyên nội dung và mã <code>{pending.current.key}</code>. Chưa tạo yêu cầu mới hoặc tải lại trang.</p><div className="ap-filters"><button className="ap-secondary" disabled={busy} onClick={() => { void lookupOutcome(); }}>Kiểm tra kết quả</button><button className="ap-primary" disabled={busy} onClick={() => { if (pending.current) void submit(pending.current); }}>Thử lại đúng yêu cầu</button></div></section>}
    {inviting && page && <div className="ap-review-layout">
      <section className="ap-panel ps-provision"><h3>Mời Staff</h3>
        <form onSubmit={event => { event.preventDefault();void submit({ kind: 'invite', key: crypto.randomUUID(), body: { displayName: displayName.trim(), email, purpose: invitePurpose, reason: inviteReason.trim() } }); }}><fieldset disabled={locked}><div><label htmlFor="workforce-name">Tên hiển thị</label><input id="workforce-name" required maxLength={120} value={displayName} onChange={event => setDisplayName(event.target.value)} /></div><div><label htmlFor="workforce-email">Email nhận lời mời</label><input id="workforce-email" required type="email" maxLength={254} autoComplete="off" autoCapitalize="none" value={email} onChange={event => setEmail(event.target.value)} /></div><div><label htmlFor="workforce-purpose">Nhóm nghiệp vụ</label><select id="workforce-purpose" value={invitePurpose} onChange={event => setInvitePurpose(event.target.value as WorkforcePurpose)}>{Object.entries(workforcePurposes).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></div><div><label htmlFor="workforce-invite-reason">Lý do mời</label><textarea id="workforce-invite-reason" required maxLength={500} value={inviteReason} onChange={event => setInviteReason(event.target.value)} /></div></fieldset><button type="submit" className="ap-primary" disabled={locked || !displayName.trim() || !email || !inviteReason.trim()}>Gửi lời mời</button><button type="button" className="ap-secondary" disabled={locked} onClick={() => setInviting(false)}>Đóng form mời</button></form>
      </section>
      <aside className="ap-panel ap-review-archive"><h3>Kích hoạt tài khoản</h3>
        <dl className="ap-org-facts"><dt>Nhóm nghiệp vụ</dt><dd>{workforcePurposes[invitePurpose]}</dd></dl>
        <p>Người nhận xác minh email và đặt mật khẩu trước khi đăng nhập. Lời mời chưa cấp quyền địa điểm hoặc đọc cước.</p>
      </aside>
    </div>}
    {!unknown && <div className="ap-filters"><label>Nhóm nghiệp vụ<select value={purpose} disabled={locked} onChange={event => { clearStaff();setPurpose(event.target.value);firstPage(); }}><option value="">Tất cả nhóm</option>{Object.entries(workforcePurposes).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label><label>Trạng thái tài khoản<select value={state} disabled={locked} onChange={event => { clearStaff();setState(event.target.value);firstPage(); }}><option value="">Tất cả trạng thái</option>{Object.entries(identityStatus).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label><button className="ap-secondary" disabled={locked || loading} onClick={() => { clearStaff();firstPage(); }}>Tải lại từ trang đầu</button></div>}
    {loading && <p role="status">Đang tải Staff…</p>}
    {page && !loading && <section className="ap-panel"><p className="ps-muted">{page.items.length} tài khoản trong trang {index + 1}.</p>{page.items.length ? <div className="ps-table"><table data-records=""><caption className="ps-sr-only">Staff được phép quản lý</caption><thead><tr><th>Tên hiển thị</th><th>Email đã ẩn</th><th>Nhóm nghiệp vụ</th><th>Trạng thái</th><th>Thao tác</th></tr></thead><tbody>{page.items.map(row => <tr key={row.accountId} aria-selected={selected?.accountId === row.accountId}><td data-label="Tên hiển thị">{row.displayName}</td><td data-label="Email đã ẩn">{row.maskedEmail}</td><td data-label="Nhóm nghiệp vụ">{workforcePurposes[row.purpose]}</td><td data-label="Trạng thái">{identityStatus[row.accountStatus]}</td><td data-label="Thao tác"><button className="ap-secondary" disabled={locked} onClick={() => { void detail(row.accountId); }}>Chi tiết</button></td></tr>)}</tbody></table></div> : <p>Chưa có Staff phù hợp. Bạn có thể đổi bộ lọc hoặc mời Staff mới.</p>}<nav className="ps-pagination" aria-label="Phân trang Staff"><button className="ap-secondary" disabled={locked || index === 0} onClick={() => setIndex(value => value - 1)}>Trang trước</button><span>Trang {index + 1}</span><button className="ap-secondary" disabled={locked || !page.nextCursor} onClick={() => { setCursors(previous => [...previous.slice(0, index + 1), page.nextCursor!]);setIndex(value => value + 1); }}>Trang sau</button></nav></section>}

    {selected && <section className="ap-panel ps-detail"><div className="ps-list-heading"><h3>{selected.displayName}</h3><button className="ap-secondary" disabled={locked} onClick={() => { setSelected(undefined);setSites(undefined); }}>Đóng chi tiết</button></div><dl><div><dt>Email đã ẩn</dt><dd>{selected.maskedEmail}</dd></div><div><dt>Nhóm nghiệp vụ</dt><dd>{workforcePurposes[selected.purpose]}</dd></div><div><dt>Trạng thái tài khoản</dt><dd>{identityStatus[selected.accountStatus]}</dd></div><div><dt>Mã tài khoản / Phiên bản</dt><dd><code>{selected.accountId}</code> · v{selected.version}</dd></div></dl>
      <form className="ps-action" onSubmit={event => { event.preventDefault();if (!destructive || confirmed) void submit({ kind: action, target: selected.accountId, version: selected.version, key: crypto.randomUUID(), reason: reason.trim() }); }}><h4>Quản lý truy cập</h4><fieldset disabled={locked}><label htmlFor="workforce-action">Thao tác</label><select id="workforce-action" value={action} onChange={event => { setAction(event.target.value as typeof action);setConfirmed(false); }}>{selected.accountStatus === 'PENDING_ACTIVATION' ? <><option value="resend">Gửi lại lời mời</option><option value="cancel">Hủy lời mời</option></> : selected.accountStatus === 'ACTIVE' ? <option value="disable">Khóa và thu hồi phiên</option> : <option value="reactivate">Mở lại tài khoản đã xác minh</option>}</select><label htmlFor="workforce-action-reason">Lý do thao tác</label><textarea id="workforce-action-reason" required maxLength={500} value={reason} onChange={event => setReason(event.target.value)} />{destructive && <label className="ps-confirm"><input type="checkbox" required checked={confirmed} onChange={event => setConfirmed(event.target.checked)} />Xác nhận {action === 'disable' ? 'khóa truy cập và thu hồi các phiên hiện tại' : 'hủy lời mời chưa dùng'}.</label>}</fieldset><button className="ap-secondary" disabled={locked || !reason.trim() || destructive && !confirmed}>Xác nhận thao tác</button></form>
      {selected.purpose === 'FINANCE' ? <FinanceCapabilities staff={selected} disabled={busy || unknown} block={setFinanceLocked} updated={financeUpdated} denied={clearStaff} /> : <>
      <h4>Quyền địa điểm</h4>{sites?.length ? <div className="ps-table"><table data-records=""><caption className="ps-sr-only">Lịch sử quyền địa điểm của Staff</caption><thead><tr><th>Địa điểm</th><th>Quyền</th><th>Hiệu lực</th><th>Trạng thái</th><th>Thao tác</th></tr></thead><tbody>{sites.map(site => <tr key={site.id}><td data-label="Địa điểm"><code>{site.siteId}</code></td><td data-label="Quyền">{workforceSitePermissions[site.permission]}</td><td data-label="Hiệu lực">{dateText(site.effectiveFrom)}<small>đến {dateText(site.effectiveTo)}</small></td><td data-label="Trạng thái">{site.state === 'REVOKED' ? 'Đã thu hồi' : Date.parse(site.effectiveTo) <= clock ? 'Đã hết hiệu lực' : Date.parse(site.effectiveFrom) > clock ? 'Chưa đến hạn' : 'Đang cấp'} · v{site.version}</td><td data-label="Thao tác">{site.state === 'ACTIVE' && <button className="ap-secondary" disabled={locked} onClick={() => { setRevoking(site);setRevokeReason('');setRevokeConfirmed(false); }}>Thu hồi</button>}</td></tr>)}</tbody></table></div> : <p>Chưa có quyền địa điểm.</p>}
      {revoking && <form className="ps-action" onSubmit={event => { event.preventDefault();if (revokeConfirmed) void submit({ kind: 'revoke', target: selected.accountId, grantId: revoking.id, version: revoking.version, key: crypto.randomUUID(), reason: revokeReason.trim() }); }}><h4>Thu hồi quyền địa điểm</h4><p>{workforceSitePermissions[revoking.permission]} · {selected.displayName}</p><code>{revoking.siteId}</code><fieldset disabled={locked}><label htmlFor="workforce-revoke-reason">Lý do thu hồi</label><textarea id="workforce-revoke-reason" required maxLength={500} value={revokeReason} onChange={event => setRevokeReason(event.target.value)} /><label className="ps-confirm"><input type="checkbox" required checked={revokeConfirmed} onChange={event => setRevokeConfirmed(event.target.checked)} />Xác nhận thu hồi quyền và các phiên hiện tại; giữ lịch sử quyền.</label></fieldset><button className="ap-primary" disabled={locked || !revokeReason.trim() || !revokeConfirmed}>Xác nhận thu hồi</button><button type="button" className="ap-secondary" disabled={locked} onClick={() => setRevoking(undefined)}>Đóng thu hồi</button></form>}
      {!revoking && (selected.purpose === 'SUPPORT' ? <p>Quyền nghiệp vụ CSKH được quản lý riêng.</p>
        : selected.accountStatus !== 'ACTIVE' ? <p>Chỉ cấp quyền địa điểm sau khi tài khoản được xác minh và đang hoạt động.</p>
        : !availablePermissions.length ? <p>Chưa có quyền địa điểm nào được phép cấp cho nhóm này.</p>
        : <form className="ps-action wf-grant" onSubmit={event => { event.preventDefault();grant(); }}>
          <h4>Cấp quyền địa điểm</h4>
          <p>Mỗi lần cấp áp dụng cho một điểm và một quyền. Nhân viên cần đăng nhập lại sau khi quyền thay đổi.</p>
          <fieldset disabled={locked}>
            <label htmlFor="workforce-site">Mã Station/Hub
              <input id="workforce-site" required maxLength={36} autoComplete="off" list="workforce-known-sites"
                placeholder="UUID của địa điểm" value={siteId} aria-invalid={!!siteId && !identityUuid(siteId)}
                onChange={event => setSiteId(event.target.value.trim().toLowerCase())} />
            </label>
            <datalist id="workforce-known-sites">{[...new Set(sites?.map(site => site.siteId))].map(id => <option value={id} key={id} />)}</datalist>
            <label htmlFor="workforce-permission">Quyền được cấp
              <select id="workforce-permission" value={permission} onChange={event => setPermission(event.target.value as WorkforceSitePermission)}>
                {availablePermissions.map(([code, label]) => <option key={code} value={code}>{label}</option>)}
              </select>
            </label>
            {siteId && !identityUuid(siteId) && <p className="wf-validation" role="alert">Nhập đủ mã UUID của điểm, gồm 36 ký tự.</p>}
            {duplicate && <p className="wf-validation" role="alert">Quyền này đã được cấp tại điểm đã chọn. Hãy thu hồi bản cũ trước khi cấp lại, kể cả khi đã hết hiệu lực.</p>}
            <label htmlFor="workforce-from">Hiệu lực từ<input id="workforce-from" required type="datetime-local" step="1" value={effectiveFrom} onChange={event => setEffectiveFrom(event.target.value)} /></label>
            <label htmlFor="workforce-to">Hiệu lực đến<input id="workforce-to" required type="datetime-local" step="1" value={effectiveTo} aria-invalid={!!timeProblem} onChange={event => setEffectiveTo(event.target.value)} /></label>
            {timeProblem && <p className="wf-validation" role="alert">{timeProblem}</p>}
            <p>Giờ địa phương · {Intl.DateTimeFormat().resolvedOptions().timeZone}</p>
            <label className="wf-reason" htmlFor="workforce-site-reason">Lý do cấp quyền<textarea id="workforce-site-reason" required maxLength={500} value={siteReason} onChange={event => setSiteReason(event.target.value)} /></label>
          </fieldset>
          <p>{selected.purpose === 'COURIER' ? 'Tài xế cần quyền xem điểm và đọc chuyến ở cả hai đầu tuyến, cùng chuyến được giao.' : 'Quyền xem điểm và từng quyền thao tác được cấp riêng.'}</p>
          <button className="ap-primary" disabled={blockedGrant}>Cấp quyền địa điểm</button>
        </form>)}
      </>}
    </section>}
  </section>;
}

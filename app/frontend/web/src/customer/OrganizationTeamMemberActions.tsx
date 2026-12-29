import { useEffect, useRef, useState } from 'react';
import type { BusinessContext } from './business-data';
import type { TeamMemberDetail, TeamGrant } from './organization-team-data';
import { customerClient, CustomerApiError } from './client';
import { canDelegateToRole, teamCapabilities } from './organization-team';
import { missingTeamGrantReads } from './organization-team-data';
type Operation = 'access' | 'suspend' | 'resume' | 'revoke';
const title: Record<Operation, string> = { access: 'Cập nhật quyền', suspend: 'Tạm khóa Membership', resume: 'Mở lại Membership', revoke: 'Thu hồi Membership' };
type Command = { operation: Operation; role: 'MANAGER' | 'OPERATOR'; grants: TeamGrant[]; reason: string; password: string; proofId?: string; reauthKey: string; key: string };
const grantKey = (g: TeamGrant) => JSON.stringify([g.permission, g.scope, g.facilityId]);
export function OrganizationTeamMemberActions({ context, original, saved }: { context: BusinessContext; original: TeamMemberDetail; saved: () => void }) {
  const [operation, setOperation] = useState<Operation>(), [role, setRole] = useState<'MANAGER' | 'OPERATOR'>(original.role === 'MANAGER' ? 'MANAGER' : 'OPERATOR');
  const [grants, setGrants] = useState(original.grants), [reason, setReason] = useState(''), [password, setPassword] = useState(''), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState('');
  const pending = useRef<Command | undefined>(undefined), running = useRef(false);
  const confirmation = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    if (operation === 'revoke') confirmation.current?.showModal();
  }, [operation]);
  function cancel() {
    setOperation(undefined);
    setRole(original.role === 'MANAGER' ? 'MANAGER' : 'OPERATOR');
    setGrants(original.grants);
    setReason('');
    setPassword('');
    setError('');
  }
  const selected = new Set(grants.map(grantKey));
  const incompatible = grants.filter(g => !canDelegateToRole(role, g.permission));
  const orgOptions = context.permissions.filter(p => canDelegateToRole(role, p))
    .map(permission => ({ permission, scope: 'ORGANIZATION' as const, facilityId: null }));
  const options = [...new Map([...original.grants, ...orgOptions, ...incompatible]
    .map(g => [grantKey(g), g])).values()]
    .filter(g => selected.has(grantKey(g)) || canDelegateToRole(role, g.permission));
  const needsReview = operation === 'access' && incompatible.length > 0 && !uncertain;
  const permitted = context.role === 'OWNER' && context.membershipId !== original.membershipId && original.role !== 'OWNER' && original.state !== 'REVOKED';
  if (!permitted) return null;
  const manage = context.permissions.includes('team.membership.manage'), edit = context.permissions.includes('team.access.manage') && original.state === 'ACTIVE' && original.grants.every(g => original.role !== 'OWNER' && canDelegateToRole(original.role, g.permission));
  if (!manage && !edit) return null;
  async function submit() {
    if (!operation || running.current || needsReview) return;
    const command = pending.current ?? { operation, role, grants, reason, password, reauthKey: crypto.randomUUID(), key: crypto.randomUUID() };
    if (command.operation === 'access') { const missing = missingTeamGrantReads(command.grants); if (missing.length) { setError('Cần chọn quyền đọc cùng phạm vi: ' + missing.map(p => teamCapabilities[p].label).join(', ')); return; } }
    pending.current = command; running.current = true; setBusy(true); setError('');
    try {
      if (!command.proofId) { const proof = await customerClient.reauthenticateTeam(command.password, command.reauthKey); command.proofId = proof.proofId; command.password = ''; setPassword(''); }
      await customerClient.changeTeamMember(context, original, { operation: command.operation, role: command.role, grants: command.grants, reason: command.reason, reauthenticationProofId: command.proofId }, command.key);
      pending.current = undefined; setPassword(''); setUncertain(false); saved();
    } catch (failure) {
      const unknown = failure instanceof CustomerApiError && ['OUTCOME_UNKNOWN', 'RESPONSE_INVALID', 'SERVICE_UNAVAILABLE', 'NETWORK_UNAVAILABLE'].includes(failure.code);
      setUncertain(unknown); if (!unknown) { command.password = ''; pending.current = undefined; setPassword(''); }
      const code = failure instanceof CustomerApiError ? failure.code : '';
      setError(unknown ? 'Kết quả chưa xác định. Giữ nguyên yêu cầu và kiểm tra lại; proof đã dùng không làm mất khả năng nhận receipt cũ.' : code === 'VERSION_MISMATCH' ? 'Thành viên đã thay đổi. Đóng thao tác, tải lại chi tiết rồi xác nhận lại.' : code === 'TOKEN_INVALID_OR_EXPIRED' ? 'Xác thực lại đã hết hiệu lực hoặc được dùng. Hãy nhập lại mật khẩu để tiếp tục.' : code === 'TEAM_STATE_CONFLICT' ? 'Quyền cũ nằm ngoài giới hạn chỉnh sửa hiện hành. Cần operator xử lý đúng phạm vi; không tự bỏ quyền cũ.' : 'Không thể thực hiện. Kiểm tra mật khẩu, quyền hiện hành và phạm vi quyền của thành viên.');
    } finally { running.current = false; setBusy(false); }
  }
  const form = operation && <form className="otm-invitation-form" onSubmit={event => { event.preventDefault(); void submit(); }}>{operation !== 'revoke' && <h4>{title[operation]}</h4>}<p>{operation === 'revoke' ? 'Không thể khôi phục quyền bằng lời mời mới. Người này vẫn giữ tài khoản cá nhân và quyền tại các doanh nghiệp khác.' : 'Thay đổi chỉ áp dụng cho thành viên tại doanh nghiệp này.'}</p><fieldset disabled={busy || uncertain}>
      {operation === 'access' && <><label>Vai trò mới<select value={role} onChange={event => setRole(event.target.value as typeof role)}><option value="OPERATOR">Nhân viên vận hành</option><option value="MANAGER">Quản lý</option></select></label>
        {needsReview && <p role="alert">
          Vai trò mới không cho phép các quyền sau. Bỏ chọn từng quyền hoặc đổi lại vai trò trước khi xác nhận.
          {' '}{[...new Set(incompatible.map(g => teamCapabilities[g.permission].label))].join(', ')}
        </p>}
        <div className="otm-invitation-grants">{options.map(g => <label key={grantKey(g)}><input type="checkbox" checked={selected.has(grantKey(g))} disabled={g.permission === 'dashboard.read' && g.scope === 'ORGANIZATION'} onChange={event => setGrants(old => event.target.checked ? [...old, g] : old.filter(p => grantKey(p) !== grantKey(g)))} /><span>{teamCapabilities[g.permission].label}{!canDelegateToRole(role, g.permission) && <strong> · Cần bỏ chọn</strong>}<small>{g.scope === 'ORGANIZATION' ? ' · Toàn doanh nghiệp' : ' · Kho ' + g.facilityId}</small></span></label>)}</div></>}
      <label>Lý do thay đổi<textarea required maxLength={300} rows={2} value={reason} onChange={event => setReason(event.target.value)} /></label><label>Mật khẩu hiện tại<input required type="password" maxLength={72} autoComplete="current-password" value={password} onChange={event => setPassword(event.target.value)} /></label>
    </fieldset>{error && <p role="alert">{error}</p>}<div className="otm-pagination"><button type="submit" className="pw-primary" disabled={busy || needsReview}>{busy ? 'Đang kiểm tra…' : uncertain ? 'Kiểm tra lại đúng yêu cầu' : 'Xác nhận thay đổi'}</button>{!uncertain && <button className="pw-secondary" type="button" disabled={busy} onClick={cancel}>Đóng thao tác</button>}</div></form>;
  return <section className="otm-member-command" aria-label="Quản trị Membership">{!operation ? <div className="otm-pagination">{edit && <button type="button" className="pw-secondary" onClick={() => setOperation('access')}>Cập nhật quyền</button>}{manage && <><button type="button" className="pw-secondary" onClick={() => setOperation(original.state === 'SUSPENDED' ? 'resume' : 'suspend')}>{original.state === 'SUSPENDED' ? 'Mở lại Membership' : 'Tạm khóa Membership'}</button><button type="button" className="pw-secondary" onClick={() => setOperation('revoke')}>Thu hồi Membership</button></>}</div> : operation === 'revoke' ?
    <dialog className="mw-revoke" ref={confirmation} aria-label="Thu hồi quyền thành viên"
      onCancel={event => { event.preventDefault(); if (!busy && !uncertain) cancel(); }}>
      <h3>Thu hồi quyền của {original.displayName}?</h3>
      <p>{context.displayName}</p>
      {form}
    </dialog> : form}</section>;
}

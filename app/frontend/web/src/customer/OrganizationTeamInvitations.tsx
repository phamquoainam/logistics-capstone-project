import { useEffect, useRef, useState } from 'react';
import type { BusinessContext, BusinessPermission } from './business-data';
import { customerClient, CustomerApiError } from './client';
import { canDelegateToRole, teamCapabilities } from './organization-team';
import type { TeamInvitation, TeamInvitationInput, TeamInvitationPage, TeamInvitationQuery, TeamInvitationState } from './organization-team-data';
import type { TeamGrant } from './organization-team-data';
import type { FacilityPage } from './merchant-facilities-data';
import { missingTeamGrantReads } from './organization-team-data';

const states: Record<TeamInvitationState, string> = { PENDING: 'Chờ phản hồi', ACCEPTED: 'Đã chấp nhận', DECLINED: 'Đã từ chối', REVOKED: 'Đã thu hồi', EXPIRED: 'Hết hạn', INVALIDATED: 'Không còn hợp lệ' };
const delivery: Record<string, string> = { QUEUED: 'Chờ gửi', SENDING: 'Đang gửi', RETRY_WAIT: 'Đang chờ gửi lại', ACCEPTED_BY_PROVIDER: 'Máy chủ email đã tiếp nhận', DELIVERED: 'Người nhận đã dùng lời mời', FAILED: 'Gửi thất bại', EXPIRED: 'Đã dừng gửi', BLOCKED: 'Chưa thể gửi' };
const facilityPermissions = ['shipment.draft.read', 'shipment.draft.write', 'shipment.import', 'shipment.template.manage', 'shipment.prepare', 'shipment.quote', 'shipment.book', 'shipment.label.read', 'shipment.export', 'shipment.export.pii', 'shipment.assign', 'shipment.reports.read', 'shipment.finance.read', 'contacts.read', 'contacts.write', 'contacts.import', 'contacts.export', 'shipment.actions.manage', 'shipment.actions.respond', 'facility.read', 'facility.manage', 'shipment.handover.read', 'shipment.handover.manage'];
type Command = { key: string; input: TeamInvitationInput } | { key: string; original: TeamInvitation; operation: 'resend' | 'revoke'; reason: string };
export function OrganizationTeamInvitations({ context }: { context: BusinessContext }) {
  const [query, setQuery] = useState<TeamInvitationQuery>({ state: null, page: 0, size: 20 }), [revision, setRevision] = useState(0);
  const [page, setPage] = useState<{ key: string; data?: TeamInvitationPage; error?: boolean }>();
  const [email, setEmail] = useState(''), [role, setRole] = useState<'MANAGER' | 'OPERATOR'>('OPERATOR'), [selected, setSelected] = useState<BusinessPermission[]>(['dashboard.read']), [reason, setReason] = useState('');
  const [edit, setEdit] = useState<{ original: TeamInvitation; operation: 'resend' | 'revoke' }>();
  const [scope, setScope] = useState<'ORGANIZATION' | 'FACILITY'>('ORGANIZATION'), [site, setSite] = useState(''), [sitePage, setSitePage] = useState(0);
  const [scopeData, setScopeData] = useState<{ key: string; sites?: FacilityPage; grants?: TeamGrant[]; error?: boolean }>();
  const [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState(''), [success, setSuccess] = useState('');
  const pending = useRef<Command | undefined>(undefined), running = useRef(false);
  const key = `${context.organizationId}:${context.membershipId}:${context.authorityVersion}:${JSON.stringify(query)}:${revision}`;
  useEffect(() => { let current = true; void customerClient.readTeamInvitations(context, query).then(data => { if (current) setPage({ key, data }); }).catch(() => { if (current) setPage({ key, error: true }); }); return () => { current = false; }; }, [context, query, key]);
  const scopeKey = `${context.organizationId}:${context.authorityVersion}:${sitePage}`;
  useEffect(() => { if (scope !== 'FACILITY') return; let current = true;
    void Promise.all([customerClient.listMerchantFacilities(context, { page: sitePage, state: 'ACTIVE' }), context.permissions.includes('team.read') ? customerClient.readTeamMember(context, context.membershipId).then(m => m.grants) : Promise.resolve(context.permissions.map(permission => ({ permission, scope: 'ORGANIZATION' as const, facilityId: null })))])
      .then(([sites, grants]) => { if (current) setScopeData({ key: scopeKey, sites, grants }); }).catch(() => { if (current) setScopeData({ key: scopeKey, error: true }); });
    return () => { current = false; };
  }, [context, scope, scopeKey, sitePage]);
  const scoped = scopeData?.key === scopeKey ? scopeData : undefined;
  const current = page?.key === key ? page : undefined;
  const eligible = scope === 'ORGANIZATION' ? context.permissions : (scoped?.grants ?? []).filter(g => g.scope === 'ORGANIZATION' || g.facilityId === site).map(g => g.permission);
  const options = [...new Set(['dashboard.read' as BusinessPermission, ...eligible])].filter(p => canDelegateToRole(role, p) && (scope === 'ORGANIZATION' || p === 'dashboard.read' || facilityPermissions.includes(p)));
  async function submit() {
    if (running.current) return;
    if (!pending.current && !edit && scope === 'FACILITY' && (!site || !scoped?.sites)) { setError('Chọn kho hiện hành trong phạm vi được phép trước khi mời.'); return; }
    const candidate: Command = pending.current ?? (edit ? { key: crypto.randomUUID(), ...edit, reason } : { key: crypto.randomUUID(), input: { email, role, reason, grants: selected.filter(p => options.includes(p)).map(permission => ({ permission, scope: permission === 'dashboard.read' ? 'ORGANIZATION' : scope, facilityId: permission === 'dashboard.read' || scope === 'ORGANIZATION' ? null : site })) } });
    if ('input' in candidate) { const missing = missingTeamGrantReads(candidate.input.grants); if (missing.length) { setError('Cần chọn quyền đọc cùng phạm vi: ' + missing.map(p => teamCapabilities[p].label).join(', ')); return; } }
    pending.current = candidate; running.current = true; setBusy(true); setError(''); setSuccess('');
    try {
      const result = 'input' in candidate ? await customerClient.inviteTeamMember(context, candidate.input, candidate.key) : await customerClient.changeTeamInvitation(context, candidate.original, candidate.operation, candidate.reason, candidate.key);
      setSuccess(result.state === 'REVOKED' ? 'Đã thu hồi lời mời.' : 'Đã lưu lời mời và yêu cầu gửi email. Trạng thái máy chủ tiếp nhận không chứng minh email đã vào hộp thư.');
      pending.current = undefined; setUncertain(false); setEdit(undefined); setEmail(''); setReason(''); setSelected(['dashboard.read']); setRevision(v => v + 1);
    } catch (failure) {
      const unknown = failure instanceof CustomerApiError && ['OUTCOME_UNKNOWN', 'RESPONSE_INVALID', 'SERVICE_UNAVAILABLE', 'NETWORK_UNAVAILABLE'].includes(failure.code);
      setUncertain(unknown); if (!unknown) pending.current = undefined;
      const code = failure instanceof CustomerApiError ? failure.code : '';
      setError(unknown ? 'Kết quả chưa xác định. Gửi lại đúng yêu cầu để đối chiếu, không sửa nội dung hoặc tạo lời mời khác.' : code === 'VERSION_MISMATCH' ? 'Lời mời đã thay đổi. Tải lại danh sách và chọn lại thao tác.' : code === 'TEAM_STATE_CONFLICT' ? 'Đã có lời mời đang chờ cho email này hoặc trạng thái không cho phép thao tác.' : code === 'TEAM_INVITATION_INVALID_OR_EXPIRED' ? 'Lời mời đã hết hạn hoặc quyền của người mời đã thay đổi.' : 'Không thể thực hiện. Kiểm tra quyền hiện hành, thông tin nhập và giới hạn gửi email.');
    } finally { running.current = false; setBusy(false); }
  }
  return <section id="team-invites" tabIndex={-1} className="bw-panel otm-card" aria-label="Lời mời thành viên"><div className="otm-section-heading"><div><h2>Lời mời thành viên</h2><p>Chỉ cấp quyền sau khi đúng người nhận xác nhận. Lời mời có hiệu lực 72 giờ.</p></div><button type="button" className="pw-secondary" disabled={busy || uncertain} onClick={() => setRevision(v => v + 1)}>Tải lại lời mời</button></div>
    {!edit && (context.permissions.includes('team.read') || context.permissions.includes('facility.read')) && <fieldset className="otm-directory-filters" disabled={busy || uncertain}><label>Phạm vi quyền vận hành<select value={scope} onChange={event => { setScope(event.target.value as typeof scope); setSite(''); setSelected(['dashboard.read']); }}><option value="ORGANIZATION">Toàn doanh nghiệp</option><option value="FACILITY">Theo một kho / địa điểm</option></select></label>{scope === 'FACILITY' && <>{!scoped ? <p role="status">Đang kiểm tra quyền và kho được phép…</p> : scoped.error ? <p role="alert">Không tải được kho hoặc quyền hiện hành không cho phép. Chưa thể gửi lời mời theo kho.</p> : <><label>Kho giới hạn quyền<select value={site} onChange={event => { setSite(event.target.value); setSelected(['dashboard.read']); }}><option value="">Chọn kho được phép</option>{scoped.sites?.items.map(f => <option key={f.id} value={f.id}>{f.name} · {f.code ?? f.id}</option>)}</select></label><div><button type="button" className="pw-secondary" disabled={!sitePage} onClick={() => { setSitePage(v => v - 1); setSite(''); setSelected(['dashboard.read']); }}>Kho trước</button><button type="button" className="pw-secondary" disabled={!scoped.sites?.hasNext} onClick={() => { setSitePage(v => v + 1); setSite(''); setSelected(['dashboard.read']); }}>Kho tiếp</button></div></>}</>}</fieldset>}
    <div className={edit ? '' : 'mw-split'}>
    <form className="otm-invitation-form" onSubmit={event => { event.preventDefault(); void submit(); }}><fieldset disabled={busy || uncertain}>
      {edit ? <p><strong>{edit.operation === 'resend' ? 'Gửi lại' : 'Thu hồi'} lời mời</strong> · {edit.original.maskedEmail}</p> : <><div className="otm-directory-filters"><label>Email người nhận<input type="email" required maxLength={254} autoComplete="off" value={email} onChange={event => setEmail(event.target.value)} /></label><label>Vai trò được mời<select value={role} onChange={event => { setRole(event.target.value as typeof role); setSelected(['dashboard.read']); }}><option value="OPERATOR">Nhân viên vận hành</option>{context.role === 'OWNER' && <option value="MANAGER">Quản lý</option>}</select></label></div><details><summary>Quyền được mời ({selected.filter(p => options.includes(p)).length})</summary><div className="otm-invitation-grants">{options.map(permission => <label key={permission}><input type="checkbox" checked={selected.includes(permission)} disabled={permission === 'dashboard.read'} onChange={event => setSelected(old => event.target.checked ? [...old, permission] : old.filter(p => p !== permission))} />{teamCapabilities[permission].label}{scope === 'FACILITY' && permission !== 'dashboard.read' ? ' · Kho đã chọn' : ''}</label>)}</div><p className="otm-scope-note">Quyền xem tổng quan là bắt buộc. Quyền vận hành áp dụng trong phạm vi đã chọn. Quyền quản trị nhân sự cần được cấp riêng.</p></details></>}
      <label>Lý do quản trị<textarea required maxLength={300} rows={2} value={reason} onChange={event => setReason(event.target.value)} /></label>
    </fieldset>{error && <p role="alert">{error}</p>}{success && <p role="status">{success}</p>}<div className="otm-pagination"><button className="pw-primary" type="submit" disabled={busy}>{busy ? 'Đang xử lý…' : uncertain ? 'Gửi lại đúng yêu cầu' : edit ? edit.operation === 'resend' ? 'Xác nhận gửi lại' : 'Xác nhận thu hồi' : 'Gửi lời mời'}</button>{edit && !uncertain && <button type="button" className="pw-secondary" disabled={busy} onClick={() => { setEdit(undefined); setReason(''); }}>Bỏ thao tác</button>}</div></form>
      {!edit && <aside className="mw-section mw-scope">
        <h3>Quyền được mời</h3>
        <dl>
          <div><dt>Phạm vi</dt><dd>{scope === 'ORGANIZATION' ? context.displayName : scoped?.sites?.items.find(f => f.id === site)?.name ?? 'Chưa chọn kho'}</dd></div>
          {selected.filter(p => options.includes(p)).map(p => <div key={p}><dt>{teamCapabilities[p].label}</dt><dd>Có</dd></div>)}
        </dl>
        <p>Thành viên chỉ nhận các quyền đã chọn khi chấp nhận lời mời.</p>
      </aside>}
    </div>
    <label>Trạng thái lời mời<select disabled={busy || uncertain} value={query.state ?? ''} onChange={event => { setEdit(undefined); setQuery({ ...query, state: (event.target.value || null) as TeamInvitationState | null, page: 0 }); }}><option value="">Tất cả lời mời</option>{Object.entries(states).map(([state, name]) => <option key={state} value={state}>{name}</option>)}</select></label>
    {!current ? <p role="status">Đang kiểm tra và tải lời mời…</p> : current.error ? <p role="alert">Không tải được lời mời hoặc quyền hiện hành không cho phép. Dữ liệu cũ đã ẩn.</p> : current.data && <><div className="otm-table-wrap"><table className="mw-list"><thead><tr><th>Người nhận</th><th>Vai trò</th><th>Trạng thái</th><th>Gửi email</th><th>Thao tác</th></tr></thead><tbody>{current.data.items.map(item => <tr key={item.id}><td data-label="Người nhận">{item.maskedEmail}<small>Hết hạn: {new Date(item.expiresAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</small></td><td data-label="Vai trò">{item.role === 'MANAGER' ? 'Quản lý' : 'Vận hành'}</td><td data-label="Trạng thái">{states[item.state]}</td><td data-label="Gửi email">{delivery[item.deliveryState]}</td><td data-label="Thao tác">{item.state === 'PENDING' && Date.parse(item.expiresAt) > Date.now() && <><button type="button" className="otm-table-action" disabled={busy || uncertain} onClick={() => { setEdit({ original: item, operation: 'resend' }); setReason(''); setError(''); }}>Gửi lại</button><button type="button" className="otm-table-action" disabled={busy || uncertain} onClick={() => { setEdit({ original: item, operation: 'revoke' }); setReason(''); setError(''); }}>Thu hồi</button></>}</td></tr>)}</tbody></table></div>{!current.data.items.length && <p>Chưa có lời mời khớp bộ lọc.</p>}<nav className="otm-pagination" aria-label="Phân trang lời mời"><span>Trang {query.page + 1}</span><button type="button" className="pw-secondary" disabled={busy || uncertain || query.page === 0} onClick={() => setQuery({ ...query, page: query.page - 1 })}>Trước</button><button type="button" className="pw-secondary" disabled={busy || uncertain || !current.data.hasNext} onClick={() => setQuery({ ...query, page: query.page + 1 })}>Tiếp</button></nav></>}
  </section>;
}

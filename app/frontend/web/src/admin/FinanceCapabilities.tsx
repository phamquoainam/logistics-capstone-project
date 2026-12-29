import { useCallback, useEffect, useRef, useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import { identityUuid } from './identity-data';
import { workforceProblem } from './workforce-data';
import { financeScopeKinds, parseFinanceCapabilities, parseFinanceCapabilityReceipt } from './finance-capabilities-data';
import type { WorkforceStaff } from './workforce-data';
import type { FinanceCapability, FinanceCapabilityPage, FinanceCapabilityReceipt, FinanceCapabilityWrite, FinanceScopeKind } from './finance-capabilities-data';

const localTime = (time: number) => { const date = new Date(time);return new Date(time - date.getTimezoneOffset() * 60000).toISOString().slice(0, 19); };
const problem = (failure: unknown) => failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE';
type Props = { staff: WorkforceStaff; disabled: boolean; block: (value: boolean) => void; updated: (version: number) => void; denied: () => void };

export default function FinanceCapabilities({ staff, disabled, block, updated, denied }: Props) {
  const [page, setPage] = useState<FinanceCapabilityPage>(), [loading, setLoading] = useState(false), [busy, setBusy] = useState(false), [unknown, setUnknown] = useState(false);
  const [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [kind, setKind] = useState<FinanceScopeKind>('PERSONAL_OBLIGATION'), [scopeId, setScopeId] = useState(''), [organization, setOrganization] = useState('');
  const [from, setFrom] = useState(() => localTime(Date.now())), [until, setUntil] = useState(() => localTime(Date.now() + 3600000)), [reason, setReason] = useState('');
  const [revoking, setRevoking] = useState<FinanceCapability>(), [revokeReason, setRevokeReason] = useState(''), [confirmed, setConfirmed] = useState(false);
  const pending = useRef<FinanceCapabilityWrite | undefined>(undefined), running = useRef(false), generation = useRef(0), mounted = useRef(false);
  const target = staff.accountId, locked = disabled || busy || unknown;
  useEffect(() => { mounted.current = true;return () => { mounted.current = false; }; }, []);
  useEffect(() => { block(busy || unknown);return () => block(false); }, [block, busy, unknown]);
  useEffect(() => { if (!unknown) return;const warn = (event: BeforeUnloadEvent) => event.preventDefault();window.addEventListener('beforeunload', warn);return () => window.removeEventListener('beforeunload', warn); }, [unknown]);
  const load = useCallback(async () => {
    const current = ++generation.current;setLoading(true);setPage(undefined);setError('');setRevoking(undefined);setConfirmed(false);setRevokeReason('');
    try {
      const value = await adminSession.financeCapabilitiesRead(target, value => parseFinanceCapabilities(value, target));
      if (mounted.current && generation.current === current) setPage(value);
    } catch (failure) {
      if (mounted.current && generation.current === current) { const code = problem(failure);setError(code);if (['ACCESS_DENIED', 'SESSION_INVALID'].includes(code)) denied(); }
    } finally { if (mounted.current && generation.current === current) setLoading(false); }
  }, [target, denied]);
  useEffect(() => { void load(); }, [load]);
  async function finish(receipt: FinanceCapabilityReceipt) {
    pending.current = undefined;setUnknown(false);setRevoking(undefined);setConfirmed(false);setRevokeReason('');setReason('');
    setNotice('Đã ghi nhận quyền đọc cước. Mã yêu cầu: ' + receipt.operationId);updated(receipt.committedVersion);await load();
  }
  async function submit(command: FinanceCapabilityWrite) {
    if (running.current) return;
    const current = pending.current ?? structuredClone(command);pending.current = current;running.current = true;setBusy(true);setError('');setNotice('');
    try {
      const receipt = await adminSession.financeCapabilitiesWrite(current, value => parseFinanceCapabilityReceipt(value, current));
      if (mounted.current) await finish(receipt);
    } catch (failure) {
      if (mounted.current) {
        const code = problem(failure);setError(code);
        if (code === 'OUTCOME_UNKNOWN') setUnknown(true);
        else { pending.current = undefined;setUnknown(false);if (['ACCESS_DENIED', 'SESSION_INVALID'].includes(code)) { setPage(undefined);denied(); }else if (['PRECONDITION_STALE', 'RESOURCE_NOT_FOUND', 'INVALID_ACCOUNT_STATE'].includes(code)) setPage(undefined); }
      }
    } finally { running.current = false;if (mounted.current) setBusy(false); }
  }
  async function recover() {
    if (running.current || !pending.current) return;
    const current = pending.current;running.current = true;setBusy(true);setError('');
    try {
      const receipt = await adminSession.financeCapabilitiesRead(current.target, value => parseFinanceCapabilityReceipt(value, current), current.key);
      if (mounted.current) await finish(receipt);
    } catch (failure) { if (mounted.current) { const code = problem(failure);setError(code);if (['ACCESS_DENIED', 'SESSION_INVALID'].includes(code)) { setPage(undefined);denied(); } } }
    finally { running.current = false;if (mounted.current) setBusy(false); }
  }
  function grant() {
    if (!page || locked) return;
    const starts = Date.parse(from), ends = Date.parse(until);
    if (!identityUuid(scopeId) || kind === 'FACILITY' && !identityUuid(organization) || !reason.trim() || !Number.isFinite(starts) || !Number.isFinite(ends) || ends <= starts || ends - starts > 86400000 || ends > Date.now() + 86400000) { setError('VALIDATION_FAILED');return; }
    void submit({ kind: 'grant', key: crypto.randomUUID(), target, version: page.targetVersion, body: { scopeKind: kind, scopeId, organizationId: kind === 'FACILITY' ? organization : null, permission: 'FINANCE_CHARGES_READ', effectiveFrom: new Date(starts).toISOString(), effectiveTo: new Date(ends).toISOString(), reason: reason.trim() } });
  }
  return <section aria-label="Quyền đọc cước Finance">
    <h4>Quyền đọc cước Finance</h4>
    <p>Chỉ đọc cước trong phạm vi được cấp. Mỗi quyền có thời hạn tối đa 24 giờ; cấp hoặc thu hồi quyền sẽ kết thúc các phiên Finance cũ.</p>
    {notice && <p role="status">{notice}</p>}
    {error && <p role="alert">{workforceProblem(error)}</p>}
    {unknown && <div className="ps-action"><p>Kết quả yêu cầu chưa rõ. Giữ nguyên nội dung và mã yêu cầu khi kiểm tra hoặc thử lại.</p><button disabled={busy} onClick={() => { void recover(); }}>Kiểm tra kết quả cấp quyền</button><button disabled={busy} onClick={() => { if (pending.current) void submit(pending.current); }}>Thử lại yêu cầu cấp quyền</button></div>}
    {loading ? <p role="status">Đang tải quyền đọc cước…</p> : !page ? <button disabled={locked} onClick={() => { void load(); }}>Tải lại quyền đọc cước</button> : <>
      {page.items.length ? <div className="ps-table"><table data-records=""><caption>Quyền chưa thu hồi; thời gian hiệu lực được kiểm tra lại khi đọc cước</caption><thead><tr><th>Phạm vi</th><th>Mã tài nguyên</th><th>Hiệu lực</th><th>Thao tác</th></tr></thead><tbody>{page.items.map(item => <tr key={item.id}><td data-label="Phạm vi">{financeScopeKinds[item.scopeKind]}{item.organizationId && <div>Tổ chức: {item.organizationId}</div>}</td><td data-label="Mã tài nguyên">{item.scopeId}</td><td data-label="Hiệu lực">{new Date(item.effectiveFrom).toLocaleString('vi-VN')} – {new Date(item.effectiveTo).toLocaleString('vi-VN')}</td><td data-label="Thao tác"><button disabled={locked} onClick={() => { setRevoking(item);setRevokeReason('');setConfirmed(false); }}>Thu hồi quyền đọc cước</button></td></tr>)}</tbody></table></div> : <p>Chưa có quyền đọc cước được cấp.</p>}
      {revoking && <form className="ps-action" onSubmit={event => { event.preventDefault();if (page && confirmed) void submit({ kind: 'revoke', key: crypto.randomUUID(), target, version: page.targetVersion, capabilityId: revoking.id, capabilityVersion: revoking.version, reason: revokeReason.trim() }); }}>
        <h5>Thu hồi {financeScopeKinds[revoking.scopeKind]}</h5><p>{revoking.scopeId}</p><fieldset disabled={locked}><label htmlFor="finance-revoke-reason">Lý do thu hồi</label><textarea id="finance-revoke-reason" required maxLength={500} value={revokeReason} onChange={event => setRevokeReason(event.target.value)} /><label><input type="checkbox" checked={confirmed} onChange={event => setConfirmed(event.target.checked)} /> Tôi xác nhận thu hồi quyền này và kết thúc phiên Finance hiện tại.</label></fieldset><button disabled={locked || !confirmed || !revokeReason.trim()}>Xác nhận thu hồi quyền đọc cước</button><button type="button" disabled={locked} onClick={() => setRevoking(undefined)}>Hủy thu hồi</button>
      </form>}
      {staff.accountStatus === 'ACTIVE' ? <form className="ps-action" onSubmit={event => { event.preventDefault();grant(); }}><h5>Cấp quyền đọc cước</h5><fieldset disabled={locked}>
        <label htmlFor="finance-scope-kind">Phạm vi được đọc</label><select id="finance-scope-kind" value={kind} onChange={event => { setKind(event.target.value as FinanceScopeKind);setScopeId('');setOrganization(''); }}>{Object.entries(financeScopeKinds).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select>
        <label htmlFor="finance-scope-id">Mã {financeScopeKinds[kind]}</label><input id="finance-scope-id" required maxLength={36} autoComplete="off" value={scopeId} onChange={event => setScopeId(event.target.value)} />
        {kind === 'FACILITY' && <><label htmlFor="finance-scope-org">Mã tổ chức sở hữu cơ sở Merchant</label><input id="finance-scope-org" required maxLength={36} autoComplete="off" value={organization} onChange={event => setOrganization(event.target.value)} /><p>Cơ sở phải thuộc đúng tổ chức này. Phạm vi này không cấp quyền Station/Hub.</p></>}
        <label htmlFor="finance-scope-from">Hiệu lực từ</label><input id="finance-scope-from" required type="datetime-local" step="1" value={from} onChange={event => setFrom(event.target.value)} />
        <label htmlFor="finance-scope-until">Hiệu lực đến</label><input id="finance-scope-until" required type="datetime-local" step="1" value={until} onChange={event => setUntil(event.target.value)} />
        <label htmlFor="finance-scope-reason">Lý do cấp quyền</label><textarea id="finance-scope-reason" required maxLength={500} value={reason} onChange={event => setReason(event.target.value)} />
      </fieldset><button className="ap-primary" disabled={locked || !identityUuid(scopeId) || kind === 'FACILITY' && !identityUuid(organization) || !reason.trim()}>Cấp quyền đọc cước</button></form> : <p>Chỉ cấp quyền sau khi tài khoản đã xác minh và đang hoạt động.</p>}
    </>}
  </section>;
}

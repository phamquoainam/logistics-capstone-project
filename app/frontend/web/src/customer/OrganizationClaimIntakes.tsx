import { ClaimEvidencePanel } from './ClaimEvidencePanel';
import { useEffect, useRef, useState } from 'react';
import type { BusinessContext } from './business-data';
import { customerClient, CustomerApiError } from './client';
import { claimCategories, claimStates } from './claim-intake-data';
import type { ClaimDetail } from './claim-intake-data';
import { shipmentDate } from './shipment-management';

/** Document intake is opt-in from a real Shipment Ticket; no compensation controls. */
export function OrganizationClaimIntakes({ context, ticketId, writable, initialId }: { context: BusinessContext; ticketId: string; writable: boolean; initialId?: string }) {
  const [list, setList] = useState<Awaited<ReturnType<typeof customerClient.claimIntakes>>>(), [detail, setDetail] = useState<ClaimDetail>(), [page, setPage] = useState(0), [revision, setRevision] = useState(0);
  const [error, setError] = useState(''), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [message, setMessage] = useState(''), [category, setCategory] = useState<keyof typeof claimCategories>('DAMAGE');
  const [evidenceLocked, setEvidenceLocked] = useState(false);
  const claimHeading = useRef<HTMLHeadingElement>(null);
  const focusedLink = useRef<{ ticketId: string; intakeId: string }>(undefined);
  const pending = useRef<{ key: string; op: 'CREATE' | 'SUPPLEMENT'; run: () => Promise<ClaimDetail> } | null>(null);
  useEffect(() => { let live = true; void customerClient.claimIntakes(context, ticketId, page).then(v => { if (live) { setList(v); setError(''); } }).catch(() => { if (live) { setList(undefined); setError('Không thể tải hồ sơ. Chức năng có thể chưa được mở hoặc quyền truy cập đã thay đổi.'); } }); return () => { live = false; }; }, [context, ticketId, page, revision]);
  useEffect(() => {
    if (!initialId) return;
    let active = true;
    setBusy(true);
    void customerClient.claimIntake(context, initialId).then(value => {
      if (!active) return;
      if (value.intake.ticketId !== ticketId || value.intake.id !== initialId) {
        throw new CustomerApiError('RESPONSE_INVALID');
      }
      setDetail(value);
    }).catch(() => {
      if (active) setError('Không thể mở hồ sơ trong phạm vi này.');
    }).finally(() => {
      if (active) setBusy(false);
    });
    return () => { active = false; };
  }, [context, ticketId, initialId]);
  useEffect(() => {
    const heading = claimHeading.current;
    if (!heading || !initialId || detail?.intake.id !== initialId || detail.intake.ticketId !== ticketId) return;
    if (focusedLink.current?.ticketId === ticketId && focusedLink.current.intakeId === initialId) return;
    focusedLink.current = { ticketId, intakeId: initialId };
    heading.focus({ preventScroll: true });
    heading.scrollIntoView({ block: 'center' });
  }, [detail, initialId, ticketId]);
  function saved(v: ClaimDetail) { setDetail(v); setMessage(''); pending.current = null; setUncertain(false); setError(''); setRevision(n => n + 1); }
  async function send() {
    if (busy || uncertain || evidenceLocked || !message.trim()) return; const key = crypto.randomUUID(), op = detail ? 'SUPPLEMENT' : 'CREATE';
    const text = message, selected = detail, input = category;
    const run = () => selected ? customerClient.supplementClaim(context, selected.intake.id, text, selected.intake.version, key) : customerClient.createClaimIntake(context, ticketId, input, text, key);
    pending.current = { key, op, run }; setBusy(true); setError('');
    try { saved(await run()); } catch (e) { if (e instanceof CustomerApiError && e.code !== 'OUTCOME_UNKNOWN' && e.code !== 'NETWORK_ERROR') { pending.current = null; setError(e.code === 'PRECONDITION_STALE' ? 'Hồ sơ vừa thay đổi. Hãy tải lại trước khi gửi.' : 'Yêu cầu chưa được chấp nhận. Kiểm tra quyền, trạng thái và hồ sơ đã tồn tại.'); } else { setUncertain(true); setError('Chưa xác định kết quả gửi. Kiểm tra biên nhận trước khi thực hiện thao tác khác.'); } } finally { setBusy(false); }
  }
  async function recover() { const p = pending.current; if (!p || busy) return; setBusy(true); try { const receipt = await customerClient.claimIntakeReceipt(context, p.op, p.key); saved(await customerClient.claimIntake(context, receipt.targetId)); } catch { setError('Chưa xác minh được biên nhận. Bạn có thể thử lại đúng yêu cầu, không tạo yêu cầu mới.'); } finally { setBusy(false); } }
  async function retry() { const p = pending.current; if (!p || busy) return; setBusy(true); try { saved(await p.run()); } catch { setError('Chưa xác định kết quả. Giữ nguyên yêu cầu để kiểm tra lại.'); } finally { setBusy(false); } }
  return <section className="os-claim-intake" aria-label="Hồ sơ sự cố"><h3>Hồ sơ sự cố vận đơn</h3><p>Tiếp nhận mô tả và trao đổi với CSKH. Điều kiện được bồi thường chưa được xác định; hồ sơ này không phải quyết định bồi thường hoặc xác nhận mất hàng.</p>
    {error && <p role="alert">{error}</p>}{uncertain && <div className="os-context-actions"><button disabled={busy} className="pw-secondary" onClick={() => { void recover(); }}>Kiểm tra biên nhận hồ sơ</button><button disabled={busy} className="pw-secondary" onClick={() => { void retry(); }}>Thử lại đúng yêu cầu</button></div>}
    {list && <><div className="os-context-actions">{list.items.map(i => <button className="pw-secondary" key={i.id} disabled={busy || uncertain || evidenceLocked} onClick={() => { setBusy(true); void customerClient.claimIntake(context, i.id).then(setDetail).catch(() => setError('Không thể mở hồ sơ.')).finally(() => setBusy(false)); }}>{claimCategories[i.category]} · {claimStates[i.state]}</button>)}</div>{!list.items.length && <p>Chưa có hồ sơ sự cố gắn Ticket này.</p>}<div className="os-context-actions"><button className="pw-secondary" disabled={busy || uncertain || evidenceLocked || !page} onClick={() => setPage(n => n - 1)}>Trang hồ sơ trước</button><button className="pw-secondary" disabled={busy || uncertain || evidenceLocked || !list.hasNext} onClick={() => setPage(n => n + 1)}>Trang hồ sơ tiếp</button></div></>}
    {detail && <><h4 ref={claimHeading} tabIndex={-1}>{claimCategories[detail.intake.category]} · {claimStates[detail.intake.state]}</h4><ol className="os-conversation">{detail.events.map(e => <li key={e.id}><header><strong>{e.authorKind === 'SUPPORT' ? 'CSKH ArgoPost' : 'Doanh nghiệp'}</strong><time>{shipmentDate(e.occurredAt)}</time></header><p>{e.message}</p></li>)}</ol><button className="pw-secondary" disabled={busy || uncertain || evidenceLocked} onClick={() => { setDetail(undefined); setMessage(''); }}>Tạo hồ sơ loại khác</button></>}
    {detail?.allowedActions.includes('VIEW_EVIDENCE') && <ClaimEvidencePanel key={detail.intake.id} intake={detail.intake.id} version={detail.intake.version} mode={{ kind: 'merchant', context }} writable={detail.allowedActions.includes('ATTACH_EVIDENCE')} disabled={busy || uncertain} lock={setEvidenceLocked} changed={() => { void customerClient.claimIntake(context, detail.intake.id).then(setDetail).catch(() => setError('Không thể tải lại hồ sơ.')); }} />}
    {list && writable && (!detail || detail.allowedActions.includes('SUPPLEMENT')) && <form onSubmit={e => { e.preventDefault(); void send(); }}>{!detail && <label>Loại sự cố<select value={category} disabled={busy || uncertain || evidenceLocked} onChange={e => setCategory(e.target.value as keyof typeof claimCategories)}>{Object.entries(claimCategories).map(([key, name]) => <option key={key} value={key}>{name}</option>)}</select></label>}<label>{detail ? 'Thông tin bổ sung' : 'Mô tả sự cố'}<textarea rows={3} maxLength={4000} required disabled={busy || uncertain || evidenceLocked} value={message} onChange={e => setMessage(e.target.value)} /></label><button className="pw-primary" disabled={busy || uncertain || evidenceLocked || !message.trim()}>{busy ? 'Đang gửi…' : detail ? 'Gửi bổ sung hồ sơ' : 'Gửi hồ sơ sự cố'}</button></form>}
  </section>;
}

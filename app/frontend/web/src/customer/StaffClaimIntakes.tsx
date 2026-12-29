import { useProtectCommand } from './support-command';
import { ClaimEvidencePanel } from './ClaimEvidencePanel';
import { useEffect, useRef, useState } from 'react';
import { staffClient } from './staff-client';
import { claimCategories, claimStates } from './claim-intake-data';
import type { ClaimDetail } from './claim-intake-data';
import { shipmentDate } from './shipment-management';
import { CustomerApiError } from './client';

export function StaffClaimIntakes({ organization, ticket }: { organization: string; ticket: string }) {
  const [list, setList] = useState<Awaited<ReturnType<typeof staffClient.claimIntakes>>>(), [page, setPage] = useState(0), [detail, setDetail] = useState<ClaimDetail>(), [error, setError] = useState(''), [message, setMessage] = useState(''), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [revision, setRevision] = useState(0);
  const pending = useRef<(() => Promise<ClaimDetail>) | null>(null);
  const running = useRef(false);
  useProtectCommand(busy || uncertain);
  useEffect(() => {
    let live = true;
    void staffClient.claimIntakes(organization, ticket, page).then(v => {
      if (live) { setList(v); setError(''); }
    }).catch(() => {
      if (!live) return;
      setList(undefined); setDetail(undefined); setError('Không thể đọc hồ sơ. Kiểm tra quyền CSKH và phân công hiện hành.');
    });
    return () => { live = false; };
  }, [organization, ticket, page, revision]);

  async function read(id: string) {
    if (running.current || pending.current) return;
    running.current = true; setBusy(true); setError(''); setDetail(undefined); setMessage('');
    try {
      const value = await staffClient.claimIntake(organization, id);
      if (value.intake.ticketId !== ticket) throw new Error();
      setDetail(value);
    } catch { setError('Không thể mở hồ sơ trong phạm vi hiện tại.'); }
    finally { running.current = false; setBusy(false); }
  }

  async function run(work: () => Promise<ClaimDetail>) {
    if (running.current || pending.current && pending.current !== work) return;
    running.current = true; setBusy(true); setError('');
    try {
      const response = await work();
      if (response.intake.ticketId !== ticket) throw new Error();
      setDetail(response); setMessage(''); pending.current = null; setUncertain(false); setRevision(v => v + 1);
    } catch (e) {
      if (e instanceof CustomerApiError && [401,403,404].includes(e.status ?? 0)) {
        setDetail(undefined); setList(undefined);
      }
      if (!pending.current && e instanceof CustomerApiError && e.code !== 'OUTCOME_UNKNOWN' && e.status !== 503) {
        setError('Yêu cầu bị từ chối. Tải lại hồ sơ và kiểm tra quyền xử lý.');
      } else {
        pending.current = work; setUncertain(true); setError('Kết quả chưa xác định. Chỉ thử lại đúng yêu cầu với cùng khóa.');
      }
    } finally { running.current = false; setBusy(false); }
  }
  const labels: Record<string, string> = {
    BEGIN_REVIEW: 'Bắt đầu xem xét hồ sơ', REQUEST_INFORMATION: 'Yêu cầu bổ sung hồ sơ',
    CLOSE_WITHOUT_DECISION: 'Đóng hồ sơ không quyết định bồi thường',
  };
  return <section className="os-claim-intake" aria-label="CSKH hồ sơ sự cố">
    <h2>Hồ sơ sự cố vận đơn</h2><p>Tiếp nhận hồ sơ chưa phải quyết định bồi thường.</p>
    {error && <p role="alert">{error}</p>}
    {uncertain && <button disabled={busy} onClick={() => { if (pending.current) void run(pending.current); }}>Thử lại đúng yêu cầu hồ sơ</button>}
    {!list && !error && <p role="status">Đang tải hồ sơ…</p>}
    {list && <>
      {list.items.length > 0 ? <ul className="sd-claims">{list.items.map(i => <li key={i.id}>
        <button disabled={busy || uncertain} aria-pressed={detail?.intake.id === i.id} onClick={() => void read(i.id)}>
          <span>#{i.id.slice(0,8)}</span><strong>{claimCategories[i.category]}</strong>
          <span>{claimStates[i.state]}</span><time>{shipmentDate(i.updatedAt)}</time>
        </button>
      </li>)}</ul> : <p>Chưa có hồ sơ sự cố.</p>}
      {(page > 0 || list.hasNext) && <div className="sd-actions">
        <button disabled={busy || uncertain || !page} onClick={() => { setList(undefined); setDetail(undefined); setPage(v => v - 1); }}>Trang hồ sơ trước</button>
        <button disabled={busy || uncertain || !list.hasNext} onClick={() => { setList(undefined); setDetail(undefined); setPage(v => v + 1); }}>Trang hồ sơ tiếp</button>
      </div>}
    </>}
    {detail && <div className="sd-claim">
      <article>
        <h3>{claimCategories[detail.intake.category]} · {claimStates[detail.intake.state]}</h3>
        {detail.allowedActions.includes('VIEW_EVIDENCE') && <ClaimEvidencePanel key={detail.intake.id} intake={detail.intake.id} version={detail.intake.version} mode={{ kind: 'staff', organization }} disabled={busy || uncertain} />}
        {detail.allowedActions.some(a => Object.hasOwn(labels, a)) && <label>Nội dung xử lý hồ sơ
          <textarea rows={3} maxLength={4000} value={message} disabled={busy || uncertain} onChange={e => setMessage(e.target.value)} />
        </label>}
        <div className="sd-actions">
          {detail.allowedActions.filter(a => Object.hasOwn(labels, a)).map(action =>
            <button key={action} disabled={busy || uncertain || !message.trim()} onClick={() => {
              const key = crypto.randomUUID(), text = message, selected = detail.intake;
              void run(() => staffClient.commandClaim(organization, selected.id, action, text, selected.version, key));
            }}>{labels[action]}</button>)}
          <button disabled={busy || uncertain} onClick={() => void read(detail.intake.id)}>Cập nhật hồ sơ sự cố</button>
        </div>
      </article>
      <section><h3>Quá trình xem xét</h3><ol className="os-conversation">{detail.events.map(e =>
        <li key={e.id}><header><strong>{e.authorKind === 'SUPPORT' ? 'CSKH ArgoPost' : 'Doanh nghiệp'}</strong>
          <time>{shipmentDate(e.occurredAt)}</time></header><p>{e.message}</p></li>)}</ol></section>
    </div>}
  </section>;
}

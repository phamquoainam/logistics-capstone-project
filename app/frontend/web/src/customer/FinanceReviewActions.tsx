import { useRef, useState } from 'react';
import { CustomerApiError } from './client';
import type { reconciliationSession } from './staff-client';
import type { ReviewReceipt } from './finance-review-data';

const reviews = import.meta.env.VITE_FINANCE_REVIEW_EVIDENCE === 'TEST' && window.location.protocol === 'https:';
const freight = import.meta.env.VITE_FREIGHT_DEDUCTION_APPROVAL === 'TEST' && window.location.protocol === 'https:';
const controls = import.meta.env.VITE_FINANCE_CONTROL_REVISIONS === 'TEST' && window.location.protocol === 'https:';

/** Confirmation of existing reviewed documents, using the current Finance session. */
export default function FinanceReviewActions({ client, expire }: {
  client: ReturnType<typeof reconciliationSession>; expire: () => void;
}) {
  const [kind, setKind] = useState<'REVIEW' | 'CONTROL' | 'FREIGHT'>(reviews ? 'REVIEW' : controls ? 'CONTROL' : 'FREIGHT');
  const [target, setTarget] = useState(''), [targetVersion, setTargetVersion] = useState('');
  const [document, setDocument] = useState(''), [documentVersion, setDocumentVersion] = useState('');
  const [operation, setOperation] = useState('');
  const [confirmed, setConfirmed] = useState(false), [busy, setBusy] = useState(false);
  const [error, setError] = useState(''), [receipt, setReceipt] = useState<ReviewReceipt>();
  const running = useRef(false);
  const pending = client.pendingReview();
  function changed() { setConfirmed(false); setReceipt(undefined); setError(''); }
  if (!reviews && !freight && !controls) return null;
  async function submit(recovery: boolean) {
    if (running.current || (!recovery && (!confirmed || pending))) return;
    running.current = true; setBusy(true); setError(''); setReceipt(undefined);
    try {
      const original = kind !== 'FREIGHT'
        ? { kind, input: { caseId: target.trim(), caseRevision: Number(targetVersion), evidenceId: document.trim(), evidenceVersion: Number(documentVersion) } }
        : { kind, input: { obligationId: target.trim(), reviewId: document.trim(), reviewRevision: Number(documentVersion) } };
      const result = await (recovery ? pending ? client.recoverReview() : client.lookupReview(original, operation.trim())
        : client.confirmReview(original, operation.trim()));
      setReceipt(result); setConfirmed(false);
    } catch (failure) {
      if (failure instanceof CustomerApiError && failure.status === 401) expire();
      setError(client.pendingReview() ? 'Chưa xác định được kết quả. Giữ yêu cầu này và tra biên nhận gốc trước khi tiếp tục.'
        : failure instanceof CustomerApiError && failure.status === 403 ? 'Bạn chưa có quyền hiện hành với hồ sơ này.'
          : failure instanceof CustomerApiError && failure.status === 409 ? 'Khóa gốc không khớp hồ sơ. Cần đối chiếu trước khi gửi tiếp.'
            : 'Chưa xác nhận được hồ sơ. Kiểm tra mã, phiên bản và nguồn đối chứng.');
    } finally { running.current = false; setBusy(false); }
  }
  return <section className="rc-workbench" aria-label="Xác nhận hồ sơ Finance">
    <h2>Xác nhận hồ sơ Finance</h2>
    <p>Dùng đúng chứng từ đã được đối chứng độc lập và còn hiệu lực. Việc xác nhận không tạo lệnh chi.</p>
    {pending ? <section className="rc-period rc-pending" aria-label="Yêu cầu cần tra biên nhận">
      <header><div><h3>Yêu cầu đang chờ xác minh kết quả</h3>
        <p>{pending.kind === 'FREIGHT' ? 'Duyệt khấu trừ cước' : pending.kind === 'CONTROL' ? 'Ghi nhận kiểm soát' : 'Xác nhận hồ sơ đối chứng'} · Giữ nguyên nội dung và khóa ban đầu.</p></div>
        <button className="ap-secondary" type="button" disabled={busy} onClick={() => void submit(true)}>
          {busy ? 'Đang tra cứu…' : 'Tra biên nhận gốc'}</button></header>
    </section> : <form onSubmit={event => { event.preventDefault(); void submit(false); }}>
      <fieldset className="fc-filters" disabled={busy}>
        <legend>Chọn hồ sơ cần xác nhận</legend>
        <label>Nghiệp vụ<select value={kind} onChange={event => {
          const selected = event.target.value;
          if ((selected === 'REVIEW' && reviews) || (selected === 'CONTROL' && controls) || (selected === 'FREIGHT' && freight)) {
            setKind(selected); setConfirmed(false); setReceipt(undefined); setError('');
            setTarget(''); setTargetVersion(''); setDocument(''); setDocumentVersion(''); setOperation('');
          }
        }}>
          {reviews && <option value="REVIEW">Hồ sơ đối chứng</option>}
          {controls && <option value="CONTROL">Kiểm soát kỳ COD</option>}
          {freight && <option value="FREIGHT">Khấu trừ cước còn lại</option>}
        </select></label>
        <label>{kind !== 'FREIGHT' ? 'Mã hồ sơ được phân công' : 'Mã nghĩa vụ cước'}
          <input required autoComplete="off" value={target} maxLength={36} onChange={event => { setTarget(event.target.value); changed(); }} /></label>
        {kind !== 'FREIGHT' && <label>Phiên bản hồ sơ<input required type="number" min="1" step="1" value={targetVersion}
          onChange={event => { setTargetVersion(event.target.value); changed(); }} /></label>}
        <label>{kind !== 'FREIGHT' ? 'Mã chứng từ đối chứng' : 'Mã biên nhận đối chứng số dư'}
          <input required autoComplete="off" value={document} maxLength={36} onChange={event => { setDocument(event.target.value); changed(); }} /></label>
        <label>Phiên bản chứng từ<input required type="number" min="1" step="1" value={documentVersion}
          onChange={event => { setDocumentVersion(event.target.value); changed(); }} /></label>
        <label>Mã thao tác được phân công<input required autoComplete="off" value={operation} maxLength={36}
          onChange={event => { setOperation(event.target.value); changed(); }} /></label>
      </fieldset>
      <div className="rc-confirm"><label><input type="checkbox" checked={confirmed} disabled={busy}
        onChange={event => setConfirmed(event.target.checked)} />
        <span>{kind !== 'FREIGHT' ? 'Tôi đã kiểm tra hồ sơ gốc và kết quả đối chứng của đúng tổ chức.'
          : 'Tôi đã kiểm tra và duyệt toàn bộ cước còn lại đủ điều kiện trong hồ sơ. Chưa phát sinh khấu trừ hoặc chi tiền.'}</span></label>
        <button type="submit" className="cp-primary" disabled={busy || !confirmed}>
          {busy ? 'Đang xác nhận…' : kind === 'FREIGHT' ? 'Duyệt cước khấu trừ' : kind === 'CONTROL' ? 'Ghi nhận kiểm soát' : 'Xác nhận hồ sơ'}</button>
        <button type="button" className="ap-secondary" disabled={busy} onClick={() => void submit(true)}>Tra biên nhận gốc</button></div>
    </form>}
    {error && <p role="alert">{error}</p>}
    {receipt && <section className="rc-period" aria-label="Biên nhận xác nhận Finance">
      <header><div><h3 role="status">Đã có biên nhận xác nhận</h3><p>Mã biên nhận <code>{receipt.id}</code> · Phiên bản {receipt.revision}</p></div>
        {receipt.approvedVnd && <strong>{new Intl.NumberFormat('vi-VN').format(BigInt(receipt.approvedVnd))} ₫</strong>}</header>
    </section>}
    {receipt?.blocked && <p role="alert">Kiểm soát này đang chặn xử lý. Cần giải quyết hồ sơ theo thẩm quyền trước khi chốt kỳ.</p>}
  </section>;
}

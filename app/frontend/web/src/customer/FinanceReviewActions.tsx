import { useRef, useState } from 'react';
import { CustomerApiError } from './client';
import type { reconciliationSession } from './staff-client';
import type { ReviewInstruction, ReviewReceipt } from './finance-review-data';

const resolution = import.meta.env.VITE_FINANCE_DISCREPANCY_RESOLUTION === 'TEST' && window.location.protocol === 'https:';
const reviews = import.meta.env.VITE_FINANCE_REVIEW_EVIDENCE === 'TEST' && window.location.protocol === 'https:';
const freight = import.meta.env.VITE_FREIGHT_DEDUCTION_APPROVAL === 'TEST' && window.location.protocol === 'https:';
const controls = import.meta.env.VITE_FINANCE_CONTROL_REVISIONS === 'TEST' && window.location.protocol === 'https:';

/** Confirmation of existing reviewed documents, using the current Finance session. */
export default function FinanceReviewActions({ client, expire, view }: {
  view: string | null;
  client: ReturnType<typeof reconciliationSession>; expire: () => void;
}) {
  const pending = client.pendingReview();
  const [kind, setKind] = useState<ReviewInstruction['kind']>(pending?.kind ?? (view === 'freight' && freight ? 'FREIGHT'
    : view === 'exceptions' && resolution ? 'RESOLVE' : reviews ? 'REVIEW' : controls ? 'CONTROL' : freight ? 'FREIGHT' : 'RESOLVE'));
  const [target, setTarget] = useState(''), [targetVersion, setTargetVersion] = useState('');
  const [document, setDocument] = useState(''), [documentVersion, setDocumentVersion] = useState('');
  const [operation, setOperation] = useState('');
  const [confirmed, setConfirmed] = useState(false), [busy, setBusy] = useState(false);
  const [error, setError] = useState(''), [receipt, setReceipt] = useState<ReviewReceipt>();
  const running = useRef(false);
  function changed() { setConfirmed(false); setReceipt(undefined); setError(''); }
  if (!reviews && !freight && !controls && !resolution) return null;
  async function submit(recovery: boolean) {
    if (running.current || (!recovery && (!confirmed || pending || receipt))) return;
    running.current = true; setBusy(true); setError(''); setReceipt(undefined);
    try {
      const original: ReviewInstruction = kind === 'RESOLVE'
        ? { kind, input: { caseId: target.trim(), caseRevision: 1, correctingReceiptId: document.trim() } }
        : kind !== 'FREIGHT'
        ? { kind, input: { caseId: target.trim(), caseRevision: Number(targetVersion), evidenceId: document.trim(), evidenceVersion: Number(documentVersion) } }
        : { kind, input: { obligationId: target.trim(), reviewId: document.trim(), reviewRevision: Number(documentVersion) } };
      const result = await (recovery ? pending ? client.recoverReview() : client.lookupReview(original, operation.trim())
        : client.confirmReview(original, operation.trim()));
      if (pending) {
        setKind(pending.kind);
        setTarget(pending.kind === 'FREIGHT' ? pending.input.obligationId : pending.input.caseId);
        setDocument(pending.kind === 'FREIGHT' ? pending.input.reviewId
          : pending.kind === 'RESOLVE' ? pending.input.correctingReceiptId : pending.input.evidenceId);
      }
      setReceipt(result); setConfirmed(false);
    } catch (failure) {
      if (failure instanceof CustomerApiError && failure.status === 401) { expire(); return; }
      setConfirmed(false);
      setError(client.pendingReview() ? 'Chưa xác định được kết quả. Giữ yêu cầu này và tra biên nhận gốc trước khi tiếp tục.'
        : failure instanceof CustomerApiError && failure.status === 403 ? 'Bạn chưa có quyền hiện hành với hồ sơ này.'
          : failure instanceof CustomerApiError && failure.status === 409 ? 'Khóa gốc không khớp hồ sơ. Cần đối chiếu trước khi gửi tiếp.'
            : 'Chưa xác nhận được hồ sơ. Kiểm tra mã, phiên bản và nguồn đối chứng.');
    } finally { running.current = false; setBusy(false); }
  }
  return <section className="rc-workbench rc-review" aria-label="Xác nhận hồ sơ Finance">
    <header><h2>{kind === 'RESOLVE' ? 'Xử lý chênh lệch phiếu nộp' : kind === 'FREIGHT' ? 'Điều chỉnh cước' : 'Xác nhận hồ sơ Finance'}</h2>
      <p>{kind === 'RESOLVE' ? 'Đối chiếu hai biên nhận điều chỉnh với hồ sơ gốc phiên bản 1. Kỳ đã chốt được giữ nguyên.'
        : kind === 'FREIGHT' ? 'Chỉ duyệt cước còn lại đủ điều kiện khấu trừ. Không hoàn tiền tại bước này.'
          : 'Dùng chứng từ độc lập còn hiệu lực. Việc xác nhận không tạo lệnh chi.'}</p></header>
    {pending ? <section className="rc-period rc-pending" aria-label="Yêu cầu cần tra biên nhận">
      <header><div><h3>Yêu cầu đang chờ xác minh kết quả</h3>
        <p>{pending.kind === 'RESOLVE' ? 'Xử lý chênh lệch' : pending.kind === 'FREIGHT' ? 'Duyệt khấu trừ cước' : pending.kind === 'CONTROL' ? 'Ghi nhận kiểm soát' : 'Xác nhận hồ sơ đối chứng'} · Giữ nguyên nội dung và khóa ban đầu.</p></div>
        <button className="ap-secondary" type="button" disabled={busy} onClick={() => void submit(true)}>
          {busy ? 'Đang tra cứu…' : 'Tra biên nhận gốc'}</button></header>
    </section> : <form onSubmit={event => { event.preventDefault(); void submit(false); }}>
      <p id="review-source">{kind === 'FREIGHT'
        ? 'Tra mã nghĩa vụ trong Nghĩa vụ cước → Xem chi tiết. Dùng biên nhận đối chứng số dư và phiên bản trên hồ sơ được giao.'
        : kind === 'RESOLVE'
          ? 'Dùng mã hồ sơ gốc và biên nhận của bước thứ hai. Với tiền thiếu, dùng biên nhận thu ngân nhận tiền nộp bù. Với tiền thừa, dùng biên nhận nhân viên giao hàng xác nhận đã nhận lại tiền.'
          : 'Đối chiếu mã hồ sơ và phiên bản trên phân công với chứng từ độc lập của cùng người hưởng.'}
        {' '}Lấy mã thao tác từ phân công. Nếu mất phản hồi, giữ nguyên các mã và tra biên nhận gốc.</p>
      <fieldset className="fc-filters" disabled={busy} aria-describedby="review-source">
        <legend>Chọn hồ sơ cần xác nhận</legend>
        <label>Nghiệp vụ<select value={kind} onChange={event => {
          const selected = event.target.value;
          if ((selected === 'RESOLVE' && resolution) || (selected === 'REVIEW' && reviews) || (selected === 'CONTROL' && controls) || (selected === 'FREIGHT' && freight)) {
            setKind(selected); setConfirmed(false); setReceipt(undefined); setError('');
            setTarget(''); setTargetVersion(''); setDocument(''); setDocumentVersion(''); setOperation('');
          }
        }}>
          {resolution && <option value="RESOLVE">Giải quyết chênh lệch</option>}
          {reviews && <option value="REVIEW">Hồ sơ đối chứng</option>}
          {controls && <option value="CONTROL">Kiểm soát kỳ COD</option>}
          {freight && <option value="FREIGHT">Khấu trừ cước còn lại</option>}
        </select></label>
        <label>{kind !== 'FREIGHT' ? 'Mã hồ sơ được phân công' : 'Mã nghĩa vụ cước'}
          <input required autoComplete="off" value={target} maxLength={36} onChange={event => { setTarget(event.target.value); changed(); }} /></label>
        {kind !== 'RESOLVE' && kind !== 'FREIGHT' && <label>Phiên bản hồ sơ<input required type="number" min="1" step="1" value={targetVersion}
          onChange={event => { setTargetVersion(event.target.value); changed(); }} /></label>}
        <label>{kind === 'RESOLVE' ? 'Mã biên nhận điều chỉnh' : kind !== 'FREIGHT' ? 'Mã chứng từ đối chứng' : 'Mã biên nhận đối chứng số dư'}
          <input required autoComplete="off" value={document} maxLength={36} onChange={event => { setDocument(event.target.value); changed(); }} /></label>
        {kind !== 'RESOLVE' && <label>Phiên bản chứng từ<input required type="number" min="1" step="1" value={documentVersion}
          onChange={event => { setDocumentVersion(event.target.value); changed(); }} /></label>}
        <label>Mã thao tác được phân công<input required autoComplete="off" value={operation} maxLength={36}
          onChange={event => { setOperation(event.target.value); changed(); }} /></label>
      </fieldset>
      <div className="rc-confirm"><label><input type="checkbox" checked={confirmed} disabled={busy}
        onChange={event => setConfirmed(event.target.checked)} />
        <span>{kind === 'RESOLVE' ? 'Tôi đã kiểm tra việc giao nhận tiền điều chỉnh và không tham gia giao nhận.'
          : kind !== 'FREIGHT' ? 'Tôi đã kiểm tra hồ sơ gốc và kết quả đối chứng của đúng người hưởng.'
          : 'Tôi đã kiểm tra và duyệt toàn bộ cước còn lại đủ điều kiện trong hồ sơ. Chưa phát sinh khấu trừ hoặc chi tiền.'}</span></label>
        <button type="submit" className="cp-primary" disabled={busy || !confirmed || !!receipt}>
          {busy ? 'Đang xác nhận…' : kind === 'RESOLVE' ? 'Giải quyết chênh lệch' : kind === 'FREIGHT' ? 'Duyệt cước khấu trừ' : kind === 'CONTROL' ? 'Ghi nhận kiểm soát' : 'Xác nhận hồ sơ'}</button>
        <button type="button" className="ap-secondary" disabled={busy} onClick={() => void submit(true)}>Tra biên nhận gốc</button></div>
    </form>}
    {error && <p role="alert">{error}</p>}
    {receipt && <section className="rc-period rc-document" aria-label="Biên nhận xác nhận Finance">
      <header><div><h3 role="status">Đã có biên nhận xác nhận</h3>
        {kind === 'RESOLVE' && <p>Đã xử lý chênh lệch. Khoản tiền vẫn cần quyết định kiểm soát mới để gỡ tạm giữ và xét vào kỳ sau.</p>}</div>
        {receipt.approvedVnd && <strong>{new Intl.NumberFormat('vi-VN').format(BigInt(receipt.approvedVnd))} ₫</strong>}</header>
      <dl className="fg-record">
        {target && <div><dt>{kind === 'FREIGHT' ? 'Nghĩa vụ cước' : 'Hồ sơ gốc'}</dt><dd>{target}</dd></div>}
        {document && <div><dt>{kind === 'RESOLVE' ? 'Biên nhận điều chỉnh' : 'Chứng từ đối chứng'}</dt><dd>{document}</dd></div>}
        <div><dt>Mã biên nhận</dt><dd>{receipt.id}</dd></div>
        <div><dt>Phiên bản</dt><dd>{receipt.revision}</dd></div>
      </dl>
    </section>}
    {receipt?.blocked && <p role="alert">Kiểm soát này đang chặn xử lý. Cần giải quyết hồ sơ theo thẩm quyền trước khi chốt kỳ.</p>}
  </section>;
}

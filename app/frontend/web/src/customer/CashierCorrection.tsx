import { useRef, useState } from 'react';
import type { Correction, correctionReceipt } from './cashier-corrections';
import { CustomerApiError } from './client';
import { financeUuid } from './finance-charges-data';
import type { cashierSession } from './staff-client';

export type CorrectionSource = Pick<ReturnType<typeof cashierSession>,
  'previewCorrection' | 'pendingCorrection' | 'confirmCorrection' | 'recoverCorrection'>;

export default function CashierCorrection({ source, station, exit, expire }: {
  source: CorrectionSource; station: string; exit: () => void; expire: () => void;
}) {
  const pending = source.pendingCorrection();
  const [caseId, setCase] = useState(pending?.caseId ?? '');
  const [operation, setOperation] = useState('');
  const [offer, setOffer] = useState<Correction>();
  const [receipt, setReceipt] = useState<ReturnType<typeof correctionReceipt>>();
  const [confirmed, setConfirmed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const running = useRef(false);
  const item = pending ?? receipt?.item ?? offer;
  async function submit() {
    if (running.current || receipt || document.hidden) return;
    if (!financeUuid(caseId.trim()) || (offer && !pending && (!confirmed || !financeUuid(operation.trim())))) {
      setError('Kiểm tra mã hồ sơ và mã thao tác được phân công.'); return;
    }
    running.current = true; setBusy(true); setError('');
    try {
      if (pending) setReceipt(await source.recoverCorrection());
      else if (offer) setReceipt(await source.confirmCorrection(offer, operation.trim()));
      else setOffer(await source.previewCorrection(caseId.trim()));
    } catch (failure) {
      if (failure instanceof CustomerApiError && failure.status === 401) { expire(); return; }
      setError(failure instanceof CustomerApiError && failure.status === 403
        ? 'Bạn chưa có quyền xử lý hồ sơ này. Kiểm tra lại phân công, trạm và ca.'
        : source.pendingCorrection() ? 'Chưa rõ kết quả. Giữ trang này mở và tra biên nhận gốc trước khi tiếp tục.'
          : 'Chưa xác minh được bước điều chỉnh. Kiểm tra hồ sơ, quyền và chứng từ mới nhất.');
      setOffer(undefined); setConfirmed(false);
    } finally { running.current = false; setBusy(false); }
  }
  return <section className="cc-desk" aria-label="Điều chỉnh theo hồ sơ">
    <header><div><h1>Điều chỉnh chênh lệch</h1><p>{station} · Hồ sơ được phân công</p></div>
      <button type="button" className="ap-secondary" disabled={busy || !!pending} onClick={exit}>Về danh sách</button>
    </header>
    <form className="fg-columns" onSubmit={e => { e.preventDefault(); void submit(); }}>
      <section className="fg-lines cc-journal">
        <h2>Hồ sơ gốc</h2>
        <label>Mã hồ sơ chênh lệch<input required value={caseId} maxLength={36} autoComplete="off"
          disabled={busy || !!pending || !!receipt} onChange={e => {
            setCase(e.target.value); setOperation(''); setOffer(undefined); setConfirmed(false); setError('');
          }} /></label>
        {item && <dl className="fg-record">
          <div><dt>Phiên bản</dt><dd>{item.caseRevision}</dd></div>
          <div><dt>Mã khoản thu</dt><dd>{item.collectionId}</dd></div>
          {receipt && <><div><dt>Biên nhận điều chỉnh</dt><dd>{receipt.receiptId}</dd></div>
            <div><dt>Ghi nhận</dt><dd>{new Date(receipt.recordedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</dd></div></>}
        </dl>}
        <p>Tra mã hồ sơ chênh lệch trên phân công điều chỉnh. Kiểm tra biên nhận kiểm đếm của khoản thu. Điều chỉnh được ghi riêng, giữ nguyên số đã đếm.</p>
      </section>
      <section className="fg-summary">
        <h2>{item ? item.step === 'ACCEPT_SHORTAGE' ? 'Nhận tiền nộp bù' : 'Trả tiền thừa' : 'Kiểm tra phân công'}</h2>
        {item && <div className="fg-highlight">Chênh lệch<strong>{item.differenceVnd.toLocaleString('vi-VN')} ₫</strong></div>}
        {offer && !pending && !receipt && <>
          <p>Nhập mã thao tác trên phân công của bước này. Kiểm tra đúng khoản thu và số chênh lệch trước khi xác nhận.</p>
          <label>Mã thao tác được phân công<input value={operation} maxLength={36} autoComplete="off" required
            disabled={busy} onChange={e => { setOperation(e.target.value); setConfirmed(false); }} /></label>
          <label className="cc-zero"><input type="checkbox" checked={confirmed} disabled={busy} onChange={e => setConfirmed(e.target.checked)} />
            {offer.step === 'ACCEPT_SHORTAGE' ? 'Tôi đã nhận đủ tiền nộp bù' : 'Tôi đã trả đúng số tiền thừa'}</label>
        </>}
        {error && <p role="alert">{error}</p>}
        {receipt ? <p role="status">{receipt.item.step === 'ISSUE_EXCESS'
          ? 'Đã ghi nhận trả tiền thừa. Chờ nhân viên giao hàng xác nhận đã nhận tiền trước khi chuyển hồ sơ cho Tài chính.'
          : 'Đã nhận tiền nộp bù. Chuyển biên nhận này cho người đối chứng độc lập tại Tài chính.'}</p>
          : <button type="submit" className="ap-primary" disabled={busy || (!!offer && !pending && !confirmed)}>
            {busy ? 'Đang đối chiếu…' : pending ? 'Tra biên nhận gốc' : offer ? 'Xác nhận điều chỉnh' : 'Tra hồ sơ'}</button>}
      </section>
    </form>
  </section>;
}

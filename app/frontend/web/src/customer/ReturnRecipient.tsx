import { useRef, useState } from 'react';
import { customerClient } from './client';
import type { ReturnLookup, ReturnCurrent, ReturnHandoverReceipt, ReturnHandoverCommand } from './return-handover';
import { shipmentDate } from './shipment-management';

/** The request reference comes from the scoped server history, never a manually entered recipient. */
export function ReturnRecipient({ owner }: { owner: ReturnLookup }) {
  if (!customerClient.physicalReturnsEnabled) return null;
  return <Recipient key={[owner.accountId, owner.shipmentId, owner.returnId].join(':')} owner={owner} />;
}
function Recipient({ owner }: { owner: ReturnLookup }) {
  const original = useRef(customerClient.returnHandoverPending(owner.returnId));
  const [unknown, setUnknown] = useState(!!original.current);
  const [view, setView] = useState<ReturnCurrent | ReturnHandoverReceipt>();
  const [busy, setBusy] = useState(false), [acknowledged, acknowledge] = useState(false), [message, setMessage] = useState('');
  const running = useRef(false);
  async function read() {
    if (running.current || original.current) return;
    running.current = true; setBusy(true); setMessage(''); acknowledge(false);
    try { setView(await customerClient.returnHandoverCurrent(owner)); }
    catch { setView(undefined); setMessage('Chưa xác minh được điều kiện nhận hoàn hoặc quyền của bạn. Hàng được giữ nguyên trạng thái; hãy kiểm tra lại sau.'); }
    finally { running.current = false; setBusy(false); }
  }
  async function confirm(lookup: boolean) {
    if (running.current || !lookup && (!view || !('canConfirmRecipient' in view) || !view.canConfirmRecipient || !acknowledged || original.current)) return;
    let command: ReturnHandoverCommand | undefined = original.current;
    if (!lookup && view && 'sourceDigest' in view) {
      command = { owner, selected: { returnId: view.returnId, returnVersion: view.returnVersion, shipmentId: view.shipmentId,
        stationId: view.stationId, stationVersion: view.stationVersion, parcelIds: [...view.parcelIds] }, key: crypto.randomUUID(), sourceDigest: view.sourceDigest };
      original.current = command;
    }
    if (!command) return;
    running.current = true; setBusy(true); setMessage('');
    try {
      const saved = await (lookup ? customerClient.returnHandoverReceipt(command) : customerClient.returnHandoverConfirm(command));
      if (saved) { setView(saved); original.current = undefined; setUnknown(false); acknowledge(false); }
      else setUnknown(true);
    } catch {
      original.current = customerClient.returnHandoverPending(owner.returnId);
      setUnknown(!!original.current);
      if (!original.current) { setView(undefined); acknowledge(false); setMessage('Không thể xác nhận nhận hoàn. Hãy kiểm tra lại quyền và điều kiện hiện hành trước khi tiếp tục.'); }
    } finally { running.current = false; setBusy(false); }
  }
  return <section className="sr-request" aria-label="Nhận lại hàng hoàn" aria-busy={busy}>
    <h4>Nhận lại hàng hoàn</h4>
    <p>Chỉ xác nhận sau khi bạn thực sự nhận đủ các kiện tại điểm gửi gốc. Nhân viên trạm xác nhận bàn giao riêng để hoàn tất biên nhận.</p>
    {busy && <p role="status">Đang kiểm tra biên nhận và điều kiện hiện hành…</p>}
    {message && <p role="alert">{message}</p>}
    {unknown ? <><p role="alert">Chưa xác định kết quả xác nhận. Chỉ tra biên nhận gốc; không gửi thêm lệnh nhận hoàn.</p>
      <button className="pw-secondary" type="button" disabled={busy} onClick={() => void confirm(true)}>Tra biên nhận nhận hoàn</button></>
      : view?.stage === 'RETURNED' ? <div role="status"><p>Đã hoàn tất bàn giao hoàn {view.parcelIds.length} kiện.</p>
        <p>Biên nhận nhận hoàn: <span className="pb-code">{view.handoverReceiptId}</span></p>
        {'handedOverAt' in view && view.handedOverAt && <p>{shipmentDate(view.handedOverAt)}</p>}</div>
      : view?.stage === 'RECIPIENT_CONFIRMED' ? <><p role="status">Bạn đã xác nhận nhận lại {view.parcelIds.length} kiện. Đang chờ nhân viên trạm hoàn tất biên nhận bàn giao.</p>
        <button className="pw-secondary" type="button" disabled={busy} onClick={() => void read()}>Cập nhật biên nhận nhận hoàn</button></>
      : view && 'canConfirmRecipient' in view && view.canConfirmRecipient ? <>
        <label className="sr-choice"><input type="checkbox" checked={acknowledged} disabled={busy} onChange={e => acknowledge(e.target.checked)} />
          Tôi đã đối chiếu và thực nhận đủ {view.parcelIds.length} kiện hoàn.</label>
        <button className="pw-primary" type="button" disabled={busy || !acknowledged} onClick={() => void confirm(false)}>Xác nhận đã nhận lại hàng</button></>
      : <button className="pw-secondary" type="button" disabled={busy} onClick={() => void read()}>Kiểm tra nhận hoàn</button>}
  </section>;
}

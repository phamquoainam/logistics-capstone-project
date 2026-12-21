import { useEffect, useRef, useState } from 'react';
import { CustomerApiError } from './client';
import type { AssignmentLoad, ReattemptInput, ReattemptReceipt } from './delivery-assignments';
import { operationsClient } from './operations-client';

// Keep only command locators in the current tab. An interrupted view may only
// look up that exact request after the user reopens the authorized assignment.
type Pending = { actor: string; environment: string; original: ReattemptInput };
const unresolved = new Map<string, Pending>();
operationsClient.subscribe(() => {
  const actor = operationsClient.getSnapshot().subject;
  for (const [id, pending] of unresolved) {
    if (!actor || actor.accountId !== pending.actor || actor.environment !== pending.environment) unresolved.delete(id);
  }
});
const uncertain = 'Chưa xác minh được kết quả. Giữ trang này mở và chỉ tra biên nhận của yêu cầu vừa gửi.';

type Props = {
  site: string;
  load: AssignmentLoad;
  onBusy: (value: boolean) => void;
  onDenied: (error: CustomerApiError) => void;
  onClose: () => void;
  onOpen: (next: AssignmentLoad, saved: ReattemptReceipt) => void;
};

export default function DispatcherReattempt({ site, load, onBusy, onDenied, onClose, onOpen }: Props) {
  const assignment = load.assignment;
  const [prior] = useState(() => unresolved.get(assignment.id)?.original);
  const [selected, setSelected] = useState(prior?.parcelId ?? '');
  const [confirmed, setConfirmed] = useState(!!prior);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(prior ? uncertain : '');
  const [unknown, setUnknown] = useState(!!prior);
  const [receipt, setReceipt] = useState<ReattemptReceipt>();
  const inFlight = useRef(false);
  const active = useRef(true);
  const label = load.labels.find(item => item.parcelId === selected);
  const changed = prior && (prior.siteId !== assignment.siteId || prior.version !== assignment.version
    || prior.shipmentId !== label?.shipmentId);

  useEffect(() => {
    active.current = true;
    if (prior && !changed) onBusy(true);
    return () => { active.current = false; };
  }, [prior, changed, onBusy]);

  if (changed) return <section className="da-confirm">
    <p role="alert">Phân công đã thay đổi. Hãy đối chiếu yêu cầu cũ với trạm trước khi giao lại.</p>
    <button onClick={onClose}>Trở về phân công</button>
  </section>;

  async function openSuccessor() {
    if (!receipt || !label || inFlight.current || !active.current) return;
    inFlight.current = true;
    setBusy(true); onBusy(true); setError('');
    try {
      const next = await operationsClient.readDeliveryAssignment(site, receipt.assignmentId);
      if (!active.current) return;
      const { courierId, version, state, items } = next.assignment;
      const original = assignment.items.find(item => item.binding.parcelId === label.parcelId);
      // The first Release advanced custody once. Reattempt itself records no movement.
      if (!original || next.assignment.siteId !== assignment.siteId || courierId !== assignment.courierId
          || version !== receipt.assignmentVersion || state !== 'ASSIGNED' || items.length !== 1
          || items[0].binding.parcelId !== label.parcelId || items[0].binding.shipmentId !== label.shipmentId
          || items[0].custodyVersion !== original.custodyVersion + 1) {
        throw new CustomerApiError('RESPONSE_INVALID');
      }
      onOpen(next, receipt);
    } catch (failure) {
      if (!active.current) return;
      if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) onDenied(failure);
      else setError('Chưa đối chiếu được phân công mới. Giữ biên nhận và thử xem lại. Không tạo phân công khác.');
    } finally {
      inFlight.current = false;
      if (active.current) { setBusy(false); onBusy(false); }
    }
  }

  async function execute(operation: 'submit' | 'receipt') {
    const actor = operationsClient.getSnapshot().subject;
    if (!actor || inFlight.current || receipt || !active.current) return;
    if (operation === 'submit') {
      if (!confirmed || !label || unresolved.has(assignment.id) || assignment.state !== 'ASSIGNED') return;
      const original = Object.freeze({
        siteId: assignment.siteId, assignmentId: assignment.id, version: assignment.version,
        parcelId: label.parcelId, shipmentId: label.shipmentId, key: crypto.randomUUID(),
      });
      unresolved.set(assignment.id, { actor: actor.accountId, environment: actor.environment, original });
    }
    const entry = unresolved.get(assignment.id);
    if (!entry || actor.accountId !== entry.actor || actor.environment !== entry.environment) return;
    const original = entry.original;
    inFlight.current = true;
    setBusy(true); onBusy(true); setError('');
    try {
      const saved = await operationsClient.deliveryReattempt(site, original, operation);
      if (!active.current || unresolved.get(assignment.id) !== entry) return;
      unresolved.delete(assignment.id);
      setUnknown(false); setReceipt(saved); onBusy(false);
    } catch (failure) {
      if (!active.current || unresolved.get(assignment.id) !== entry) return;
      if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) {
        // A denied lookup says nothing about the original write. Clear the
        // view, but keep the same-session command for receipt-only recovery.
        if (operation === 'submit' || failure.status === 401) unresolved.delete(assignment.id);
        onDenied(failure);
        return;
      }
      if (operation === 'receipt' || !(failure instanceof CustomerApiError)
          || ![400, 404, 409, 412, 428].includes(failure.status)) {
        setUnknown(true);
        setError(uncertain);
        return;
      }
      unresolved.delete(assignment.id);
      setConfirmed(false); onBusy(false);
      setError('Không thể phân công giao lại. Kiểm tra trạng thái kiện, người giữ hàng và thời hạn trước khi tiếp tục.');
    } finally {
      inFlight.current = false;
      if (active.current) setBusy(false);
    }
  }

  return <section className="da-confirm da-reattempt" aria-labelledby="reattempt-title">
    <h3 id="reattempt-title">Phân công giao lần hai</h3>
    {receipt ? <>
      <p role="status">Đã phân công giao lại kiện <code>{label?.barcode}</code>. Người giữ kiện không thay đổi.</p>
      <dl>
        <dt>Phân công mới · phiên bản {receipt.assignmentVersion}</dt><dd>{receipt.assignmentId}</dd>
        <dt>Biên nhận</dt><dd>{receipt.receiptId}</dd>
        <dt>Thời gian ghi nhận (giờ Việt Nam)</dt>
        <dd><time dateTime={receipt.committedAt}>{new Date(receipt.committedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</time></dd>
      </dl>
      {error && <p role="alert">{error}</p>}
      <button className="cp-primary" disabled={busy} onClick={() => void openSuccessor()}>
        {busy ? 'Đang đối chiếu…' : 'Xem phân công mới'}
      </button>
    </> : <>
      <p>Chỉ dành cho kiện không thu hộ khi người nhận vắng mặt hoặc hẹn lại. Cần phân công trong vòng 24 giờ kể từ lần giao đầu thất bại.</p>
      <label htmlFor="reattempt-parcel">Kiện cần giao lại</label>
      <select id="reattempt-parcel" value={selected} disabled={busy || unknown}
        onChange={e => { setSelected(e.target.value); setConfirmed(false); setError(''); }}>
        <option value="" disabled>Chọn mã kiện</option>
        {load.labels.map(item => <option key={item.parcelId} value={item.parcelId}>{item.barcode}</option>)}
      </select>
      {label && <label className="da-check">
        <input type="checkbox" checked={confirmed} disabled={busy || unknown} onChange={e => setConfirmed(e.target.checked)} />
        <span>Giao lại kiện <code>{label.barcode}</code> cho đúng Courier đang giữ kiện (mã kết thúc bằng {assignment.courierId.slice(-8)}). Không bàn giao lại tại trạm.</span>
      </label>}
      {error && <p role="alert">{error}</p>}
      <button className="cp-primary" disabled={busy || !confirmed} onClick={() => void execute(unknown ? 'receipt' : 'submit')}>
        {busy ? 'Đang kiểm tra…' : unknown ? 'Tra biên nhận giao lại' : 'Xác nhận giao lần hai'}
      </button>
    </>}
    <button disabled={busy || unknown} onClick={onClose}>Trở về phân công</button>
  </section>;
}

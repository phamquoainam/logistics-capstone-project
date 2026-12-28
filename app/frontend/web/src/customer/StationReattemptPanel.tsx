import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import type { AssignmentLoad, ReattemptReceipt } from './delivery-assignments';

type Pending = { principal: string; site: string; assignment: AssignmentLoad; parcel: string; key: string };
// Keep an uncertain original command in this tab only; recovery never issues a write.
let pending: Pending | undefined;
const principal = () => {
  const snapshot = operationsClient.getSnapshot();
  return snapshot.status === 'authenticated' ? JSON.stringify(snapshot.subject) : '';
};
operationsClient.subscribe(() => { if (pending && pending.principal !== principal()) pending = undefined; });

export default function StationReattemptPanel({ site, assignment, disabled, onBusy }: {
  site: string; assignment: AssignmentLoad; disabled: boolean; onBusy: (busy: boolean) => void;
}) {
  const session = useSyncExternalStore(operationsClient.subscribe, operationsClient.getSnapshot);
  const actor = session.status === 'authenticated' ? JSON.stringify(session.subject) : '';
  const binding = [actor, site, assignment.assignment.id, assignment.assignment.version].join('|');
  const matches = (request: Pending | undefined) => request?.principal === actor && request.site === site
    && request.assignment.assignment.id === assignment.assignment.id && request.assignment.assignment.version === assignment.assignment.version;
  const [selected, setSelected] = useState(() => pending && matches(pending) ? pending.parcel : assignment.labels[0]?.parcelId ?? '');
  const [confirmed, setConfirmed] = useState(false), [busy, setBusy] = useState(false);
  const [uncertain, setUncertain] = useState(() => matches(pending));
  const [error, setError] = useState(''), [saved, setSaved] = useState<{ binding: string; value: ReattemptReceipt }>();
  const alive = useRef(true), running = useRef(false), current = useRef(binding); current.current = binding;
  useEffect(() => { alive.current = true; return () => { alive.current = false; }; }, []);
  useEffect(() => { onBusy(busy || !!uncertain); return () => onBusy(false); }, [busy, uncertain, onBusy]);
  const receipt = saved?.binding === binding ? saved.value : undefined;
  const another = pending && !matches(pending);
  const blocked = disabled || busy || !!uncertain || !!another;
  async function send(lookup: boolean) {
    if (running.current || !actor || (!lookup && (blocked || !confirmed || pending || receipt))) return;
    if (!lookup) pending = { principal: actor, site, assignment, parcel: selected, key: crypto.randomUUID() };
    const original = pending;
    if (!original || !matches(original)) return;
    running.current = true; setBusy(true); setError('');
    try {
      const value = await operationsClient.deliveryReattempt(original.site, original.assignment, original.parcel, original.key, lookup);
      if (pending === original) pending = undefined;
      if (alive.current && current.current === binding) { setSaved({ binding, value }); setUncertain(false); }
    } catch (failure) {
      const known = failure instanceof CustomerApiError && [400, 401, 403, 409, 412, 428].includes(failure.status);
      if (known && pending === original) pending = undefined;
      if (alive.current && current.current === binding) {
        setUncertain(!known);
        setError(known ? 'Chưa đủ điều kiện hoặc quyền đã thay đổi. Không tạo giao lại; tải lại phân công để kiểm tra.'
          : 'Chưa xác định kết quả. Giữ nguyên yêu cầu và tra cứu biên nhận; không gửi lệnh mới.');
      }
    } finally { running.current = false; if (alive.current && current.current === binding) setBusy(false); }
  }
  return <section className="da-confirm" aria-labelledby="reattempt-title">
    <h2 id="reattempt-title">Xét giao lại từng kiện</h2>
    <p>Chỉ dành cho non-COD có bằng chứng vắng mặt hoặc hẹn lại hợp lệ, chưa đủ 24 giờ và còn lượt. Máy chủ kiểm tra Courier hiện đang giữ kiện và nguồn thất bại trước khi tạo phân công mới; người giữ kiện không thay đổi.</p>
    {another && <p role="alert">Một yêu cầu giao lại khác chưa xác định kết quả. Quay lại phân công {pending?.assignment.assignment.id.slice(-8)} để tra cứu trước khi tạo yêu cầu mới.</p>}
    {receipt ? <div role="status"><p>Đã duyệt giao lại · phiên bản {receipt.assignmentVersion}.</p><dl>
      <dt>Phân công mới</dt><dd><code>{receipt.assignmentId}</code></dd>
      <dt>Biên nhận</dt><dd><code>{receipt.receiptId}</code></dd>
      <dt>Thời điểm</dt><dd>{new Date(receipt.committedAt).toLocaleString('vi-VN')}</dd>
    </dl><p>Tải lại danh sách phân công để xem. Courier sử dụng phân công mới cho lần giao tiếp theo.</p></div> : <>
      <label htmlFor="reattempt-parcel">Kiện cần xét giao lại</label>
      <select id="reattempt-parcel" disabled={blocked} value={selected} onChange={event => { setSelected(event.target.value); setConfirmed(false); setError(''); }}>
        {assignment.labels.map(label => <option key={label.parcelId} value={label.parcelId}>{label.barcode}</option>)}
      </select>
      <label className="da-check"><input type="checkbox" checked={confirmed} disabled={blocked} onChange={event => setConfirmed(event.target.checked)} />Tôi xác nhận xét giao lại cho đúng Courier đang giữ kiện.</label>
      {!uncertain && <button className="cp-primary" disabled={blocked || !confirmed || !selected} onClick={() => void send(false)}>Duyệt giao lại</button>}
      {uncertain && <button disabled={busy} onClick={() => void send(true)}>Tra cứu biên nhận giao lại</button>}
    </>}
    {busy && <p role="status">Đang kiểm tra yêu cầu…</p>}{error && <p role="alert">{error}</p>}
  </section>;
}

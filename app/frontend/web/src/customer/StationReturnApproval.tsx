import { useEffect, useRef, useState } from 'react';
import { operationsClient } from './operations-client';
import { useLinehaulSites } from './useLinehaulSites';
import { CustomerApiError } from './client';
import { shipmentDate } from './shipment-management';
import type { ReturnApprovalView, ReturnApprovalCommand } from './return-handover';
import './station.css';

type Client = Pick<typeof operationsClient, 'listReturnSites' | 'returnApprovalPending' | 'returnApprovalCurrent' | 'returnApprovalSubmit' | 'returnApprovalReceipt'>;
export default function StationReturnApproval({ client = operationsClient }: { client?: Client }) {
  const [busy, setBusy] = useState(true), [message, setMessage] = useState('');
  const [reference, setReference] = useState(''), [view, setView] = useState<ReturnApprovalView>();
  const [acknowledged, acknowledge] = useState(false), [unknown, setUnknown] = useState(false);
  const original = useRef<ReturnApprovalCommand | undefined>(undefined), running = useRef(false), generation = useRef(0);
  useEffect(() => () => { generation.current++; }, []);
  const { sites, site, setSite, retrySites } = useLinehaulSites(client.listReturnSites,
    () => setBusy(false), () => { setBusy(false); setMessage('Chưa tải được trạm được phân công. Hãy thử lại.'); });
  async function execute(operation: 'current' | 'approve' | 'receipt') {
    if (running.current || !site || operation === 'approve' && (!acknowledged || view?.status !== 'REQUESTED' || original.current)) return;
    running.current = true; setBusy(true); setMessage('');
    const current = generation.current;
    try {
      const pending = client.returnApprovalPending(reference.trim());
      if (operation === 'current' && pending) { original.current = pending; setUnknown(true); return; }
      const result = operation === 'current' ? await client.returnApprovalCurrent(site, reference.trim())
        : operation === 'approve' ? await client.returnApprovalSubmit(site, reference.trim())
        : original.current ? await client.returnApprovalReceipt(original.current) : undefined;
      if (current !== generation.current) return;
      if (result) { setView(result); setUnknown(false); original.current = undefined; }
      else if (operation !== 'current') setUnknown(true);
    } catch (error) {
      if (current !== generation.current) return;
      original.current = client.returnApprovalPending(reference.trim()); setUnknown(!!original.current);
      if (!original.current) setView(undefined);
      setMessage(error instanceof CustomerApiError && [401,403,404].includes(error.status)
        ? 'Không xác minh được quyền duyệt hồ sơ tại trạm này.'
        : 'Chưa xác minh được điều kiện hoặc kết quả duyệt. Kiểm tra nguồn và biên nhận trước khi tiếp tục.');
    } finally { if (current === generation.current) { setBusy(false); acknowledge(false); } running.current = false; }
  }
  function clear() { setView(undefined); acknowledge(false); setMessage(''); }
  return <section className="so-main so-return" aria-busy={busy}>
    <h1>Duyệt yêu cầu hoàn hàng</h1>
    <p>Nhân viên được phân công hồ sơ độc lập với người gửi và người lập chuyến. Duyệt hoàn chưa chuyển hàng hoặc xác nhận người gửi đã nhận lại.</p>
    <div className="ops-task-grid so-return-grid">
    <form className="pw-panel" onSubmit={event => { event.preventDefault(); void execute('current'); }}>
      <fieldset disabled={busy || unknown || !!view}>
        <label>Trạm đang giữ hàng<select required value={site} onChange={e => { setSite(e.target.value); clear(); }}>
          <option value="">Chọn trạm được phân công</option>{sites.map(s => <option key={s.code}>{s.code}</option>)}</select></label>
        <label>Mã yêu cầu hoàn<input required value={reference} maxLength={36} autoComplete="off" onChange={e => { setReference(e.target.value); clear(); }} /></label>
      </fieldset>
      {!view && !unknown && <button className="pw-primary" disabled={busy || !site} type="submit">Kiểm tra hồ sơ hoàn</button>}
      {!sites.length && !busy && <button className="pw-secondary" type="button" onClick={() => { setBusy(true); retrySites(); }}>Tải lại trạm</button>}
    </form>
    <div className="so-return-result">
    {busy && <p role="status">Đang kiểm tra hồ sơ và nguồn nghiệp vụ…</p>}{message && <p role="alert">{message}</p>}
    {unknown ? <><p role="alert">Chưa xác định kết quả. Chỉ tra biên nhận gốc, không gửi lại lệnh duyệt.</p>
      <button className="pw-secondary" disabled={busy} onClick={() => void execute('receipt')}>Tra biên nhận duyệt hoàn</button></>
      : view?.status === 'APPROVED' ? <div className="pw-panel" role="status"><h2>Đã duyệt hoàn</h2>
        <p>Biên nhận: <span className="pb-code">{view.receiptId}</span></p>{view.decidedAt && <p>{shipmentDate(view.decidedAt)}</p>}
        <p>Tiếp tục phân loại và lập chuyến theo tuyến hoàn đã công bố. Chỉ hoàn tất khi có bàn giao thật cho người nhận hợp lệ.</p></div>
      : view ? <div className="pw-panel"><h2>Hồ sơ đủ điều kiện xem xét</h2>
        <label className="so-check"><input type="checkbox" disabled={busy} checked={acknowledged} onChange={e => acknowledge(e.target.checked)} /> Tôi đã đối chiếu hồ sơ, các kiện đã nhận lại tại trạm và xác nhận duyệt hoàn theo quyết định hiện hành.</label>
        <button className="pw-primary" disabled={busy || !acknowledged} onClick={() => void execute('approve')}>Xác nhận duyệt hoàn</button></div> : null}
    {!unknown && view && <button className="pw-secondary" disabled={busy} onClick={clear}>Tra cứu hồ sơ khác</button>}
    </div></div>
  </section>;
}

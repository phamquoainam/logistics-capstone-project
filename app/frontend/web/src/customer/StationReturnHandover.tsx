import { useEffect, useRef, useState } from 'react';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import { useLinehaulSites } from './useLinehaulSites';
import type { ReturnLookup, ReturnCurrent, ReturnHandoverReceipt, StationReturnCommand } from './return-handover';
import { shipmentDate } from './shipment-management';
import './station.css';

export default function StationReturnHandover() {
  const [busy, setBusy] = useState(true), [message, setMessage] = useState('');
  const [reference, setReference] = useState(''), [barcode, setBarcode] = useState('');
  const [owner, setOwner] = useState<ReturnLookup>(), [view, setView] = useState<ReturnCurrent | ReturnHandoverReceipt>();
  const [unknown, setUnknown] = useState(false), [acknowledged, acknowledge] = useState(false);
  const original = useRef<StationReturnCommand | undefined>(undefined), running = useRef(false), generation = useRef(0);
  useEffect(() => () => { generation.current++; }, []);
  const { sites, site, setSite, retrySites } = useLinehaulSites(operationsClient.listReturnHandoverSites,
    () => setBusy(false), () => { setBusy(false); setMessage('Chưa tải được trạm được phân công. Hãy thử lại.'); });
  function failed(error: unknown) {
    acknowledge(false);
    setMessage(error instanceof CustomerApiError && [401,403,404].includes(error.status)
      ? 'Không xác minh được quyền hoặc hồ sơ hoàn tại trạm này. Không ghi nhận bàn giao.'
      : 'Chưa xác minh được điều kiện bàn giao hoàn. Hàng và biên nhận giữ nguyên; hãy kiểm tra lại.');
  }
  async function read() {
    if (running.current || original.current || !site) return;
    running.current = true; setBusy(true); setMessage(''); acknowledge(false);
    const current = generation.current;
    try {
      let selected = owner;
      if (!selected) {
        const cargo = (await operationsClient.lookupStationParcel(site, barcode.trim())).cargo;
        const account = operationsClient.getSnapshot().subject?.accountId;
        if (!account || !('shipmentId' in cargo)) throw new CustomerApiError('RESPONSE_INVALID');
        selected = { accountId: account, returnId: reference.trim(), shipmentId: cargo.shipmentId,
          parcelIds: cargo.parcels.map(p => p.id) };
      }
      const pending = operationsClient.returnHandoverPending(selected.returnId);
      if (current !== generation.current) return;
      setOwner(selected);
      if (pending) { original.current = pending; setUnknown(true); return; }
      const result = await operationsClient.returnHandoverCurrent(site, selected);
      if (current === generation.current) setView(result);
    } catch (error) { if (current === generation.current) { setView(undefined); failed(error); } }
    finally { if (current === generation.current) setBusy(false); running.current = false; }
  }
  async function complete(lookup: boolean) {
    if (running.current || !owner || !lookup && (!acknowledged || !view || !('canCompleteHandover' in view)
        || !view.canCompleteHandover || !view.confirmationId || original.current)) return;
    if (!lookup && view && 'sourceDigest' in view && view.confirmationId) original.current = {
      owner, selected: { returnId: view.returnId, returnVersion: view.returnVersion, shipmentId: view.shipmentId,
        stationId: view.stationId, stationVersion: view.stationVersion, parcelIds: [...view.parcelIds] },
      confirmationId: view.confirmationId, sourceDigest: view.sourceDigest, key: crypto.randomUUID() };
    const command = original.current;
    if (!command) return;
    running.current = true; setBusy(true); setMessage('');
    const current = generation.current;
    try {
      const receipt = await (lookup ? operationsClient.returnHandoverReceipt(command) : operationsClient.returnHandoverComplete(command));
      if (current !== generation.current) return;
      if (receipt) { setView(receipt); setUnknown(false); original.current = undefined; acknowledge(false); }
      else setUnknown(true);
    } catch (error) {
      if (current !== generation.current) return;
      original.current = operationsClient.returnHandoverPending(owner.returnId); setUnknown(!!original.current);
      if (!original.current) setView(undefined);
      failed(error);
    } finally { if (current === generation.current) setBusy(false); running.current = false; }
  }
  function clear() { setOwner(undefined); setView(undefined); acknowledge(false); setMessage(''); }
  return <section className="so-main so-return" aria-busy={busy}>
    <h1>Bàn giao hàng hoàn cho người gửi</h1>
    <p>Đối chiếu mã yêu cầu và nhãn kiện tại điểm gửi gốc. Chỉ hoàn tất sau khi người nhận được ủy quyền đã xác nhận thực nhận.</p>
    <div className="ops-task-grid so-return-grid">
    <form className="pw-panel" onSubmit={event => { event.preventDefault(); void read(); }}>
      <fieldset disabled={busy || unknown || !!view}>
        <label>Trạm bàn giao<select required value={site} onChange={e => { setSite(e.target.value); clear(); }}>
          <option value="">Chọn trạm được phân công</option>{sites.map(s => <option key={s.code}>{s.code}</option>)}</select></label>
        <label>Mã yêu cầu hoàn<input required value={reference} maxLength={36} autoComplete="off" onChange={e => { setReference(e.target.value); clear(); }} /></label>
        <label>Mã nhãn một kiện trong lô<input className="ops-scan-input" autoCapitalize="none" spellCheck={false} required value={barcode} maxLength={37} autoComplete="off" onChange={e => { setBarcode(e.target.value); clear(); }} /></label>
      </fieldset>
      {!view && !unknown && <button className="pw-primary" disabled={busy || !site} type="submit">Kiểm tra bàn giao hoàn</button>}
      {!sites.length && !busy && !message && <p role="status">Chưa có trạm được phép bàn giao hoàn.</p>}
      {!sites.length && !busy && <button className="pw-secondary" type="button" onClick={() => { setBusy(true); retrySites(); }}>Tải lại trạm</button>}
    </form>
    <div className="so-return-result">
    {busy && <p role="status">Đang đối chiếu nguồn và biên nhận…</p>}{message && <p role="alert">{message}</p>}
    {unknown ? <><p role="alert">Chưa xác định kết quả. Chỉ tra biên nhận gốc, không tạo lệnh bàn giao khác.</p>
      <button className="pw-secondary" disabled={busy} onClick={() => void complete(true)}>Tra biên nhận bàn giao hoàn</button></>
      : view?.stage === 'RETURNED' ? <div className="pw-panel" role="status"><h2>Đã hoàn tất bàn giao {view.parcelIds.length} kiện hoàn</h2>
        <p>Biên nhận: <span className="pb-code">{view.handoverReceiptId}</span></p>{'handedOverAt' in view && view.handedOverAt && <p>{shipmentDate(view.handedOverAt)}</p>}</div>
      : view ? <div className="pw-panel"><h2>Đối chiếu {view.parcelIds.length} kiện hoàn</h2>
        <p>{view.stage === 'RECIPIENT_CONFIRMED' ? 'Người nhận đã xác nhận nhận hàng. Nhân viên trạm cần đối chiếu thực tế trước khi hoàn tất.' : 'Đang chờ người nhận được ủy quyền xác nhận. Chưa được hoàn tất bàn giao.'}</p>
        {view.parcelIds.map((id, i) => <p className="pb-code" key={id}>Kiện {i + 1}: AP-P-{id.replaceAll('-', '')}</p>)}
        {'canCompleteHandover' in view && view.canCompleteHandover && <><label className="so-check"><input type="checkbox" checked={acknowledged} disabled={busy} onChange={e => acknowledge(e.target.checked)} /> Tôi đã đối chiếu đủ kiện và thực tế bàn giao cho đúng người nhận đã xác nhận.</label>
          <button className="pw-primary" disabled={busy || !acknowledged} onClick={() => void complete(false)}>Hoàn tất bàn giao hoàn</button></>}
        <button className="pw-secondary" disabled={busy} onClick={() => void read()}>Cập nhật điều kiện bàn giao</button>
      </div> : null}
    {!unknown && owner && <button className="pw-secondary" disabled={busy} onClick={clear}>Tra cứu lô khác</button>}
    </div></div>
  </section>;
}

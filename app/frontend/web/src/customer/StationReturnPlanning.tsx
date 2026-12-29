import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { operationsClient } from './operations-client';
import { useLinehaulSites } from './useLinehaulSites';
import { CustomerApiError } from './client';
import { lifecycleStateLabel, type LifecycleTrip } from './linehaul-planning';
import type { ReturnPlanInput, ReturnPlanView } from './return-planning';
import './station.css';
import './station-inventory.css';

type Client = Pick<typeof operationsClient, 'listReturnSites' | 'returnPlanning' | 'returnPlanningPending' | 'returnPlanningSubmit' | 'returnPlanningReceipt'>;
export default function StationReturnPlanning({ client = operationsClient }: { client?: Client }) {
  const [busy, setBusy] = useState(true), [message, setMessage] = useState('');
  const [reference, setReference] = useState(''), [shipment, setShipment] = useState('');
  const [view, setView] = useState<ReturnPlanView>(), [manifest, setManifest] = useState(''), [driver, setDriver] = useState('');
  const [ack, setAck] = useState(false), [unknown, setUnknown] = useState(false);
  const running = useRef(false), generation = useRef(0), table = useRef<HTMLDivElement>(null);
  useEffect(() => { if (table.current) table.current.scrollLeft = 0; }, [view]);
  useEffect(() => () => { generation.current++; }, []);
  const { sites, site, setSite, retrySites } = useLinehaulSites(client.listReturnSites, () => setBusy(false),
    () => { setBusy(false); setMessage('Chưa tải được trạm được phân công. Hãy thử lại.'); });
  async function execute(operation: 'current' | 'command' | 'receipt', command?: ReturnPlanInput, version = 0, chosen = manifest, after: string | null = null) {
    if (running.current || !site || operation === 'command' && (!ack || unknown || !command)) return;
    running.current = true; setBusy(true); setMessage(''); const current = generation.current;
    try {
      const pending = client.returnPlanningPending(reference.trim());
      if (operation !== 'receipt' && pending) { setUnknown(true); return; }
      let target = chosen;
      if (operation !== 'current') {
        const receipt = operation === 'receipt' ? pending && await client.returnPlanningReceipt(pending)
          : await client.returnPlanningSubmit(site, reference.trim(), shipment.trim(), command!, version);
        if (current !== generation.current) return;
        if (!receipt) { setUnknown(true); return; }
        setUnknown(false);
        if (receipt.operation === 'MANIFEST_CREATE' || receipt.operation === 'MANIFEST_SEAL') target = receipt.targetId;
        setMessage('Đã xác minh biên nhận. Đang tải trạng thái hiện hành.');
      }
      // A successful command is not replayed if this separate read fails.
      setManifest(target);
      const result = await client.returnPlanning(site, reference.trim(), shipment.trim(), target || null, after);
      if (current !== generation.current) return;
      setView(result); setDriver(''); setMessage('');
    } catch (error) {
      if (current !== generation.current) return;
      setUnknown(!!client.returnPlanningPending(reference.trim())); setView(undefined);
      setMessage(error instanceof CustomerApiError && [401,403,404].includes(error.status)
        ? 'Không xác minh được quyền lập chuyến hoàn cho hồ sơ và trạm này.'
        : 'Chưa xác minh được trạng thái hoặc nguồn chuyến hoàn. Tải lại trạng thái; nếu mất phản hồi, chỉ tra biên nhận gốc.');
    } finally { if (current === generation.current) { setBusy(false); setAck(false); } running.current = false; }
  }
  function clear() { setView(undefined); setManifest(''); setDriver(''); setAck(false); setMessage(''); }
  const items = view?.parcels.flatMap(p => p.decisionId && p.decisionVersion ? [{ parcelId: p.parcelId, decisionId: p.decisionId,
    decisionVersion: p.decisionVersion, handlingVersion: p.handlingVersion }] : []) ?? [];
  const ready = !!view && items.length === view.parcels.length && view.parcels.every(p => !p.allocated);
  return <section className="so-main so-return" aria-busy={busy}>
    <h1>Chuẩn bị chuyến hoàn</h1>
    <p>Phân loại đúng tập kiện đã nhận lại, tạo và niêm phong Manifest rồi phân công tài xế. Nhân viên lập chuyến phải khác người duyệt hoàn.</p>
    <div className="ops-task-grid so-return-grid">
    <form className="pw-panel" onSubmit={e => { e.preventDefault(); void execute('current'); }}>
      <fieldset disabled={busy || unknown || !!view}>
        <label>Trạm đang giữ hàng<select required value={site} onChange={e => { setSite(e.target.value); clear(); }}>
          <option value="">Chọn trạm được phân công</option>{sites.map(s => <option key={s.code}>{s.code}</option>)}</select></label>
        <label>Mã yêu cầu hoàn<input required maxLength={36} value={reference} autoComplete="off" onChange={e => { setReference(e.target.value); clear(); }} /></label>
        <label>Mã vận đơn nội bộ<input required maxLength={36} value={shipment} autoComplete="off" onChange={e => { setShipment(e.target.value); clear(); }} /></label>
      </fieldset>
      {!unknown && <button className="pw-secondary" type="submit" disabled={busy || !site}>Tải trạng thái chuyến hoàn</button>}
      {!sites.length && !busy && <button className="pw-secondary" type="button" onClick={() => { setBusy(true); retrySites(); }}>Tải lại trạm</button>}
    </form>
    <div className="so-return-result">
    {busy && <p role="status">Đang kiểm tra phân công, kiện hàng và tuyến hoàn…</p>}{message && <p role="alert">{message}</p>}
    {unknown ? <div className="pw-panel"><p role="alert">Chưa xác định kết quả thao tác. Giữ màn hình này và chỉ tra biên nhận gốc, không gửi lại lệnh.</p>
      <button className="pw-primary" disabled={busy} onClick={() => void execute('receipt')}>Tra biên nhận chuẩn bị chuyến hoàn</button></div> : view && <>
      <div className="pw-panel"><h2>Tuyến hoàn đã xác minh</h2><p>{view.stationCode} → {view.route.destinationCode} · {view.route.serviceCode} · {view.parcels.length} kiện</p>
        <p>Quyết định hoàn v{view.returnVersion}. Tuyến chiều về được kiểm tra độc lập, không thay đổi báo giá hoặc cước ban đầu.</p></div>
      {!view.trip && <label className="so-check"><input type="checkbox" checked={ack} disabled={busy} onChange={e => setAck(e.target.checked)} /> Tôi đã đối chiếu kiện hàng và thông tin thao tác tiếp theo.</label>}
      <div className="si-table" ref={table} tabIndex={0} role="region" aria-label="Danh sách kiện hoàn"><table data-records=""><caption>Kiện trong quyết định hoàn</caption><thead><tr><th scope="col">Mã kiện</th><th scope="col">Trạng thái</th><th scope="col">Thao tác</th></tr></thead>
        <tbody>{view.parcels.map(p => <tr key={p.parcelId}><td data-label="Mã kiện" className="pb-code">AP-P-{p.parcelId.replaceAll('-', '')}</td>
          <td data-label="Trạng thái"><span className="ops-state">{p.allocated ? 'Đã vào Manifest' : p.decisionId ? 'Đã có phân loại' : 'Chưa phân loại tại trạm'}</span></td><td data-label="Thao tác">
            {!p.allocated && p.canWrite && <button className="pw-secondary" disabled={busy || !ack} onClick={() => void execute('command',
              { operation: 'SORT', input: { parcelId: p.parcelId, handlingVersion: p.handlingVersion, route: view.route.reference } }, p.expectedVersion)}>
              {p.decisionId ? 'Xác minh lại phân loại' : 'Phân loại hoàn'}</button>}</td></tr>)}</tbody></table></div>
      {!view.manifest && <div className="pw-panel"><h2>Manifest chiều hoàn</h2>
        <label>Manifest hiện có<select value={manifest} disabled={busy} onChange={e => setManifest(e.target.value)}><option value="">Chọn Manifest để tiếp tục</option>
          {view.manifests.map(m => <option key={m.id} value={m.id}>{m.code} · {m.itemCount} kiện · {m.state === 'SEALED' ? 'Đã niêm phong' : 'Bản nháp'}</option>)}</select></label>
        <button className="pw-secondary" disabled={busy || !manifest} onClick={() => void execute('current')}>Mở Manifest đã chọn</button>
        {view.nextAfter && <button className="pw-secondary" disabled={busy} onClick={() => void execute('current', undefined, 0, '', view.nextAfter)}>Xem thêm Manifest</button>}
        <p>Danh sách theo tuyến có thể gồm hồ sơ khác. Chỉ mở được Manifest khớp toàn bộ tập kiện của quyết định này.</p>
        {view.canCreateManifest && <button className="pw-primary" disabled={busy || !ack || !ready} onClick={() => void execute('command',
          { operation: 'MANIFEST_CREATE', input: { manifestId: null, route: view.route.reference, items } })}>Tạo Manifest hoàn</button>}</div>}
      {view.manifest && <div className="pw-panel"><h2 className="pb-code">Manifest {view.manifest.code}</h2>
        <p>{view.manifest.state === 'SEALED' ? 'Đã niêm phong' : 'Bản nháp'} · v{view.manifest.version} · {view.manifest.items.length} kiện</p>
        {view.manifest.state === 'DRAFT' && view.manifest.canSeal && <button className="pw-primary" disabled={busy || !ack} onClick={() => void execute('command',
          { operation: 'MANIFEST_SEAL', input: { manifestId: view.manifest!.id, route: view.route.reference, items: view.manifest!.items } }, view.manifest!.version)}>Niêm phong Manifest hoàn</button>}
        {view.manifest.state === 'SEALED' && !view.trip && <><label>Tài xế đủ điều kiện<select value={driver} disabled={busy} onChange={e => setDriver(e.target.value)}>
          <option value="">Chọn tài xế</option>{view.drivers.map(d => <option key={d.id} value={d.id}>{d.displayName}</option>)}</select></label>
          {!view.drivers.length && <p>Chưa có tài xế đủ điều kiện trong danh sách hiện hành. Kiểm tra phân công và quyền trước khi tiếp tục.</p>}
          <button className="pw-primary" disabled={busy || !ack || !driver} onClick={() => void execute('command', { operation: 'TRIP_CREATE',
            input: { manifestId: view.manifest!.id, manifestVersion: view.manifest!.version, sealId: view.manifest!.sealId!, driverId: driver } })}>Lập chuyến hoàn</button></>}
      </div>}
      {view.trip && <div className="pw-panel" role="status"><h2>Chuyến hoàn đã được lập</h2><p className="pb-code">{view.trip.code}</p>
        <p>{lifecycleStateLabel(view.trip.state as LifecycleTrip['state'])} · v{view.trip.version}</p><p>Chưa xác nhận người gửi đã nhận lại hàng. Tiếp tục bàn giao, vận chuyển và tiếp nhận tại trạm gốc.</p>
        <Link to="/ops/handovers">Đến bàn giao chuyến</Link></div>}
      <button className="pw-secondary" disabled={busy} onClick={clear}>Tra cứu hồ sơ khác</button>
    </>}
    </div></div>
  </section>;
}

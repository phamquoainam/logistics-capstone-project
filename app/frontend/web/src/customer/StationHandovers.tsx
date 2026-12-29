import { refreshLinehaul } from './linehaul-refresh';
import { LinehaulScanForm } from './LinehaulScanForm';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useLinehaulSites } from './useLinehaulSites';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import { lifecycleStateLabel } from './linehaul-planning';
import type { RoutedHandoverCommand, HandoverOperation, RoutedHandoverResult, RoutedHandoverWorkspace, RoutedHandoverPage } from './linehaul-handover';
import './station-inventory.css';
import './station-manifest.css';
import './station-transfers.css';

type Pending = { site: string; key: string; operation: HandoverOperation; command: RoutedHandoverCommand };
const time = (value: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(value));
function message(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 401) return 'Phiên Operations hết hiệu lực. Đăng nhập lại để tiếp tục.';
    if (error.status === 403) return 'Quyền tại điểm đi không còn hiệu lực. Dữ liệu đã được xóa khỏi màn hình.';
    if (error.status === 404) return 'Không đọc được chuyến hoặc biên nhận trong phạm vi hiện hành.';
    if (error.status === 412) return 'Phiên bản chuyến đã thay đổi. Tải lại trước khi tiếp tục.';
    if (error.status === 409) return 'Niêm phong, tập kiện, phân công hoặc xác nhận chưa hợp lệ. Đối chiếu và tải lại chuyến.';
    if (error.status === 400) return 'Kiểm tra mã niêm phong hoặc mã kiện vừa quét.';
    if (error.status === 429) return 'Có nhiều yêu cầu. Chờ rồi thử lại.';
  }
  return 'Nguồn bàn giao hiện chưa khả dụng. Tải lại để kiểm tra.';
}
export default function StationHandovers() {
  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    operationsClient.listHandoverSites,
    code => { if (code) void load(code, [undefined], 0); else setReading(false); },
    failure => { report(failure); setReading(false); },
  );
  const [page, setPage] = useState<RoutedHandoverPage>(), [workspace, setWorkspace] = useState<RoutedHandoverWorkspace>(), [receipt, setReceipt] = useState<RoutedHandoverResult>();
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [position, setPosition] = useState(0);
  const [kind, setKind] = useState<'SEAL' | 'PARCEL'>('SEAL'), [value, setValue] = useState('');
  const [reading, setReading] = useState(true), [writing, setWriting] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState('');
  const scanField = useRef<HTMLInputElement>(null);
  const restoreScanFocus = useRef(false);
  const generation = useRef(0), lifetime = useRef({ active: true }), pending = useRef<Pending | undefined>(undefined), running = useRef(false);
  const clear = useCallback(() => {clearSites();setCursors([undefined]);setPosition(0);setKind('SEAL');restoreScanFocus.current = false;++generation.current;pending.current = undefined;setPage(undefined);setWorkspace(undefined);setReceipt(undefined);setValue('');setUncertain(false);setReading(false);setWriting(false);}, [clearSites]);
  const report = useCallback((failure: unknown) => {if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) clear();setError(message(failure));}, [clear]);
  const load = useCallback(async (code: string, pages: (string | undefined)[], index: number) => {
    const turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');setPage(undefined);setWorkspace(undefined);setReceipt(undefined);setValue('');
    // Reload must repeat this site's query even if its first request fails.
    setCursors(pages);
    setPosition(index);
    try {
      const result = await operationsClient.listHandovers(code, pages[index]);
      if (owner.active && turn === generation.current) setPage(result);
    }
    catch (failure) {
      if (!owner.active || turn !== generation.current) return;
      report(failure);
      if (failure instanceof CustomerApiError && failure.status === 403) {
        setReading(true);
        retrySites(code);
      }
    } finally {
      if (owner.active && turn === generation.current) setReading(false);
    }
  }, [report, retrySites]);
  useEffect(() => {
    const owner = { active: true };
    lifetime.current = owner;
    return () => { owner.active = false; pending.current = undefined; running.current = false; };
  }, []);
  function reload() {
    if (site) {
      void load(site, cursors, position);
      return;
    }
    setReading(true);
    setError('');
    retrySites();
  }
  async function open(id: string) {
    const turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');setWorkspace(undefined);setReceipt(undefined);setValue('');
    try {const result = await operationsClient.readHandover(site, id);if (owner.active && turn === generation.current) setWorkspace(result);}
    catch (failure) {if (owner.active && turn === generation.current) report(failure);}finally {if (owner.active && turn === generation.current) setReading(false);}
  }
  async function send(operation: HandoverOperation, retry = false, recover = false) {
    if (running.current) return;
    if (!retry && !recover) {
      if (operation !== 'SCAN' && value) return;
      if (!workspace || !workspace.canHandover || workspace.handover) return;
      pending.current = { site, key: crypto.randomUUID(), operation, command: { tripId: workspace.trip.id, expectedVersion: workspace.trip.version, routing: { routeVersion: workspace.effectiveRoute.routeVersion, routeRevisionId: workspace.effectiveRoute.routeRevisionId }, scan: operation === 'SCAN' ? { kind, value } : null } };
    }
    const original = pending.current;if (!original) return;
    const focusAfterScan = !retry && !recover && original.operation === 'SCAN'
      && !!scanField.current?.form?.contains(document.activeElement);
    const turn = ++generation.current, owner = lifetime.current;running.current = true;setWriting(true);setError('');setWorkspace(undefined);setPage(undefined);setReceipt(undefined);
    try {
      const result = recover ? await operationsClient.handoverCommand(original.site, original.key, original.operation, original.command) : await operationsClient.writeHandover(original.site, original.operation, original.command, original.key);
      if (owner.active && turn === generation.current) {
        pending.current = undefined;setUncertain(false);setReceipt(result);setValue('');
        // Original-key results are immutable history, even when their old state
        // was ASSIGNED. Refresh current facts separately; read failure must not
        // turn a known committed receipt into another unknown mutation outcome.
        const [current, list] = await refreshLinehaul(
          operationsClient.readHandover(original.site, original.command.tripId),
          operationsClient.listHandovers(original.site),
        );
        if (!owner.active || turn !== generation.current) return;
        if (current.status === 'fulfilled') {
          const next = current.value;
          restoreScanFocus.current = focusAfterScan && next.trip.id === original.command.tripId
            && next.trip.version === original.command.expectedVersion
            && next.effectiveRoute.routeRevisionId === original.command.routing.routeRevisionId
            && next.effectiveRoute.routeVersion === original.command.routing.routeVersion;
          setWorkspace(next);
        } else setError(message(current.reason));
        if (list.status === 'fulfilled') {setPage(list.value);setCursors([undefined]);setPosition(0);}else setError(message(list.reason));
      }
    } catch (failure) {
      if (owner.active && turn === generation.current) {
        if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) report(failure);
        else if (recover && failure instanceof CustomerApiError && failure.status === 404) {setUncertain(true);setError('Chưa thấy biên nhận. Thử lại đúng yêu cầu gốc để xác định kết quả.');}
        else if (recover || !(failure instanceof CustomerApiError) || ['OUTCOME_UNKNOWN', 'RESPONSE_INVALID'].includes(failure.code) || failure.status === 0 || failure.status >= 500) {setUncertain(true);setError('Chưa xác định kết quả. Giữ nguyên yêu cầu để tra cứu hoặc thử lại cùng mã.');}
        else {pending.current = undefined;setUncertain(false);setWorkspace(undefined);report(failure);}
      }
    } finally {running.current = false;if (owner.active) setWriting(false);}
  }
  const locked = reading || writing || uncertain, trip = workspace?.trip;
  useEffect(() => {
    if (!restoreScanFocus.current || locked) return;
    restoreScanFocus.current = false;
    if (workspace?.canHandover && !workspace.handover && document.activeElement === document.body) {
      scanField.current?.focus();
    }
  }, [locked, workspace]);
  const allScanned = !!workspace?.scans.sealVerified && workspace.scans.parcelIds.length === workspace.trip.items.length;
  const validScan = kind === 'SEAL' ? /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000' : /^AP-P-[0-9a-f]{32}$/.test(value);
  return <section className="si-page sm-page st-page st-handovers" aria-labelledby="handovers-title">
    <header><h1 id="handovers-title">Bàn giao điểm đi</h1><p>Đối chiếu niêm phong và từng kiện thực tế. Tài xế xác nhận riêng trên ứng dụng Courier.</p></header>
    <div className="si-filters"><label>Station<select disabled={locked || !sites.length} value={site} onChange={e => {setSite(e.target.value);void load(e.target.value, [undefined], 0);}}><option value="" disabled>Chọn Station</option>{sites.map(s => <option key={s.code}>{s.code}</option>)}</select></label><button disabled={locked} onClick={reload}>Tải lại danh sách</button></div>
    {error && <p role="alert">{error}</p>}{reading && <p role="status">Đang tải dữ liệu hiện hành…</p>}
    {!reading && !sites.length && !error && <p>Chưa có Station trong phạm vi được cấp.</p>}
    {uncertain && <div role="status"><p>Yêu cầu đang chờ xác định kết quả.</p><button disabled={writing} onClick={() => void send('SCAN', false, true)}>Tra cứu yêu cầu gốc</button><button disabled={writing} onClick={() => void send('SCAN', true)}>Thử lại đúng yêu cầu</button></div>}
    {page && <>
      <p>{page.total} chuyến trong phạm vi hiện hành.</p>
      <div className="si-table st-incoming" role="region" aria-label="Danh sách chuyến bàn giao" tabIndex={0}>
        <table className="st-comparison">
          <caption>Chuyến và bàn giao điểm đi</caption>
          <thead><tr>
            <th scope="col">Mã chuyến</th>
            <th scope="col">Trạng thái</th>
            <th scope="col">Điểm đến hiện hành</th>
            <th scope="col">Tài xế</th>
            <th scope="col">Số kiện</th>
            <th scope="col">Chi tiết</th>
          </tr></thead>
          <tbody>{page.items.map(({ trip: t, effectiveRoute }) => (
            <tr key={t.id}>
              <td data-label="Mã chuyến"><div className="st-trip-summary"><code>{t.code}</code></div></td>
              <td data-label="Trạng thái"><span className="ops-state">{lifecycleStateLabel(t.state)}</span></td>
              <td data-label="Điểm đến hiện hành">{effectiveRoute.effectiveLeg.destinationCode}{effectiveRoute.routeKind === 'REROUTED' && <small> · Tuyến gốc: {t.route.destinationCode}</small>}</td>
              <td data-label="Tài xế">{t.assignment.driverDisplayName}</td>
              <td data-label="Số kiện">{t.itemCount}</td>
              <td data-label="Chi tiết"><button aria-label={'Mở ' + t.code} disabled={locked} onClick={() => void open(t.id)}>Mở chuyến</button></td>
            </tr>
          ))}</tbody>
        </table>
      </div>
      {!page.items.length && <p>Không có chuyến trong phạm vi hiện hành.</p>}<nav aria-label="Trang bàn giao"><button disabled={locked || position === 0} onClick={() => void load(site, cursors, position - 1)}>Trang trước</button><button disabled={locked || !page.nextAfter} onClick={() => {if (page.nextAfter) void load(site, [...cursors.slice(0, position + 1), page.nextAfter], position + 1);}}>Trang sau</button></nav></>}
    {workspace && trip && <section aria-labelledby="handover-detail"><h2 id="handover-detail">{trip.code}</h2>
      <div className="ops-task-grid">
      <div>
      <h3>Đối chiếu chuyến</h3>
      <p>{site} → {workspace.effectiveRoute.effectiveLeg.destinationCode} · Tài xế {trip.assignment.driverDisplayName}</p><p>{lifecycleStateLabel(trip.state)} · Phiên bản chuyến {trip.version} · Phân công {trip.assignment.version} · Manifest {trip.manifestVersion}</p>{workspace.effectiveRoute.routeKind === 'REROUTED' && <p>Đã điều chỉnh tuyến · Tuyến gốc: {site} → {trip.route.destinationCode} · Phiên bản tuyến {workspace.effectiveRoute.routeVersion}.</p>}<p>Niêm phong: {trip.seal.id}</p>
      <p>Quét niêm phong của tôi: {workspace.scans.sealVerified ? 'Đã đối chiếu' : 'Chưa đối chiếu'} · Quét kiện của tôi: {workspace.scans.parcelIds.length}/{trip.items.length}</p><p>Xác nhận tài xế: {workspace.driverConfirmed ? 'Đã ghi nhận' : 'Chưa ghi nhận'}</p>
      <div className="si-table st-parcels" role="region" aria-label="Bảng đối chiếu kiện bàn giao" tabIndex={0}><table data-records=""><caption>Tập kiện dự kiến và kết quả quét của tôi</caption><thead><tr><th>Mã kiện</th><th>ID vận đơn</th><th>Đối chiếu</th></tr></thead><tbody>{trip.items.map(i => <tr key={i.parcelId}><td data-label="Mã kiện">{i.barcode}</td><td data-label="ID vận đơn">{i.shipmentId}</td><td data-label="Đối chiếu">{workspace.scans.parcelIds.includes(i.parcelId) ? 'Đã quét' : 'Chưa quét'}</td></tr>)}</tbody></table></div>
      </div><aside className="ops-task-panel"><h3>Kiểm tra trước bàn giao</h3>
      {workspace.handover ? <p role="status">Đã bàn giao cho tài xế lúc {time(workspace.handover.confirmedAt)}. Mã bàn giao: {workspace.handover.movementId} · Phiên bản bàn giao gốc {workspace.handover.tripVersion}. Đây là lịch sử bàn giao tại điểm đi; không xác nhận người đang giữ kiện.</p> : <><p>Kiện vẫn được giữ tại Station cho đến khi xác nhận bàn giao hai phía hợp lệ.</p><button disabled={locked} onClick={() => void open(trip.id)}>Tải lại xác nhận tài xế</button>{workspace.canHandover ? <><LinehaulScanForm field={scanField} kind={kind} onKind={setKind} value={value} onValue={setValue}
        locked={locked} valid={validScan} onScan={() => void send('SCAN')} maxLength={80} /><button className="cp-primary" disabled={locked || !!value || !allScanned || !workspace.driverConfirmed} onClick={() => void send('CONFIRM')}>{writing ? 'Đang ghi nhận…' : 'Xác nhận bàn giao cho tài xế'}</button></> : <p>Chưa có quyền xác nhận bàn giao tại Station/Hub này.</p>}</>}
      </aside></div>
    </section>}
    {receipt && <section aria-labelledby="handover-receipt"><h2 id="handover-receipt">Biên nhận yêu cầu</h2><p role="status">Đã ghi nhận {receipt.receipt.operation === 'HANDOVER_OPS_CONFIRM' ? 'bàn giao' : 'quét đối chiếu'} · Mã yêu cầu {receipt.receipt.operationId}{receipt.receipt.replayed ? ' · Biên nhận yêu cầu trước' : ''}.</p><p>{receipt.workspace.trip.code} · Phiên bản được lưu {receipt.receipt.committedVersion}. Biên nhận giữ kết quả tại thời điểm ghi nhận; dữ liệu hiện hành được tải riêng.</p>{receipt.workspace.handover && <p>Bàn giao được ghi nhận lúc {time(receipt.workspace.handover.confirmedAt)} · {receipt.workspace.handover.movementId}.</p>}<details><summary>Tập kiện trong biên nhận</summary><div className="si-table st-parcels" role="region" aria-label="Bảng kiện theo biên nhận" tabIndex={0}><table><caption>Tập kiện được lưu cùng yêu cầu gốc</caption><thead><tr><th>Mã kiện</th><th>ID vận đơn</th></tr></thead><tbody>{receipt.workspace.trip.items.map(i => <tr key={i.parcelId}><td>{i.barcode}</td><td>{i.shipmentId}</td></tr>)}</tbody></table></div></details></section>}
  </section>;
}

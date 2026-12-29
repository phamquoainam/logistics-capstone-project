import { refreshLinehaul } from './linehaul-refresh';
import { LinehaulScanForm } from './LinehaulScanForm';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useLinehaulSites } from './useLinehaulSites';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import type { RoutedReceivingCommand as ReceivingCommand, ReceivingOperation, ReceivingScan, RoutedReceivingResult as ReceivingResult, RoutedReceivingWorkspace as ReceivingWorkspace, RoutedReceivingPage } from './linehaul-receiving';
import './station-inventory.css';
import './station-manifest.css';
import './station-transfers.css';

type Incoming = RoutedReceivingPage;
type DamageDraft = { binding: string; parcelIds: string[] };
function receivingBinding(current: ReceivingWorkspace) {
  const { destinationSiteId, trip, arrival, effectiveRoute } = current;
  return JSON.stringify([destinationSiteId, trip.id, trip.version, arrival.id, effectiveRoute.routeVersion, effectiveRoute.routeRevisionId]);
}
type Pending = { site: string; key: string; operation: ReceivingOperation; command: ReceivingCommand };
const stateName = { ASSIGNED: 'Đã phân công', HANDOVER_CONFIRMED: 'Đã bàn giao', IN_TRANSIT: 'Đang vận chuyển', ARRIVED: 'Đã đến điểm đích', RECEIVING: 'Đã nhận một phần', RECEIVED: 'Đã nhận đủ' };
const discrepancyName = { MISSING: 'Thiếu kiện', EXTRA: 'Kiện ngoài tập dự kiến', SEAL_MISMATCH: 'Sai niêm phong', DAMAGED: 'Kiện hư hỏng' };
const scanName = { MATCHED: 'Khớp', EXTRA: 'Ngoài tập dự kiến', SEAL_MISMATCH: 'Sai niêm phong', ALREADY_RECEIVED: 'Đã được nhận trước' };
const time = (value: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(value));
function message(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 401) return 'Phiên Operations hết hiệu lực. Đăng nhập lại để tiếp tục.';
    if (error.status === 403) return 'Quyền tại điểm đích không còn hiệu lực. Dữ liệu đã được xóa khỏi màn hình.';
    if (error.status === 404) return 'Không đọc được chuyến hoặc biên nhận trong phạm vi hiện hành.';
    if (error.status === 412) return 'Phiên bản chuyến đã thay đổi. Tải lại trước khi tiếp tục.';
    if (error.status === 409) return 'Chuyến, niêm phong, quét đối chiếu hoặc holder đã thay đổi. Tải lại để kiểm tra.';
    if (error.status === 400) return 'Kiểm tra mã quét và các kiện được chọn.';
    if (error.status === 429) return 'Có nhiều yêu cầu. Chờ rồi thử lại.';
  }
  return 'Nguồn tiếp nhận hiện chưa khả dụng. Tải lại để kiểm tra.';
}
export default function StationReceiving() {
  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    operationsClient.listReceivingSites,
    code => { if (code) void load(code, [undefined], 0); else setReading(false); },
    failure => { report(failure); setReading(false); },
  );
  const [page, setPage] = useState<Incoming>(), [workspace, setWorkspace] = useState<ReceivingWorkspace>(), [receipt, setReceipt] = useState<ReceivingResult & { warning?: ReceivingScan }>();
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [position, setPosition] = useState(0);
  const [kind, setKind] = useState<'SEAL' | 'PARCEL'>('SEAL'), [value, setValue] = useState('');
  // Keep unsaved checks only for this screen and Site. Never infer a current scan from a receipt.
  const [drafts, setDrafts] = useState<ReadonlyMap<string, DamageDraft>>(() => new Map());
  const draft = workspace && drafts.get(workspace.trip.id);
  const damaged = workspace && draft?.binding === receivingBinding(workspace)
    ? draft.parcelIds.filter(id => workspace.reconciliation.validScannedParcelIds.includes(id)) : [];
  function updateDamage(tripId: string, selection?: DamageDraft) {
    setDrafts(previous => {
      const next = new Map(previous);
      if (selection?.parcelIds.length) next.set(tripId, selection);
      else next.delete(tripId);
      return next;
    });
  }
  const [reading, setReading] = useState(true), [writing, setWriting] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState('');
  const scanField = useRef<HTMLInputElement>(null), restoreScanFocus = useRef(false);
  const generation = useRef(0), lifetime = useRef({ active: true }), pending = useRef<Pending | undefined>(undefined), running = useRef(false);
  const clear = useCallback(() => {
    restoreScanFocus.current = false;
    ++generation.current;
    pending.current = undefined;
    clearSites();
    setCursors([undefined]);
    setPosition(0);
    setPage(undefined);
    setWorkspace(undefined);
    setReceipt(undefined);
    setKind('SEAL');
    setValue('');
    setDrafts(new Map());
    setUncertain(false);
    setReading(false);
    setWriting(false);
  }, [clearSites]);
  const report = useCallback((failure: unknown) => {if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) clear();setError(message(failure));}, [clear]);
  const load = useCallback(async (code: string, pages: (string | undefined)[], index: number) => {
    restoreScanFocus.current = false;
    const turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');setPage(undefined);setWorkspace(undefined);setReceipt(undefined);setValue('');
    // Reload must repeat this site's query even if its first request fails.
    setCursors(pages);
    setPosition(index);
    try {
      const result = await operationsClient.listIncoming(code, pages[index]);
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
    restoreScanFocus.current = false;
    const turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');setWorkspace(undefined);setReceipt(undefined);setValue('');
    try {
      const result = await operationsClient.readReceiving(site, id);
      if (owner.active && turn === generation.current) {
        setWorkspace(result);
        setKind(result.reconciliation.sealVerified ? 'PARCEL' : 'SEAL');
      }
    }
    catch (failure) {if (owner.active && turn === generation.current) report(failure);}finally {if (owner.active && turn === generation.current) setReading(false);}
  }
  async function send(operation: ReceivingOperation, retry = false, recover = false) {
    if (running.current) return;
    if (!retry && !recover) {
      if (operation !== 'SCAN' && value) return;
      if (!workspace || workspace.trip.state === 'RECEIVED' || (operation === 'CONFIRM' && damaged.length > 0)) return;
      const r = workspace.reconciliation;
      const scanIds = workspace.scans.filter(s => s.classification === 'MATCHED' && (s.kind === 'SEAL' || s.parcelId !== null && r.remainingParcelIds.includes(s.parcelId))).map(s => s.id);
      pending.current = { site, key: crypto.randomUUID(), operation, command: { tripId: workspace.trip.id, expectedVersion: workspace.trip.version,
        scan: operation === 'SCAN' ? { kind, value } : null, scanIds: operation === 'SCAN' ? null : scanIds, damagedParcelIds: operation === 'RECONCILE' ? damaged : null, routing: { routeVersion: workspace.effectiveRoute.routeVersion, routeRevisionId: workspace.effectiveRoute.routeRevisionId } } };
    }
    const original = pending.current;if (!original) return;
    const focusBinding = !retry && !recover && original.operation === 'SCAN' && workspace
      && scanField.current?.form?.contains(document.activeElement) ? receivingBinding(workspace) : undefined;
    const turn = ++generation.current, owner = lifetime.current;running.current = true;setWriting(true);setError('');setWorkspace(undefined);setPage(undefined);setReceipt(undefined);
    try {
      const result = recover ? await operationsClient.receivingCommand(original.site, original.key, original.operation, original.command) : await operationsClient.writeReceiving(original.site, original.operation, original.command, original.key);
      if (owner.active && turn === generation.current) {
        const scanning = original.operation === 'SCAN';
        const submitted = original.command.scan;
        const warning = submitted ? result.workspace.scans.find(scan =>
          scan.kind === submitted.kind && scan.value === submitted.value && scan.classification !== 'MATCHED'
        ) : undefined;
        pending.current = undefined;
        setUncertain(false);
        setReceipt({ ...result, warning });
        setValue('');
        if (!scanning) updateDamage(original.command.tripId);
        const [current, list] = await refreshLinehaul(
          operationsClient.readReceiving(original.site, original.command.tripId),
          operationsClient.listIncoming(original.site),
        );
        if (!owner.active || turn !== generation.current) return;
        if (current.status === 'fulfilled') {
          restoreScanFocus.current = !!focusBinding && focusBinding === receivingBinding(current.value);
          setWorkspace(current.value);
          // Only a fresh read can establish this session's seal, including after recovery.
          if (submitted?.kind === 'SEAL' && !warning) setKind(current.value.reconciliation.sealVerified ? 'PARCEL' : 'SEAL');
        }
        else setError(message(current.reason));
        if (list.status === 'fulfilled') {setPage(list.value);setCursors([undefined]);setPosition(0);}else setError(message(list.reason));
      }
    } catch (failure) {
      if (owner.active && turn === generation.current) {
        if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) report(failure);
        else if (recover && failure instanceof CustomerApiError && failure.status === 404) {setUncertain(true);setError('Chưa thấy biên nhận. Thử lại đúng yêu cầu gốc để xác định kết quả.');}
        else if (recover || !(failure instanceof CustomerApiError) || ['OUTCOME_UNKNOWN', 'RESPONSE_INVALID'].includes(failure.code) || failure.status === 0 || failure.status >= 500) {setUncertain(true);setError('Chưa xác định kết quả. Giữ nguyên yêu cầu để tra cứu hoặc thử lại cùng mã.');}
        else {pending.current = undefined;setUncertain(false);report(failure);}
      }
    } finally {running.current = false;if (owner.active) setWriting(false);}
  }
  useEffect(() => {
    if (!restoreScanFocus.current || reading || writing || uncertain) return;
    restoreScanFocus.current = false;
    if (workspace && workspace.trip.state !== 'RECEIVED' && document.activeElement === document.body) {
      scanField.current?.focus();
    }
  }, [workspace, reading, writing, uncertain]);
  const locked = reading || writing || uncertain, trip = workspace?.trip, r = workspace?.reconciliation;
  const validScan = kind === 'SEAL' ? /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000' : !!value && value.trim() === value && value.length <= 160;
  const openMissing = new Set<string>(), openDamaged = new Set<string>();
  for (const issue of r?.discrepancies ?? []) {
    if (!issue.parcelId || issue.state !== 'OPEN') continue;
    if (issue.kind === 'MISSING') openMissing.add(issue.parcelId);
    if (issue.kind === 'DAMAGED') openDamaged.add(issue.parcelId);
  }
  const warning = receipt?.warning;
  const scanWarning = warning && !writing && (
    <p id="receiving-scan-warning" role="alert" className="st-scan-warning">
      <strong>{warning.classification === 'EXTRA' ? discrepancyName.EXTRA : scanName[warning.classification]}</strong>
      {' · '}<bdi>{warning.value}</bdi>.{' '}
      {warning.kind === 'SEAL' ? 'Kiểm tra niêm phong trên chuyến và quét lại.' : 'Kiện này không được tính vào lượt nhận.'}
    </p>
  );
  return <section className="si-page sm-page st-page st-receiving" aria-labelledby="receiving-title">
    <header><h1 id="receiving-title">Tiếp nhận điểm đích</h1><p>Đối chiếu niêm phong và kiện thực tế sau khi tài xế ghi nhận đến nơi.</p></header>
    <div className="si-filters"><label>Điểm tiếp nhận<select disabled={locked || !sites.length} value={site} onChange={e => {setDrafts(new Map());setSite(e.target.value);void load(e.target.value, [undefined], 0);}}><option value="" disabled>Chọn Hub/Station</option>{sites.map(s => <option key={s.code}>{s.code}</option>)}</select></label><button disabled={locked} onClick={reload}>Tải lại danh sách</button></div>
    {error && <p role="alert">{error}</p>}{reading && <p role="status">Đang tải dữ liệu hiện hành…</p>}
    {!reading && !sites.length && !error && <p>Chưa có điểm tiếp nhận trong phạm vi được cấp.</p>}
    {uncertain && <div role="status"><p>Yêu cầu đang chờ xác định kết quả.</p><button disabled={writing} onClick={() => void send('SCAN', false, true)}>Tra cứu yêu cầu gốc</button><button disabled={writing} onClick={() => void send('SCAN', true)}>Thử lại đúng yêu cầu</button></div>}
    {page && <>
      <p>{page.total} chuyến trong phạm vi hiện hành.</p>
      <div className="si-table st-incoming" role="region" aria-label="Bảng chuyến đến điểm tiếp nhận" tabIndex={0}>
        <table className="st-comparison">
          <caption>Chuyến đến điểm tiếp nhận</caption>
          <thead><tr>
            <th>Mã chuyến và trạng thái</th>
            <th>Điểm đi</th>
            <th>Tài xế</th>
            <th>Số kiện</th>
            <th>Tiếp nhận</th>
          </tr></thead>
          <tbody>
            {page.items.map(({ trip: incoming }) => (
              <tr key={incoming.id}>
                <td data-label="Mã chuyến và trạng thái">
                  <div className="st-trip-summary">
                    <code>{incoming.code}</code>
                    <span>{stateName[incoming.state]}</span>
                  </div>
                </td>
                <td data-label="Điểm đi">{operationsClient.siteCode(incoming.route.originSiteId) ?? incoming.route.originSiteId}</td>
                <td data-label="Tài xế">{incoming.assignment.driverDisplayName}</td>
                <td data-label="Số kiện">{incoming.itemCount}</td>
                <td data-label="Tiếp nhận">
                  {['ARRIVED', 'RECEIVING', 'RECEIVED'].includes(incoming.state)
                    ? <button aria-label={'Mở ' + incoming.code} disabled={locked} onClick={() => void open(incoming.id)}>Mở chuyến</button>
                    : 'Chờ tài xế ghi nhận đến nơi'}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {!page.items.length && <p>Không có chuyến đến trong phạm vi hiện hành.</p>}
      <nav aria-label="Trang chuyến đến">
        <button disabled={locked || position === 0} onClick={() => void load(site, cursors, position - 1)}>Trang trước</button>
        <button disabled={locked || !page.nextAfter} onClick={() => {
          if (page.nextAfter) void load(site, [...cursors.slice(0, position + 1), page.nextAfter], position + 1);
        }}>Trang sau</button>
      </nav>
    </>}
    {workspace && trip && r && <section aria-labelledby="receiving-detail"><h2 id="receiving-detail">{trip.code}</h2>
      <div className="ops-task-grid"><div>
      <p>Điểm nhận hiện hành: <strong>{workspace.effectiveRoute.effectiveLeg.destinationCode}</strong>{workspace.effectiveRoute.routeKind === 'REROUTED' && <> · Điểm nhận ban đầu của chặng: {trip.route.destinationCode} · Sửa đổi tuyến {workspace.effectiveRoute.routeVersion}</>}</p><p>{stateName[trip.state]} · Phiên bản {trip.version} · Manifest {trip.manifestVersion}</p><p>Niêm phong: {trip.seal.id} · Tài xế đến nơi lúc {time(workspace.arrival.occurredAt)}</p><p>Niêm phong đã đối chiếu: {r.sealVerified ? 'Có' : 'Chưa'}</p>
      <div role="group" aria-label="Tiến độ tiếp nhận" className="st-receiving-progress">
        <strong>Đã nhận {workspace.receivingReceipts.reduce((count, record) => count + record.items.length, 0)}/{trip.items.length} kiện</strong>
        <span>Hiện giữ tại điểm {workspace.destinationHeldParcelIds.length}</span>
        <span>Đã quét hợp lệ và chờ nhận {r.validScannedParcelIds.length}</span>
        <span data-exception={r.missingParcelIds.length > 0}>Thiếu {r.missingParcelIds.length}</span>
        <span data-exception={r.damagedParcelIds.length > 0}>Hư hỏng {r.damagedParcelIds.length}</span>
      </div>
      <div className="si-table st-parcels" role="region" aria-label="Bảng kiện dự kiến và trạng thái hiện hành" tabIndex={0}>
        <table data-records="">
          <caption>Kiện dự kiến và trạng thái hiện hành</caption>
          <thead><tr><th scope="col">Mã kiện</th><th scope="col">Trạng thái</th><th scope="col">Sai lệch</th></tr></thead>
          <tbody>{trip.items.map(({ parcelId, barcode }) => {
            const scanned = r.validScannedParcelIds.includes(parcelId);
            const status = workspace.destinationHeldParcelIds.includes(parcelId) ? 'Hiện giữ tại điểm đích'
              : r.damagedParcelIds.includes(parcelId) ? 'Hư hỏng · chưa nhận'
              : scanned ? 'Đã quét · chưa nhận'
              : r.remainingParcelIds.includes(parcelId) ? 'Chưa nhận'
              : 'Có biên nhận cũ · cần đối chiếu tồn kho hiện hành';
            return <tr key={parcelId}>
              <td data-label="Mã kiện">{barcode}</td>
              <td data-label="Trạng thái">{status}</td>
              <td data-label="Sai lệch">
                {openMissing.has(parcelId) && <span className="st-open-case">Hồ sơ thiếu đang mở</span>}
                {openDamaged.has(parcelId) && <span className="st-open-case">Hồ sơ hư hỏng đang mở</span>}
                {scanned && operationsClient.canAct(site, 'RECEIVING_CONFIRM') && <label><input type="checkbox" disabled={locked} checked={damaged.includes(parcelId)}
                  onChange={e => updateDamage(trip.id, {
                    binding: receivingBinding(workspace),
                    parcelIds: e.target.checked ? [...damaged, parcelId] : damaged.filter(id => id !== parcelId)
                  })} />Hư hỏng {barcode}</label>}
                {!scanned && !openMissing.has(parcelId) && !openDamaged.has(parcelId) && '—'}
              </td>
            </tr>;
          })}</tbody>
        </table>
      </div>
      </div><aside className="ops-task-panel"><h3>Đối chiếu chuyến</h3>
      {trip.state !== 'RECEIVED' && operationsClient.canAct(site, 'RECEIVING_CONFIRM') && <><LinehaulScanForm field={scanField} kind={kind} onKind={setKind} value={value} onValue={setValue}
        locked={locked} valid={validScan} onScan={() => void send('SCAN')} maxLength={160} warning={scanWarning} />{damaged.length > 0 && <p role="status">Đã chọn {damaged.length} kiện hư hỏng. Bấm Ghi nhận đối chiếu và sai lệch để lưu.</p>}<p>Ghi nhận hư hỏng tạo hồ sơ sai lệch còn mở và chặn tiếp nhận kiện đó. Các sai lệch cũ được giữ lại.</p><button disabled={locked || !!value} onClick={() => void send('RECONCILE')}>Ghi nhận đối chiếu và sai lệch</button><p>Chỉ các kiện đã quét hợp lệ được tiếp nhận. Kiện thiếu hoặc hư hỏng chưa được xác nhận tiếp nhận.</p><button className="cp-primary" disabled={locked || !!value || !workspace.canConfirm || damaged.length > 0} onClick={() => void send('CONFIRM')}>Xác nhận nhận {r.validScannedParcelIds.length} kiện hợp lệ</button></>}
      <details><summary><span>Lịch sử quét và hồ sơ sai lệch</span>{r.discrepancies.length > 0 && <> · {r.discrepancies.length} hồ sơ còn mở</>}</summary><ul>{workspace.scans.map(s => <li key={s.id}>{s.kind === 'SEAL' ? 'Niêm phong' : 'Kiện'} {s.value} · {scanName[s.classification]} · {time(s.observedAt)}</li>)}</ul>{!r.discrepancies.length && <p>Chưa có hồ sơ sai lệch.</p>}<ul>{r.discrepancies.map(d => <li key={d.id}>{discrepancyName[d.kind]}{d.parcelId && <> · {trip.items.find(i => i.parcelId === d.parcelId)?.barcode}</>}{d.extraLocator && <> · <bdi>{d.extraLocator}</bdi></>} · Còn mở · {time(d.recordedAt)}</li>)}</ul></details>
      <details><summary>Biên nhận tiếp nhận đã lưu</summary>{workspace.receivingReceipts.map(h => <p key={h.id}>{h.id} · {h.items.length} kiện · {time(h.confirmedAt)} · Phiên bản chuyến {h.tripVersion}</p>)}</details>
      </aside></div>
    </section>}
    {receipt && <section aria-labelledby="receiving-receipt"><h2 id="receiving-receipt">Biên nhận yêu cầu</h2>{(!trip || trip.state === 'RECEIVED') && scanWarning}<p role={warning ? undefined : 'status'}>{warning ? 'Có sai lệch khi' : 'Đã ghi nhận'} {receipt.receipt.operation === 'RECEIVING_CONFIRM' ? 'tiếp nhận' : receipt.receipt.operation === 'RECEIVING_SCAN' ? 'quét đối chiếu' : 'đối chiếu sai lệch'} · Mã yêu cầu {receipt.receipt.operationId}{receipt.receipt.replayed ? ' · Biên nhận yêu cầu trước' : ''}.</p><p>Phiên bản được lưu {receipt.receipt.committedVersion}. Biên nhận giữ kết quả tại thời điểm ghi nhận; Kiện đang giữ được tải riêng theo dữ liệu hiện hành.</p>{receipt.workspace.receivingReceipts.filter(r => receipt.receipt.operation === 'RECEIVING_CONFIRM' && r.tripVersion === receipt.receipt.committedVersion).map(r => <p key={r.id}>Đã tiếp nhận {r.items.length} kiện trong yêu cầu này · {r.id} · {time(r.confirmedAt)}</p>)}</section>}
  </section>;
}

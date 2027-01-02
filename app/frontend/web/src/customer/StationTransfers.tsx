import { refreshLinehaul } from './linehaul-refresh';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { linkedRecord } from './operations-access';
import { lifecycleStateLabel, manifestCode, tripUuid } from './linehaul-planning';
import { useLinehaulSites } from './useLinehaulSites';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import type { Trip, TripCommand, TripDrivers, TripEligiblePage, TripFilters, TripOperation, LifecycleTripPage, TripResult } from './linehaul-planning';
import './station-inventory.css';
import './station-manifest.css';
import './station-transfers.css';

type Pending = { site: string; key: string; operation: TripOperation; command: TripCommand };
const time = (value: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(value));
function message(e: unknown) {
  if (e instanceof CustomerApiError) {
    if (e.status === 401) return 'Phiên Operations hết hiệu lực. Đăng nhập lại để tiếp tục.';
    if (e.status === 403) return 'Quyền tại Station/Hub này không còn hiệu lực. Dữ liệu đã được xóa khỏi màn hình.';
    if (e.status === 404) return 'Không tìm thấy nguồn hoặc tài xế đủ quyền trong phạm vi hiện hành.';
    if (e.status === 412) return 'Trip đã thay đổi. Tải lại phiên bản hiện hành trước khi phân công.';
    if (e.status === 409) return 'Manifest, tuyến hoặc phân công đã thay đổi. Tải lại và đối chiếu nguồn hiện hành.';
    if (e.status === 400) return 'Kiểm tra Manifest và tài xế trước khi gửi yêu cầu.';
    if (e.status === 429) return 'Có nhiều yêu cầu. Chờ rồi thử lại.';
  }return 'Nguồn Trip hiện chưa khả dụng. Tải lại để kiểm tra.';
}
async function readTripDriverOptions(code: string, trip: Trip, canPrepare: boolean, stillCurrent: () => boolean) {
  if (!canPrepare || !stillCurrent()) return { trip, options: undefined };
  try {
    const options = await operationsClient.transferDrivers(code, trip.manifestId);
    return { trip, options };
  } catch (failure) {
    if (!stillCurrent() || failure instanceof CustomerApiError && failure.status === 401) throw failure;
    // Driver discovery is optional for viewing the trip. Recheck the separate
    // trip read before showing any cargo or retaining a committed receipt.
    return { trip: await operationsClient.readTransfer(code, trip.id), options: undefined };
  }
}

export default function StationTransfers() {
  const { state: hint } = useLocation();
  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    operationsClient.listTransferSites,
    code => {
      const trip = linkedRecord(hint, operationsClient.currentSites().find(s => s.code === code)?.id);
      if (code && trip) void open(trip, code);
      else if (code) void load(code, {}, [undefined], 0);
      else setReading(false);
    },
    failure => { report(failure); setReading(false); },
  );
  const [page, setPage] = useState<LifecycleTripPage>(), [eligible, setEligible] = useState<TripEligiblePage>(), [drivers, setDrivers] = useState<TripDrivers>(), [detail, setDetail] = useState<Trip>();
  const [creating, setCreating] = useState(false), [manifest, setManifest] = useState(''), [driver, setDriver] = useState('');
  const [codeFilter, setCodeFilter] = useState(''), [driverFilter, setDriverFilter] = useState(''), [filters, setFilters] = useState<TripFilters>({});
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [position, setPosition] = useState(0);
  const [reading, setReading] = useState(true), [writing, setWriting] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState(''), [receipt, setReceipt] = useState<{
    operation: TripResult['receipt']['operation']; committedVersion: number; fromHistory: boolean;
  }>();
  const driverFilterRef = useRef<HTMLInputElement>(null);
  const lookupButton = useRef<HTMLButtonElement>(null);
  const receiptStatus = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    // The submitted form (or its recovery actions) has left the page.
    // Keep focus if the operator already moved to a different control.
    if (writing || reading || document.activeElement !== document.body) return;
    if (uncertain) lookupButton.current?.focus();
    else if (receipt) receiptStatus.current?.focus();
  }, [reading, writing, uncertain, receipt]);
  const [invalidDriver, setInvalidDriver] = useState(false);
  const lifetime = useRef({ active: true }), generation = useRef(0), running = useRef(false), pending = useRef<Pending | undefined>(undefined);
  const clear = useCallback(() => {clearSites();++generation.current;pending.current = undefined;running.current = false;setPage(undefined);setEligible(undefined);setDrivers(undefined);setDetail(undefined);setCreating(false);setManifest('');setDriver('');setReceipt(undefined);setCodeFilter('');setDriverFilter('');setInvalidDriver(false);setFilters({});setCursors([undefined]);setPosition(0);setUncertain(false);setReading(false);setWriting(false);}, [clearSites]);
  const report = useCallback((e: unknown) => {if (e instanceof CustomerApiError && [401, 403].includes(e.status)) clear();setError(message(e));}, [clear]);
  const load = useCallback(async (code: string, applied: TripFilters, pages: (string | undefined)[], index: number) => {
    const turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');setPage(undefined);setEligible(undefined);setDrivers(undefined);setDetail(undefined);setCreating(false);setReceipt(undefined);
    setInvalidDriver(false);
    // Reload must repeat this site's query even if its first request fails.
    setCursors(pages);
    setPosition(index);
    setFilters(applied);
    setCodeFilter(applied.code ?? '');
    setDriverFilter(applied.driverId ?? '');
    try {
      const result = await operationsClient.listTransfers(code, applied, pages[index]);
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
      void load(site, filters, cursors, position);
      return;
    }
    setReading(true);
    setError('');
    retrySites();
  }
  const locked = reading || writing || uncertain;
  async function prepare() {
    const turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');setDetail(undefined);setDrivers(undefined);setEligible(undefined);setReceipt(undefined);setManifest('');setDriver('');setCreating(true);
    try {const result = await operationsClient.transferEligible(site);if (owner.active && turn === generation.current) setEligible(result);}catch (e) {if (owner.active && turn === generation.current) report(e);}finally {if (owner.active && turn === generation.current) setReading(false);}
  }
  async function driverOptions(id: string, after?: string) {
    const turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');if (!after) {setDriver('');setDrivers(undefined);}
    try {const result = await operationsClient.transferDrivers(site, id, after);if (owner.active && turn === generation.current) setDrivers(previous => after && previous ? { ...result, items: [...previous.items, ...result.items] } : result);}
    catch (e) {if (owner.active && turn === generation.current) report(e);}finally {if (owner.active && turn === generation.current) setReading(false);}
  }
  async function moreManifests() {
    if (!eligible?.nextAfter) return;const after = eligible.nextAfter, turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');
    try {const result = await operationsClient.transferEligible(site, after);if (owner.active && turn === generation.current) setEligible(previous => ({ ...result, items: [...(previous?.items ?? []), ...result.items] }));}
    catch (e) {if (owner.active && turn === generation.current) report(e);}finally {if (owner.active && turn === generation.current) setReading(false);}
  }
  async function open(id: string, code = site) {
    const turn = ++generation.current, owner = lifetime.current;setReading(true);setError('');setDetail(undefined);setDrivers(undefined);setEligible(undefined);setReceipt(undefined);setCreating(false);setDriver('');
    try {
      const result = await operationsClient.readTransfer(code, id);
      const current = await readTripDriverOptions(code, result, page?.canPrepare === true, () => owner.active && turn === generation.current);
      if (owner.active && turn === generation.current) {setDetail(current.trip);setDrivers(current.options);}
    }
    catch (e) {if (owner.active && turn === generation.current) report(e);}finally {if (owner.active && turn === generation.current) setReading(false);}
  }
  function discardPlanningView() {
    setCreating(false);
    setPage(undefined);
    setReceipt(undefined);
    setEligible(undefined);
    setDrivers(undefined);
    setDriver('');
    setManifest('');
    setDetail(undefined);
  }
  async function finish(result: TripResult, original: Pending, turn: number, owner: { active: boolean }, source: 'POST' | 'LOOKUP') {
    const current = () => owner.active && turn === generation.current;
    if (!current()) return;
    // The receipt is final. A failed refresh must not reopen the write or retain the previous assignment.
    pending.current = undefined;
    setUncertain(false);
    discardPlanningView();
    setCodeFilter(filters.code ?? '');
    setInvalidDriver(false);
    setDriverFilter(filters.driverId ?? '');
    setCursors([undefined]);
    setPosition(0);
    try {
      const [trip, list] = await refreshLinehaul(
        operationsClient.readTransfer(original.site, result.trip.id),
        operationsClient.listTransfers(original.site, filters),
      );
      if (!current()) return;
      if (trip.status === 'rejected') throw trip.reason;
      if (list.status === 'rejected') throw list.reason;
      const verified = await readTripDriverOptions(original.site, trip.value, list.value.canPrepare, current);
      if (!current()) return;
      // GET returns the original POST receipt verbatim. Only a repeated write sets replayed.
      const { operation, committedVersion, replayed } = result.receipt;
      setReceipt({ operation, committedVersion, fromHistory: source === 'LOOKUP' || replayed });
      setDetail(verified.trip);
      setPage(list.value);
      setDrivers(verified.options);
    } catch (failure) {
      if (!current()) return;
      if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) {
        report(failure);
        return;
      }
      const saved = original.operation === 'CREATE' ? 'Đã lưu chuyến' : 'Đã lưu phân công';
      setError(saved + ' nhưng chưa tải được dữ liệu mới. Chọn “Tải lại” để kiểm tra.');
    }
  }
  async function submit(retry = false) {
    if (running.current) return;
    if (!retry) {
      const source = eligible?.items.find(i => i.id === manifest);if (!driver || !drivers?.items.some(i => i.accountId === driver) || creating && !source || !creating && !detail || detail?.assignment.driverId === driver) return;
      pending.current = { site, key: crypto.randomUUID(), operation: creating ? 'CREATE' : 'REASSIGN', command: creating && source ? { tripId: null, expectedVersion: 0, manifestId: source.id, manifestVersion: source.version, sealId: source.seal.id, driverId: driver } : { tripId: detail!.id, expectedVersion: detail!.version, manifestId: null, manifestVersion: 0, sealId: null, driverId: driver } };
    }
    const original = pending.current;
    if (!original) return;
    const turn = ++generation.current, owner = lifetime.current;
    running.current = true;
    setWriting(true);
    setReceipt(undefined);
    setError('');
    try {
      const result = await operationsClient.writeTransfer(original.site, original.operation, original.command, original.key);
      await finish(result, original, turn, owner, 'POST');
    } catch (e) {
      if (!owner.active || turn !== generation.current) return;
      const unknown = !(e instanceof CustomerApiError) || e.code === 'OUTCOME_UNKNOWN' ||
        e.code === 'RESPONSE_INVALID' || e.status === 0 || e.status >= 500;
      if (pending.current && unknown) {
        // The server may already have assigned another driver. Keep only the
        // original request for recovery until a fresh read verifies the trip.
        discardPlanningView();
        setUncertain(true);
        setError('Chưa xác định kết quả. Giữ nguyên yêu cầu để tra cứu hoặc thử lại cùng mã.');
      } else {
        if (e instanceof CustomerApiError && [404, 409, 412].includes(e.status)) discardPlanningView();
        pending.current = undefined;
        setUncertain(false);
        report(e);
      }
    } finally {
      if (owner.active && turn === generation.current) setWriting(false);
      running.current = false;
    }
  }
  async function recover() {
    const original = pending.current;if (!original || running.current) return;const turn = ++generation.current, owner = lifetime.current;running.current = true;setWriting(true);setError('');
    try {await finish(await operationsClient.transferCommand(original.site, original.key, original.operation, original.command), original, turn, owner, 'LOOKUP');}
    catch (e) {if (owner.active && turn === generation.current) {if (e instanceof CustomerApiError && e.status === 404) setError('Chưa thấy biên nhận. Thử lại đúng yêu cầu để xác định kết quả.');else report(e);}}
    finally {if (owner.active && turn === generation.current) setWriting(false);running.current = false;}
  }
  const source = eligible?.items.find(i => i.id === manifest), activeRoute = detail?.route ?? source?.route;
  return <section className="si-page sm-page st-page" aria-labelledby="transfers-title">
    <header><h1 id="transfers-title">Chuyến trung chuyển</h1><p>Lập chuyến từ Manifest đã niêm phong và phân công tài xế đủ quyền tại hai đầu tuyến.</p></header>
    <div className="si-filters"><label>Station<select value={site} disabled={locked || !sites.length} onChange={e => {setSite(e.target.value);void load(e.target.value, {}, [undefined], 0);}}><option value="" disabled>Chọn Station</option>{sites.map(s => <option key={s.code} value={s.code}>{s.code}</option>)}</select></label><button disabled={locked} onClick={reload}>Tải lại</button>{page?.canPrepare && <button className="cp-primary" disabled={locked} onClick={() => void prepare()}>Lập chuyến</button>}</div>
    {error && <p role="alert">{error}</p>}{reading && <p role="status">Đang tải dữ liệu hiện hành…</p>}{!reading && !sites.length && !error && <p>Chưa có Station trong phạm vi được cấp.</p>}
    {uncertain && <div role="status"><p>Yêu cầu đang chờ xác định kết quả.</p><button ref={lookupButton} disabled={writing} onClick={() => void recover()}>Tra cứu yêu cầu gốc</button><button disabled={writing} onClick={() => void submit(true)}>Thử lại đúng yêu cầu</button></div>}
    {receipt && <p ref={receiptStatus} tabIndex={-1} role="status">Đã lưu {receipt.operation === 'TRIP_CREATE' ? 'chuyến' : 'phân công'}, phiên bản {receipt.committedVersion}{receipt.fromHistory ? ' · Biên nhận yêu cầu trước' : ''}.</p>}
    {page && <><form className="si-filters" role="search" aria-label="Lọc chuyến" onSubmit={e => {
      e.preventDefault();
      if (locked) return;
      const selected = driverFilter.trim(), code = codeFilter.trim();
      if (selected && !tripUuid(selected)) {
        setInvalidDriver(true);
        driverFilterRef.current?.focus();
        return;
      }
      void load(site, { ...(code ? { code } : {}), ...(selected ? { driverId: selected } : {}) }, [undefined], 0);
    }}>
      <label>Mã chuyến<input value={codeFilter} disabled={locked} maxLength={80} onChange={e => setCodeFilter(e.target.value)} /></label>
      <label>ID tài xế<input ref={driverFilterRef} value={driverFilter} disabled={locked}
        aria-invalid={invalidDriver} aria-describedby={invalidDriver ? 'trip-driver-error' : undefined}
        onChange={e => { setInvalidDriver(false); setDriverFilter(e.target.value); }} /></label>
      <button type="submit" disabled={locked}>Lọc</button>
    </form>
    {invalidDriver && <p role="alert" id="trip-driver-error">ID tài xế chưa đúng định dạng. Nhập mã UUID đầy đủ hoặc để trống để tìm tất cả tài xế.</p>}
      <p>{page.total} chuyến trong phạm vi hiện hành.</p><div className="si-table" role="region" aria-label="So sánh các chuyến" tabIndex={0}><table className="si-status-table st-comparison">
        <caption>Danh sách chuyến</caption>
        <thead><tr>
          <th scope="col">Mã chuyến</th><th scope="col">Trạng thái</th><th scope="col">Điểm đến</th>
          <th scope="col">Manifest</th><th scope="col">Tài xế</th><th scope="col">Số kiện</th><th scope="col">Chi tiết</th>
        </tr></thead>
        <tbody>{page.items.map(t => <tr key={t.id}>
          <td data-label="Mã chuyến"><code>{t.code}</code></td><td data-label="Trạng thái"><span className="ops-state">{lifecycleStateLabel(t.state)}</span></td><td data-label="Điểm đến">{t.route.destinationCode}</td>
          <td data-label="Manifest"><code>{manifestCode(t.manifestId)}</code></td>
          <td data-label="Tài xế">{t.assignment.driverDisplayName}</td><td data-label="Số kiện">{t.itemCount}</td>
          <td data-label="Chi tiết">{t.state === 'ASSIGNED'
            ? <button disabled={locked} onClick={() => void open(t.id)}>Mở {t.code}</button>
            : <Link to="/ops/handovers">Xem bàn giao {t.code}</Link>}</td>
        </tr>)}</tbody>
      </table></div>{!page.items.length && <p>Không có chuyến phù hợp.</p>}
      <nav aria-label="Trang chuyến"><button disabled={locked || position === 0} onClick={() => void load(site, filters, cursors, position - 1)}>Trang trước</button><button disabled={locked || !page.nextAfter} onClick={() => {if (page.nextAfter) void load(site, filters, [...cursors.slice(0, position + 1), page.nextAfter], position + 1);}}>Trang sau</button></nav></>}
    {(creating || detail) && <section aria-labelledby="transfer-detail"><h2 id="transfer-detail">{creating ? 'Lập chuyến mới' : detail?.code}</h2>
      <div className="ops-task-grid"><div>
      {creating && <><label>Manifest đã niêm phong<select disabled={locked} value={manifest} onChange={e => {setManifest(e.target.value);void driverOptions(e.target.value);}}><option value="">Chọn Manifest</option>{eligible?.items.map(m => <option key={m.id} value={m.id}>{m.code} · {m.route.destinationCode} · {m.itemCount} kiện</option>)}</select></label>{eligible?.nextAfter && <button disabled={locked} onClick={() => void moreManifests()}>Tải thêm Manifest</button>}{eligible && !eligible.items.length && <p>Không có Manifest đã niêm phong còn đủ điều kiện và chưa được phân bổ.</p>}</>}
      {activeRoute && <p>{site} → {activeRoute.destinationCode} · {activeRoute.serviceCode}</p>}
      {detail && <><p>Đã phân công · Phiên bản {detail.version} · Tài xế {detail.assignment.driverDisplayName}</p><p>Manifest <code>{manifestCode(detail.manifestId)}</code> · Phiên bản {detail.manifestVersion}</p><p>Mã niêm phong: <code>{detail.seal.id}</code> · {time(detail.seal.sealedAt)}</p><p>Cập nhật: {time(detail.updatedAt)}</p><div className="si-table"><table data-records=""><caption>{detail.items.length} kiện dự kiến</caption><thead><tr><th>Mã kiện</th><th>ID vận đơn</th></tr></thead><tbody>{detail.items.map(i => <tr key={i.parcelId}><td data-label="Mã kiện">{i.barcode}</td><td data-label="ID vận đơn">{i.shipmentId}</td></tr>)}</tbody></table></div></>}
      </div><aside className="ops-task-panel"><h3>Phân công tài xế</h3>
      {detail && page?.canPrepare && !drivers && <p role="status">Chưa thể tải danh sách tài xế để đổi phân công.</p>}
      {page?.canPrepare && (source || detail) && <form onSubmit={e => {e.preventDefault();void submit();}}><label>{creating ? 'Tài xế' : 'Đổi tài xế'}<select required disabled={locked} value={driver} onChange={e => setDriver(e.target.value)}><option value="">Chọn tài xế đủ quyền</option>{drivers?.items.filter(d => d.accountId !== detail?.assignment.driverId).map(d => <option key={d.accountId} value={d.accountId}>{d.displayName} · {d.accountId}</option>)}</select></label>{drivers?.nextAfter && <button type="button" disabled={locked} onClick={() => void driverOptions(detail?.manifestId ?? manifest, drivers.nextAfter ?? undefined)}>Tải thêm tài xế</button>}{drivers && !drivers.items.some(d => d.accountId !== detail?.assignment.driverId) && <p>Chưa có tài xế khác đủ quyền tại cả hai đầu tuyến.</p>}<button className="cp-primary" disabled={locked || !driver}>{writing ? 'Đang lưu…' : creating ? 'Tạo và phân công chuyến' : 'Lưu phân công mới'}</button></form>}
      <p>Lập chuyến không thay đổi người đang giữ kiện. Bàn giao thực tế cần xác nhận qua quy trình bàn giao.</p>
      </aside></div>
    </section>}
  </section>;
}

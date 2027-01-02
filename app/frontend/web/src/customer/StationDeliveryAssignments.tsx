import { initialSite, linkedRecord } from './operations-access';
import { useLocation } from 'react-router-dom';
import { readTogether } from './linehaul-refresh';
import { useCallback, useEffect, useEffectEvent, useRef, useState, useSyncExternalStore } from 'react';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import { assignmentWorkload, deliveryOptions } from './delivery-assignments';
import type { AssignmentCandidates, AssignmentCommand, AssignmentItem, AssignmentLoad, AssignmentPage, AssignmentResult } from './delivery-assignments';
import { eligibilityParcelId, type EligibilityItem, type EligibilityPage } from './destination-delivery-eligibility';
import './station-inventory.css';
import './station-manifest.css';
import './station-delivery-assignments.css';
import StationDeliveryReleasePanel from './StationDeliveryReleasePanel';
import StationReattemptPanel from './StationReattemptPanel';

type Pending = { principal: string; site: string; siteId: string; key: string; command: AssignmentCommand };
function operator(session: ReturnType<typeof operationsClient.getSnapshot>) {
  const subject = session.status === 'authenticated' ? session.subject : undefined;
  return subject ? JSON.stringify([subject.environment, subject.purpose, subject.accountId]) : '';
}
// One unresolved write per dispatcher tab. Never persist credentials, scans or labels.
// Keep the original version and key across navigation, including an in-flight response.
let unresolved: Pending | undefined;
function remember(request: Pending) { unresolved = request; }
function forget(request: Pending) { if (unresolved === request) unresolved = undefined; }
operationsClient.subscribe(() => {
  if (unresolved && unresolved.principal !== operator(operationsClient.getSnapshot())) forget(unresolved);
});
function unknownOutcome(failure: unknown) {
  if (!(failure instanceof CustomerApiError)) return true;
  if (failure.status === 401 || failure.status === 403) return false;
  return failure.status === 0 || failure.status >= 500 || ['OUTCOME_UNKNOWN', 'RESPONSE_INVALID'].includes(failure.code);
}
function retryMessage({ command, site }: Pending) {
  const action = { CREATE: 'Xác nhận phân công', REASSIGN: 'Lưu Courier mới', REVOKE: 'Thu hồi toàn bộ phân công' };
  const count = command.operation === 'CREATE' ? command.items.length : command.previous.items.length;
  return action[command.operation] + ' · ' + count + ' kiện tại ' + site +
    '. Chưa xác định kết quả. Thử lại đúng yêu cầu để lấy biên nhận gốc.';
}
function message(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 401) return 'Phiên Operations hết hiệu lực. Vui lòng đăng nhập lại.';
    if (error.status === 403) return 'Bạn chưa có đủ quyền phân công tại điểm này. Dữ liệu đã được xóa khỏi màn hình.';
    if (error.status === 404) return 'Không còn tìm thấy phân công hoặc Courier trong phạm vi hiện hành.';
    if (error.status === 409 || error.status === 412) return 'Kiện, quyền hoặc phân công đã thay đổi. Tải lại nguồn hiện hành trước khi tiếp tục.';
    if (error.status === 400) return 'Kiểm tra Courier và toàn bộ kiện được chọn trước khi xác nhận.';
  }
  return 'Chưa thể đọc nguồn phân công hiện hành. Vui lòng thử lại.';
}

export default function StationDeliveryAssignments() {
  const { state: hint } = useLocation();
  const session = useSyncExternalStore(operationsClient.subscribe, operationsClient.getSnapshot);
  const principal = operator(session);
  const revokeDialog = useRef<HTMLDialogElement>(null);
  const renderedPrincipal = useRef(principal);
  const [sites, setSites] = useState<{ code: string }[]>([]), [site, setSite] = useState('');
  const [page, setPage] = useState<AssignmentPage & { counts: Map<string, number> }>(), [load, setLoad] = useState<AssignmentLoad>();
  const [eligible, setEligible] = useState<EligibilityPage>(), [candidates, setCandidates] = useState<AssignmentCandidates>();
  const [selection, setSelection] = useState<EligibilityItem[]>([]), [courier, setCourier] = useState('');
  const [creating, setCreating] = useState(false), [confirmed, setConfirmed] = useState(false);
  const [reading, setReading] = useState(true), [writing, setWriting] = useState(false), [retryable, setRetryable] = useState<Pending>();
  const [needsRead, setNeedsRead] = useState(false);
  const uncertain = !!retryable;
  const [error, setError] = useState(''), [receipt, setReceipt] = useState<AssignmentResult['receipt']>();
  const [directoryAttempt, setDirectoryAttempt] = useState(0);
  const [showRelease, setShowRelease] = useState(false), [releaseBusy, setReleaseBusy] = useState(false);
  const lifetime = useRef({ active: true }), generation = useRef(0), running = useRef(false);
  const clear = useCallback(() => {
    generation.current++; setPage(undefined); setLoad(undefined); setEligible(undefined); setCandidates(undefined);
    setSelection([]); setCourier(''); setCreating(false); setConfirmed(false); setReceipt(undefined);setShowRelease(false);setReleaseBusy(false);
  }, []);
  const report = useCallback((failure: unknown) => {
    if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) {
      if (unresolved?.principal === principal) forget(unresolved);
      setSites([]);
      setSite('');
      setRetryable(undefined);
      setNeedsRead(false);
    }
    clear();
    setError(message(failure));
  }, [clear, principal]);
  const list = useCallback(async (code: string, previous?: typeof page) => {
    const turn = ++generation.current, owner = lifetime.current; setShowRelease(false);setReleaseBusy(false);setReading(true); setError(''); setPage(undefined); setLoad(undefined); setEligible(undefined); setCandidates(undefined); setSelection([]); setCourier(''); setCreating(false); setConfirmed(false);
    try {
      const result = await operationsClient.listDeliveryAssignments(code, previous?.nextAfter ?? undefined);
      if (!owner.active || turn !== generation.current) return;
      setPage({ ...result, counts: assignmentWorkload(result, previous?.counts) });
      setNeedsRead(false);
      if (unresolved?.principal === principal && unresolved.site === code) {
        setRetryable(unresolved);
        setError(retryMessage(unresolved));
      }
    } catch (failure) {
      if (owner.active && turn === generation.current) {
        setNeedsRead(unresolved?.principal === principal && unresolved.site === code);
        report(failure);
      }
    } finally { if (owner.active) setReading(false); }
  }, [principal, report]);
  const openLinked = useEffectEvent((id: string, code: string) => void open(id, code));
  useEffect(() => {
    const owner = { active: true }; lifetime.current = owner;
    clear();setSites([]);setSite('');setReading(true);renderedPrincipal.current = principal;
    setRetryable(undefined);setNeedsRead(false);setWriting(false);setError('');
    if (!principal) {setReading(false);return () => {owner.active = false;};}
    void operationsClient.listAssignmentSites().then(result => {
      if (!owner.active) return;
      setSites(result);
      const prior = unresolved?.principal === principal ? unresolved : undefined;
      const originalSite = prior && result.find(row => row.code === prior.site && row.id === prior.siteId);
      if (prior && !originalSite) forget(prior);
      // Directory access does not imply Assignment READ at every site.
      // With several sites, let the dispatcher choose before any scoped read.
      const code = originalSite?.code ?? (result.length === 1 || result[0]?.permissions ? initialSite(result) : '');
      setSite(code);
      const target = !prior && linkedRecord(hint, result.find(row => row.code === code)?.id);
      if (target) openLinked(target, code);
      else if (code) void list(code);
      else setReading(false);
    }).catch(failure => { if (owner.active) { report(failure); setReading(false); } });
    return () => { owner.active = false; };
  }, [principal, clear, list, report, directoryAttempt, hint]);
  const releaseDenied = useCallback((failure: CustomerApiError) => {
    if (failure.status === 401 || !load) {report(failure);return;}
    // A missing Release action is not automatically a loss of Assignment READ.
    // Recheck that independent native read before retaining its visible labels.
    const turn = generation.current, owner = lifetime.current;
    void operationsClient.readDeliveryAssignment(site, load.assignment.id).then(current => {
      if (!owner.active || turn !== generation.current) return;
      if (current.assignment.version !== load.assignment.version || current.assignment.courierId !== load.assignment.courierId)
        report(new CustomerApiError('PRECONDITION_STALE', 412));
    }).catch(error => {if (owner.active && turn === generation.current) report(error);});
  }, [site, load, report]);
  const locked = reading || writing || uncertain || releaseBusy;
  const writable = operationsClient.canAct(site, 'DELIVERY_ASSIGNMENT_WRITE');
  const mayCreate = writable && operationsClient.canAct(site, 'DELIVERY_ELIGIBILITY_READ', 'STATION_INVENTORY_READ', 'RECEIVING_READ');
  async function prepare(barcode?: string) {
    const turn = ++generation.current, owner = lifetime.current; setShowRelease(false);setReleaseBusy(false);setReading(true); setError(''); setLoad(undefined); setEligible(undefined); setCandidates(undefined); setCourier(''); setConfirmed(false); setReceipt(undefined); setCreating(true);
    try {
      const parcel = barcode ? eligibilityParcelId(barcode) : undefined;
      // As with paging, retain other checked rows only within the same station.
      setSelection(previous => parcel ? previous.filter(item => item.parcelId !== parcel) : []);
      const [pool, options] = await readTogether([operationsClient.listEligibility(site, parcel), operationsClient.deliveryAssignmentCandidates(site)]);
      if (owner.active && turn === generation.current) { setEligible(pool); setCandidates(options); }
    } catch (failure) { if (owner.active && turn === generation.current) report(failure); }
    finally { if (owner.active) setReading(false); }
  }
  async function open(id: string, code = site) {
    const turn = ++generation.current, owner = lifetime.current; setShowRelease(false);setReleaseBusy(false);setReading(true); setError(''); setLoad(undefined); setEligible(undefined); setCandidates(undefined); setCreating(false); setSelection([]); setCourier(''); setConfirmed(false); setReceipt(undefined);
    try {
      const result = await operationsClient.readDeliveryAssignment(code, id);
      const options = operationsClient.canAct(code, 'DELIVERY_ASSIGNMENT_WRITE') && result.assignment.state === 'ASSIGNED'
        ? await operationsClient.deliveryAssignmentCandidates(code) : undefined;
      if (owner.active && turn === generation.current) { setLoad(result); setCandidates(options); }
    } catch (failure) { if (owner.active && turn === generation.current) report(failure); }
    finally { if (owner.active) setReading(false); }
  }
  async function more(kind: 'POOL' | 'COURIER' | 'DIRECTORY') {
    const after = kind === 'POOL' ? eligible?.nextAfter : candidates?.nextAfter;
    if (!after && kind !== 'DIRECTORY') return;
    const turn = ++generation.current, owner = lifetime.current; setReading(true); setError('');
    try {
      if (kind === 'POOL') {
        const result = await operationsClient.listEligibility(site, undefined, after ?? undefined);
        if (owner.active && turn === generation.current) setEligible(result);
      } else {
        const result = await operationsClient.deliveryAssignmentCandidates(site, after ?? undefined);
        if (owner.active && turn === generation.current) setCandidates(previous => {
          const items = [...(previous?.items ?? []), ...result.items];
          return { items: Array.from(new Map(items.map(item => [item.id, item])).values()), nextAfter: result.nextAfter };
        });
      }
    } catch (failure) { if (owner.active && turn === generation.current) report(failure); }
    finally { if (owner.active) setReading(false); }
  }
  async function submit(operation: AssignmentCommand['operation'], retry = false) {
    if (running.current || !principal || reading || needsRead) return;
    let original = retryable;
    if (!retry) {
      if (unresolved) return;
      if (!confirmed || operation !== 'REVOKE' && !candidates?.items.some(item => item.id === courier)) return;
      let command: AssignmentCommand;
      if (operation === 'CREATE') {
        if (!selection.length || selection.some(item => item.status !== 'ELIGIBLE')) return;
        const items: AssignmentItem[] = selection.map(item => ({ binding: { parcelId: item.parcelId, shipmentId: item.shipmentId }, custodyVersion: item.custodyVersion }));
        command = { operation, courierId: courier, items };
      } else {
        if (!load || load.assignment.state !== 'ASSIGNED') return;
        command = operation === 'REVOKE' ? { operation, previous: load.assignment }
          : { operation, previous: load.assignment, courierId: courier };
      }
      const siteId = command.operation === 'CREATE' ? eligible?.site.id : command.previous.siteId;
      if (!siteId) return;
      original = { principal, site, siteId, key: crypto.randomUUID(), command };
      remember(original);
    }
    if (!original || original !== unresolved || original.principal !== principal || original.site !== site) return;
    const turn = ++generation.current, owner = lifetime.current; running.current = true; setWriting(true); setError('');
    let saved = false;
    try {
      const result = await operationsClient.writeDeliveryAssignment(original.site, original.siteId, original.command, original.key);
      saved = true;
      forget(original);
      if (!owner.active || turn !== generation.current) return;
      setRetryable(undefined); setReceipt(result.receipt); setPage(undefined); setLoad(undefined); setCandidates(undefined); setEligible(undefined); setCreating(false); setSelection([]); setCourier(''); setConfirmed(false);
      const current = await operationsClient.listDeliveryAssignments(original.site);
      if (owner.active && turn === generation.current) setPage({ ...current, counts: assignmentWorkload(current) });
    } catch (failure) {
      if (!unknownOutcome(failure)) forget(original);
      if (owner.active && turn === generation.current) {
        if (!saved && unresolved === original) {
          setRetryable(original); setError(retryMessage(original));
        } else if (saved && !(failure instanceof CustomerApiError && [401,403].includes(failure.status))) {
          setError('Đã xác minh biên nhận. Bấm “Tải lại” để cập nhật danh sách phân công.');
        } else { setRetryable(undefined); report(failure); }
      }
    } finally { running.current = false; if (owner.active) setWriting(false); }
  }
  const counts = page && !page.nextAfter ? page.counts : undefined;
  const options = candidates ? deliveryOptions(candidates, counts, load?.assignment.courierId) : [];
  const suggested = counts && !candidates?.nextAfter ? options[0] : undefined;
  // A refresh may replace the principal in another tab. Suppress the previous
  // actor's DTOs synchronously, before the reset effect or any new request.
  if (renderedPrincipal.current !== principal) return <section className="si-page"><h1>Phân công giao hàng</h1><p role="status">Đang xác minh phiên Operations…</p></section>;
  return <section className="si-page sm-page da-page" aria-labelledby="delivery-assignment-title">
    <header><h1 id="delivery-assignment-title">Phân công giao hàng</h1><p>Chọn kiện đủ điều kiện và Courier tại cùng Station. Phân công chưa xác nhận bàn giao hoặc thay đổi người đang giữ kiện.</p></header>
    <div className="si-filters"><label htmlFor="delivery-assignment-site">Station</label><select id="delivery-assignment-site" value={site} disabled={locked || needsRead} onChange={event => { clear(); setSite(event.target.value); void list(event.target.value); }}><option value="" disabled>Chọn Station</option>{sites.map(item => <option key={item.code} value={item.code}>{item.code}</option>)}</select>
      <button disabled={locked || !site} onClick={() => void list(site)}>
        {creating && eligible ? 'Về danh sách phân công' : 'Tải lại'}
      </button>
      {(!site || mayCreate) && !(creating && eligible) && <button className="cp-primary" disabled={locked || !site || needsRead} onClick={() => void prepare()}>Phân công mới</button>}
    </div>
    {mayCreate && !load && !needsRead && !uncertain && <form key={site} className="si-filters" onSubmit={event => {
      event.preventDefault();
      if (locked) return;
      const form = event.currentTarget;
      void prepare(String(new FormData(form).get('barcode')));
      form.reset();
    }}>
      <label htmlFor="assignment-barcode">Mã kiện cần phân công</label>
      <input id="assignment-barcode" name="barcode" required pattern="AP-P-[0-9a-f]{32}" title="Nhập AP-P- và 32 chữ số hoặc chữ a–f." placeholder="Quét hoặc nhập AP-P-…" autoComplete="off" autoCapitalize="none" spellCheck={false} disabled={locked} />
      <button disabled={locked}>Kiểm tra mã kiện</button>
    </form>}
    {reading && <p role="status">Đang tải nguồn hiện hành…</p>}{error && <p role="alert">{error}</p>}
    {!reading && !sites.length && !error && <p>Chưa có Station nhận hàng trong phạm vi được cấp.</p>}
    {!reading && !sites.length && <button onClick={() => { setReading(true); setError(''); setDirectoryAttempt(value => value + 1); }}>
      {error ? 'Thử lại danh sách Station' : 'Tải lại danh sách Station'}
    </button>}
    {needsRead && <p role="status">Tải lại danh sách để kiểm tra quyền trước khi tiếp tục yêu cầu đang chờ.</p>}
    {retryable && <button disabled={writing} onClick={() => void submit(retryable.command.operation, true)}>Thử lại đúng yêu cầu</button>}
    {receipt && <p role="status">Đã lưu phân công phiên bản {receipt.committedVersion}{receipt.replayed ? ' · Biên nhận yêu cầu trước' : ''}. Người giữ kiện không thay đổi.</p>}
    {page && !creating && !load && !uncertain && <section aria-label="Nhân viên giao hàng theo trạm">
      <button type="button" disabled={locked} aria-expanded={!!candidates}
        onClick={() => candidates ? setCandidates(undefined) : void more('DIRECTORY')}>
        {candidates ? 'Ẩn nhân viên giao hàng' : 'Xem nhân viên giao hàng'}
      </button>
      {candidates && <>
        <h2>Nhân viên đủ quyền giao hàng tại {site}</h2>
        <p>{counts ? 'Số kiện trong các phân công còn hiệu lực tại trạm.' : 'Cần tải đủ các trang phân công để đối chiếu số kiện.'}</p>
        {options.length ? <ul className="da-couriers">{options.map(person => <li key={person.id}>
          {person.displayName} · <code>{person.id.slice(-8)}</code>{counts && ' · ' + (counts.get(person.id) ?? 0) + ' kiện'}
        </li>)}</ul> : <p>Chưa có nhân viên đủ quyền giao hàng tại trạm.</p>}
        {candidates.nextAfter && <button type="button" disabled={locked} onClick={() => void more('COURIER')}>Tải thêm nhân viên</button>}
      </>}
    </section>}
    {page && !creating && <><div className="si-table da-list">
      <table data-records="">
        <caption>Phân công tại {site}</caption>
        <thead><tr>
          <th scope="col">Mã phân công</th><th scope="col">Courier</th><th scope="col">Số kiện</th>
          <th scope="col">Trạng thái</th><th scope="col">Chi tiết</th>
        </tr></thead>
        <tbody>{page.items.map(item => <tr key={item.id}>
          <td data-label="Mã phân công"><span aria-hidden="true">Mã phân công</span><code>{item.id.slice(-8)}</code></td>
          <td data-label="Courier"><span aria-hidden="true">Courier</span><code>{item.courierId.slice(-8)}</code></td>
          <td data-label="Số kiện"><span aria-hidden="true">Số kiện</span>{item.parcelCount}</td>
          <td data-label="Trạng thái"><span aria-hidden="true">Trạng thái</span>{item.state === 'ASSIGNED' ? 'Đã phân công' : 'Đã thu hồi'}</td>
          <td data-label="Chi tiết"><button disabled={locked} onClick={() => void open(item.id)}>Xem {item.id.slice(-8)}</button></td>
        </tr>)}</tbody>
      </table>
    </div>
      {!page.items.length && <p>Chưa có phân công tại Station này.</p>}{page.nextAfter && <button disabled={locked} onClick={() => void list(site, page)}>Trang phân công tiếp</button>}</>}
    <div className="ops-task-grid da-workspace">
    {creating && eligible && <section aria-labelledby="assignment-pool-title"><h2 id="assignment-pool-title">Chọn kiện đủ điều kiện</h2><p>{selection.length} kiện đã chọn. Chỉ chọn được kiện đã xác minh đủ điều kiện phát.</p>
      <div className="si-table da-pool"><table><caption>Kiện tại Station</caption><thead><tr><th scope="col">Chọn</th><th scope="col">Mã kiện</th><th scope="col">Điều kiện phát</th></tr></thead><tbody>{eligible.items.map(item => <tr key={item.parcelId}><td><input type="checkbox" aria-label={'Chọn ' + item.barcode} disabled={locked || item.status !== 'ELIGIBLE'} checked={selection.some(selected => selected.parcelId === item.parcelId)} onChange={event => { setConfirmed(false); setSelection(previous => event.target.checked ? [...previous.filter(selected => selected.parcelId !== item.parcelId), item] : previous.filter(selected => selected.parcelId !== item.parcelId)); }} /></td><td><code>{item.barcode}</code></td><td>{item.status === 'ELIGIBLE' ? 'Đủ điều kiện' : item.status === 'UNKNOWN' ? 'Chưa xác minh đủ' : 'Chưa đủ điều kiện'}</td></tr>)}</tbody></table></div>
      {!eligible.items.length && <p>Không có kiện trong trang đã xác minh.</p>}{eligible.nextAfter && <button disabled={locked} onClick={() => void more('POOL')}>Trang kiện tiếp</button>}
      {selection.length > 0 && <details><summary>Xem toàn bộ {selection.length} kiện đã chọn</summary><ul>{selection.map(item => <li key={item.parcelId}>{item.barcode} <button disabled={locked} onClick={() => { setSelection(previous => previous.filter(selected => selected.parcelId !== item.parcelId)); setConfirmed(false); }}>Bỏ {item.barcode}</button></li>)}</ul></details>}
    </section>}
    {load && <section aria-labelledby="assignment-load-title"><h2 id="assignment-load-title">Toàn bộ {load.labels.length} kiện · phiên bản {load.assignment.version}</h2><p>{load.assignment.state === 'ASSIGNED' ? 'Đã phân công' : 'Đã thu hồi'}</p><ul className="da-labels" tabIndex={0} aria-label="Toàn bộ mã kiện trong phân công">{load.labels.map(label => <li key={label.parcelId}><code>{label.barcode}</code></li>)}</ul></section>}
    {writable && operationsClient.getSnapshot().subject?.environment === 'TEST' && import.meta.env.VITE_DISPATCH_REATTEMPT_ENABLED === 'true' && load?.assignment.state === 'ASSIGNED' && !showRelease && <StationReattemptPanel
      key={principal + ':' + site + ':' + load.assignment.id + ':' + load.assignment.version} site={site} assignment={load}
      disabled={reading || writing || uncertain} onBusy={setReleaseBusy} />}
    {operationsClient.canAct(site, 'DELIVERY_RELEASE') && load?.assignment.state === 'ASSIGNED' && !showRelease && <button disabled={locked} onClick={() => {setConfirmed(false);setShowRelease(true);}}>Bàn giao cho Courier</button>}
    {load?.assignment.state === 'ASSIGNED' && showRelease && <>
      <button disabled={releaseBusy} onClick={() => setShowRelease(false)}>Trở về phân công</button>
      <StationDeliveryReleasePanel site={site} assignment={load} disabled={reading || writing || uncertain} onBusy={setReleaseBusy} onDenied={releaseDenied} />
    </>}
    {writable && !showRelease && (creating && eligible || load?.assignment.state === 'ASSIGNED') && candidates && <section className="da-confirm" aria-label="Xác nhận phân công">
      <h2>{creating ? 'Phân công mới' : 'Điều chỉnh phân công'}</h2>
      <p>{site} · {creating ? selection.length : load?.labels.length} kiện</p>
      {suggested && counts ? <p role="status"><strong>Đề xuất {suggested.displayName}</strong> · {counts.get(suggested.id) ?? 0} kiện
        trong các phân công còn hiệu lực tại {site}, ít nhất trong nhóm đủ quyền.</p>
        : options.length > 0 && <p>Chưa xếp theo tải. Cần tải đủ các trang {page?.nextAfter ? 'phân công tại trạm' : 'nhân viên'}.</p>}
      <label htmlFor="delivery-assignment-courier">Courier đủ quyền</label>
      <select id="delivery-assignment-courier" value={courier} disabled={locked} onChange={event => { setCourier(event.target.value); setConfirmed(false); }}>
        <option value="">Chọn Courier</option>
        {options.map(item => <option key={item.id} value={item.id}>{item.displayName}{suggested && counts ? ' · ' + (counts.get(item.id) ?? 0) + ' kiện' : ''}</option>)}
      </select>
      {!candidates.items.some(item => item.id !== load?.assignment.courierId) && <p>Chưa có Courier phù hợp trong phạm vi đã kiểm tra.</p>}{candidates.nextAfter && <button disabled={locked} onClick={() => void more('COURIER')}>Tải thêm Courier</button>}
      <label className="da-check"><input type="checkbox" disabled={locked} checked={confirmed} onChange={event => setConfirmed(event.target.checked)} />Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.</label>
      <div className="da-actions">
      <button className="cp-primary" disabled={locked || !confirmed || !courier || creating && !selection.length} onClick={() => void submit(creating ? 'CREATE' : 'REASSIGN')}>{creating ? 'Xác nhận phân công' : 'Lưu Courier mới'}</button>
      {load?.assignment.state === 'ASSIGNED' && <>
        <button type="button" className="ops-revoke" aria-haspopup="dialog" disabled={locked || !confirmed} onClick={() => revokeDialog.current?.showModal()}>Thu hồi toàn bộ phân công</button>
        <dialog className="da-revoke-dialog" ref={revokeDialog} key={load.assignment.id + ':' + load.assignment.version} aria-labelledby="da-revoke-title">
          <h2 id="da-revoke-title">Thu hồi phân công?</h2>
          <dl>
            <div><dt>Phân công</dt><dd>{load.assignment.id}</dd></div>
            <div><dt>Phiên bản</dt><dd>{load.assignment.version}</dd></div>
            <div><dt>Số kiện</dt><dd>{load.labels.length}</dd></div>
          </dl>
          <p>Thao tác này thu hồi toàn bộ nhiệm vụ của Courier trong phân công đã chọn. Kiện hàng vẫn ở trạm.</p>
          <footer>
            <button type="button" onClick={() => revokeDialog.current?.close()}>Quay lại</button>
            <button type="button" className="da-revoke-confirm" disabled={locked || !confirmed} onClick={() => {
              revokeDialog.current?.close();
              void submit('REVOKE');
            }}>Thu hồi phân công</button>
          </footer>
        </dialog>
      </>}
      </div>
    </section>}
    </div>
  </section>;
}

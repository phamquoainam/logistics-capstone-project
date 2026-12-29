import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import type { AssignmentLoad } from './delivery-assignments';
import type { ReleaseCommand, ReleaseResult, ReleaseWorkspace } from './station-delivery-release';

type Pending = { actor: string; site: string; assignment: AssignmentLoad; key: string; command: ReleaseCommand };
// Only the current tab's memory. No credential, barcode or attestation is placed
// in local/session storage. Remount can explicitly recover the same original key;
// full reload instead reads actual persisted scans/confirmation/movement.
const pendingRequests = new Map<string, Pending>();
operationsClient.subscribe(() => {
  const snapshot = operationsClient.getSnapshot();
  const actor = snapshot.status === 'authenticated' ? snapshot.subject?.accountId : undefined;
  for (const [key, request] of pendingRequests) if (!actor || request.actor !== actor) pendingRequests.delete(key);
});
function message(error: unknown, context: 'read' | 'recover' | 'write' = 'write') {
  if (error instanceof CustomerApiError) {
    if (error.status === 401) return 'Phiên Operations đã hết hiệu lực. Vui lòng đăng nhập lại.';
    if (error.status === 403) return 'Bạn chưa có đủ quyền bàn giao tại Station này.';
    if (error.status === 404 || error.status === 409 || error.status === 412) return 'Phân công hoặc hiện trạng kiện đã thay đổi. Đọc lại dữ liệu trước khi tiếp tục.';
    if (error.status === 400 || error.status === 428) return 'Kiểm tra mã kiện và xác nhận kiểm tra đầy đủ tải hàng.';
  }
  if (context !== 'write') {
    return context === 'recover'
      ? 'Chưa thể xác minh trạng thái bàn giao hiện tại.'
      : 'Chưa thể xác minh trạng thái hiện tại. Chọn “Đọc lại bàn giao” để cập nhật danh sách kiện.';
  }
  return 'Chưa thể xác minh kết quả. Giữ nguyên yêu cầu để kiểm tra hoặc thử lại.';
}
export default function StationDeliveryReleasePanel({ site, assignment, disabled, onBusy, onDenied }: {
  site: string; assignment: AssignmentLoad; disabled: boolean; onBusy: (busy: boolean) => void; onDenied: (failure: CustomerApiError) => void;
}) {
  const session = useSyncExternalStore(operationsClient.subscribe, operationsClient.getSnapshot);
  const actor = session.status === 'authenticated' ? session.subject?.accountId ?? '' : '';
  const authority = session.status === 'authenticated' ? JSON.stringify(session.subject) : '';
  const binding = [authority, site, assignment.assignment.id, assignment.assignment.version, assignment.assignment.courierId].join('|');
  const [projection, setProjection] = useState<{ binding: string; value: ReleaseWorkspace }>(), [barcode, setBarcode] = useState('');
  const readback = projection?.binding === binding ? projection.value : undefined;
  const [reading, setReading] = useState(true), [writing, setWriting] = useState(false), [checked, setChecked] = useState(false);
  const [uncertain, setUncertain] = useState(false), [error, setError] = useState(''), [receiptRecord, setReceiptRecord] = useState<{ binding: string; value: ReleaseResult['receipt'] }>();
  const receipt = receiptRecord?.binding === binding ? receiptRecord.value : undefined;
  const [movement, setMovement] = useState<{ binding: string; value: NonNullable<ReleaseWorkspace['completed']> }>();
  const expected = movement?.binding === binding ? movement.value : undefined;
  const rememberMovement = useCallback((value: ReleaseWorkspace['completed']) => {
    if (value) setMovement(previous => previous?.binding === binding ? previous : { binding, value });
  }, [binding]);
  // A completed movement is immutable. Session-local scans can differ on reload.
  const mismatch = expected && readback && (readback.completed?.movementId !== expected.movementId
    || readback.completed.confirmedAt !== expected.confirmedAt);
  const workspace = mismatch ? undefined : readback;
  const generation = useRef(0), alive = useRef(false), running = useRef(false);
  const barcodeInput = useRef<HTMLInputElement>(null);
  const scanFocusBinding = useRef<string | undefined>(undefined);
  // Reassignment retains the assignment ID, even when a later version returns to the same Courier.
  const { id, siteId, version, courierId } = assignment.assignment;
  const requestKey = JSON.stringify([actor, site, siteId, id, version, courierId]);
  const currentPending = pendingRequests.get(requestKey);
  const locked = disabled || reading || writing || uncertain;
  const [scanError, setScanError] = useState('');
  const hasBarcode = barcode.trim().length > 0;
  const readyToCheck = !!workspace?.canConfirm && !hasBarcode;
  const [onlyRemaining, setOnlyRemaining] = useState(false);
  const scanned = new Set(workspace?.scans.parcelIds);
  const remaining = assignment.labels.length - scanned.size;
  const canFilter = !workspace?.completed && scanned.size > 0 && remaining > 0;
  const filtered = canFilter && onlyRemaining;
  const labels = filtered ? assignment.labels.filter(label => !scanned.has(label.parcelId)) : assignment.labels;
  const invalidateRelease = useCallback((failure: unknown) => {
    if (!(failure instanceof CustomerApiError)) return;
    if (failure.status === 401 || failure.status === 403) {
      pendingRequests.delete(requestKey);
      setMovement(undefined);
      setUncertain(false);
    } else if (![404, 409, 412].includes(failure.status) && failure.code !== 'RESPONSE_INVALID') {
      return;
    }
    // A GET may return a newer load for the same assignment ID. Recheck Assignment
    // independently. A failed read must not discard an unresolved write's key.
    setReceiptRecord(undefined);
    setBarcode('');
    setChecked(false);
    onDenied(failure);
  }, [onDenied, requestKey]);
  const load = useCallback(async (focusAfterScan = false) => {
    const turn = ++generation.current;
    scanFocusBinding.current = undefined;
    setReading(true);setProjection(undefined);setError('');setScanError('');setChecked(false);
    try {
      const result = await operationsClient.readDeliveryRelease(site, assignment);
      if (alive.current && turn === generation.current) {
        if (focusAfterScan) scanFocusBinding.current = binding;
        if (result.completed || result.scans.parcelIds.length === result.load.items.length) setOnlyRemaining(false);
        rememberMovement(result.completed);
        setProjection({ binding, value: result });
      }
    }
    catch (failure) { if (alive.current && turn === generation.current) {setError(message(failure, pendingRequests.has(requestKey) ? 'recover' : 'read'));invalidateRelease(failure);} }
    finally { if (alive.current && turn === generation.current) setReading(false); }
  }, [site, assignment, binding, invalidateRelease, requestKey, rememberMovement]);
  useEffect(() => {
    setOnlyRemaining(false);
    setMovement(previous => previous?.binding === binding ? previous : undefined);
    alive.current = true;generation.current++;setReceiptRecord(undefined);setBarcode('');setChecked(false);
    for (const [key, request] of pendingRequests) {
      const prior = request.assignment.assignment;
      if (request.actor !== actor || (prior.id === id && prior.siteId === siteId && prior.version < version)) {
        pendingRequests.delete(key);
      }
    }
    setUncertain(pendingRequests.has(requestKey));if (actor) void load();else {setProjection(undefined);setReading(false);}
    return () => {alive.current = false;};
  }, [actor, authority, site, assignment, id, siteId, version, requestKey, load, binding]);
  useEffect(() => {onBusy(reading || writing || uncertain);return () => onBusy(false);}, [reading, writing, uncertain, onBusy]);
  useEffect(() => {
    if (locked || scanFocusBinding.current !== binding) return;
    scanFocusBinding.current = undefined;
    if (workspace && !workspace.completed && document.activeElement === document.body) barcodeInput.current?.focus();
  }, [binding, locked, workspace]);
  async function submit(operation: 'SCAN' | 'CONFIRM', retry = false) {
    if (running.current || !actor || disabled || reading) return;
    if (!retry) {
      if (pendingRequests.has(requestKey) || !workspace || workspace.completed) return;
      let command: ReleaseCommand;
      const reference = workspace.load.reference;
      if (operation === 'SCAN') {
        const label = assignment.labels.find(item => item.barcode === barcode.trim());
        if (!label || workspace.scans.parcelIds.includes(label.parcelId)) {
          setScanError(label ? 'Kiện này đã được quét. Kiểm tra mã kiện tiếp theo hoặc xóa mã.' : 'Mã kiện không thuộc tải này. Kiểm tra lại kiện và danh sách bàn giao.');
          barcodeInput.current?.focus();
          barcodeInput.current?.select();
          return;
        }
        command = { reference, operation, scan: { ...label } };
      } else {
        if (!checked || !readyToCheck) return;
        command = { reference, operation, loadChecked: true };
      }
      pendingRequests.set(requestKey, { actor, site, assignment, key: crypto.randomUUID(), command });
    }
    const current = pendingRequests.get(requestKey);
    if (!current || current.actor !== actor || current.site !== site || current.assignment.assignment.id !== assignment.assignment.id) return;
    const focusAfterScan = !retry && operation === 'SCAN' && !!barcodeInput.current?.form?.contains(document.activeElement);
    // The previous scan receipt cannot acknowledge a later scan or the final handover.
    setReceiptRecord(undefined);
    const turn = ++generation.current;running.current = true;setWriting(true);setUncertain(false);setError('');setChecked(false);
    try {
      const result = await operationsClient.writeDeliveryRelease(current.site, current.assignment, current.command, current.key);
      if (pendingRequests.get(requestKey) === current) pendingRequests.delete(requestKey);
      if (alive.current && turn === generation.current) {
        rememberMovement(result.workspace.completed);
        setReceiptRecord({ binding, value: result.receipt });
        setBarcode('');setWriting(false);await load(focusAfterScan);
      }
    } catch (failure) {
      // The tab keeps recovery across navigation. A definite rejection settles
      // only this request, even if its panel has gone away before the response.
      const definite = failure instanceof CustomerApiError && [400, 401, 403, 404, 409, 412, 428].includes(failure.status ?? 0);
      if (definite && pendingRequests.get(requestKey) === current) pendingRequests.delete(requestKey);
      if (alive.current && turn === generation.current) {
        setProjection(undefined);
        setError(definite ? message(failure) : '');
        setUncertain(!definite);
        invalidateRelease(failure);
      }
    } finally {running.current = false;if (alive.current) setWriting(false);}
  }
  return <section className="da-confirm da-release" aria-labelledby="delivery-release-title">
    <div className="da-release-heading">
      <h2 id="delivery-release-title">Bàn giao cho Courier</h2>
      {!uncertain && <button disabled={writing || reading} onClick={() => void load()}>Đọc lại bàn giao</button>}
    </div>
    {reading && <p role="status">Đang xác minh tải hàng hiện hành…</p>}
    {error && <p role="alert">{error}</p>}
    {mismatch && <p role="alert">Dữ liệu đọc lại chưa khớp với lần bàn giao đã ghi nhận. Chọn “Đọc lại bàn giao” để kiểm tra lại.</p>}
    {uncertain && currentPending && <>
      <p id="delivery-release-retry" role={error ? 'status' : 'alert'}>
        Chưa xác định kết quả yêu cầu {currentPending.command.operation === 'SCAN' ? 'quét kiện' : 'xác nhận bàn giao toàn bộ tải'}.
        Thử lại để kiểm tra đúng yêu cầu đã gửi.
      </p>
      <button disabled={reading || writing || disabled} aria-describedby="delivery-release-retry"
        onClick={() => void submit(currentPending.command.operation, true)}>Thử lại yêu cầu bàn giao</button>
    </>}
    {workspace && <>
      {!workspace.completed && <p className="da-release-count" aria-live="polite">{workspace.scans.parcelIds.length}/{workspace.load.items.length} kiện đã quét bởi phiên Operations hiện tại.</p>}
      {workspace.completed ? <p role="status">Đã bàn giao toàn bộ tải cho Courier lúc {new Date(workspace.completed.confirmedAt).toLocaleString('vi-VN')}.</p>
        : <p id="delivery-release-next" aria-live="polite">
          {!workspace.courierConfirmed
            ? 'Đang chờ Courier xác nhận nhận tải. Sau khi Courier xác nhận, chọn “Đọc lại bàn giao”.'
            : remaining > 0
              ? `Courier đã xác nhận nhận tải. Còn ${remaining} kiện cần quét tại Station.`
              : !workspace.canConfirm
                ? 'Đã quét đủ kiện nhưng chưa thể bàn giao. Chọn “Đọc lại bàn giao” để kiểm tra trạng thái mới nhất.'
                : 'Đã quét đủ kiện và Courier đã xác nhận. Đối chiếu toàn bộ tải trước khi bàn giao.'}
        </p>}
      {canFilter && <div className="da-actions">
        <button type="button" aria-controls="da-release-list" aria-pressed={filtered} onClick={() => setOnlyRemaining(value => !value)}>
          {filtered && <span aria-hidden="true">✓ </span>}Chỉ hiện kiện chưa quét ({remaining})
        </button>
      </div>}
      <div id="da-release-list" className="si-table da-release-items" tabIndex={0} aria-label="Danh sách kiện bàn giao">
        <table>
          <caption>{workspace.completed ? `Kiện đã bàn giao (${workspace.load.items.length})` : filtered ? `Kiện chưa quét (${remaining})` : 'Toàn bộ kiện cần bàn giao'}</caption>
          <thead><tr><th scope="col">Mã kiện</th><th scope="col">{workspace.completed ? 'Trạng thái bàn giao' : 'Kiểm tra tại Station'}</th></tr></thead>
          <tbody>{labels.map(label => {
            const scanStatus = scanned.has(label.parcelId) ? 'Đã quét' : 'Chưa quét';
            return <tr key={label.parcelId}><td><code>{label.barcode}</code></td><td><span className="ops-state" data-checked={workspace.completed || scanned.has(label.parcelId)}>{workspace.completed ? 'Đã bàn giao' : scanStatus}</span></td></tr>;
          })}</tbody>
        </table>
      </div>
      {!workspace.completed && <>
        <form className="da-release-scan" onSubmit={event => {event.preventDefault();void submit('SCAN');}}>
          <label htmlFor="delivery-release-barcode">Quét hoặc nhập mã kiện</label>
          <input ref={barcodeInput} id="delivery-release-barcode" className="ops-scan-input" enterKeyHint="go" autoCapitalize="none" spellCheck={false} value={barcode} autoComplete="off" disabled={locked}
            aria-invalid={!!scanError} aria-describedby={scanError || (hasBarcode && workspace.canConfirm) ? 'delivery-release-feedback' : undefined}
            onChange={event => {
              setBarcode(event.target.value);
              setScanError('');
              setChecked(false);
            }} />
          <button disabled={locked || !hasBarcode}>Ghi nhận kiện</button>
          {scanError ? <p id="delivery-release-feedback" role="alert">{scanError}</p>
            : hasBarcode && workspace.canConfirm && <p id="delivery-release-feedback" role="status">Đã quét đủ kiện. Kiểm tra mã vừa nhập và xóa mã trước khi xác nhận bàn giao.</p>}
        </form>
        <label className="da-check">
          <input type="checkbox" checked={checked} disabled={locked || !readyToCheck}
            aria-describedby={hasBarcode && workspace.canConfirm ? 'delivery-release-feedback' : 'delivery-release-next'}
            onChange={event => setChecked(event.target.checked)} />
          Tôi đã đối chiếu toàn bộ tải hàng với Courier và danh sách kiện.
        </label>
        <button className="cp-primary" disabled={locked || !checked || !readyToCheck} onClick={() => void submit('CONFIRM')}>Xác nhận bàn giao toàn bộ tải</button>
      </>}
    </>}
    {receipt && <>
      <p role="status">Đã ghi nhận yêu cầu {receipt.operation === 'SCAN' ? 'quét kiện' : 'xác nhận bàn giao toàn bộ tải'}{receipt.replayed ? ' · đã khôi phục kết quả cũ' : ''}.</p>
      <details key={receipt.operationId}><summary>Mã biên nhận</summary><code>{receipt.operationId}</code></details>
    </>}
  </section>;
}

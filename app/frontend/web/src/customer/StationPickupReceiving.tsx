import { useCallback, useEffect, useRef, useState } from 'react';
import { usePickupVisibility } from './usePickupVisibility';
import { CustomerApiError } from './client';
import { assignmentUuid } from './delivery-assignments';
import { LinehaulScanForm } from './LinehaulScanForm';
import { operationsClient } from './operations-client';
import { matchPickup } from './pickup-receiving';
import type { PickupAttempt, PickupBatch, PickupDetail, PickupPage, PickupReceipt } from './pickup-receiving';
import { useLinehaulSites } from './useLinehaulSites';
import './station-inventory.css';
import './station-manifest.css';
import './station-transfers.css';
import './station-pickup.css';

const time = new Intl.DateTimeFormat('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'medium' });
function stamp(value: string) { return <time dateTime={value}>{time.format(new Date(value))}</time>; }
function short(id: string) { return id.slice(0, 8) + '…' + id.slice(-4); }
function mismatch(value: string) {
  if (value === 'invalid') return 'Mã chưa đúng định dạng. Quét lại tem trên kiện hàng.';
  if (value === 'duplicate') return 'Kiện này đã được quét. Hãy kiểm tra kiện tiếp theo.';
  if (value === 'unexpected') return 'Kiện ngoài lô. Tách riêng và đối chiếu lại với nhân viên lấy hàng.';
}

type View = { page: PickupPage } | { detail: PickupDetail } | { receipt: PickupReceipt; batch?: PickupBatch };
type Client = Pick<typeof operationsClient, 'listPickupSites' | 'pickup'>;

// Keep only the active command in this tab. Never persist the scanned label or render a cached batch on return.
type Outstanding = { actor: string; site: string; command: PickupAttempt; settled: Promise<void> };
let outstanding: Outstanding | undefined;
function operator() {
  const session = operationsClient.getSnapshot();
  return session.status === 'authenticated' ? session.subject?.accountId : undefined;
}
operationsClient.subscribe(() => {
  if (outstanding && operator() !== outstanding.actor) outstanding = undefined;
});
const checkOriginal = 'Chưa xác định kết quả. Tra cứu yêu cầu gốc trước khi tiếp tục.';

export default function StationPickupReceiving({ client = operationsClient }: { client?: Client }) {
  const { visible, revision } = usePickupVisibility();
  return visible ? <ReceivingSession key={revision} client={client} /> : null;
}

function ReceivingSession({ client }: { client: Client }) {
  const [view, setView] = useState<View>();
  const [history, setHistory] = useState(['']);
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [barcode, setBarcode] = useState('');
  const [proof, setProof] = useState('');
  const [pending, setPending] = useState<PickupAttempt>();
  const input = useRef<HTMLInputElement>(null);
  const title = useRef<HTMLHeadingElement>(null);
  const recovery = useRef<HTMLButtonElement>(null);
  const running = useRef(false);
  const mounted = useRef(false);
  const focus = useRef<'scan' | 'title' | null>(null);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  const readSites = useCallback(async () => {
    // A previous mount can still be waiting for the response. Do not race it with another scan.
    const saved = outstanding;
    await saved?.settled;
    const rows = await client.listPickupSites();
    if (saved && saved === outstanding && (!rows.some(row => row.code === saved.site)
      || operationsClient.siteCode(saved.command.detail.batch.selection.station.id) !== saved.site)) {
      outstanding = undefined;
      throw new CustomerApiError('AUTHORITY_REQUIRED');
    }
    return rows;
  }, [client]);
  const { site, sites, setSite, clearSites, retrySites } = useLinehaulSites(readSites, code => {
    if (outstanding) {
      setSite(outstanding.site);
      setPending(outstanding.command);
      setError(checkOriginal);
      setBusy(false);
    } else if (code) void list(code, ['']);
    else setBusy(false);
  }, () => {
    clearSites();
    setBusy(false);
    setError('Chưa tải được các trạm được cấp quyền. Thử lại khi kết nối ổn định.');
  });
  useEffect(() => {
    if (busy) return;
    if (pending) {
      recovery.current?.focus();
      return;
    }
    if (!focus.current) return;
    const target = focus.current === 'scan' ? input.current : title.current;
    (target ?? title.current)?.focus();
    focus.current = null;
  }, [busy, pending, view]);

  const locked = busy || !!pending;
  const detail = view && 'detail' in view ? view.detail : undefined;
  const page = view && 'page' in view ? view.page : undefined;
  const matched = detail && barcode ? matchPickup(detail, barcode) : '';
  const remaining = detail ? detail.batch.expected - detail.batch.scanned : 0;
  const after = page?.nextAfter;

  function clear() {
    setView(undefined);
    setProof('');
    setNotice('');
    setBarcode('');
    setPending(undefined);
  }

  // One in-flight operation per mounted account. A failed read cannot leave an actionable old detail.
  async function run(work: () => Promise<void>, command?: PickupAttempt, receiptRead = false) {
    if (running.current || !mounted.current) return;
    running.current = true;
    setBusy(true);
    setNotice('');
    setError('');
    if (!command) clear();
    try {
      await work();
    } catch (failure) {
      const api = failure instanceof CustomerApiError ? failure : undefined;
      const status = api?.status ?? 0;
      const denied = status === 401 || status === 403 || api?.code === 'AUTHORITY_REQUIRED';
      const unknown = !denied && (pending || !status || status >= 500 || api?.code === 'OUTCOME_UNKNOWN');
      if (command && !unknown && outstanding?.command === command) outstanding = undefined;
      if (!mounted.current) return;
      if (denied) {
        clear();
        clearSites();
        setError('Không còn quyền thực hiện tại trạm này. Kiểm tra lại phiên và phạm vi của bạn.');
        if (status === 403) retrySites(site);
        return;
      }
      if (command && unknown) {
        setBarcode('');
        setPending(command);
        setError(checkOriginal);
        return;
      }
      clear();
      if (receiptRead) {
        setError('Chưa xác minh được biên nhận. Kiểm tra trạm và mã bằng chứng trước khi tra cứu lại.');
        return;
      }
      setError(status === 412 ? 'Thông tin lấy hàng đã thay đổi. Tải lại danh sách trước khi quét.'
        : status === 409 ? 'Dữ liệu quét không còn khớp. Tải lại lô và đối chiếu từng kiện.'
        : 'Chưa thể kiểm chứng dữ liệu nhận hàng. Tải lại danh sách để kiểm tra.');
    } finally {
      running.current = false;
      if (mounted.current) setBusy(false);
    }
  }
  function list(code: string, cursors: string[]) {
    return run(async () => {
      const result = await client.pickup.page(code, cursors.at(-1));
      if (!mounted.current) return;
      setHistory(cursors);
      setView({ page: result });
    });
  }
  function open(batch: PickupBatch) {
    void run(async () => {
      const result = await client.pickup.detail(site, batch);
      if (!mounted.current) return;
      setView({ detail: result });
      focus.current = result.canConfirm ? 'scan' : 'title';
    });
  }
  function send(action: 'scan' | 'confirm' | 'recover') {
    const actor = operator();
    if (!actor || busy || running.current) return;
    let command: PickupAttempt;
    if (action === 'recover') {
      if (!pending || pending !== outstanding?.command || actor !== outstanding.actor || site !== outstanding.site) return;
      command = pending;
    } else {
      if (!detail?.canConfirm || pending || outstanding) return;
      if (action === 'scan' && !assignmentUuid(matched) || action === 'confirm' && remaining !== 0) return;
      command = { key: crypto.randomUUID(), detail, parcelId: action === 'scan' ? matched : undefined };
    }
    const settled = run(async () => {
      const result = await client.pickup.submit(site, command, action, action === 'scan' ? barcode : undefined);
      if (!mounted.current || outstanding?.command !== command) return;
      outstanding = undefined;
      setPending(undefined);
      setBarcode('');
      const batch = command.detail.batch;
      if ('receiptId' in result) {
        setView({ receipt: result, batch });
        focus.current = 'title';
        return;
      }
      // The scan is committed. Re-read the full set and authority before enabling another action.
      setView(undefined);
      try {
        const current = await client.pickup.detail(site, { prior: command.detail, scan: result });
        if (!mounted.current) return;
        setView({ detail: current });
        setNotice('Đã ghi nhận kiện ' + short(result.parcel.parcelId) + '.');
        focus.current = 'scan';
      } catch (failure) {
        if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) throw failure;
        if (mounted.current) setError(failure instanceof CustomerApiError && failure.code === 'RESPONSE_INVALID'
          ? 'Đã ghi nhận lượt quét nhưng dữ liệu lô không khớp. Tải lại danh sách và đối chiếu từng kiện trước khi tiếp tục.'
          : 'Đã ghi nhận lượt quét. Tải lại lô để kiểm tra danh sách kiện trước khi tiếp tục.');
      }
    }, command);
    outstanding = { actor, site, command, settled };
  }
  function reload() {
    if (site) void list(site, ['']);
    else { setBusy(true); setError(''); retrySites(); }
  }

  return <section className="si-page sm-page st-page st-receiving sp-page" aria-labelledby="pickup-title">
    <header><h1 id="pickup-title">Nhận hàng lấy tận nơi</h1>
      <p>Đối chiếu từng kiện với bằng chứng lấy hàng trước khi nhận tại trạm.</p></header>
    <div className="si-filters">
      <label>Trạm tiếp nhận<select disabled={locked || !sites.length} value={site} onChange={event => {
        setSite(event.target.value);
        void list(event.target.value, ['']);
      }}><option disabled value="">Chọn trạm</option>{sites.map(s => <option key={s.code}>{s.code}</option>)}</select></label>
      <button disabled={locked} onClick={reload}>{site ? 'Tải lại danh sách' : 'Tải lại trạm'}</button>
    </div>
    <div role="status">{busy ? 'Đang kiểm tra dữ liệu tại trạm…' : notice}</div>
    {error && <p role="alert">{error}</p>}
    {pending && <button ref={recovery} disabled={busy} onClick={() => send('recover')}>Tra cứu yêu cầu gốc</button>}
    {!busy && !sites.length && !error && <p>Chưa có trạm trong phạm vi được cấp.</p>}
    {site && !pending && !detail && <details key={site} className="sp-lookup">
      <summary>Tra cứu biên nhận đã lưu</summary>
      <form className="si-filters" onSubmit={event => {
        event.preventDefault();
        if (!assignmentUuid(proof) || locked) return;
        void run(async () => {
          const saved = await client.pickup.receipt(site, proof);
          if (mounted.current) { setView({ receipt: saved }); focus.current = 'title'; }
        }, undefined, true);
      }}>
        <label className="st-scan-value">Mã bằng chứng lấy hàng
          <input value={proof} disabled={locked} autoComplete="off" spellCheck={false} required
            onChange={event => setProof(event.target.value)} aria-describedby="pickup-proof-hint"
            aria-invalid={!!proof && !assignmentUuid(proof)} />
        </label>
        <button disabled={locked || !assignmentUuid(proof)}>Xem biên nhận</button>
        <p id="pickup-proof-hint" className="st-scan-hint">{proof && !assignmentUuid(proof)
          ? 'Nhập đủ mã 36 ký tự, gồm cả dấu gạch ngang, như trên bằng chứng lấy hàng.'
          : 'Dùng mã bằng chứng của lô đã nhận tại ' + site + '. Chỉ tra cứu, không tạo lượt nhận mới.'}</p>
      </form>
    </details>}
    {page && (page.items.length ? <>
      <div className="si-table st-incoming" role="region" aria-label="Danh sách lô chờ nhận" tabIndex={0}>
        <table role="table"><caption>Lô chờ nhận · Trang {history.length}</caption>
          <thead role="rowgroup"><tr role="row"><th role="columnheader" scope="col">Yêu cầu lấy hàng</th><th role="columnheader" scope="col">Nhân viên lấy hàng</th>
            <th role="columnheader" scope="col">Bằng chứng</th><th role="columnheader" scope="col">Đã quét</th><th role="columnheader" scope="col">Tiếp nhận</th></tr></thead>
          <tbody role="rowgroup">{page.items.map(row => <tr role="row" key={row.selection.proofId}>
            <td role="cell" data-field="Yêu cầu lấy hàng"><div className="st-trip-summary"><strong>{short(row.selection.request.id)}</strong>{stamp(row.recordedAt)}</div></td>
            <td role="cell" data-field="Nhân viên lấy hàng">{short(row.courierId)}</td><td role="cell" data-field="Bằng chứng">{short(row.selection.proofId)}</td>
            <td role="cell" data-field="Đã quét">{row.scanned} / {row.expected} kiện</td>
            <td role="cell"><button disabled={locked} onClick={() => open(row)}
              aria-label={'Mở lô ' + row.selection.request.id}>Mở lô</button></td>
          </tr>)}</tbody>
        </table>
      </div>
    </> : <p>Trang này không có lô chờ nhận tại {site}.</p>)}
    {page && (history.length > 1 || after) && <nav aria-label="Phân trang lô chờ nhận">
      <button disabled={locked || history.length < 2} onClick={() => void list(site, history.slice(0, -1))}>Trang trước</button>
      <button disabled={locked || !after} onClick={() => after && void list(site, [...history, after])}>Trang tiếp</button>
    </nav>}
    {detail && <section>
      <h2 tabIndex={-1} ref={title}>Đã quét {detail.batch.scanned} / {detail.batch.expected} kiện</h2>
      <progress aria-label="Tiến độ quét kiện" max={detail.batch.expected} value={detail.batch.scanned} />
      <PickupContext batch={detail.batch} />
      {!detail.canConfirm ? <p>Bạn có quyền xem lô này. Nhân viên có quyền nhận hàng mới có thể quét và xác nhận.</p>
        : remaining > 0 ? <LinehaulScanForm field={input} kind="PARCEL" value={barcode}
          onValue={value => { setNotice(''); setBarcode(value); }}
          valid={assignmentUuid(matched)} mismatch={mismatch(matched)} locked={locked} maxLength={160} onScan={() => send('scan')} />
        : <div className="sp-confirm"><p>Đã quét đủ. Trước khi xác nhận, kiểm tra bạn đã nhận đủ hàng thực tế tại {site}.</p>
          <button className="cp-primary" disabled={locked} onClick={() => send('confirm')}>Xác nhận nhận {detail.batch.expected} kiện</button></div>}
      <div className="si-table" role="region" aria-label="Đối chiếu kiện" tabIndex={0}>
        <table role="table"><caption>{remaining ? 'Còn ' + remaining + ' kiện chưa quét' : 'Đã đối chiếu đủ kiện'}</caption>
          <thead role="rowgroup"><tr role="row"><th role="columnheader" scope="col">Mã kiện</th><th role="columnheader" scope="col">Thời điểm quét</th></tr></thead>
          <tbody role="rowgroup">{detail.parcels.map(item => <tr role="row" key={item.parcelId}>
            <td role="cell" data-field="Mã kiện"><code>{item.parcelId}</code></td><td role="cell" data-field="Thời điểm quét">{item.observedAt ? stamp(item.observedAt) : 'Chưa quét'}</td>
          </tr>)}</tbody>
        </table>
      </div>
    </section>}
    {view && 'receipt' in view && <section>
      <h2 tabIndex={-1} ref={title}>Trạm {site} đã nhận {view.receipt.parcelCount} kiện</h2>
      <p>Biên nhận <code>{view.receipt.receiptId}</code> · {stamp(view.receipt.confirmedAt)}</p>
      {view.batch ? <PickupContext batch={view.batch} /> : <dl className="sp-context">
        <div><dt>Bằng chứng lấy hàng</dt><dd>{view.receipt.proofId}</dd></div>
        <div><dt>Mã lô hàng</dt><dd>{view.receipt.shipmentId}</dd></div>
      </dl>}
      <button disabled={locked} onClick={() => void run(async () => {
        const saved = await client.pickup.receipt(site, view.batch ?? view.receipt.proofId);
        if (saved.receiptId !== view.receipt.receiptId || saved.confirmedAt !== view.receipt.confirmedAt
          || saved.shipmentId !== view.receipt.shipmentId || saved.stationVersion !== view.receipt.stationVersion
          || saved.parcelCount !== view.receipt.parcelCount)
          throw new CustomerApiError('RESPONSE_INVALID');
        if (mounted.current) { setView(view); setNotice('Đã đối chiếu biên nhận tại trạm.'); }
      }, undefined, true)}>Kiểm tra lại biên nhận</button>
    </section>}
  </section>;
}

function PickupContext({ batch }: { batch: PickupBatch }) {
  return <dl className="sp-context">
    <div><dt>Yêu cầu lấy hàng</dt><dd>{batch.selection.request.id}</dd></div>
    <div><dt>Nhân viên lấy hàng</dt><dd>{batch.courierId}</dd></div>
    <div><dt>Bằng chứng lấy hàng</dt><dd>{batch.selection.proofId}</dd></div>
    <div><dt>Mã lô hàng</dt><dd>{batch.shipmentId}</dd></div>
  </dl>;
}

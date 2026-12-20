import { useEffect, useRef, useState } from 'react';
import { CustomerApiError } from './client';
import { operationsClient } from './operations-client';
import { useLinehaulSites } from './useLinehaulSites';
import type { HandbackCursor, HandbackDetail, HandbackPage, HandbackScan, HandbackConfirmation, HandbackReceipt, HandbackSummary } from './station-handback';
import './station-inventory.css';
import './station-manifest.css';
import './station-transfers.css';
import './station-handback.css';

const localTime = new Intl.DateTimeFormat('vi-VN', {
  timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'medium',
});
function stamp(time: string) { return <time dateTime={time}>{localTime.format(new Date(time))}</time>; }
type Trail = (HandbackCursor | undefined)[];

// Retain one unresolved operation across portal navigation in this tab only.
// Do not cache the scanned label, parcel list, consent UI or receipt.
type ScanLookup = Omit<HandbackScan, 'label'> & { summary: HandbackSummary };
type Lookup = ScanLookup | HandbackConfirmation;
let outstanding: { site: string; command: Lookup; settled: Promise<void> } | undefined;
const scanUnknown = 'Chưa xác minh được lượt quét. Tra lại biên nhận để đối chiếu trước khi quét tiếp.';
const receiptUnknown = 'Chưa xác minh được kết quả nhận hàng. Chỉ tra lại biên nhận, không gửi lại xác nhận.';

function denied(reason: unknown) {
  return reason instanceof CustomerApiError && (reason.status === 401 || reason.status === 403
    || reason.code === 'AUTHORITY_REQUIRED' || reason.code === 'SESSION_INVALID');
}
function forget(key: string) {
  if (outstanding?.command.key === key) outstanding = undefined;
}
operationsClient.subscribe(() => {
  const session = operationsClient.getSnapshot();
  if (session.status !== 'authenticated' || session.subject?.accountId !== outstanding?.command.operator)
    outstanding = undefined;
});
function track<T>(site: string, command: Lookup, request: Promise<T>) {
  const settled = request.then(() => {}, reason => { if (denied(reason)) forget(command.key); });
  outstanding = { site, command, settled };
  return request;
}
async function readStations() {
  // A command may still be in flight when the employee returns.
  await outstanding?.settled;
  const rows = await operationsClient.listAssignmentSites();
  if (outstanding) {
    const { site, command } = outstanding;
    if (operationsClient.getSnapshot().subject?.accountId !== command.operator
      || !rows.some(row => row.code === site && row.id === command.station)) {
      outstanding = undefined;
      throw new CustomerApiError('AUTHORITY_REQUIRED');
    }
  }
  return rows;
}

export default function StationHandbacks() {
  const [page, setPage] = useState<HandbackPage>();
  const [trail, setTrail] = useState<Trail>([undefined]);
  const [detail, setDetail] = useState<HandbackDetail>();
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState('');
  const [uncertain, setUncertain] = useState<ScanLookup>();
  const [scanning, setScanning] = useState(false);
  const [scanError, setScanError] = useState('');
  const input = useRef<HTMLInputElement>(null);
  const submitting = useRef(false);
  const [consent, setConsent] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [pending, setPending] = useState<HandbackConfirmation>();
  const [receipt, setReceipt] = useState<HandbackReceipt>();
  const finalRequest = useRef(false);
  const recovery = useRef<HTMLButtonElement>(null);
  const notice = useRef<HTMLDivElement>(null);
  const locked = busy || scanning || !!uncertain || confirming || !!pending;
  useEffect(() => { if (receipt) notice.current?.focus(); }, [receipt]);
  useEffect(() => {
    if (!scanning && !confirming && (uncertain || pending)) recovery.current?.focus();
  }, [scanning, confirming, uncertain, pending]);
  const generation = useRef(0);
  const heading = useRef<HTMLHeadingElement>(null);
  const selected = useRef<HTMLButtonElement | null>(null);
  const refresh = useRef<HTMLButtonElement>(null);
  const returnTo = useRef('');
  useEffect(() => {
    if (!busy && returnTo.current) {
      (selected.current ?? refresh.current)?.focus();
      returnTo.current = '';
    }
  }, [busy, page]);
  useEffect(() => () => { generation.current++; }, []);
  const selection = detail?.summary.confirmation;
  useEffect(() => { if (selection) heading.current?.focus(); }, [selection]);
  useEffect(() => {
    if (!scanning && !uncertain && submitting.current) {
      submitting.current = false;
      if (detail) (input.current ?? heading.current)?.focus();
    }
  }, [detail, scanning, uncertain]);

  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    readStations,
    code => {
      if (outstanding) {
        const { command, site } = outstanding;
        setSite(site);
        if ('parcel' in command) {
          setUncertain(command);
          setScanError(scanUnknown);
        } else {
          setPending(command);
          setScanError(receiptUnknown);
        }
        setBusy(false);
      } else if (code) void load(code);
      else setBusy(false);
    },
    reason => {
      clearSites();
      setBusy(false);
      if (denied(reason)) outstanding = undefined;
      setError(denied(reason) ? 'Không còn quyền tra cứu tại trạm này. Tải lại danh sách trạm.'
        : 'Chưa tải được danh sách trạm. Kiểm tra kết nối rồi thử lại.');
    },
  );

  function fail(reason: unknown, deniedSite: string) {
    setConsent(false);
    setReceipt(undefined);
    setPage(undefined);
    setDetail(undefined);
    setTrail([undefined]);
    if (reason instanceof CustomerApiError && (reason.status === 403 || reason.code === 'AUTHORITY_REQUIRED')) {
      clearSites();
      setError('Bạn không có quyền nhận lại kiện tại trạm này. Chọn trạm khác hoặc kiểm tra lại quyền.');
      retrySites(deniedSite);
    } else if (reason instanceof CustomerApiError && reason.status === 404) {
      setError('Hồ sơ không còn trong danh sách chờ. Tải lại danh sách để kiểm tra.');
    } else {
      setError('Chưa xác minh được dữ liệu trả kiện. Tải lại danh sách để kiểm tra.');
    }
  }

  async function load(code: string, history: Trail = [undefined]) {
    const current = ++generation.current;
    setBusy(true);
    setConsent(false);
    setReceipt(undefined);
    setPage(undefined);
    setDetail(undefined);
    setError('');
    try {
      const result = await operationsClient.listHandbacks(code, history.at(-1));
      if (generation.current !== current) return;
      setPage(result);
      setTrail(history);
    } catch (reason) {
      if (generation.current === current) fail(reason, code);
    } finally {
      if (generation.current === current) setBusy(false);
    }
  }

  async function inspect(item: HandbackSummary, source: HTMLButtonElement) {
    if (!page || locked) return;
    setScanError('');
    const current = ++generation.current;
    setConsent(false);
    setReceipt(undefined);
    selected.current = source;
    setBusy(true);
    setDetail(undefined);
    try {
      const result = await operationsClient.readHandback(site, page.stationVersion, item);
      if (generation.current === current) setDetail(result);
    } catch (reason) {
      if (generation.current === current) fail(reason, site);
    } finally {
      if (generation.current === current) setBusy(false);
    }
  }

  function closeDetail() {
    if (!detail || locked) return;
    setDetail(undefined);
    if (page) selected.current?.focus();
    else {
      // A restored scan has no cached queue. Refetch it before returning focus.
      returnTo.current = detail.summary.confirmation;
      void load(site);
    }
  }

  async function recordScan() {
    const summary = uncertain?.summary ?? detail?.summary;
    if (!summary || busy || scanning || submitting.current) return;
    let command: HandbackScan;
    try {
      if (uncertain) {
        const { parcel, operator, station, key, stationVersion, confirmation, shipment } = uncertain;
        command = { parcel, operator, station, key, stationVersion, confirmation, shipment,
          label: 'AP-P-' + parcel.replaceAll('-', '') };
      } else if (detail) {
        command = operationsClient.prepareHandbackScan(site, detail, input.current?.value ?? '');
      } else return;
    } catch (reason) {
      if (reason instanceof CustomerApiError && reason.code === 'AUTHORITY_REQUIRED') return fail(reason, site);
      setScanError('Mã không khớp với kiện chưa quét trong lô. Kiểm tra lại nhãn.');
      input.current?.select();
      return;
    }
    const current = ++generation.current;
    submitting.current = true;
    setScanning(true);
    setScanError('');
    if (input.current) input.current.value = '';
    const { parcel, operator, station, key, stationVersion, confirmation, shipment } = command;
    const lookup = { parcel, operator, station, key, stationVersion, confirmation, shipment, summary };
    try {
      const receipt = await track(site, lookup, operationsClient.handbackScan(site, command, uncertain ? 'recovery' : 'scans'));
      if (current !== generation.current) return;
      const fresh = await operationsClient.readHandback(site, stationVersion, summary);
      if (current !== generation.current) return;
      if (!fresh.parcels.some(p => p.parcel === command.parcel && p.scan === receipt))
        throw new CustomerApiError('RESPONSE_INVALID');
      forget(key);
      setUncertain(undefined);
      setDetail(fresh);
    } catch (reason) {
      if (denied(reason)) forget(key);
      if (current !== generation.current) return;
      if (denied(reason) || (uncertain && reason instanceof CustomerApiError && reason.status === 404)) {
        forget(key);
        setUncertain(undefined);
        fail(reason, site);
        if (!denied(reason)) setError('Chưa tìm thấy biên nhận quét. Tải lại danh sách và đối chiếu kiện trước khi quét tiếp.');
      } else {
        submitting.current = false;
        setUncertain(lookup);
        setScanError(scanUnknown);
      }
    } finally {
      if (current === generation.current) setScanning(false);
    }
  }

  async function confirmReceipt() {
    if ((!detail && !pending) || finalRequest.current || busy || scanning || uncertain || (!pending && !consent)) return;
    const current = ++generation.current;
    finalRequest.current = true;
    setConfirming(true);
    setScanError('');
    let command = pending;
    try {
      if (!command && detail) command = operationsClient.prepareHandbackConfirmation(site, detail, consent);
      if (!command) return;
      const result = await track(site, command, operationsClient.handbackConfirmation(site, command, pending ? 'recovery' : 'confirm'));
      if (current !== generation.current) return;
      forget(command.key);
      setPending(undefined);
      setConsent(false);
      setDetail(undefined);
      setPage(undefined);
      setTrail([undefined]);
      setReceipt(result);
    } catch (reason) {
      if (current !== generation.current) return;
      if (!command || denied(reason)) {
        setPending(undefined);
        fail(reason, site);
      } else {
        setPending(command);
        setScanError(receiptUnknown);
      }
    } finally {
      finalRequest.current = false;
      if (current === generation.current) setConfirming(false);
    }
  }

  const scanned = detail?.parcels.filter(p => p.scan !== null).length;
  const next = page?.next;
  return <section className="si-page sm-page st-page hb-page" aria-labelledby="handback-title">
    <header>
      <h1 id="handback-title">Nhận lại kiện giao chưa thành công</h1>
      <p>Đối chiếu các lô nhân viên giao hàng đã xác nhận trả về trạm.</p>
    </header>
    <div className="si-filters">
      <label>Trạm nhận<select value={site} disabled={locked || !sites.length}
        onChange={event => { setSite(event.target.value); void load(event.target.value); }}>
        <option value="" disabled>Chọn trạm</option>
        {sites.map(s => <option key={s.code}>{s.code}</option>)}
      </select></label>
      <button type="button" ref={refresh} disabled={locked} onClick={() => {
        if (site) void load(site);
        else { setBusy(true); setError(''); retrySites(); }
      }}>{site ? 'Tải lại danh sách' : 'Tải lại trạm'}</button>
    </div>
    {busy && <p role="status">Đang kiểm tra dữ liệu trả kiện…</p>}
    {error && <p role="alert">{error}</p>}
    {!detail && (pending || uncertain) && <div className="hb-receipt">
      <p id="handback-recovery" role="alert">{scanError}</p>
      <button ref={recovery} aria-describedby="handback-recovery" disabled={scanning || confirming || busy}
        onClick={() => void (pending ? confirmReceipt() : recordScan())}>
        {pending ? 'Tra lại biên nhận trạm' : 'Tra lại biên nhận quét'}
      </button>
    </div>}
    {receipt && <div className="hb-receipt" tabIndex={-1} ref={notice} role="status">
      <strong>Trạm {site} đã nhận đủ {receipt.count} kiện.</strong>
      <p>Mã biên nhận <code>{receipt.receipt}</code></p>
      <button onClick={() => void load(site)}>Xem các lô còn chờ</button>
    </div>}
    {!busy && !error && !sites.length && <p role="status">Chưa có trạm nhận nào trong phạm vi của bạn.</p>}
    {page && <>
      <div className="si-results"><h2>Chờ nhận tại {site}</h2><span>{page.items.length} hồ sơ trên trang</span></div>
      {!page.items.length ? <p role="status">{trail.length === 1 ? 'Không có hồ sơ chờ nhận tại trạm này.' : 'Không còn hồ sơ trên trang này.'}</p>
        : <div className="si-table" role="region" aria-label="Hồ sơ trả kiện" tabIndex={0}>
          <table><thead><tr><th scope="col">Mã lô</th><th scope="col">Xác nhận trả</th>
            <th scope="col">Số kiện</th><th scope="col">Thao tác</th></tr></thead>
            <tbody>{page.items.map(item => <tr key={item.confirmation} aria-current={detail?.summary.confirmation === item.confirmation || undefined}>
              <th scope="row"><code>{item.shipment}</code></th><td>{stamp(item.confirmedAt)}<br /><code>{item.confirmation}</code></td>
              <td>{item.count}</td><td><button type="button" disabled={locked} aria-label={'Xem kiện của lô ' + item.shipment}
                ref={node => { if (node && returnTo.current === item.confirmation) selected.current = node; }}
                onClick={event => void inspect(item, event.currentTarget)}>Xem kiện</button></td>
            </tr>)}</tbody>
          </table>
        </div>}
      {(trail.length > 1 || next) && <nav className="si-pager" aria-label="Trang hồ sơ trả kiện">
        <button disabled={locked || trail.length < 2} onClick={() => void load(site, trail.slice(0, -1))}>Trang trước</button>
        <span>Trang {trail.length}</span>
        <button disabled={locked || !next} onClick={() => next && void load(site, [...trail, next])}>Trang sau</button>
      </nav>}
    </>}
    {detail && <section className="si-detail" aria-labelledby="handback-detail">
      <div className="si-results"><h2 id="handback-detail" ref={heading} tabIndex={-1}>Kiện trong lô</h2>
        <button disabled={locked} onClick={closeDetail}>Đóng chi tiết</button></div>
      <p>Mã lô <code>{detail.summary.shipment}</code></p>
      <p>Mã xác nhận của nhân viên giao hàng <code>{detail.summary.confirmation}</code></p>
      <p role="status">Bạn đã quét {scanned}/{detail.summary.count} kiện. {!pending && !confirming && 'Lô vẫn do nhân viên giao hàng giữ đến khi trạm xác nhận nhận đủ.'}</p>
      {scanned !== detail.summary.count && <form className="si-filters" aria-label="Quét kiện trả về"
        onSubmit={event => { event.preventDefault(); void recordScan(); }}>
        {!uncertain && <label>Mã vạch trên kiện
          <input ref={input} required disabled={busy || scanning} autoComplete="off" spellCheck={false}
            autoCapitalize="off" placeholder="Quét nhãn AP-P-…" aria-invalid={!!scanError}
            aria-describedby={scanError ? 'handback-scan-error' : undefined} />
        </label>}
        <button type="submit" ref={recovery} disabled={busy || scanning}
          aria-describedby={uncertain && scanError ? 'handback-scan-error' : undefined}>
          {scanning ? 'Đang đối chiếu…' : uncertain ? 'Tra lại biên nhận quét' : 'Ghi nhận lượt quét'}
        </button>
      </form>}
      {!pending && scanError && <p id="handback-scan-error" role="alert">{scanError}</p>}
      <div className="si-table hb-parcels" role="region" aria-label="Kiện và lượt quét của bạn" tabIndex={0}>
        <table><thead><tr><th scope="col">Mã kiện</th><th scope="col">Lượt quét của bạn</th></tr></thead>
          <tbody>{detail.parcels.map(item => <tr key={item.parcel}>
            <th scope="row"><code>{item.parcel}</code></th><td>{item.scannedAt ? stamp(item.scannedAt) : 'Chưa quét'}</td>
          </tr>)}</tbody>
        </table>
      </div>
      {scanned === detail.summary.count && <form className="hb-confirm" aria-label="Xác nhận nhận hàng tại trạm"
        onSubmit={event => { event.preventDefault(); void confirmReceipt(); }}>
        {!pending && <label><input type="checkbox" checked={consent} disabled={confirming} required
          onChange={event => setConsent(event.target.checked)} />
          Tôi đã đối chiếu và nhận đủ {detail.summary.count} kiện của lô này tại trạm {site}.
        </label>}
        {pending && scanError && <p id="handback-confirm-error" role="alert">{scanError}</p>}
        <button type="submit" ref={recovery} disabled={confirming || (!pending && !consent)}
          aria-describedby={pending && scanError ? 'handback-confirm-error' : undefined}>
          {confirming ? 'Đang kiểm tra biên nhận…' : pending ? 'Tra lại biên nhận trạm' : 'Xác nhận nhận đủ kiện'}
        </button>
      </form>}
    </section>}
  </section>;
}

import { initialSite, linkedRecord } from './operations-access';
import { useLocation } from 'react-router-dom';
import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { CustomerApiError } from './client';
import { operationsClient } from './operations-client';
import { assignmentUuid } from './delivery-assignments';
import type { CourierPage, OpenPickup, PickupPage, PickupStation, PoolCursor, Recovery } from './pickup-dispatch';
import { pickupLookup } from './pickup-dispatch';
import { dismissPickupCommand, leavePickupDispatch, lookupPickup, restorePickupReceipt, sendPickup, usePickupCommand } from './pickup-command';
import './station-inventory.css';
import './station-pickup-dispatch.css';

type Filters = { station: PickupStation; date: string; requestId: string; cursors: (PoolCursor | undefined)[] };
type Outcome = { page: PickupPage } | { error: string };
const searchEnabled = import.meta.env.VITE_PICKUP_REQUEST_SEARCH === '1';

function failure(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 401 || error.code === 'SESSION_INVALID') return 'Phiên đã hết hạn. Hãy đăng nhập lại.';
    if (error.status === 403 || error.code === 'AUTHORITY_REQUIRED') return 'Bạn không có quyền xem yêu cầu lấy hàng tại trạm này.';
    if (error.status === 400) return 'Kiểm tra trạm, ngày lấy hàng và mã yêu cầu rồi thử lại.';
  }
  return 'Chưa tải được danh sách. Hãy thử lại để xem dữ liệu mới nhất.';
}

function WindowTime({ row }: { row: Pick<OpenPickup, 'start' | 'end' | 'zone'> }) {
  const date = new Intl.DateTimeFormat('vi-VN', { timeZone: row.zone, day: '2-digit', month: '2-digit', year: 'numeric' });
  const time = new Intl.DateTimeFormat('vi-VN', { timeZone: row.zone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
  const start = new Date(row.start), end = new Date(row.end);
  return <><strong><time dateTime={row.start}>{time.format(start)}</time> – <time dateTime={row.end}>{time.format(end)}</time></strong>
    <span>{date.format(start)}{date.format(start) !== date.format(end) && ' – ' + date.format(end)}</span></>;
}

type Previous = Extract<ReturnType<typeof usePickupCommand>, { state: 'confirmed' }>;
const validReason = (text: string) => !!text && [...text].length <= 250 && !/[\p{Cc}\p{Cs}]/u.test(text);
const changesEnabled = import.meta.env.VITE_PICKUP_REASSIGNMENT === '1';

function ReceiptLookup({ station }: { station: PickupStation }) {
  const [reference, setReference] = useState('');
  const [reason, setReason] = useState('');
  const change = /^(REVOKE|REASSIGN)\//.test(reference);
  const enabled = !change || changesEnabled && (!reference.startsWith('REVOKE/') || operationsClient.getSnapshot().subject?.environment === 'TEST');
  const attempt = enabled && pickupLookup(station, reference, reason.trim());
  return <details className="pd-lookup" onToggle={event => {
    if (!event.currentTarget.open) { setReference(''); setReason(''); }
  }}>
    <summary>Tra biên nhận phân công</summary>
    <form className="pd-reason" onSubmit={event => { event.preventDefault(); if (attempt) void lookupPickup(station, attempt); }}>
      <label htmlFor="pickup-lookup">Mã tra cứu đã giữ từ lần gửi trước</label>
      <input id="pickup-lookup" autoComplete="off" spellCheck={false} value={reference} maxLength={320}
        onChange={event => { setReference(event.target.value.trim()); setReason(''); }} />
      {change && enabled && <>
        <label htmlFor="pickup-original-reason">Lý do gốc</label>
        <input id="pickup-original-reason" autoComplete="off" value={reason} onChange={event => setReason(event.target.value)} />
      </>}
      {!enabled ? <span role="alert">Thao tác này chưa được bật trong phiên hiện tại.</span>
        : reference && !attempt && (!change || reason) ? <span role="alert">Kiểm tra mã tra cứu, trạm lấy hàng và lý do gốc.</span> : null}
      <button className="ap-secondary" disabled={!attempt}>Tra biên nhận</button>
    </form>
  </details>;
}

function RevokePickup({ previous, back }: { previous: Previous; back: () => void }) {
  const { actor, station, receipt, attempt } = previous;
  const [reason, setReason] = useState('');
  const title = useRef<HTMLHeadingElement>(null);
  useEffect(() => { title.current?.focus(); }, []);
  const explanation = reason.trim();
  const valid = validReason(explanation);
  return <div className="pd-choice">
    <h2 ref={title} tabIndex={-1}>Thu hồi phân công lấy hàng</h2>
    <p>{station.name} · {receipt.parcelCount} kiện · Phiên bản {receipt.assignmentVersion}</p>
    <div className="pd-summary">
      <div>Mã phân công<code>{receipt.assignmentId}</code></div>
      <div>Mã nhân viên<code>{attempt.selection.courierId}</code></div>
    </div>
    <p>Chỉ thu hồi khi nhân viên chưa bắt đầu xử lý. Yêu cầu sẽ trở về danh sách chờ phân công và giữ nguyên lịch lấy hàng.</p>
    <div className="pd-reason">
      <label htmlFor="pickup-revoke-reason">Lý do thu hồi</label>
      <input id="pickup-revoke-reason" required autoComplete="off" value={reason} onChange={e => setReason(e.target.value)}
        aria-invalid={!!reason && !valid} aria-describedby="pickup-revoke-hint" />
      <span id="pickup-revoke-hint">Nhập 1–250 ký tự, không ghi thông tin khách hàng. {[...explanation].length}/250</span>
    </div>
    <div className="pd-actions">
      <button className="ap-secondary" onClick={back}>Về biên nhận</button>
      <button className="ap-primary" disabled={!valid} onClick={() => {
        if (!valid || !operationsClient.canAct(station.code, 'PICKUP_ASSIGNMENT_WRITE')) return;
        void sendPickup({ actor, station, attempt: { ...attempt, selection: {
          ...attempt.selection, operationKey: crypto.randomUUID(), replacement: { revoke: true, reason: explanation,
            previousAssignmentId: receipt.assignmentId, previousAssignmentVersion: receipt.assignmentVersion },
        } } }, 'POST', previous);
      }}>Xác nhận thu hồi</button>
    </div>
  </div>;
}
type ReplacementRow = Pick<OpenPickup, 'requestId' | 'requestVersion' | 'parcelCount' | 'end'>;
function ChooseCourier({ station, row, back, previous }: {
  station: PickupStation; row: OpenPickup | ReplacementRow; back: () => void; previous?: Previous;
}) {
  const actor = useSyncExternalStore(operationsClient.subscribe, operationsClient.getSnapshot).subject?.accountId;
  const [history, setHistory] = useState<(string | undefined)[]>([undefined]);
  const [result, setResult] = useState<CourierPage | string>();
  const [selected, select] = useState('');
  const [reason, setReason] = useState('');
  const title = useRef<HTMLHeadingElement>(null);
  const { requestId, requestVersion } = row;
  useEffect(() => {
    let live = true;
    title.current?.focus();
    void Promise.resolve().then(() => live && actor ? operationsClient.pickupDispatch.candidates({
      station, requestId, requestVersion, limit: 8, after: history.at(-1),
      previous: previous && { ...previous.receipt, courierId: previous.attempt.selection.courierId },
    }, actor) : undefined).then(page => { if (live && page) setResult(page); }).catch(error => {
      if (!live) return;
      const status = error instanceof CustomerApiError ? error.status : undefined;
      setResult(status === 403 ? 'Bạn không có quyền phân công tại trạm này.'
        : status === 412 || status === 404 ? previous ? 'Phân công đã thay đổi hoặc nhân viên đã bắt đầu lấy hàng.'
          : 'Yêu cầu đã thay đổi hoặc không còn chờ phân công.'
        : 'Chưa kiểm tra được lịch và quyền của nhân viên. Hãy tải lại danh sách yêu cầu.');
    });
    return () => { live = false; };
  }, [actor, station, requestId, requestVersion, history, previous]);
  function move(next: typeof history) {
    setResult(undefined);
    select('');
    setHistory(next);
  }
  const page = typeof result === 'string' ? undefined : result;
  const courier = page?.items.find(person => person.id === selected);
  const explanation = reason.trim();
  const valid = !previous || validReason(explanation);
  function confirm() {
    if (!actor || !courier || !valid) return;
    void sendPickup({ actor, station, attempt: { parcelCount: row.parcelCount, end: row.end,
      selection: { stationId: station.id, stationVersion: station.version, requestId, requestVersion,
        courierId: courier.id, operationKey: crypto.randomUUID(), replacement: previous && {
          previousAssignmentId: previous.receipt.assignmentId, previousAssignmentVersion: previous.receipt.assignmentVersion,
          reason: explanation,
        } } } }, 'POST', previous);
  }
  return <div className="pd-choice pd-assign">
    <h2 ref={title} tabIndex={-1}>{previous ? 'Đổi nhân viên lấy hàng' : 'Chọn nhân viên lấy hàng'}</h2>
    {!result && <p role="status">Đang kiểm tra lịch và số lượt còn nhận…</p>}
    {typeof result === 'string' && <p role="alert">{result}</p>}
    {page && <>
      <aside aria-label="Yêu cầu lấy hàng" className="pd-task">
      {'locality' in row ? <div className="pd-summary"><div><strong>{row.locality} · {row.administrativeArea}</strong>
        <span>{row.parcelCount} kiện · {station.name}</span></div><div><WindowTime row={row} /></div></div>
        : <div className="pd-summary"><div><strong>{station.name} · {row.parcelCount} kiện</strong>
          <span>Đổi toàn bộ yêu cầu trước khi quét kiện đầu tiên.</span></div>
          <div>Mã phân công hiện tại<code>{previous?.receipt.assignmentId}</code></div></div>}
      <p>Mã yêu cầu <code>{row.requestId}</code></p>
      </aside>
      <div className="pd-couriers">
      {(page.nextAfter || history.length > 1) && <p>Danh sách chia nhiều trang nên chưa so sánh được số lượt còn nhận.</p>}
      {page.items.length ? <fieldset><legend>Nhân viên còn suất trong khung giờ này</legend>
        {page.items.map(person => <label key={person.id} data-suggested={person.id === page.recommendedCourierId}>
          <input type="radio" name="pickup-courier" checked={selected === person.id} onChange={() => select(person.id)} />
          <span><strong>{person.displayName}</strong><code>{person.id}</code>
            {person.id === page.recommendedCourierId && <small>Đề xuất · Còn nhiều lượt nhận nhất trong khung giờ này</small>}
          </span></label>)}
      </fieldset> : <p role="status">{history.length > 1 ? 'Không còn nhân viên ở trang này.' : 'Chưa có nhân viên phù hợp trong khung giờ này.'}</p>}
      {previous && !!page.items.length && <div className="pd-reason">
        <label htmlFor="pickup-change-reason">Lý do đổi nhân viên</label>
        <input id="pickup-change-reason" required autoComplete="off" value={reason}
          aria-describedby="pickup-change-help" aria-invalid={!!reason && !valid}
          onChange={event => setReason(event.target.value)} />
        <span id="pickup-change-help">Không ghi thông tin khách hàng. {[...explanation].length}/250 ký tự.</span>
        {!!reason && !valid && <p role="alert">Nhập lý do từ 1 đến 250 ký tự trên một dòng.</p>}
      </div>}
      {(page.nextAfter || history.length > 1) && <nav className="si-pager" aria-label="Phân trang nhân viên">
        <button className="ap-secondary" disabled={history.length === 1} onClick={() => move(history.slice(0,-1))}>Trang trước</button>
        <span>Trang {history.length}</span>
        <button className="ap-secondary" disabled={!page.nextAfter} onClick={() => page.nextAfter && move([...history,page.nextAfter])}>Trang sau</button>
      </nav>}
      </div>
    </>}
    <div className="pd-actions">
      <button className="ap-secondary" onClick={back}>{previous ? 'Về biên nhận' : 'Về danh sách'}</button>
      {!!page?.items.length && <button className="ap-primary" disabled={!courier || !valid} onClick={confirm}>
        {previous ? 'Xác nhận đổi nhân viên' : 'Xác nhận phân công'}</button>}
    </div>
  </div>;
}

function Pool({ filters, reload, move }: {
  filters: Filters; reload: () => void; move: (cursors: Filters['cursors']) => void;
}) {
  const [outcome, setOutcome] = useState<Outcome>();
  const [selection, choose] = useState<OpenPickup>();
  const { station, date, requestId, cursors } = filters;
  useEffect(() => {
    let live = true;
    void Promise.resolve().then(() => live ? operationsClient.pickupDispatch.list({
      station, date: date || undefined, requestId: requestId || undefined, after: cursors.at(-1), limit: 15,
    }) : undefined).then(page => { if (live && page) setOutcome({ page }); })
      .catch(error => { if (live) setOutcome({ error: failure(error) }); });
    return () => { live = false; };
  }, [station, date, requestId, cursors]);
  if (!outcome) return <p role="status">Đang kiểm tra yêu cầu tại {station.code}…</p>;
  if ('error' in outcome) return <div role="alert"><p>{outcome.error}</p>
    <button className="ap-secondary" onClick={reload}>Thử lại</button></div>;
  if (selection) return <ChooseCourier station={station} row={selection} back={reload} />;
  const { items, next } = outcome.page;
  const total = items.reduce((sum, item) => sum + item.parcelCount, 0);
  return <>
    <div className="si-results">
      <h2>Chờ phân công</h2>
      <span role="status">{items.length} yêu cầu · {total} kiện trên trang này</span>
    </div>
    {items.length ? <div className="si-table">
      <table aria-label="Yêu cầu chờ phân công">
        <thead><tr><th scope="col">Khung giờ lấy</th><th scope="col">Địa bàn lấy hàng</th>
          <th scope="col">Số kiện</th><th scope="col">Mã yêu cầu</th><th scope="col">Thao tác</th></tr></thead>
        <tbody>{items.map(row => <tr key={row.requestId}>
          <td data-label="Khung giờ"><WindowTime row={row} /></td>
          <td data-label="Địa bàn"><strong>{row.locality}</strong><span>{row.administrativeArea}</span></td>
          <td data-label="Số kiện">{row.parcelCount}</td>
          <td data-label="Mã yêu cầu"><code>{row.requestId}</code></td>
          <td>{operationsClient.canAct(station.code, 'PICKUP_ASSIGNMENT_WRITE') ? <button className="ap-secondary" aria-label={'Phân công yêu cầu ' + row.requestId}
            onClick={() => choose(row)}>Phân công</button> : 'Chỉ xem'}</td>
        </tr>)}</tbody>
      </table>
    </div> : <p className="pd-empty">{next ? 'Trang này không có yêu cầu phù hợp. Xem trang sau để tiếp tục.'
      : cursors.length > 1 ? 'Không còn yêu cầu phù hợp ở cuối danh sách.' : 'Không có yêu cầu chờ phân công theo bộ lọc này.'}</p>}
    {(next || cursors.length > 1) && <nav className="si-pager" aria-label="Phân trang yêu cầu">
      <button className="ap-secondary" disabled={cursors.length === 1} onClick={() => move(cursors.slice(0, -1))}>Trang trước</button>
      <span>Trang {cursors.length}</span>
      <button className="ap-secondary" disabled={!next} onClick={() => next && move([...cursors, next])}>Trang sau</button>
    </nav>}
  </>;
}

function RecoveryQueue({ station, refresh }: { station: PickupStation; refresh: () => void }) {
  const [rows, setRows] = useState<Recovery[]>();
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);
  const [pending, setPending] = useState<{ item: Recovery; key: string }>();
  async function load() {
    setBusy(true);
    setNotice('');
    setRows(undefined);
    try { setRows(await operationsClient.pickupDispatch.recoveries(station)); }
    catch (reason) { setNotice(failure(reason)); }
    finally { setBusy(false); }
  }
  async function confirm(item: Recovery) {
    if (busy || pending && pending.item !== item) return;
    const key = pending?.key ?? crypto.randomUUID();
    setPending({ item, key });
    setBusy(true);
    try {
      await operationsClient.pickupDispatch.confirmRecovery(station, item, key);
      setNotice('Đã đổi lịch. Hãy phân công lại yêu cầu ở khung giờ mới.');
      setRows(undefined);
      setPending(undefined);
      refresh();
    } catch (reason) {
      if (reason instanceof CustomerApiError && [400, 401, 403, 409, 412].includes(reason.status)) {
        setNotice('Không thể đổi lịch. Kiểm tra quyền và tải lại đề xuất còn hiệu lực.');
        setPending(undefined);
        setRows(undefined);
      } else setNotice('Chưa rõ kết quả. Gửi lại đúng yêu cầu để tra biên nhận.');
    } finally { setBusy(false); }
  }
  return <section aria-label="Đổi lịch sau lần lấy hàng không thành công">
    <button className="ap-secondary" disabled={busy || !!pending} onClick={() => void load()}>Xem đề xuất đổi lịch tại trạm</button>
    {busy && <p role="status">Đang kiểm tra lịch…</p>}
    {notice && <p role="status">{notice}</p>}
    {rows && (rows.length ? <>
      <p>Người gửi đã đồng ý giờ mới. Xác nhận sẽ kết thúc phân công cũ và đưa yêu cầu về danh sách chờ phân công.</p>
      <div className="si-table"><table aria-label="Đề xuất đổi lịch lấy hàng">
        <thead><tr><th scope="col">Mã yêu cầu</th><th scope="col">Giờ đề xuất</th><th scope="col">Thao tác</th></tr></thead>
        <tbody>{rows.map(row => <tr key={row.consentId}>
          <td data-label="Mã yêu cầu"><code>{row.requestId}</code></td>
          <td data-label="Giờ đề xuất"><WindowTime row={row} /></td>
          <td><button className="ap-primary" disabled={busy || !!pending && pending.item !== row} onClick={() => void confirm(row)}>
            {pending?.item === row ? 'Gửi lại đúng yêu cầu' : 'Xác nhận đổi lịch'}</button></td>
        </tr>)}</tbody></table></div>
    </> : <p role="status">Không có đề xuất còn hiệu lực.</p>)}
  </section>;
}

function Directory({ retry }: { retry: () => void }) {
  const { state: hint } = useLocation();
  const progress = usePickupCommand();
  const [editing, setEditing] = useState('');
  const [sites, setSites] = useState<PickupStation[]>();
  const [error, setError] = useState('');
  const [filters, setFilters] = useState<Filters>();
  const [revision, setRevision] = useState(0);
  useEffect(() => {
    let live = true;
    void operationsClient.listPickupDispatchStations().then(result => {
      if (!live) return;
      void restorePickupReceipt(result);
      setSites(result);
      const station = result.find(row => row.code === initialSite(result));
      if (station) setFilters({ station, date: '', requestId: searchEnabled ? linkedRecord(hint, station.id) ?? '' : '', cursors: [undefined] });
    }).catch(reason => { if (live) setError(failure(reason)); });
    return () => { live = false; };
  }, [hint]);
  if (error || sites?.length === 0) return <div role={error ? 'alert' : 'status'}>
    <p>{error || 'Tài khoản chưa có trạm lấy hàng khả dụng.'}</p>
    <button onClick={retry} className="ap-secondary">Tải lại danh sách trạm</button></div>;
  if (!sites) return <p role="status">Đang tải danh sách trạm…</p>;
  function update(input: Filters) {
    setRevision(n => n + 1);
    setFilters(input);
  }
  const stationSelector = <label>Trạm lấy hàng<select value={filters?.station.id ?? ''} onChange={event => {
    const station = sites.find(site => site.id === event.target.value);
    if (station) update({ station, date: filters?.date ?? '', requestId: '', cursors: [undefined] });
  }}><option disabled value="">Chọn trạm lấy hàng</option>
    {sites.map(site => <option value={site.id} key={site.id}>{site.name} · {site.code}</option>)}
  </select></label>;
  if (progress) {
    const { state, station } = progress;
    const current = sites.some(s => s.id === station.id && s.version === station.version && s.code === station.code);
    if (!current) return <>
      <p role="alert">Trạm đã thay đổi. Hãy kiểm tra quyền truy cập trước khi đối chiếu phân công.</p>
      <button className="ap-secondary" onClick={retry}>Tải lại danh sách trạm</button>
    </>;
    const allowChange = changesEnabled && operationsClient.canAct(station.code, 'PICKUP_ASSIGNMENT_WRITE');
    const allowRevoke = allowChange && operationsClient.getSnapshot().subject?.environment === 'TEST';
    if (allowRevoke && progress.state === 'confirmed' && editing === 'revoke-' + progress.receipt.assignmentId)
      return <RevokePickup previous={progress} back={() => setEditing('')} />;
    if (allowChange && progress.state === 'confirmed' && editing === progress.receipt.assignmentId) {
      const { selection, end, parcelCount } = progress.attempt;
      return <ChooseCourier station={station} previous={progress} back={() => setEditing('')}
        row={{ requestId: selection.requestId, requestVersion: selection.requestVersion, end, parcelCount }} />;
    }
    return <div className="pd-choice">
      {state === 'confirmed' ? <div role="status"><h2>{progress.receipt.assignmentVersion > 1 ? 'Đã đổi nhân viên lấy hàng' : 'Đã phân công lấy hàng'}</h2>
        <p>{station.name} · {progress.receipt.parcelCount} kiện · {new Date(progress.receipt.assignedAt).toLocaleString('vi-VN')}</p>
        <p>Mã phân công · phiên bản {progress.receipt.assignmentVersion}<code>{progress.receipt.assignmentId}</code></p></div>
        : state === 'revoked' ? <div role="status"><h2>Đã thu hồi phân công lấy hàng</h2>
          <p>{station.name} · {progress.receipt.parcelCount} kiện · {new Date(progress.receipt.revokedAt).toLocaleString('vi-VN')}</p>
          <p>Giữ nguyên lịch lấy hàng. Kiểm tra yêu cầu trong danh sách chờ trước khi phân công lại.<code>{progress.attempt.selection.requestId}</code></p>
          <p>Mã phân công · phiên bản {progress.receipt.assignmentVersion}<code>{progress.receipt.assignmentId}</code></p></div>
        : state === 'rejected' ? <p role="alert">{progress.message}</p>
        : state === 'checking' || state === 'sending' || state === 'locked' || state === 'rechecking' || state === 'looking-up'
          ? <p role="status">{state !== 'sending' ? 'Đang tra biên nhận…'
            : progress.attempt.selection.replacement?.revoke ? 'Đang thu hồi phân công…' : 'Đang gửi phân công…'}</p>
        : <><p role="alert">{state === 'unknown' ? 'Chưa rõ kết quả. Tra biên nhận trước khi gửi lại. Giữ mã tra cứu nếu cần tải lại trang.'
          : operationsClient.canAct(station.code, 'PICKUP_ASSIGNMENT_WRITE') ? 'Chưa tìm thấy biên nhận. Bạn có thể gửi lại đúng yêu cầu ban đầu.' : 'Chưa tìm thấy biên nhận. Quyền phân công tại trạm đã thay đổi.'}</p>
          <div className="pd-actions">
            <button className="ap-secondary" onClick={() => void sendPickup(progress, 'GET')}>Tra biên nhận</button>
            {state === 'absent' && operationsClient.canAct(station.code, 'PICKUP_ASSIGNMENT_WRITE') && <button className="ap-primary" onClick={() => void sendPickup(progress, 'POST')}>Gửi lại yêu cầu</button>}
          </div></>}
      {progress.reference && ['sending', 'confirmed', 'revoked', 'unknown', 'absent'].includes(state) &&
        <details className="pd-lookup" open={state === 'unknown'}>
          <summary>Mã tra cứu sau khi tải lại trang</summary>
          <div className="pd-reason">
            <input aria-label="Mã tra cứu biên nhận" readOnly autoComplete="off" value={progress.reference}
              onFocus={event => event.target.select()} />
            <span>Chọn và sao chép mã để tra lại tại trạm này. Chỉ dùng trong tài khoản của bạn.
              {!progress.reference.startsWith('ASSIGN/') && ' Khi tra lại, nhập đúng lý do gốc.'}</span>
          </div>
        </details>}
      {(state === 'confirmed' || state === 'revoked' || state === 'rejected') && <div className="pd-actions"><button className="ap-secondary" onClick={() => {
        setEditing('');
        dismissPickupCommand(progress);
        update({ station, date: filters?.date ?? '', requestId: filters?.requestId ?? '', cursors: [undefined] });
      }}>Về danh sách</button>
      {state === 'revoked' && searchEnabled && <button className="ap-primary" onClick={() => {
        dismissPickupCommand(progress);
        update({ station, date: '', requestId: progress.attempt.selection.requestId, cursors: [undefined] });
      }}>Tìm lại yêu cầu</button>}
      {state === 'confirmed' && allowChange && <>
        <button className="ap-secondary" onClick={() => setEditing(progress.receipt.assignmentId)}>Đổi nhân viên</button>
        {allowRevoke && <button className="ap-secondary" onClick={() => setEditing('revoke-' + progress.receipt.assignmentId)}>Thu hồi phân công</button>}
      </>}</div>}
    </div>;
  }
  if (!filters) return <div className="pd-filters">{stationSelector}</div>;
  const reset = () => update({ ...filters, cursors: [undefined] });
  const invalidId = !!filters.requestId && !assignmentUuid(filters.requestId);
  return <>
    <div className="pd-filters">
      {stationSelector}
      <label>Ngày lấy hàng<input type="date" value={filters.date}
        onChange={event => update({ ...filters, date: event.target.value, cursors: [undefined] })} /></label>
      {filters.date && <button className="ap-secondary" onClick={() => update({ ...filters, date: '', cursors: [undefined] })}>Xóa ngày</button>}
      {searchEnabled && <label className="pd-request">Mã yêu cầu
        <input type="search" autoComplete="off" spellCheck={false} value={filters.requestId}
          placeholder="Dán mã đầy đủ để tìm" aria-invalid={invalidId} aria-describedby={invalidId ? 'pd-id-hint' : undefined}
          onChange={event => update({ ...filters, requestId: event.target.value.trim().toLowerCase(), cursors: [undefined] })} />
      </label>}
      <button className="ap-primary" disabled={invalidId} onClick={reset}>Làm mới</button>
    </div>
    {operationsClient.canAct(filters.station.code, 'PICKUP_ASSIGNMENT_WRITE') &&
      <ReceiptLookup key={filters.station.id} station={filters.station} />}
    {import.meta.env.VITE_PICKUP_RECOVERY === '1' && operationsClient.canAct(filters.station.code, 'PICKUP_ASSIGNMENT_WRITE') &&
      <RecoveryQueue key={filters.station.id} station={filters.station} refresh={reset} />}
    {invalidId ? <p id="pd-id-hint" role="status">Nhập đủ mã yêu cầu gồm 36 ký tự, kể cả dấu gạch ngang.</p>
      : <Pool key={revision} filters={filters} move={cursors => update({ ...filters, cursors })} reload={reset} />}
  </>;
}

export default function StationPickupDispatch() {
  const [revision, setRevision] = useState(0);
  const [visible, setVisible] = useState(!document.hidden);
  useEffect(() => {
    const hide = () => { leavePickupDispatch(); setVisible(false); setRevision(v => v + 1); };
    const sync = () => { if (document.hidden) hide(); else setVisible(true); };
    document.addEventListener('visibilitychange', sync);
    window.addEventListener('pagehide', hide);
    window.addEventListener('pageshow', sync);
    return () => {
      document.removeEventListener('visibilitychange', sync);
      window.removeEventListener('pagehide', hide);
      window.removeEventListener('pageshow', sync);
      leavePickupDispatch();
    };
  }, []);
  return <section className="si-page pd-list ap-panel" aria-labelledby="pd-title">
    <header><h1 id="pd-title">Điều phối lấy hàng</h1>
      <p>{searchEnabled ? 'Tìm theo mã hoặc lọc theo ngày lấy hàng.' : 'Chọn trạm và ngày để xem yêu cầu.'} Khung giờ tính theo giờ địa phương của trạm.</p>
    </header>
    {visible && <Directory key={revision} retry={() => setRevision(v => v + 1)} />}
  </section>;
}

import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { CustomerApiError } from './client';
import { operationsClient } from './operations-client';
import type { CourierPage, OpenPickup, PickupPage, PickupStation, PoolCursor } from './pickup-dispatch';
import { dismissPickupCommand, sendPickup, usePickupCommand } from './pickup-command';
import './station-inventory.css';
import './station-pickup-dispatch.css';

type Filters = { station: PickupStation; date: string; cursors: (PoolCursor | undefined)[] };
type Outcome = { page: PickupPage } | { error: string };

function failure(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 401 || error.code === 'SESSION_INVALID') return 'Phiên đã hết hạn. Hãy đăng nhập lại.';
    if (error.status === 403 || error.code === 'AUTHORITY_REQUIRED') return 'Bạn không có quyền xem yêu cầu lấy hàng tại trạm này.';
    if (error.status === 400) return 'Kiểm tra trạm và ngày lấy hàng rồi thử lại.';
  }
  return 'Chưa tải được danh sách. Hãy thử lại để xem dữ liệu mới nhất.';
}

function WindowTime({ row }: { row: OpenPickup }) {
  const date = new Intl.DateTimeFormat('vi-VN', { timeZone: row.zone, day: '2-digit', month: '2-digit', year: 'numeric' });
  const time = new Intl.DateTimeFormat('vi-VN', { timeZone: row.zone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
  const start = new Date(row.start), end = new Date(row.end);
  return <><strong><time dateTime={row.start}>{time.format(start)}</time> – <time dateTime={row.end}>{time.format(end)}</time></strong>
    <span>{date.format(start)}{date.format(start) !== date.format(end) && ' – ' + date.format(end)}</span></>;
}

function ChooseCourier({ station, row, back }: { station: PickupStation; row: OpenPickup; back: () => void }) {
  const actor = useSyncExternalStore(operationsClient.subscribe, operationsClient.getSnapshot).subject?.accountId;
  const [history, setHistory] = useState<(string | undefined)[]>([undefined]);
  const [result, setResult] = useState<CourierPage | string>();
  const [selected, select] = useState('');
  const title = useRef<HTMLHeadingElement>(null);
  const { requestId, requestVersion } = row;
  useEffect(() => {
    let live = true;
    title.current?.focus();
    void Promise.resolve().then(() => live && actor ? operationsClient.pickupDispatch.candidates({
      station, requestId, requestVersion, limit: 8, after: history.at(-1),
    }, actor) : undefined).then(page => { if (live && page) setResult(page); }).catch(error => {
      if (!live) return;
      const status = error instanceof CustomerApiError ? error.status : undefined;
      setResult(status === 403 ? 'Bạn không có quyền phân công tại trạm này.'
        : status === 412 || status === 404 ? 'Yêu cầu đã thay đổi hoặc không còn chờ phân công.'
        : 'Chưa kiểm tra được lịch và quyền của nhân viên. Hãy tải lại danh sách yêu cầu.');
    });
    return () => { live = false; };
  }, [actor, station, requestId, requestVersion, history]);
  function move(next: typeof history) {
    setResult(undefined);
    select('');
    setHistory(next);
  }
  const page = typeof result === 'string' ? undefined : result;
  const courier = page?.items.find(person => person.id === selected);
  function confirm() {
    if (!actor || !courier) return;
    void sendPickup({ actor, station, attempt: { parcelCount: row.parcelCount, end: row.end,
      selection: { stationId: station.id, stationVersion: station.version, requestId, requestVersion,
        courierId: courier.id, operationKey: crypto.randomUUID() } } }, 'POST');
  }
  return <div className="pd-choice">
    <h2 ref={title} tabIndex={-1}>Chọn nhân viên lấy hàng</h2>
    {!result && <p role="status">Đang kiểm tra lịch và số lượt còn nhận…</p>}
    {typeof result === 'string' && <p role="alert">{result}</p>}
    {page && <>
      <div className="pd-summary"><div><strong>{row.locality} · {row.administrativeArea}</strong>
        <span>{row.parcelCount} kiện · {station.name}</span></div><div><WindowTime row={row} /></div></div>
      <p>Mã yêu cầu <code>{row.requestId}</code></p>
      {page.items.length ? <fieldset><legend>Nhân viên còn suất trong khung giờ này</legend>
        {page.items.map(person => <label key={person.id}>
          <input type="radio" name="pickup-courier" checked={selected === person.id} onChange={() => select(person.id)} />
          <span><strong>{person.displayName}</strong><code>{person.id}</code></span></label>)}
      </fieldset> : <p role="status">{history.length > 1 ? 'Không còn nhân viên ở trang này.' : 'Chưa có nhân viên phù hợp trong khung giờ này.'}</p>}
      {(page.nextAfter || history.length > 1) && <nav className="si-pager" aria-label="Phân trang nhân viên">
        <button className="ap-secondary" disabled={history.length === 1} onClick={() => move(history.slice(0,-1))}>Trang trước</button>
        <span>Trang {history.length}</span>
        <button className="ap-secondary" disabled={!page.nextAfter} onClick={() => page.nextAfter && move([...history,page.nextAfter])}>Trang sau</button>
      </nav>}
    </>}
    <div className="pd-actions">
      <button className="ap-secondary" onClick={back}>Về danh sách</button>
      {!!page?.items.length && <button className="ap-primary" disabled={!courier} onClick={confirm}>Xác nhận phân công</button>}
    </div>
  </div>;
}

function Pool({ filters, reload, move }: {
  filters: Filters; reload: () => void; move: (cursors: Filters['cursors']) => void;
}) {
  const [outcome, setOutcome] = useState<Outcome>();
  const [selection, choose] = useState<OpenPickup>();
  const { station, date, cursors } = filters;
  useEffect(() => {
    let live = true;
    void Promise.resolve().then(() => live ? operationsClient.pickupDispatch.list({
      station, date: date || undefined, after: cursors.at(-1), limit: 15,
    }) : undefined).then(page => { if (live && page) setOutcome({ page }); })
      .catch(error => { if (live) setOutcome({ error: failure(error) }); });
    return () => { live = false; };
  }, [station, date, cursors]);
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
          <td><button className="ap-secondary" aria-label={'Phân công yêu cầu ' + row.requestId}
            onClick={() => choose(row)}>Phân công</button></td>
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

function Directory({ retry }: { retry: () => void }) {
  const progress = usePickupCommand();
  const [sites, setSites] = useState<PickupStation[]>();
  const [error, setError] = useState('');
  const [filters, setFilters] = useState<Filters>();
  const [revision, setRevision] = useState(0);
  useEffect(() => {
    let live = true;
    void operationsClient.listPickupDispatchStations().then(result => {
      if (!live) return;
      setSites(result);
      if (result.length) setFilters({ station: result[0], date: '', cursors: [undefined] });
    }).catch(reason => { if (live) setError(failure(reason)); });
    return () => { live = false; };
  }, []);
  if (error || sites?.length === 0) return <div role={error ? 'alert' : 'status'}>
    <p>{error || 'Tài khoản chưa có trạm lấy hàng khả dụng.'}</p>
    <button onClick={retry} className="ap-secondary">Tải lại danh sách trạm</button></div>;
  if (!filters || !sites) return <p role="status">Đang tải danh sách trạm…</p>;
  function update(input: Filters) {
    setRevision(n => n + 1);
    setFilters(input);
  }
  const reset = () => update({ ...filters, cursors: [undefined] });
  if (progress) {
    const { state, station } = progress;
    const current = sites.some(s => s.id === station.id && s.version === station.version && s.code === station.code);
    if (!current) return <p role="alert">Trạm đã thay đổi. Hãy kiểm tra quyền truy cập trước khi đối chiếu phân công.</p>;
    return <div className="pd-choice">
      {state === 'confirmed' ? <div role="status"><h2>Đã phân công lấy hàng</h2>
        <p>{station.name} · {progress.receipt.parcelCount} kiện · {new Date(progress.receipt.assignedAt).toLocaleString('vi-VN')}</p>
        <p>Mã phân công <code>{progress.receipt.assignmentId}</code></p></div>
        : state === 'rejected' ? <p role="alert">{progress.message}</p>
        : state === 'checking' || state === 'sending' ? <p role="status">{state === 'sending' ? 'Đang gửi phân công…' : 'Đang tra biên nhận…'}</p>
        : <><p role="alert">{state === 'unknown' ? 'Chưa rõ kết quả. Tra biên nhận trước khi gửi lại.'
          : 'Chưa tìm thấy biên nhận. Bạn có thể gửi lại đúng yêu cầu ban đầu.'}</p>
          <div className="pd-actions">
            <button className="ap-secondary" onClick={() => void sendPickup(progress, 'GET')}>Tra biên nhận</button>
            {state === 'absent' && <button className="ap-primary" onClick={() => void sendPickup(progress, 'POST')}>Gửi lại yêu cầu</button>}
          </div></>}
      {(state === 'confirmed' || state === 'rejected') && <button className="ap-secondary" onClick={() => {
        dismissPickupCommand(progress);
        reset();
      }}>Về danh sách</button>}
    </div>;
  }
  return <>
    <div className="pd-filters">
      <label>Trạm lấy hàng<select value={filters.station.id} onChange={event => {
        const station = sites.find(site => site.id === event.target.value);
        if (station) update({ ...filters, station, cursors: [undefined] });
      }}>{sites.map(site => <option value={site.id} key={site.id}>{site.name} · {site.code}</option>)}</select></label>
      <label>Ngày lấy hàng<input type="date" value={filters.date}
        onChange={event => update({ ...filters, date: event.target.value, cursors: [undefined] })} /></label>
      {filters.date && <button className="ap-secondary" onClick={() => update({ ...filters, date: '', cursors: [undefined] })}>Xóa ngày</button>}
      <button className="ap-primary" onClick={reset}>Làm mới</button>
    </div>
    <Pool key={revision} filters={filters} move={cursors => update({ ...filters, cursors })} reload={reset} />
  </>;
}

export default function StationPickupDispatch() {
  const [revision, setRevision] = useState(0);
  const [visible, setVisible] = useState(!document.hidden);
  useEffect(() => {
    const hide = () => { setVisible(false); setRevision(v => v + 1); };
    const sync = () => { if (document.hidden) hide(); else setVisible(true); };
    document.addEventListener('visibilitychange', sync);
    window.addEventListener('pagehide', hide);
    window.addEventListener('pageshow', sync);
    return () => {
      document.removeEventListener('visibilitychange', sync);
      window.removeEventListener('pagehide', hide);
      window.removeEventListener('pageshow', sync);
    };
  }, []);
  return <section className="si-page pd-list ap-panel" aria-labelledby="pd-title">
    <header><h1 id="pd-title">Điều phối lấy hàng</h1>
      <p>Chọn trạm và ngày để xem yêu cầu. Khung giờ tính theo giờ địa phương của trạm.</p>
    </header>
    {visible && <Directory key={revision} retry={() => setRevision(v => v + 1)} />}
  </section>;
}

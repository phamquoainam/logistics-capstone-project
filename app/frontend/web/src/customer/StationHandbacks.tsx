import { useEffect, useRef, useState } from 'react';
import { CustomerApiError } from './client';
import { operationsClient } from './operations-client';
import { useLinehaulSites } from './useLinehaulSites';
import type { HandbackCursor, HandbackDetail, HandbackPage, HandbackSummary } from './station-handback';
import './station-inventory.css';
import './station-manifest.css';
import './station-transfers.css';
import './station-handback.css';

const localTime = new Intl.DateTimeFormat('vi-VN', {
  timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'medium',
});
function stamp(time: string) { return <time dateTime={time}>{localTime.format(new Date(time))}</time>; }
type Trail = (HandbackCursor | undefined)[];

export default function StationHandbacks() {
  const [page, setPage] = useState<HandbackPage>();
  const [trail, setTrail] = useState<Trail>([undefined]);
  const [detail, setDetail] = useState<HandbackDetail>();
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState('');
  const generation = useRef(0);
  const heading = useRef<HTMLHeadingElement>(null);
  const selected = useRef<HTMLButtonElement | null>(null);
  useEffect(() => () => { generation.current++; }, []);
  useEffect(() => { if (detail) heading.current?.focus(); }, [detail]);

  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    operationsClient.listAssignmentSites,
    code => {
      if (code) void load(code);
      else setBusy(false);
    },
    () => {
      clearSites();
      setBusy(false);
      setError('Chưa tải được danh sách trạm. Kiểm tra kết nối rồi thử lại.');
    },
  );

  function fail(reason: unknown, deniedSite: string) {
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
    if (!page || busy) return;
    const current = ++generation.current;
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

  const scanned = detail?.parcels.filter(p => p.scan !== null).length;
  const next = page?.next;
  return <section className="si-page sm-page st-page hb-page" aria-labelledby="handback-title">
    <header>
      <h1 id="handback-title">Nhận lại kiện giao chưa thành công</h1>
      <p>Đối chiếu các lô nhân viên giao hàng đã xác nhận trả về trạm.</p>
    </header>
    <div className="si-filters">
      <label>Trạm nhận<select value={site} disabled={busy || !sites.length}
        onChange={event => { setSite(event.target.value); void load(event.target.value); }}>
        <option value="" disabled>Chọn trạm</option>
        {sites.map(s => <option key={s.code}>{s.code}</option>)}
      </select></label>
      <button type="button" disabled={busy} onClick={() => {
        if (site) void load(site);
        else { setBusy(true); setError(''); retrySites(); }
      }}>{site ? 'Tải lại danh sách' : 'Tải lại trạm'}</button>
    </div>
    {busy && <p role="status">Đang kiểm tra dữ liệu trả kiện…</p>}
    {error && <p role="alert">{error}</p>}
    {!busy && !error && !sites.length && <p role="status">Chưa có trạm nhận nào trong phạm vi của bạn.</p>}
    {page && <>
      <div className="si-results"><h2>Chờ nhận tại {site}</h2><span>{page.items.length} hồ sơ trên trang</span></div>
      {!page.items.length ? <p role="status">{trail.length === 1 ? 'Không có hồ sơ chờ nhận tại trạm này.' : 'Không còn hồ sơ trên trang này.'}</p>
        : <div className="si-table" role="region" aria-label="Hồ sơ trả kiện" tabIndex={0}>
          <table><thead><tr><th scope="col">Mã lô</th><th scope="col">Đã xác nhận trả</th>
            <th scope="col">Số kiện</th><th scope="col">Thao tác</th></tr></thead>
            <tbody>{page.items.map(item => <tr key={item.confirmation} aria-current={detail?.summary.confirmation === item.confirmation || undefined}>
              <th scope="row"><code>{item.shipment}</code></th><td>{stamp(item.confirmedAt)}</td>
              <td>{item.count}</td><td><button type="button" disabled={busy} aria-label={'Xem kiện của lô ' + item.shipment}
                onClick={event => void inspect(item, event.currentTarget)}>Xem kiện</button></td>
            </tr>)}</tbody>
          </table>
        </div>}
      {(trail.length > 1 || next) && <nav className="si-pager" aria-label="Trang hồ sơ trả kiện">
        <button disabled={busy || trail.length < 2} onClick={() => void load(site, trail.slice(0, -1))}>Trang trước</button>
        <span>Trang {trail.length}</span>
        <button disabled={busy || !next} onClick={() => next && void load(site, [...trail, next])}>Trang sau</button>
      </nav>}
    </>}
    {detail && <section className="si-detail" aria-labelledby="handback-detail">
      <div className="si-results"><h2 id="handback-detail" ref={heading} tabIndex={-1}>Kiện trong lô</h2>
        <button onClick={() => { setDetail(undefined); selected.current?.focus(); }}>Đóng chi tiết</button></div>
      <p>Mã lô <code>{detail.summary.shipment}</code></p>
      <p>Bạn đã quét {scanned}/{detail.summary.count} kiện. Lô vẫn do nhân viên giao hàng giữ đến khi trạm xác nhận nhận đủ.</p>
      <div className="si-table hb-parcels" role="region" aria-label="Kiện và lượt quét của bạn" tabIndex={0}>
        <table><thead><tr><th scope="col">Mã kiện</th><th scope="col">Lượt quét của bạn</th></tr></thead>
          <tbody>{detail.parcels.map(item => <tr key={item.parcel}>
            <th scope="row"><code>{item.parcel}</code></th><td>{item.scannedAt ? stamp(item.scannedAt) : 'Chưa quét'}</td>
          </tr>)}</tbody>
        </table>
      </div>
    </section>}
  </section>;
}

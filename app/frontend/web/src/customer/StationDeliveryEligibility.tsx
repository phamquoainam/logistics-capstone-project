import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import { useLinehaulSites } from './useLinehaulSites';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import { eligibilityReasons } from './destination-delivery-eligibility';
import type { EligibilityItem, EligibilityPage, EligibilityDetail } from './destination-delivery-eligibility';
import './station-inventory.css';

const statusText = { ELIGIBLE: 'Đủ điều kiện phát', INELIGIBLE: 'Chưa đủ điều kiện phát', UNKNOWN: 'Chưa xác minh đủ' };
function errorText(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 401) return 'Phiên Operations không còn hiệu lực. Vui lòng đăng nhập lại.';
    if (error.status === 403) return 'Bạn chưa có đủ quyền xem điều kiện phát tại điểm này.';
    if (error.status === 404) return 'Không tìm thấy kiện đang được điểm này giữ. Tải lại để kiểm tra.';
    if (error.status === 400 || error.code === 'VALIDATION_FAILED') return 'Nhập đúng mã kiện AP-P- và 32 ký tự số hoặc chữ a–f.';
  }
  return 'Chưa xác minh được điều kiện phát từ các nguồn hiện tại. Vui lòng thử lại trước khi phân công hoặc bàn giao.';
}
function routeText(route: EligibilityItem['route']) {
  return route ? [route.serviceCode, route.destinationAreaCode, route.datasetVersion].join(' · ') : 'Chưa xác minh được';
}
function Reasons({ item }: { item: EligibilityItem }) {
  return item.reasons.length ? <ul>{item.reasons.map(reason => <li key={reason}>{eligibilityReasons[reason]}</li>)}</ul> : <span>Đã kiểm tra đủ các điều kiện đọc hiện tại</span>;
}
export default function StationDeliveryEligibility() {
  const [barcode, setBarcode] = useState('');
  const [page, setPage] = useState<EligibilityPage>(), [detail, setDetail] = useState<EligibilityDetail>(), [error, setError] = useState('');
  const [busy, setBusy] = useState(true), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [search, setSearch] = useState('');
  const [canReloadAfterMissingDetail, setCanReloadAfterMissingDetail] = useState(false);
  const generation = useRef(0);
  const rowPrefix = useId();
  const detailHeading = useRef<HTMLHeadingElement>(null);
  const reloadButton = useRef<HTMLButtonElement>(null);
  const returnTo = useRef<string | null>(null);
  useLayoutEffect(() => {
    if (busy) return;
    const parcel = returnTo.current;
    returnTo.current = null;
    // A deliberate move to another control during the read takes precedence.
    if (document.activeElement !== document.body) return;
    if (detail) detailHeading.current?.focus();
    if (page && parcel) {
      // Recheck membership on the refreshed page. The old row index may now be another parcel.
      (document.getElementById(rowPrefix + parcel) ?? reloadButton.current)?.focus();
    }
  }, [busy, detail, page, rowPrefix]);
  useEffect(() => () => { generation.current++; }, []);
  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    operationsClient.listEligibilitySites,
    () => setBusy(false),
    failure => { setError(errorText(failure)); setBusy(false); },
  );

  function resetScope() {
    returnTo.current = null;
    generation.current++;
    setPage(undefined);
    setDetail(undefined);
    setBarcode('');
    setSearch('');
    setCursors([undefined]);
    setIndex(0);
    setCanReloadAfterMissingDetail(false);
    setError('');
  }
  function refreshSites(denied?: string) {
    resetScope();
    clearSites();
    setBusy(true);
    retrySites(denied);
  }
  function report(failure: unknown) {
    if (failure instanceof CustomerApiError) {
      if (failure.status === 403) refreshSites(site);
      if (failure.status === 401) {
        resetScope();
        clearSites();
        setBusy(false);
      }
    }
    setError(errorText(failure));
  }
  async function load(code: string, query: string, history: (string | undefined)[], position: number, restoreParcel: string | null = null) {
    returnTo.current = restoreParcel;
    const turn = ++generation.current;
    setPage(undefined); setDetail(undefined); setError(''); setCanReloadAfterMissingDetail(false); setBusy(true);
    try {
      if (query && !/^AP-P-[0-9a-f]{32}$/.test(query)) throw new CustomerApiError('VALIDATION_FAILED');
      // A barcode is only a locator. All labels, custody and decisions come from the server.
      const raw = query.slice(5), parcel = query ? [raw.slice(0, 8), raw.slice(8, 12), raw.slice(12, 16), raw.slice(16, 20), raw.slice(20)].join('-') : undefined;
      const result = await operationsClient.listEligibility(code, parcel, history[position], 25);
      if (turn === generation.current) { setPage(result); setCursors(history); setIndex(position); setSearch(query); }
    } catch (e) { if (turn === generation.current) report(e); }
    finally { if (turn === generation.current) setBusy(false); }
  }
  async function open(parcel: string) {
    const turn = ++generation.current;
    setPage(undefined); setDetail(undefined); setError(''); setCanReloadAfterMissingDetail(false); setBusy(true);
    try { const result = await operationsClient.readEligibility(site, parcel); if (turn === generation.current) setDetail(result); }
    catch (e) {
      if (turn === generation.current) {
        report(e);
        setCanReloadAfterMissingDetail(e instanceof CustomerApiError && e.status === 404);
      }
    }
    finally { if (turn === generation.current) setBusy(false); }
  }
  const edited = Boolean(page || detail || canReloadAfterMissingDetail) && barcode.trim() !== search;
  return <section className="cp-card si-page eligibility-page" aria-busy={busy}><header><h1>Điều kiện phát tại điểm đích</h1><p>Kiểm tra hàng đã nhận, tuyến đích, hạn chế và phân công hiện tại. Kiểm tra lại trước khi phân công hoặc bàn giao.</p></header>
    <form onSubmit={event => {
      event.preventDefault();
      if (site && !busy) void load(site, barcode.trim(), [undefined], 0);
    }}><fieldset disabled={busy || !sites.length}>
      <label htmlFor="eligibility-site">Điểm giữ</label>
      <select id="eligibility-site" value={site} onChange={event => {
        resetScope();
        setSite(event.target.value);
      }}>
        <option value="" disabled>Chọn điểm giữ</option>
        {sites.map(item => <option key={item.code} value={item.code}>{item.code}</option>)}
      </select>
      <label htmlFor="eligibility-barcode">Mã kiện</label><input id="eligibility-barcode"
        aria-describedby={edited ? 'eligibility-search-hint' : undefined} disabled={!site} value={barcode} pattern="AP-P-[0-9a-f]{32}" title="Nhập AP-P- và đúng 32 ký tự từ 0–9 hoặc a–f." spellCheck={false} autoCapitalize="none" autoComplete="off" placeholder="Để trống để xem tất cả" onChange={event => setBarcode(event.target.value)} />
      <button className="cp-primary" disabled={!site} type="submit">Kiểm tra điều kiện phát</button>
      {edited && <p id="eligibility-search-hint" aria-live="polite">
        {barcode.trim() ? 'Mã vừa nhập chưa được kiểm tra.' : 'Bạn đã xóa mã nhưng chưa kiểm tra lại.'}{' '}
        {search ? 'Lần kiểm tra trước chỉ áp dụng cho mã đã gửi.' : 'Lần kiểm tra trước áp dụng cho tất cả kiện tại điểm này.'}
      </p>}
    </fieldset></form>
    {busy && <p role="status">Đang xác minh điều kiện phát…</p>}{error && <p role="alert">{error}</p>}
    {!busy && canReloadAfterMissingDetail && (
      <button type="button" className="cp-secondary" onClick={() => void load(site, search, cursors, index)}>
        Tải lại kết quả đã kiểm tra
      </button>
    )}
    {!busy && !sites.length && !error && <p>Bạn chưa có điểm tiếp nhận được phép xem.</p>}
    {!busy && !sites.length && (
      <button type="button" className="cp-secondary" onClick={() => refreshSites()}>
        {error ? 'Thử lại danh sách điểm' : 'Tải lại danh sách điểm'}
      </button>
    )}
    {page && <><div className="si-results"><p role="status">{page.totalHeld} kiện đang được {page.site.code} giữ trong phạm vi tìm kiếm.</p><button ref={reloadButton} className="cp-secondary" disabled={busy} onClick={() => { void load(site, search, cursors, index); }}>Tải lại</button></div>
      {!page.items.length ? (
        <div>
          <p>{page.totalHeld > 0 ? 'Không còn kiện ở trang này.' : 'Không có kiện đang được điểm giữ trong phạm vi tìm kiếm đã xác minh.'}</p>
          {page.totalHeld > 0 && index > 0 && (
            <button className="cp-secondary" type="button" onClick={() => void load(site, search, [undefined], 0)}>
              Về trang đầu
            </button>
          )}
        </div>
      ) : (
        <div className="si-table" role="region" aria-label="Kết quả kiểm tra điều kiện phát" tabIndex={0}>
          <table className="si-status-table" aria-label="Điều kiện phát của kiện đang giữ">
            <thead><tr>
              <th scope="col">Mã kiện</th><th scope="col">Điều kiện phát</th><th scope="col">Lý do</th>
              <th scope="col">Điểm giữ</th><th scope="col">Tuyến đã đặt</th><th scope="col">Chi tiết</th>
            </tr></thead>
            <tbody>{page.items.map(item => (
              <tr key={item.parcelId}>
                <td><code>{item.barcode}</code></td>
                <td><strong>{statusText[item.status]}</strong></td>
                <td><Reasons item={item} /></td>
                <td><span className="si-mobile-label" aria-hidden="true">Điểm giữ · </span>{page.site.code}</td>
                <td><span className="si-mobile-label" aria-hidden="true">Tuyến · </span>{routeText(item.route)}</td>
                <td><button id={rowPrefix + item.parcelId} className="cp-secondary" disabled={busy} aria-label={'Xem kiện ' + item.barcode} onClick={() => { void open(item.parcelId); }}>Xem kiện</button></td>
              </tr>
            ))}</tbody>
          </table>
        </div>
      )}
      <nav className="si-pager" aria-label="Phân trang điều kiện phát"><button className="cp-secondary" disabled={busy || index === 0} onClick={() => { void load(site, search, cursors, index - 1); }}>Trang trước</button><span>Trang {index + 1}</span><button className="cp-secondary" disabled={busy || !page.nextAfter} onClick={() => { if (page.nextAfter) void load(site, search, [...cursors.slice(0, index + 1), page.nextAfter], index + 1); }}>Trang sau</button></nav></>}
    {detail && <section className="si-detail" aria-label="Chi tiết điều kiện phát"><h2 ref={detailHeading} tabIndex={-1}>Chi tiết điều kiện phát</h2><dl><dt>Mã kiện</dt><dd><code>{detail.item.barcode}</code></dd><dt>Mã vận đơn</dt><dd><code>{detail.item.shipmentId}</code></dd><dt>Điểm hiện giữ</dt><dd>{detail.site.code}</dd><dt>Điều kiện phát</dt><dd>{statusText[detail.item.status]}</dd><dt>Lý do</dt><dd><Reasons item={detail.item} /></dd><dt>Tuyến đã đặt</dt><dd>{routeText(detail.item.route)}</dd></dl><button className="cp-secondary" onClick={() => { void load(site, search, cursors, index, detail.item.parcelId); }}>Về danh sách</button></section>}
  </section>;
}

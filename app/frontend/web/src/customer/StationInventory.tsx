import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useLinehaulSites } from './useLinehaulSites';
import { useLocation } from 'react-router-dom';
import { linkedRecord } from './operations-access';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import type { InventoryItem, InventoryPage } from './station-inventory';
import './station-inventory.css';

const time = (value: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(value));
function errorText(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 403) return 'Bạn chưa có đủ quyền xem tồn kho tại điểm này. Liên hệ người quản trị quyền địa điểm.';
    if (error.status === 404) return 'Không tìm thấy kiện trong tồn kho được phép xem. Tải lại danh sách để kiểm tra.';
    if (error.status === 401) return 'Phiên Operations không còn hiệu lực. Vui lòng đăng nhập lại.';
    if (error.status === 400) return 'Mã kiện hoặc tham số tìm kiếm chưa hợp lệ.';
  }
  return 'Chưa đọc được nguồn tồn kho. Vui lòng tải lại; dữ liệu chưa khả dụng không được coi là tồn kho trống.';
}
export default function StationInventory() {
  const { state: hint } = useLocation();
  const [barcode, setBarcode] = useState('');
  const [page, setPage] = useState<InventoryPage>(), [detail, setDetail] = useState<InventoryItem>(), [error, setError] = useState('');
  const [busy, setBusy] = useState(true), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [search, setSearch] = useState('');
  const generation = useRef(0);
  const detailHeading = useRef<HTMLHeadingElement>(null);
  const opener = useRef<HTMLButtonElement | null>(null);
  const edited = Boolean(page) && barcode.trim() !== search;
  useLayoutEffect(() => {
    if (detail && !busy && (document.activeElement === document.body || document.activeElement === opener.current)) {
      detailHeading.current?.focus();
    }
  }, [busy, detail]);
  useEffect(() => () => { generation.current++; }, []);
  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    operationsClient.listInventorySites,
    code => {
      const parcel = linkedRecord(hint, operationsClient.currentSites().find(s => s.code === code)?.id);
      if (!code || !parcel) { setBusy(false); return; }
      const query = 'AP-P-' + parcel.replaceAll('-', '');
      setBarcode(query);
      void load(code, query, [undefined], 0);
    },
    failure => { setError(errorText(failure)); setBusy(false); },
  );
  function resetScope() {
    generation.current++;
    setPage(undefined);
    setDetail(undefined);
    setBarcode('');
    setError('');
    setCursors([undefined]);
    setIndex(0);
    setSearch('');
  }
  function report(failure: unknown) {
    if (failure instanceof CustomerApiError && (failure.status === 401 || failure.status === 403)) {
      resetScope();
      clearSites();
      setBusy(false);
    } else {
      setPage(undefined);
      setDetail(undefined);
    }
    setError(errorText(failure));
  }
  async function load(code: string, query: string, history: (string | undefined)[], position: number) {
    const turn = ++generation.current;
    setBusy(true); setPage(undefined); setDetail(undefined); setError('');
    try { const result = await operationsClient.listInventory(code, query || undefined, history[position], 25); if (turn === generation.current) { setPage(result); setCursors(history); setIndex(position); setSearch(query); } }
    catch (e) { if (turn === generation.current) report(e); }
    finally { if (turn === generation.current) setBusy(false); }
  }
  async function open(parcelId: string, button: HTMLButtonElement) {
    opener.current = button;
    const turn = ++generation.current; setBusy(true); setDetail(undefined); setError('');
    try { const item = await operationsClient.readInventory(site, parcelId); if (turn === generation.current) setDetail(item); }
    catch (e) { if (turn === generation.current) report(e); }
    finally { if (turn === generation.current) setBusy(false); }
  }
  return <section className="cp-card si-page si-inventory" aria-busy={busy}><header><h1>Tồn kho tại điểm</h1><p>Các kiện điểm này đang giữ. Giờ tiếp nhận ban đầu là lúc gửi kiện, tính theo giờ Việt Nam. Xem biên nhận khi hàng đến trong mục “Tiếp nhận điểm đích”.</p></header>
    <form onSubmit={event => { event.preventDefault(); void load(site, barcode.trim(), [undefined], 0); }}><fieldset disabled={busy || !sites.length}>
      <label htmlFor="inventory-site">Điểm giữ</label><select id="inventory-site" value={site} onChange={event => { resetScope(); setSite(event.target.value); }}>{!site && <option value="" disabled>Chọn điểm giữ</option>}{sites.map(item => <option key={item.code} value={item.code}>{item.code}</option>)}</select>
      <label htmlFor="inventory-barcode">Mã kiện</label><input id="inventory-barcode" spellCheck={false} autoCapitalize="none" className="ops-scan-input" enterKeyHint="search" aria-describedby={edited ? 'inventory-search-hint' : undefined} value={barcode} maxLength={64} pattern="AP-P-[0-9a-f]{32}" autoComplete="off" placeholder="Để trống để xem tất cả" onChange={event => setBarcode(event.target.value)} />
      {edited && <p id="inventory-search-hint" role="status">Mã vừa sửa chưa áp dụng. Chọn “Xem tồn kho” để cập nhật kết quả.</p>}
      <button className="cp-primary" type="submit" disabled={!site}>Xem tồn kho</button>
    </fieldset></form>
    {busy && <p role="status">Đang đọc tồn kho…</p>}{error && <p role="alert">{error}</p>}
    {!busy && !sites.length && <>
      {!error && <p role="status">Bạn chưa có điểm được phép xem.</p>}
      <button type="button" className="cp-secondary" onClick={() => {
        setError('');
        setBusy(true);
        retrySites();
      }}>{error ? 'Thử lại danh sách điểm' : 'Tải lại danh sách điểm'}</button>
    </>}
    {page && <><div className="si-results"><p role="status">{page.total} kiện trong phạm vi tìm kiếm tại {site}.{edited && (search ? <> Mã đang áp dụng <code>{search}</code>.</> : ' Đang hiển thị tất cả mã kiện.')}</p><button className="cp-secondary" disabled={busy} onClick={() => { void load(site, search, cursors, index); }}>Tải lại</button></div>
      {!page.items.length ? <p>Không có kiện phù hợp trong tồn kho hiện tại.</p> : <div className="si-table"><table data-records="" className="si-inventory-table"><caption className="cp-sr-only">Kiện đang được điểm giữ</caption><thead><tr><th scope="col">Mã kiện</th><th scope="col">Địa điểm giữ</th><th scope="col">Tiếp nhận ban đầu</th><th scope="col">Chi tiết</th></tr></thead><tbody>{page.items.map(item => <tr key={item.parcelId}><td data-label="Mã kiện"><code>{item.barcode}</code></td><td data-label="Địa điểm giữ">{item.holder.stationCode}</td><td data-label="Tiếp nhận ban đầu"><time dateTime={item.lastCustody.occurredAt}>{time(item.lastCustody.occurredAt)}</time></td><td data-label="Chi tiết"><button className="cp-secondary" disabled={busy} aria-label={'Xem kiện ' + item.barcode} onClick={event => { void open(item.parcelId, event.currentTarget); }}>Xem kiện</button></td></tr>)}</tbody></table></div>}
      <nav className="si-pager" aria-label="Phân trang tồn kho"><button className="cp-secondary" disabled={busy || index === 0} onClick={() => { void load(site, search, cursors, index - 1); }}>Trang trước</button><span>Trang {index + 1}</span><button className="cp-secondary" disabled={busy || !page.nextAfter} onClick={() => { if (page.nextAfter) void load(site, search, [...cursors.slice(0, index + 1), page.nextAfter], index + 1); }}>Trang sau</button></nav></>}
    {detail && <section className="si-detail" aria-label="Chi tiết kiện"><h2 ref={detailHeading} tabIndex={-1}>Chi tiết kiện</h2>
      <div className="ops-task-grid"><div className="si-detail"><dl><dt>Mã kiện</dt><dd><code>{detail.barcode}</code></dd><dt>Mã vận đơn</dt><dd><code>{detail.shipmentId}</code></dd><dt>Điểm hiện giữ</dt><dd>{detail.holder.stationCode}</dd></dl></div>
      <aside className="si-detail"><h3>Lịch sử tiếp nhận</h3><dl>
      {'source' in detail.lastCustody ? <><dt>Nguồn tiếp nhận</dt><dd>Lấy hàng tận nơi</dd><dt>Nhân viên lấy hàng lúc</dt></> : <>
        <dt>Phiếu tiếp nhận ban đầu</dt><dd><code>{detail.lastCustody.acceptanceId}</code></dd><dt>Mã lần quét đầu tiên</dt><dd><code>{detail.lastCustody.scanId}</code></dd><dt>Tiếp nhận ban đầu lúc</dt>
      </>}
      <dd>{time(detail.lastCustody.occurredAt)}</dd></dl></aside></div><button className="cp-secondary" onClick={() => { setDetail(undefined); opener.current?.focus(); }}>Đóng chi tiết</button></section>}
  </section>;
}

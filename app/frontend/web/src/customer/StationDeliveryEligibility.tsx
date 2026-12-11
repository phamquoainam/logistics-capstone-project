import { useEffect, useRef, useState } from 'react';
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
  return 'Chưa xác minh được điều kiện phát từ các nguồn hiện tại. Vui lòng thử lại; chưa có dữ liệu không có nghĩa là không có phân công hoặc đã đủ điều kiện.';
}
function Reasons({ item }: { item: EligibilityItem }) {
  return item.reasons.length ? <ul>{item.reasons.map(reason => <li key={reason}>{eligibilityReasons[reason]}</li>)}</ul> : <span>Đã kiểm tra đủ các điều kiện đọc hiện tại</span>;
}
export default function StationDeliveryEligibility() {
  const [sites, setSites] = useState<{ code: string }[]>([]), [site, setSite] = useState(''), [barcode, setBarcode] = useState('');
  const [page, setPage] = useState<EligibilityPage>(), [detail, setDetail] = useState<EligibilityDetail>(), [error, setError] = useState('');
  const [busy, setBusy] = useState(true), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [search, setSearch] = useState('');
  const [directoryAttempt, setDirectoryAttempt] = useState(0);
  const [canReloadAfterMissingDetail, setCanReloadAfterMissingDetail] = useState(false);
  const generation = useRef(0), lifetime = useRef({ active: true });
  const detailHeading = useRef<HTMLHeadingElement>(null), resultsTable = useRef<HTMLTableElement>(null), reloadResults = useRef<HTMLButtonElement>(null);
  const pendingFocus = useRef<{ kind: 'detail' } | { kind: 'list'; parcelId: string } | undefined>(undefined);
  useEffect(() => {
    const owner = { active: true }; lifetime.current = owner;
    void operationsClient.listEligibilitySites().then(items => { if (owner.active) { setSites(items); setSite(items[0]?.code ?? ''); } }).catch(e => { if (owner.active) setError(errorText(e)); }).finally(() => { if (owner.active) setBusy(false); });
    return () => { owner.active = false; };
  }, [directoryAttempt]);
  useEffect(() => {
    if (busy) return;
    const target = pendingFocus.current;
    pendingFocus.current = undefined;
    if (!target || document.activeElement !== document.body) return;
    if (target.kind === 'detail') {
      detailHeading.current?.focus();
    } else {
      const rowAction = resultsTable.current?.querySelector<HTMLButtonElement>(`button[data-eligibility-parcel="${CSS.escape(target.parcelId)}"]`);
      (rowAction ?? reloadResults.current)?.focus();
    }
  }, [busy, detail, page]);
  async function load(code: string, query: string, history: (string | undefined)[], position: number, returnParcel?: string) {
    const turn = ++generation.current, owner = lifetime.current;
    pendingFocus.current = undefined;
    setPage(undefined); setDetail(undefined); setError(''); setCanReloadAfterMissingDetail(false); setBusy(true);
    try {
      if (query && !/^AP-P-[0-9a-f]{32}$/.test(query)) throw new CustomerApiError('VALIDATION_FAILED');
      // A barcode is only a locator. All labels, custody and decisions come from the server.
      const raw = query.slice(5), parcel = query ? [raw.slice(0, 8), raw.slice(8, 12), raw.slice(12, 16), raw.slice(16, 20), raw.slice(20)].join('-') : undefined;
      const result = await operationsClient.listEligibility(code, parcel, history[position], 25);
      if (owner.active && turn === generation.current) {
        if (returnParcel) pendingFocus.current = { kind: 'list', parcelId: returnParcel };
        setPage(result); setCursors(history); setIndex(position); setSearch(query);
      }
    } catch (e) { if (owner.active && turn === generation.current) setError(errorText(e)); }
    finally { if (owner.active && turn === generation.current) setBusy(false); }
  }
  async function open(parcel: string) {
    const turn = ++generation.current, owner = lifetime.current;
    pendingFocus.current = undefined;
    setPage(undefined); setDetail(undefined); setError(''); setCanReloadAfterMissingDetail(false); setBusy(true);
    try {
      const result = await operationsClient.readEligibility(site, parcel);
      if (owner.active && turn === generation.current) {
        pendingFocus.current = { kind: 'detail' };
        setDetail(result);
      }
    }
    catch (e) {
      if (owner.active && turn === generation.current) {
        setError(errorText(e));
        setCanReloadAfterMissingDetail(e instanceof CustomerApiError && e.status === 404);
      }
    }
    finally { if (owner.active && turn === generation.current) setBusy(false); }
  }
  return <section className="cp-card si-page eligibility-page" aria-busy={busy}><header><h1>Điều kiện phát tại điểm đích</h1><p>Kiểm tra hàng đã nhận, tuyến đích, hạn chế và phân công hiện tại. Kiểm tra lại trước khi phân công hoặc bàn giao.</p></header>
    <form onSubmit={event => { event.preventDefault(); void load(site, barcode.trim(), [undefined], 0); }}><fieldset disabled={busy || !sites.length}>
      <label htmlFor="eligibility-site">Điểm giữ</label><select id="eligibility-site" value={site} onChange={event => { generation.current++; setSite(event.target.value); setPage(undefined); setDetail(undefined); setError(''); setCanReloadAfterMissingDetail(false); setCursors([undefined]); setIndex(0); setSearch(''); }}>{sites.map(item => <option key={item.code} value={item.code}>{item.code}</option>)}</select>
      <label htmlFor="eligibility-barcode">Mã kiện</label><input id="eligibility-barcode" value={barcode} maxLength={37} pattern="AP-P-[0-9a-f]{32}" autoComplete="off" placeholder="Để trống để xem tất cả" onChange={event => setBarcode(event.target.value)} />
      <button className="cp-primary" disabled={!site} type="submit">Kiểm tra điều kiện phát</button>
    </fieldset></form>
    {busy && <p role="status">Đang xác minh điều kiện phát…</p>}{error && <p role="alert">{error}</p>}
    {!busy && canReloadAfterMissingDetail && (
      <button type="button" className="cp-secondary" onClick={() => void load(site, search, cursors, index)}>
        Tải lại kết quả đã kiểm tra
      </button>
    )}
    {!busy && !sites.length && !error && <p>Bạn chưa có điểm tiếp nhận được phép xem.</p>}
    {!busy && !sites.length && error && <button className="cp-secondary" onClick={() => { generation.current++; setBusy(true); setError(''); setDirectoryAttempt(value => value + 1); }}>Thử lại danh sách điểm</button>}
    {page && <><div className="si-results"><p role="status">{page.totalHeld} kiện đang được {page.site.code} giữ trong phạm vi tìm kiếm.</p><button ref={reloadResults} className="cp-secondary" disabled={busy} onClick={() => { void load(site, search, cursors, index); }}>Tải lại</button></div>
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
          <table ref={resultsTable} className="si-status-table" aria-label="Điều kiện phát của kiện đang giữ">
            <thead><tr>
              <th scope="col">Mã kiện</th><th scope="col">Điều kiện phát</th><th scope="col">Lý do</th>
              <th scope="col">Điểm giữ</th><th scope="col">Tuyến đã đặt</th><th scope="col">Chi tiết</th>
            </tr></thead>
            <tbody>{page.items.map(item => (
              <tr key={item.parcelId}>
                <td><code>{item.barcode}</code></td>
                <td><strong>{statusText[item.status]}</strong></td>
                <td><Reasons item={item} /></td>
                <td>{page.site.code}</td>
                <td>{item.route ? <>{item.route.serviceCode} · {item.route.destinationAreaCode}<br />{item.route.datasetVersion}</> : 'Chưa xác minh được'}</td>
                <td><button className="cp-secondary" disabled={busy} data-eligibility-parcel={item.parcelId} aria-label={'Xem kiện ' + item.barcode} onClick={() => { void open(item.parcelId); }}>Xem kiện</button></td>
              </tr>
            ))}</tbody>
          </table>
        </div>
      )}
      <nav className="si-pager" aria-label="Phân trang điều kiện phát"><button className="cp-secondary" disabled={busy || index === 0} onClick={() => { void load(site, search, cursors, index - 1); }}>Trang trước</button><span>Trang {index + 1}</span><button className="cp-secondary" disabled={busy || !page.nextAfter} onClick={() => { if (page.nextAfter) void load(site, search, [...cursors.slice(0, index + 1), page.nextAfter], index + 1); }}>Trang sau</button></nav></>}
    {detail && <section className="si-detail" aria-label="Chi tiết điều kiện phát"><h2 ref={detailHeading} tabIndex={-1}>Chi tiết điều kiện phát</h2><dl><dt>Mã kiện</dt><dd><code>{detail.item.barcode}</code></dd><dt>Mã vận đơn</dt><dd><code>{detail.item.shipmentId}</code></dd><dt>Điểm hiện giữ</dt><dd>{detail.site.code}</dd><dt>Điều kiện phát</dt><dd>{statusText[detail.item.status]}</dd><dt>Lý do</dt><dd><Reasons item={detail.item} /></dd><dt>Tuyến đã đặt</dt><dd>{detail.item.route ? detail.item.route.serviceCode + ' · ' + detail.item.route.destinationAreaCode + ' · ' + detail.item.route.datasetVersion : 'Chưa xác minh được'}</dd></dl><button className="cp-secondary" onClick={() => { void load(site, search, cursors, index, detail.item.parcelId); }}>Về danh sách</button></section>}
  </section>;
}

import { readTogether } from './linehaul-refresh';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useLinehaulSites } from './useLinehaulSites';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import { sameManifestSet } from './station-manifest';
import type { ManifestCommand, ManifestDetail, ManifestEligible, ManifestFilters, ManifestItem, ManifestOperation, ManifestPage, ManifestResult, ManifestRoutes } from './station-manifest';
import type { SortingRoute } from './station-sorting';
import './station-inventory.css';
import './station-manifest.css';

type Pending = { code: string; key: string; operation: ManifestOperation; command: ManifestCommand };
const time = (value: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(value));
function message(error: unknown) {
  if (error instanceof CustomerApiError) {
    if (error.status === 403) return 'Quyền Manifest tại Station/Hub này không còn hiệu lực. Dữ liệu đã được xóa khỏi màn hình.';
    if (error.status === 401) return 'Phiên Operations không còn hiệu lực. Đăng nhập lại để tiếp tục.';
    if (error.status === 404) return 'Không tìm thấy Manifest hoặc kiện trong phạm vi Station/Hub được phép xem.';
    if (error.status === 412) return 'Phiên bản hoặc tuyến đã thay đổi. Tải lại nguồn hiện hành trước khi thao tác.';
    if (error.status === 409) return 'Manifest không còn Draft hoặc kiện đã được phân bổ. Tải lại dữ liệu để đối chiếu.';
    if (error.status === 400) return 'Kiểm tra mã, tuyến và danh sách kiện. Không gửi kiện trùng hoặc tham số không hợp lệ.';
    if (error.status === 429) return 'Có quá nhiều yêu cầu. Chờ rồi thử lại.';
  }
  return 'Chưa đọc được nguồn Manifest hiện hành. Dữ liệu chưa khả dụng không phải danh sách trống.';
}
export default function StationManifests() {
  const { sites, site, setSite, clearSites, retrySites } = useLinehaulSites(
    operationsClient.listManifestSites,
    code => { if (code) void loadSite(code, {}, [undefined], 0); else setReading(false); },
    failure => { report(failure); setReading(false); },
  );
  const [page, setPage] = useState<ManifestPage>(), [routes, setRoutes] = useState<ManifestRoutes>(), [detail, setDetail] = useState<ManifestDetail>();
  const [creating, setCreating] = useState(false), [route, setRoute] = useState<SortingRoute>(), [edited, setEdited] = useState<ManifestItem[]>([]);
  const [eligible, setEligible] = useState<ManifestEligible>(), [labels, setLabels] = useState<Record<string, string>>({}), [barcode, setBarcode] = useState('');
  const [codeFilter, setCodeFilter] = useState(''), [stateFilter, setStateFilter] = useState(''), [routeFilter, setRouteFilter] = useState('');
  const [applied, setApplied] = useState<ManifestFilters>({}), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0);
  const [reading, setReading] = useState(true), [writing, setWriting] = useState(false), [uncertain, setUncertain] = useState(false), [sealConfirm, setSealConfirm] = useState(false);
  const [error, setError] = useState(''), [receipt, setReceipt] = useState<ManifestResult>();
  const lifetime = useRef({ active: true }), generation = useRef(0), running = useRef(false), pending = useRef<Pending | undefined>(undefined), dialog = useRef<HTMLDialogElement>(null);
  const createButton = useRef<HTMLButtonElement>(null);
  const detailHeading = useRef<HTMLHeadingElement>(null);
  const scanField = useRef<HTMLInputElement>(null);
  const nextFocus = useRef<'detail' | 'scan' | null>(null);
  const clearPrivate = useCallback(() => {
    ++generation.current; pending.current = undefined; running.current = false; setPage(undefined); setRoutes(undefined); setDetail(undefined); setRoute(undefined); setEdited([]); setEligible(undefined); setLabels({}); setReceipt(undefined); setBarcode(''); setCodeFilter(''); setStateFilter(''); setRouteFilter(''); setApplied({}); setCursors([undefined]); setIndex(0); setCreating(false); setUncertain(false); setReading(false); setWriting(false); setSealConfirm(false);
    nextFocus.current = null;
    clearSites();
  }, [clearSites]);
  const report = useCallback((failure: unknown, deniedSite?: string) => {
    if (failure instanceof CustomerApiError && [401, 403].includes(failure.status)) {
      clearPrivate();
      if (failure.status === 403 && deniedSite) {
        setReading(true);
        retrySites(deniedSite);
      }
    }
    setError(message(failure));
  }, [clearPrivate, retrySites]);
  const loadSite = useCallback(async (code: string, filters: ManifestFilters, pages: (string | undefined)[], position: number) => {
    const turn = ++generation.current, owner = lifetime.current; setReading(true); setError(''); setPage(undefined); setDetail(undefined); setCreating(false); setRoute(undefined); setEdited([]); setEligible(undefined); setLabels({}); setReceipt(undefined); setBarcode('');
    try {
      const [list, options] = await readTogether([operationsClient.listManifests(code, filters, pages[position]), operationsClient.manifestRoutes(code)]);
      if (owner.active && turn === generation.current) { setPage(list); setRoutes(options); setApplied(filters); setCursors(pages); setIndex(position); }
    } catch (failure) { if (owner.active && turn === generation.current) report(failure, code); }
    finally { if (owner.active && turn === generation.current) setReading(false); }
  }, [report]);
  useEffect(() => {
    const owner = { active: true }; lifetime.current = owner;
    return () => { owner.active = false; pending.current = undefined; running.current = false; };
  }, []);
  useEffect(() => { if (sealConfirm && !dialog.current?.open) dialog.current?.showModal(); else if (!sealConfirm && dialog.current?.open) dialog.current.close(); }, [sealConfirm]);
  const locked = reading || writing || uncertain;
  const canEdit = creating ? !!page?.canWrite : detail?.manifest.state === 'DRAFT' && detail.canWrite;
  const pendingScan = canEdit && !!route && barcode.length > 0;
  const dirty = creating ? !!route : !!detail && !sameManifestSet(edited, detail.manifest.items);
  function mayDiscard() {
    return !dirty || window.confirm('Bỏ thay đổi chưa lưu của bản nháp để tiếp tục?');
  }
  function reloadList(position: number, pages = cursors) {
    if (mayDiscard()) void loadSite(site, applied, pages, position);
  }
  useEffect(() => {
    if (locked || !nextFocus.current) return;
    const requested = nextFocus.current;
    nextFocus.current = null;
    if (document.activeElement !== document.body && document.activeElement !== scanField.current
      && document.activeElement !== createButton.current) return;
    if (requested === 'detail') detailHeading.current?.focus();
    else {
      scanField.current?.focus();
      scanField.current?.select();
    }
  }, [locked, detail, creating, eligible, error]);
  async function showCurrentManifest(code: string, current: ManifestDetail, turn: number, owner: { active: boolean }) {
    if (!owner.active || turn !== generation.current) return;

    const savedLabels = Object.fromEntries(current.parcels.map(row => [row.parcelId, row.barcode]));
    setDetail(current);
    setRoute(current.manifest.route);
    setEdited(current.manifest.items);
    setLabels(savedLabels);

    if (current.manifest.state !== 'DRAFT' || !current.canWrite) return;

    const options = await operationsClient.manifestEligible(code, current.manifest.route, current.manifest.id);
    if (!owner.active || turn !== generation.current) return;

    setEligible(options);
    setLabels({ ...savedLabels, ...Object.fromEntries(options.items.map(row => [row.reference.parcelId, row.barcode])) });
  }
  async function open(id: string) {
    if (!mayDiscard()) return;
    nextFocus.current = 'detail';
    const turn = ++generation.current, owner = lifetime.current; setReading(true); setError(''); setReceipt(undefined); setDetail(undefined); setCreating(false); setEdited([]); setEligible(undefined); setLabels({}); setBarcode('');
    try {
      const current = await operationsClient.readManifest(site, id);
      await showCurrentManifest(site, current, turn, owner);
    } catch (failure) { if (owner.active && turn === generation.current) report(failure, site); }
    finally { if (owner.active && turn === generation.current) setReading(false); }
  }
  async function loadEligible(selected: SortingRoute, after?: string, scan?: string) {
    const turn = ++generation.current, owner = lifetime.current; setReading(true); setError(''); if (!after) setEligible(undefined);
    if (scan) nextFocus.current = 'scan';
    try {
      const options = await operationsClient.manifestEligible(site, selected, creating ? undefined : detail?.manifest.id, scan, after);
      if (owner.active && turn === generation.current) {
        setEligible(previous => after && previous ? { ...options, items: [...previous.items, ...options.items] } : options);
        setLabels(previous => ({ ...previous, ...Object.fromEntries(options.items.map(row => [row.reference.parcelId, row.barcode])) }));
        if (scan) {
          const found = options.items[0];
          if (!found) setError('Mã kiện không thuộc tập đủ điều kiện trên tuyến và Station này. Không có kiện nào được thêm.');
          else if (edited.some(item => item.parcelId === found.reference.parcelId)) setError('Kiện đã có trong danh sách đang chỉnh sửa.');
          else if (edited.length >= 200) setError('Mỗi yêu cầu hỗ trợ tối đa 200 kiện.');
          else { setEdited(previous => [...previous, found.reference].sort((a, b) => a.parcelId.localeCompare(b.parcelId))); setBarcode(''); }
        }
      }
    } catch (failure) { if (owner.active && turn === generation.current) report(failure, site); }
    finally { if (owner.active && turn === generation.current) setReading(false); }
  }
  async function moreRoutes() {
    if (!routes?.nextAfter) return; const after = routes.nextAfter, turn = ++generation.current, owner = lifetime.current; setReading(true); setError('');
    try { const next = await operationsClient.manifestRoutes(site, after); if (owner.active && turn === generation.current) setRoutes(previous => ({ ...next, items: [...(previous?.items ?? []), ...next.items] })); }
    catch (failure) { if (owner.active && turn === generation.current) report(failure, site); }
    finally { if (owner.active && turn === generation.current) setReading(false); }
  }
  async function complete(result: ManifestResult, original: Pending, turn: number, owner: { active: boolean }) {
    if (!owner.active || turn !== generation.current) return;
    pending.current = undefined; setUncertain(false); setReceipt(result); setDetail(undefined); setCreating(false); setEdited([]); setEligible(undefined); setLabels({}); setBarcode('');
    try {
      const [current, list] = await readTogether([operationsClient.readManifest(original.code, result.manifest.id), operationsClient.listManifests(original.code, applied, cursors[index])]);
      if (owner.active && turn === generation.current) setPage(list);
      await showCurrentManifest(original.code, current, turn, owner);
    } catch (failure) { if (owner.active && turn === generation.current) report(failure, site); }
  }
  async function submit(operation: ManifestOperation) {
    if (running.current || reading) return;
    if (!pending.current) {
      if (!route || pendingScan || (operation === 'SEAL' ? !detail || dirty || !detail.canSeal || detail.manifest.state !== 'DRAFT' || !detail.manifest.items.length : !canEdit)) return;
      const selected = operation === 'SEAL' ? detail!.manifest.items : edited;
      pending.current = { code: site, key: crypto.randomUUID(), operation, command: { manifestId: creating ? null : detail?.manifest.id ?? null, expectedVersion: creating ? 0 : detail!.manifest.version, route: route!, items: [...selected].sort((a, b) => a.parcelId.localeCompare(b.parcelId)) } };
    }
    const original = pending.current, turn = ++generation.current, owner = lifetime.current; running.current = true; setWriting(true); setSealConfirm(false); setError(''); setReceipt(undefined);
    try { await complete(await operationsClient.writeManifest(original.code, original.operation, original.command, original.key), original, turn, owner); }
    catch (failure) {
      if (owner.active && turn === generation.current) {
        if (!(failure instanceof CustomerApiError) || failure.status === 0 || failure.status >= 500) { setUncertain(true); setError('Chưa xác định được kết quả. Giữ nguyên khóa gốc và nội dung yêu cầu để kiểm tra hoặc thử lại.'); }
        else { pending.current = undefined; setUncertain(false); report(failure, site); }
      }
    } finally { if (owner.active && turn === generation.current) { running.current = false; setWriting(false); } }
  }
  async function recover() {
    const original = pending.current; if (!original || running.current) return;
    const turn = ++generation.current, owner = lifetime.current; running.current = true; setWriting(true); setError('');
    try { await complete(await operationsClient.manifestCommand(original.code, original.key, original.operation, original.command), original, turn, owner); }
    catch (failure) { if (owner.active && turn === generation.current) { if (failure instanceof CustomerApiError && failure.status === 404) setError('Chưa có kết quả committed cho khóa gốc. Tiếp tục kiểm tra hoặc thử lại đúng yêu cầu đang giữ.'); else report(failure, site); } }
    finally { if (owner.active && turn === generation.current) { running.current = false; setWriting(false); } }
  }
  const filterRoutes = [...new Map([...(routes?.items ?? []), ...(page?.items.map(row => row.route) ?? [])].map(row => [row.linkId, row])).values()];
  return <section className="si-page sm-page sm-manifest-page" aria-labelledby="manifest-title">
    <header className="sm-header"><div><h1 id="manifest-title">Manifest Station/Hub</h1><p>Lập danh sách kiện theo tuyến, lưu Draft và Seal danh sách đã đối chiếu.</p></div><button ref={createButton} className="cp-primary" disabled={locked || !page?.canWrite} onClick={() => { if (!mayDiscard()) return; nextFocus.current = 'detail'; setCreating(true); setDetail(undefined); setRoute(undefined); setEdited([]); setEligible(undefined); setLabels({}); setBarcode(''); setError(''); setReceipt(undefined); }}>Tạo Manifest</button></header>
    <form onSubmit={event => { event.preventDefault(); if (!site || locked || !mayDiscard()) return; void loadSite(site, { code: codeFilter || undefined, state: stateFilter ? stateFilter as 'DRAFT' | 'SEALED' : undefined, linkId: routeFilter || undefined }, [undefined], 0); }}><fieldset disabled={locked} className="sm-filter-fields">
      <div className="sm-filter-field">
        <label htmlFor="manifest-site">Station/Hub được phân công</label>
        {site && sites.length === 1 ? <output id="manifest-site">{site}</output> :
        <select id="manifest-site" value={site} disabled={!sites.length} onChange={event => {
          if (event.target.value === site || !mayDiscard()) return;
          const code = event.target.value;
          setSite(code);
          setRoutes(undefined);
          setCodeFilter('');
          setStateFilter('');
          setRouteFilter('');
          void loadSite(code, {}, [undefined], 0);
        }}>
          <option value="" disabled>Chọn Station/Hub</option>
          {sites.map(row => <option key={row.code} value={row.code}>{row.code}</option>)}
        </select>}
      </div>
      {!site ? (!sites.length && !reading && <button type="button" onClick={() => {
        setError('');
        setReading(true);
        retrySites();
      }}>Tải lại danh sách điểm</button>) : <>
      <div className="sm-filter-field"><label htmlFor="manifest-search">Mã Manifest</label><input id="manifest-search" value={codeFilter} pattern="AP-M-[0-9a-f]{32}" title="Nhập AP-M- và đúng 32 ký tự từ 0–9 hoặc a–f." spellCheck={false} autoCapitalize="none" autoComplete="off" placeholder="AP-M-…" onChange={event => setCodeFilter(event.target.value)} /></div>
      <div className="sm-filter-field"><label htmlFor="manifest-state">Trạng thái</label><select id="manifest-state" value={stateFilter} onChange={event => setStateFilter(event.target.value)}><option value="">Tất cả trạng thái</option><option value="DRAFT">Draft</option><option value="SEALED">Sealed</option></select></div>
      <div className="sm-filter-field"><label htmlFor="manifest-route-filter">Tuyến</label><select id="manifest-route-filter" value={routeFilter} onChange={event => setRouteFilter(event.target.value)}><option value="">Tất cả tuyến</option>{filterRoutes.map(row => <option key={row.linkId} value={row.linkId}>{row.destinationCode} · {row.serviceCode}</option>)}</select></div><button type="submit">Lọc danh sách</button>
      </>}
    </fieldset></form>
    {error && (!(creating || detail) || uncertain) && <p role="alert">{error}</p>}{(reading || writing) && <p role="status">{writing ? 'Đang xử lý lệnh Manifest…' : 'Đang đọc nguồn Manifest…'}</p>}
    {receipt && <p role="status" className="sm-receipt">Biên nhận {receipt.receipt.operation}: {receipt.manifest.code}, phiên bản đã ghi {receipt.receipt.committedVersion}. Khóa gốc: <code>{receipt.receipt.operationId}</code>.</p>}
    {uncertain && pending.current && <section className="sm-unknown" aria-label="Yêu cầu Manifest chưa xác định kết quả"><p>Khóa gốc: <code>{pending.current.key}</code>. Nội dung yêu cầu đang được giữ nguyên.</p><button disabled={writing} onClick={() => void recover()}>Kiểm tra kết quả gốc</button><button disabled={writing} onClick={() => void submit(pending.current!.operation)}>Thử lại đúng yêu cầu</button></section>}
    {!site && !reading && !error && <p>Chưa có Station/Hub được phân công.</p>}
    {page && <>
      <div className="si-results">
        <span>{page.total} Manifest khớp bộ lọc</span>
        <button disabled={locked} onClick={() => reloadList(index)}>Tải lại danh sách</button>
      </div>
      {page.items.length ? <div className="si-table" role="region" tabIndex={0} aria-label="Danh sách Manifest">
        <table data-records="" className="sm-manifests">
          <caption>Manifest trong phạm vi Station/Hub</caption>
          <thead><tr><th>Mã Manifest</th><th>Điểm đến / tuyến</th><th>Số kiện</th><th>Trạng thái</th><th>Cập nhật</th></tr></thead>
          <tbody>{page.items.map(row => <tr key={row.id} aria-current={row.id === detail?.manifest.id ? 'true' : undefined}>
            <td data-label="Mã Manifest"><div className="sm-reference">
              <code id={'manifest-code-' + row.id}>{row.code}</code>
              <button aria-describedby={'manifest-code-' + row.id} disabled={locked} onClick={() => void open(row.id)}>Xem Manifest</button>
            </div></td>
            <td data-label="Điểm đến / tuyến">{row.route.destinationCode} · {row.route.serviceCode}</td>
            <td data-label="Số kiện">{row.itemCount}</td>
            <td data-label="Trạng thái"><span className="ops-state" data-checked={row.state !== 'DRAFT'}>{row.state === 'DRAFT' ? 'Draft' : 'Sealed'}</span> · v{row.version}</td>
            <td data-label="Cập nhật">{time(row.updatedAt)}</td>
          </tr>)}</tbody>
        </table>
      </div> : <p>{page.total ? 'Không còn Manifest ở trang này.' : 'Không có Manifest khớp bộ lọc.'}</p>}<nav className="si-pager" aria-label="Trang Manifest"><button disabled={locked || index === 0} onClick={() => reloadList(index - 1)}>Trang trước</button><span>Trang {index + 1}</span><button disabled={locked || !page.nextAfter} onClick={() => reloadList(index + 1, [...cursors.slice(0, index + 1), page.nextAfter ?? undefined])}>Trang sau</button></nav>{!page.canWrite && <p>Bạn đang có quyền xem. Cần quyền ghi Manifest tại Station/Hub để tạo hoặc chỉnh Draft.</p>}</>}
    {(creating || detail) && <section className="si-detail sm-detail" aria-labelledby="manifest-detail"><h2 ref={detailHeading} tabIndex={-1} id="manifest-detail">{creating ? 'Tạo Draft' : detail!.manifest.code}</h2>
      <div className="ops-task-grid"><div>
      {creating ? <fieldset disabled={locked}><label htmlFor="manifest-destination">Điểm đến / tuyến hiện hành</label><select id="manifest-destination" value={route?.linkId ?? ''} onChange={event => { if (!mayDiscard()) return; const selected = routes?.items.find(row => row.linkId === event.target.value); setRoute(selected); setEdited([]); setEligible(undefined); setLabels({}); setBarcode(''); if (selected) void loadEligible(selected); }}><option value="">Chọn điểm đến và tuyến</option>{routes?.items.map(row => <option key={row.linkId} value={row.linkId}>{row.destinationCode} · {row.serviceCode} · tuyến v{row.linkVersion}</option>)}</select>{routes?.nextAfter && <button onClick={() => void moreRoutes()}>Đọc thêm tuyến</button>}{routes && !routes.items.length && <p>Chưa có tuyến vật lý hiện hành được đăng ký.</p>}</fieldset> : <><dl><dt>Station/Hub lập Manifest</dt><dd>{site}</dd><dt>Điểm đến / tuyến</dt><dd>{detail!.manifest.route.destinationCode} · {detail!.manifest.route.serviceCode} · tuyến v{detail!.manifest.route.linkVersion}</dd><dt>Trạng thái</dt><dd>{detail!.manifest.state} · v{detail!.manifest.version}</dd><dt>Cập nhật</dt><dd>{time(detail!.manifest.updatedAt)}</dd></dl><button disabled={locked} onClick={() => void open(detail!.manifest.id)}>Tải lại chi tiết</button></>}
      {detail?.manifest.state === 'SEALED' ? <p role="status">Manifest đã Seal lúc {time(detail.manifest.seal!.sealedAt)}. Danh sách {detail.manifest.items.length} kiện được giữ nguyên. Seal là lịch sử đóng danh sách; không xác nhận người đang giữ kiện.</p> : canEdit && route ? <form onSubmit={event => { event.preventDefault(); if (!locked && barcode) void loadEligible(route, undefined, barcode); }}><fieldset disabled={locked}><label htmlFor="manifest-barcode">Quét hoặc nhập mã kiện đủ điều kiện</label>
        <input ref={scanField} id="manifest-barcode" className="ops-scan-input" enterKeyHint="go" autoComplete="off" pattern="AP-P-[0-9a-f]{32}"
          title="Nhập AP-P- và đúng 32 ký tự từ 0–9 hoặc a–f." spellCheck={false} autoCapitalize="none"
          aria-describedby={pendingScan ? 'manifest-scan-hint' : undefined}
          placeholder="AP-P-…" value={barcode} onChange={event => setBarcode(event.target.value)} />
        <button disabled={!barcode} type="submit">Quét / thêm kiện</button>
        {pendingScan && <>
          <p id="manifest-scan-hint" role="status">Ô quét còn mã. Hãy kiểm tra hoặc xóa mã trước khi lưu hay niêm phong.</p>
          <button type="button" onClick={() => {
            setBarcode('');
            scanField.current?.focus();
          }}>Xóa mã đang nhập</button>
        </>}
      </fieldset></form> : !creating && <p>Draft đang được xem theo quyền hiện hành.</p>}
      {error && !uncertain && <p role="alert">{error}</p>}
      <h3>{canEdit ? 'Danh sách đang chỉnh sửa' : 'Danh sách đã lưu'} · {edited.length} kiện</h3>{dirty && <p role="status">Có thay đổi chưa lưu. Lưu Draft trước khi Seal.</p>}
      {edited.length ? <div className="si-table"><table data-records="" className="sm-parcels"><caption>Danh sách kiện của Manifest</caption><thead><tr><th>Mã kiện</th><th>Quyết định</th>{canEdit && <th>Thao tác</th>}</tr></thead><tbody>{edited.map(row => <tr key={row.parcelId}><td data-label="Mã kiện"><code>{labels[row.parcelId] ?? '—'}</code></td><td data-label="Quyết định">v{row.decisionVersion}</td>{canEdit && <td data-label="Thao tác"><button disabled={locked} onClick={() => setEdited(previous => previous.filter(item => item.parcelId !== row.parcelId))}>Bỏ kiện</button></td>}</tr>)}</tbody></table></div> : <p>Có thể lưu bản nháp trống. Cần có kiện hợp lệ trước khi Seal.</p>}
      </div><aside className="ops-task-panel">
      <h3>Đối chiếu bảng kê</h3>
      <p>{site} · {edited.length} kiện</p>
      {canEdit && route && <button className="cp-primary" disabled={locked || pendingScan || !creating && !dirty} onClick={() => void submit(creating ? 'CREATE' : 'REPLACE')}>Lưu Draft</button>}
      {detail?.manifest.state === 'DRAFT' && <button className="cp-primary" disabled={locked || pendingScan || dirty || !detail.canSeal || !detail.manifest.items.length} onClick={() => setSealConfirm(true)}>Seal Manifest</button>}
      </aside></div>
      {canEdit && route && <section aria-labelledby="manifest-eligible">
        <h3 id="manifest-eligible">Kiện đủ điều kiện{eligible && ` · ${eligible.total}`}</h3>
        {eligible && <>
          {eligible.items.length ? <ul className="sm-eligible">{eligible.items.map(row => (
            <li key={row.reference.parcelId}>
              <code>{row.barcode}</code><span>Quyết định v{row.reference.decisionVersion}</span>
              <button disabled={locked || edited.length >= 200 || edited.some(item => item.parcelId === row.reference.parcelId)} onClick={() => setEdited(previous => [...previous, row.reference].sort((a, b) => a.parcelId.localeCompare(b.parcelId)))}>Thêm kiện</button>
            </li>
          ))}</ul> : <p>Không có kiện đủ điều kiện trong kết quả này.</p>}
          {eligible.nextAfter && <button disabled={locked} onClick={() => void loadEligible(route, eligible.nextAfter ?? undefined)}>Đọc thêm kiện đủ điều kiện</button>}
        </>}
        <button disabled={locked} onClick={() => void loadEligible(route)}>Tải lại tập đủ điều kiện</button>
      </section>}
    </section>}
    <dialog ref={dialog} className="sm-seal-dialog" aria-labelledby="manifest-seal-title" onCancel={event => { event.preventDefault(); setSealConfirm(false); }}><h2 id="manifest-seal-title">Xác nhận Seal Manifest</h2>{detail && <><p>{detail.manifest.code} · v{detail.manifest.version}</p><p>Điểm đến: <strong>{detail.manifest.route.destinationCode}</strong>. Danh sách: <strong>{detail.manifest.items.length} kiện</strong>.</p><ul>{detail.manifest.items.map(row => <li key={row.parcelId}><code>{labels[row.parcelId] ?? '—'}</code> · quyết định v{row.decisionVersion}</li>)}</ul><p>Sau Seal, danh sách kiện không thể chỉnh sửa. Seal không thay đổi người đang giữ kiện.</p><div><button disabled={writing} onClick={() => setSealConfirm(false)}>Quay lại đối chiếu</button><button className="cp-primary" disabled={writing} onClick={() => void submit('SEAL')}>Xác nhận Seal và khóa chỉnh sửa</button></div></>}</dialog>
  </section>;
}

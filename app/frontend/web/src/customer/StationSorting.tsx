import { readTogether } from './linehaul-refresh';
import { initialSite } from './operations-access';
import { useCallback, useEffect, useRef, useState } from 'react';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import type { SortingHistory, SortingItem, SortingPage, SortingResult } from './station-sorting';
import './station-inventory.css';
import './station-sorting.css';

const time = (v: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(v));
const labels = { UNSORTED: 'Chưa phân loại', READY: 'Đủ điều kiện Manifest', STALE: 'Quyết định cần cập nhật', ALLOCATED: 'Đã phân bổ Manifest' };
function message(e: unknown) {
  if (e instanceof CustomerApiError) {
    if (e.status === 401) return 'Phiên Operations đã hết hiệu lực. Vui lòng đăng nhập lại.';
    if (e.status === 403) return 'Bạn chưa có đủ quyền hiện hành tại Station/Hub này.';
    if (e.status === 404) return 'Không tìm thấy kiện hoặc kết quả yêu cầu trong phạm vi được phép.';
    if (e.status === 412) return 'Tuyến hoặc phiên bản quyết định đã thay đổi. Tải lại dữ liệu trước khi xác nhận.';
    if (e.status === 409) return 'Kiện đã được phân bổ hoặc yêu cầu có xung đột. Kiểm tra quyết định và Manifest hiện tại.';
    if (e.status === 400 || e.code === 'VALIDATION_FAILED') return 'Kiểm tra mã kiện, phiên bản tuyến và lý do phân loại lại.';
  }
  return 'Chưa đọc được nguồn phân loại hiện hành. Dữ liệu chưa khả dụng không được coi là danh sách trống.';
}
type Pending = { code: string; item: SortingItem; reason: string | null; key: string };
export default function StationSorting() {
  const [sites, setSites] = useState<{ code: string }[]>([]), [site, setSite] = useState(''), [barcode, setBarcode] = useState('');
  const [page, setPage] = useState<SortingPage>(), [selected, setSelected] = useState<SortingItem>(), [history, setHistory] = useState<SortingHistory>();
  const [reason, setReason] = useState(''), [error, setError] = useState(''), [receipt, setReceipt] = useState<SortingResult>();
  const [reading, setReading] = useState(true), [writing, setWriting] = useState(false), [uncertain, setUncertain] = useState(false);
  const [search, setSearch] = useState(''), [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0);
  const lifetime = useRef({ active: true }), generation = useRef(0), pending = useRef<Pending | undefined>(undefined);
  const detailHeading = useRef<HTMLHeadingElement>(null);
  const detailTrigger = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    const trigger = detailTrigger.current;
    if (!selected || !trigger) return;

    detailTrigger.current = null;
    const active = document.activeElement;
    if (active === trigger || active === document.body) {
      detailHeading.current?.focus();
    }
  }, [selected]);

  const clearPrivate = useCallback(() => {
    ++generation.current; pending.current = undefined; setPage(undefined); setSelected(undefined); setHistory(undefined); setReceipt(undefined);
    setReason(''); setBarcode(''); setSearch(''); setCursors([undefined]); setIndex(0); setUncertain(false); setReading(false); setWriting(false);
  }, []);
  const report = useCallback((e: unknown) => {
    if (e instanceof CustomerApiError && [401, 403].includes(e.status)) clearPrivate();
    setError(message(e));
  }, [clearPrivate]);
  const load = useCallback(async (code: string, query: string, pages: (string | undefined)[], position: number) => {
    const turn = ++generation.current, owner = lifetime.current;
    setReading(true); setError(''); setPage(undefined); setSelected(undefined); setHistory(undefined);
    try { const result = await operationsClient.listSorting(code, query || undefined, pages[position]); if (owner.active && turn === generation.current) { setPage(result); setSearch(query); setCursors(pages); setIndex(position); } }
    catch (e) { if (owner.active && turn === generation.current) report(e); }
    finally { if (owner.active && turn === generation.current) setReading(false); }
  }, [report]);
  useEffect(() => {
    const owner = { active: true }; lifetime.current = owner;
    void operationsClient.listSortingSites().then(items => { if (owner.active) { setSites(items); const code = initialSite(items); setSite(code); if (code) void load(code, '', [undefined], 0); else setReading(false); } }).catch(e => { if (owner.active) { report(e); setReading(false); } });
    return () => { owner.active = false; pending.current = undefined; };
  }, [load, report]);
  async function open(parcel: string, trigger: HTMLButtonElement) {
    const turn = ++generation.current, owner = lifetime.current; setReading(true); setError(''); setReceipt(undefined); setSelected(undefined); setHistory(undefined); setReason('');
    try {
      const [item, events] = await readTogether([
        operationsClient.readSorting(site, parcel),
        operationsClient.sortingHistory(site, parcel),
      ]);
      if (owner.active && turn === generation.current) {
        detailTrigger.current = trigger;
        setSelected(item);
        setHistory(events);
      }
    }
    catch (e) { if (owner.active && turn === generation.current) report(e); }
    finally { if (owner.active && turn === generation.current) setReading(false); }
  }
  async function complete(result: SortingResult, original: Pending, turn: number, owner: { active: boolean }) {
    if (!owner.active || turn !== generation.current) return;
    pending.current = undefined; setUncertain(false); setReceipt(result); setReason(''); setPage(undefined); setSelected(undefined); setHistory(undefined);
    try {
      const [items, item, events] = await readTogether([operationsClient.listSorting(original.code, search || undefined, cursors[index]), operationsClient.readSorting(original.code, original.item.parcelId), operationsClient.sortingHistory(original.code, original.item.parcelId)]);
      if (owner.active && turn === generation.current) { setPage(items); setSelected(item); setHistory(events); }
    } catch (e) { if (owner.active && turn === generation.current) report(e); }
  }
  async function submit() {
    if (writing || reading) return;
    if (!pending.current) {
      if (!selected?.canWrite || selected.readiness === 'ALLOCATED') return;
      if ((selected.expectedDecisionVersion ?? selected.currentDecision?.version ?? 0) > 0 && !reason.trim()) { setError('Nhập lý do xác nhận chặng hiện hành.'); return; }
      if (reason.length > 500 || reason !== reason.trim()) { setError('Lý do tối đa 500 ký tự, không có khoảng trắng thừa ở đầu hoặc cuối.'); return; }
      pending.current = { code: site, item: selected, reason: reason || null, key: crypto.randomUUID() };
    }
    const original = pending.current, turn = ++generation.current, owner = lifetime.current; setWriting(true); setError(''); setReceipt(undefined);
    try { await complete(await operationsClient.confirmSorting(original.code, original.item, original.reason, original.key), original, turn, owner); }
    catch (e) {
      if (owner.active && turn === generation.current) {
        const unknown = !(e instanceof CustomerApiError) || e.status === 0 || e.status >= 500;
        if (unknown) { setUncertain(true); setError('Chưa xác định được kết quả. Giữ nguyên yêu cầu và kiểm tra bằng khóa gốc; không gửi một yêu cầu mới.'); }
        else { pending.current = undefined; setUncertain(false); report(e); }
      }
    } finally { if (owner.active && turn === generation.current) setWriting(false); }
  }
  async function recover() {
    const original = pending.current; if (!original || writing) return;
    const turn = ++generation.current, owner = lifetime.current; setWriting(true); setError('');
    try { await complete(await operationsClient.sortingCommand(original.code, original.key, original.item.parcelId, original.item.expectedDecisionVersion ?? original.item.currentDecision?.version ?? 0), original, turn, owner); }
    catch (e) { if (owner.active && turn === generation.current) { if (e instanceof CustomerApiError && e.status === 404) setError('Chưa có kết quả committed cho khóa gốc. Tiếp tục kiểm tra hoặc thử lại đúng yêu cầu đang giữ.'); else report(e); } }
    finally { if (owner.active && turn === generation.current) setWriting(false); }
  }
  async function older() {
    if (!selected || !history?.nextBeforeVersion) return;
    const parcel = selected.parcelId, before = history.nextBeforeVersion, turn = ++generation.current, owner = lifetime.current; setReading(true); setError('');
    try { const next = await operationsClient.sortingHistory(site, parcel, before); if (owner.active && turn === generation.current) setHistory({ items: [...history.items, ...next.items], nextBeforeVersion: next.nextBeforeVersion }); }
    catch (e) { if (owner.active && turn === generation.current) report(e); }
    finally { if (owner.active && turn === generation.current) setReading(false); }
  }
  const busy = reading || writing, locked = busy || uncertain;
  return <section className="si-page ss-page" aria-labelledby="sorting-title">
    <header><h1 id="sorting-title">Phân loại kiện</h1><p>Kiểm tra kiện đang do Station/Hub giữ và xác nhận tuyến hiện hành.</p></header>
    <form onSubmit={e => { e.preventDefault(); setReceipt(undefined); void load(site, barcode, [undefined], 0); }}>
      <fieldset disabled={locked}><label htmlFor="sorting-site">Station/Hub được phân công</label><select id="sorting-site" value={site} onChange={e => { setSite(e.target.value); setBarcode(''); setReceipt(undefined); setReason(''); void load(e.target.value, '', [undefined], 0); }}>{!site && <option value="" disabled>Chọn điểm</option>}{sites.map(s => <option key={s.code} value={s.code}>{s.code}</option>)}</select><label htmlFor="sorting-barcode">Quét hoặc nhập mã kiện</label><input id="sorting-barcode" className="ops-scan-input" enterKeyHint="search" value={barcode} pattern="AP-P-[0-9a-f]{32}" title="Nhập AP-P- và đúng 32 ký tự từ 0–9 hoặc a–f." spellCheck={false} autoCapitalize="none" placeholder="AP-P-…" autoComplete="off" onChange={e => setBarcode(e.target.value)} /><button className="cp-primary" disabled={!site} type="submit">Tra cứu</button></fieldset>
    </form>
    {error && <p role="alert">{error}</p>}{busy && <p role="status">{writing ? 'Đang xác nhận kết quả…' : 'Đang đọc nguồn phân loại…'}</p>}
    {receipt && <p className="ss-success" role="status">Đã ghi nhận quyết định phiên bản {receipt.decision.version} lúc {time(receipt.decision.decidedAt)}. Khóa yêu cầu: <code>{receipt.receipt.operationId}</code>.</p>}
    {uncertain && pending.current && <section className="ss-unknown" aria-label="Yêu cầu chưa xác định kết quả"><p>Khóa gốc: <code>{pending.current.key}</code></p><button disabled={writing} onClick={() => void recover()}>Kiểm tra kết quả gốc</button><button disabled={writing} onClick={() => void submit()}>Thử lại đúng yêu cầu</button></section>}
    {!site && !busy && !error && <p>Chưa có Station/Hub được phân công để đọc tồn kho.</p>}
    {page && <><div className="si-results"><span>{page.total} kiện đang do Station/Hub giữ</span><button disabled={locked} onClick={() => void load(site, search, cursors, index)}>Tải lại danh sách</button></div>{page.items.length ? <div className="si-table"><table data-records=""><caption className="ss-caption">Tuyến và quyết định theo nguồn hiện hành</caption><thead><tr><th>Mã kiện</th><th>Điểm đến đề xuất</th><th>Quyết định hiện tại</th><th>Khả năng phân bổ</th><th>Chi tiết</th></tr></thead><tbody>{page.items.map(item => <tr key={item.parcelId}><td data-label="Mã kiện"><code>{item.barcode}</code></td><td data-label="Điểm đến đề xuất">{item.proposedRoute.destinationCode} · tuyến v{item.proposedRoute.linkVersion}</td><td data-label="Quyết định hiện tại">{item.currentDecision ? 'Phiên bản ' + item.currentDecision.version : 'Chưa có quyết định'}</td><td data-label="Khả năng phân bổ"><span className={'ss-readiness ss-' + item.readiness.toLowerCase()}>{labels[item.readiness]}</span></td><td data-label="Chi tiết"><button disabled={locked} onClick={e => void open(item.parcelId, e.currentTarget)}>Xem kiện</button></td></tr>)}</tbody></table></div> : <p>{search ? 'Không tìm thấy kiện trong tồn kho được phép xem.' : page.total ? 'Không còn kiện ở trang này.' : 'Station/Hub chưa có kiện trong tồn kho.'}</p>}<nav className="si-pager" aria-label="Trang kiện phân loại"><button disabled={locked || index === 0} onClick={() => void load(site, search, cursors, index - 1)}>Trang trước</button><span>Trang {index + 1}</span><button disabled={locked || !page.nextAfter} onClick={() => void load(site, search, [...cursors.slice(0, index + 1), page.nextAfter ?? undefined], index + 1)}>Trang sau</button></nav></>}
    {selected && <section className="si-detail ss-detail" aria-labelledby="sorting-detail"><h2 id="sorting-detail" ref={detailHeading} tabIndex={-1}><code>{selected.barcode}</code></h2><div className="ops-task-grid">
      <div className="si-detail"><dl><dt>Station/Hub đang giữ</dt><dd>{selected.stationCode}</dd><dt>Tuyến hiện hành</dt><dd>{selected.stationCode} → {selected.proposedRoute.destinationCode} · {selected.proposedRoute.serviceCode} · phiên bản tuyến {selected.proposedRoute.linkVersion}</dd><dt>Quyết định</dt><dd>{labels[selected.readiness]}{selected.currentDecision && <> · v{selected.currentDecision.version} · {time(selected.currentDecision.decidedAt)}</>}</dd></dl></div>
      <aside className="ops-task-panel">
      {selected.readiness === 'STALE' && <p role="alert">Quyết định cũ không còn khớp tuyến hiện hành. Cần phân loại lại trước khi đưa vào Manifest.</p>}
      {selected.readiness === 'ALLOCATED' ? <p>Kiện đang thuộc một Manifest. Phải bỏ khỏi Draft có thể chỉnh sửa trước khi phân loại lại; Manifest đã Seal giữ nguyên.</p> : !selected.canWrite ? <p>Bạn đang có quyền xem. Cần quyền phân loại hiện hành tại Station/Hub để xác nhận.</p> : <form onSubmit={e => { e.preventDefault(); void submit(); }}><fieldset disabled={locked}><label htmlFor="sorting-reason">Lý do{(selected.expectedDecisionVersion ?? selected.currentDecision?.version ?? 0) > 0 ? ' (bắt buộc)' : ' (nếu có)'}</label><textarea id="sorting-reason" maxLength={500} required={(selected.expectedDecisionVersion ?? selected.currentDecision?.version ?? 0) > 0} value={reason} onChange={e => setReason(e.target.value)} /><button className="cp-primary" type="submit">{selected.currentDecision ? 'Phân loại lại theo tuyến hiện hành' : 'Xác nhận tuyến'}</button></fieldset></form>}
      </aside></div>
      {history && <section aria-labelledby="sorting-history"><h3 id="sorting-history">Lịch sử quyết định</h3>{history.items.length ? <ol className="ss-history">{history.items.map(d => <li key={d.id}><strong>v{d.version} · {d.route.destinationCode} · tuyến v{d.route.linkVersion}</strong><span>{time(d.decidedAt)}</span><p>{d.reason ?? 'Không có lý do bổ sung.'}</p></li>)}</ol> : <p>Chưa có quyết định phân loại.</p>}{history.nextBeforeVersion !== null && <button disabled={locked} onClick={() => void older()}>Xem quyết định trước</button>}</section>}
    </section>}
  </section>;
}

import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { initialSite } from './operations-access';
import { operationsClient } from './operations-client';
import { CustomerApiError } from './client';
import { incidentTypeLabel } from './linehaul-incidents';
import { caseActionLabel, caseStateLabel, validCaseCommand } from './linehaul-incident-handling';
import type { CaseAction, CaseCommand, CaseDetail, CaseHistory, CaseInbox, CaseResult, HandlingReport } from './linehaul-incident-handling';
import { tripUuid } from './linehaul-planning';
import { readTogether } from './linehaul-refresh';

const invalidLookup = 'Nhập mã yêu cầu gốc hợp lệ. Mã phải là UUID gồm 36 ký tự.';

type Pending = { actor: string; site: string; key: string; command: CaseCommand };
type RecordFor<T> = { binding: string; value: T };
type Detail = { report: HandlingReport; handling: CaseDetail; history: CaseHistory };
// Same bounded current-tab recovery pattern as Station Release. No credentials
// or Ops notes in browser storage. Full reload reads current persisted facts;
// an operator may explicitly look up the original displayed request key.
const pendingRequests = new Map<string, Pending>();
operationsClient.subscribe(() => {
  const s = operationsClient.getSnapshot(), actor = s.status === 'authenticated' ? s.subject?.accountId : undefined;
  for (const [key, p] of pendingRequests) if (!actor || p.actor !== actor) pendingRequests.delete(key);
});
const time = (v: string | null) => v ? new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(v)) : 'Chưa có';
function message(e: unknown) {
  if (e instanceof CustomerApiError) {
    if (e.status === 401) return 'Phiên Operations đã hết hiệu lực. Vui lòng đăng nhập lại.';
    if (e.status === 403) return 'Bạn không còn đủ quyền xử lý tại địa điểm này. Dữ liệu đã được xóa khỏi màn hình.';
    if (e.status === 404) return 'Không tìm thấy hồ sơ trong phạm vi hiện hành.';
    if (e.status === 409 || e.status === 412) return 'Hồ sơ hoặc yêu cầu đã thay đổi. Đọc lại hiện trạng trước khi gửi yêu cầu mới.';
    if (e.status === 400 || e.status === 428) return 'Kiểm tra thao tác, lý do và phiên bản hồ sơ.';
  }
  return 'Nguồn xử lý chưa khả dụng. Tải lại để kiểm tra.';
}
const ambiguous = (e: unknown) => !(e instanceof CustomerApiError) || e.code === 'OUTCOME_UNKNOWN' || e.code === 'RESPONSE_INVALID' || e.status === 0 || e.status >= 500;
export default function LinehaulIncidentHandlingPanel({ onBusy }: { onBusy: (busy: boolean) => void }) {
  const session = useSyncExternalStore(operationsClient.subscribe, operationsClient.getSnapshot);
  const actor = session.status === 'authenticated' ? session.subject?.accountId ?? '' : '';
  const authority = session.status === 'authenticated' ? JSON.stringify(session.subject) : '';
  const [sites, setSites] = useState<RecordFor<{ code: string }[]>>(), [site, setSite] = useState('');
  const binding = [authority, site].join('|');
  const [pageRecord, setPage] = useState<RecordFor<CaseInbox>>(), [detailRecord, setDetail] = useState<RecordFor<Detail>>();
  const [receiptRecord, setReceipt] = useState<RecordFor<CaseResult>>(), [reasonRecord, setReason] = useState<RecordFor<string>>();
  const lookupInput = useRef<HTMLInputElement>(null);
  const [keyRecord, setKey] = useState<RecordFor<string>>(), [selectedAction, setAction] = useState<CaseAction>('ACKNOWLEDGE');
  const [reading, setReading] = useState(true), [writing, setWriting] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState('');
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [position, setPosition] = useState(0);
  const page = pageRecord?.binding === binding ? pageRecord.value : undefined, detail = detailRecord?.binding === binding ? detailRecord.value : undefined;
  const receipt = receiptRecord?.binding === binding ? receiptRecord.value : undefined, reason = reasonRecord?.binding === binding ? reasonRecord.value : '', lookupKey = keyRecord?.binding === binding ? keyRecord.value : '';
  const scopedSites = useMemo(() => sites?.binding === authority ? sites.value : [], [sites, authority]);
  const alive = useRef(false), generation = useRef(0), running = useRef(false);
  const owner = useRef(binding); owner.current = binding;
  const current = (turn: number, b: string) => alive.current && generation.current === turn && owner.current === b;
  const pending = [...pendingRequests.values()].find(p => p.actor === actor && p.site === site);
  const locked = reading || writing || uncertain;
  const clearPrivate = useCallback(() => {setPage(undefined);setDetail(undefined);setReceipt(undefined);setReason(undefined);setKey(undefined);}, []);
  const report = useCallback((failure: unknown) => {
    setError(message(failure));
    if (failure instanceof CustomerApiError && (failure.status === 401 || failure.status === 403)) {
      clearPrivate();setSites(undefined);setSite('');for (const [key, p] of pendingRequests) if (p.actor === actor) pendingRequests.delete(key);setUncertain(false);
    }
  }, [actor, clearPrivate]);
  const load = useCallback(async (code: string, b: string, pages: (string | undefined)[], index: number) => {
    const turn = ++generation.current;setReading(true);setError('');setPage(undefined);setDetail(undefined);setReason(undefined);
    try { const value = await operationsClient.listIncidentCases(code, pages[index]);if (alive.current && generation.current === turn && owner.current === b) {setPage({ binding: b, value });setCursors(pages);setPosition(index);} }
    catch (e) {if (alive.current && generation.current === turn && owner.current === b) report(e);}
    finally {if (alive.current && generation.current === turn && owner.current === b) setReading(false);}
  }, [report]);
  const directory = useCallback(async () => {
    const turn = ++generation.current;clearPrivate();setError('');setReading(true);
    for (const [key, p] of pendingRequests) if (p.actor !== actor) pendingRequests.delete(key);
    if (!actor) {setSites(undefined);setReading(false);return;}
    try {
      const items = await operationsClient.listIncidentSites();
      if (!alive.current || generation.current !== turn) return;
      setSites({ binding: authority, value: items });
      setSite(old => items.some(s => s.code === old) ? old : initialSite(items));
      // The first queue read releases the lock. Briefly enabling the site
      // selector between the two reads can drop keyboard focus on the next render.
      if (!items.length) setReading(false);
    } catch (failure) {
      if (alive.current && generation.current === turn) {
        report(failure);
        setReading(false);
      }
    }
  }, [actor, authority, clearPrivate, report]);
  useEffect(() => {alive.current = true;void directory();return () => {alive.current = false;};}, [directory]);
  useEffect(() => {
    setUncertain(!![...pendingRequests.values()].find(p => p.actor === actor && p.site === site));setReceipt(undefined);setReason(undefined);setKey(undefined);
    if (actor && site && scopedSites.some(s => s.code === site)) void load(site, binding, [undefined], 0);
    else if (scopedSites.length && !site) setReading(false);
  }, [actor, authority, site, scopedSites, binding, load]);
  // Read-only navigation may discard its own guarded read without losing a command.
  // Keep the focused mode control available; writes/unknown outcomes still lock it.
  useEffect(() => {onBusy(writing || uncertain);return () => onBusy(false);}, [writing, uncertain, onBusy]);
  async function open(id: string, b = binding) {
    const turn = ++generation.current;setReading(true);setError('');setDetail(undefined);setReason(undefined);
    try {
      const [r, handling, history] = await readTogether([operationsClient.readHandlingReport(site, id), operationsClient.readIncidentCase(site, id), operationsClient.readIncidentCaseHistory(site, id)]);
      const h = r.handlingAtReport;
      if (!h || h.caseId !== handling.case.caseId || h.policyVersion !== handling.case.policyVersion || h.ackDueAt !== handling.case.ackDueAt || h.resolutionDueAt !== handling.case.resolutionDueAt || history.caseId !== handling.case.caseId || history.total !== handling.case.version) throw new CustomerApiError('RESPONSE_INVALID');
      if (current(turn, b)) {setDetail({ binding: b, value: { report: r, handling, history } });setAction(handling.allowedActions[0] ?? 'ACKNOWLEDGE');}
    } catch (e) {if (current(turn, b)) {setPage(undefined);report(e);}}
    finally {if (current(turn, b)) setReading(false);}
  }
  async function moreHistory() {
    if (!detail?.history.nextAfterVersion || locked) return;
    const turn = ++generation.current, b = binding;setReading(true);setError('');
    try {const value = await operationsClient.readIncidentCaseHistory(site, detail.report.reportId, detail.history.nextAfterVersion);if (value.caseId !== detail.history.caseId || value.total !== detail.history.total) throw new CustomerApiError('RESPONSE_INVALID');if (current(turn, b)) setDetail({ binding: b, value: { ...detail, history: { ...value, items: [...detail.history.items, ...value.items] } } });}
    catch (e) {if (current(turn, b)) {setDetail(undefined);report(e);}}
    finally {if (current(turn, b)) setReading(false);}
  }
  async function finish(result: CaseResult, turn: number, b: string, original?: Pending) {
    if (!current(turn, b)) return;
    if (original) pendingRequests.delete([original.actor, original.site, original.command.reportId].join('|'));
    setUncertain(false);setReceipt({ binding: b, value: result });setKey({ binding: b, value: result.receipt.operationId });setReason(undefined);
    // A failed refresh cannot turn a verified committed receipt into an unknown command.
    setPage(undefined);
    try {const value = await operationsClient.listIncidentCases(site, cursors[position]);if (current(turn, b)) setPage({ binding: b, value });}
    catch (e) {if (current(turn, b)) report(e);return;}
    await open(result.case.reportId, b);
  }
  async function submit(retry = false) {
    if (running.current || !actor) return;
    let original = pending;
    if (!retry) {
      if (locked || original || !detail || !detail.handling.allowedActions.includes(selectedAction)) return;
      const command = { reportId: detail.report.reportId, expectedVersion: detail.handling.case.version, action: selectedAction, reason };
      if (!validCaseCommand(command)) {setError('Nhập lý do từ 1–1000 ký tự, không có ký tự điều khiển hoặc khoảng trắng đầu/cuối.');return;}
      original = { actor, site, key: crypto.randomUUID(), command };pendingRequests.set([actor, site, command.reportId].join('|'), original);
    }
    if (!original || original.actor !== actor || original.site !== site) return;
    const request = original, turn = ++generation.current, b = binding;running.current = true;setWriting(true);setError('');setKey({ binding: b, value: request.key });
    try {
      if (retry) {const fresh = await operationsClient.readIncidentCase(site, request.command.reportId);if (fresh.case.version !== request.command.expectedVersion || !fresh.allowedActions.includes(request.command.action)) {if (current(turn, b)) {setUncertain(true);setDetail(undefined);setError('Hiện trạng hoặc quyền đã đổi. Tiếp tục tra cứu yêu cầu gốc; chưa thể gửi lại.');}return;}}
      await finish(await operationsClient.writeIncidentCase(site, request.key, request.command), turn, b, request);
    } catch (e) {if (current(turn, b)) {if (ambiguous(e)) {setUncertain(true);setError('Chưa xác định kết quả. Giữ nguyên mã yêu cầu để tra cứu hoặc thử lại.');}else {pendingRequests.delete([request.actor, request.site, request.command.reportId].join('|'));setUncertain(false);setDetail(undefined);report(e);}}}
    finally {running.current = false;if (alive.current && owner.current === b) setWriting(false);}
  }
  async function recover() {
    if (running.current || !actor || !site) return;
    const original = pending, key = original?.key ?? lookupKey;
    if (!tripUuid(key)) {setError(invalidLookup);lookupInput.current?.focus();return;}
    const turn = ++generation.current, b = binding;running.current = true;setWriting(true);setError('');
    try {await finish(await operationsClient.recoverIncidentCase(site, key, original?.command), turn, b, original);}
    catch (e) {if (current(turn, b)) {if (e instanceof CustomerApiError && e.status === 404) {setUncertain(!!original);setError(original ? 'Chưa thấy biên nhận cho yêu cầu đang chờ. Kết quả chưa được xác định; không tạo yêu cầu mới thay thế.' : 'Chưa thấy biên nhận cho mã đã nhập. Kiểm tra mã yêu cầu và địa điểm. Thông báo này chỉ áp dụng cho việc tra cứu biên nhận.');}else report(e);}}
    finally {running.current = false;if (alive.current && owner.current === b) setWriting(false);}
  }
  const active = detail?.handling.case;
  return <section className="si-page sm-page st-page li-handling" aria-labelledby="incident-handling-title">
    <header><h1 id="incident-handling-title">Xử lý báo cáo chuyến</h1><p>Tiếp nhận, chuyển đầu kia của chuyến và kết thúc xử lý báo cáo theo quyền tại địa điểm.</p></header>
    <div className="si-filters"><label>Địa điểm xử lý<select value={site} disabled={locked} onChange={e => setSite(e.target.value)}><option value="" disabled>Chọn địa điểm</option>{scopedSites.map(s => <option key={s.code} value={s.code}>{s.code}</option>)}</select></label><button disabled={locked || !site} onClick={() => void load(site, binding, cursors, position)}>Tải lại hàng đợi</button><button disabled={locked} onClick={() => void directory()}>Kiểm tra lại địa điểm</button></div>
    {reading && <p role="status">Đang kiểm tra hồ sơ hiện hành…</p>}{error && <p role="alert" id="incident-handling-error">{error}</p>}
    {!reading && !scopedSites.length && !error && <p>Chưa có địa điểm trong phạm vi hiện hành.</p>}
    {uncertain && <div role="status"><p>Yêu cầu đang chờ xác định kết quả. Mã yêu cầu: {pending?.key ?? lookupKey}</p><button disabled={writing} onClick={() => void recover()}>Tra cứu yêu cầu gốc</button><button disabled={writing || !pending} onClick={() => void submit(true)}>Thử lại đúng yêu cầu</button></div>}

    {page && <><h2>Hàng đợi hiện hành</h2><p className="li-meta">{page.total} hồ sơ tại hàng đợi đã kiểm tra lúc {time(page.observedAt)}.</p><div className="si-table" role="region" aria-label="Hàng đợi xử lý báo cáo" tabIndex={0}><table data-records=""><caption>Hàng đợi xử lý báo cáo</caption><thead><tr><th>Gửi lúc</th><th>Trạng thái</th><th>Hạn tiếp nhận đầu tiên</th><th>Hạn kết thúc</th><th>Chi tiết</th></tr></thead><tbody>{page.items.map(row => <tr key={row.case.caseId}><td data-label="Gửi lúc">{time(row.case.createdAt)}</td><td data-label="Trạng thái">{caseStateLabel[row.case.state]}</td><td data-label="Hạn tiếp nhận đầu tiên">{time(row.case.ackDueAt)}{row.ackOverdue && ' · Quá hạn'}</td><td data-label="Hạn kết thúc">{time(row.case.resolutionDueAt)}{row.resolutionOverdue && ' · Quá hạn'}</td><td data-label="Chi tiết"><button disabled={locked} onClick={() => void open(row.case.reportId)}>Mở hồ sơ</button></td></tr>)}</tbody></table></div>{!page.items.length && <p>Chưa có hồ sơ trong hàng đợi đã kiểm tra.</p>}<nav aria-label="Trang hàng đợi"><button disabled={locked || position === 0} onClick={() => void load(site, binding, cursors, position - 1)}>Trang trước</button><button disabled={locked || !page.nextAfter} onClick={() => {if (page.nextAfter) void load(site, binding, [...cursors.slice(0, position + 1), page.nextAfter], position + 1);}}>Trang sau</button></nav></>}
    {detail && active && <section className="li-case" aria-labelledby="handling-case-detail"><header><h2 id="handling-case-detail">{incidentTypeLabel[detail.report.type]}</h2><p className="li-reference">Mã chuyến <code>{'AP-T-' + detail.report.tripId.replaceAll('-', '')}</code></p></header><p>{detail.report.reason}</p><dl className="li-facts"><div><dt>Hiện trạng xử lý</dt><dd>{caseStateLabel[active.state]} · Phiên bản {active.version}</dd></div><div><dt>Hàng đợi hiện tại</dt><dd>{operationsClient.incidentSiteCode(active.queueSiteId) ?? 'Địa điểm khác của chuyến'}</dd></div><div><dt>Hạn tiếp nhận đầu tiên</dt><dd>{time(active.ackDueAt)}{detail.handling.ackOverdue && ' · Quá hạn'}</dd></div><div><dt>Tiếp nhận đầu tiên</dt><dd>{time(active.firstAcknowledgedAt)}</dd></div><div><dt>Tiếp nhận tại đầu hiện tại</dt><dd>{time(active.queueAcknowledgedAt)}</dd></div><div><dt>Hạn kết thúc</dt><dd>{time(active.resolutionDueAt)}{detail.handling.resolutionOverdue && ' · Quá hạn'}</dd></div></dl>
      <p>Việc xử lý báo cáo không xác nhận hàng đã được nhận, đổi tuyến thực tế hoặc giao cho người nhận.</p>
      <h3>Thao tác tại địa điểm</h3>
      {detail.handling.allowedActions.length > 0 ? <form className="li-action" onSubmit={e => {e.preventDefault();void submit();}}><label>Thao tác<select disabled={locked} value={selectedAction} onChange={e => setAction(e.target.value as CaseAction)}>{detail.handling.allowedActions.map(a => <option key={a} value={a}>{caseActionLabel[a]}</option>)}</select></label><label>Lý do<textarea required disabled={locked} value={reason} maxLength={2000} onChange={e => setReason({ binding, value: e.target.value })} /></label><button className="cp-primary" disabled={locked || !reason}>{writing ? 'Đang ghi nhận…' : caseActionLabel[selectedAction]}</button></form> : <p>Hiện không có thao tác được phép tại địa điểm này.</p>}
      <h3>Lịch sử xử lý</h3><ol className="li-history">{detail.history.items.map(e => <li key={e.eventId}><p>{time(e.occurredAt)} · {e.action === 'REPORTED' ? 'Tài xế gửi báo cáo' : caseActionLabel[e.action]} · Phiên bản {e.version}</p><p>{e.reason}</p></li>)}</ol>{detail.history.nextAfterVersion && <button disabled={locked} onClick={() => void moreHistory()}>Tải thêm lịch sử</button>}
    </section>}
    {receipt && <section className="li-receipt" aria-labelledby="incident-command-receipt"><h2 id="incident-command-receipt">Biên nhận yêu cầu</h2><p role="status">Đã ghi nhận {caseActionLabel[receipt.event.action as CaseAction]}, phiên bản {receipt.case.version}{receipt.receipt.replayed ? ' · Biên nhận yêu cầu trước' : ''}.</p><p className="li-meta">Đây là kết quả của yêu cầu gốc. Hiện trạng hồ sơ được hiển thị riêng ở phần chi tiết.</p><details><summary>Chi tiết biên nhận</summary><dl className="li-receipt-facts"><dt>Mã yêu cầu</dt><dd><code>{receipt.receipt.operationId}</code></dd><dt>Phiên bản tại thời điểm ghi nhận</dt><dd>{receipt.case.version}</dd></dl></details></section>}
    <form className="si-filters li-recovery" aria-label="Tra cứu biên nhận yêu cầu" onSubmit={e => {e.preventDefault();void recover();}}><label>Mã yêu cầu gốc<input
      ref={lookupInput} value={pending?.key ?? lookupKey} disabled={reading || writing || !!pending}
      autoComplete="off" spellCheck={false} autoCapitalize="none" aria-invalid={error === invalidLookup}
      aria-describedby={error === invalidLookup ? 'incident-handling-error' : undefined}
      onChange={e => { if (error === invalidLookup) setError(''); setKey({ binding, value: e.target.value }); }} /></label><button disabled={reading || writing || !site || !(pending?.key ?? lookupKey)}>Tra cứu biên nhận</button></form>
  </section>;
}

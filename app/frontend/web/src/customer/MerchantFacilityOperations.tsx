import { useEffect, useRef, useState, type Ref } from 'react';
import { Link } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import type { BusinessContext } from './business-data';
import type { OrganizationManagementPage } from './business-management-data';
import type { MerchantFacility } from './merchant-facilities-data';
import type { BatchPage, HandoverBatch, ParcelPreparation, PreparationPage, WorkCheck, WorkOperation, WorkParcel } from './merchant-facility-work-data';
import { batchNames, preparationNames, workError } from './merchant-facility-work-data';

type Command = (operation: WorkOperation, run: (key: string) => Promise<unknown>, target?: string, after?: (value: unknown) => void) => void;
type CheckEditor = { draft?: WorkCheck; change: (next?: WorkCheck) => void; locked: boolean };
type CheckProps = {
  parcel: WorkParcel;
  check?: WorkCheck;
  batch: boolean;
  disabled: boolean;
  editor: CheckEditor;
  save: (c: WorkCheck) => void;
};
function ParcelCheckForm({ parcel, check, batch, disabled, editor, save }: CheckProps) {
  const select = useRef<HTMLSelectElement>(null);
  const dirty = editor.draft?.parcelId === parcel.id;
  const current = dirty ? editor.draft : check;
  const result = current?.result ?? '', note = current?.note ?? '';
  const locked = disabled || editor.locked || (!!editor.draft && !dirty);
  function update(nextResult: string, nextNote: string) {
    const unchanged = nextResult === (check?.result ?? '') && nextNote === (check?.note ?? '');
    editor.change(unchanged ? undefined : { parcelId: parcel.id, result: nextResult, note: nextNote });
  }
  const options = batch
    ? [['PRESENT', 'Có đủ kiện'], ['MISSING', 'Thiếu kiện'], ['VERIFY', 'Cần xác minh']]
    : [['OK', 'Đạt yêu cầu đóng gói'], ['VERIFY', 'Cần kiểm tra lại']];
  return <form className="fw-parcel" aria-label={'Kiểm tra kiện ' + parcel.parcelNumber} onSubmit={e => {
    e.preventDefault();
    if (!locked && result) save({ parcelId: parcel.id, result, note: note.trim() || null });
  }}>
    <div>
      <strong>Kiện {parcel.parcelNumber} · {parcel.facts.description}</strong>
      <code>AP-P-{parcel.id.replaceAll('-', '')}</code>
      <small>{parcel.facts.weightGrams.toLocaleString('vi-VN')} g · {parcel.facts.lengthMm / 10} × {parcel.facts.widthMm / 10} × {parcel.facts.heightMm / 10} cm</small>
      {dirty && <p role="status">Chưa lưu thay đổi. Lưu hoặc bỏ thay đổi của kiện này trước khi tiếp tục.</p>}
    </div>
    <fieldset disabled={locked}>
      <label>Kết quả kiện {parcel.parcelNumber}
        <select ref={select} aria-label={'Kết quả kiện ' + parcel.parcelNumber} required value={result} onChange={e => update(e.target.value, note)}>
          <option value="">Chưa kiểm tra</option>
          {options.map(([key, label]) => <option key={key} value={key}>{label}</option>)}
        </select>
      </label>
      <label>Ghi chú kiện {parcel.parcelNumber}
        <input maxLength={300} value={note} onChange={e => update(result, e.target.value)} />
      </label>
      <button className="pw-secondary">Lưu kiểm tra kiện {parcel.parcelNumber}</button>
      {dirty && <button type="button" className="pw-secondary" onClick={() => {
        editor.change();
        select.current?.focus();
      }}>Bỏ thay đổi kiện {parcel.parcelNumber}</button>}
    </fieldset>
  </form>;
}
function PreparationDetail({ context, editor, value, blocked, command, headingRef }: { context: BusinessContext; editor: CheckEditor; value: ParcelPreparation; blocked: boolean; command: Command; headingRef: Ref<HTMLHeadingElement> }) {
  const [reason, setReason] = useState('');
  return <section className="wf-card fw-detail"><header><div><h2 ref={headingRef} tabIndex={-1}>Chuẩn bị kiện hàng</h2><p>{value.shipmentCode} · {preparationNames[value.state]} · v{value.version}</p></div><Link to={'/merchant/' + context.organizationId + '/shipments/' + value.shipmentId}>Chi tiết vận đơn</Link></header><div className="fw-parcels">{value.parcels.map(p => <ParcelCheckForm key={p.id + ':' + value.version} parcel={p} editor={editor} check={value.checks.find(c => c.parcelId === p.id)} batch={false} disabled={!value.allowedActions.includes('CHECK')} save={c => command('PREPARATION_CHECK', key => customerClient.checkMerchantPreparation(context, value, c, key), value.id)} />)}</div>
    <div className="wf-form-actions">{value.allowedActions.includes('PACK') && <button className="pw-primary" disabled={blocked || value.checks.length !== value.parcels.length || value.checks.some(c => c.result !== 'OK')} onClick={() => command('PREPARATION_PACK', key => customerClient.transitionMerchantPreparation(context, value, 'PACK', null, key), value.id)}>Xác nhận đã đóng gói</button>}{value.allowedActions.includes('READY') && <button className="pw-primary" disabled={blocked} onClick={() => command('PREPARATION_READY', key => customerClient.transitionMerchantPreparation(context, value, 'READY', null, key), value.id)}>Sẵn sàng bàn giao nội bộ</button>}{value.allowedActions.includes('REOPEN') && <><label>Lý do kiểm tra lại<input maxLength={300} value={reason} onChange={e => setReason(e.target.value)} /></label><button className="pw-secondary" disabled={blocked || !reason.trim()} onClick={() => command('PREPARATION_REOPEN', key => customerClient.transitionMerchantPreparation(context, value, 'REOPEN', reason.trim(), key), value.id)}>Mở lại kiểm tra kiện</button></>}</div>
  </section>;
}
function ShipmentSelection({ context, site, blocked, original, command, close }: { context: BusinessContext; site: MerchantFacility; blocked: boolean; original?: HandoverBatch; command: Command; close: () => void }) {
  const [page, setPage] = useState(0), [data, setData] = useState<{ key: string; page?: OrganizationManagementPage; error?: string }>();
  const [selected, setSelected] = useState<Set<string>>(() => new Set(original?.shipments.map(s => s.shipmentId) ?? []));
  const key = [context.organizationId, context.authorityVersion, site.id, page].join(':');
  useEffect(() => { let live = true; void customerClient.readOrganizationManagement(context, new URLSearchParams({ facilityId: site.id, page: String(page) })).then(p => { if (live) setData({ key, page: p }); }).catch(e => { if (live) setData({ key, error: workError(e) }); }); return () => { live = false; }; }, [context, site.id, page, key]);
  const current = data?.key === key ? data : undefined;
  return <section className="wf-card fw-selection"><header><div><h2>{original ? 'Điều chỉnh danh sách kiện' : 'Tạo danh sách chuẩn bị bàn giao'}</h2><p>Chọn tối đa 20 vận đơn tại đúng địa điểm. Backend kiểm tra lại toàn bộ trước khi lưu.</p></div><button className="pw-secondary" disabled={blocked} onClick={close}>Đóng chọn vận đơn</button></header>{!current ? <p role="status">Đang tải nguồn vận đơn thật…</p> : current.error ? <p role="alert">{current.error}</p> : current.page && <><div className="wf-table-scroll"><table className="mw-list"><thead><tr><th>Chọn</th><th>Vận đơn</th><th>Kiện hàng</th></tr></thead><tbody>{current.page.items.map(i => <tr key={i.record.shipment.id}><td data-label="Chọn"><input type="checkbox" aria-label={'Chọn ' + i.record.shipment.code} disabled={blocked || !selected.has(i.record.shipment.id) && selected.size >= 20} checked={selected.has(i.record.shipment.id)} onChange={e => setSelected(previous => { const next = new Set(previous); if (e.target.checked) next.add(i.record.shipment.id); else next.delete(i.record.shipment.id); return next; })} /></td><td data-label="Vận đơn">{i.record.shipment.code}</td><td data-label="Kiện hàng">{i.record.shipment.parcels.length}</td></tr>)}</tbody></table></div><div className="wf-form-actions"><button className="pw-secondary" disabled={blocked || !page} onClick={() => setPage(n => n - 1)}>Vận đơn trước</button><button className="pw-secondary" disabled={blocked || !current.page.hasNext} onClick={() => setPage(n => n + 1)}>Vận đơn sau</button><span>Đã chọn {selected.size}/20</span><button className="pw-primary" disabled={blocked || !selected.size || selected.size > 20} onClick={() => command(original ? 'HANDOVER_ITEMS' : 'HANDOVER_CREATE', key => original ? customerClient.setMerchantHandoverItems(context, original, [...selected], key) : customerClient.createMerchantHandover(context, site.id, [...selected], key), original?.id, close)}>{original ? 'Lưu danh sách & đối chiếu lại' : 'Tạo danh sách đối chiếu'}</button></div></>}</section>;
}
function BatchDetail({ context, editor, batch, blocked, command, edit, headingRef }: { context: BusinessContext; editor: CheckEditor; batch: HandoverBatch; blocked: boolean; command: Command; edit: () => void; headingRef: Ref<HTMLHeadingElement> }) {
  const [reason, setReason] = useState(''), [downloading, setDownloading] = useState(false), [downloadError, setDownloadError] = useState('');
  async function download() { if (downloading || blocked) return; setDownloading(true); setDownloadError(''); try { const blob = await customerClient.downloadMerchantHandover(context, batch.id); const url = URL.createObjectURL(blob), a = document.createElement('a'); a.href = url; a.download = 'argopost-handover-' + batch.id + '.pdf'; a.click(); setTimeout(() => URL.revokeObjectURL(url), 1000); } catch (e) { setDownloadError(workError(e)); } finally { setDownloading(false); } }
  const total = batch.shipments.reduce((n, s) => n + s.parcels.length, 0), present = batch.checks.filter(c => c.result === 'PRESENT').length;
  return <section className="wf-card fw-detail"><header><div><h2 ref={headingRef} tabIndex={-1}>Đối chiếu danh sách bàn giao</h2><p>{batchNames[batch.state]} · {batch.shipments.length} vận đơn · {total} kiện</p></div><div className="wf-row-actions">{batch.allowedActions.includes('ITEMS') && <button className="pw-secondary" disabled={blocked} onClick={edit}>Điều chỉnh vận đơn</button>}<button className="pw-secondary" disabled={blocked || downloading} onClick={() => { void download(); }}>Tải danh sách PDF</button></div></header><p className="fw-boundary">Danh sách chuẩn bị của Merchant, không phải biên nhận Carrier. Đã đối chiếu có đủ {present}/{total} kiện.{editor.draft && ' Số liệu theo lần lưu gần nhất.'}</p>{downloadError && <p role="alert">{downloadError}</p>}
    {batch.shipments.map(s => <section className="fw-batch-shipment" key={s.shipmentId}><h3>{s.shipmentCode}</h3>{s.parcels.map(p => <ParcelCheckForm key={p.id + ':' + batch.version} parcel={p} editor={editor} check={batch.checks.find(c => c.parcelId === p.id)} batch disabled={!batch.allowedActions.includes('CHECK')} save={c => command('HANDOVER_CHECK', key => customerClient.checkMerchantHandover(context, batch, c, key), batch.id)} />)}</section>)}
    <div className="wf-form-actions">{batch.allowedActions.includes('READY') && <button className="pw-primary" disabled={blocked || present !== total} onClick={() => command('HANDOVER_READY', key => customerClient.transitionMerchantHandover(context, batch, 'READY', null, key), batch.id)}>Xác nhận sẵn sàng bàn giao</button>}{batch.state !== 'CANCELLED' && <label>Lý do mở lại / hủy danh sách<input maxLength={300} value={reason} onChange={e => setReason(e.target.value)} /></label>}{batch.allowedActions.includes('REOPEN') && <button className="pw-secondary" disabled={blocked || !reason.trim()} onClick={() => command('HANDOVER_REOPEN', key => customerClient.transitionMerchantHandover(context, batch, 'REOPEN', reason.trim(), key), batch.id)}>Mở lại đối chiếu</button>}{batch.allowedActions.includes('CANCEL') && <button className="pw-secondary" disabled={blocked || !reason.trim()} onClick={() => command('HANDOVER_CANCEL', key => customerClient.transitionMerchantHandover(context, batch, 'CANCEL', reason.trim(), key), batch.id)}>Hủy danh sách chuẩn bị</button>}</div>
    <details className="fw-history"><summary>Lịch sử thao tác nội bộ</summary><p>Mã danh sách <code>{batch.id}</code> · Phiên bản {batch.version}</p><ol>{batch.history.map((e, i) => <li key={i}><strong>{e.operation}</strong><time>{new Date(e.occurredAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</time><span>{e.reason}</span></li>)}</ol></details>
  </section>;
}
export function MerchantFacilityOperations({ context, site, onBlockedChange }: { context: BusinessContext; site: MerchantFacility; onBlockedChange?: (blocked: boolean) => void }) {
  const [mode, setMode] = useState<'PREPARATION' | 'HANDOVER'>(() => site.allowedActions.includes('READ_PREPARATION') ? 'PREPARATION' : 'HANDOVER');
  const [page, setPage] = useState(0), [filter, setFilter] = useState(''), [focus, setFocus] = useState(''), [revision, refresh] = useState(0);
  const [state, setState] = useState<{ key: string; work?: PreparationPage; batches?: BatchPage; preparation?: ParcelPreparation; batch?: HandoverBatch; error?: string }>();
  const [selecting, setSelecting] = useState<{ original?: HandoverBatch }>(), [busy, setBusy] = useState(false), [unknown, setUnknown] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const pending = useRef<{ operation: WorkOperation; key: string; target?: string } | undefined>(undefined), lock = useRef(false), mounted = useRef(true);
  const workspace = useRef<HTMLElement>(null);
  const detailHeading = useRef<HTMLHeadingElement>(null), listHeading = useRef<HTMLHeadingElement>(null);
  const reloadButton = useRef<HTMLButtonElement>(null);
  const focusRequest = useRef<{ target: 'detail' | 'list'; id: string; trigger: Element | null; scope: string } | null>(null);
  const scope = [context.organizationId, context.authorityVersion, site.id, mode].join(':');
  const key = [scope, page, filter, focus, revision].join(':');
  const readable = site.allowedActions.includes(mode === 'PREPARATION' ? 'READ_PREPARATION' : 'READ_HANDOVER');
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  useEffect(() => { if (!readable) return; let live = true; const load = mode === 'PREPARATION' ? focus ? customerClient.readMerchantPreparationWork(context, focus).then(preparation => ({ preparation })) : customerClient.listMerchantPreparationWork(context, site.id, page, filter || undefined).then(work => ({ work })) : focus ? customerClient.readMerchantHandover(context, focus).then(batch => ({ batch })) : customerClient.listMerchantHandovers(context, site.id, page, filter || undefined).then(batches => ({ batches })); void load.then(data => { if (live) setState({ key, ...data }); }).catch(e => { if (live) setState({ key, error: workError(e) }); }); return () => { live = false; }; }, [context, site.id, mode, page, filter, focus, key, readable]);
  useEffect(() => { if (!unknown) return; const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); }; window.addEventListener('beforeunload', warn); return () => window.removeEventListener('beforeunload', warn); }, [unknown]);
  const current = state?.key === key ? state : undefined;
  // A saved check advances the whole work version. Keep one correction in
  // scope so saving another row cannot silently discard it during the reload.
  const [pendingCheck, setPendingCheck] = useState<{ scope: string; value: WorkCheck }>();
  const detail = current?.preparation ?? current?.batch;
  const checkScope = key + ':' + detail?.version;
  const editor: CheckEditor = {
    draft: pendingCheck?.scope === checkScope ? pendingCheck.value : undefined,
    change: value => setPendingCheck(value ? { scope: checkScope, value } : undefined),
    locked: busy || unknown,
  };
  const blocked = editor.locked || !!editor.draft;

  useEffect(() => {
    const request = focusRequest.current;
    if (!request) return;
    if (!readable || request.scope !== scope) {
      focusRequest.current = null;
      return;
    }
    if (!current) return;
    focusRequest.current = null;
    if (document.activeElement !== document.body && document.activeElement !== request.trigger) return;

    if (current.error) {
      reloadButton.current?.focus();
    } else if (request.target === 'detail') {
      detailHeading.current?.focus();
    } else {
      const actions = workspace.current?.querySelectorAll<HTMLButtonElement>('button[data-work-id]');
      const rowAction = Array.from(actions ?? []).find(action => action.dataset.workId === request.id);
      (rowAction ?? listHeading.current)?.focus();
    }
  }, [current, readable, scope]);

  function openWork(id: string) {
    focusRequest.current = { target: 'detail', id, trigger: document.activeElement, scope };
    setFocus(id);
  }

  function returnToWorkList() {
    focusRequest.current = { target: 'list', id: focus, trigger: document.activeElement, scope };
    setFocus('');
  }
  useEffect(() => { onBlockedChange?.(blocked); return () => onBlockedChange?.(false); }, [blocked, onBlockedChange]);
  const command: Command = (operation, work, target, after) => {
    if (lock.current || unknown) return; lock.current = true; setBusy(true); setError(''); setNotice(''); const request = { operation, target, key: crypto.randomUUID() }; pending.current = request;
    void work(request.key).then(result => { if (!mounted.current) return; pending.current = undefined; setPendingCheck(undefined); after?.(result); setNotice('Đã lưu thao tác chuẩn bị nội bộ.'); refresh(n => n + 1); }).catch(e => { if (!mounted.current) return; setError(workError(e)); if (e instanceof CustomerApiError && e.code === 'OUTCOME_UNKNOWN') setUnknown(true); else pending.current = undefined; }).finally(() => { lock.current = false; if (mounted.current) setBusy(false); });
  };
  async function resolve() { const p = pending.current; if (!p || lock.current) return; lock.current = true; setBusy(true); try { const receipt = await customerClient.merchantWorkReceipt(context, p.operation, p.key); if (p.target && receipt.targetId !== p.target) throw new Error(); if (mounted.current) { setUnknown(false); setPendingCheck(undefined); pending.current = undefined; setSelecting(undefined); setError(''); setNotice('Đã xác nhận thao tác được lưu.'); setFocus(receipt.targetId); setMode(p.operation.startsWith('PREPARATION_') ? 'PREPARATION' : 'HANDOVER'); refresh(n => n + 1); } } catch { if (mounted.current) setError('Chưa xác định kết quả. Không gửi lại thao tác; giữ trang này để kiểm tra receipt.'); } finally { lock.current = false; if (mounted.current) setBusy(false); } }
  function changeMode(next: typeof mode) { if (blocked) return; setMode(next); setPage(0); setFilter(''); setFocus(''); setSelecting(undefined); }
  return <section className="fw-workspace" ref={workspace}><nav className="wf-tabs" aria-label="Công việc tại địa điểm"><button className="pw-secondary" aria-pressed={mode === 'PREPARATION'} disabled={blocked} onClick={() => changeMode('PREPARATION')}>Chuẩn bị kiện</button><button className="pw-secondary" aria-pressed={mode === 'HANDOVER'} disabled={blocked} onClick={() => changeMode('HANDOVER')}>Danh sách bàn giao nội bộ</button></nav>{error && <p role="alert" className="pw-panel">{error}</p>}{notice && <p role="status">{notice}</p>}{unknown && <button className="pw-secondary" disabled={busy} onClick={() => { void resolve(); }}>Kiểm tra kết quả chuẩn bị</button>}
    {!readable ? <p role="status">Chưa có quyền đọc công việc này tại địa điểm.</p> : <><div className="wf-toolbar"><div className="wf-row-actions">{focus && <button className="pw-secondary" disabled={blocked} onClick={returnToWorkList}>Về danh sách công việc</button>}<button className="pw-secondary" ref={reloadButton} disabled={blocked} onClick={() => refresh(n => n + 1)}>Làm mới công việc</button>{mode === 'HANDOVER' && site.allowedActions.includes('MANAGE_HANDOVER') && <button className="pw-primary" disabled={blocked || !!selecting} onClick={() => setSelecting({})}>Tạo danh sách bàn giao</button>}</div>{!focus && <label>Trạng thái chuẩn bị<select value={filter} disabled={blocked} onChange={e => { setFilter(e.target.value); setPage(0); }}><option value="">Tất cả trạng thái</option>{Object.entries(mode === 'PREPARATION' ? { NOT_STARTED: 'Chưa bắt đầu', ...preparationNames } : batchNames).map(([k, name]) => <option key={k} value={k}>{name}</option>)}</select></label>}</div>
    {selecting && <ShipmentSelection key={selecting.original?.id ?? 'new'} context={context} site={site} original={selecting.original} blocked={blocked} command={command} close={() => setSelecting(undefined)} />}
    {!current ? <p role="status">Đang tải công việc thực tại địa điểm…</p> : current.error ? <p role="alert">{current.error}</p> : current.preparation ? <PreparationDetail editor={editor} key={current.preparation.id + ':' + current.preparation.version} context={context} value={current.preparation} blocked={blocked} command={command} headingRef={detailHeading} /> : current.batch ? <BatchDetail editor={editor} key={current.batch.id + ':' + current.batch.version} context={context} batch={current.batch} blocked={blocked} command={command} headingRef={detailHeading} edit={() => setSelecting({ original: current.batch })} /> : <section className="wf-card"><h2 ref={listHeading} tabIndex={-1}>Danh sách công việc</h2><div className="wf-table-scroll"><table className="mw-list"><thead><tr><th>{mode === 'PREPARATION' ? 'Vận đơn' : 'Danh sách chuẩn bị'}</th><th>Kiện / Vận đơn</th><th>Trạng thái nội bộ</th><th>Thao tác</th></tr></thead><tbody>{current.work?.items.map(i => <tr key={i.shipmentId}><td data-label={mode === 'PREPARATION' ? 'Vận đơn' : 'Danh sách chuẩn bị'}>{i.shipmentCode}</td><td data-label="Kiện / Vận đơn">{i.parcelCount} kiện</td><td data-label="Trạng thái nội bộ">{i.preparation ? preparationNames[i.preparation.state] : 'Chưa bắt đầu chuẩn bị'}</td><td data-label="Thao tác">{i.preparation ? <button className="pw-secondary" disabled={blocked} data-work-id={i.preparation.id} onClick={() => openWork(i.preparation!.id)}>Xem chuẩn bị kiện</button> : site.allowedActions.includes('PREPARE_PARCELS') && <button className="pw-secondary" disabled={blocked} onClick={() => command('PREPARATION_CREATE', key => customerClient.createMerchantPreparationWork(context, i.shipmentId, key), undefined, result => setFocus((result as ParcelPreparation).id))}>Bắt đầu chuẩn bị</button>}</td></tr>)}{current.batches?.items.map(b => <tr key={b.id}><td data-label={mode === 'PREPARATION' ? 'Vận đơn' : 'Danh sách chuẩn bị'}>{b.shipments[0].shipmentCode}
      <time className="fw-batch-created" dateTime={b.createdAt}>{new Date(b.createdAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</time>
    </td><td data-label="Kiện / Vận đơn">{b.shipments.length} vận đơn · {b.shipments.reduce((n, s) => n + s.parcels.length, 0)} kiện</td><td data-label="Trạng thái nội bộ">{batchNames[b.state]}</td><td data-label="Thao tác"><button className="pw-secondary" disabled={blocked} data-work-id={b.id} onClick={() => openWork(b.id)}>Mở đối chiếu kiện</button></td></tr>)}</tbody></table></div>{!(current.work?.items.length || current.batches?.items.length) && <div className="wf-empty">Chưa có dữ liệu phù hợp tại địa điểm.</div>}<nav className="wf-form-actions" aria-label="Trang công việc địa điểm"><button className="pw-secondary" disabled={blocked || page === 0} onClick={() => setPage(n => n - 1)}>Công việc trước</button><span>Trang {page + 1}</span><button className="pw-secondary" disabled={blocked || !(current.work?.hasNext || current.batches?.hasNext)} onClick={() => setPage(n => n + 1)}>Công việc sau</button></nav></section>}
    </>}
  </section>;
}

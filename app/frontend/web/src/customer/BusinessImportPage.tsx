import { MerchantFacilityPicker } from './MerchantFacilityPicker';
import { OrganizationContactPicker } from './OrganizationContacts';
import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import type { BusinessImportJob, BusinessPreparationOperation } from './client';
import type { BusinessContext } from './business-data';
import { BusinessEntryMode } from './ShipmentEntryFields';
import { applyOrganizationContactRows, applyGridPaste, blankImportRow, exportCsv, flatCsvTemplate, hasImportData, importColumns, localCellIssues, rowFromPreparation, serverCsv } from './business-import-grid';
import type { ImportColumn, ImportGridRow } from './business-import-grid';
import { exportImportExcel, readImportFile } from './business-import-files';
import { duplicateSource, fieldName, ImportIcon, importErrorNames, ParcelDialog, WorksheetDialog, WorksheetGrid } from './ImportWorksheet';
import type { RowOutcome } from './ImportWorksheet';
import './business-preparations.css';
import './business-import.css';

const initialRows = () => Array.from({ length: 10 }, blankImportRow);
function unavailableRow() { const row = blankImportRow(); for (const column of importColumns) row.cells[column[0]] = ''; return row; }
type Grid = { rows: ImportGridRow[]; revision: number; past: ImportGridRow[][]; future: ImportGridRow[][] };
type Check = { revision: number; job: BusinessImportJob; rowIds: string[] };
type Pending = { operation: BusinessPreparationOperation; key: string; facilityId: string | null; target?: string; rowIds: string[]; revision: number };
const defaultColumns = importColumns.filter(c => !['senderCountry', 'recipientCountry'].includes(c[0])).map(c => c[0]);
function message(error: unknown) {
  const raw = error instanceof CustomerApiError ? error.code : error instanceof Error ? error.message : '';
  const code = ({ XLSX_ARCHIVE: 'XLSX_ZIP', XLSX_ACTIVE_CONTENT: 'XLSX_EXTERNAL', XLSX_EXPANSION: 'XLSX_BOUNDS', XLSX_RANGE: 'XLSX_LAYOUT', XLSX_PARCEL_LINK: 'XLSX_PARCELS' } as Record<string, string>)[raw] ?? raw;
  return ({ VALIDATION_FAILED: 'File không đúng cấu trúc hoặc vượt giới hạn. Kiểm tra dữ liệu và thử lại.', RESOURCE_NOT_FOUND: 'Không có quyền truy cập đợt nhập này.', BUSINESS_CONTEXT_UNAVAILABLE: 'Quyền doanh nghiệp đã thay đổi. Hãy tải lại Workspace.', PRECONDITION_STALE: 'Đợt nhập đã thay đổi. Mở lại từ lịch sử trước khi tiếp tục.', IMPORT_ROW_NOT_VALID: 'Dòng đã thay đổi trạng thái. Tải lại kết quả trước khi lưu.', OUTCOME_UNKNOWN: 'Chưa xác định kết quả ghi. Kiểm tra kết quả trước khi gửi thao tác mới.', FILE_HEADER: 'Header không khớp mẫu ArgoPost. Tải file mẫu và giữ nguyên tên cột.', FILE_COLUMNS: 'Số cột không khớp header.', FILE_QUOTES: 'Dấu nháy chưa đúng chuẩn CSV.', FILE_ROWS: 'Mỗi đợt nhận từ 1 đến 100 đơn.', FILE_SIZE: 'File vượt giới hạn: CSV 256 KiB, Excel 1 MiB.', FILE_EXTENSION: 'Chỉ hỗ trợ .csv và .xlsx; không nhận .xls hoặc macro.', PASTE_RANGE: 'Vùng dán vượt số cột hoặc giới hạn 100 dòng.', ROW_LOCKED: 'Vùng dán chứa dòng đã lưu nháp.', XLSX_RAW_PARCELS: 'Có dữ liệu kiện chưa đọc được. Sửa kiện hoặc xuất CSV để bảo toàn nội dung.', XLSX_TIMEOUT: 'Excel xử lý quá thời gian cho phép.', XLSX_FORMULA: 'Không nhận công thức Excel, kể cả công thức có kết quả lưu sẵn.', XLSX_EXTERNAL: 'Không nhận liên kết ngoài hoặc nội dung hoạt động trong Excel.', XLSX_SHEETS: 'Giữ các sheet DonHang, KienHang và HuongDan theo mẫu.', XLSX_CELL_TYPE: 'Kiểu ô chưa được hỗ trợ. Mã và điện thoại phải là văn bản.', XLSX_LAYOUT: 'Không nhận ô gộp, dòng/cột ẩn hoặc cấu trúc ngoài mẫu.', XLSX_PARCELS: 'Kiểm tra Liên kết kiện và số thứ tự kiện 2–5, không trùng hoặc bỏ số.', XLSX_INVALID: 'Không đọc được Excel. Hãy dùng .xlsx theo mẫu.', XLSX_BOUNDS: 'Excel vượt giới hạn giải nén hoặc số ô.', XLSX_ZIP: 'Cấu trúc Excel không hợp lệ hoặc không được hỗ trợ.' } as Record<string, string>)[code] ?? 'Chưa thực hiện được yêu cầu. Kiểm tra file hoặc kết nối và thử lại.';
}
function download(blob: Blob, name: string) { const url = URL.createObjectURL(blob), a = document.createElement('a'); a.href = url; a.download = name; a.click(); setTimeout(() => URL.revokeObjectURL(url), 1000); }
async function loadAll(context: BusinessContext, id: string, expectedFacility?: string | null): Promise<BusinessImportJob> {
  const first = await customerClient.readBusinessImport(context, id), rows = [...first.rows];
  // Only opening history has no original scope. An unscoped command must stay unscoped.
  if (expectedFacility !== undefined && first.facilityId !== expectedFacility) throw new Error('PRECONDITION_STALE');
  for (let page = 1; page < Math.ceil(first.totalRows / 20); page++) {
    const next = await customerClient.readBusinessImport(context, id, page);
    if (next.facilityId !== first.facilityId || next.version !== first.version || next.totalRows !== first.totalRows || next.updatedAt !== first.updatedAt) throw new Error('PRECONDITION_STALE');
    rows.push(...next.rows);
  }
  if (rows.length !== first.totalRows || new Set(rows.map(r => r.rowNumber)).size !== rows.length) throw new Error('FILE_ROWS');
  return { ...first, rows };
}

type ImportProgress = { booked: Map<string, string>; archived: Set<string>; next?: number };
async function readProgress(context: BusinessContext, job: BusinessImportJob, active: () => boolean): Promise<ImportProgress> {
  const drafts = job.rows.filter(row => row.preparationId);
  const ids = new Set(drafts.map(row => row.preparationId));
  if (ids.size !== job.createdRows || drafts.length !== ids.size) throw new Error('PRECONDITION_STALE');
  const booked = new Map<string, string>(), archived = new Set<string>();
  let total: string | undefined;
  for (let page = 0; ; page++) {
    if (!active()) throw new Error('SESSION_CHANGED');
    const data = await customerClient.readOrganizationManagement(context, new URLSearchParams({ batchId: job.id, page: String(page) }));
    if (Number(data.total) > job.createdRows || total !== undefined && total !== data.total) throw new Error('PRECONDITION_STALE');
    total = data.total;
    for (const item of data.items) {
      const { preparationId, id } = item.record.shipment;
      if (!item.source.importJobIds.includes(job.id) || !ids.has(preparationId) || booked.has(preparationId)) throw new Error('PRECONDITION_STALE');
      booked.set(preparationId, id);
    }
    if (!data.hasNext) break;
  }
  // A draft missing from this scope's shipment list may have been archived or moved.
  for (const row of drafts) {
    if (!row.preparationId || booked.has(row.preparationId)) continue;
    if (!active()) throw new Error('SESSION_CHANGED');
    const draft = await customerClient.readBusinessPreparation(context, row.preparationId);
    if (draft.state === 'BOOKED') throw new Error('PRECONDITION_STALE');
    if (draft.state === 'DRAFT') return { booked, archived, next: row.rowNumber };
    archived.add(row.preparationId);
  }
  return { booked, archived };
}

export function BusinessImportWorkspace({ context }: { context: BusinessContext }) {
  const [params] = useSearchParams(), id = params.get('job'), navigate = useNavigate(), base = '/merchant/' + context.organizationId;
  const [grid, setGrid] = useState<Grid>(() => ({ rows: initialRows(), revision: 0, past: [], future: [] })), [outcomes, setOutcomes] = useState<Record<string, RowOutcome>>({}), [check, setCheck] = useState<Check>();
  const [selected, setSelected] = useState<Set<string>>(new Set()), [search, setSearch] = useState(''), [visible, setVisible] = useState<ImportColumn[]>(defaultColumns), [active, setActive] = useState<{ id: string; column: ImportColumn }>();
  const location = useLocation();
  const [facilityId, setFacilityId] = useState<string | null>(() => {
    const hint: unknown = location.state;
    if (id || !hint || typeof hint !== 'object' || !('organizationId' in hint) || hint.organizationId !== context.organizationId) return null;
    return 'importFacilityId' in hint && typeof hint.importFacilityId === 'string' && hint.importFacilityId ? hint.importFacilityId : null;
  });
  const [dirty, setDirty] = useState(false);
  const [siteCheck, setSiteCheck] = useState<{ id: string; label: string | null }>();
  const [siteRevision, refreshSite] = useState(0);
  const site = siteCheck?.id === facilityId ? siteCheck : undefined;
  const canPreview = facilityId ? !!site?.label
    : context.permissions.includes('shipment.import') && context.permissions.includes('shipment.draft.read');
  const canSave = canPreview && (facilityId !== null || context.permissions.includes('shipment.draft.write'));
  const [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState(''), [fileName, setFileName] = useState('');
  const [dialog, setDialog] = useState<'templates' | 'export' | 'columns' | 'history'>(), [parcelRow, setParcelRow] = useState<string>(), [errorRow, setErrorRow] = useState<string>(), [history, setHistory] = useState<{ items: BusinessImportJob[]; page: number; hasNext: boolean }>(), [historyPage, setHistoryPage] = useState(0), [historyError, setHistoryError] = useState('');
  useEffect(() => {
    if (!facilityId) return;
    let live = true;
    void customerClient.readMerchantFacility(context, facilityId).then(result => {
      if (!live) return;
      const eligible = result.state === 'ACTIVE' && result.allowedActions.includes('IMPORT_DRAFTS');
      setSiteCheck({ id: facilityId, label: eligible ? [result.name, result.code].filter(Boolean).join(' · ') : null });
    }).catch(() => { if (live) setSiteCheck({ id: facilityId, label: null }); });
    return () => { live = false; };
  }, [context, facilityId, siteRevision]);
  const root = useRef<HTMLElement>(null), file = useRef<HTMLInputElement>(null), running = useRef(false), live = useRef(false), pending = useRef<Pending | undefined>(undefined), activeJob = useRef<string | undefined>(undefined), abort = useRef<AbortController | undefined>(undefined);
  const snapshot = useRef(customerClient.getSnapshot());
  const current = () => live.current && snapshot.current === customerClient.getSnapshot();
  const checked = !!check && check.revision === grid.revision, locked = new Set(Object.keys(outcomes).filter(key => outcomes[key].state === 'CREATED'));
  const job = checked && check.job.createdRows && !busy && !uncertain && check.job.id === id ? check.job : undefined;
  const [progress, setProgress] = useState<{ job: BusinessImportJob; data?: ImportProgress }>();
  const [attempt, refreshProgress] = useState(0);
  const progressResult = job && progress?.job === job ? progress : undefined;
  const bookings = progressResult?.data;
  const nextRow = bookings?.next && job?.rows[bookings.next - 1];
  useEffect(() => {
    if (!job) return;
    let active = true;
    const identity = customerClient.getSnapshot();
    const current = () => active && identity === customerClient.getSnapshot();
    void readProgress(context, job, current).then(data => { if (current()) setProgress({ job, data }); })
      .catch(() => { if (current()) setProgress({ job }); });
    return () => { active = false; };
  }, [context, job, attempt]);
  const dataRows = grid.rows.filter(r => hasImportData(r) || outcomes[r.id]);
  // An unrelated edit cannot resolve a duplicate organization/source key.
  const conflicts = dataRows.filter(row => duplicateSource(row, outcomes[row.id]));
  const toCheck = dataRows.filter(row => !locked.has(row.id) && !duplicateSource(row, outcomes[row.id]));
  const validSelected = checked ? check.rowIds.filter(key => selected.has(key) && outcomes[key]?.state === 'VALID') : [];
  const invalid = dataRows.filter(row => outcomes[row.id]?.state === 'INVALID');
  const localErrors = invalid.filter(row => Object.values(row.cells).some(Boolean));
  const keepSheet = dirty || localErrors.length > 0;
  useEffect(() => { live.current = true; abort.current = new AbortController(); return () => { live.current = false; abort.current?.abort(); }; }, []);
  useEffect(() => { if (!uncertain && !keepSheet) return; const warn = (e: BeforeUnloadEvent) => e.preventDefault(); window.addEventListener('beforeunload', warn); return () => window.removeEventListener('beforeunload', warn); }, [uncertain, keepSheet]);
  function install(data: BusinessImportJob, rowIds?: string[], revision?: number) {
    const ids = rowIds ?? data.rows.map(() => crypto.randomUUID());
    if (ids.length !== data.rows.length) throw new Error('PRECONDITION_STALE');
    const mapped = Object.fromEntries(data.rows.map((r, i) => [ids[i], { ...r, jobId: data.id }]));
    if (rowIds) { setOutcomes(v => ({ ...v, ...mapped })); setCheck({ job: data, rowIds: ids, revision: revision! }); }
    else {
      const rows = data.rows.map((r, i) => ({ ...(r.input ? rowFromPreparation(r.input) : unavailableRow()), id: ids[i] })), nextRevision = grid.revision + 1;
      setSearch(''); setFileName('Đợt nhập ' + data.id.slice(0, 8)); setActive(undefined);
      setGrid({ rows, revision: nextRevision, past: [], future: [] }); setCheck({ job: data, rowIds: ids, revision: nextRevision }); setOutcomes(mapped);
      setNotice(data.invalidRows ? 'Dòng lỗi trong lịch sử không lưu nội dung gốc. Mở lại file nguồn để sửa đầy đủ.' : '');
    }
    if (facilityId !== data.facilityId) setSiteCheck(undefined);
    setFacilityId(data.facilityId); setDirty(false); activeJob.current = data.id; pending.current = undefined; setUncertain(false); setSelected(new Set()); setError('');
    if (id !== data.id) navigate(base + '/imports?job=' + data.id, { replace: true });
  }
  useEffect(() => {
    if (!id || activeJob.current === id) return; let valid = true; setBusy(true); setError('');
    void loadAll(context, id).then(data => { if (valid && current()) install(data); }).catch(e => { if (valid && current()) setError(message(e)); }).finally(() => { if (valid && current()) setBusy(false); });
    return () => { valid = false; };
    // Scope remounts on Organization/authority changes. URL only loads a different job.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id, context]);
  useEffect(() => {
    if (dialog !== 'history') return; let valid = true; setHistory(undefined); setHistoryError('');
    void customerClient.listBusinessImports(context, historyPage).then(data => { if (valid && current()) setHistory(data); }).catch(e => { if (valid && current()) setHistoryError(message(e)); }); return () => { valid = false; };
  }, [dialog, historyPage, context]);
  function mutate(rows: ImportGridRow[]) {
    if (busy || uncertain) return;
    setDirty(true); setGrid(v => ({ rows, revision: v.revision + 1, past: [...v.past, v.rows].slice(-20), future: [] })); setCheck(undefined); setError(''); setNotice('Dữ liệu đã thay đổi. Kiểm tra lại trước khi lưu nháp.'); activeJob.current = undefined;
    if (id) navigate(base + '/imports', { replace: true });
  }
  function undo(redo = false) {
    if (busy || uncertain) return;
    setDirty(true); setGrid(v => { const stack = redo ? v.future : v.past; if (!stack.length) return v; return { rows: stack.at(-1)!, revision: v.revision + 1, past: redo ? [...v.past, v.rows].slice(-20) : v.past.slice(0, -1), future: redo ? v.future.slice(0, -1) : [...v.future, v.rows].slice(-20) }; });
    setCheck(undefined); activeJob.current = undefined; if (id) navigate(base + '/imports', { replace: true });
  }
  async function openFile(chosen: File) {
    if (running.current || uncertain || keepSheet && !window.confirm('Thay bảng hiện tại bằng nội dung tệp? Các dòng chưa lưu sẽ mất. Các bản nháp đã lưu được giữ nguyên.')) return;
    running.current = true; setBusy(true); setError('');
    try { const rows = await readImportFile(chosen, abort.current?.signal); if (current()) { setDirty(true); setGrid(v => ({ rows: rows.length ? rows : initialRows(), revision: v.revision + 1, past: [], future: [] })); setOutcomes({}); setCheck(undefined); setSelected(new Set()); setSearch(''); setFileName(chosen.name); setNotice('File đã mở. Kiểm tra dữ liệu trước khi lưu thành nháp.'); activeJob.current = undefined; if (id) navigate(base + '/imports', { replace: true }); } }
    catch (e) { if (current()) setError(message(e)); } finally { running.current = false; if (current()) setBusy(false); }
  }
  async function preview() {
    if (running.current || uncertain || !canPreview || !toCheck.length) return;
    let csv: string; try { csv = serverCsv(toCheck); } catch (e) { setError(message(e)); return; }
    running.current = true; setBusy(true); setError(''); const request: Pending = { operation: 'IMPORT_PREVIEW', facilityId, key: crypto.randomUUID(), rowIds: toCheck.map(r => r.id), revision: grid.revision }; pending.current = request; let written = false;
    try { const first = await customerClient.previewBusinessImport(context, csv, request.key, facilityId); written = true; request.target = first.id; const data = first.hasNext ? await loadAll(context, first.id, request.facilityId) : first; if (current()) { install(data, request.rowIds, request.revision); setNotice(data.validRows ? 'Chọn dòng hợp lệ để lưu nháp.' : 'Sửa các dòng lỗi rồi kiểm tra lại.'); } }
    catch (e) { if (current()) { const unknown = written || e instanceof CustomerApiError && (e.code === 'OUTCOME_UNKNOWN' || e.status >= 500); setUncertain(unknown); setError(unknown ? message(new Error('OUTCOME_UNKNOWN')) : message(e)); if (!unknown) pending.current = undefined; } }
    finally { running.current = false; if (current()) setBusy(false); }
  }
  async function commit() {
    if (!canSave || !check || !checked || !validSelected.length || running.current || uncertain || !window.confirm('Lưu ' + validSelected.length + ' dòng hợp lệ thành nháp doanh nghiệp? Chưa Booking hoặc bàn giao hàng.')) return;
    running.current = true; setBusy(true); setError(''); let job = check.job;
    for (let start = 0; start < validSelected.length; start += 20) {
      const chunk = validSelected.slice(start, start + 20).map(key => check.rowIds.indexOf(key) + 1);
      const request: Pending = { operation: 'IMPORT_COMMIT', facilityId: job.facilityId, key: crypto.randomUUID(), target: job.id, rowIds: check.rowIds, revision: grid.revision }; pending.current = request; let written = false;
      try {
        await customerClient.commitBusinessImport(context, job, chunk, request.key); written = true; job = await loadAll(context, job.id, request.facilityId);
        if (!current()) break; install(job, request.rowIds, request.revision); setGrid(v => ({ ...v, past: [], future: [] })); setNotice(job.conflictRows ? `Đã lưu ${job.createdRows} bản nháp. Bỏ qua ${job.conflictRows} dòng trùng nguồn.` : `Đã lưu ${job.createdRows} bản nháp trong đợt nhập. Chưa tạo vận đơn.`);
      } catch (e) {
        if (current()) { const unknown = written || e instanceof CustomerApiError && (e.code === 'OUTCOME_UNKNOWN' || e.status >= 500); setUncertain(unknown); setError(unknown ? message(new Error('OUTCOME_UNKNOWN')) : message(e)); if (!unknown) { pending.current = undefined; setCheck(undefined); } } break;
      }
    }
    running.current = false; if (current()) setBusy(false);
  }
  async function resolve() {
    const request = pending.current; if (!request || running.current) return; running.current = true; setBusy(true);
    try { const receipt = await customerClient.businessPreparationReceipt(context, request.operation, request.key); if (request.target && receipt.targetId !== request.target) throw new Error(); const data = await loadAll(context, receipt.targetId, request.facilityId); if (current()) { install(data, request.rowIds, request.revision); setGrid(v => ({ ...v, past: [], future: [] })); setNotice('Đã đối chiếu kết quả. Không cần gửi lại.'); } }
    catch { if (current()) setError('Chưa xác nhận được kết quả. Giữ trang này và kiểm tra lại; không gửi thao tác mới.'); }
    finally { running.current = false; if (current()) setBusy(false); }
  }
  async function saveFile(format: 'csv' | 'xlsx', template: boolean, errorsOnly = false) {
    if (running.current) return; running.current = true; setBusy(true); setError('');
    try {
      const rows = errorsOnly ? localErrors : dataRows;
      const blob = format === 'xlsx' ? await exportImportExcel(rows, template, abort.current?.signal)
        : new Blob([template ? flatCsvTemplate() : exportCsv(rows)], { type: 'text/csv;charset=utf-8' });
      if (current()) { download(blob, 'argopost-business-' + (template ? 'mau' : errorsOnly ? 'can-sua' : 'du-lieu') + '.' + format); setDialog(undefined); }
    }
    catch (e) { if (current()) { setDialog(undefined); setError(message(e)); } } finally { running.current = false; if (current()) setBusy(false); }
  }
  function openHistory(jobId: string) {
    if (keepSheet && !window.confirm('Thay bảng bằng đợt nhập đã lưu? Các dòng chưa lưu sẽ mất.')) return;
    setDialog(undefined); activeJob.current = undefined;
    if (jobId !== id) { navigate(base + '/imports?job=' + jobId); return; }
    setBusy(true); void loadAll(context, jobId).then(data => { if (current()) install(data); }).catch(e => { if (current()) setError(message(e)); }).finally(() => { if (current()) setBusy(false); });
  }
  const focusRow = grid.rows.find(r => r.id === active?.id), detail = grid.rows.find(r => r.id === errorRow), parcel = grid.rows.find(r => r.id === parcelRow);
  const hasFile = !!fileName || checked;
  const step = checked && (check.job.validRows || !check.job.invalidRows && !check.job.conflictRows) ? 3 : dataRows.length ? 2 : 1;
  const firstIssue = checked ? (invalid[0] ?? conflicts[0])?.id : conflicts[0]?.id;
  const detailChecked = checked || !!detail && duplicateSource(detail, outcomes[detail.id]);
  function editCell(row: ImportGridRow, column: ImportColumn) {
    setSearch(''); setErrorRow(undefined);
    if (!visible.includes(column)) setVisible(importColumns.map(c => c[0]).filter(key => key === column || visible.includes(key)));
    requestAnimationFrame(() => {
      const cell = root.current?.querySelector<HTMLInputElement>(`input[data-ig-row="${row.id}"][data-ig-field="${column}"]`);
      cell?.focus({ preventScroll: true });
      cell?.scrollIntoView({ block: 'center', inline: 'start' });
    });
  }
  const summary = [dataRows.length, checked ? check.job.validRows : '—', checked ? invalid.length : '—', dataRows.filter(r => locked.has(r.id)).length, checked || conflicts.length ? conflicts.length : '—'];
  return <section className="ig-workspace bp-workspace" ref={root} aria-busy={busy}>
    <div className="ig-heading"><h1>Nhập đơn hàng từ file</h1><div className="ig-heading-actions">{hasFile && <button className="pw-secondary" disabled={busy || uncertain} onClick={() => setDialog('templates')}><ImportIcon name="down" />Tải file mẫu</button>}<button className="pw-secondary" disabled={busy || uncertain} onClick={() => { setHistoryPage(0); setDialog('history'); }}><ImportIcon name="history" />Lịch sử nhập file</button></div></div>
    <BusinessEntryMode base={base} mode="import" canImport={context.permissions.includes('shipment.import')} blocked={busy || uncertain} confirmLeave={() => !keepSheet || window.confirm('Chuyển sang tạo thủ công? Các dòng chưa lưu sẽ mất.')} />
    {hasFile && <dl className="bp-import-totals ig-totals">{['Tổng dòng', 'Hợp lệ', 'Cần sửa', 'Đã lưu nháp', 'Trùng nguồn'].map((label, i) => <div key={label}><dt>{label}</dt><dd>{summary[i]}</dd></div>)}</dl>}
    {job && <section className="ig-jump ig-progress" aria-label="Tiến độ đặt đơn">
      {!progressResult ? <span role="status">Đang đối chiếu vận đơn của đợt nhập…</span> : <>
        {bookings ? <span role="status">Đã đặt {bookings.booked.size}/{job.createdRows} nháp trong phạm vi xem · Đợt {job.id.slice(0, 8)}
          {bookings.archived.size > 0 && ' · Đã xác minh lưu trữ ' + bookings.archived.size}
          {nextRow && ' · Còn ' + (job.createdRows - bookings.booked.size - bookings.archived.size) + ' dòng cần xem lại'}
        </span> : <span role="alert">Chưa xác minh được các vận đơn trong đợt nhập. Kiểm tra lại trước khi đặt đơn.</span>}
        <button type="button" className="pw-text-link" onClick={() => { setProgress(undefined); refreshProgress(v => v + 1); }}>{bookings ? 'Cập nhật tiến độ' : 'Thử lại'}</button>
        {!!bookings?.booked.size && <Link className="pw-secondary" to={base + '/shipments?batchId=' + job.id} target={keepSheet ? '_blank' : undefined} rel="noopener noreferrer">Xem vận đơn và nhãn</Link>}
        {nextRow && <Link className="pw-primary" to={base + '/create?draft=' + nextRow.preparationId + '&step=review&job=' + job.id} target={keepSheet ? '_blank' : undefined} rel="noopener noreferrer">Xem nháp tiếp theo · Dòng {grid.rows.findIndex(row => row.id === check?.rowIds[nextRow.rowNumber - 1]) + 1}</Link>}
      </>}
    </section>}
    <div className={hasFile ? 'mw-intake-compact' : 'mw-intake-start'}>
      <section className="mw-section mw-upload">
      {!hasFile && <><h2>Tải bảng đơn hàng</h2><ol className="ig-steps" aria-label="Tiến trình nhập đơn">
      {['Chọn tệp', 'Kiểm tra', 'Tạo nháp'].map((label, index) =>
        <li key={label} aria-current={index + 1 === step ? 'step' : undefined}><span>{index + 1}</span>{label}</li>)}
    </ol></>}
    <div className="ig-intake"><section className="ig-facility-scope"><h3>Kho / địa điểm của đợt nhập</h3><p role="status">{facilityId
        ? !site ? 'Đang kiểm tra quyền nhập tại kho…' : site.label ?? 'Không thể xác minh quyền nhập tại kho này. Kiểm tra lại quyền trước khi tiếp tục.'
        : canPreview ? 'Chưa gắn địa điểm' : 'Chọn kho được phép nhập đơn trước khi kiểm tra dữ liệu.'}</p>
      {site?.label === null && <button type="button" className="pw-secondary" disabled={busy || uncertain} onClick={() => { setSiteCheck(undefined); refreshSite(v => v + 1); }}>Kiểm tra lại quyền</button>}
      {locked.size > 0 && <p className="se-hint">Đợt nhập đã có nháp được lưu nên không thể đổi kho / địa điểm. Mở file cho một đợt mới nếu cần đổi; các nháp đã lưu được giữ nguyên.</p>}<MerchantFacilityPicker context={context} value={facilityId} purpose="IMPORT" disabled={busy || uncertain || locked.size > 0} select={site => { if (busy || uncertain || locked.size || !window.confirm('Đổi địa điểm của đợt nhập? Cần kiểm tra lại trước khi lưu nháp; nội dung các dòng được giữ nguyên.')) return; setFacilityId(site?.id ?? null); setSiteCheck(undefined); refreshSite(v => v + 1); mutate(grid.rows); }} /></section>
      <button type="button" className="ig-file-drop" aria-label="Mở file" disabled={busy || uncertain} onClick={() => file.current?.click()}
        onDragOver={e => e.preventDefault()} onDrop={e => {
          e.preventDefault();
          if (busy || uncertain) return;
          if (e.dataTransfer.files.length !== 1) { setError('Chọn một tệp CSV hoặc Excel mỗi lần nhập.'); return; }
          void openFile(e.dataTransfer.files[0]);
        }}>
        {hasFile ? <><ImportIcon name="file" />Mở tệp khác</> : <>
          <ImportIcon name="file" /><strong>Chọn tệp Excel hoặc CSV</strong>
          <span>Kéo tệp vào đây hoặc mở từ thiết bị.</span>
          <span className="mw-select-file">Chọn tệp</span></>}
      </button>
    </div>
      </section>
      {!hasFile && <aside className="mw-section mw-file-guide">
        <h2>Chuẩn bị trước khi nhập</h2>
        <button className="pw-secondary" disabled={busy || uncertain} onClick={() => setDialog('templates')}><ImportIcon name="down" />Tải file mẫu</button>
        <dl>
          <div><dt>Định dạng tệp</dt><dd>Excel .xlsx tối đa 1 MiB hoặc CSV UTF-8 tối đa 256 KiB.</dd></div>
          <div><dt>Kiểm tra cột dữ liệu</dt><dd>Giữ tên cột theo mẫu. Đặt số điện thoại và mã đơn ở dạng văn bản để giữ số 0 đầu.</dd></div>
          <div><dt>Đơn hàng và kiện</dt><dd>Tối đa 100 đơn, mỗi đơn tối đa 5 kiện. Mỗi đơn cần một mã riêng trong cùng nguồn.</dd></div>
        </dl>
      </aside>}
    </div>
    <details className="ig-contact-copy"><summary>Áp dụng danh bạ cho dòng được chọn</summary><p className="se-hint">Chỉ thay các ô liên hệ trong dòng được chọn, chưa lưu nháp hoặc Booking.</p>{(['sender', 'recipient'] as const).map(kind => <section key={kind}><h3>{kind === 'sender' ? 'Người gửi' : 'Người nhận'}</h3><OrganizationContactPicker selectionVersion={String(grid.revision) + ':' + [...selected].sort().join(',')} context={context} kind={kind === 'sender' ? 'SENDER' : 'RECIPIENT'} facilityId={facilityId} disabled={busy || uncertain || !selected.size || [...selected].some(id => locked.has(id))} value={{ name: '', phone: '', address: { country: 'VN', administrativeArea: '', locality: '', addressLine: '' } }} change={contact => { if (busy || uncertain || !window.confirm('Thay liên hệ cho ' + selected.size + ' dòng được chọn? Nội dung cũ trong các ô này sẽ được thay.')) return; try { mutate(applyOrganizationContactRows(grid.rows, selected, locked, kind, contact)); } catch (e) { setError(message(e)); } }} /></section>)}</details>
    <input ref={file} className="ig-file-input" tabIndex={-1} type="file" aria-label="Chọn file CSV hoặc Excel" accept=".csv,.xlsx,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" disabled={busy || uncertain} onChange={e => { const chosen = e.target.files?.[0]; e.target.value = ''; if (chosen) void openFile(chosen); }} />
    {error && <div role="alert" className="cp-notice cp-error">{error}
      {id && !busy && !uncertain && !checked && <button type="button" className="pw-secondary" onClick={() => openHistory(id)}>Tải lại đợt nhập</button>}
    </div>}{uncertain && <button className="pw-secondary" disabled={busy} onClick={() => { void resolve(); }}>Kiểm tra kết quả nhập</button>}
    {firstIssue && <div className="ig-jump">
      <span>{checked && invalid.length > 0 ? 'Sửa dòng lỗi rồi kiểm tra lại.' : 'Mã đơn đã có trong hệ thống. Kiểm tra bản nháp trước khi sửa mã.'}
        {checked && check.job.validRows > 0 ? ' Bạn có thể lưu riêng các dòng hợp lệ.' : checked && invalid.length && conflicts.length ? ' Hệ thống sẽ bỏ qua mã đơn trùng nguồn.' : ''}</span>
      {checked && localErrors.length > 0 && localErrors.length === invalid.length &&
        <button type="button" className="pw-secondary" disabled={busy || uncertain}
          onClick={() => { void saveFile(localErrors.some(row => row.rawParcels) ? 'csv' : 'xlsx', false, true); }}>Tải {localErrors.length} dòng cần sửa</button>}
      <button type="button" className="pw-secondary" disabled={busy || uncertain}
        onClick={() => { setSearch(''); setErrorRow(firstIssue); }}>Xem lỗi dòng {grid.rows.findIndex(row => row.id === firstIssue) + 1}</button>
    </div>}
    <div className="ig-sheet">
      <header className="mw-grid-title"><h2>{fileName || 'Nhập trực tiếp'}</h2>
        <span>{locked.size ? 'Chọn “Xem lại đơn” để kiểm tra bản nháp và lấy báo giá.' : hasFile ? 'Kiểm tra từng dòng trước khi lưu nháp.' : 'Dán từ Excel hoặc nhập vào ô bên dưới.'}</span></header>
      <div className="ig-toolbar"><label className="ig-search"><ImportIcon name="search" /><input aria-label="Tìm trong bảng nhập" placeholder="Tìm mã đơn, người nhận, số điện thoại…" value={search} onChange={e => setSearch(e.target.value)} /></label><div className="ig-tools">
      <button title="Hoàn tác" aria-label="Hoàn tác" disabled={busy || uncertain || !grid.past.length} onClick={() => undo()}><ImportIcon name="undo" /></button><button title="Làm lại" aria-label="Làm lại" disabled={busy || uncertain || !grid.future.length} onClick={() => undo(true)}><ImportIcon name="redo" /></button>
      <button title="Thêm dòng" aria-label="Thêm dòng" disabled={busy || uncertain || grid.rows.length >= 100} onClick={() => mutate([...grid.rows, blankImportRow()])}><ImportIcon name="plus" /></button><button title="Xóa dòng được chọn khỏi bảng" aria-label="Xóa dòng được chọn khỏi bảng" disabled={busy || uncertain || !selected.size} onClick={() => { if (window.confirm('Bỏ dòng được chọn khỏi bảng? Không xóa bản nháp đã lưu.')) { mutate(grid.rows.filter(r => !selected.has(r.id))); setSelected(new Set()); } }}><ImportIcon name="trash" /></button>
      <button title="Chọn cột hiển thị" aria-label="Chọn cột hiển thị" disabled={busy} onClick={() => setDialog('columns')}><ImportIcon name="columns" /></button><button title="Xuất bảng hiện tại" aria-label="Xuất bảng hiện tại" disabled={busy || uncertain || !dataRows.length} onClick={() => setDialog('export')}><ImportIcon name="down" /></button><button title="Toàn màn hình" aria-label="Toàn màn hình" onClick={() => { const action = document.fullscreenElement ? document.exitFullscreen() : root.current?.requestFullscreen(); void action?.catch(() => setError('Trình duyệt chưa cho phép toàn màn hình.')); }}><ImportIcon name="expand" /></button>
    </div></div><div className="ig-formula"><span>{active ? (visible.indexOf(active.column) + 1) + ':' + (grid.rows.findIndex(r => r.id === active.id) + 1) : '—'}</span><i>fx</i><output>{focusRow && active ? focusRow.cells[active.column] : 'Chọn một ô để xem nội dung đầy đủ'}</output></div>
      <WorksheetGrid bookings={bookings} rows={grid.rows} outcomes={outcomes} checked={checked} selected={selected} visible={visible} search={search} busy={busy || uncertain} base={base} keepSheet={keepSheet} select={(key, yes) => setSelected(v => { const next = new Set(v); if (yes) next.add(key); else next.delete(key); return next; })} selectVisible={(keys, yes) => setSelected(v => { const next = new Set(v); keys.forEach(key => { if (yes) next.add(key); else next.delete(key); }); return next; })} edit={(key, field, value) => { if (locked.has(key) || value.length > 4000) return; mutate(grid.rows.map(r => r.id === key ? { ...r, cells: { ...r.cells, [field]: value }, ...(importColumns.find(c => c[0] === field)?.[3] === 'parcel' ? { rawParcels: undefined } : {}) } : r)); }} paste={(key, field, value) => { if (search.trim()) { setError('Xóa tìm kiếm trước khi dán nhiều ô để tránh sửa dòng đang ẩn.'); return; } try { mutate(applyGridPaste(grid.rows, key, field, value, visible, locked)); } catch (e) { setError(message(e)); } }} active={(key, column) => setActive({ id: key, column })} parcels={setParcelRow} errors={setErrorRow} />
    </div>
    {!hasFile && <dl className="bp-import-totals ig-totals">{['Tổng dòng', 'Hợp lệ', 'Cần sửa', 'Đã lưu nháp', 'Trùng nguồn'].map((label, i) => <div key={label}><dt>{label}</dt><dd>{summary[i]}</dd></div>)}</dl>}
    <div className="ig-footer"><div className="ig-footer-note"><span role="status">{notice || 'Tối đa 100 đơn · 5 kiện/đơn. Kiểm tra rồi chọn dòng hợp lệ để lưu nháp.'}</span></div><div className="ig-submit"><button className={checked ? 'pw-secondary' : 'pw-primary'} disabled={busy || uncertain || !canPreview || !toCheck.length} onClick={() => { void preview(); }}><ImportIcon name="check" />Kiểm tra dữ liệu</button><button className={checked ? 'pw-primary' : 'pw-secondary'} disabled={busy || uncertain || !validSelected.length || !canSave} onClick={() => { void commit(); }}>Lưu {validSelected.length} dòng thành nháp</button></div></div>
    <div className="ig-bottom-links"><button className="pw-text-link" disabled={!checked || busy || uncertain || !check.job.validRows} onClick={() => setSelected(new Set(check?.rowIds.filter(key => outcomes[key]?.state === 'VALID')))}>Chọn tất cả dòng hợp lệ</button><Link to={base + '/preparations'} onClick={e => { if (busy || uncertain || keepSheet && !window.confirm('Rời bảng nhập? Các dòng chưa lưu sẽ mất.')) e.preventDefault(); }}>Xem đơn nháp doanh nghiệp</Link><span>Cước chỉ xuất hiện khi có báo giá hợp lệ. Lưu nháp chưa tạo vận đơn.</span></div>
    {(dialog === 'templates' || dialog === 'export') && <WorksheetDialog title={dialog === 'templates' ? 'Tải file mẫu ArgoPost' : 'Xuất bảng hiện tại'} close={() => { if (!busy) setDialog(undefined); }}><div className="ig-download-options"><button disabled={busy} onClick={() => { void saveFile('xlsx', dialog === 'templates'); }}><ImportIcon name="file" /><strong>Excel .xlsx</strong><span>Sheet đơn hàng và kiện bổ sung. Giữ số 0 đầu điện thoại.</span></button><button disabled={busy} onClick={() => { void saveFile('csv', dialog === 'templates'); }}><ImportIcon name="file" /><strong>CSV UTF-8</strong><span>{dialog === 'templates' ? 'Các cột cho một kiện; thêm kiện trong bảng.' : 'CSV V1 bảo toàn toàn bộ các kiện.'}</span></button></div><p className="ig-dialog-hint">Không dùng công thức. Mã nguồn và điện thoại là văn bản. Không đưa thông tin thanh toán hoặc quyền truy cập vào file.</p></WorksheetDialog>}
    {dialog === 'columns' && <WorksheetDialog title="Cột hiển thị" close={() => setDialog(undefined)}><div className="ig-column-options">{importColumns.map(c => <label key={c[0]}><input type="checkbox" checked={visible.includes(c[0])} disabled={visible.length === 1 && visible.includes(c[0])} onChange={e => setVisible(v => e.target.checked ? importColumns.filter(col => col[0] === c[0] || v.includes(col[0])).map(col => col[0]) : v.filter(key => key !== c[0]))} />{c[2]}</label>)}</div><p className="ig-dialog-hint">Ẩn cột không xóa dữ liệu.</p></WorksheetDialog>}
    {dialog === 'history' && <WorksheetDialog title="Lịch sử nhập file" close={() => setDialog(undefined)} wide><div className="ig-history">{historyError ? <p role="alert">{historyError}</p> : !history ? <p role="status">Đang tải lịch sử doanh nghiệp…</p> : !history.items.length ? <p>Chưa có đợt nhập trong phạm vi quyền hiện tại.</p> : <table className="mw-list"><thead><tr><th>Đợt nhập / thời gian</th><th>Tổng dòng</th><th>Đã lưu</th><th>Cần sửa</th><th>Trùng nguồn</th><th>Thao tác</th></tr></thead><tbody>{history.items.map(job => <tr key={job.id}><td data-label="Đợt nhập / thời gian">{job.id.slice(0, 8)}<small>{new Date(job.createdAt).toLocaleString('vi-VN')}</small></td><td data-label="Tổng dòng">{job.totalRows}</td><td data-label="Đã lưu">{job.createdRows}</td><td data-label="Cần sửa">{job.invalidRows}</td><td data-label="Trùng nguồn">{job.conflictRows}</td><td data-label="Thao tác"><button className="pw-text-link" onClick={() => openHistory(job.id)}>Mở đợt nhập</button></td></tr>)}</tbody></table>}</div><footer><button className="pw-secondary" disabled={!history || historyPage === 0} onClick={() => setHistoryPage(v => v - 1)}>Trang trước</button><span>Trang {historyPage + 1}</span><button className="pw-secondary" disabled={!history?.hasNext} onClick={() => setHistoryPage(v => v + 1)}>Trang sau</button></footer></WorksheetDialog>}
    {parcel && <ParcelDialog key={parcel.id} row={parcel} readOnly={locked.has(parcel.id)} close={() => setParcelRow(undefined)} save={next => { mutate(grid.rows.map(r => r.id === next.id ? next : r)); setParcelRow(undefined); }} />}
    {detail && <WorksheetDialog title={'Kiểm tra dòng ' + (grid.rows.indexOf(detail) + 1)} close={() => setErrorRow(undefined)} wide><div className="mw-split"><div className="ig-row-detail">{outcomes[detail.id]?.state === 'CREATED' ? <p>Đã lưu bản nháp. Kiểm tra tiến độ đặt đơn và mở chi tiết để xem trạng thái mới nhất.</p> : <><p>{detailChecked ? 'Kết quả kiểm tra và gợi ý định dạng' : 'Kiểm tra lại bảng sau khi chỉnh sửa.'}</p><ul>{(detailChecked ? outcomes[detail.id]?.errors ?? [] : []).map((e, i) => {
        const column = importColumns.find(c => c[1] === e.field)?.[0];
        return <li key={i}>{fieldName(e.field)}: {importErrorNames[e.code] ?? 'Dữ liệu chưa hợp lệ.'}
          {column && <button className="pw-secondary" type="button" onClick={() => editCell(detail, column)}>Sửa {fieldName(e.field).toLowerCase()}</button>}
        </li>;
      })}{checked && outcomes[detail.id]?.input === null && !Object.values(detail.cells).some(Boolean) && <li>Dòng lỗi trong lịch sử không có nội dung gốc. Mở lại tệp nguồn hoặc nhập lại thông tin cho dòng này.</li>}
      {(!checked || outcomes[detail.id]?.input !== null || Object.values(detail.cells).some(Boolean)) && Object.entries(localCellIssues(detail)).map(([key, value]) => <li key={key}>{value}
        <button type="button" className="pw-secondary" onClick={() => editCell(detail, key as ImportColumn)}>Sửa ô {importColumns.find(c => c[0] === key)?.[2]}</button></li>)}</ul>{checked && outcomes[detail.id]?.state === 'VALID' && <p>Hợp lệ để lưu nháp. Chưa xác nhận vùng phục vụ hoặc báo giá.</p>}</>}</div>
      <aside className="mw-section mw-scope">
        <h3>Nguồn nhập</h3>
        <dl>
          <div><dt>Tệp</dt><dd>{fileName || 'Nhập trực tiếp'}</dd></div>
          <div><dt>Dòng</dt><dd>{grid.rows.indexOf(detail) + 1}</dd></div>
          <div><dt>Mã đơn nguồn</dt><dd>{detail.cells.sourceOrderReference || 'Chưa nhập'}</dd></div>
          <div><dt>Kho</dt><dd>{site?.label ?? 'Chưa xác định'}</dd></div>
        </dl>
        <p>Chọn ô cần sửa để quay lại bảng. Kiểm tra lại dữ liệu trước khi lưu nháp.</p>
      </aside>
    </div></WorksheetDialog>}
  </section>;
}

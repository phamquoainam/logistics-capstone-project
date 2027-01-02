import { useEffect, useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { BusinessImportRow } from './client';
import { importColumns, localCellIssues, hasImportData, parcelColumns, blankParcel } from './business-import-grid';
import type { ImportColumn, ImportGridRow, ParcelCell, RawParcel } from './business-import-grid';

export type RowOutcome = BusinessImportRow & { jobId: string };
export function duplicateSource(row: ImportGridRow, result?: RowOutcome) {
  return result?.state === 'CONFLICT' && result.input?.sourceChannel === row.cells.sourceChannel.trim()
    && result.input.sourceOrderReference === row.cells.sourceOrderReference.trim();
}
export function ImportIcon({ name }: { name: string }) {
  const path: Record<string, string> = { file: 'M14 2H5v20h14V7ZM14 2v6h5M8 12h8M8 16h8', down: 'M12 3v12m-5-5 5 5 5-5M4 17v4h16v-4', history: 'M3 11a9 9 0 1 1 2 7M3 3v8h8M12 7v5l3 2', undo: 'm8 4-5 5 5 5M3 9h11a6 6 0 0 1 0 12', redo: 'm16 4 5 5-5 5M21 9H10a6 6 0 0 0 0 12', refresh: 'M20 7a9 9 0 0 0-15-2L2 8M2 2v6h6M4 17a9 9 0 0 0 15 2l3-3m0 6v-6h-6', columns: 'M3 4h18v16H3ZM9 4v16M15 4v16', plus: 'M12 4v16M4 12h16', trash: 'M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7m4-7v7', expand: 'M3 9V3h6M15 3h6v6M21 15v6h-6M9 21H3v-6', search: 'M16 16l5 5M18 10a8 8 0 1 1-16 0 8 8 0 0 1 16 0', check: 'm4 12 5 5L20 6', box: 'm3 7 9-5 9 5v10l-9 5-9-5ZM3 7l9 5 9-5M12 12v10', close: 'm5 5 14 14M5 19 19 5' };
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={path[name] ?? path.file} /></svg>;
}
export function WorksheetDialog({ title, children, close, wide = false }: { title: string; children: ReactNode; close: () => void; wide?: boolean }) {
  const ref = useRef<HTMLDialogElement>(null), label = useId();
  useEffect(() => { const previous = document.activeElement as HTMLElement | null, dialog = ref.current; dialog?.showModal(); return () => { dialog?.close(); previous?.focus(); }; }, []);
  return <dialog className={'ig-dialog' + (wide ? ' ig-dialog-wide' : '')} ref={ref} aria-labelledby={label} onCancel={event => { event.preventDefault(); close(); }}><header><h2 id={label}>{title}</h2><button type="button" aria-label="Đóng cửa sổ" onClick={close}><ImportIcon name="close" /></button></header>{children}</dialog>;
}
export const importErrorNames: Record<string, string> = { FORMULA_NOT_ALLOWED: 'Không được dùng công thức.', CONTROL_CHARACTER: 'Có ký tự điều khiển không hợp lệ.', SOURCE_KEY_REQUIRED: 'Điền nguồn đơn và mã đơn nguồn.', DUPLICATE_SOURCE_KEY: 'Nguồn và mã đơn bị lặp trong file.', SOURCE_REFERENCE_CONFLICT: 'Nguồn và mã đơn đã có bản nháp.', INVALID_SHIPPING_INPUT: 'Kiểm tra thông tin liên hệ và các kiện hàng.', COLUMN_COUNT: 'Số cột không khớp mẫu.' };
export const fieldName = (field: string) => importColumns.find(c => c[1] === field)?.[2] ?? (field === 'shipment' ? 'Thông tin đơn' : field === 'row' ? 'Dòng dữ liệu' : field);
export function outcomeText(row: ImportGridRow, outcome: RowOutcome | undefined, checked: boolean) {
  if (outcome?.state === 'CREATED') return 'Đã lưu nháp'; if (!hasImportData(row) && !outcome) return '—';
  if (!checked) return 'Chưa kiểm tra'; return outcome ? { VALID: 'Hợp lệ', INVALID: 'Cần sửa', CONFLICT: 'Trùng nguồn đơn', CREATED: 'Đã lưu nháp' }[outcome.state] : 'Chưa kiểm tra';
}
const folded = (value: string) => value.normalize('NFD').replace(/\p{M}/gu, '').replace(/đ/g, 'd').replace(/Đ/g, 'D').toLowerCase();
export function WorksheetGrid({ rows, bookings, outcomes, checked, selected, visible, search, busy, base, keepSheet, select, selectVisible, edit, paste, active, parcels, errors }: {
  bookings?: { booked: Map<string, string>; archived: Set<string> }; rows: ImportGridRow[]; outcomes: Record<string, RowOutcome>; checked: boolean; selected: Set<string>; visible: ImportColumn[]; search: string; busy: boolean; base: string; keepSheet: boolean;
  select: (id: string, selected: boolean) => void; selectVisible: (ids: string[], selected: boolean) => void; edit: (id: string, field: ImportColumn, value: string) => void;
  paste: (id: string, field: ImportColumn, value: string) => void; active: (id: string, field: ImportColumn) => void; parcels: (id: string) => void; errors: (id: string) => void;
}) {
  const table = useRef<HTMLTableElement>(null), [sort, setSort] = useState<{ field: ImportColumn; desc: boolean }>(), [pasteError, setPasteError] = useState('');
  let view = rows.map((row, index) => ({ row, index })).filter(({ row }) => !search.trim() || folded(Object.values(row.cells).join(' ')).includes(folded(search.trim())));
  if (sort) view = [...view].sort((a, b) => a.row.cells[sort.field].localeCompare(b.row.cells[sort.field], 'vi', { numeric: true }) * (sort.desc ? -1 : 1) || a.index - b.index);
  const data = view.filter(({ row }) => hasImportData(row) || outcomes[row.id]), cols = importColumns.filter(c => visible.includes(c[0]));
  const next = (rowId: string, field: ImportColumn, direction: number) => { const n = view.findIndex(r => r.row.id === rowId) + direction; if (n >= 0 && n < view.length) table.current?.querySelector<HTMLInputElement>(`input[data-ig-row="${view[n].row.id}"][data-ig-field="${field}"]`)?.focus(); };
  return <>{pasteError && <p role="alert" className="ig-paste-error">{pasteError}</p>}<div className="ig-grid-scroll" tabIndex={0} aria-label="Bảng có thể cuộn ngang và dọc"><table ref={table} className="ig-grid" aria-label="Bảng nhập đơn hàng"><colgroup><col style={{ width: 'var(--ig-select-width,36px)' }} /><col style={{ width: 'var(--ig-number-width,44px)' }} /><col style={{ width: 'var(--ig-status-width,144px)' }} /><col style={{ width: 120 }} />{cols.map(c => <col key={c[0]} style={{ width: c[4] }} />)}<col style={{ width: 112 }} /></colgroup><thead><tr>
    <th className="ig-frozen ig-select"><input type="checkbox" aria-label="Chọn tất cả dòng đang hiển thị" disabled={busy || !data.length} checked={!!data.length && data.every(({ row }) => selected.has(row.id))} onChange={e => selectVisible(data.map(r => r.row.id), e.target.checked)} /></th><th className="ig-frozen ig-number">#</th><th className="ig-frozen ig-status">Trạng thái</th><th className="ig-frozen ig-next">Bước tiếp</th>
    {cols.map(column => {
      const [field, , name, group] = column;
      const direction = sort?.field === field ? sort.desc ? 'descending' : 'ascending' : undefined;
      const arrow = direction === 'descending' ? '↓' : direction === 'ascending' ? '↑' : '⌄';
      return <th key={field} className={'ig-col-' + group} aria-sort={direction}>
        <button type="button" title="Sắp xếp cột này" aria-label={'Sắp xếp ' + name} onClick={() => setSort(current => current?.field === field ? current.desc ? undefined : { field, desc: true } : { field, desc: false })}>
          {name}{!['reference', 'instructions'].includes(field) && <span className="ig-required">*</span>}
          <span className="ig-sort" aria-hidden="true">{arrow}</span>
        </button>
      </th>;
    })}<th>Kiện hàng</th></tr></thead><tbody>
    {view.map(({ row, index }) => { const result = outcomes[row.id], created = result?.state === 'CREATED', local = hasImportData(row) && !created ? localCellIssues(row) : {};
      const current = checked || duplicateSource(row, result);
      const state = created ? 'created' : current && result ? result.state.toLowerCase() : hasImportData(row) || result ? 'unchecked' : 'empty';
      const booked = result?.preparationId && bookings?.booked.get(result.preparationId);
      const archived = result?.preparationId && bookings?.archived.has(result.preparationId);
      const draft = created && result.preparationId && !busy && !booked && !archived ? base + '/create?draft=' + result.preparationId + '&job=' + result.jobId : undefined;
      const status = booked ? 'Đã đặt đơn' : archived ? 'Đã lưu trữ' : outcomeText(row, result, current);
      const destination = keepSheet ? { target: '_blank', rel: 'noopener noreferrer', title: 'Mở trong thẻ mới để giữ bảng nhập' } : {};
      return <tr key={row.id} className={selected.has(row.id) ? 'ig-row-selected' : ''}><td className="ig-frozen ig-select"><input type="checkbox" aria-label={'Chọn dòng ' + (index + 1)} disabled={busy || !hasImportData(row) && !result} checked={selected.has(row.id)} onChange={e => select(row.id, e.target.checked)} /></td><th scope="row" className="ig-frozen ig-number">{index + 1}</th><td className="ig-frozen ig-status"><button type="button" className={'ig-row-state is-' + state} disabled={busy || state === 'empty'} onClick={() => errors(row.id)}>{status}</button>{draft && <a href={draft} {...destination} className="ig-draft-link">Mở nháp</a>}</td>
        <td className="ig-frozen ig-next">{booked && !busy ? <a className="ig-draft-link" href={base + '/shipments/' + booked + '?' + new URLSearchParams({ returnTo: base + '/imports?job=' + result.jobId })} {...destination}>Xem vận đơn</a> : draft ? <a className="ig-draft-link" href={draft + '&step=review'} {...destination}>Xem lại đơn</a> : '—'}</td>
        {cols.map(c => <td key={c[0]} className={local[c[0]] ? 'ig-cell-invalid' : ''}><input data-ig-row={row.id} data-ig-field={c[0]} aria-label={c[2] + ' — dòng ' + (index + 1)} aria-invalid={!!local[c[0]]} title={local[c[0]] ?? row.cells[c[0]]} value={row.cells[c[0]]} readOnly={created} disabled={busy} autoComplete="off" spellCheck={false} inputMode={c[3] === 'parcel' && c[0] !== 'description' ? 'decimal' : c[0].endsWith('Phone') ? 'tel' : 'text'} onFocus={() => active(row.id, c[0])} onChange={e => edit(row.id, c[0], e.target.value)} onKeyDown={e => { if (e.key === 'Enter') { e.preventDefault(); next(row.id, c[0], e.shiftKey ? -1 : 1); } }} onPaste={e => { const text = e.clipboardData.getData('text'); if (/[\t\r\n]/.test(text)) { e.preventDefault(); if (sort) { setPasteError('Bỏ sắp xếp cột trước khi dán nhiều ô.'); return; } setPasteError(''); paste(row.id, c[0], text); } }} /></td>)}
        <td><button type="button" className="ig-parcel-link" disabled={busy} aria-label={'Quản lý kiện dòng ' + (index + 1)} onClick={() => parcels(row.id)}><ImportIcon name="box" />{row.rawParcels ? 'Cần sửa' : row.extras.length + 1} kiện</button></td></tr>;
    })}
    {!view.length && <tr><td colSpan={cols.length + 5} className="ig-no-rows">Không có dòng phù hợp.</td></tr>}
  </tbody></table></div><div className="ig-grid-meta"><span>{search ? `${data.length} dòng khớp tìm kiếm` : 'Enter: xuống ô cùng cột · Tab: sang ô kế tiếp · Dán nhiều ô từ Excel'}</span><span>Thông số hàng hóa trong cột là kiện 1. Mở “Kiện hàng” để thêm kiện.</span></div></>;
}
export function ParcelDialog({ row, readOnly, close, save }: { row: ImportGridRow; readOnly: boolean; close: () => void; save: (row: ImportGridRow) => void }) {
  const [items, setItems] = useState<RawParcel[]>(() => [{ description: row.cells.description, quantity: row.cells.quantity, weightGrams: row.cells.weightGrams, declaredValueVnd: row.cells.declaredValueVnd, lengthCm: row.cells.lengthCm, widthCm: row.cells.widthCm, heightCm: row.cells.heightCm }, ...structuredClone(row.extras)]), [raw, setRaw] = useState(row.rawParcels);
  return <WorksheetDialog title="Kiện hàng của đơn" close={close} wide><div className="ig-parcels-body">{raw !== undefined ? <><p role="alert">Dữ liệu kiện trong file chưa đúng định dạng. Nội dung gốc được giữ nguyên bên dưới.</p><pre>{raw}</pre>{!readOnly && <button type="button" className="pw-secondary" onClick={() => { if (window.confirm('Thay dữ liệu kiện không đọc được bằng khai báo mới?')) setRaw(undefined); }}>Khai báo lại các kiện</button>}</> : <>{items.map((p, i) => <fieldset key={i} disabled={readOnly}><legend>Kiện {i + 1}</legend><div className="ig-parcel-fields">{parcelColumns.map(c => <label key={c[0]}>{c[2]}<input value={p[c[0] as ParcelCell]} onChange={e => setItems(v => v.map((item, n) => n === i ? { ...item, [c[0]]: e.target.value } : item))} /></label>)}</div>{items.length > 1 && <button type="button" className="pw-text-link" onClick={() => setItems(v => v.filter((_, n) => n !== i))}>Bỏ kiện {i + 1}</button>}</fieldset>)}{!readOnly && <button className="pw-secondary" type="button" disabled={items.length >= 5} onClick={() => setItems(v => [...v, blankParcel()])}>Thêm kiện (tối đa 5)</button>}</>}</div><footer><button type="button" className="pw-secondary" onClick={close}>{readOnly ? 'Đóng' : 'Hủy'}</button>{!readOnly && <button className="pw-primary" type="button" disabled={raw !== undefined} onClick={() => { const next = structuredClone(row); Object.assign(next.cells, items[0]); next.extras = items.slice(1); delete next.rawParcels; save(next); }}>Áp dụng kiện hàng</button>}</footer></WorksheetDialog>;
}

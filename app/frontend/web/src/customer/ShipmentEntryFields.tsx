import { useLayoutEffect, useRef, useState, type ComponentProps, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import './shipment-entry.css';
import type { DraftContact, DraftParcel, ShippingDraftInput } from './client';
import { centimetresToMillimetres, emptyParcel, parcelTotals } from './shipping-entry';

export function BusinessEntryMode({ base, mode, importScope, canImport, blocked, confirmLeave }: { base: string; mode: 'manual' | 'import'; importScope?: { organizationId: string; importFacilityId: string }; canImport: boolean; blocked: boolean; confirmLeave: () => boolean }) {
  return <nav className="se-entry-mode" aria-label="Cách tạo vận đơn">{([
    ['manual', '/create', 'Tạo thủ công', 'note'], ['import', '/imports', 'Nhập CSV/Excel', 'box'],
  ] as const).map(([value, path, label, icon]) => {
    const active = value === mode, disabled = !active && (blocked || value === 'import' && !canImport);
    return disabled ? <span key={value} aria-disabled="true"><EntryIcon name={icon} />{label}</span> : <Link key={value} to={base + path} state={value === 'import' ? importScope : undefined} aria-current={active ? 'page' : undefined} onClick={event => { if (active || !confirmLeave()) event.preventDefault(); }}><EntryIcon name={icon} />{label}</Link>;
  })}</nav>;
}

export const entryNumber = (value: number | undefined) => value === undefined ? '—' : value.toLocaleString('vi-VN');
export function EntryIcon({ name }: { name: 'user' | 'box' | 'truck' | 'note' | 'wallet' }) {
  const paths = { user: 'M5 21v-2a7 7 0 0 1 14 0v2M16 7a4 4 0 1 0-8 0 4 4 0 0 0 8 0', box: 'm3 7 9-5 9 5v10l-9 5-9-5Zm0 0 9 5 9-5M12 12v10', truck: 'M3 6h11v12H3ZM14 10h4l3 4v4h-7M8 18a2 2 0 1 1-4 0 2 2 0 0 1 4 0M20 18a2 2 0 1 1-4 0 2 2 0 0 1 4 0', note: 'M5 3h14v18H5ZM9 8h6M9 12h6M9 16h4', wallet: 'M3 6h18v14H3ZM3 10h18M15 15h3M7 3h10' };
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={paths[name]} /></svg>;
}
export function EntryHeading({ icon, title, children }: { icon: 'user' | 'box' | 'truck' | 'note' | 'wallet'; title: string; children?: ReactNode }) {
  return <div className="se-card-heading"><h2><EntryIcon name={icon} />{title}</h2>{children}</div>;
}
export function BookingSteps({ step }: { step: 1 | 2 | 3 }) {
  return <ol className="se-steps" aria-label="Tiến độ tạo đơn">
    {['Thông tin đơn', 'Dịch vụ & cước', 'Xác nhận'].map((label, i) =>
      <li key={label} aria-current={i + 1 === step ? 'step' : undefined} className={i + 1 < step ? 'se-complete' : undefined}>
        <span>{i + 1}</span>{label}
      </li>)}
  </ol>;
}

export function EntryToolbar({ owner }: { owner?: ReactNode }) {
  return <section className="pw-panel se-guide">
    <h2>{owner ? 'Đơn vị gửi' : 'Các bước tạo đơn'}</h2>
    {owner}
    <BookingSteps step={1} />
    <p className="se-tip"><EntryIcon name="note" />{owner ? 'Tiền thu hộ tách riêng với cước vận chuyển.' : 'Dùng địa chỉ chi tiết để kiểm tra vùng phục vụ.'}</p>
    <details><summary>Hình thức gửi được hỗ trợ</summary>
      <div className="se-toolbar"><nav aria-label="Phương thức tạo đơn">
        <span aria-current="page">Tạo đơn trong nước</span>
        <button type="button" disabled title="Chưa hỗ trợ vận chuyển quốc tế">Tạo đơn quốc tế</button>
        <button type="button" disabled title="Chưa hỗ trợ dịch vụ giao ngay">Tạo đơn giao ngay</button>
      </nav></div>
    </details>
  </section>;
}
function entryError(field: HTMLInputElement) {
  const state = field.validity;
  if (state.badInput) return 'Hãy nhập một số.';
  if (state.valueMissing) return 'Vui lòng điền thông tin này.';
  if (state.patternMismatch) return 'Nhập số di động bắt đầu bằng 0, 84 hoặc +84, tiếp theo là 9 chữ số.';
  if (state.rangeUnderflow) return 'Tối thiểu ' + Number(field.min).toLocaleString('vi-VN') + '.';
  if (state.rangeOverflow) return 'Tối đa ' + Number(field.max).toLocaleString('vi-VN') + '.';
  if (state.stepMismatch) return field.step === '1' ? 'Nhập số nguyên.' : 'Nhập tối đa một chữ số thập phân.';
  return field.validationMessage;
}

function EntryInput(props: ComponentProps<'input'>) {
  const input = useRef<HTMLInputElement>(null);
  const [message, setMessage] = useState('');
  // Reconcile a visible error when a saved contact or parcel replaces the value.
  useLayoutEffect(() => {
    if (message && input.current) setMessage(entryError(input.current));
  }, [props.value, message]);
  return <>
    <input {...props} ref={input} onBlur={event => setMessage(entryError(event.currentTarget))}
      onInvalid={event => setMessage(entryError(event.currentTarget))}
      aria-invalid={message ? true : undefined} aria-describedby={message ? props.id + '-error' : undefined} />
    {message && <small id={props.id + '-error'} className="se-error" aria-live="polite">{message}</small>}
  </>;
}

/** Pure fields only. A workspace supplies its own authorized contact picker. */
export function ContactFields({ kind, value, change, idPrefix = kind }: { kind: 'sender' | 'recipient'; value: DraftContact; change: (value: DraftContact) => void; idPrefix?: string }) {
  const title = kind === 'sender' ? 'Người gửi' : 'Người nhận';
  return <div className="se-fields">
    <div><label htmlFor={idPrefix + '-name'}>Họ tên <span>*</span></label><EntryInput id={idPrefix + '-name'} aria-label={'Họ tên ' + title.toLowerCase()} required maxLength={160} autoComplete="off" placeholder="Nhập họ và tên" value={value.name} onChange={e => change({ ...value, name: e.target.value })} /></div>
    <div><label htmlFor={idPrefix + '-phone'}>Số điện thoại <span>*</span></label><EntryInput id={idPrefix + '-phone'} aria-label={'Số điện thoại ' + title.toLowerCase()} required type="tel" pattern="(0|84|\+84)[35789][0-9]{8}" title="Số di động Việt Nam: 0…, 84… hoặc +84…" maxLength={32} placeholder="0… hoặc +84…" value={value.phone} onChange={e => change({ ...value, phone: e.target.value })} /></div>
    <div className="se-full"><label htmlFor={idPrefix + '-addressLine'}>Địa chỉ chi tiết <span>*</span></label><EntryInput id={idPrefix + '-addressLine'} aria-label={'Địa chỉ chi tiết (' + title.toLowerCase() + ')'} required maxLength={500} placeholder="Số nhà, đường, tòa nhà…" value={value.address.addressLine} onChange={e => change({ ...value, address: { ...value.address, addressLine: e.target.value } })} /></div>
    {(['administrativeArea', 'locality'] as const).map((field, index) => <div key={field}><label htmlFor={idPrefix + '-' + field}>{['Tỉnh / thành phố', 'Phường / xã'][index]} <span>*</span></label><EntryInput id={idPrefix + '-' + field} aria-label={['Tỉnh / thành phố', 'Phường / xã / địa phương'][index] + ' (' + title.toLowerCase() + ')'} required maxLength={160} value={value.address[field]} onChange={e => change({ ...value, address: { ...value.address, [field]: e.target.value } })} /></div>)}
  </div>;
}
export function ParcelFields({ parcels, disabled, change }: { parcels: DraftParcel[]; disabled: boolean; change: (parcels: DraftParcel[]) => void }) {
  const totals = parcelTotals(parcels), update = (index: number, patch: Partial<DraftParcel>) => change(parcels.map((p, i) => i === index ? { ...p, ...patch } : p));
  const nextFocus = useRef<number | null>(null);
  useLayoutEffect(() => {
    if (nextFocus.current === null) return;
    document.getElementById('parcel-description-' + nextFocus.current)?.focus();
    nextFocus.current = null;
  }, [parcels.length]);
  return <section id="parcel-entry" className="pw-panel se-goods"><EntryHeading icon="box" title="Thông tin hàng hóa"><span>{parcels.length} / 5 kiện</span></EntryHeading><div className="se-card-body"><p className="se-hint">Khai từng kiện đã đóng gói. Trọng lượng và giá trị áp dụng cho toàn bộ kiện.</p><fieldset disabled={disabled}>
    {parcels.map((parcel, index) => <section className="se-parcel" key={index} aria-label={'Kiện ' + (index + 1)}><div className="se-parcel-heading"><h3><span>{String(index + 1).padStart(2, '0')}</span>Kiện {index + 1}</h3><button type="button" className="sd-link" disabled={parcels.length === 1} onClick={() => { nextFocus.current = Math.min(index, parcels.length - 2); change(parcels.filter((_, i) => i !== index)); }}>Bỏ kiện {index + 1}</button></div><label htmlFor={'parcel-description-' + index}>Tên / mô tả hàng hóa kiện {index + 1} <span>*</span></label><EntryInput id={'parcel-description-' + index} required maxLength={160} placeholder="Ví dụ: sách, quần áo…" value={parcel.description} onChange={e => update(index, { description: e.target.value })} />
      <div className="se-measurements">{(['quantity', 'weightGrams', 'declaredValueVnd'] as const).map((field, i) => <div key={field}><label htmlFor={field + index}>{['Số lượng hàng', 'Trọng lượng (g)', 'Giá trị kiện (₫)'][i]} <span>*</span></label><EntryInput id={field + index} aria-label={['Số lượng hàng', 'Trọng lượng (g)', 'Giá trị khai báo (VND)'][i] + ' — kiện ' + (index + 1)} required type="number" step="1" min={field === 'declaredValueVnd' ? 0 : 1} max={field === 'declaredValueVnd' ? 1e12 : field === 'weightGrams' ? 1e9 : 1e6} value={Number.isNaN(parcel[field]) ? '' : parcel[field]} onChange={e => update(index, { [field]: e.target.value === '' ? NaN : Number(e.target.value) })} /></div>)}</div>
      <div className="se-measurements">{(['lengthMm', 'widthMm', 'heightMm'] as const).map((field, i) => <div key={field}><label htmlFor={field + index}>{['Dài (cm)', 'Rộng (cm)', 'Cao (cm)'][i]} <span>*</span></label><EntryInput id={field + index} aria-label={['Dài (cm)', 'Rộng (cm)', 'Cao (cm)'][i] + ' — kiện ' + (index + 1)} required type="number" step="0.1" min="0.1" max="100000" value={Number.isNaN(parcel[field]) ? '' : parcel[field] / 10} onChange={e => update(index, { [field]: centimetresToMillimetres(e.target.value) })} /></div>)}</div></section>)}
    <button type="button" className="pw-secondary se-add-parcel" disabled={parcels.length >= 5} onClick={() => { nextFocus.current = parcels.length; change([...parcels, emptyParcel()]); }}>+ Thêm kiện (tối đa 5)</button>
  </fieldset><dl className="se-facts se-parcel-totals" aria-label="Tổng thông tin kiện"><div><dt>Tổng trọng lượng thực</dt><dd>{entryNumber(totals.weightGrams)} g</dd></div><div><dt>Tổng giá trị khai báo</dt><dd>{entryNumber(totals.declaredValueVnd)} ₫</dd></div></dl><details className="se-policy-details"><summary>Quy cách hàng hóa & tính trọng lượng</summary><p>Không khai hàng cấm, nguy hiểm, dễ hỏng hoặc cần điều kiện đặc biệt. Đóng gói chắc chắn và đo, cân toàn bộ kiện sau đóng gói. Lưu nháp chưa xác nhận đủ điều kiện vận chuyển; Giới hạn dịch vụ và trọng lượng tính cước được kiểm tra khi báo giá.</p></details></div></section>;
}
export function ServiceFacts({ business = false }: { business?: boolean }) {
  return <section className="pw-panel"><EntryHeading icon="truck" title="Dịch vụ vận chuyển" /><div className="se-card-body"><div className="se-service"><span className="se-service-icon"><EntryIcon name="truck" /></span><div><h3>Chọn dịch vụ khi báo giá</h3><p>Dịch vụ khả dụng phụ thuộc vào tuyến và hình thức gửi.</p></div></div><p className="se-hint">{business ? 'Cần hợp đồng giá còn hiệu lực cho dịch vụ đã chọn.' : 'Sau khi lưu bản nháp, chọn điểm gửi và khu vực nhận để xem cước.'}</p><dl className="se-facts"><div><dt>Hình thức gửi</dt><dd>Gửi tại bưu cục hoặc hẹn lấy khi có khung giờ phù hợp</dd></div><div><dt>Mốc tính thời gian giao</dt><dd>Từ khi tiếp nhận đủ kiện theo lịch phục vụ</dd></div><div><dt>Dịch vụ bổ sung / bảo hiểm</dt><dd>Chưa hỗ trợ</dd></div></dl></div></section>;
}
export function PaymentFacts({ business = false }: { business?: boolean }) {
  return <section className="pw-panel"><EntryHeading icon="wallet" title="Cước & thanh toán" /><div className="se-card-body"><dl className="se-facts"><div><dt>Người trả cước</dt><dd>Người gửi</dd></div><div><dt>Tiền thu hộ (COD)</dt><dd>{business ? 'Tùy quyền và dịch vụ khi báo giá' : 'Tùy tuyến và dịch vụ khi báo giá'}</dd></div></dl><p className="se-hint">{business ? 'Cước vận chuyển chưa thanh toán khi đặt đơn. Tiền thu hộ được tính riêng.' : 'Khi đặt đơn, cước ở trạng thái chưa thanh toán. Chưa hỗ trợ thu tiền tại đây.'}</p></div></section>;
}
export function NotesFields({ input, disabled, change }: { input: ShippingDraftInput; disabled: boolean; change: (patch: Pick<ShippingDraftInput, 'reference' | 'instructions'>) => void }) {
  return <section className="pw-panel"><EntryHeading icon="note" title="Thông tin bổ sung" /><fieldset className="se-card-body" disabled={disabled}><label htmlFor="draft-reference">Mã tham chiếu của bạn (không bắt buộc)</label><EntryInput id="draft-reference" maxLength={80} placeholder="Mã đơn hàng của bạn" value={input.reference ?? ''} onChange={e => change({ reference: e.target.value })} /><label htmlFor="draft-instructions">Ghi chú (không bắt buộc)</label><textarea id="draft-instructions" maxLength={1000} rows={3} placeholder="Thông tin cần lưu ý về kiện hàng" value={input.instructions ?? ''} onChange={e => change({ instructions: e.target.value })} /></fieldset></section>;
}
export function SavedShippingSnapshot({ input }: { input: ShippingDraftInput }) {
  const totals = parcelTotals(input.parcels);
  return <section className="pw-panel se-recap"><EntryHeading icon="box" title="Thông tin đã lưu"><img src="/media/argo/parcel.png" width="66" height="52" alt="" /></EntryHeading><div className="se-card-body">{(['sender', 'recipient'] as const).map((kind, i) => <div className="se-review-contact" key={kind}><h3>{i === 0 ? 'Người gửi' : 'Người nhận'}</h3><strong>{input[kind].name}</strong><p>{input[kind].phone}</p><address>{input[kind].address.addressLine}, {input[kind].address.locality}, {input[kind].address.administrativeArea}</address></div>)}<dl className="se-facts"><div><dt>Số kiện</dt><dd>{totals.parcels}</dd></div><div><dt>Trọng lượng thực</dt><dd>{entryNumber(totals.weightGrams)} g</dd></div><div><dt>Giá trị khai báo</dt><dd>{entryNumber(totals.declaredValueVnd)} ₫</dd></div></dl><div className="se-review-parcels" aria-label="Kiện hàng đã lưu">{input.parcels.map((parcel, index) => <article key={index}><h3>Kiện {index + 1} · {parcel.description}</h3><p>{parcel.quantity} sản phẩm · {entryNumber(parcel.weightGrams)} g</p><p>{entryNumber(parcel.lengthMm / 10)} × {entryNumber(parcel.widthMm / 10)} × {entryNumber(parcel.heightMm / 10)} cm · Khai báo {entryNumber(parcel.declaredValueVnd)} ₫</p></article>)}</div>{input.reference && <p className="se-review-note"><strong>Mã tham chiếu:</strong> {input.reference}</p>}{input.instructions && <p className="se-review-note"><strong>Ghi chú:</strong> {input.instructions}</p>}<p className="se-hint">Liên hệ tự nhập; địa chỉ chưa chứng minh vùng phục vụ. Giá trị khai báo không đồng nghĩa mua bảo hiểm.</p></div></section>;
}

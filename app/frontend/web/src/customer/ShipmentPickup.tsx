import { useCallback, useEffect, useRef, useState } from 'react';
import type { BusinessContext } from './business-data';
import { CustomerApiError, customerClient } from './client';
import type { BusinessShipmentView, PickupEdit, PickupSlot, PickupStatus, PilotShipment } from './client';
import { PickupTimes, pickupTimeLabel } from './PickupSchedule';

type Props = { shipment: PilotShipment | BusinessShipmentView['shipment']; business?: BusinessContext };
type Mode = 'view' | 'reschedule' | 'cancel';
type Check = { edit?: PickupEdit; message?: string; confirmed?: number };

function failureMessage(error: unknown) {
  const code = error instanceof CustomerApiError ? error.code : '';
  if (code === 'RESOURCE_NOT_FOUND' || error instanceof CustomerApiError && [401, 403, 404].includes(error.status))
    return 'Bạn không có quyền quản lý lịch lấy hàng của vận đơn này.';
  if (code === 'PICKUP_SLOT_UNAVAILABLE') return 'Khung giờ đã hết chỗ. Hãy chọn giờ khác.';
  if (code === 'PRECONDITION_STALE') return 'Lịch hoặc quyền thay đổi đã được cập nhật. Hãy kiểm tra lại yêu cầu.';
  if (code === 'IDEMPOTENCY_CONFLICT') return 'Yêu cầu trùng mã nhưng khác nội dung. Hãy kiểm tra lại lịch.';
  return 'Không thể xác minh lịch lấy hàng. Hãy kiểm tra lại trước khi tiếp tục.';
}

export function ShipmentPickup({ shipment, business }: Props) {
  const [check, setCheck] = useState<Check>({});
  const [result, setResult] = useState<{ check: Check; current?: PickupStatus; error?: string }>();
  const [mode, setMode] = useState<Mode>('view');
  const [slot, setSlot] = useState<PickupSlot>();
  const [busy, setBusy] = useState(false);
  const running = useRef(false);
  const heading = useRef<HTMLHeadingElement>(null);
  const current = result?.check === check ? result.current : undefined;
  const error = result?.check === check ? result.error : undefined;
  const version = current?.version;
  const read = useCallback((page: number) => customerClient.readPickupAlternatives(shipment, version!, page, business),
    [shipment, version, business]);

  useEffect(() => {
    let active = true;
    void customerClient.readPickupStatus(shipment, business).then(value => {
      if (!active) return;
      if (value.version < (check.confirmed ?? check.edit?.expected ?? 1)) throw new CustomerApiError('RESPONSE_INVALID');
      setResult({ check, current: value });
    }).catch(reason => { if (active) setResult({ check, error: failureMessage(reason) }); });
    return () => { active = false; };
  }, [check, shipment, business]);

  function reset(next: Check) {
    setSlot(undefined);
    setMode('view');
    setCheck(next);
    heading.current?.focus();
  }

  async function submit(edit: PickupEdit) {
    if (running.current || !current || current.version !== edit.expected
        || !(edit.consent ? current.recovery && edit.slot : current.changeAllowed)) return;
    running.current = true;
    setBusy(true);
    try {
      const receipt = await customerClient.changePickup(shipment, edit, business);
      reset({ confirmed: receipt.version, message: edit.consent ? 'Đã gửi giờ đề xuất cho điều phối viên. Lịch chưa thay đổi.'
        : edit.slot ? 'Đã đổi lịch lấy hàng.' : 'Đã hủy yêu cầu lấy hàng.' });
    } catch (reason) {
      const uncertain = !(reason instanceof CustomerApiError) || reason.status >= 500 || reason.code === 'OUTCOME_UNKNOWN';
      reset(uncertain ? { edit } : { message: failureMessage(reason) });
    } finally {
      running.current = false;
      setBusy(false);
    }
  }

  const pending = check.edit;
  const dialog = useRef<HTMLDialogElement>(null);
  const review = !business && !pending && mode === 'reschedule' && !!slot && !!current && !!(current.changeAllowed || current.recovery);
  useEffect(() => {
    const element = dialog.current;
    if (!review || !element) return;
    element.showModal();
    return () => element.close();
  }, [review]);
  const actions = current && <>
    {mode === 'reschedule' && slot && <p role="status" className="pc-new-pickup">Khung giờ đề xuất<br /><strong>{pickupTimeLabel(slot)}</strong></p>}
    <button type="button" className={mode === 'cancel' ? 'pw-primary pc-danger' : 'pw-primary'} disabled={mode === 'reschedule' && !slot}
      onClick={() => void submit({ key: crypto.randomUUID(), expected: current.version, slot: mode === 'reschedule' ? slot : undefined,
        ...(current.recovery ? { consent: true } : {}) })}>
      {current.recovery ? 'Đồng ý giờ mới và gửi đề xuất' : mode === 'cancel' ? 'Xác nhận hủy lịch' : 'Xác nhận đổi lịch'}</button>
    <button className="pw-secondary" type="button" onClick={() => reset({})}>Giữ lịch hiện tại</button>
  </>;
  return <section className="pb-manage-pickup" aria-label="Quản lý lịch lấy hàng">
    <h3 ref={heading} tabIndex={-1}>Lịch lấy hàng</h3>
    {check.message && <p role={check.confirmed ? 'status' : 'alert'}>{check.message}</p>}
    {pending && <p role="alert">Chưa nhận được biên nhận. Hãy đối chiếu lịch hiện tại trước khi thao tác tiếp.</p>}
    {error ? <p role="alert">{error}</p> : !current ? <p role="status">Đang kiểm tra lịch hiện tại…</p>
      : current.cancelled ? <p>Yêu cầu lấy hàng đã hủy. Vận đơn và cước đã chốt vẫn được giữ nguyên.</p>
      : <>
        <p className="pc-current-pickup">Khung giờ hiện tại<br /><strong>{pickupTimeLabel(current)}</strong></p>
        {current.recovery ? <p>{current.recovery === 'PENDING' ? 'Đang chờ điều phối xác nhận. Đề xuất mới sẽ thay thế đề xuất trước.'
          : 'Lượt lấy hàng chưa thành công. Bạn có thể đề xuất giờ khác để điều phối viên xác nhận.'}</p>
          : !current.changeAllowed && <p>Hiện không thể đổi hoặc hủy lịch này. Chỉ được thay đổi trước khi phân công và khi xác minh đủ điều kiện.</p>}
      </>}
    <fieldset disabled={busy}>
      <legend className="pb-edit-title">{pending ? 'Kiểm tra kết quả' : mode === 'cancel' ? 'Xác nhận hủy lịch'
        : mode === 'reschedule' ? 'Chọn lịch thay thế' : 'Thao tác với lịch'}</legend>
      {pending ? <>
        {current && (pending.consent ? current.recovery : current.changeAllowed) && current.version === pending.expected && <>
          <p>{pending.slot ? 'Lịch đã yêu cầu đổi sang ' + pickupTimeLabel(pending.slot) : 'Bạn đã yêu cầu hủy lịch lấy hàng.'}</p>
          <button className="pw-primary" type="button" onClick={() => void submit(pending)}>Gửi lại đúng yêu cầu</button>
        </>}
        <button className="pw-secondary" type="button" onClick={() => reset(current ? {} : check.edit ? { edit: check.edit } : {})}>
          {current ? 'Đã đối chiếu lịch' : 'Kiểm tra lại yêu cầu'}</button>
      </> : mode === 'view' ? <>
        {current?.recovery && <button type="button" className="pw-primary" onClick={() => setMode('reschedule')}>Đề xuất giờ lấy hàng</button>}
        {current?.changeAllowed && <>
          <button type="button" className="pw-primary" onClick={() => setMode('reschedule')}>Đổi lịch lấy hàng</button>
          <button type="button" className="pw-secondary" onClick={() => setMode('cancel')}>Hủy lịch lấy hàng</button>
        </>}
        {(current || error) && <button type="button" className="sd-link" onClick={() => reset({})}>Kiểm tra lại yêu cầu</button>}
      </> : current && (current.changeAllowed || current.recovery) && <>
        {mode === 'cancel' ? <p>Chỉ hủy yêu cầu lấy hàng. Vận đơn và cước vẫn giữ nguyên. Bạn không thể đặt lại lịch từ yêu cầu đã hủy.</p>
          : <PickupTimes read={read} selected={slot} onSelect={setSlot} />}
        {review ? <dialog ref={dialog} className="pc-card pc-reschedule" aria-label="Xác nhận khung giờ mới"
          onCancel={event => { event.preventDefault(); if (!busy) setSlot(undefined); }}>
          <div className="pc-row"><h2>Khung giờ mới</h2><button type="button" className="pw-secondary" onClick={() => setSlot(undefined)}>Chọn lại</button></div>
          <p>Hiện tại · {pickupTimeLabel(current)}</p>
          {actions}
          {busy && <p role="status">Đang gửi yêu cầu…</p>}
        </dialog> : actions}
      </>}
    </fieldset>
    {busy && <p role="status">Đang gửi yêu cầu…</p>}
  </section>;
}

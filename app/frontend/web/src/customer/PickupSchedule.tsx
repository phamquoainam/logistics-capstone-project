import { useCallback, useEffect, useId, useState } from 'react';
import { customerClient, CustomerApiError } from './client';
import type { BusinessContext } from './business-data';
import type { BusinessPreparation, ExtraService, PickupPage, PickupSlot, PickupTime, ShippingDraft } from './client';

export function pickupTimeLabel(time: PickupTime) {
  const formatter = new Intl.DateTimeFormat('vi-VN', {
    day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit', timeZone: time.zoneId,
  });
  return formatter.formatRange(new Date(time.startsAt), new Date(time.endsAt)) + ' · ' + time.zoneId;
}

export function samePickup(a?: PickupTime, b?: PickupTime) {
  return a === undefined || b === undefined ? a === b
    : a.zoneId === b.zoneId && Date.parse(a.startsAt) === Date.parse(b.startsAt)
      && Date.parse(a.endsAt) === Date.parse(b.endsAt);
}

type Props = {
  draft: ShippingDraft | BusinessPreparation;
  business?: BusinessContext;
  service?: ExtraService;
  origin: string;
  destination: string;
  selected?: PickupSlot;
  onSelect: (slot?: PickupSlot) => void;
};

export function PickupSchedule({ draft, business, service, origin, destination, selected, onSelect }: Props) {
  const address = draft.input.sender.address;
  const read = useCallback((page: number) => customerClient.readPickupSlots(draft, origin, destination, page, business, service),
    [draft, origin, destination, business, service]);
  return <PickupTimes selected={selected} onSelect={onSelect}
    address={[address.addressLine, address.locality, address.administrativeArea].join(', ')}
    read={read} />;
}

type TimeProps = Pick<Props, 'selected' | 'onSelect'> & {
  address?: string;
  read: (page: number) => Promise<PickupPage>;
};

export function PickupTimes({ address, read, selected, onSelect }: TimeProps) {
  const id = useId();
  const [page, setPage] = useState(0);
  const [refresh, setRefresh] = useState(0);
  const [schedule, setSchedule] = useState<PickupPage>();
  const [error, setError] = useState('');
  useEffect(() => {
    let active = true;
    void read(page).then(result => {
      if (active) setSchedule(result);
    }).catch(reason => {
      if (!active) return;
      const code = reason instanceof CustomerApiError ? reason.code : '';
      setError(!address && ['PRECONDITION_STALE', 'RESOURCE_NOT_FOUND'].includes(code)
        ? 'Lịch hoặc quyền thao tác đã thay đổi. Hãy kiểm tra lại yêu cầu lấy hàng.'
        : code === 'PRECONDITION_STALE' ? 'Bản nháp đã thay đổi. Hãy tải lại bản nháp.'
        : code === 'RESOURCE_NOT_FOUND' ? 'Bạn không còn quyền xem lịch của bản nháp này.'
        : 'Chưa tải được lịch lấy hàng. Vui lòng thử lại.');
    });
    return () => { active = false; };
  }, [read, address, page, refresh]);

  function load(next: number) {
    onSelect();
    setSchedule(undefined);
    setError('');
    setPage(next);
    setRefresh(value => value + 1);
  }

  const days = new Map<string, PickupSlot[]>();
  let visibleDay = '';
  for (const slot of schedule?.items ?? []) {
    const day = new Date(slot.startsAt).toLocaleDateString('vi-VN', { timeZone: slot.zoneId, dateStyle: 'full' });
    if (!visibleDay || slot.slotId === selected?.slotId) visibleDay = day;
    const group = days.get(day);
    if (group) group.push(slot);
    else days.set(day, [slot]);
  }

  return <div className="pb-pickup">
    {address && <p><strong>Địa chỉ lấy hàng</strong><br />{address}</p>}
    {error ? <p role="alert" className="cp-notice cp-error">{error}</p>
      : !schedule ? <p role="status">Đang tìm khung giờ còn chỗ…</p>
      : schedule.items.length === 0 ? <p role="status">{page || schedule.hasMore
        ? 'Trang này không còn khung giờ phù hợp.' : !address ? 'Chưa có khung giờ khác. Lịch hiện tại được giữ nguyên.' : 'Tuyến này chưa có lịch trống. Bạn có thể gửi tại trạm hoặc xem lại sau.'}</p>
      : <><label htmlFor={id}>Khung giờ lấy hàng</label>
        <select id={id} value={selected?.slotId ?? ''} aria-describedby={id + '-note'}
          onChange={event => onSelect(schedule.items.find(slot => slot.slotId === event.target.value))}>
          <option value="">Chọn ngày và giờ</option>
          {Array.from(days, ([day, slots]) => <optgroup key={day} label={day}>
            {slots.map(slot => <option key={slot.slotId} value={slot.slotId}>{pickupTimeLabel(slot)}</option>)}
          </optgroup>)}
        </select>
        {address && visibleDay && <div className="pb-slots" role="group" aria-label="Chọn nhanh giờ lấy hàng">
          <strong>{visibleDay}</strong>
          {days.get(visibleDay)?.map(slot => {
            const time = new Intl.DateTimeFormat('vi-VN', { hour: '2-digit', minute: '2-digit', timeZone: slot.zoneId });
            return <button type="button" key={slot.slotId} aria-pressed={selected?.slotId === slot.slotId}
              onClick={() => { if (slot.slotId !== selected?.slotId) onSelect(slot); }}>
              {time.formatRange(new Date(slot.startsAt), new Date(slot.endsAt))}
            </button>;
          })}
        </div>}
        {address && selected && <p className="pc-new-pickup" role="status">Khung giờ đã chọn<br /><strong>{pickupTimeLabel(selected)}</strong></p>}
        <p className="pw-small" id={id + '-note'}>Giờ địa phương nơi lấy hàng. {address
          ? 'Chỗ được giữ khi bạn xác nhận đặt vận đơn.' : 'Lịch cũ chỉ được thay thế khi đổi lịch thành công.'}</p></>}
    {(schedule || error) && <div className="sl-actions">
      {page > 0 && <button className="pw-secondary" type="button" onClick={() => load(page - 1)}>Lịch trước</button>}
      <button className="pw-secondary" type="button" onClick={() => load(page)}>{error ? 'Thử lại' : 'Cập nhật lịch'}</button>
      {schedule?.hasMore && <button className="pw-secondary" type="button" onClick={() => load(page + 1)}>Lịch tiếp theo</button>}
    </div>}
  </div>;
}

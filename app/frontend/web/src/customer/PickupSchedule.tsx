import { useEffect, useState } from 'react';
import { customerClient, CustomerApiError } from './client';
import type { BusinessContext } from './business-data';
import type { BusinessPreparation, PickupPage, PickupSlot, PickupTime, ShippingDraft } from './client';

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
  origin: string;
  destination: string;
  selected?: PickupSlot;
  onSelect: (slot?: PickupSlot) => void;
};

export function PickupSchedule({ draft, business, origin, destination, selected, onSelect }: Props) {
  const [page, setPage] = useState(0);
  const [refresh, setRefresh] = useState(0);
  const [schedule, setSchedule] = useState<PickupPage>();
  const [error, setError] = useState('');
  const address = draft.input.sender.address;
  useEffect(() => {
    let active = true;
    void customerClient.readPickupSlots(draft, origin, destination, page, business).then(result => {
      if (active) setSchedule(result);
    }).catch(reason => {
      if (!active) return;
      const code = reason instanceof CustomerApiError ? reason.code : '';
      setError(code === 'PRECONDITION_STALE' ? 'Bản nháp đã thay đổi. Hãy tải lại bản nháp.'
        : code === 'RESOURCE_NOT_FOUND' ? 'Bạn không còn quyền xem lịch của bản nháp này.'
        : 'Chưa tải được lịch lấy hàng. Vui lòng thử lại.');
    });
    return () => { active = false; };
  }, [business, draft, origin, destination, page, refresh]);

  function load(next: number) {
    onSelect();
    setSchedule(undefined);
    setError('');
    setPage(next);
    setRefresh(value => value + 1);
  }

  return <div className="pb-pickup">
    <p><strong>Địa chỉ lấy hàng</strong><br />{[address.addressLine, address.locality, address.administrativeArea].join(', ')}</p>
    {error ? <p role="alert" className="cp-notice cp-error">{error}</p>
      : !schedule ? <p role="status">Đang tìm khung giờ còn chỗ…</p>
      : schedule.items.length === 0 ? <p role="status">{page || schedule.hasMore
        ? 'Trang này không còn khung giờ phù hợp.' : 'Tuyến này chưa có lịch trống. Bạn có thể gửi tại trạm hoặc xem lại sau.'}</p>
      : <><label htmlFor="pickup-time">Khung giờ lấy hàng</label>
        <select id="pickup-time" value={selected?.slotId ?? ''} aria-describedby="pickup-note"
          onChange={event => onSelect(schedule.items.find(slot => slot.slotId === event.target.value))}>
          <option value="">Chọn ngày và giờ</option>
          {schedule.items.map(slot => <option key={slot.slotId} value={slot.slotId}>{pickupTimeLabel(slot)}</option>)}
        </select>
        <p className="pw-small" id="pickup-note">Giờ địa phương nơi lấy hàng. Chỗ được giữ khi bạn xác nhận đặt vận đơn.</p></>}
    {(schedule || error) && <div className="sl-actions">
      {page > 0 && <button className="pw-secondary" type="button" onClick={() => load(page - 1)}>Lịch trước</button>}
      <button className="pw-secondary" type="button" onClick={() => load(page)}>{error ? 'Thử lại' : 'Cập nhật lịch'}</button>
      {schedule?.hasMore && <button className="pw-secondary" type="button" onClick={() => load(page + 1)}>Lịch tiếp theo</button>}
    </div>}
  </div>;
}

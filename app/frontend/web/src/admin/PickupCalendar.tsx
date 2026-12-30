import { useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import { networkProblem, pickupInstant, stationTime } from './network-data';
import type { PickupDay, PickupSlot, PickupWrite } from './network-data';

type Station = {
  id: string; areaCode: string; timezone: string; version: number;
  outgoing: { serviceCode: string; datasetVersion: string }[];
};

type Props = { station: Station; day?: PickupDay; setDay: (day?: PickupDay) => void; denied: () => void };
export default function PickupCalendar(props: Props) {
  const { station } = props;
  try { new Intl.DateTimeFormat('vi-VN', { timeZone: station.timezone }); }
  catch { return <p role="alert">Không đọc được múi giờ bưu cục để xem lịch lấy hàng.</p>; }
  return <CalendarDay {...props} />;
}

function CalendarDay({ station, day, setDay, denied }: Props) {
  const pending = adminSession.pendingPickup(station.id);
  const [date, setDate] = useState(() => pending?.body.date ?? stationTime(Date.now(), station.timezone).slice(0, 10));
  const [edit, setEdit] = useState<'closure' | 'new' | PickupSlot>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const today = stationTime(Date.now(), station.timezone).slice(0, 10);
  const writable = adminSession.hasNetworkWrite() && day?.stationVersion === station.version
    && day.zoneId === station.timezone && date >= today && !pending;
  const slot = typeof edit === 'object' ? edit : undefined;
  const services = station.outgoing.filter((link, i, all) => i === all.findIndex(l =>
    l.datasetVersion === link.datasetVersion && l.serviceCode === link.serviceCode));
  const time = (instant: string) => stationTime(instant, station.timezone).slice(11, 16);

  async function load(command?: PickupWrite) {
    setBusy(true); setError(''); setNotice('');
    try {
      if (command) {
        const receipt = await adminSession.writePickup(command);
        setNotice('Đã lưu ' + (command.body.operation === 'SLOT' ? 'khung giờ' : 'lịch nghỉ') + ' · phiên bản ' + receipt.version);
      }
      setDay(undefined); setEdit(undefined);
      setDay(await adminSession.pickupDay(station.id, date));
    } catch (failure) {
      const code = failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE';
      if ((!command && code === 'ACCESS_DENIED') || code === 'SESSION_INVALID') return denied();
      if (['ACCESS_DENIED', 'PRECONDITION_STALE', 'OUTCOME_UNKNOWN'].includes(code)) {
        setDay(undefined); setEdit(undefined);
      }
      setError(code === 'PRECONDITION_STALE' ? 'Lịch hoặc bưu cục đã thay đổi. Tải lại trước khi sửa.'
        : code === 'STATE_CONFLICT' || code === 'RESOURCE_IN_USE' ? 'Kiểm tra giờ mở cửa, dịch vụ, các khung giờ trùng và đơn đã đặt.'
        : code === 'OUTCOME_UNKNOWN' ? '' : networkProblem(code));
    } finally { setBusy(false); }
  }

  function save(form: FormData) {
    if (!day || !writable || !edit || busy) return;
    const reason = String(form.get('reason')).trim();
    if (!reason) return setError('Nhập lý do thay đổi.');
    const common = { stationVersion: day.stationVersion, date, reason };
    const command = { stationId: station.id, key: crypto.randomUUID() };
    if (edit === 'closure') {
      void load({ ...command, body: { ...common, operation: 'CLOSURE', expectedVersion: day.closureVersion, closed: !day.closed } });
      return;
    }
    const service = slot ?? services[Number(form.get('service'))];
    const startsAt = pickupInstant(date, String(form.get('start')), day.zoneId);
    const endsAt = pickupInstant(date, String(form.get('end')), day.zoneId);
    if (!startsAt || !endsAt || endsAt <= startsAt || Date.parse(startsAt) <= Date.now())
      return setError('Chọn giờ bắt đầu trong tương lai và giờ kết thúc muộn hơn trong cùng ngày.');
    const capacity = Number(form.get('capacity'));
    if (day.slots.some(s => s.id !== slot?.id && s.areaCode === station.areaCode &&
        Date.parse(s.startsAt) < Date.parse(endsAt) && Date.parse(s.endsAt) > Date.parse(startsAt) &&
        (s.serviceCode === service.serviceCode || s.booked > 0 || s.capacity !== capacity ||
          Date.parse(s.startsAt) !== Date.parse(startsAt) || Date.parse(s.endsAt) !== Date.parse(endsAt))))
      return setError('Giờ lấy trùng với lịch đã có. Hai dịch vụ chỉ có thể dùng chung khung giờ khi cùng sức chứa và chưa có đơn.');
    void load({ ...command, body: { ...common, operation: 'SLOT', expectedVersion: slot?.version ?? 0,
      slotId: slot?.id ?? null, areaCode: slot?.areaCode ?? station.areaCode, datasetVersion: service.datasetVersion,
      serviceCode: service.serviceCode, startsAt, endsAt, capacity } });
  }

  const booked = day?.slots.some(s => s.booked > 0);
  return <section id="pickup-calendar" tabIndex={-1} className="ap-network-editor" aria-label="Lịch lấy hàng">
    <h4>Lịch lấy hàng · {station.areaCode}</h4>
    <form className="ap-filters" onSubmit={e => { e.preventDefault(); void load(); }}>
      <label>Ngày lấy hàng ({station.timezone})<input type="date" required value={date} disabled={busy || !!pending}
        onChange={e => { setDate(e.target.value); setDay(undefined); setEdit(undefined); setError(''); setNotice(''); }} /></label>
      <button className="ap-secondary" disabled={busy || !!pending}>{day ? 'Tải lại lịch' : 'Xem lịch'}</button>
    </form>
    {busy && <p role="status">Đang cập nhật lịch…</p>}
    {notice && <p role="status">{notice}</p>}
    {pending && !busy && adminSession.hasNetworkWrite() && <div className="ap-network-impact">
      <p>Chưa xác nhận kết quả lưu {pending.body.operation === 'SLOT' ? 'khung giờ' : 'lịch nghỉ'} ngày {pending.body.date}.</p>
      <button className="ap-secondary" onClick={() => void load(pending)}>Thử lại yêu cầu cũ</button>
    </div>}
    {day && <>
      <p>{day.closed ? 'Ngày nghỉ lấy hàng' : 'Không có lịch nghỉ'} · Phiên bản lịch nghỉ {day.closureVersion}</p>
      {(day.stationVersion !== station.version || day.zoneId !== station.timezone) && <p role="alert">Hãy mở lại chi tiết bưu cục để xem cấu hình mới.</p>}
      {day.slots.length ? <div className="ap-table-scroll"><table data-records="" aria-label="Khung giờ lấy hàng">
        <thead><tr><th>Giờ lấy</th><th>Vùng</th><th>Dịch vụ</th><th>Bộ dữ liệu</th><th>Đã đặt / Sức chứa</th><th>Phiên bản</th>{writable && <th>Thao tác</th>}</tr></thead>
        <tbody>{day.slots.map(s => <tr key={s.id}><td data-label="Giờ lấy">{time(s.startsAt)} – {time(s.endsAt)}</td>
          <td data-label="Vùng">{s.areaCode}</td><td data-label="Dịch vụ">{s.serviceCode}</td><td data-label="Bộ dữ liệu">{s.datasetVersion}</td><td data-label="Đã đặt / Sức chứa">{s.booked} / {s.capacity}</td><td data-label="Phiên bản">{s.version}</td>
          {writable && <td data-label="Thao tác">{s.booked ? 'Đã có đơn' : day.closed || Date.parse(s.startsAt) <= Date.now() ? 'Đã đóng' :
            <button className="ap-secondary" disabled={!!edit || busy} onClick={() => setEdit(s)}>Sửa khung giờ</button>}</td>}
        </tr>)}</tbody>
      </table></div> : <p>Chưa có khung giờ lấy hàng trong ngày.</p>}
      {writable && !edit && <>
        {!day.closed && (services.length ? <button className="ap-primary" disabled={busy} onClick={() => setEdit('new')}>Thêm khung giờ</button>
          : <p>Bưu cục chưa có tuyến đi để chọn dịch vụ.</p>)}
        {date > today && !booked && <button className="ap-secondary" disabled={busy} onClick={() => setEdit('closure')}>{day.closed ? 'Mở lại ngày lấy hàng' : 'Đặt ngày nghỉ'}</button>}
        {booked && <p>Ngày đã có đơn đặt lấy hàng nên không thể đặt ngày nghỉ.</p>}
      </>}
      {writable && edit && <form onSubmit={e => { e.preventDefault(); save(new FormData(e.currentTarget)); }}>
        <fieldset disabled={busy}>
          <legend>{edit === 'closure' ? (day.closed ? 'Mở lại ngày lấy hàng' : 'Đặt ngày nghỉ') : slot ? 'Sửa khung giờ' : 'Thêm khung giờ'}</legend>
          {edit !== 'closure' && <>
            {slot ? <p>{slot.areaCode} · {slot.serviceCode} · {slot.datasetVersion}</p> :
              <label>Dịch vụ và bộ dữ liệu<select name="service" required defaultValue="">
                <option value="">Chọn dịch vụ</option>
                {services.map((s, i) => <option key={i} value={i}>{s.serviceCode} · {s.datasetVersion}</option>)}
              </select></label>}
            <label>Sức chứa<input type="number" name="capacity" min={1} max={2147483647} required defaultValue={slot?.capacity} /></label>
            <label>Giờ bắt đầu<input name="start" type="time" required defaultValue={slot && time(slot.startsAt)} /></label>
            <label>Giờ kết thúc<input name="end" type="time" required defaultValue={slot && time(slot.endsAt)} /></label>
          </>}
          <label>Lý do cập nhật lịch<input name="reason" required maxLength={500} /></label>
        </fieldset>
        <button className="ap-primary" disabled={busy}>Lưu lịch</button>
        <button className="ap-secondary" type="button" disabled={busy} onClick={() => { setEdit(undefined); setError(''); }}>Hủy</button>
      </form>}
    </>}
    {error && <p role="alert">{error}</p>}
  </section>;
}

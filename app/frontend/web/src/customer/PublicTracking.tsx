import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { useLocation } from 'react-router-dom';
import { lookupPublicTracking, publicReference, PublicTrackingError } from './public-tracking';
import type { PublicTrackingView } from './public-tracking';
import { shipmentDate } from './shipment-management';
import { ShipmentProgress } from './ShipmentProgress';
import './public-tracking.css';
const activityLabels: Record<PublicTrackingView['milestones'][number]['type'], string> = { BOOKING_CONFIRMED: 'Booking đã xác nhận', STATION_ACCEPTED: 'Carrier đã tiếp nhận đủ kiện', HANDOVER_RECORDED: 'Đã ghi nhận bàn giao vận chuyển', DEPARTURE_RECORDED: 'Đã ghi nhận khởi hành', ARRIVAL_RECORDED: 'Đã ghi nhận đến điểm tiếp nhận', RECEIVING_RECORDED: 'Đã ghi nhận tiếp nhận tại điểm đến', DELIVERY_CONFIRMED: 'Đã ghi nhận giao đủ kiện' };

export default function PublicTracking() {
  const { hash } = useLocation();
  return <Lookup key={hash} initial={hash.slice(1)} />;
}
function Lookup({ initial }: { initial: string }) {
  const [input, setInput] = useState(initial);
  const [request, setRequest] = useState(initial ? { key: 1, reference: initial, valid: publicReference(initial) } : undefined);
  const [result, setResult] = useState<{ key: number; value?: PublicTrackingView; error?: string }>();
  useEffect(() => {
    if (!request?.valid) return;
    const controller = new AbortController();
    void lookupPublicTracking(request.reference, controller.signal).then(value => {
      if (!controller.signal.aborted) setResult({ key: request.key, value });
    }).catch(error => {
      if (!controller.signal.aborted) setResult({ key: request.key, error: error instanceof PublicTrackingError ? error.code : 'SOURCE_UNAVAILABLE' });
    });
    return () => controller.abort();
  }, [request]);
  const current = result?.key === request?.key ? result : undefined;
  const busy = Boolean(request?.valid && !current);
  const error = request && !request.valid ? 'LOOKUP_NOT_FOUND' : current?.error;
  function submit(event: FormEvent) { event.preventDefault(); const reference = input.trim(); setInput(reference); setRequest(r => ({ key: (r?.key ?? 0) + 1, reference, valid: publicReference(reference) })); }
  return <section className="ps-inner-page ps-container pt-page"><h1>Tra cứu hành trình</h1>
    <form className="pt-form" onSubmit={submit}><label htmlFor="public-tracking-reference">Mã tra cứu công khai</label><div><input id="public-tracking-reference" value={input} onChange={e => setInput(e.target.value)} maxLength={100} autoComplete="off" autoCapitalize="none" spellCheck={false} disabled={busy} aria-describedby="public-tracking-help" /><button className="ps-button ps-button-dark" type="submit" disabled={busy}>{busy ? 'Đang tra cứu…' : 'Tra cứu'}</button></div><p id="public-tracking-help">Mã bắt đầu bằng APT-. Có thể dán mã hoặc mở liên kết chia sẻ; không sử dụng mã Parcel hay mã AP-SIM.</p></form>
    {busy && <p role="status">Đang tải hành trình từ hệ thống…</p>}
    {error === 'LOOKUP_NOT_FOUND' && <div className="pc-card pc-illustrated" role="status"><div><h2>Chưa tìm thấy vận đơn</h2><p>Mã tra cứu không hợp lệ hoặc chưa có trong hệ thống. Hãy kiểm tra mã được người gửi chia sẻ.</p></div><img alt="" src="/media/argo/parcel.png" /></div>}
    {error && error !== 'LOOKUP_NOT_FOUND' && <div className="pt-notice" role="alert"><p>{error === 'RATE_LIMITED' ? 'Đã vượt giới hạn tra cứu. Vui lòng chờ một phút rồi thử lại.' : 'Chưa tải được nguồn hành trình. Lỗi này không xác nhận vận đơn không tồn tại.'}</p><button className="pw-secondary" type="button" onClick={() => setRequest(r => r ? { ...r, key: r.key + 1 } : r)}>Thử lại</button></div>}
    {current?.value && <section className="pt-result pc-pair" aria-label="Kết quả tra cứu">
      <div className="pc-card">
        <ShipmentProgress title={current.value.progress === 'DELIVERED' ? 'Đã ghi nhận giao hàng thành công'
            : current.value.progress === 'MOVEMENT_RECORDED' ? 'Đã ghi nhận hoạt động vận chuyển'
            : current.value.progress === 'HANDOVER_RECORDED' ? 'Đã có mốc bàn giao vận chuyển'
            : current.value.progress === 'AT_STATION' ? 'Carrier đã tiếp nhận tại Station' : 'Booking đã xác nhận'} subtitle="LOCAL/TEST · Dữ liệu thử nghiệm. Chỉ hiển thị các mốc có sự kiện nguồn."
          confirmed={current.value.progress === 'DELIVERED' ? 4 : current.value.progress === 'MOVEMENT_RECORDED' ? 3 :
            current.value.milestones.some(m => m.type === 'STATION_ACCEPTED') ? 2 : 1} />
        {current.value.progress === 'DELIVERED' && <p>Nguồn vận hành đã xác nhận giao thành công cho toàn bộ kiện của vận đơn.</p>}{current.value.progress === 'MOVEMENT_RECORDED' && <p>Các mốc vận chuyển là hoạt động đã ghi nhận. Các kiện có thể được tiếp nhận vào những thời điểm khác nhau; đây không phải xác nhận giao hàng.</p>}{current.value.progress === 'HANDOVER_RECORDED' && <p>Mốc bàn giao không xác nhận đã khởi hành, đến đích hoặc giao hàng.</p>}
      </div>
      <div className="pc-card"><h2>Mốc công khai</h2><ol>{current.value.milestones.map(m => <li key={m.type}><strong>{activityLabels[m.type]}</strong><time dateTime={m.occurredAt}>{shipmentDate(m.occurredAt)}</time></li>)}</ol></div>
    </section>}
    <details className="pc-card">
      <summary>Cách lấy mã và đọc hành trình</summary>
      <p>Người gửi đăng nhập, chọn vận đơn rồi mở thẻ Hành trình để lấy mã tra cứu. Người nhận có thể dán mã APT- vào ô trên hoặc mở liên kết người gửi chia sẻ.</p>
      <p>Với đơn nhiều kiện, một mốc tại trạm có thể chỉ áp dụng cho một phần đơn. Chỉ xem là giao đủ khi hệ thống xác nhận giao thành công toàn bộ kiện. Nếu thiếu mốc, người gửi có thể mở mục hỗ trợ của vận đơn để kiểm tra.</p>
    </details>
    <p className="pt-privacy">Thông tin người gửi/nhận, địa chỉ, địa điểm nội bộ, chi tiết kiện, POD và tài chính không được công bố. Người có mã tra cứu có thể xem tiến độ công khai.</p>
  </section>;
}

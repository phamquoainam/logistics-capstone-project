import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { useLocation } from 'react-router-dom';
import { lookupPublicTracking, publicReference, PublicTrackingError } from './public-tracking';
import type { PublicTrackingView } from './public-tracking';
import { shipmentDate } from './shipment-management';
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
  return <section className="ps-inner-page ps-container pt-page"><span className="ps-eyebrow">THEO DÕI VẬN ĐƠN</span><h1>Tra cứu hành trình</h1>
    <p className="ps-inner-lead">Sử dụng mã tra cứu công khai được người gửi chia sẻ. Kết quả chỉ gồm tiến độ và thời điểm của các mốc đã ghi nhận.</p>
    <form className="pt-form" onSubmit={submit}><label htmlFor="public-tracking-reference">Mã tra cứu công khai</label><div><input id="public-tracking-reference" value={input} onChange={e => setInput(e.target.value)} maxLength={100} autoComplete="off" autoCapitalize="none" spellCheck={false} disabled={busy} aria-describedby="public-tracking-help" /><button className="ps-button ps-button-dark" type="submit" disabled={busy}>{busy ? 'Đang tra cứu…' : 'Tra cứu'}</button></div><p id="public-tracking-help">Mã bắt đầu bằng APT-. Có thể dán mã hoặc mở liên kết chia sẻ; không sử dụng mã Parcel hay mã AP-SIM.</p></form>
    {busy && <p role="status">Đang tải hành trình từ hệ thống…</p>}
    {error === 'LOOKUP_NOT_FOUND' && <p className="pt-notice" role="status">Mã tra cứu không hợp lệ hoặc chưa có trong hệ thống. Hãy kiểm tra mã được người gửi chia sẻ.</p>}
    {error && error !== 'LOOKUP_NOT_FOUND' && <div className="pt-notice" role="alert"><p>{error === 'RATE_LIMITED' ? 'Đã vượt giới hạn tra cứu. Vui lòng chờ một phút rồi thử lại.' : 'Chưa tải được nguồn hành trình. Lỗi này không xác nhận vận đơn không tồn tại.'}</p><button className="pw-secondary" type="button" onClick={() => setRequest(r => r ? { ...r, key: r.key + 1 } : r)}>Thử lại</button></div>}
    {current?.value && <section className="pt-result" aria-labelledby="public-tracking-result"><h2 id="public-tracking-result">{current.value.progress === 'DELIVERED' ? 'Đã ghi nhận giao hàng thành công' : current.value.progress === 'MOVEMENT_RECORDED' ? 'Đã ghi nhận hoạt động vận chuyển' : current.value.progress === 'HANDOVER_RECORDED' ? 'Đã có mốc bàn giao vận chuyển' : current.value.progress === 'AT_STATION' ? 'Carrier đã tiếp nhận tại Station' : 'Booking đã xác nhận'}</h2><p>LOCAL/TEST · Dữ liệu thử nghiệm. Chỉ hiển thị các mốc có sự kiện nguồn.</p><ol>{current.value.milestones.map(m => <li key={m.type}><strong>{activityLabels[m.type]}</strong><time dateTime={m.occurredAt}>{shipmentDate(m.occurredAt)}</time></li>)}</ol>{current.value.progress === 'DELIVERED' && <p>Nguồn vận hành đã xác nhận giao thành công cho toàn bộ kiện của vận đơn.</p>}{current.value.progress === 'MOVEMENT_RECORDED' && <p>Các mốc vận chuyển là hoạt động đã ghi nhận. Các kiện có thể được tiếp nhận vào những thời điểm khác nhau; đây không phải xác nhận giao hàng.</p>}{current.value.progress === 'HANDOVER_RECORDED' && <p>Mốc bàn giao không xác nhận đã khởi hành, đến đích hoặc giao hàng.</p>}</section>}
    <p className="pt-privacy">Thông tin người gửi/nhận, địa chỉ, địa điểm nội bộ, chi tiết kiện, POD và tài chính không được công bố. Người có mã tra cứu có thể xem tiến độ công khai.</p>
  </section>;
}

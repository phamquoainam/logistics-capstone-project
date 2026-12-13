import { useEffect, useRef, useState } from 'react';
import { useShipmentReadDenial } from './PrivateShipmentTimeline';
import { publicReference } from './public-tracking';
import './public-tracking.css';

export function PublicTrackingShare({ scopeKey, load }: { scopeKey: string; load: () => Promise<string> }) {
  return <Share key={scopeKey} load={load} />;
}
function Share({ load }: { load: () => Promise<string> }) {
  const [reference, setReference] = useState(''), [busy, setBusy] = useState(false), [message, setMessage] = useState('');
  const generation = useRef(0);
  const handleDenial = useShipmentReadDenial();
  useEffect(() => () => { generation.current++; }, []);
  async function read() {
    if (busy) return;
    const epoch = ++generation.current; setBusy(true); setMessage(''); setReference('');
    try { const value = await load(); if (!publicReference(value)) throw new Error('RESPONSE_INVALID'); if (generation.current === epoch) setReference(value); }
    catch (failure) {
      if (generation.current === epoch && !handleDenial(failure)) {
        setMessage('Chưa lấy được mã chia sẻ. Hãy kiểm tra phiên, quyền đọc và trạng thái dịch vụ rồi thử lại.');
      }
    }
    finally { if (generation.current === epoch) setBusy(false); }
  }
  const link = reference ? window.location.origin + '/tracking#' + reference : '';
  async function copy(value: string) {
    const epoch = generation.current; setMessage('');
    try { await navigator.clipboard.writeText(value); if (generation.current === epoch) setMessage('Đã sao chép.'); }
    catch { if (generation.current === epoch) setMessage('Trình duyệt chưa cho phép sao chép. Bạn có thể chọn mã hoặc liên kết bên dưới để sao chép thủ công.'); }
  }
  return <section className="pt-share"><h3>Chia sẻ hành trình công khai</h3><p>Người có mã hoặc liên kết có thể xem tiến độ và thời điểm. Thông tin cá nhân, chi tiết kiện, POD và tài chính vẫn riêng tư.</p>
    <button className="pw-secondary" type="button" aria-disabled={busy} aria-busy={busy} onClick={() => { void read(); }}>{busy ? 'Đang lấy mã…' : reference ? 'Kiểm tra lại mã chia sẻ' : 'Lấy mã tra cứu công khai'}</button>
    {reference && <><label>Mã tra cứu<input className="pt-reference" readOnly value={reference} onFocus={e => e.target.select()} /></label><div className="pt-actions"><button className="pw-secondary" type="button" onClick={() => { void copy(reference); }}>Sao chép mã</button><button className="pw-secondary" type="button" onClick={() => { void copy(link); }}>Sao chép liên kết</button><a className="pw-secondary" href={link} target="_blank" rel="noopener noreferrer" referrerPolicy="no-referrer">Mở trang tra cứu</a></div><label>Liên kết chia sẻ<input className="pt-reference" readOnly value={link} onFocus={e => e.target.select()} /></label></>}
    {message && <p role="status">{message}</p>}
  </section>;
}

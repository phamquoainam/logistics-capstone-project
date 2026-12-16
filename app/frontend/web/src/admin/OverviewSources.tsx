import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { AdminSessionError, adminSession } from './session';
import { parsePlatform } from './data';
import type { PlatformStatus } from './data';
import { SourceState } from '../internal/InternalShell';

export function OperationalRisk({ merchant = false, work = false }: { merchant?: boolean; work?: boolean }) {
  return <section className="ap-risk" aria-label="Operational Risk"><div className="ap-panel"><h2>Rủi ro vận hành</h2><p>Chỉ hiển thị incident, risk hold hoặc escalation khi có sự kiện và policy authoritative. UNPAID không đồng nghĩa quá hạn; chờ bàn giao không đồng nghĩa vi phạm SLA.</p></div><div className="ap-v2-charts"><SourceState state="UNAVAILABLE" title="Network & SLA">Chưa có registry mạng lưới thương mại, lịch khai thác và policy SLA để xác định tồn đọng hoặc chậm chặng.</SourceState><SourceState state="UNAVAILABLE" title="Risk holds & Escalations">Chưa có nguồn risk case hoặc escalation được cấp authority. Không suy ra mức độ rủi ro từ số hồ sơ đang mở.</SourceState></div><p className="ap-work-links">{work && <Link to="/admin/account?tab=queue">Xem công việc được phân công</Link>}{merchant && <Link to="/admin?tab=merchant">Xem hàng đợi hồ sơ Merchant</Link>}</p></section>;
}

export function ServiceHealth() {
  const [value, setValue] = useState<PlatformStatus | null>(null), [error, setError] = useState(''), [refresh, setRefresh] = useState(0);
  useEffect(() => {
    let active = true;
    void adminSession.read('platform', new URLSearchParams(), parsePlatform).then(result => {
      if (active) setValue(result);
    }).catch((failure: unknown) => {
      if (!active) return;
      setError(failure instanceof AdminSessionError && failure.code === 'ACCESS_DENIED'
        ? 'Bạn chưa có quyền kỹ thuật để kiểm tra API quản trị.'
        : 'Chưa kiểm tra được API quản trị. Hãy thử lại.');
    });
    return () => { active = false; };
  }, [refresh]);

  const pending = !value && !error;
  function checkAgain() {
    if (pending) return;
    setValue(null);
    setError('');
    setRefresh(n => n + 1);
  }

  return <section className="ap-service-health" aria-label="Tình trạng dịch vụ">
    <div className="ap-v2-title">
      <div>
        <h2>Tình trạng dịch vụ</h2>
        <p>Kết quả chỉ phản ánh khả năng phản hồi của API quản trị tại thời điểm kiểm tra.</p>
      </div>
      <button type="button" className="ap-secondary" aria-disabled={pending} onClick={checkAgain}>
        Kiểm tra lại dịch vụ
      </button>
    </div>
    {pending && <p role="status">Đang kiểm tra API quản trị…</p>}
    {error && <p role="alert">{error}</p>}
    {value && <>
      <section className="ap-panel" role="status" aria-atomic="true">
        <h3>API quản trị</h3>
        <strong className={value.apiAvailability === 'UP' ? 'ap-health-up' : ''}>
          {value.apiAvailability === 'UP' ? 'Đang phản hồi' : 'Chưa khả dụng'}
        </strong>
        <p>Kiểm tra lúc <time dateTime={value.checkedAt}>{new Date(value.checkedAt).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' })}</time> (giờ Việt Nam).</p>
      </section>
      <div className="ap-health-grid">
        {[
          { title: 'Hàng đợi', source: value.queues, detail: 'Chưa xác định được số yêu cầu đang chờ xử lý.' },
          { title: 'Tác vụ định kỳ', source: value.scheduledJobs, detail: 'Chưa có kết quả các lần chạy theo lịch.' },
          { title: 'Lỗi tích hợp', source: value.integrationFailures, detail: 'Chưa xác định được số lần kết nối với dịch vụ khác bị lỗi.' },
        ].map(item => <SourceState key={item.title} state="UNAVAILABLE" title={item.title}>
          {item.source.availability === 'SOURCE_NOT_IMPLEMENTED' ? item.detail : 'Chưa có dữ liệu trong phạm vi truy cập của bạn.'}
        </SourceState>)}
      </div>
    </>}
  </section>;
}

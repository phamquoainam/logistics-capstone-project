import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { adminSession, AdminSessionError } from './session';
import { parseStartupConfiguration } from './platform-configuration-data';
import type { StartupConfiguration } from './platform-configuration-data';

export default function PlatformConfiguration({ environment }: { environment: 'LOCAL' | 'TEST' }) {
  const [value, setValue] = useState<StartupConfiguration | null>(null), [error, setError] = useState(''), [refresh, setRefresh] = useState(0), [loading, setLoading] = useState(true);
  const [key, setKey] = useState(''), [owner, setOwner] = useState('');
  useEffect(() => {
    let active = true;setValue(null);setError('');setLoading(true);
    void adminSession.read('configuration', new URLSearchParams(), raw => parseStartupConfiguration(raw, environment)).then(result => { if (active) setValue(result); }).catch(failure => { if (active) setError(failure instanceof AdminSessionError && failure.code === 'ACCESS_DENIED' ? 'Bạn chưa có quyền đọc cấu hình kỹ thuật.' : 'Chưa đọc được cấu hình khởi động. Vui lòng thử lại.'); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [environment, refresh]);
  const rows = value?.flags.filter(flag => flag.key.includes(key.trim().toLowerCase()) && (!owner || flag.owner === owner)) ?? [];
  const time = (stamp: string) => new Date(stamp).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh' });
  return <section className="ap-configuration" aria-label="Cấu hình khởi động">
    <div className="ap-panel"><div className="ap-panel-heading"><h2>Cấu hình khởi động</h2><button className="ap-secondary" disabled={loading} onClick={() => { setValue(null);setError('');setLoading(true);setRefresh(n => n + 1); }}>Làm mới cấu hình</button></div>
      {loading && <p role="status">Đang đọc cấu hình…</p>}{error && <p role="alert">{error}</p>}
      {value && <>
        <div className="ap-configuration-filters"><div><label htmlFor="configuration-key">Tìm key trong danh sách</label><input id="configuration-key" value={key} maxLength={100} onChange={event => setKey(event.target.value)} /></div><div><label htmlFor="configuration-owner">Owner</label><select id="configuration-owner" value={owner} onChange={event => setOwner(event.target.value)}><option value="">Tất cả owner</option><option value="identity">identity</option><option value="merchant">merchant</option></select></div></div>
        <p role="status">{rows.length} / 8 cờ trong danh sách được phép xem.</p>
        <div className="ap-table-scroll" tabIndex={0} role="region" aria-label="Danh sách cờ cấu hình"><table data-records=""><caption>Cấu hình bật/tắt tại lần khởi động</caption><thead><tr><th scope="col">Key</th><th scope="col">Owner</th><th scope="col">Schema</th><th scope="col">Phân loại</th><th scope="col">Giá trị cấu hình</th></tr></thead><tbody>{rows.map(flag => <tr key={flag.key}><th data-label="Key" scope="row"><code>{flag.key}</code></th><td data-label="Owner">{flag.owner}</td><td data-label="Schema">{flag.schema}</td><td data-label="Phân loại">Metadata vận hành không bí mật</td><td data-label="Giá trị cấu hình">{flag.configuredEnabled ? 'Được cấu hình bật' : 'Được cấu hình tắt'}</td></tr>)}</tbody></table></div>
        {rows.length === 0 && <p>Không có key khớp bộ lọc cục bộ.</p>}
        <p>Phiên bản cấu hình, phê duyệt thay đổi và kế hoạch rollout: chưa có nguồn dữ liệu.</p>
      </>}
    </div>
    <aside className="ap-panel"><h3>Phạm vi cấu hình</h3>
{value && <dl className="ap-configuration-summary"><dt>Môi trường</dt><dd>{value.environment} · SANDBOX</dd><dt>Chụp lúc khởi động</dt><dd><time dateTime={value.capturedAt}>{time(value.capturedAt)}</time></dd><dt>Đọc từ máy chủ</dt><dd><time dateTime={value.observedAt}>{time(value.observedAt)}</time></dd></dl>}
      <p>Chỉ đọc cấu hình tại lần khởi động này. Thay đổi cần khởi động lại; làm mới không đọc lại cấu hình đang sửa.</p>
      <p>Cờ được cấu hình bật không chứng minh chức năng đã hoạt động, có quyền truy cập, gửi được thư hoặc dịch vụ đang khỏe.</p>
      <Link to="/admin/platform/health">Xem tình trạng API quản trị</Link>
    </aside>
  </section>;
}

import { useEffect, useRef, useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import { parseStaffDetail } from './staff-directory-data';
import type { StaffDetail } from './staff-directory-data';
import { identityProblem, identityStatus } from './identity-data';

const principalStatus = { PENDING: 'Chờ xác minh Staff', ACTIVE: 'Danh tính Staff đã xác minh', CANCELLED: 'Danh tính Staff đã hủy' };
export default function StaffDirectory() {
  const [detail, setDetail] = useState<StaffDetail>(), [target, setTarget] = useState('');
  const [busy, setBusy] = useState(false), [error, setError] = useState('');
  const generation = useRef(0);
  useEffect(() => () => { generation.current++; }, []);
  async function lookup() {
    if (busy) return;
    const current = ++generation.current, id = target.trim(); setDetail(undefined); setError('');
    if (!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(id) || id === '00000000-0000-0000-0000-000000000000') { setError('VALIDATION_FAILED'); return; }
    setBusy(true);
    try { const value = await adminSession.staffDirectoryRead(body => parseStaffDetail(body, id), id); if (generation.current === current) setDetail(value); }
    catch (failure) { if (generation.current === current) setError(failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE'); }
    finally { if (generation.current === current) setBusy(false); }
  }
  const unavailable = error === 'SERVICE_UNAVAILABLE' || error === 'NETWORK_UNAVAILABLE';
  return <section className="ap-panel ps-directory" aria-labelledby="staff-directory-title">
    <h2 id="staff-directory-title">Tra cứu chi tiết Staff CSKH</h2>
    <p>Danh sách Staff hiện chưa khả dụng. Bạn có thể tra cứu chi tiết bằng mã tài khoản Staff đã được cung cấp.</p>
    <div className="ps-scope"><strong>Thông tin nhân sự chưa có nguồn</strong><p>Trạng thái làm việc, đơn vị/Station/Hub, MFA và danh sách phiên chưa khả dụng. Tài khoản hoạt động không tự có quyền xử lý nghiệp vụ CSKH.</p></div>
    <form className="ap-filters" onSubmit={event => { event.preventDefault(); void lookup(); }}><label>Mã tài khoản Staff<input required maxLength={36} autoComplete="off" value={target} disabled={busy} placeholder="UUID tài khoản Staff" onChange={event => { generation.current++; setTarget(event.target.value); setDetail(undefined); setError(''); }} /></label><button className="ap-primary" type="submit" disabled={busy || !target.trim()}>{busy ? 'Đang tra cứu…' : 'Tra cứu Staff'}</button></form>
    {error && <div role="alert" className="ap-error"><h3>{unavailable ? 'Chi tiết Staff chưa khả dụng' : 'Chưa thể mở dữ liệu Staff'}</h3><p>{error === 'VALIDATION_FAILED' ? 'Nhập đúng mã UUID tài khoản Staff đã được cung cấp.' : unavailable ? 'Chưa kết nối được nguồn Staff đã xác minh. Bạn có thể thử tra cứu lại.' : identityProblem(error)}</p></div>}
    {busy && <p role="status">Đang tải chi tiết Staff…</p>}
    {detail && !error && <section className="ps-detail" aria-labelledby="staff-detail-title"><div className="ps-list-heading"><h3 id="staff-detail-title">{detail.item.displayName}</h3><button className="ap-secondary" onClick={() => setDetail(undefined)}>Đóng chi tiết Staff</button></div><dl><div><dt>Tên đăng nhập</dt><dd>{detail.item.username}</dd></div><div><dt>Email đã ẩn</dt><dd>{detail.item.emailMasked}</dd></div><div><dt>Trạng thái tài khoản</dt><dd>{identityStatus[detail.item.accountStatus]}</dd></div><div><dt>Danh tính Staff</dt><dd>{principalStatus[detail.item.principalState]}</dd></div><div><dt>Phiên bản tài khoản / Staff</dt><dd>{detail.item.accountVersion} / {detail.item.principalVersion}</dd></div></dl><p>Thông tin chỉ đọc. Thay đổi quyền hoặc trạng thái Staff cần quy trình riêng được cấp phép.</p></section>}
  </section>;
}

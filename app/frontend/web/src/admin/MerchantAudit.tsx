import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { adminSession, AdminSessionError } from './session';
import { todayVietnam } from './data';
import { parseGovernanceAudit } from './audit-data';
import { auditApiParameters, auditLocationParameters, auditSourceLink, parseAuditLocation } from './audit-navigation';
import type { AuditLocation } from './audit-navigation';
import type { AuditDomain, AuditPage } from './audit-data';
const stamp = (value: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(value));
type CanReadSource = (domain: AuditDomain, target: string) => boolean;
export default function MerchantAudit({ organizationOnly, canReadSource }: { organizationOnly: boolean; canReadSource: CanReadSource }) {
  const [params, setParams] = useSearchParams();
  const query = useMemo(() => {
    const input = new URLSearchParams(params);
    // A legacy link with only a target ID refers to an application. Never reinterpret that ID.
    if (organizationOnly && !input.has('domain') && !input.has('targetId')) input.set('domain', 'MERCHANT_ORGANIZATION');
    return parseAuditLocation(input);
  }, [params, organizationOnly]);
  const heading = useRef<HTMLHeadingElement>(null);
  if (!query) return <section className="ap-panel" role="alert"><h2>Đường dẫn kiểm toán không hợp lệ</h2><p>Kiểm tra đối tượng, UUID, thời gian và trang. Không đọc lịch sử khi tham số không hợp lệ.</p><Link to="/admin/audit">Mở lại bộ lọc kiểm toán</Link></section>;
  if (organizationOnly && query.domain === 'MERCHANT_APPLICATION') return <section className="ap-panel" role="alert">
    <h2>Bạn chỉ có quyền xem lịch sử tổ chức</h2>
    <p>Bạn cần quyền kiểm toán hồ sơ Merchant để mở đường dẫn này.</p>
    <Link to="/admin/audit">Xem lịch sử tổ chức</Link>
  </section>;
  function navigate(next: AuditLocation) {
    heading.current?.focus();
    setParams(auditLocationParameters(next));
  }

  return <section className="ap-section ap-audit" aria-labelledby="audit-title">
    <header><h1 id="audit-title" ref={heading} tabIndex={-1}>Lịch sử kiểm toán Merchant</h1><p>Sự kiện đã lưu, theo phạm vi được cấp. Giờ Việt Nam.</p></header>
    <AuditResults key={params.toString()} organizationOnly={organizationOnly} query={query} navigate={navigate} canReadSource={canReadSource} />
  </section>;
}
function AuditResults({ query, navigate, organizationOnly, canReadSource }: { query: AuditLocation; organizationOnly: boolean; navigate: (query: AuditLocation) => void; canReadSource: CanReadSource }) {
  const [from, setFrom] = useState(query.from), [to, setTo] = useState(query.to), [domain, setDomain] = useState<AuditDomain>(query.domain), [target, setTarget] = useState(query.target), [refresh, setRefresh] = useState(0);
  const [rows, setRows] = useState<AuditPage | null>(null), [error, setError] = useState(''), [formError, setFormError] = useState(''), [loading, setLoading] = useState(true);
  const { domain: appliedDomain, from: appliedFrom, to: appliedTo, target: appliedTarget, page: appliedPage } = query;
  useEffect(() => {
    let active = true;setLoading(true);setRows(null);setError('');
    const current = { domain: appliedDomain, from: appliedFrom, to: appliedTo, target: appliedTarget, page: appliedPage };
    void adminSession.read('audit', auditApiParameters(current), value => parseGovernanceAudit(value, current)).then(value => { if (active) setRows(value); }).catch(failure => { if (active) { const code = failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE';setError(code === 'ACCESS_DENIED' || code === 'RESOURCE_NOT_FOUND' ? 'Phạm vi kiểm toán không còn khả dụng cho tài khoản này.' : 'Chưa tải được lịch sử. Vui lòng thử lại.'); } }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [appliedDomain, appliedFrom, appliedTo, appliedTarget, appliedPage, refresh]);
  function reload() {
    if (loading) return;
    setRows(null);
    setLoading(true);
    setRefresh(value => value + 1);
  }

  function apply() {
    if (loading) return;
    const next = parseAuditLocation(auditLocationParameters({ domain, target, from, to, page: 0 }));
    if (!next) {
      setFormError('Kiểm tra ngày và UUID đối tượng.');
      return;
    }
    setFormError('');
    if (auditLocationParameters(next).toString() === auditLocationParameters(query).toString()) {
      reload();
    } else {
      navigate(next);
    }
  }
  const showSource = rows?.items.some(row => canReadSource(query.domain, row.targetId));
  return <>
    <form className="ap-filters" onSubmit={event => { event.preventDefault();apply(); }}>
      <label htmlFor="audit-domain">Đối tượng<select id="audit-domain" disabled={organizationOnly} value={domain} onChange={event => setDomain(event.target.value as AuditDomain)}>{!organizationOnly && <option value="MERCHANT_APPLICATION">Hồ sơ Merchant</option>}<option value="MERCHANT_ORGANIZATION">Tổ chức Merchant</option></select></label>
      <label htmlFor="audit-from">Từ ngày<input id="audit-from" type="date" value={from} max={todayVietnam()} onChange={event => setFrom(event.target.value)} required /></label><label htmlFor="audit-to">Đến ngày<input id="audit-to" type="date" value={to} max={todayVietnam()} onChange={event => setTo(event.target.value)} required /></label>
      <label htmlFor="audit-target">UUID đối tượng (tùy chọn)<input id="audit-target" value={target} maxLength={36} spellCheck={false} onChange={event => setTarget(event.target.value)} /></label>
      <button className="ap-primary" type="submit" aria-disabled={loading}>Áp dụng</button><button className="ap-secondary" type="button" onClick={reload} aria-disabled={loading}>Làm mới</button>
    </form>
    <p>Bộ lọc đang áp dụng: {query.domain === 'MERCHANT_APPLICATION' ? 'Hồ sơ Merchant' : 'Tổ chức Merchant'} · {query.from} – {query.to}{query.target ? ' · ' + query.target : ''}.</p>
    {formError && <p role="alert">{formError}</p>}{error && <p role="alert" className="ap-error">{error}</p>}{loading && <p role="status">Đang tải lịch sử…</p>}
    {rows && <>{query.target && canReadSource(query.domain, query.target) && <p><Link to={auditSourceLink(query.domain, query.target)}>Mở bản ghi nguồn</Link></p>}
      <div className="ap-table-scroll" role="region" tabIndex={0} aria-label="Sự kiện kiểm toán Merchant">
        <table>
          <thead>
            <tr><th>Thời gian</th><th>Thao tác</th><th>Đối tượng</th><th>Phiên bản</th><th>Mã lý do</th><th>Mã tương quan</th>{showSource && <th>Nguồn</th>}</tr>
          </thead>
          <tbody>
            {rows.items.map(row => (
              <tr key={row.id}>
                <td>{stamp(row.occurredAt)}</td>
                <td>
                  {row.operation}
                  <details className="ap-audit-actor">
                    <summary>Mã người thực hiện</summary>
                    <code>{row.actorId}</code>
                  </details>
                </td>
                <td><code>{row.targetId}</code></td>
                <td>{row.priorVersion} / {row.newVersion}</td>
                <td>{row.reasonCode}</td>
                <td><code>{row.requestId}</code></td>
                {showSource && <td>{canReadSource(query.domain, row.targetId) && <Link to={auditSourceLink(query.domain, row.targetId)} aria-label={'Mở nguồn sự kiện ' + row.id}>Mở nguồn</Link>}</td>}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {rows.items.length === 0 && <p>Không có sự kiện trong bộ lọc này.</p>}
      <nav aria-label="Phân trang lịch sử"><button className="ap-secondary" disabled={loading || query.page === 0} onClick={() => navigate({ ...query, page: query.page - 1 })}>Trước</button><span>Trang {query.page + 1}</span><button className="ap-secondary" disabled={loading || !rows.hasNext || query.page >= 10000} onClick={() => navigate({ ...query, page: query.page + 1 })}>Tiếp</button></nav></>}
  </>;
}

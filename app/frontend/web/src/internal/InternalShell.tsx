import { stationReturnsEnabled } from '../customer/return-handover';
import { showStationHandbacks } from './handback-feature';
import { reconciliationTarget } from '../customer/reconciliation-target';
import { useState } from 'react';
import type { ReactNode } from 'react';
import { Link, useLocation } from 'react-router-dom';
import type { AdminContext } from '../admin/data';
import { adminGroups, adminModules, canOpenModule, canOpenOverview, canSwitchPortal, overviewEntries, overviewSelection, portalNames, resolveAdminModule } from './navigation';
import type { DataState, Portal } from './navigation';
import { assignmentEnabled } from '../customer/cashier-assignment-data';
import { journalTarget } from '../customer/cashier-target';
import './internal.css';

export function SourceState({ state, title, children }: { state: DataState; title: string; children: ReactNode }) {
  const names: Record<DataState, string> = { AVAILABLE: 'Có nguồn dữ liệu', EMPTY: 'Không có bản ghi', UNAVAILABLE: 'Chưa có nguồn khả dụng', FORBIDDEN: 'Không có quyền truy cập', DEGRADED: 'Nguồn chưa đáp ứng' };
  return <section className={'iw-state iw-state-' + state.toLowerCase()} data-state={state} role={state === 'DEGRADED' || state === 'FORBIDDEN' ? 'alert' : undefined}><span>{names[state]}</span><h2>{title}</h2><p>{children}</p></section>;
}
type Props = { portal: Portal; name: string; environment?: 'LOCAL' | 'TEST'; permissions?: AdminContext['permissions']; domainCapabilities?: readonly string[]; identityManagement?: boolean; authenticated?: boolean; path: string; busy?: boolean; logout?: () => void; logoutLabel?: string; contextLabel?: 'SUPPORT' | 'PRICING' | 'FINANCE'; children: ReactNode };
export default function InternalShell({ portal, name, environment, permissions = [], domainCapabilities = [], identityManagement = false, authenticated = false, path, busy, logout, logoutLabel = 'Đăng xuất', contextLabel = 'SUPPORT', children }: Props) {
  const [mobileOpen, setMobileOpen] = useState(false);
  const active = resolveAdminModule(path);
  const location = useLocation(), overview = overviewSelection(path, location.search);
  return <div className={'iw-app iw-' + portal}>
    <a className="iw-skip" href="#internal-content">Đến nội dung chính</a>
    <aside className={'iw-sidebar ' + (mobileOpen ? 'open' : '')} aria-label="Điều hướng nội bộ">
      <Link to={portal === 'admin' ? '/admin' : '/' + portal} className="iw-logo" onClick={() => setMobileOpen(false)}><img src="/media/argopost-logo-primary.png" alt="ArgoPost" /><span>INTERNAL WEB APPLICATION</span></Link>
      <p className="iw-nav-caption">{portalNames[portal]}</p>
      <nav aria-label="Menu phân hệ">
        {portal === 'admin' ? adminGroups.map(group => <details key={group.title} className="iw-nav-group" open={group.modules.includes(active?.id ?? '') || undefined}>
          <summary>{group.title}</summary><div>{group.modules.includes('ADM-01') ? overviewEntries.map(item => canOpenOverview(item.id, permissions, domainCapabilities) ? <Link key={item.id} to={item.path} aria-current={overview === item.id ? 'page' : undefined} onClick={() => setMobileOpen(false)}>{item.title}</Link> : <button key={item.id} disabled title="Cần quyền Backend tương ứng trong context hiện tại.">{item.title}<small>Chưa được cấp quyền</small></button>) : group.modules.map(id => {
            const item = adminModules.find(m => m.id === id)!;
            const iamRead = identityManagement && ['ADM-14', 'ADM-16'].includes(id);
            return canOpenModule(id, permissions, domainCapabilities) || iamRead || identityManagement && ['ADM-12', 'ADM-15', 'ADM-17', 'ADM-23'].includes(id) ? <Link key={id} to={iamRead ? id === 'ADM-14' ? '/admin/platform/iam-invitations' : '/admin/audit/iam' : item.path} aria-current={active?.id === id ? 'page' : undefined} onClick={() => setMobileOpen(false)}>{iamRead ? id === 'ADM-14' ? 'Lời mời IAM' : 'Thao tác IAM của tôi' : item.title}{identityManagement && ['ADM-15', 'ADM-23'].includes(id) && <small>Chưa có đầy đủ nguồn nghiệp vụ</small>}</Link> : <button key={id} disabled title={item.dependency}>{item.title}<small>{item.extension ? 'PROPOSED' : 'Chưa mở capability'}</small></button>;
          })}</div>
        </details>) : portal === 'finance' ? <><Link to="/finance" aria-current={path === "/finance" ? "page" : undefined}>CSKH & Hồ sơ hỗ trợ</Link><Link to="/finance/pricing" aria-current={path.startsWith("/finance/pricing") ? "page" : undefined}>Pricing · Bảng giá</Link><Link to="/finance/charges" aria-current={path.startsWith("/finance/charges") ? "page" : undefined}>Nghĩa vụ cước</Link>
          {journalTarget && <a href="/finance/cashier" aria-current={path === '/finance/cashier' ? 'page' : undefined}>Sổ nộp COD</a>}
          {reconciliationTarget && <a href="/finance/reconciliation" aria-current={path === '/finance/reconciliation' ? 'page' : undefined}>Đối soát COD</a>}
          <p className="iw-nav-note">{journalTarget && !reconciliationTarget ? 'Thao tác thu ngân phụ thuộc vào quyền tại trạm và ca được giao.' : reconciliationTarget ? 'Mỗi nghiệp vụ yêu cầu quyền truy cập riêng.' : 'Thu tiền, ledger, COD và payout chưa được mở trong admission này.'}</p></> : <><Link to="/ops/station" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/station' ? 'page' : undefined}>Station Intake</Link>{portal === 'ops' && environment === 'TEST' && import.meta.env.VITE_STATION_COUNTER === 'true' && <Link to="/ops/counter" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/counter' ? 'page' : undefined}>Gửi hàng tại quầy</Link>}{assignmentEnabled && environment === 'TEST' && <Link to="/ops/cashier-shifts" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/cashier-shifts' ? 'page' : undefined}>Phân ca thu ngân</Link>}<Link to="/ops/inventory" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/inventory' ? 'page' : undefined}>Tồn kho tại điểm</Link><Link to="/ops/sorting" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/sorting' ? 'page' : undefined}>Phân loại kiện</Link><Link to="/ops/manifests" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/manifests' ? 'page' : undefined}>Manifest Station</Link><Link to="/ops/transfers" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/transfers' ? 'page' : undefined}>Chuyến trung chuyển</Link><Link to="/ops/handovers" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/handovers' ? 'page' : undefined}>Bàn giao điểm đi</Link><Link to="/ops/linehaul-incidents" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/linehaul-incidents' ? 'page' : undefined}>Báo cáo chuyến</Link>{import.meta.env.VITE_PICKUP_DISPATCH === '1' && <Link to="/ops/pickup-requests" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/pickup-requests' ? 'page' : undefined}>Điều phối lấy hàng</Link>}{import.meta.env.VITE_PICKUP_RECEIVING_ENABLED === 'true' && <Link to="/ops/pickup-receiving" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/pickup-receiving' ? 'page' : undefined}>Nhận hàng lấy tận nơi</Link>}<Link to="/ops/receiving" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/receiving' ? 'page' : undefined}>Tiếp nhận điểm đích</Link>{showStationHandbacks(environment) && <Link to="/ops/handbacks" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/handbacks' ? 'page' : undefined}>Nhận lại kiện</Link>}{stationReturnsEnabled && environment === 'TEST' && <Link to="/ops/returns" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/returns' ? 'page' : undefined}>Bàn giao hàng hoàn</Link>}<Link to="/ops/delivery-eligibility" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/delivery-eligibility' ? 'page' : undefined}>Điều kiện phát</Link><Link to="/ops/delivery-assignments" onClick={() => setMobileOpen(false)} aria-current={path === '/ops/delivery-assignments' ? 'page' : undefined}>Phân công giao hàng</Link></>}
      </nav>
    </aside>
    {mobileOpen && <button className="iw-overlay" aria-label="Đóng menu nội bộ" onClick={() => setMobileOpen(false)} />}
    <div className="iw-content">
      <header className="iw-header"><button className="iw-menu-toggle" aria-label="Mở menu nội bộ" aria-expanded={mobileOpen} onClick={() => setMobileOpen(!mobileOpen)}>☰</button>
        <details className="iw-portals"><summary>{portalNames[portal]}</summary><div aria-label="Phân hệ nội bộ">{(['ops', 'finance', 'admin'] as const).map(target => <button key={target} disabled={!canSwitchPortal(portal, target)} aria-current={target === portal ? 'true' : undefined} title={target === portal ? 'Context hiện tại' : 'Cần admission và quyền Backend riêng; không kế thừa quyền từ phân hệ hiện tại.'}>{portalNames[target]}<small>{target === portal ? 'Context hiện tại' : 'Chưa có quyền chuyển context'}</small></button>)}</div></details>
        <div className="iw-identity"><span className="iw-environment">{environment ?? 'Chưa xác minh môi trường'}</span><span className="iw-session">{environment || authenticated ? 'Phiên đã xác thực' : 'Chưa xác thực'}</span><strong>{name}</strong>{logout && <button className="ap-secondary" onClick={logout} disabled={busy}>{busy ? 'Đang đăng xuất…' : logoutLabel}</button>}</div>
      </header>
      <main id="internal-content" className="iw-main" tabIndex={-1}><nav className="iw-breadcrumbs" aria-label="Đường dẫn"><span>Nội bộ</span><span>/</span><Link to={portal === 'admin' ? '/admin' : '/' + portal}>{portalNames[portal]}</Link>{active && <><span>/</span><span aria-current="page">{active.title}</span></>}</nav>{children}</main>
      <footer className="iw-footer"><span>{portal === 'admin' ? 'Governance & Control Plane · Thẩm quyền theo từng nghiệp vụ' : portal === 'finance' ? 'Business & Finance Execution Plane · ' + contextLabel + ' context' : 'Operational Execution Plane · OPS context · Quyền theo địa điểm'}</span><span>Giờ Việt Nam · UTC+07:00</span></footer>
    </div>
  </div>;
}

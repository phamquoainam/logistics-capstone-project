import ArgoBrand from '../Brand';
import { reconciliationEnabled } from '../customer/reconciliation-target';
import { useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Link, useLocation } from 'react-router-dom';
import type { AdminContext } from '../admin/data';
import { adminGroups, adminModules, canOpenModule, canOpenOverview, canSwitchPortal, overviewEntries, overviewSelection, portalNames, resolveAdminModule } from './navigation';
import type { DataState, Portal } from './navigation';
import { journalTarget } from '../customer/cashier-target';
import './internal.css';
import './console.css';

export function SourceState({ state, title, children }: { state: DataState; title: string; children: ReactNode }) {
  const names: Record<DataState, string> = { AVAILABLE: 'Có nguồn dữ liệu', EMPTY: 'Không có bản ghi', UNAVAILABLE: 'Chưa có nguồn khả dụng', FORBIDDEN: 'Không có quyền truy cập', DEGRADED: 'Nguồn chưa đáp ứng' };
  return <section className={'iw-state iw-state-' + state.toLowerCase()} data-state={state} role={state === 'DEGRADED' || state === 'FORBIDDEN' ? 'alert' : undefined}><span>{names[state]}</span><h2>{title}</h2><p>{children}</p></section>;
}
type Props = {
  portal: Portal;
  name: string;
  environment?: 'LOCAL' | 'TEST';
  permissions?: AdminContext['permissions'];
  domainCapabilities?: readonly string[];
  canApprove?: boolean;
  identityManagement?: boolean;
  opsPaths?: readonly string[];
  authenticated?: boolean;
  path: string;
  busy?: boolean;
  logout?: () => void;
  logoutLabel?: string;
  contextLabel?: 'SUPPORT' | 'PRICING' | 'FINANCE';
  children: ReactNode;
};

const paths = {
  menu: 'M3 6h18M3 12h18M3 18h18',
  close: 'm6 6 12 12M6 18 18 6',
  expand: 'm7 10 5 5 5-5',
  inbox: 'M3 5h18v14H3zM3 5l9 8 9-8',
  search: 'M17 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0Zm-2 5 6 6',
  clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM12 7v5l3 2',
  lock: 'M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4M12 15v2',
  dashboard: 'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
  shop: 'M4 10v10h16V10M2 10l3-6h14l3 6H2ZM9 20v-6h6v6',
  route: 'M6 8a2.5 2.5 0 1 1 0-5 2.5 2.5 0 0 1 0 5ZM8.5 5.5h8a3.25 3.25 0 0 1 0 6.5h-9a3.25 3.25 0 0 0 0 6.5h8M18 21a2.5 2.5 0 1 1 0-5 2.5 2.5 0 0 1 0 5Z',
  truck: 'M3 17V5h12v12H8m7-8h4l3 5v3h-2M6 21a2 2 0 1 1 0-4 2 2 0 0 1 0 4ZM18 21a2 2 0 1 1 0-4 2 2 0 0 1 0 4Z',
  wallet: 'M20 8V4L4 6v14h16V8H4m16 4h-5v4h5',
  people: 'M15 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM3 20a8 6 0 0 1 16 0M18 5a4 4 0 0 1 0 6m1 4q3 2 3 5',
  platform: 'M3 4h18v6H3zM3 14h18v6H3zM7 7h1m-1 10h1',
  audit: 'M5 3h14v18H5zM9 8h6M9 12h6M9 16h3',
  account: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM15 10a3 3 0 1 1-6 0 3 3 0 0 1 6 0ZM6 18q6-7 12 0',
  parcel: 'm3 7 9-5 9 5v10l-9 5-9-5ZM3 7l9 5 9-5m-9 5v10M7.5 4.5l9 5',
  receive: 'M3 12v8h18v-8M12 3v12m-5-5 5 5 5-5',
  send: 'M3 12v8h18v-8M12 15V3M7 8l5-5 5 5',
  sort: 'M4 5h16M4 12h10M4 19h6m9-9v10m-3-3 3 3 3-3',
  return: 'M9 4 3 10l6 6m-6-6h12a5 5 0 0 1 0 10h-3',
  alert: 'M12 3 2 20h20zM12 9v4m0 3v.5',
  check: 'M4 12l5 5L20 6',
  logout: 'M10 4H4v16h6m-1-8h12m-5-5 5 5-5 5',
};
type Icon = keyof typeof paths;
function Glyph({ name }: { name: Icon }) {
  return <svg aria-hidden="true" className="iw-glyph" width="18" height="18" viewBox="0 0 24 24"
    fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
    <path d={paths[name]} />
  </svg>;
}

const adminIcons: readonly Icon[] = ['dashboard', 'shop', 'route', 'truck', 'wallet', 'people', 'platform', 'audit', 'account'];

type OpsEntry = [path: string, title: string, icon: Icon];
// OperationsApp applies the same feature and site checks to routes and to this allowlist.
function opsMenu(allowed: readonly string[]) {
  const groups: { title: string; entries: OpsEntry[] }[] = [
    { title: 'Điều hành', entries: [
      ['/ops/dashboard', 'Tổng quan vận hành', 'dashboard'],
      ['/ops/shipments', 'Vận đơn tại điểm', 'parcel'],
      ['/ops/pickup-requests', 'Điều phối lấy hàng', 'truck'],
    ] },
    { title: 'Tiếp nhận', entries: [
      ['/ops/station', 'Station Intake', 'receive'],
      ['/ops/counter', 'Gửi hàng tại quầy', 'shop'],
      ['/ops/pickup-receiving', 'Nhận hàng lấy tận nơi', 'parcel'],
    ] },
    { title: 'Kho và trung chuyển', entries: [
      ['/ops/inventory', 'Tồn kho tại điểm', 'parcel'],
      ['/ops/sorting', 'Phân loại kiện', 'sort'],
      ['/ops/manifests', 'Manifest Station', 'audit'],
      ['/ops/transfers', 'Chuyến trung chuyển', 'truck'],
      ['/ops/handovers', 'Bàn giao điểm đi', 'send'],
      ['/ops/linehaul-incidents', 'Báo cáo chuyến', 'alert'],
      ['/ops/receiving', 'Tiếp nhận điểm đích', 'receive'],
    ] },
    { title: 'Giao nhận và hoàn hàng', entries: [
      ['/ops/delivery-eligibility', 'Điều kiện phát', 'check'],
      ['/ops/delivery-assignments', 'Phân công giao hàng', 'route'],
      ['/ops/handbacks', 'Nhận lại kiện', 'return'],
      ['/ops/returns', 'Bàn giao hàng hoàn', 'parcel'],
    ] },
    { title: 'Nhân sự', entries: [
      ['/ops/cashier-shifts', 'Phân ca thu ngân', 'wallet'],
    ] },
  ];
  return groups.map(group => ({ ...group, entries: group.entries.filter(([path]) => allowed.includes(path)) }))
    .filter(group => group.entries.length > 0);
}

function businessMenu(context: Props['contextLabel'], search: string) {
  const params = new URLSearchParams(search);
  const support = context === 'SUPPORT';
  const groups: { title: string; entries: OpsEntry[] }[] = [];
  if (support) {
    const personal = params.get('scope') === 'personal';
    const org = params.get('organization');
    const scope = personal ? '&scope=personal' : org && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(org) ? '&organization=' + org : '';
    const desk = (view: string) => '/staff/cases?view=' + view + scope;
    groups.push({ title: 'Chăm sóc khách hàng', entries: [
      [desk('overview'), 'Tổng quan', 'dashboard'],
      [desk('inbox'), 'Hộp thư', 'inbox'],
      [desk('mine'), 'Của tôi', 'account'],
      [desk('shipment'), 'Tra cứu vận đơn', 'search'],
    ] });
    const follow: OpsEntry[] = [];
    if (!personal) follow.push([desk('claims'), 'Khiếu nại', 'alert']);
    follow.push([desk('sla'), 'Hạn xử lý', 'clock'], [desk('resolved'), 'Đã giải quyết', 'check']);
    groups.push({ title: 'Theo dõi', entries: follow });
  } else {
    const fees: OpsEntry[] = [
      ['/finance/charges', 'Nghĩa vụ cước', 'wallet'],
    ];
    const settlement: OpsEntry[] = [];
    if (journalTarget) fees.push(['/finance/cashier', 'Sổ nộp COD', 'receive']);
    if (reconciliationEnabled) {
      const route = '/finance/reconciliation';
      if (import.meta.env.VITE_RECONCILIATION_PREVIEW === 'TEST')
        fees.unshift([route + '?view=overview', 'Tổng quan', 'dashboard']);
      fees.push([route, 'Đối soát COD', 'audit'], [route + '?view=exceptions', 'Khoản tạm giữ', 'lock']);
      if (import.meta.env.VITE_FINANCE_REVIEW_EVIDENCE === 'TEST' || import.meta.env.VITE_FINANCE_CONTROL_REVISIONS === 'TEST')
        fees.push([route + '?view=review', 'Chênh lệch', 'alert']);
      if (import.meta.env.VITE_SETTLEMENT_PREVIEW === 'TEST')
        settlement.push([route + '?view=settlementPreview', 'Dự tính quyết toán', 'sort']);
      if (import.meta.env.VITE_SETTLEMENT_HISTORY === 'TEST')
        settlement.push([route + '?view=settlement', 'Quyết toán và chi', 'send']);
      if (import.meta.env.VITE_FREIGHT_DEDUCTION_APPROVAL === 'TEST')
        settlement.push([route + '?view=freight', 'Điều chỉnh cước', 'return']);
    }
    groups.push({ title: 'Tài chính', entries: fees });
    if (settlement.length) groups.push({ title: 'Thanh toán', entries: settlement });
  }
  const other: OpsEntry[] = [['/finance/pricing', 'Pricing · Bảng giá', 'shop']];
  if (support) other.push(['/finance/charges', 'Nghĩa vụ cước', 'wallet']);
  else other.push(['/finance', 'CSKH & Hồ sơ hỗ trợ', 'people']);
  groups.push({ title: 'Nghiệp vụ khác', entries: other });
  return groups;
}

function ContextLinks({ current, name }: { current: 'Admin' | 'Identity' | 'Pricing'; name: string }) {
  const contexts = [
    ['Admin', '/admin/login?context=admin', 'Quản trị theo quyền được cấp'],
    ['Identity', '/admin/login?context=identity', 'Tài khoản và phân quyền nhân viên'],
    ['Pricing', '/finance/pricing', 'Bảng giá theo dịch vụ và tuyến'],
  ] as const;
  return <nav className="iw-contexts" aria-label="Chọn ngữ cảnh">
    {contexts.map(([label, href, scope]) => {
      if (current === label) return <p key={label} aria-current="true">
        <strong>{label} · {name}</strong><small>{scope}</small></p>;
      // Keep independent Pricing credentials and unsaved work in their original tab.
      return label === 'Pricing' || current === 'Pricing'
        ? <a key={label} href={href} target="_blank" rel="noopener noreferrer">{label}<small>{scope} · Mở thẻ mới</small></a>
        : <Link key={label} to={href}>{label}<small>{scope} · Đăng nhập lại</small></Link>;
    })}
  </nav>;
}

export default function InternalShell({
  portal, name, environment, permissions = [], domainCapabilities = [], canApprove = false, identityManagement = false,
  authenticated = false, opsPaths = [], path, busy, logout, logoutLabel = 'Đăng xuất', contextLabel = 'SUPPORT', children,
}: Props) {
  const [mobileOpen, setMobileOpen] = useState(false);
  const toggle = useRef<HTMLButtonElement>(null);
  const close = useRef<HTMLButtonElement>(null);
  const business = portal === 'finance';
  const context = portal === 'admin' ? (identityManagement ? 'Identity' : 'Admin')
    : portal === 'finance' && contextLabel === 'PRICING' ? 'Pricing' : undefined;
  const drawer = mobileOpen;
  const active = resolveAdminModule(path);
  const location = useLocation();
  const overview = overviewSelection(path, location.search);
  const approvals = overview === 'approvals' && canOpenOverview(overview, permissions, canApprove);
  const ops = portal === 'ops' ? opsMenu(opsPaths) : [];
  const menus = business ? businessMenu(contextLabel, location.search) : ops;
  const view = new URLSearchParams(location.search).get('view');
  const support = business && contextLabel === 'SUPPORT';
  const entries = menus.flatMap(group => group.entries);
  const selected = entries.find(([href]) => support
    ? href.split('&')[0] === '/staff/cases?view=' + (view || 'inbox')
    : href === path + (view ? '?view=' + view : '')) ?? entries.find(([href]) => href === path);
  const home = business ? support ? '/staff/cases' : context === 'Pricing' ? '/finance/pricing' : '/finance/charges' : portal === 'ops' && opsPaths.includes('/ops/dashboard') ? '/ops/dashboard' : '/' + portal;
  const pageTitle = portal !== 'admin' ? selected?.[1]
    : approvals ? 'My Approvals' : active?.title;

  useEffect(() => {
    if (!drawer) return;
    close.current?.focus();
    const wide = window.matchMedia('(min-width: 961px)');
    const reset = () => { if (wide.matches) setMobileOpen(false); };
    wide.addEventListener('change', reset);
    return () => wide.removeEventListener('change', reset);
  }, [drawer]);

  function dismiss() {
    setMobileOpen(false);
    requestAnimationFrame(() => toggle.current?.focus());
  }
  function navigate() {
    setMobileOpen(false);
    if (drawer) requestAnimationFrame(() => document.getElementById('internal-content')?.focus());
  }
  function adminLink(id: string) {
    const item = adminModules.find(m => m.id === id)!;
    const iamRead = identityManagement && ['ADM-14', 'ADM-16'].includes(id);
    const iam = iamRead || identityManagement && ['ADM-12', 'ADM-15', 'ADM-17', 'ADM-23'].includes(id);
    if (!iam && !canOpenModule(id, permissions, domainCapabilities)) {
      return <button key={id} disabled title={item.dependency}>{item.title}<Glyph name="lock" />
        <small>{item.extension ? 'Chưa triển khai' : item.permission ? 'Chưa được cấp quyền' : 'Chưa mở trong phiên này'}</small>
      </button>;
    }
    const href = iamRead ? id === 'ADM-14' ? '/admin/platform/iam-invitations' : '/admin/audit/iam' : item.path;
    const label = iamRead ? id === 'ADM-14' ? 'Lời mời IAM' : 'Thao tác IAM của tôi' : item.title;
    return <Link key={id} to={href} aria-current={!approvals && active?.id === id ? 'page' : undefined} onClick={navigate}>
      {label}{identityManagement && ['ADM-15', 'ADM-23'].includes(id) && <small>Chưa có đầy đủ nguồn nghiệp vụ</small>}
    </Link>;
  }

  const shortName = name.trim().split(/\s+/).slice(-2).map(word => word[0]).join('').toLocaleUpperCase('vi');
  const signOut = logout && <button className="iw-signout" onClick={logout} disabled={busy}
    title={logoutLabel} aria-label={busy ? 'Đang đăng xuất…' : logoutLabel}>
    <Glyph name="logout" />
  </button>;
  return <div className={'iw-app iw-' + portal} onKeyDown={drawer ? e => {
    if (e.key === 'Escape') dismiss();
    if (e.key !== 'Tab') return;
    const focusable = Array.from(e.currentTarget.querySelectorAll<HTMLElement>(
      '.iw-sidebar :is(a[href], button:enabled, summary)'
    )).filter(element => element.getClientRects().length && !element.closest('details:not([open]) > div'));
    const first = focusable[0], last = focusable.at(-1);
    if (e.shiftKey && e.target === first) { e.preventDefault(); last?.focus(); }
    if (!e.shiftKey && e.target === last) { e.preventDefault(); first?.focus(); }
  } : undefined}>
    <a className="iw-skip" inert={drawer} href="#internal-content">Đến nội dung chính</a>
    <aside id="internal-navigation" className={'iw-sidebar ' + (mobileOpen ? 'open' : '')} aria-label="Điều hướng nội bộ"
      role={drawer ? 'dialog' : undefined} aria-modal={drawer || undefined}>
      {drawer && <button ref={close} className="iw-close" aria-label="Đóng thanh điều hướng" onClick={dismiss}><Glyph name="close" /></button>}
      <Link to={home} className="iw-logo" onClick={navigate} aria-label="ArgoPost · INTERNAL WEB APPLICATION">
        <ArgoBrand />
      </Link>
      <nav aria-label="Menu phân hệ">
        {portal === 'admin' ? adminGroups.map((group, index) => {
          const top = group.modules.includes('ADM-01');
          const current = approvals ? top : group.modules.includes(active?.id ?? '') && !(top && active?.id === 'ADM-17');
          return <details key={group.title} className="iw-nav-group" open={current || undefined}>
            <summary><Glyph name={adminIcons[index]} />{group.title}<Glyph name="expand" /></summary>
            <div>{top ? overviewEntries.map(item => canOpenOverview(item.id, permissions, canApprove)
              ? <Link key={item.id} to={item.path} aria-current={overview === item.id ? 'page' : undefined} onClick={navigate}>{item.title}</Link>
              : <button key={item.id} disabled>{item.title}<Glyph name="lock" /><small>Chưa được cấp quyền</small></button>
            ) : group.modules.map(adminLink)}</div>
          </details>;
        }) : menus.map(group => <div key={group.title} className="iw-ops-group">
          <p>{group.title}</p>
          {group.entries.map(([href, label, icon]) => {
            const content = <><Glyph name={icon} />{label}</>;
            const current = selected?.[0] === href ? 'page' : undefined;
            // Cashier and reconciliation own independent credentials and pending commands.
            return business && ((href.startsWith('/finance/reconciliation') && path !== '/finance/reconciliation') || href === '/finance/cashier')
              ? <a key={href} href={href} aria-current={current}>{content}</a>
              : <Link key={href} to={href} onClick={navigate} aria-current={current}>{content}</Link>;
          })}
        </div>)}
      </nav>
      <div className="iw-operator">
        <span aria-hidden="true">{shortName}</span>
        <div><strong>{name}</strong>
          <small>{environment ?? 'Chưa xác minh môi trường'} · <span>{authenticated ? 'Phiên đã xác thực' : 'Chưa xác thực'}</span></small>
        </div>
      </div>
    </aside>
    {mobileOpen && <button className="iw-overlay" tabIndex={-1} aria-label="Đóng menu nội bộ" onClick={dismiss} />}
    <div className="iw-content" inert={drawer}>
      <header className="iw-header">
        <button ref={toggle} className="iw-menu-toggle" aria-label="Mở menu nội bộ" aria-controls="internal-navigation"
          aria-expanded={mobileOpen} onClick={() => setMobileOpen(!mobileOpen)}><Glyph name="menu" /></button>
        <details className="iw-portals" onBlur={e => {
          if (!e.currentTarget.contains(e.relatedTarget)) e.currentTarget.open = false;
        }} onKeyDown={e => {
          if (e.key === 'Escape') { e.currentTarget.open = false; e.currentTarget.querySelector('summary')?.focus(); }
        }}>
          <summary>{context && context !== 'Admin' ? context : business ? support ? 'Support' : 'Finance' : portalNames[portal]}<Glyph name="expand" /></summary>
          <div aria-label="Phân hệ nội bộ">
            {context && <ContextLinks current={context} name={authenticated ? name : 'Chưa đăng nhập'} />}
            {(['ops', 'finance', 'admin'] as const).map(target =>
            context && (target === portal || target === 'admin') ? null :
            target === portal
              ? <p key={target} aria-current="true">{portalNames[target]}<small>Đang sử dụng</small></p>
              : <button key={target} disabled={!canSwitchPortal(portal, target)}
                  title="Cần đăng nhập và có quyền riêng tại phân hệ này">
                  {portalNames[target]}<small>Cần đăng nhập riêng</small>
                </button>
          )}</div>
        </details>
        {pageTitle && <nav className="iw-path" aria-label="Đường dẫn">
          <span aria-hidden="true">/</span>
          <span aria-current="page" title={pageTitle}>{!business && path === home ? 'Tổng quan' : pageTitle}</span>
        </nav>}
        <div id="iw-page-tools" />
        {signOut}
      </header>
      <main id="internal-content" className="iw-main" tabIndex={-1}>
        {children}
      </main>
      <footer className="iw-footer">
        <span>{portal === 'admin' ? 'Quản trị theo quyền được cấp' : portal === 'finance' ? 'Business & Finance Execution Plane · ' + contextLabel + ' context' : 'OPS context · Quyền theo địa điểm'}</span>
        <span>Giờ Việt Nam · UTC+07:00</span>
      </footer>
    </div>
  </div>;
}

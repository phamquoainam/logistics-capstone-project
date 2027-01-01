import Brand from '../Brand';
import { ShipmentNoticeEntry } from './ShipmentNotices';
import type { BusinessContext } from './business-data';
import { showStatements, unifiedCod } from './merchant-statement-target';
import { useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Link, NavLink, useLocation, useNavigate } from 'react-router-dom';
import { customerClient } from './client';
import type { Subject } from './client';
import { PublicBrand } from './PublicWebsite';
import './workspace.css';
import { PersonalAnalyticsDashboard } from './PersonalAnalytics';

function Icon({ name }: { name: string }) {
  const paths: Record<string, string> = {
    home: 'm3 10 9-7 9 7v10H3Zm6 10v-7h6v7',
    plus: 'M12 5v14M5 12h14', box: 'm3 7 9-5 9 5v10l-9 5-9-5Zm0 0 9 5 9-5M12 12v10',
    address: 'M5 3h14v18H5ZM3 7h4M3 12h4M3 17h4M10 8h5M10 12h5',
    search: 'M21 21l-5-5M18 10a8 8 0 1 0-16 0 8 8 0 0 0 16 0',
    label: 'M6 8V3h12v5M6 17H3V8h18v9h-3M6 13h12v8H6Z',
    receipt: 'M5 3h14v19l-3-2-4 2-4-2-3 2ZM9 8h6M9 12h6',
    help: 'M9 9a3 3 0 0 1 6 0c0 2-3 2-3 5m0 3h.01M22 12a10 10 0 1 0-20 0 10 10 0 0 0 20 0',
    user: 'M5 21v-2a7 7 0 0 1 14 0v2M16 7a4 4 0 1 0-8 0 4 4 0 0 0 8 0',
    business: 'M3 21V7h7v14M10 3h10v18M1 21h22M6 11h1m-1 4h1M14 7h2m-2 4h2m-2 4h2',
    check: 'm5 12 4 4L19 6', arrow: 'M5 12h14m-5-5 5 5-5 5',
    chevron: 'm6 9 6 6 6-6', menu: 'M4 6h16M4 12h16M4 18h16',
    exit: 'M10 4H4v16h6M13 7l5 5-5 5M8 12h10', shield: 'M12 2 3 6v6c0 5 9 10 9 10s9-5 9-10V6ZM8 12l3 3 5-6',
  };
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={paths[name] ?? paths.box} /></svg>;
}

export const workspaceModules = [
  { path: 'create', icon: 'plus', title: 'Tạo vận đơn', description: 'Một hành trình gửi hàng rõ ràng, từ thông tin đến xác nhận.', reason: 'Chưa mở tạo vận đơn. Danh mục dịch vụ, vùng phục vụ, bảng giá và phương thức thu cước chưa được thiết lập. Không có vận đơn hoặc yêu cầu lấy hàng nào được tạo tại đây.' },
  { path: 'shipments', icon: 'box', title: 'Quản lý vận đơn', description: 'Danh sách và hành trình các vận đơn thuộc tài khoản của bạn.', reason: 'Chưa có nguồn dữ liệu vận đơn Personal. Danh sách, bộ lọc, kiện hàng và tracking sẽ được kết nối cùng nghiệp vụ gửi hàng; vận đơn demo Merchant không được sử dụng trong không gian này.' },
  { path: 'addresses', icon: 'address', title: 'Sổ địa chỉ', description: 'Thông tin người gửi và người nhận của riêng bạn.', reason: 'Sổ địa chỉ cá nhân chưa được triển khai. Địa chỉ trong hồ sơ Merchant chỉ phục vụ hồ sơ đăng ký, không tự trở thành điểm lấy hàng hoặc địa chỉ đã được xác nhận.' },
  { path: 'lookup', icon: 'search', title: 'Tra cứu & Báo giá', description: 'Tra cứu hành trình, dịch vụ và cước phù hợp.', reason: 'Tra cứu vận đơn của bạn, ước tính theo bảng giá và kiểm tra tuyến được hỗ trợ.' },
  { path: 'labels', icon: 'label', title: 'In nhãn & Tiện ích', description: 'Chứng từ gửi hàng gắn với vận đơn của bạn.', reason: 'Tải PDF theo vận đơn, ZIP nhãn đã chọn và chuẩn bị kiện hàng.' },
  { path: 'billing', icon: 'receipt', title: 'Cước & Thanh toán', description: 'Cước xác nhận và nghĩa vụ cước theo vận đơn.', reason: 'Chứng từ hợp lệ được truy cập từ từng vận đơn.' },
  { path: 'support', icon: 'help', title: 'Hỗ trợ & Khiếu nại', description: 'Hướng dẫn tài khoản và yêu cầu hỗ trợ liên quan đến vận đơn.', reason: 'Tạo và theo dõi ticket vận đơn chưa được triển khai. Bạn vẫn có thể xem hướng dẫn sử dụng tài khoản trong trung tâm trợ giúp.' },
] as const;

function ManagementNavigation() {
  const location = useLocation(), trigger = useRef<HTMLButtonElement>(null);
  const active = ['/personal/shipments', '/personal/drafts', '/personal/billing', '/personal/reports', '/personal/action-required', '/personal/addresses'].some(path => location.pathname.startsWith(path));
  const [disclosure, setDisclosure] = useState({ path: location.pathname, open: active });
  const open = disclosure.path === location.pathname ? disclosure.open : active;
  const setOpen = (value: boolean) => setDisclosure({ path: location.pathname, open: value });
  return <div className={'pw-management-links ' + (active ? 'is-active' : '')} onKeyDown={event => { if (event.key === 'Escape' && open) { event.stopPropagation(); setOpen(false); trigger.current?.focus(); } }}>
    <button className="pw-management-toggle" ref={trigger} type="button" aria-expanded={open} aria-controls="personal-management-links" onClick={() => setOpen(!open)}><Icon name="box" /><span>Quản lý</span><Icon name="chevron" /></button>
    <div className="pw-management-items" id="personal-management-links" hidden={!open}>
    <NavLink to="/personal/shipments" className={({ isActive }) => isActive || location.pathname.startsWith('/personal/drafts/') ? 'active' : undefined}>Quản lý vận đơn</NavLink>
    <NavLink to="/personal/action-required">Đơn hàng cần xử lý</NavLink>
    <NavLink to="/personal/reports">Báo cáo gửi hàng</NavLink>
    <NavLink to="/personal/billing">Cước & Thanh toán</NavLink>
    <NavLink to="/personal/addresses">Sổ địa chỉ</NavLink>
    </div>
  </div>;
}

function BusinessManagementNavigation({ business }: { business: BusinessContext }) {
  const location = useLocation(), trigger = useRef<HTMLButtonElement>(null), base = '/merchant/' + business.organizationId;
  const actionCenter = location.pathname === base + '/shipments' && new URLSearchParams(location.search).get('category') === 'ACTION';
  const managementList = /\/(shipments|preparations)(?:\/|$)/.test(location.pathname) && !actionCenter;
  const active = location.pathname.startsWith(base + '/shipments') || location.pathname.startsWith(base + '/preparations') || location.pathname.startsWith(base + '/reports') || location.pathname.startsWith(base + '/finance') || location.pathname.startsWith(base + '/contacts');
  const [disclosure, setDisclosure] = useState({ path: location.pathname, open: active });
  const [scopedAdmission, setScopedAdmission] = useState<string>();
  const authority = business.organizationId + ':' + business.authorityVersion, organizationRead = business.permissions.includes('shipment.draft.read');
  useEffect(() => { if (organizationRead) return; let current = true; void customerClient.readOrganizationManagement(business, new URLSearchParams()).then(() => { if (current) setScopedAdmission(authority); }).catch(() => { if (current) setScopedAdmission(undefined); }); return () => { current = false; }; }, [business, authority, organizationRead]);
  const [readable, setReadable] = useState<{ authority: string; reports: boolean; finance: boolean }>();
  const reportsHint = business.permissions.includes('shipment.reports.read'), financeHint = business.permissions.includes('shipment.finance.read');
  useEffect(() => { let current = true; void Promise.allSettled([reportsHint ? Promise.resolve() : customerClient.readBusinessOperations(business, new URLSearchParams()), financeHint ? Promise.resolve() : customerClient.readBusinessFinance(business, new URLSearchParams())]).then(values => { if (current) setReadable({ authority, reports: values[0].status === 'fulfilled', finance: values[1].status === 'fulfilled' }); }); return () => { current = false; }; }, [business, authority, reportsHint, financeHint]);
  const [directoryAdmission, setDirectoryAdmission] = useState<string>();
  const directoryHint = business.permissions.includes('contacts.read');
  useEffect(() => { if (directoryHint) return; let live = true; void customerClient.listOrganizationContacts(business, { page: 0 }).then(() => { if (live) setDirectoryAdmission(authority); }).catch(() => { if (live) setDirectoryAdmission(undefined); }); return () => { live = false; }; }, [business, authority, directoryHint]);
  const directory = directoryHint || directoryAdmission === authority;
  const open = disclosure.path === location.pathname ? disclosure.open : active;
  const setOpen = (value: boolean) => setDisclosure({ path: location.pathname, open: value });
  if (!organizationRead && scopedAdmission !== authority && !directory) return null;
  return <div className={'pw-management-links ' + (active ? 'is-active' : '')} onKeyDown={event => { if (event.key === 'Escape' && open) { event.stopPropagation(); setOpen(false); trigger.current?.focus(); } }}>
    <button className="pw-management-toggle" ref={trigger} type="button" aria-expanded={open} aria-controls="business-management-links" onClick={() => setOpen(!open)}><Icon name="box" /><span>Quản lý</span><Icon name="chevron" /></button>
    <div className="pw-management-items" id="business-management-links" hidden={!open}><Link to={base + '/shipments'} className={managementList ? 'active' : undefined} aria-current={managementList ? 'page' : undefined}>Quản lý vận đơn</Link>{(reportsHint || readable?.authority === authority && readable.reports) && <NavLink to={base + '/reports'}>Báo cáo vận hành Merchant</NavLink>}{(financeHint || readable?.authority === authority && readable.finance) && <NavLink to={base + '/finance'}>Cước, COD & Đối soát</NavLink>}<Link to={base + '/shipments?category=ACTION'} className={actionCenter ? 'active' : undefined} aria-current={actionCenter ? 'page' : undefined}>Đơn cần xử lý</Link>{directory && <NavLink to={base + '/contacts'}>Sổ địa chỉ & Người nhận</NavLink>}</div>
  </div>;
}

function WorkspaceSwitcher({ business }: { business?: BusinessContext }) {
  const [open, setOpen] = useState(false), container = useRef<HTMLDivElement>(null), trigger = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (!open) return;
    const outside = (event: PointerEvent) => { if (!container.current?.contains(event.target as Node)) setOpen(false); };
    const escape = (event: KeyboardEvent) => { if (event.key === 'Escape') { setOpen(false); trigger.current?.focus(); } };
    const close = (event: Event) => {
      if (event.target instanceof Node && container.current?.contains(event.target)) return;
      setOpen(false);
    };
    document.addEventListener('pointerdown', outside); document.addEventListener('keydown', escape);
    window.addEventListener('resize', close); window.addEventListener('scroll', close, true);
    return () => { document.removeEventListener('pointerdown', outside); document.removeEventListener('keydown', escape); window.removeEventListener('resize', close); window.removeEventListener('scroll', close, true); };
  }, [open]);
  const [contexts, setContexts] = useState<BusinessContext[]>(), [contextError, setContextError] = useState(false), [retry, setRetry] = useState(0);
  useEffect(() => {
    if (!open) return; let current = true;
    void customerClient.businessContexts().then(value => { if (current) { setContexts(value); setContextError(false); } }).catch(() => { if (current) { setContexts(undefined); setContextError(true); } });
    return () => { current = false; };
  }, [open, retry]);
  return <div className="pw-switcher" ref={container} onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setOpen(false); }}>
    <button className="pw-workspace-trigger" aria-label={business?.displayName ?? "ArgoPost Personal"} ref={trigger} type="button" aria-expanded={open} aria-controls="workspace-choices" onClick={() => { if (!open) { setContexts(undefined); setContextError(false); } setOpen(value => !value); }}>{business ? <span>{business.displayName}</span> : <Brand />}<Icon name="chevron" /></button>
    {open && <div id="workspace-choices" className="pw-workspace-choices" role="group" aria-label="Chọn không gian làm việc" onPointerDown={event => { if ((event.target as Element).closest('button:disabled')) event.preventDefault(); }}>
      <Link className="pw-workspace-choice" to="/personal" aria-current={!business ? "page" : undefined} onClick={() => setOpen(false)}><span className="pw-choice-icon"><Icon name="user" /></span><span><strong>ArgoPost Personal</strong><small>Tài khoản cá nhân</small></span>{!business && <Icon name="check" />}</Link>
      {contexts?.length ? <div className="pw-workspace-context-list">{contexts.map(context => <Link key={context.organizationId} className="pw-workspace-choice" to={'/merchant/' + context.organizationId + '/overview'} aria-current={business?.organizationId === context.organizationId ? 'page' : undefined} onClick={() => setOpen(false)}><span className="pw-choice-icon"><Icon name="business" /></span><span><strong>{context.displayName}</strong><small>ArgoPost Business · {{ OWNER: 'Chủ doanh nghiệp', MANAGER: 'Quản lý', OPERATOR: 'Nhân viên' }[context.role]}</small></span>{business?.organizationId === context.organizationId && <Icon name="check" />}</Link>)}</div> : <button type="button" className="pw-workspace-choice pw-workspace-business" disabled><span className="pw-choice-icon"><Icon name="business" /></span><span><strong>ArgoPost Business</strong><small>Tài khoản doanh nghiệp</small></span><span className="pw-workspace-status">{contexts ? 'Chưa kích hoạt' : contextError ? 'Chưa xác định' : 'Đang kiểm tra'}</span></button>}
      {contextError ? <div className="pw-workspace-feedback" role="alert">Chưa tải được quyền Business. <button type="button" onClick={() => { setContextError(false); setRetry(v => v + 1); }}>Thử lại</button></div> : !contexts && <p className="pw-workspace-feedback" role="status">Đang kiểm tra quyền Business…</p>}

    </div>}
  </div>;
}

function AccountDisclosure({ subject, avatar, onNavigate }: { subject: Subject; avatar: string; onNavigate: () => void }) {
  const container = useRef<HTMLDetailsElement>(null);
  useEffect(() => {
    const outside = (event: PointerEvent) => { if (container.current && !container.current.contains(event.target as Node)) container.current.open = false; };
    document.addEventListener('pointerdown', outside);
    return () => document.removeEventListener('pointerdown', outside);
  }, []);
  return <div className="pw-user"><details ref={container} onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget as Node | null)) event.currentTarget.open = false; }} onKeyDown={event => { if (event.key === 'Escape') { event.currentTarget.open = false; event.currentTarget.querySelector('summary')?.focus(); } }}>
    <summary aria-label={`Menu tài khoản ${subject.displayName}`}><span className="pw-avatar" aria-hidden="true">{avatar}</span><span className="pw-user-name">{subject.displayName}</span><Icon name="chevron" /></summary>
    <div className="pw-user-dropdown" onClick={event => { if ((event.target as Element).closest('a')) { if (container.current) container.current.open = false; onNavigate(); } }}><strong>Tài khoản cá nhân</strong><p>Email đăng nhập đã xác minh</p><Link to="/personal/profile">Hồ sơ cá nhân</Link><Link to="/personal/security">Bảo mật tài khoản</Link><Link to="/personal/settings">Cài đặt & Quyền riêng tư</Link><Link to="/personal/applications">Hồ sơ Merchant</Link></div>
  </details></div>;
}

export function WorkspaceShell({ subject, children, business, noticeContextReady = true }: { subject: Subject; children: ReactNode; business?: BusinessContext; noticeContextReady?: boolean }) {
  const [sidebar, setSidebar] = useState(false), [loggingOut, setLoggingOut] = useState(false);
  const menu = useRef<HTMLButtonElement>(null);
  const location = useLocation();
  useEffect(() => {
    if (!sidebar) return;
    const desktop = window.matchMedia('(min-width: 1001px)');
    const restore = () => { if (desktop.matches) setSidebar(false); };
    const escape = (event: KeyboardEvent) => {
      if (event.key === 'Escape') { setSidebar(false); menu.current?.focus(); }
    };
    document.getElementById('personal-sidebar')?.querySelector<HTMLElement>('nav a[aria-current="page"], nav a.active, nav a:first-child')?.focus();
    desktop.addEventListener('change', restore);
    document.addEventListener('keydown', escape);
    return () => {
      desktop.removeEventListener('change', restore);
      document.removeEventListener('keydown', escape);
    };
  }, [sidebar]);
  const avatar = subject.displayName.trim().split(/\s+/u).slice(-2).map(part => [...part][0]).join('').toLocaleUpperCase('vi');
  async function logout() { if (loggingOut) return; setLoggingOut(true); try { await customerClient.logout(); } catch { /* Client clears local authority and exposes unknown outcome on login. */ } finally { setLoggingOut(false); } }
  return <div className={business ? "pw-shell pw-merchant" : "pw-shell pw-personal"}><a className="cp-skip" href="#main-content">Đến nội dung chính</a>
    <header className="pw-header" onClickCapture={event => { if (sidebar && !menu.current?.contains(event.target as Node)) setSidebar(false); }}><button ref={menu} className="pw-icon-button pw-menu-toggle" type="button" aria-label={sidebar ? 'Đóng menu cá nhân' : 'Mở menu cá nhân'} aria-expanded={sidebar} aria-controls="personal-sidebar" onClick={() => setSidebar(value => !value)}><Icon name="menu" /></button>
      {business && <div className="pw-merchant-path"><strong>Merchant</strong><span>/</span><span>{location.pathname.split("/")[3] === "overview" ? "Tổng quan" : business.displayName}</span></div>}
      <WorkspaceSwitcher key={"workspace:" + location.pathname} business={business} />
      {noticeContextReady && (!business || business.role === 'OWNER') && <ShipmentNoticeEntry subject={subject} context={business} />}
      <AccountDisclosure key={"account:" + location.pathname + location.search} subject={subject} avatar={avatar} onNavigate={() => setSidebar(false)} />
      <button type="button" className="pw-logout" aria-label={loggingOut ? 'Đang đăng xuất…' : 'Đăng xuất'} disabled={loggingOut} onClick={() => { void logout(); }}><Icon name="exit" /><span>{loggingOut ? 'Đang đăng xuất…' : 'Đăng xuất'}</span></button>
    </header>
    {sidebar && <button className="pw-sidebar-overlay" type="button" aria-label="Đóng điều hướng cá nhân" onClick={() => { setSidebar(false); menu.current?.focus(); }} />}
    <aside id="personal-sidebar" className={`pw-sidebar ${sidebar ? 'is-open' : ''}`} aria-label={business ? 'Thanh điều hướng Business' : 'Thanh điều hướng Personal'}><div className="pw-sidebar-brand"><PublicBrand /></div><span className="pw-nav-label">{business ? 'CỬA HÀNG' : 'KHÔNG GIAN CÁ NHÂN'}</span>
      <nav aria-label={business ? 'Điều hướng Business' : 'Điều hướng Personal'} onClick={event => { if ((event.target as HTMLElement).closest('a')) setSidebar(false); }}>
        {business ? <><NavLink to={"/merchant/" + business.organizationId + "/overview"}><Icon name="home" /><span>Tổng quan</span></NavLink>{(business.permissions.includes('shipment.draft.write') || business.permissions.includes('shipment.import')) && <Link to={"/merchant/" + business.organizationId + (business.permissions.includes('shipment.draft.write') ? "/create" : "/imports")} className={/\/(create|imports)\/?$/.test(location.pathname) ? 'active' : undefined} aria-current={/\/(create|imports)\/?$/.test(location.pathname) ? 'page' : undefined}><Icon name="plus" /><span>Tạo vận đơn</span></Link>}{<BusinessManagementNavigation key={business.organizationId} business={business} />}<NavLink to={"/merchant/" + business.organizationId + "/facilities"}><Icon name="business" /><span>Kho & Điểm lấy hàng</span></NavLink>{business.permissions.includes('shipment.draft.read') && <><NavLink to={"/merchant/" + business.organizationId + "/lookup"}><Icon name="search" /><span>Tra cứu & Báo giá</span></NavLink><NavLink to={"/merchant/" + business.organizationId + "/labels"}><Icon name="label" /><span>In nhãn & Tiện ích</span></NavLink></>}<NavLink to={"/merchant/" + business.organizationId + "/support"}><Icon name="help" /><span>Hỗ trợ & Khiếu nại</span></NavLink></> : <>
        <Link to="/personal/overview" aria-current={location.pathname === '/personal' || location.pathname.startsWith('/personal/overview') ? 'page' : undefined} className={location.pathname === '/personal' || location.pathname.startsWith('/personal/overview') ? 'active' : undefined}><Icon name="home" /><span>Tổng quan</span></Link>
        {workspaceModules.filter(item => !['billing', 'addresses'].includes(item.path)).map(item => item.path === 'shipments' ? <ManagementNavigation key="management" /> : <NavLink key={item.path} to={'/personal/' + item.path} aria-label={item.title} title={item.title}><Icon name={item.icon} /><span className="pw-long">{item.title}</span><span className="pw-short" aria-hidden="true">{{ create:'Tạo đơn', lookup:'Tra cứu', labels:'In nhãn', support:'Hỗ trợ', billing:'Cước', addresses:'Địa chỉ' }[item.path]}</span></NavLink>)}
      </>}
      {(business ? showStatements(business) : unifiedCod()) &&
        <NavLink to={business ? '/merchant/' + business.organizationId + '/statements' : '/personal/statements'}>
          <Icon name="receipt" /><span>{unifiedCod() ? 'Tài chính & COD' : 'Bản kê COD'}</span>
        </NavLink>}
      {business && <NavLink to={'/merchant/' + business.organizationId + '/team'}><Icon name="user" /><span>Nhân sự & Phân quyền</span></NavLink>} </nav>{business && <div className="pw-member"><span className="pw-avatar" aria-hidden="true">{avatar}</span><strong>{subject.displayName}</strong></div>}<Link className="pw-sidebar-foot" to="/support"><Icon name="help" /><span>Trung tâm trợ giúp</span><Icon name="arrow" /></Link>
    </aside>
    <div className="pw-content" inert={sidebar}>
      <main id="main-content" key={`${subject.accountId}:${subject.securityVersion}:${location.pathname}`} onFocus={({ target }) => {
        const nav = target.parentElement;
        if (nav?.tagName === 'NAV' && nav.scrollWidth > nav.clientWidth && target.matches(':focus-visible')) {
          target.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        }
      }}>{children}</main>
      <footer className="pw-footer"><span>© {new Date().getFullYear()} ArgoPost</span><Link to="/support">Trung tâm trợ giúp <Icon name="arrow" /></Link></footer></div>
  </div>;
}

export function WorkspaceDashboard({ subject }: { subject: Subject }) {
  return <PersonalAnalyticsDashboard subject={subject} />;
}

export function WorkspaceActionRequired() {
  const [view, setView] = useState<'pending' | 'sent'>('pending');
  return <section className="pm-action-page"><div className="pw-page-heading"><div><h1 tabIndex={-1}>Đơn hàng cần xử lý</h1><p>Yêu cầu phản hồi và kết quả xử lý liên quan đến vận đơn của bạn.</p></div><Link className="pw-secondary" to="/personal/shipments">Quản lý vận đơn</Link></div>
    <section className="pc-card pc-action-required"><h2>Đơn gửi của bạn</h2><nav className="ac-views" aria-label="Nội dung đơn cần xử lý"><button type="button" aria-current={view === 'pending' ? 'page' : undefined} onClick={() => setView('pending')}>Cần phản hồi</button><button type="button" aria-current={view === 'sent' ? 'page' : undefined} onClick={() => setView('sent')}>Yêu cầu đã gửi</button></nav>
    <section className="ac-unavailable"><span className="pw-empty-icon"><Icon name="help" /></span><h2>{view === 'pending' ? 'Chưa có nguồn yêu cầu xử lý' : 'Chưa mở theo dõi yêu cầu đã gửi'}</h2><p>{view === 'pending' ? 'Dữ liệu sự cố và yêu cầu phản hồi từ đơn vị vận chuyển chưa được kết nối. Hiện chưa thể xác nhận có bao nhiêu đơn cần bạn xử lý.' : 'Chưa có dữ liệu yêu cầu, phản hồi và kết quả từ bộ phận hỗ trợ. Các trạng thái đang xử lý, chấp nhận, từ chối hoặc hoàn tất sẽ được hiển thị khi có ghi nhận hợp lệ.'}</p><Link className="pw-primary" to="/personal/shipments">Xem vận đơn của bạn</Link></section></section>
    <details className="pw-panel ac-guide"><summary>Những vấn đề và phản hồi sẽ được quản lý tại đây</summary><div className="ac-guide-grid"><div><h3>Vấn đề cần chú ý</h3><ul><li>Lấy hàng hoặc giao hàng không thành công</li><li>Không liên lạc được người nhận</li><li>Sai hoặc thiếu thông tin giao nhận</li><li>Phụ phí cần xác nhận</li><li>Yêu cầu hoàn hàng hoặc sự cố hàng hóa</li></ul></div><div><h3>Thông tin và cách phản hồi</h3><p>Mỗi yêu cầu cần có vận đơn, nội dung sự cố, thời điểm và trạng thái xử lý. Mức ưu tiên, hạn phản hồi và hành động chỉ hiển thị theo chính sách áp dụng cho yêu cầu đó.</p><p>Bổ sung thông tin, yêu cầu sửa địa chỉ, giao lại, xác nhận phương án hoặc gửi chứng từ phải qua quy trình được đơn vị vận chuyển cho phép. Chưa thể gửi các yêu cầu này tại đây.</p></div></div><p className="pw-small">Liên hệ trong Sổ địa chỉ không tự cập nhật vận đơn đã tạo. Đơn chờ bàn giao hoặc cước UNPAID không tự trở thành sự cố. Customer không thể sửa sự kiện vận chuyển, xác nhận giao thành công, phê duyệt bồi thường hoặc ghi nhận thu tiền.</p></details>
  </section>;
}

export function WorkspaceModule({ name }: { name: string }) {
  const item = workspaceModules.find(module => module.path === name)!;
  return <section className="pw-module-page"><span className="pw-eyebrow">ARGOPOST PERSONAL</span><h1 tabIndex={-1}>{item.title}</h1><p className="pw-module-description">{item.description}</p><div className="pw-panel pw-module-state"><span className="pw-empty-icon"><Icon name={item.icon} /></span><span className="pw-tag">Chưa khả dụng</span><h2>Chức năng đang được chuẩn bị</h2><p>{item.reason}</p><div className="pw-module-actions"><Link className="pw-primary" to="/personal">Về tổng quan <Icon name="arrow" /></Link>{name === 'support' && <Link className="pw-secondary" to="/faq">Hướng dẫn tài khoản</Link>}</div></div></section>;
}

export function WorkspaceSecurity({ subject }: { subject: Subject }) {
  const [busy, setBusy] = useState(false), navigate = useNavigate();
  async function startRecovery() {
    if (busy) return; setBusy(true);
    try { await customerClient.logout(); navigate('/recover', { replace: true }); } catch { /* Unknown logout must not be presented as successful. */ } finally { setBusy(false); }
  }
  return <section className="pw-module-page pw-security"><h1 tabIndex={-1}>Bảo mật tài khoản</h1><p className="pw-module-description">Kiểm tra email đăng nhập và cách đặt lại mật khẩu.</p><div className="pc-pair"><section className="pc-card"><h2>Phương thức đăng nhập</h2><div className="pc-row"><span>Email đã xác minh</span><strong>{subject.verifiedEmail}</strong></div><p className="pw-small">Thông tin liên hệ trong hồ sơ không thay đổi email đăng nhập hoặc quyền truy cập. Chưa mở cập nhật email đăng nhập hoặc xác minh số điện thoại.</p><h3>Đặt lại mật khẩu</h3><p>Đăng xuất rồi xác minh bằng mã gửi đến email của bạn để đặt mật khẩu mới. Luồng này kết thúc các phiên cũ sau khi đặt lại thành công.</p><button className="pw-secondary" type="button" disabled={busy} onClick={() => { void startRecovery(); }}>{busy ? 'Đang đăng xuất…' : 'Đăng xuất để đặt lại mật khẩu'}</button></section><aside className="pc-card"><h2>Quyền truy cập</h2><div className="pc-row"><span>Loại tài khoản</span><strong>Cá nhân</strong></div><details className="pw-security-extra"><summary>Phiên đăng nhập & các bảo vệ khác</summary><p>Đăng xuất kết thúc phiên hiện tại. Đặt lại mật khẩu thành công thu hồi các phiên cũ; không tự ghi nhận đã thu hồi chỉ từ việc mở trang.</p><p>Chưa mở MFA, danh sách thiết bị/phiên, lịch sử hoạt động bảo mật hoặc đóng tài khoản. Không có dữ liệu thiết bị, lần đăng nhập hay sự kiện bảo mật nào được suy đoán tại đây.</p><Link to="/personal/settings">Cài đặt & Quyền riêng tư</Link></details></aside></div></section>;
}

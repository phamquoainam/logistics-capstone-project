import { useRef, useState } from 'react';
import { Link, NavLink, useLocation, useNavigate } from 'react-router-dom';
import Brand from '../Brand';
import { publicReference } from './public-tracking';
import './public.css';
import PublicEstimate from './PublicEstimate';
import PublicTracking from './PublicTracking';

type Utility = 'tracking' | 'quote' | 'coverage' | 'stations' | 'faq';
const utilities: { id: Utility; title: string; description: string; path: string; icon: string }[] = [
  { id: 'tracking', title: 'Tra cứu vận đơn', description: 'Dùng mã tra cứu công khai do người gửi chia sẻ.', path: '/tracking', icon: 'route' },
  { id: 'quote', title: 'Ước tính cước', description: 'Ước tính cước đường bộ trên các tuyến mô phỏng thử nghiệm.', path: '/quote', icon: 'box' },
  { id: 'coverage', title: 'Vùng phục vụ', description: 'Kiểm tra tuyến gửi theo khu vực và mã dịch vụ thử nghiệm.', path: '/coverage', icon: 'pin' },
  { id: 'stations', title: 'Tìm bưu cục', description: 'Tìm điểm gửi và giờ mở cửa trong mạng lưới thử nghiệm.', path: '/stations', icon: 'station' },
  { id: 'faq', title: 'Câu hỏi thường gặp', description: 'Tìm hiểu về tài khoản, xác minh email và hành trình gửi hàng.', path: '/faq', icon: 'help' },
];

function Glyph({ name }: { name: string }) {
  const paths: Record<string, string> = {
    route: 'M4 17h4l3-5 4 3 5-8M4 17a2 2 0 1 0 0 .01M20 7a2 2 0 1 0 0 .01',
    box: 'm3 7 9-4 9 4-9 4-9-4Zm0 0v10l9 4 9-4V7M12 11v10',
    pin: 'M12 21s7-6 7-12a7 7 0 0 0-14 0c0 6 7 12 7 12Zm0-9a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z',
    station: 'M4 21V7l8-4 8 4v14M4 11h16M8 21v-6h8v6M2 21h20',
    help: 'M9 9a3 3 0 0 1 6 0c0 2-3 2-3 5m0 3h.01M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20Z',
    arrow: 'M4 12h16m-6-6 6 6-6 6',
    check: 'm4 12 5 5L20 6',
    clock: 'M12 8v5l3 2M22 12a10 10 0 1 0-20 0 10 10 0 0 0 20 0Z',
    user: 'M20 21v-2a7 7 0 0 0-14 0v2M13 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8Z',
  };
  return <svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d={paths[name] ?? paths.box} /></svg>;
}

export function PublicBrand() {
  return <Link className="ps-brand" to="/" aria-label="ArgoPost, về trang chủ"><Brand /></Link>;
}

const nav = [
  { label: 'Trang chủ', path: '/' }, { label: 'Dịch vụ', path: '/services' },
  { label: 'Tra cứu', path: '/tracking' }, { label: 'Tính cước', path: '/quote' }, { label: 'Bưu cục', path: '/stations' },
  { label: 'Về chúng tôi', path: '/about' }, { label: 'Hỗ trợ', path: '/support' },
];

export function PublicHeader({ compact = false }: { compact?: boolean }) {
  const [open, setOpen] = useState(false);
  const toggle = useRef<HTMLButtonElement>(null);
  return <header onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false); }} onKeyDown={event => {
    if (open && event.key === 'Escape') { setOpen(false); toggle.current?.focus(); }
  }} className={`ps-header ${compact ? 'ps-header-compact' : ''}`}>
    <div className="ps-header-inner"><PublicBrand />
      {!compact && <><button ref={toggle} className="ps-menu-button" type="button" aria-label={open ? 'Đóng menu' : 'Mở menu'} aria-expanded={open} aria-controls="ps-primary-nav" onClick={() => setOpen(value => !value)}><span /><span /><span /></button>
        <nav id="ps-primary-nav" className={`ps-nav ${open ? 'is-open' : ''}`} aria-label="Điều hướng chính">{nav.map(item => <NavLink key={item.path} to={item.path} end={item.path === '/'} onClick={() => setOpen(false)} className={({ isActive }) => isActive ? 'is-active' : ''}>{item.label}</NavLink>)}</nav></>}
      {compact ? <nav className="ps-compact-links" aria-label="Điều hướng hỗ trợ"><Link to="/services">Dịch vụ</Link><Link to="/support">Hỗ trợ khách hàng</Link></nav>
        : <div className="ps-account-links"><Link to="/login">Đăng nhập</Link><Link className="ps-signup" to="/register">Đăng ký <Glyph name="arrow" /></Link></div>}
    </div>
  </header>;
}

export function PublicFooter() {
  return <footer className="ps-footer"><div className="ps-footer-inner">
    <div className="ps-footer-lead"><PublicBrand /><p>Chuyển phát trong nước cho cá nhân và doanh nghiệp.</p></div>
    <div><h2>Khám phá</h2><Link to="/services">Dịch vụ</Link><Link to="/about">Giới thiệu</Link><Link to="/news">Cập nhật & hướng dẫn</Link><Link to="/stations">Mạng lưới bưu cục</Link></div>
    <div><h2>Hỗ trợ</h2><Link to="/tracking">Tra cứu vận đơn</Link><Link to="/quote">Ước tính cước</Link><Link to="/coverage">Vùng phục vụ</Link><Link to="/faq">Câu hỏi thường gặp</Link><Link to="/support">Liên hệ</Link></div>
    <div><h2>Tài khoản & chính sách</h2><Link to="/register">Tạo tài khoản cá nhân</Link><Link to="/login">Đăng nhập</Link><Link to="/recover">Khôi phục mật khẩu</Link><Link to="/privacy">Bảo mật dữ liệu</Link><Link to="/terms">Điều khoản sử dụng</Link><Link to="/shipping-policy">Chính sách vận chuyển</Link></div>
  </div><div className="ps-footer-bottom"><span>© {new Date().getFullYear()} ArgoPost</span><span>Gửi niềm tin, nối hành trình.</span></div></footer>;
}

function SectionHeading({ eyebrow, title, description }: { eyebrow: string; title: string; description?: string }) {
  return <div className="ps-section-heading"><span className="ps-eyebrow">{eyebrow}</span><h2>{title}</h2>{description && <p>{description}</p>}</div>;
}

function WhyArgoPost() {
  const benefits = [
    { icon: 'box', title: 'Khai từng kiện', text: 'Ghi khối lượng và kích thước của từng kiện trong cùng một đơn.' },
    { icon: 'pin', title: 'Dùng lại địa chỉ', text: 'Chọn người gửi, người nhận từ sổ địa chỉ cá nhân.' },
    { icon: 'clock', title: 'Chọn giờ lấy hàng', text: 'Xem các khung giờ còn chỗ khi tuyến hỗ trợ lấy tận nơi.' },
    { icon: 'route', title: 'Chia sẻ hành trình', text: 'Gửi mã tra cứu công khai để người nhận theo dõi tiến độ.' },
  ];
  return <section className="ps-why" aria-labelledby="why-title"><div className="ps-container ps-why-layout">
    <div className="ps-why-intro"><span className="ps-eyebrow">Dành cho người gửi</span><h2 id="why-title">Từ bản nháp<br /><span>đến lúc giao hàng.</span></h2><p>Lưu thông tin gửi hàng, xem cước và kiểm tra lại đơn trước khi xác nhận.</p><Link className="ps-text-link" to="/about">Tìm hiểu ArgoPost <Glyph name="arrow" /></Link></div>
    <div className="ps-why-mosaic">{benefits.map(benefit => <article className="ps-why-tile" key={benefit.title}><span className="ps-why-icon"><Glyph name={benefit.icon} /></span><h3>{benefit.title}</h3><p>{benefit.text}</p></article>)}</div>
  </div></section>;
}

function LogisticsSolutions() {
  const services = [
    { id: 'air', title: 'Vận chuyển hàng không', description: 'ArgoPost chưa nhận hàng gửi bằng đường hàng không.' },
    { id: 'sea', title: 'Vận chuyển đường biển', description: 'ArgoPost chưa nhận hàng vận chuyển qua cảng biển.' },
    { id: 'land', title: 'Vận chuyển đường bộ', description: 'So sánh ECO, STANDARD và EXPRESS theo tuyến thử nghiệm.' },
  ];
  return <section id="solutions" className="ps-solutions ps-section" aria-labelledby="solutions-title"><div className="ps-container">
    <div className="ps-section-heading"><h2 id="solutions-title">Các hình thức vận chuyển</h2></div>
    <div className="ps-freight-grid">{services.map(service => <article className={`ps-freight-card ps-freight-${service.id} ${service.id === 'land' ? 'is-focus' : 'is-coming'}`} aria-labelledby={`${service.id}-title`} key={service.id}>
      <div className="ps-freight-copy"><h3 id={`${service.id}-title`}>{service.title}</h3><p>{service.description}</p>
        {service.id === 'land' ? <Link className="ps-text-link ps-service-cta" to="/services">Tìm hiểu dịch vụ <Glyph name="arrow" /></Link> : <span className="ps-freight-unavailable"><Glyph name="clock" />CHƯA PHÁT TRIỂN</span>}
      </div>
      <div className="ps-freight-scene" aria-hidden="true" />
    </article>)}</div>
  </div></section>;
}

function PublicUtilities() {
  const [selected, setSelected] = useState<Utility>('tracking');
  const utility = utilities.find(item => item.id === selected)!;
  return <section className="ps-utilities ps-container" aria-label="Tiện ích chuyển phát"><div className="ps-utility-box">
    <div className="ps-utility-tabs" role="tablist" aria-label="Tiện ích công khai">{utilities.map((item, index) => <button key={item.id} type="button" role="tab" id={`tab-${item.id}`} tabIndex={selected === item.id ? 0 : -1} aria-selected={selected === item.id} aria-controls="ps-utility-panel" className={selected === item.id ? 'is-selected' : ''} onClick={() => setSelected(item.id)} onKeyDown={event => {
      if (!['ArrowRight', 'ArrowLeft', 'Home', 'End'].includes(event.key)) return;
      event.preventDefault();
      const next = event.key === 'Home' ? 0 : event.key === 'End' ? utilities.length - 1 : (index + (event.key === 'ArrowRight' ? 1 : -1) + utilities.length) % utilities.length;
      setSelected(utilities[next].id); document.getElementById(`tab-${utilities[next].id}`)?.focus();
    }}><Glyph name={item.icon} /><span>{item.title}</span></button>)}</div>
    <div className="ps-utility-panel" key={selected} id="ps-utility-panel" role="tabpanel" aria-labelledby={`tab-${selected}`}><span className="ps-utility-symbol"><Glyph name={utility.icon} /></span><div>{selected === 'faq' && <span className="ps-status">HƯỚNG DẪN TÀI KHOẢN</span>}<h2>{utility.title}</h2><p>{utility.description}</p></div><Link className="ps-text-link" to={utility.path}>{selected === 'faq' ? 'Xem câu hỏi thường gặp' : 'Xem thông tin tiện ích'} <Glyph name="arrow" /></Link></div>
  </div></section>;
}

function Home() {
  const navigate = useNavigate();
  const [invalid, setInvalid] = useState(false);
  return <>
    <section className="ps-hero" aria-labelledby="home-banner-title">
      <div className="ps-container ps-hero-grid">
        <div className="ps-intro">
          <p className="ps-kicker"><b aria-hidden="true">AP</b> Chuyển phát trong nước</p>
          <h1 id="home-banner-title">Gửi một kiện. <br />Theo từng chặng.</h1>
          <p>Hẹn lấy hàng tận nơi hoặc mang đến bưu cục.<br />Tra cứu bằng mã công khai được chia sẻ.</p>
          <form className="ps-lookup" role="search" aria-label="Tra cứu nhanh" onSubmit={event => {
            event.preventDefault();
            const field = event.currentTarget.elements.namedItem('reference') as HTMLInputElement;
            const code = field.value.trim();
            if (!publicReference(code)) {
              setInvalid(true);
              field.focus();
              return;
            }
            navigate('/tracking#' + code);
          }}>
            <div>
              <Glyph name="box" />
              <input name="reference" autoCapitalize="none" maxLength={100} aria-label="Mã tra cứu công khai" autoComplete="off" spellCheck={false}
                placeholder="Mã tra cứu công khai" aria-invalid={invalid} aria-describedby={invalid ? 'lookup-hint' : undefined}
                onChange={() => setInvalid(false)} />
              <button type="submit">Tra cứu <Glyph name="arrow" /></button>
            </div>
            {invalid && <p id="lookup-hint" role="alert">Nhập đủ mã bắt đầu bằng APT- do người gửi chia sẻ.</p>}
          </form>
        </div>
        <div className="ps-hero-art"><img src="/media/argo/hero.png" alt="Minh họa các kiện hàng ArgoPost" width="1250" height="1147" fetchPriority="high" /></div>
      </div>
    </section>
    <PublicUtilities />
    <LogisticsSolutions />
    <WhyArgoPost />
    <section className="ps-start ps-section"><div className="ps-container"><SectionHeading eyebrow="Tài khoản và trợ giúp" title="Bắt đầu gửi hàng" /><div className="ps-start-grid">
      {[{ icon: 'user', title: 'Lần đầu đến ArgoPost?', text: 'Tạo tài khoản cá nhân để bắt đầu hành trình của bạn.', path: '/register', action: 'Tạo tài khoản' }, { icon: 'box', title: 'Không gian của bạn', text: 'Đăng nhập để quản lý thông tin và hồ sơ cá nhân.', path: '/login', action: 'Đăng nhập' }, { icon: 'help', title: 'Cần một lời giải đáp?', text: 'Tìm hướng dẫn về tài khoản, xác minh và khôi phục mật khẩu.', path: '/faq', action: 'Trung tâm trợ giúp' }].map(item => <article className="ps-start-card" key={item.path}><span className="ps-start-icon"><Glyph name={item.icon} /></span><div className="ps-start-copy"><h3>{item.title}</h3><p>{item.text}</p></div><Link to={item.path}>{item.action}<Glyph name="arrow" /></Link></article>)}
    </div></div></section>

  </>;
}

const pages: Record<string, { eyebrow: string; title: string; description: string; body: string; help?: [string, string] }> = {
  '/about': { eyebrow: 'VỀ ARGOPOST', title: 'Một mạng lưới chuyển phát có kết nối', description: 'Nền tảng quản lý chuyển phát cho người gửi, Merchant và đội vận hành.', body: 'Mô hình ArgoPost kết nối pickup, Station, Hub, phân loại, tuyến vận chuyển và giao nhận. Mỗi chặng có quyền thao tác và dữ liệu riêng, cùng đóng góp vào một hành trình mà khách hàng có thể theo dõi khi các dịch vụ được triển khai.' },
  '/privacy': {
    eyebrow: 'CHÍNH SÁCH', title: 'Bảo mật dữ liệu', description: 'Chia sẻ hành trình an toàn',
    body: 'Chỉ dùng thông tin thử nghiệm. Người có mã APT- xem được các mốc công khai. Chỉ gửi mã cho người cần theo dõi kiện hàng. Không gửi ảnh nhãn, mật khẩu hoặc mã xác minh. Đăng nhập đúng tài khoản để tra cứu chi tiết và đăng xuất khi dùng xong máy chung.',
    help: ['/tracking', 'Hướng dẫn tra cứu'],
  },
  '/terms': {
    eyebrow: 'CHÍNH SÁCH', title: 'Điều khoản sử dụng', description: 'Phạm vi thử nghiệm',
    body: 'ArgoPost phục vụ đồ án với dữ liệu và giao dịch mô phỏng. Không gửi hàng hoặc chuyển tiền thật. Hãy xác minh tài khoản cá nhân trước khi tạo đơn. Chỉ thao tác cho doanh nghiệp khi đã được cấp quyền tại đúng cơ sở. Nếu mất kết nối khi xác nhận, kiểm tra vận đơn và biên nhận trước khi thử lại.',
    help: ['/support', 'Tìm hỗ trợ'],
  },
  '/shipping-policy': {
    eyebrow: 'CHÍNH SÁCH', title: 'Chính sách vận chuyển', description: 'Trước khi gửi hàng',
    body: 'Kiểm tra chiều gửi, dịch vụ và giờ nhận hàng của điểm gửi. Khai hàng thông thường và nhập khối lượng, kích thước sau đóng gói cho từng kiện. Dùng báo giá còn hiệu lực khi tạo đơn. Dán đúng nhãn từng kiện và theo dõi mốc tiếp nhận sau khi bàn giao. Nếu có sự cố, đăng nhập và mở mục hỗ trợ trong vận đơn.',
    help: ['/coverage', 'Kiểm tra vùng phục vụ'],
  },
};

const guides = [
  { path: '/quote', action: 'Ước tính cước', category: 'Hướng dẫn', title: 'Hướng dẫn đóng gói', text: 'Chọn hộp vừa với hàng, chèn kín khoảng trống rồi dán kín hộp. Cân và đo dài, rộng, cao của từng kiện sau khi đóng gói. Gỡ nhãn cũ và dán đúng nhãn mới trên mặt phẳng của mỗi kiện.' },
  { path: '/register', action: 'Tạo tài khoản', category: 'Hướng dẫn', title: 'Tạo và xác minh tài khoản cá nhân', text: 'Bắt đầu bằng email của bạn. Sau khi xác minh, bạn có thể đăng nhập và quản lý hồ sơ cá nhân.' },
  { path: '/login', action: 'Đăng nhập', category: 'Nền tảng', title: 'Đăng ký trở thành Merchant diễn ra thế nào?', text: 'Tài khoản cá nhân có thể chuẩn bị bản nháp; quyền tổ chức chỉ có sau bước xét duyệt hợp lệ.' },
  { path: '/recover', action: 'Khôi phục tài khoản', category: 'Hướng dẫn', title: 'Khôi phục quyền truy cập tài khoản', text: 'Yêu cầu hướng dẫn qua email đã xác minh và xác minh OTP rồi đặt mật khẩu mới.' },
];

function News() {
  const [filter, setFilter] = useState('Tất cả');
  const { search } = useLocation();
  const navigate = useNavigate();
  if (new URLSearchParams(search).get('guide') === 'packing') return <section className="ps-inner-page ps-container"><h1>Hướng dẫn đóng gói</h1><div className="pc-pair">
    <article className="pc-card"><div className="pc-illustrated"><h2>Gửi hàng an toàn</h2><img alt="" src="/media/argo/parcel.png" /></div>
      {['Chọn hộp vừa với hàng và chèn kín khoảng trống.', 'Dán kín hộp và gỡ bỏ các nhãn cũ.', 'Dán nhãn đúng kiện trên mặt phẳng dễ đọc.'].map((step,index) => <div className="pc-action" key={step}><strong>{index+1}</strong>{step}</div>)}
    </article>
    <aside className="pc-card"><h2>Trước khi gửi</h2><p>Cân và đo dài, rộng, cao của từng kiện sau khi đóng gói.</p><Link className="ps-button ps-button-orange" to="/quote">Ước tính cước <Glyph name="arrow" /></Link></aside>
  </div></section>;
  return <section className="ps-inner-page ps-container"><span className="ps-eyebrow">GÓC THÔNG TIN</span><h1>Cập nhật & hướng dẫn</h1><p className="ps-inner-lead">Thông tin giúp bạn sử dụng ArgoPost dễ dàng hơn.</p><div className="ps-filters" aria-label="Lọc nội dung">{['Tất cả', 'Hướng dẫn', 'Nền tảng'].map(item => <button key={item} type="button" aria-pressed={filter === item} onClick={() => setFilter(item)}>{item}</button>)}</div><div className="ps-guide-grid">{guides.filter(item => filter === 'Tất cả' || filter === item.category).map(item => <article key={item.title}><Glyph name="box" /><div><h2>{item.title}</h2><p>{item.text}</p>{item.title === 'Hướng dẫn đóng gói' && <button className="ps-text-link" onClick={() => navigate('/news?guide=packing')}>Xem từng bước</button>}</div><Link className="ps-text-link" to={item.path}>{item.action}<Glyph name="arrow" /></Link></article>)}</div></section>;
}

function Faq() {
  return <section className="ps-inner-page ps-container"><span className="ps-eyebrow">HỖ TRỢ</span><h1>Câu hỏi thường gặp</h1><p className="ps-inner-lead">Tài khoản, dịch vụ và tra cứu công khai.</p><div className="pc-pair"><div className="ps-faq-list"><h2>Tài khoản và đơn gửi</h2><details><summary>Tôi cần gì để tạo tài khoản?</summary><p>Bạn cần họ tên hiển thị, địa chỉ email, số điện thoại liên hệ (có thể bắt đầu bằng 0) và mật khẩu hợp lệ. Email phải được xác minh trước khi đăng nhập; số điện thoại hiện chỉ là liên hệ chưa xác minh.</p></details><details><summary>Quên mật khẩu thì làm thế nào?</summary><p>Vào trang <Link to="/recover">khôi phục mật khẩu</Link>, nhập email đã xác minh và làm theo hướng dẫn trong thư. Hệ thống không tiết lộ địa chỉ nào đã đăng ký.</p></details><details><summary>Tạo tài khoản có tự cấp quyền Merchant không?</summary><p>Không. Tài khoản cá nhân có thể chuẩn bị hồ sơ Merchant; quyền tổ chức cần quy trình xét duyệt và cấp quyền riêng.</p></details><details><summary>Tôi đã có thể tra cứu vận đơn và xem giá chưa?</summary><p>Dùng mã APT- được chia sẻ để <Link to="/tracking">tra cứu hành trình</Link>. Bạn có thể <Link to="/quote">ước tính cước mô phỏng</Link> trước khi đăng nhập. Cước tạo đơn cần báo giá gắn với tài khoản.</p></details></div><aside className="pc-card"><h2>Cần thêm trợ giúp?</h2><p>Chọn chủ đề và theo dõi yêu cầu của bạn.</p><Link className="ps-button ps-button-orange" to="/support">Xem trợ giúp <Glyph name="arrow" /></Link></aside></div></section>;
}

function InfoPage({ path }: { path: string }) {
  const { search } = useLocation();
  const page = pages[path];
  if (path === '/services') {
    const services = [
      ['eco','Tiết kiệm','So sánh chi phí khi thời gian gửi linh hoạt.'],
      ['standard','Tiêu chuẩn','Lựa chọn cơ bản cho nhu cầu gửi hàng thường xuyên.'],
      ['express','Nhanh','Xem phương án gửi nhanh khi ưu tiên thời gian.'],
    ];
    const selected = services.find(([key]) => key === new URLSearchParams(search).get('service'));
    if (selected) return <section className="ps-inner-page ps-container"><h1>Chuyển phát {selected[1]}</h1><div className="pc-pair">
      <article className="pc-card"><h2>Tuyến tham khảo</h2><p>{selected[2]} Dịch vụ và cước phụ thuộc tuyến, khối lượng và kích thước kiện. Kiểm tra danh mục khi ước tính.</p>
        <div className="pc-row"><span>Dịch vụ đường bộ</span><strong>{selected[0].toUpperCase()}</strong></div>
        <div className="pc-row"><span>Thời gian giao</span><strong>Chưa có cam kết</strong></div>
        <Link to="/quote" state={{ service: 'ROAD_' + selected[0].toUpperCase() }} className="ps-button ps-button-orange">Ước tính cước <Glyph name="arrow" /></Link>
      </article>
      <aside className="pc-card"><h2>Chuẩn bị gửi</h2><Link className="pc-action" to="/coverage" state={{ service: 'ROAD_' + selected[0].toUpperCase() }}>Kiểm tra vùng phục vụ <Glyph name="arrow" /></Link><Link className="pc-action" to="/news?guide=packing">Hướng dẫn đóng gói <Glyph name="arrow" /></Link><Link className="pc-action" to="/services">Xem các dịch vụ <Glyph name="arrow" /></Link></aside>
    </div></section>;
    return <section className="ps-inner-page ps-container"><h1>Dịch vụ chuyển phát</h1>
      <div className="pc-card pc-illustrated"><div><h2>Chọn cách gửi phù hợp</h2><p>Kiểm tra tuyến và mức cước thử nghiệm trước khi tạo đơn. Dịch vụ hiển thị khi có trong danh mục của tuyến.</p><Link to="/quote" className="ps-button ps-button-orange">Ước tính cước <Glyph name="box" /></Link></div><img alt="" src="/media/argo/van.svg" /></div>
      <div className="pc-services">{services.map(([key,name,detail]) => <article className="pc-card" key={key}><Glyph name="route" /><h2>{name}</h2><p>{detail}</p>
        <div className="pc-row"><span>Đường bộ</span><strong>{key.toUpperCase()}</strong></div>
        <Link className="ps-button ps-button-orange" to={'/services?service=' + key}>Xem chi tiết <Glyph name="arrow" /></Link></article>)}</div>
    </section>;
  }
  if (path === '/support') return <section className="ps-inner-page ps-container">
    <h1>Hỗ trợ khách hàng</h1><div className="pc-pair">
      <section className="pc-card"><h2>Bạn cần hỗ trợ gì?</h2>
        {[['/faq','Tài khoản và đơn gửi','help'],['/news?guide=packing','Chuẩn bị kiện hàng','box'],['/quote','Cước phí','route'],['/recover','Khôi phục mật khẩu','clock']].map(([to,label,icon]) =>
          <Link key={to} className="pc-action" to={to}><Glyph name={icon} />{label}<Glyph name="arrow" /></Link>)}
      </section>
      <aside className="pc-card"><h2>Bạn đã có mã vận đơn?</h2><p>Đăng nhập để gửi yêu cầu hỗ trợ cho vận đơn của bạn.</p><Link className="ps-button ps-button-orange" to="/login">Đăng nhập <Glyph name="arrow" /></Link></aside>
    </div></section>;
  return <section className="ps-inner-page ps-container">
    <h1>{page?.title ?? 'Trang bạn tìm chưa có'}</h1>
    <article className="pc-card pc-illustrated"><div>
      <h2>{page?.description ?? 'Không tìm thấy trang'}</h2>
      <p>{page?.body ?? 'Đường dẫn này không thuộc website hiện tại.'}</p>
      {page?.help && <p>Hướng dẫn cho môi trường thử nghiệm của đồ án, không có hiệu lực thương mại. <Link className="ps-text-link" to={page.help[0]}>{page.help[1]}</Link></p>}
      <div className="ps-info-actions"><Link className="ps-button ps-button-orange" to="/">Về trang chủ <Glyph name="arrow" /></Link><Link className="ps-text-link" to="/faq">Xem FAQ</Link></div>
    </div><img alt="" src={path === '/about' ? '/media/argo/van.svg' : '/media/argo/parcel.png'} /></article>
  </section>;
}

export default function PublicWebsite() {
  const { pathname } = useLocation();

  return <div className="public-site"><a className="ps-skip" href="#public-main">Đến nội dung chính</a><PublicHeader /><main id="public-main" key={pathname}>{pathname === '/' ? <Home /> : pathname === '/stations' || pathname === '/coverage' ? <PublicEstimate network={pathname === '/stations' ? 'stations' : 'route'} /> : pathname === '/quote' ? <PublicEstimate /> : pathname === '/tracking' ? <PublicTracking /> : pathname === '/news' ? <News /> : pathname === '/faq' ? <Faq /> : <InfoPage path={pathname} />}</main><PublicFooter /></div>;
}

import { MerchantFacilityOperations } from './MerchantFacilityOperations';
import { useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import type { BusinessContext } from './business-data';
import type { AssignmentMember } from './business-management-data';
import type { FacilityDefault, FacilityInput, FacilityOperation, FacilityPage, FacilityResponsibility, FacilityTeam, MerchantFacility } from './merchant-facilities-data';
import { facilityDays, facilityError, facilityKinds } from './merchant-facilities-data';
import { MerchantFacilityEditor, blankFacility, facilityInputOf } from './MerchantFacilityEditor';
import { BusinessFacilities } from './BusinessFacilities';
import './business-facilities.css';

function SiteContact({ value }: { value: FacilityInput['contact'] | null }) { return value ? <address><strong>{value.name}</strong><span>{value.phone}</span><span>{[value.address.addressLine, value.address.locality, value.address.administrativeArea].join(', ')}</span></address> : <p>Chưa cấu hình.</p>; }
const responsibilities = { PREPARATION: 'Chuẩn bị hàng', HANDOVER: 'Chuẩn bị bàn giao', RETURNS: 'Liên hệ nhận hoàn' };
function FacilityTeamEditor({ context, site, blocked, command }: { context: BusinessContext; site: MerchantFacility; blocked: boolean; command: (op: FacilityOperation, work: (key: string) => Promise<unknown>, target?: string) => Promise<void> }) {
  const [page, setPage] = useState(0), [revision, refresh] = useState(0), [state, setState] = useState<{ key: string; team?: FacilityTeam; members?: { items: AssignmentMember[]; hasNext: boolean }; error?: string }>();
  const [edit, setEdit] = useState<FacilityResponsibility[]>();
  const editVersion = useRef<number | undefined>(undefined);
  const key = context.organizationId + ':' + context.authorityVersion + ':' + site.id + ':' + page + ':' + revision;
  useEffect(() => { let live = true; void Promise.all([customerClient.readMerchantFacilityTeam(context, site.id), customerClient.readMerchantFacilityMembers(context, site.id, page)]).then(([team, members]) => { if (live) setState({ key, team, members }); }).catch(e => { if (live) setState({ key, error: facilityError(e) }); }); return () => { live = false; }; }, [context, site.id, page, key]);
  const current = state?.key === key ? state : undefined;
  const items = edit ?? current?.team?.items ?? [];
  function editItems(next: FacilityResponsibility[]) { if (editVersion.current === undefined) editVersion.current = current?.team?.version; setEdit(next); }
  return <section className="wf-card wf-team"><header><div><h2>Nhân viên phụ trách</h2><p>Liên kết trách nhiệm nội bộ; quyền truy cập được cấp riêng.</p></div></header>{!current ? <p role="status">Đang kiểm tra thành viên…</p> : current.error ? <p role="alert">{current.error}</p> : current.team && current.members && <>
    <div className="wf-team-items">{items.map(i => <div key={i.accountId + i.responsibility}><strong>{current.members!.items.find(m => m.accountId === i.accountId)?.displayName ?? 'Thành viên đã liên kết'}</strong><small>{i.accountId}</small><span>{responsibilities[i.responsibility]}</span><button type="button" className="pw-secondary" disabled={blocked} onClick={() => editItems(items.filter(v => v !== i))}>Gỡ trách nhiệm</button></div>)}{!items.length && <p>Chưa chỉ định người phụ trách tại địa điểm.</p>}</div>
    <div className="wf-table-scroll"><table><caption>Thành viên hiện có quyền tại địa điểm</caption><thead><tr><th>Nhân viên</th>{Object.values(responsibilities).map(label => <th key={label}>{label}</th>)}</tr></thead><tbody>{current.members.items.map(m => <tr key={m.accountId}><td>{m.displayName}</td>{(Object.keys(responsibilities) as FacilityResponsibility['responsibility'][]).map(role => <td key={role}><label><span className="wf-sr-only">{m.displayName}: {responsibilities[role]}</span><input type="checkbox" checked={items.some(i => i.accountId === m.accountId && i.responsibility === role)} disabled={blocked} onChange={e => editItems(e.target.checked ? [...items, { accountId: m.accountId, responsibility: role }] : items.filter(i => !(i.accountId === m.accountId && i.responsibility === role)))} /></label></td>)}</tr>)}</tbody></table></div>
    <div className="wf-form-actions"><button className="pw-secondary" disabled={blocked || page === 0} onClick={() => setPage(p => p - 1)}>Thành viên trước</button><button className="pw-secondary" disabled={blocked || !current.members.hasNext} onClick={() => setPage(p => p + 1)}>Thành viên sau</button><button className="pw-primary" disabled={blocked || !edit || edit.length > 30} onClick={() => { void command('RESPONSIBILITY', key => customerClient.saveMerchantFacilityTeam(context, site.id, items, editVersion.current ?? current.team!.version, key), site.id).then(() => { setEdit(undefined); editVersion.current = undefined; refresh(n => n + 1); }).catch(() => undefined); }}>Lưu trách nhiệm</button></div>
  </>}</section>;
}

function FacilityDirectory({ context, id }: { context: BusinessContext; id?: string }) {
  const base = '/merchant/' + context.organizationId + '/facilities';
  const [filter, setFilter] = useState({ page: 0, state: 'ACTIVE', kind: '', search: '' }), [search, setSearch] = useState(''), [revision, refresh] = useState(0);
  const [state, setState] = useState<{ key: string; page?: FacilityPage; site?: MerchantFacility; default?: FacilityDefault; error?: string }>();
  const [editor, setEditor] = useState<{ original?: MerchantFacility; input: FacilityInput }>(), [detail, setDetail] = useState('contacts');
  const [workBlocked, setWorkBlocked] = useState(false), [busy, setBusy] = useState(false), [unknown, setUnknown] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const pending = useRef<{ operation: FacilityOperation; key: string; target?: string } | undefined>(undefined), lock = useRef(false), mounted = useRef(true);
  const key = [context.organizationId, context.authorityVersion, id, JSON.stringify(filter), revision].join(':');
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  useEffect(() => {
    let live = true;
    const load = id ? customerClient.readMerchantFacility(context, id).then(site => ({ site })) : customerClient.listMerchantFacilities(context, { page: filter.page, state: filter.state, ...(filter.kind ? { kind: filter.kind } : {}), ...(filter.search ? { search: filter.search } : {}) }).then(page => ({ page }));
    void Promise.all([load, customerClient.readMerchantFacilityDefault(context).catch(() => undefined)]).then(([resource, defaults]) => { if (live) setState({ key, ...resource, default: defaults }); }).catch(e => { if (live) setState({ key, error: facilityError(e) }); });
    return () => { live = false; };
  }, [context, id, filter, key]);
  useEffect(() => { if (!editor && !unknown) return; const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); }; window.addEventListener('beforeunload', warn); return () => window.removeEventListener('beforeunload', warn); }, [editor, unknown]);
  const current = state?.key === key ? state : undefined, blocked = busy || unknown || workBlocked;
  async function command(operation: FacilityOperation, work: (key: string) => Promise<unknown>, target?: string) {
    if (lock.current || unknown) return; lock.current = true; setBusy(true); setError(''); setNotice(''); const request = { operation, key: crypto.randomUUID(), target }; pending.current = request;
    try { await work(request.key); if (mounted.current) { pending.current = undefined; setEditor(undefined); setNotice('Đã lưu thay đổi địa điểm.'); refresh(n => n + 1); } }
    catch (e) { if (mounted.current) { setError(facilityError(e)); if (e instanceof CustomerApiError && e.code === 'OUTCOME_UNKNOWN') setUnknown(true); else pending.current = undefined; } throw e; }
    finally { lock.current = false; if (mounted.current) setBusy(false); }
  }
  const run = (op: FacilityOperation, work: (key: string) => Promise<unknown>, target?: string) => { void command(op, work, target).catch(() => undefined); };
  async function resolve() { const p = pending.current; if (!p || lock.current) return; lock.current = true; setBusy(true); try { const receipt = await customerClient.merchantFacilityReceipt(context, p.operation, p.key); if (p.target && p.target !== receipt.targetId) throw new Error(); if (mounted.current) { setUnknown(false); pending.current = undefined; setEditor(undefined); setError(''); setNotice('Đã xác nhận thay đổi được lưu.'); refresh(n => n + 1); } } catch { if (mounted.current) setError('Chưa xác định kết quả. Giữ trang này và kiểm tra receipt lại, không gửi lệnh mới.'); } finally { lock.current = false; if (mounted.current) setBusy(false); } }
  async function editSite(site: MerchantFacility) { if (blocked) return; setBusy(true); try { const fresh = await customerClient.readMerchantFacility(context, site.id); if (!fresh.allowedActions.includes('UPDATE')) throw new Error(); if (mounted.current) setEditor({ original: fresh, input: facilityInputOf(fresh) }); } catch (e) { if (mounted.current) { setError(facilityError(e)); refresh(n => n + 1); } } finally { if (mounted.current) setBusy(false); } }
  function actions(site: MerchantFacility) { return <div className="wf-row-actions">{site.allowedActions.includes('CREATE_DRAFT') && <Link to={'/merchant/' + context.organizationId + '/create'} onClick={e => { if (blocked) e.preventDefault(); }}>Tạo vận đơn</Link>}{site.state === 'ACTIVE' && site.allowedActions.includes('IMPORT_DRAFTS') && <Link to={'/merchant/' + context.organizationId + '/imports'} state={{ organizationId: context.organizationId, importFacilityId: site.id }} onClick={e => { if (blocked) e.preventDefault(); }}>Nhập CSV/Excel</Link>}{site.allowedActions.includes('UPDATE') && <button className="pw-secondary" disabled={blocked} onClick={() => { void editSite(site); }}>Chỉnh sửa</button>}{site.allowedActions.includes('SET_DEFAULT') && current?.default && current.default.facilityId !== site.id && <button className="pw-secondary" disabled={blocked} onClick={() => run('DEFAULT', key => customerClient.setMerchantFacilityDefault(context, site.id, current.default!.version, key), context.organizationId)}>Đặt mặc định</button>}{site.allowedActions.includes('ARCHIVE') && <button className="pw-secondary" disabled={blocked} onClick={() => { if (window.confirm('Vô hiệu hóa địa điểm này? Các liên kết đang sử dụng phải được xử lý trước.')) run('ARCHIVE', key => customerClient.archiveMerchantFacility(context, site, key), site.id); }}>Vô hiệu hóa</button>}</div>; }
  const site = current?.site;
  return <section className="wf-page">
    <header className="wf-heading"><div><h1 tabIndex={-1}>{editor ? editor.original ? 'Chỉnh sửa cơ sở' : 'Thêm cơ sở' : id ? site?.name ?? 'Chi tiết địa điểm' : 'Kho & Điểm lấy hàng'}</h1>
      {id && site?.code && <p>{site.code}</p>}</div><div className="wf-row-actions"><button className="pw-secondary" disabled={blocked} onClick={() => refresh(n => n + 1)}>Làm mới</button>{!editor && !id && context.permissions.includes('facility.manage') && context.permissions.includes('facility.read') && <button className="pw-primary" disabled={blocked || !!editor} onClick={() => setEditor({ input: blankFacility() })}>Thêm địa điểm</button>}</div></header>
    {id ? <Link to={base} onClick={e => { if (blocked || editor && !window.confirm('Rời trang và bỏ nội dung chưa lưu?')) e.preventDefault(); }}>Danh mục địa điểm</Link> : <nav className="wf-tabs" aria-label="Nội dung kho và điểm lấy hàng"><span aria-current="page">Danh mục địa điểm</span><Link to={base + '?days=30'} onClick={e => { if (blocked || editor && !window.confirm('Rời trang và bỏ nội dung chưa lưu?')) e.preventDefault(); }}>Sản lượng địa điểm</Link></nav>}
    {error && <p role="alert" className="pw-panel">{error}</p>}{notice && <p role="status" className="pw-panel">{notice}</p>}{unknown && <div className="pw-panel"><p>Chưa xác định kết quả ghi. Không gửi lại thao tác.</p><button className="pw-secondary" disabled={busy} onClick={() => { void resolve(); }}>Kiểm tra kết quả thao tác</button></div>}
    {editor && <div className="mw-split">
      <MerchantFacilityEditor value={editor.input} original={editor.original} blocked={blocked} change={input => setEditor({ ...editor, input })} cancel={() => { if (window.confirm('Bỏ nội dung chưa lưu?')) setEditor(undefined); }} save={() => run(editor.original ? 'UPDATE' : 'CREATE', key => customerClient.saveMerchantFacility(context, editor.input, key, editor.original), editor.original?.id)} />
      <aside className="mw-section mw-scope">
        <h2>Phạm vi</h2>
        <dl>
          <div><dt>Doanh nghiệp</dt><dd>{context.displayName}</dd></div>
          <div><dt>Loại địa điểm</dt><dd>{editor.input.kind && facilityKinds[editor.input.kind]}</dd></div>
          <div><dt>Trạng thái</dt><dd>{!editor.original ? 'Chưa lưu' : editor.original.state === 'ACTIVE' ? 'Đang hoạt động' : 'Đã vô hiệu hóa'}</dd></div>
        </dl>
        <p>{editor.original ? 'Địa chỉ trên vận đơn đã tạo được giữ nguyên.' : 'Thêm cơ sở không thay đổi quyền của nhân viên.'}</p>
      </aside>
    </div>}
    {!editor && <>
    {!id && <form className="wf-toolbar wf-filters" onSubmit={e => { e.preventDefault(); setFilter(f => ({ ...f, page: 0, search: search.trim() })); }}><label>Tìm địa điểm<input value={search} maxLength={160} placeholder="Tên, mã, liên hệ, địa chỉ" onChange={e => setSearch(e.target.value)} /></label><label>Trạng thái<select disabled={blocked} value={filter.state} onChange={e => setFilter(f => ({ ...f, state: e.target.value, page: 0 }))}><option value="ACTIVE">Đang hoạt động</option><option value="ARCHIVED">Đã vô hiệu hóa</option></select></label><label>Loại địa điểm<select disabled={blocked} value={filter.kind} onChange={e => setFilter(f => ({ ...f, kind: e.target.value, page: 0 }))}><option value="">Tất cả loại</option>{Object.entries(facilityKinds).map(([k, name]) => <option key={k} value={k}>{name}</option>)}</select></label><button className="pw-secondary" disabled={blocked}>Tìm kiếm</button></form>}
    {!current ? <div className="pw-panel" role="status">Đang kiểm tra quyền và tải địa điểm…</div> : current.error ? <div className="pw-panel" role="alert">{current.error}</div> : current.page ? <section className="wf-card"><div className="wf-table-scroll"><table className="mw-list"><thead><tr><th>Địa điểm / Mã</th><th>Liên hệ / Địa chỉ</th><th>Giờ hoạt động</th><th>Thao tác</th></tr></thead><tbody>{current.page.items.map(f => <tr key={f.id}><td data-label="Địa điểm / Mã"><Link to={base + '/' + f.id} onClick={e => { if (blocked) e.preventDefault(); }}>{f.name}</Link><small>{f.code ?? 'Chưa cấu hình mã'} · {f.kind ? facilityKinds[f.kind] : 'Chưa phân loại'}</small>{current.default?.facilityId === f.id && <span className="wf-default-tag">Mặc định</span>}</td><td data-label="Liên hệ / Địa chỉ"><SiteContact value={f.contact} /></td><td data-label="Giờ hoạt động">{f.operatingHours ? 'Đã cấu hình theo tuần' : 'Chưa khai báo'}</td><td data-label="Thao tác">{actions(f)}</td></tr>)}</tbody></table></div>{!current.page.items.length && <div className="wf-empty"><h2>Chưa có địa điểm phù hợp</h2><p>Chọn bộ lọc khác hoặc tạo địa điểm nếu có quyền.</p></div>}<nav className="wf-form-actions" aria-label="Trang danh mục địa điểm"><button className="pw-secondary" disabled={blocked || filter.page === 0} onClick={() => setFilter(f => ({ ...f, page: f.page - 1 }))}>Trang trước</button><span>Trang {filter.page + 1}</span><button className="pw-secondary" disabled={blocked || !current.page.hasNext} onClick={() => setFilter(f => ({ ...f, page: f.page + 1 }))}>Trang sau</button></nav></section> : site && <>
      <section className="wf-card"><header><div><h2>{site.kind ? facilityKinds[site.kind] : 'Địa điểm chưa phân loại'}</h2><p>{site.state === 'ACTIVE' ? 'Đang hoạt động' : 'Đã vô hiệu hóa'}{current.default?.facilityId === site.id ? ' · Mặc định doanh nghiệp' : ''}</p></div>{actions(site)}</header><nav className="wf-tabs" aria-label="Chi tiết địa điểm">{[['contacts', 'Liên hệ & Giờ hoạt động'], ...(site.allowedActions.includes('RESPONSIBILITY') ? [['team', 'Nhân viên phụ trách']] : []), ['work', 'Chuẩn bị & Bàn giao'], ['pickup', 'Pickup']].map(([key, title]) => <button className="pw-secondary" key={key} disabled={blocked} aria-pressed={detail === key} onClick={() => setDetail(key)}>{title}</button>)}</nav>
        {detail === 'contacts' && <div className="mw-split">
          <div className="wf-contact-grid"><section><h3>Địa điểm & liên hệ đại diện</h3><SiteContact value={site.contact} /></section><section><h3>Thông tin người gửi</h3><SiteContact value={site.senderContact} /></section><section><h3>Liên hệ nhận hoàn</h3><SiteContact value={site.returnContact} /></section><section><h3>Giờ hoạt động</h3>{site.operatingHours ? <dl>{facilityDays.map((day, i) => <div key={day}><dt>{['Thứ hai', 'Thứ ba', 'Thứ tư', 'Thứ năm', 'Thứ sáu', 'Thứ bảy', 'Chủ nhật'][i]}</dt><dd>{site.operatingHours!.days.find(d => d.day === day)!.intervals.map(s => s.opensAt + '–' + s.closesAt).join(', ') || 'Đóng cửa'}</dd></div>)}</dl> : <p>Chưa khai báo.</p>}</section></div>
          <aside className="mw-section mw-scope"><h2>Nghiệp vụ tại cơ sở</h2>
            <dl><div><dt>Tạo vận đơn</dt><dd>{site.allowedActions.includes('CREATE_DRAFT') ? 'Được phép' : 'Không khả dụng'}</dd></div>
            <div><dt>Nhập bảng đơn</dt><dd>{site.state === 'ACTIVE' && site.allowedActions.includes('IMPORT_DRAFTS') ? 'Được phép' : 'Không khả dụng'}</dd></div></dl>
          </aside>
        </div>}
        {detail === 'pickup' && <div className="wf-empty">
          <h3>Lấy hàng tại địa chỉ người gửi</h3>
          <p>Giờ mở cửa của kho chỉ là thông tin liên hệ. Lịch lấy hàng phụ thuộc vào tuyến, dịch vụ và khung giờ còn chỗ khi báo giá.</p>
          {site.state === 'ACTIVE' && site.allowedActions.includes('CREATE_DRAFT') ? <>
            <p>Khi tạo đơn, chọn kho này và kiểm tra địa chỉ người gửi. Ở bước báo giá, chọn “Lấy tại địa chỉ người gửi” nếu có.</p>
            <Link className="pw-secondary" to={'/merchant/' + context.organizationId + '/create'} onClick={e => { if (blocked) e.preventDefault(); }}>Tạo đơn để kiểm tra lịch</Link>
          </> : <p>Bạn chưa thể tạo đơn tại kho này. Kiểm tra trạng thái kho và quyền tạo bản nháp.</p>}
        </div>}
        {detail === 'work' && <MerchantFacilityOperations key={site.id} context={context} site={site} onBlockedChange={setWorkBlocked} />}
      </section>
      {detail === 'team' && site.allowedActions.includes('RESPONSIBILITY') && <FacilityTeamEditor key={site.id + ':' + revision} context={context} site={site} blocked={blocked} command={command} />}
    </>}
    {current?.default?.facilityId && context.permissions.includes('defaults.manage') && <button className="pw-secondary" disabled={blocked} onClick={() => run('DEFAULT', key => customerClient.setMerchantFacilityDefault(context, null, current.default!.version, key), context.organizationId)}>Gỡ địa điểm mặc định</button>}
    </>}
  </section>;
}
export function MerchantFacilityWorkspace({ context, id }: { context: BusinessContext; id?: string }) {
  const [raw] = useSearchParams(), base = '/merchant/' + context.organizationId + '/facilities';
  if (!id && raw.has('days')) return <><nav className="wf-tabs" aria-label="Nội dung kho và điểm lấy hàng"><Link to={base}>Danh mục địa điểm</Link><span aria-current="page">Sản lượng địa điểm</span></nav><BusinessFacilities context={context} /></>;
  if (raw.size) return <section className="pw-panel" role="alert"><h1>Bộ lọc địa điểm không hợp lệ</h1><Link to={base}>Đặt lại bộ lọc</Link></section>;
  return <FacilityDirectory key={context.organizationId + ':' + context.authorityVersion + ':' + id} context={context} id={id} />;
}

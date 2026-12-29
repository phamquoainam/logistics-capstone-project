import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useBlocker, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import { PilotBookingPanel } from './PilotShipping';
import { emptyParcel, parcelTotals } from './shipping-entry';
import { ContactFields, EntryHeading, EntryToolbar, NotesFields, ParcelFields, PaymentFacts, SavedShippingSnapshot, ServiceFacts } from './ShipmentEntryFields';
import { preparationSeed } from './shipping-tools-data';
import type { PreparationSeed } from './shipping-tools-data';
import type { DraftContact, DraftOperation, PersonalAddress, ShippingDraft, ShippingDraftInput, ShippingDraftPage } from './client';

const blankContact = (): DraftContact => ({ name: '', phone: '', address: { country: 'VN', administrativeArea: '', locality: '', addressLine: '' } });
const blankParcel = emptyParcel;
const blankInput = (): ShippingDraftInput => ({ sender: blankContact(), recipient: blankContact(), parcels: [blankParcel()] });
const number = (value: number | undefined) => value === undefined ? '—' : value.toLocaleString('vi-VN');
function message(error: unknown) {
  const code = error instanceof CustomerApiError ? error.code : '';
  return ({ RESOURCE_NOT_FOUND: 'Bản nháp không còn khả dụng trong tài khoản này.', PRECONDITION_STALE: 'Bản nháp đã thay đổi ở nơi khác. Nội dung của bạn được giữ lại; hãy tải bản mới trước khi tiếp tục.', IDEMPOTENCY_CONFLICT: 'Mã thao tác đã gắn với nội dung khác.', VALIDATION_FAILED: 'Hãy kiểm tra liên hệ, số nguyên, trọng lượng và kích thước của các kiện.', OUTCOME_UNKNOWN: 'Chưa xác định kết quả lưu. Kiểm tra kết quả trước khi thực hiện thao tác mới.', NETWORK_UNAVAILABLE: 'Không kết nối được máy chủ. Vui lòng thử lại.' } as Record<string, string>)[code] ?? 'Không thể hoàn tất yêu cầu. Vui lòng thử lại sau.';
}
function useLeaveWarning(needed: boolean) {
  const committedDestination = useRef<string | undefined>(undefined);
  const blocker = useBlocker(({ currentLocation, nextLocation }) => {
    if (committedDestination.current === nextLocation.pathname + nextLocation.search) {
      committedDestination.current = undefined;
      return false;
    }
    const samePageAnchor = currentLocation.pathname === nextLocation.pathname && currentLocation.search === nextLocation.search && currentLocation.hash !== nextLocation.hash;
    return needed && !samePageAnchor;
  });
  useEffect(() => {
    if (blocker.state !== 'blocked') return;
    if (window.confirm('Rời trang sẽ bỏ nội dung chưa lưu hoặc kết quả đang chờ xác nhận. Bạn có muốn tiếp tục?')) blocker.proceed();
    else blocker.reset();
  }, [blocker]);
  useEffect(() => {
    if (!needed) return;
    const warn = (event: BeforeUnloadEvent) => { event.preventDefault(); };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [needed]);
  // Only callers with a confirmed save/receipt may release their exact result route.
  return (destination: string) => { committedDestination.current = destination; };
}
function ContactEditor({ kind, value, change, disabled, onLookup }: { kind: 'sender' | 'recipient'; value: DraftContact; change: (v: DraftContact) => void; disabled: boolean; onLookup: (busy: boolean) => void }) {
  const title = kind === 'sender' ? 'Người gửi' : 'Người nhận';
  const [contacts, setContacts] = useState<PersonalAddress[]>(), [error, setError] = useState(''), [query, setQuery] = useState(''), [search, setSearch] = useState(''), [page, setPage] = useState(0), [hasNext, setNext] = useState(false), [revision, setRevision] = useState(0);
  useEffect(() => { let active = true; setContacts(undefined); setError(''); customerClient.listAddresses(page, query, kind === 'sender' ? 'SENDER' : 'RECIPIENT').then(result => { if (active) { setContacts(result.items); setNext(result.hasNext); } }).catch(() => { if (active) setError('Không tải được sổ địa chỉ. Bạn vẫn có thể nhập liên hệ bên dưới.'); }); return () => { active = false; }; }, [kind, page, query, revision]);
  const [findingDefault, setFindingDefault] = useState(false), [defaultMessage, setDefaultMessage] = useState('');
  const defaultSearch = useRef(false), live = useRef(true);
  useEffect(() => { live.current = true; return () => { live.current = false; }; }, []);
  function copy(contact: PersonalAddress) { change({ name: contact.contactName, phone: contact.contactPhone, address: { ...contact.address } }); setDefaultMessage(''); }
  function choose(id: string) { const contact = contacts?.find(item => item.id === id); if (contact) copy(contact); }
  async function applyDefaultAddress() {
    if (disabled || defaultSearch.current) return;
    defaultSearch.current = true; setFindingDefault(true); onLookup(true); setDefaultMessage('');
    try {
      // The existing self-owned list is updatedAt-sorted: default can be on a later page.
      for (let index = 0; live.current; index++) {
        const result = await customerClient.listAddresses(index, '', kind === 'sender' ? 'SENDER' : 'RECIPIENT');
        if (!live.current) return;
        const contact = result.items.find(item => item.isDefault);
        if (contact) { copy(contact); setDefaultMessage('Đã điền địa chỉ mặc định. Bạn có thể chỉnh sửa bản sao bên dưới.'); return; }
        if (!result.hasNext) { setDefaultMessage('Chưa có địa chỉ mặc định cho loại liên hệ này. Hãy chọn liên hệ hoặc nhập mới.'); return; }
      }
    } catch { if (live.current) setDefaultMessage('Không tải được địa chỉ mặc định. Nội dung hiện tại được giữ nguyên.'); }
    finally { defaultSearch.current = false; if (live.current) { setFindingDefault(false); onLookup(false); } }
  }
  return <section className="pw-panel se-contact"><EntryHeading icon="user" title={title}><Link to="/personal/addresses">Sổ địa chỉ ↗</Link></EntryHeading><fieldset disabled={disabled || findingDefault} className="se-card-body">
    <button type="button" className="sd-link se-default-contact" onClick={() => { void applyDefaultAddress(); }}>Dùng địa chỉ mặc định</button>{findingDefault && <p role="status">Đang tìm địa chỉ mặc định…</p>}{defaultMessage && <p role="status" className="se-hint">{defaultMessage}</p>}<div className="se-address-picker"><label htmlFor={kind + '-book'}>Chọn từ sổ địa chỉ</label>{error ? <p role="alert">{error}<button type="button" className="sd-link" onClick={() => setRevision(v => v + 1)}>Tải lại</button></p> : contacts ? <><select id={kind + '-book'} value="" onChange={e => choose(e.target.value)}><option value="">{contacts.length ? 'Chọn liên hệ đã lưu' : 'Nhập liên hệ mới bên dưới'}</option>{contacts.map(item => <option key={item.id} value={item.id}>{item.label ?? item.contactName} · {item.contactPhone}{item.isDefault ? ' · Mặc định' : ''}</option>)}</select><details className="se-address-search"><summary>Tìm trong sổ địa chỉ</summary><div className="sd-picker-search"><input aria-label={'Tìm trong sổ ' + title.toLowerCase()} maxLength={160} value={search} onChange={e => setSearch(e.target.value)} placeholder="Tên, số điện thoại…" /><button type="button" className="pw-secondary" onClick={() => { setPage(0); setQuery(search.trim()); }}>Tìm</button></div><div className="sd-picker-pages"><button type="button" disabled={page === 0} onClick={() => setPage(v => v - 1)}>Trước</button><span>Trang {page + 1}</span><button type="button" disabled={!hasNext} onClick={() => setPage(v => v + 1)}>Sau</button></div></details></> : <p role="status">Đang tải sổ địa chỉ…</p>}</div>
    <ContactFields kind={kind} value={value} change={change} />
    <p className="se-hint">Liên hệ tự nhập, chưa xác minh vùng phục vụ.</p>
  </fieldset></section>;
}

type SaveIntent = 'draft' | 'quote';
export function ShippingDraftEditor() {
  const [params] = useSearchParams(), id = params.get('draft');
  const location = useLocation(); let preparation: PreparationSeed | undefined, invalidPreparation = false;
  if (location.state && typeof location.state === 'object' && Object.hasOwn(location.state, 'shippingPreparation')) {
    try { preparation = preparationSeed(location.state.shippingPreparation); } catch { invalidPreparation = true; }
  }
  const senderId = params.get('senderAddressId'), recipientId = params.get('recipientAddressId');
  const selectionError = invalidPreparation || !!preparation && !!(id || senderId || recipientId) || ['senderAddressId', 'recipientAddressId'].some(key => params.getAll(key).length > 1) || !!id && !!(senderId || recipientId);
  return <ShippingEntry key={params.toString() + location.key} id={id} senderId={senderId} recipientId={recipientId} selectionError={selectionError} preparation={preparation} />;
}
function ShippingEntry({ id, senderId, recipientId, selectionError, preparation }: { id: string | null; senderId: string | null; recipientId: string | null; selectionError: boolean; preparation?: PreparationSeed }) {
  const [original, setOriginal] = useState<ShippingDraft>(), [input, setInput] = useState<ShippingDraftInput>(() => preparation ? { ...blankInput(), parcels: preparation.parcels.map(p => ({ ...p, description: '', quantity: 1 })) } : blankInput()), [loaded, setLoaded] = useState(!id && !senderId && !recipientId && !selectionError), [loadError, setLoadError] = useState(''), [revision, setRevision] = useState(0), [reviewDraft, setReviewDraft] = useState<ShippingDraft>();
  const [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState(''), [senderLookup, setSenderLookup] = useState(false), [recipientLookup, setRecipientLookup] = useState(false);
  const contactLookup = senderLookup || recipientLookup;
  const navigate = useNavigate(), pending = useRef<{ key: string; operation: DraftOperation; input: ShippingDraftInput; target?: string; intent: SaveIntent } | undefined>(undefined), running = useRef(false), mounted = useRef(true), reviewHeading = useRef<HTMLHeadingElement>(null);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; pending.current = undefined; }; }, []);
  useEffect(() => { if (!id || selectionError) return; let active = true; setLoaded(false); setLoadError(''); customerClient.readShippingDraft(id).then(draft => { if (active) { setOriginal(draft); setInput(draft.input); setLoaded(true); } }).catch(failure => { if (active) setLoadError(message(failure)); }); return () => { active = false; }; }, [id, revision, selectionError]);
  useEffect(() => {
    if (!senderId && !recipientId && !selectionError) return;
    let active = true; setLoaded(false); setLoadError('');
    if (selectionError) { setLoadError('Nguồn thông tin tạo đơn không hợp lệ. Không thay thế thông tin của bản nháp đã có.'); return; }
    const copy = async (addressId: string | null, kind: 'SENDER' | 'RECIPIENT') => {
      if (!addressId) return undefined;
      const { address } = await customerClient.readAddress(addressId);
      if (address.kind !== kind) throw new CustomerApiError('RESPONSE_INVALID');
      return { name: address.contactName, phone: address.contactPhone, address: { ...address.address } };
    };
    Promise.all([copy(senderId, 'SENDER'), copy(recipientId, 'RECIPIENT')]).then(([sender, recipient]) => {
      if (active) { setInput({ ...blankInput(), ...(sender ? { sender } : {}), ...(recipient ? { recipient } : {}) }); setLoaded(true); }
    }).catch(() => { if (active) setLoadError('Không thể dùng liên hệ đã chọn. Liên hệ có thể đã lưu trữ, thay đổi hoặc không thuộc tài khoản này.'); });
    return () => { active = false; };
  }, [senderId, recipientId, selectionError, revision]);
  const saveMessage = useRef<HTMLParagraphElement>(null);
  useEffect(() => { if (error) saveMessage.current?.focus(); }, [error]);
  useEffect(() => { reviewHeading.current?.focus(); if (reviewDraft) window.scrollTo({ top: 0, behavior: 'instant' }); }, [reviewDraft]);
  const dirty = JSON.stringify(input) !== JSON.stringify(original?.input ?? blankInput()), totals = parcelTotals(input.parcels);
  const allowCommittedNavigation = useLeaveWarning(uncertain || dirty);
  function saved(result: ShippingDraft, intent: SaveIntent) {
    if (intent === 'draft') { const destination = '/personal/drafts/' + result.id; allowCommittedNavigation(destination); navigate(destination, { replace: true }); return; }
    setOriginal(result); setInput(structuredClone(result.input)); setReviewDraft(result); setError('');
  }
  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); if (running.current || pending.current || contactLookup) return;
    const intent: SaveIntent = (event.nativeEvent as SubmitEvent).submitter?.getAttribute('value') === 'quote' ? 'quote' : 'draft';
    if (intent === 'quote' && original && !dirty) { saved(original, intent); return; }
    running.current = true; setBusy(true); setError('');
    const snapshot = structuredClone(input); if (!snapshot.reference?.trim()) delete snapshot.reference; if (!snapshot.instructions?.trim()) delete snapshot.instructions;
    const request = { key: crypto.randomUUID(), operation: original ? 'updateShippingDraft' as const : 'createShippingDraft' as const, input: snapshot, target: original?.id, intent }; pending.current = request;
    try { const result = original ? await customerClient.updateShippingDraft(original.id, snapshot, '"v' + original.version + '"', request.key) : await customerClient.createShippingDraft(snapshot, request.key); if (mounted.current && result) { pending.current = undefined; saved(result, intent); } }
    catch (failure) { if (mounted.current) { const unknown = failure instanceof CustomerApiError && (failure.code === 'OUTCOME_UNKNOWN' || failure.status >= 500); setUncertain(unknown); setError(message(failure)); if (!unknown) pending.current = undefined; } }
    finally { running.current = false; if (mounted.current) setBusy(false); }
  }
  async function resolve() {
    if (running.current || !pending.current) return; running.current = true; setBusy(true); const request = pending.current;
    try {
      const receipt = await customerClient.shippingDraftReceipt(request.operation, request.key);
      if (request.target && request.target !== receipt.targetId) throw new CustomerApiError('RESPONSE_INVALID');
      const result = request.intent === 'quote' ? await customerClient.readShippingDraft(receipt.targetId) : undefined;
      if (!mounted.current) return;
      pending.current = undefined; setUncertain(false);
      // A later committed edit must be reviewed in its authoritative detail, not quoted as the lost snapshot.
      if (result && result.version === receipt.version) saved(result, request.intent);
      else { const destination = '/personal/drafts/' + receipt.targetId; allowCommittedNavigation(destination); navigate(destination, { replace: true }); }
    } catch { if (mounted.current) setError('Chưa xác nhận được kết quả. Không gửi thao tác mới hoặc tải lại trang. Hãy kiểm tra lại.'); }
    finally { running.current = false; if (mounted.current) setBusy(false); }
  }
  if (reviewDraft) return <section className="sd-page se-entry"><div className="pw-page-heading"><div><span className="pw-eyebrow">Tạo đơn trong nước</span><h1 ref={reviewHeading} tabIndex={-1}>Xác nhận thông tin & báo giá</h1><p>Kiểm tra tuyến, cước và thông tin trước khi xác nhận đặt vận đơn.</p></div><Link className="pw-secondary" to={'/personal/drafts/' + reviewDraft.id}>Xem bản nháp đã lưu</Link></div><div className="se-review-grid"><PilotBookingPanel draft={reviewDraft} preferredRoute={preparation} onEdit={() => setReviewDraft(undefined)} /><SavedShippingSnapshot input={reviewDraft.input} /></div></section>;
  return <section className="sd-page se-entry"><div className="pw-page-heading"><div><h1 ref={reviewHeading} tabIndex={-1} aria-label={id || original ? undefined : "Tạo đơn"}>{id || original ? 'Tiếp tục bản nháp' : 'Tạo đơn gửi'}</h1></div><Link className="pw-secondary" to="/personal/shipments?tab=drafts">Danh sách bản nháp</Link></div>
    {loadError ? <div className="cp-notice cp-error"><p role="alert">{loadError}</p><button onClick={() => setRevision(v => v + 1)}>Tải lại bản nháp</button></div> : !loaded ? <p role="status">Đang tải bản nháp…</p> : <form onSubmit={event => { void save(event); }}>
      {error && <p role="alert" tabIndex={-1} ref={saveMessage} className="cp-notice cp-error">{error}</p>}{uncertain && <button type="button" className="pw-secondary" disabled={busy || contactLookup} onClick={() => { void resolve(); }}>Kiểm tra kết quả lưu</button>}
      <div className="se-columns se-compose"><div className="se-column"><ContactEditor onLookup={setSenderLookup} kind="sender" value={input.sender} disabled={busy || uncertain || contactLookup} change={sender => setInput(v => ({ ...v, sender }))} /><ContactEditor onLookup={setRecipientLookup} kind="recipient" value={input.recipient} disabled={busy || uncertain || contactLookup} change={recipient => setInput(v => ({ ...v, recipient }))} />
        <ParcelFields parcels={input.parcels} disabled={busy || uncertain || contactLookup} change={parcels => setInput(v => ({ ...v, parcels }))} />
        <NotesFields input={input} disabled={busy || uncertain || contactLookup} change={patch => setInput(v => ({ ...v, ...patch }))} />
      </div>
      <aside className="se-column se-summary" aria-label="Tóm tắt đơn gửi">
        <EntryToolbar /><ServiceFacts /><PaymentFacts />
      </aside></div>
      <div className="se-action-bar"><dl aria-label="Tổng kết khai báo"><div><dt>Số kiện / trọng lượng</dt><dd>{totals.parcels} kiện · {number(totals.weightGrams)} g</dd></div><div><dt>Tổng cước</dt><dd className="se-fee-pending">Chưa có báo giá</dd></div></dl><div className="se-actions"><button className="se-reset" type="button" disabled={busy || uncertain || contactLookup} onClick={() => { if (!dirty || window.confirm('Làm mới sẽ bỏ nội dung chưa lưu. Tiếp tục?')) { setInput(structuredClone(original?.input ?? blankInput())); setError(''); } }}>Làm mới</button><button className="pw-secondary" name="intent" value="draft" type="submit" disabled={busy || uncertain || contactLookup}>Lưu bản nháp</button><button className="pw-primary" name="intent" value="quote" type="submit" disabled={busy || uncertain || contactLookup}>{busy ? 'Đang lưu…' : 'Tiếp tục báo giá →'}</button></div></div>
      {original && !uncertain && <button type="button" className="sd-link se-reload" disabled={busy || contactLookup} onClick={() => { if (window.confirm('Bỏ nội dung chưa lưu và tải phiên bản mới nhất?')) { setReviewDraft(undefined); if (!id) navigate('/personal/create?draft=' + original.id, { replace: true }); else setRevision(v => v + 1); } }}>Tải bản mới nhất</button>}
    </form>}
  </section>;
}

export function ShippingDraftList() {
  const [data, setData] = useState<ShippingDraftPage>(), [error, setError] = useState(''), [loading, setLoading] = useState(true), [page, setPage] = useState(0), [search, setSearch] = useState(''), [query, setQuery] = useState(''), [revision, setRevision] = useState(0);
  useEffect(() => { let active = true; setLoading(true); setError(''); customerClient.listShippingDrafts(page, query).then(v => { if (active) setData(v); }).catch(e => { if (active) setError(message(e)); }).finally(() => { if (active) setLoading(false); }); return () => { active = false; }; }, [page, query, revision]);
  return <section className="sd-page"><div className="pw-page-heading"><div><span className="pw-eyebrow">Quản lý gửi hàng</span><h1 tabIndex={-1}>Đơn nháp</h1><p>Tìm và tiếp tục chỉnh sửa các đơn đã lưu.</p></div><Link className="pw-primary" to="/personal/create">+ Tạo bản nháp</Link></div><form className="pw-panel sd-search" onSubmit={e => { e.preventDefault(); setPage(0); setQuery(search.trim()); }}><label htmlFor="draft-search">Tìm mã tham chiếu / tên liên hệ</label><input id="draft-search" maxLength={160} value={search} onChange={e => setSearch(e.target.value)} /><button className="pw-secondary">Tìm bản nháp</button></form>
    {loading ? <p role="status">Đang tải bản nháp…</p> : error ? <div className="cp-notice cp-error"><p role="alert">{error}</p><button onClick={() => setRevision(v => v + 1)}>Tải lại danh sách</button></div> : data && <>{!data.items.length ? <div className="pw-panel ab-empty"><h2>{query ? 'Không tìm thấy bản nháp phù hợp' : 'Bạn chưa có bản nháp'}</h2><p>Lưu thông tin người gửi, người nhận và kiện hàng để tiếp tục sau.</p></div> : <div className="pc-list"><div className="pc-draft-head"><span>Tham chiếu</span><span>Người gửi → người nhận</span><span>Kiện và ngày cập nhật</span><span>Thao tác</span></div><div className="sd-draft-list">{data.items.map(d => <article className="pw-panel" key={d.id}><h2>{d.input.reference ?? 'Bản nháp gửi hàng'}</h2><p>{d.input.sender.name} → {d.input.recipient.name}</p><p>{d.input.parcels.length} kiện · Cập nhật {new Date(d.updatedAt).toLocaleString('vi-VN')}</p><Link className="pw-text-link" to={'/personal/drafts/' + d.id}>Xem bản nháp →</Link></article>)}</div></div>}<nav className="ab-pagination" aria-label="Phân trang bản nháp"><button className="pw-secondary" disabled={page === 0} onClick={() => setPage(v => v - 1)}>Trang trước</button><span>Trang {page + 1}</span><button className="pw-secondary" disabled={!data.hasNext} onClick={() => setPage(v => v + 1)}>Trang sau</button></nav></>}
  </section>;
}

export function ShippingDraftDetail() {
  const { id = '' } = useParams(), [data, setData] = useState<ShippingDraft>(), [error, setError] = useState(''), [revision, setRevision] = useState(0), [tab, setTab] = useState(0), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false);
  const pending = useRef<string | undefined>(undefined), running = useRef(false), mounted = useRef(true), navigate = useNavigate();
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  useEffect(() => { let active = true; setData(undefined); setError(''); customerClient.readShippingDraft(id).then(v => { if (active) setData(v); }).catch(e => { if (active) setError(message(e)); }); return () => { active = false; }; }, [id, revision]);
  const allowCommittedNavigation = useLeaveWarning(uncertain);
  async function archive() { if (!data || running.current || pending.current || !window.confirm('Lưu trữ bản nháp này? Lịch sử vẫn được bảo toàn.')) return; running.current = true; setBusy(true); const key = crypto.randomUUID(); pending.current = key; try { await customerClient.archiveShippingDraft(id, '"v' + data.version + '"', key); if (mounted.current) { const destination = '/personal/shipments?tab=drafts'; allowCommittedNavigation(destination); navigate(destination, { replace: true }); } } catch (failure) { if (mounted.current) { const unknown = failure instanceof CustomerApiError && (failure.code === 'OUTCOME_UNKNOWN' || failure.status >= 500); setUncertain(unknown); if (!unknown) pending.current = undefined; setError(message(failure)); } } finally { running.current = false; if (mounted.current) setBusy(false); } }
  async function resolve() { if (!pending.current || running.current) return; running.current = true; setBusy(true); try { const r = await customerClient.shippingDraftReceipt('archiveShippingDraft', pending.current); if (r.targetId !== id) throw new CustomerApiError('RESPONSE_INVALID'); if (mounted.current) { const destination = '/personal/shipments?tab=drafts'; allowCommittedNavigation(destination); navigate(destination, { replace: true }); } } catch { if (mounted.current) setError('Chưa xác nhận được kết quả lưu trữ. Hãy kiểm tra lại, không gửi thao tác mới.'); } finally { running.current = false; if (mounted.current) setBusy(false); } }
  const tabs = ['Tổng quan', 'Kiện hàng', 'Hành trình', 'Lấy hàng & Giao hàng', 'Cước & COD', 'Chứng từ', 'Yêu cầu & Hỗ trợ', 'Lịch sử'];
  return <section className="sd-page"><div className="pw-page-heading"><div><span className="pw-eyebrow">Chuẩn bị gửi hàng</span><h1 tabIndex={-1}>Chi tiết bản nháp</h1></div><Link className="pw-secondary" to="/personal/shipments?tab=drafts">Về danh sách</Link></div>{error && <p className="cp-notice cp-error" role="alert">{error}</p>}{uncertain && <button className="pw-secondary" disabled={busy} onClick={() => { void resolve(); }}>Kiểm tra kết quả lưu trữ</button>}
    {!data ? error ? <button onClick={() => setRevision(v => v + 1)}>Tải lại bản nháp</button> : <p role="status">Đang tải bản nháp…</p> : <><div className="pc-pair"><PilotBookingPanel key={`${data.id}:${data.version}`} draft={data} />
      <aside className="pc-card"><h2>Đơn nháp</h2>
        <div className="pc-row"><span>Cập nhật</span>{new Date(data.updatedAt).toLocaleString('vi-VN')}</div>
        <div className="pc-row"><span>Người gửi</span>{data.input.sender.name}</div>
        <div className="pc-row"><span>Người nhận</span>{data.input.recipient.name}</div>
        <div className="pc-row"><span>Số kiện</span>{data.input.parcels.length}</div>
        <div className="sd-detail-actions"><span className="pw-tag">Bản nháp · v{data.version}</span>{!uncertain && <Link className="pw-primary" to={'/personal/create?draft=' + data.id}>Tiếp tục chỉnh sửa</Link>}<button className="pw-secondary" disabled={busy || uncertain} onClick={() => { void archive(); }}>Lưu trữ bản nháp</button></div></aside></div><div className="sd-tabs" role="tablist" aria-label="Nội dung bản nháp">{tabs.map((name, i) => <button key={name} id={'draft-tab-' + i} role="tab" aria-selected={tab === i} tabIndex={tab === i ? 0 : -1} aria-controls="draft-panel" onClick={() => setTab(i)} onKeyDown={event => {
        if (!['ArrowRight', 'ArrowLeft', 'Home', 'End'].includes(event.key)) return;
        event.preventDefault();
        const next = event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length - 1 : (i + (event.key === 'ArrowRight' ? 1 : -1) + tabs.length) % tabs.length;
        setTab(next);
        document.getElementById('draft-tab-' + next)?.focus();
      }}>{name}</button>)}</div><section id="draft-panel" role="tabpanel" tabIndex={0} aria-labelledby={'draft-tab-' + tab} className="pw-panel sd-detail">
      {tab === 0 ? <><h2>{data.input.reference ?? 'Thông tin chuẩn bị'}</h2><div className="pc-contacts">{(['sender', 'recipient'] as const).map((kind, i) => <div className="sd-contact-summary" key={kind}><h3>{i === 0 ? 'Người gửi' : 'Người nhận'} · Chưa xác minh</h3><p>{data.input[kind].name} · {data.input[kind].phone}</p><address>{data.input[kind].address.addressLine}, {data.input[kind].address.locality}, {data.input[kind].address.administrativeArea}</address></div>)}</div>{data.input.instructions && <p>Ghi chú: {data.input.instructions}</p>}</> : tab === 1 ? <><h2>Kiện hàng đã khai báo</h2>{data.input.parcels.map((p, i) => <div className="sd-parcel" key={i}><h3>Kiện {i + 1}: {p.description}</h3><p>Số lượng {p.quantity} · {p.weightGrams} g · {p.lengthMm} × {p.widthMm} × {p.heightMm} mm</p><p>Giá trị khai báo: {p.declaredValueVnd.toLocaleString('vi-VN')} VND</p></div>)}</> : tab === 7 ? <><h2>Thông tin phiên bản hiện tại</h2><p>Tạo: {new Date(data.createdAt).toLocaleString('vi-VN')}</p><p>Cập nhật: {new Date(data.updatedAt).toLocaleString('vi-VN')} · Phiên bản {data.version}</p><p>Lịch sử audit được bảo toàn ở Backend; chưa có API công khai dòng thời gian audit.</p></> : <><h2>{tabs[tab]} chưa khả dụng cho bản nháp</h2><p>{tab === 4 ? 'Chưa có báo giá, nghĩa vụ cước hoặc giao dịch thu tiền. COD chưa được kích hoạt.' : tab === 5 ? 'Bản nháp chưa được booking hợp lệ nên không phát hành nhãn hay chứng từ chính thức.' : 'Chưa có nguồn nghiệp vụ được ủy quyền cho nội dung này. Bản nháp không tạo sự kiện vận hành hoặc kết quả xử lý.'}</p></>}
    </section></>}
  </section>;
}

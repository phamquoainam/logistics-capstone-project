import { TicketDeadlines } from './TicketDeadlines';
import { SupportDesk } from './SupportDesk';
import { errorText, useProtectCommand } from './support-command';
import { useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { CustomerApiError, customerClient } from './client';
import type { PilotShipmentPage } from './client';
import { staffSupportPath, ticketCategories, ticketStates } from './support-ticket-data';
import type { SupportCreate, SupportDetail, SupportOperation, SupportPage, TicketCategory } from './support-ticket-data';

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const date = (value: string) => new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'short', timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(value));
type Pending = { operation: SupportOperation; key: string; id?: string; version?: number; input?: SupportCreate; message: string };
function useCustomerCommand(saved: (value: SupportDetail) => void) {
  const pending = useRef<Pending | undefined>(undefined), running = useRef(false), mounted = useRef(true);
  const [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState('');
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  useProtectCommand(busy || uncertain);
  async function submit(command: Omit<Pending, 'key'>) {
    if (running.current || pending.current) return; running.current = true; setBusy(true); setError('');
    const original = { ...command, key: crypto.randomUUID() }; pending.current = original;
    try { const result = original.operation === 'CREATE' ? await customerClient.createSupportTicket(original.input!, original.key) : await customerClient.commandSupportTicket(original.id!, original.operation, original.message, original.version!, original.key); pending.current = undefined; if (mounted.current) saved(result); }
    catch (e) { if (!mounted.current) return; if (e instanceof CustomerApiError && (e.code === 'OUTCOME_UNKNOWN' || e.status === 503 && e.code !== 'SUPPORT_DISABLED')) setUncertain(true); else pending.current = undefined; setError(errorText(e)); }
    finally { running.current = false; if (mounted.current) setBusy(false); }
  }
  async function resolve() {
    const original = pending.current; if (!original || running.current) return; running.current = true; setBusy(true);
    try { const receipt = await customerClient.readSupportReceipt(original.operation, original.key); if (original.id && receipt.targetId !== original.id || original.version && receipt.version !== original.version + 1) throw new CustomerApiError('RESPONSE_INVALID'); const result = await customerClient.readSupportTicket(receipt.targetId); if (result.ticket.version < receipt.version) throw new CustomerApiError('RESPONSE_INVALID'); pending.current = undefined; if (mounted.current) { setUncertain(false); setError(''); saved(result); } }
    catch { if (mounted.current) setError('Kết quả vẫn chưa xác định. Chưa tạo thao tác thay thế; hãy kiểm tra lại sau.'); }
    finally { running.current = false; if (mounted.current) setBusy(false); }
  }
  return { busy, uncertain, error, submit, resolve };
}
function CommandFeedback({ action }: { action: ReturnType<typeof useCustomerCommand> }) { return <>{action.error && <p role="alert" className="cp-notice cp-error">{action.error}</p>}{action.uncertain && <button className="pw-primary" disabled={action.busy} onClick={() => { void action.resolve(); }}>Kiểm tra kết quả gửi</button>}</>; }
function ShipmentSelector({ value, change, disabled }: { value: string; change: (id: string) => void; disabled: boolean }) {
  const [source, setSource] = useState<PilotShipmentPage>(), [failed, setFailed] = useState(false), [page, setPage] = useState(0), [revision, setRevision] = useState(0);
  useEffect(() => { let active = true; customerClient.listPilotShipments(page).then(v => { if (active) { setSource(v); setFailed(false); } }).catch(() => { if (active) { setSource(undefined); setFailed(true); } }); return () => { active = false; }; }, [page, revision]);
  return <div className="su-shipment-choice">{failed ? <><p role="alert">Không tải được vận đơn của bạn.</p><button type="button" onClick={() => setRevision(v => v + 1)}>Tải lại vận đơn</button></> : !source || source.page !== page ? <p role="status">Đang tải vận đơn…</p> : <><label htmlFor="support-shipment">Vận đơn liên quan</label><select id="support-shipment" required disabled={disabled} value={value} onChange={event => change(event.target.value)}><option value="">Chọn vận đơn trên trang này</option>{source.items.map(item => <option key={item.shipment.id} value={item.shipment.id}>{item.shipment.code}</option>)}</select><div className="sa-links"><button type="button" disabled={disabled || !page} onClick={() => { change(''); setPage(p => p - 1); }}>Trang trước</button><span>Trang {page + 1}</span><button type="button" disabled={disabled || !source.hasNext} onClick={() => { change(''); setPage(p => p + 1); }}>Trang sau</button></div>{!source.items.length && <p>Chưa có vận đơn trên trang này. Bạn có thể gửi hỗ trợ chung về tài khoản.</p>}</>}</div>;
}
function CreateTicket({ saved, cancel, shipmentContext }: { saved: (v: SupportDetail) => void; cancel: () => void; shipmentContext?: string }) {
  const [kind, setKind] = useState<'GENERAL' | 'SHIPMENT'>(shipmentContext ? 'SHIPMENT' : 'GENERAL'), [shipment, setShipment] = useState(shipmentContext ?? ''), [category, setCategory] = useState<TicketCategory>(shipmentContext ? 'SHIPMENT_TRACE' : 'ACCOUNT_HELP'), [subject, setSubject] = useState(''), [message, setMessage] = useState('');
  const [contextCode, setContextCode] = useState(''), [contextError, setContextError] = useState(false);
  const action = useCustomerCommand(saved);
  useEffect(() => { if (!shipmentContext) return; let active = true; customerClient.readPilotShipment(shipmentContext).then(v => { if (active) setContextCode(v.shipment.code); }).catch(() => { if (active) setContextError(true); }); return () => { active = false; }; }, [shipmentContext]);
  return <div className="pc-pair"><section className="pw-panel su-create"><div className="pw-page-heading"><h2>Tạo yêu cầu hỗ trợ</h2><button className="pw-secondary" disabled={action.busy || action.uncertain} onClick={cancel}>Hủy soạn</button></div>
    <form onSubmit={event => { event.preventDefault(); void action.submit({ operation: 'CREATE', input: { kind, ...(kind === 'SHIPMENT' ? { shipmentId: shipment } : {}), category, subject, message }, message }); }}><fieldset disabled={action.busy || action.uncertain}>
      <label htmlFor="support-kind">Phạm vi yêu cầu</label><select id="support-kind" value={kind} disabled={!!shipmentContext} onChange={event => { const k = event.target.value as 'GENERAL' | 'SHIPMENT'; setKind(k); if (k === 'GENERAL' && category === 'SHIPMENT_TRACE') setCategory('ACCOUNT_HELP'); }}><option value="GENERAL">Hỗ trợ chung</option><option value="SHIPMENT">Gắn với vận đơn</option></select>
      {kind === 'SHIPMENT' && (shipmentContext ? contextError ? <p role="alert">Không xác nhận được quyền truy cập vận đơn. Chưa thể gửi yêu cầu.</p> : <p>{contextCode || 'Đang xác nhận vận đơn…'}</p> : <ShipmentSelector value={shipment} change={setShipment} disabled={action.busy || action.uncertain} />)}
      <label htmlFor="support-category">Nhóm vấn đề</label><select id="support-category" value={category} onChange={event => setCategory(event.target.value as TicketCategory)}>{Object.entries(ticketCategories).filter(([key]) => kind === 'SHIPMENT' || key !== 'SHIPMENT_TRACE').map(([key, label]) => <option key={key} value={key}>{label}</option>)}</select>
      <label htmlFor="support-subject">Tiêu đề</label><input id="support-subject" required maxLength={160} value={subject} onChange={event => setSubject(event.target.value)} />
      <label htmlFor="support-message">Mô tả vấn đề</label><textarea id="support-message" required maxLength={4000} rows={5} value={message} onChange={event => setMessage(event.target.value)} aria-describedby="support-private-hint" /><small className="pc-characters">{message.length.toLocaleString('vi-VN')} / 4.000 ký tự</small><p id="support-private-hint">Không gửi mật khẩu, OTP hoặc thông tin thẻ/ngân hàng. Tệp bằng chứng chưa được hỗ trợ.</p>
    </fieldset><CommandFeedback action={action} />{!action.uncertain && <button className="pw-primary" type="submit" disabled={action.busy || !subject.trim() || !message.trim() || kind === 'SHIPMENT' && (!shipment || !!shipmentContext && (!contextCode || contextError))}>{action.busy ? 'Đang gửi…' : 'Gửi yêu cầu hỗ trợ'}</button>}</form>
  </section>
  <aside className="pc-card">
    <h2>{kind === 'SHIPMENT' ? 'Đơn liên quan' : 'Phạm vi hỗ trợ'}</h2>
    {contextCode && <p>{contextCode}</p>}
    <div className="pc-row"><span>Nhóm vấn đề</span>{ticketCategories[category]}</div>
    <p>Yêu cầu hỗ trợ được trao đổi và xử lý riêng. Chưa tiếp nhận yêu cầu bồi thường, thay đổi vận đơn hoặc tệp bằng chứng tại đây.</p>
  </aside></div>;
}
function Conversation({ data, customer = false }: { data: SupportDetail; customer?: boolean }) {
  return <><dl className="su-metadata"><div><dt>Trạng thái</dt><dd>{ticketStates[data.ticket.state]}</dd></div><div><dt>Nhóm vấn đề</dt><dd>{ticketCategories[data.ticket.category]}</dd></div><div><dt>Ngày tạo / Cập nhật</dt><dd>{date(data.ticket.createdAt)} / {date(data.ticket.updatedAt)}</dd></div><div><dt>Mức ưu tiên</dt><dd>Thông thường</dd></div><div><dt>{data.ticket.sla ? "Thời hạn hỗ trợ (giờ Việt Nam)" : "Hạn phản hồi"}</dt><dd><TicketDeadlines ticket={data.ticket} /></dd></div>{data.ticket.teamLabel && <div><dt>Bộ phận hỗ trợ</dt><dd>{data.ticket.teamLabel}</dd></div>}</dl>
    {data.ticket.shipmentId && (customer
      ? <Link to={'/personal/shipments/' + data.ticket.shipmentId}>Xem vận đơn liên quan</Link>
      : <p>Mã tham chiếu vận đơn <code className="su-code">{data.ticket.shipmentId}</code></p>)}
    <ol className="su-conversation" aria-label="Lịch sử trao đổi">{data.publicMessages.map(item => <li key={item.id} className={item.authorKind === 'SUPPORT' ? 'su-staff-message' : ''}><header><strong>{item.authorKind === 'CUSTOMER' ? 'Khách hàng' : 'Hỗ trợ ArgoPost'}</strong><time dateTime={item.createdAt}>{date(item.createdAt)}</time></header><p>{item.message}</p></li>)}</ol>
  </>;
}
function TicketDetail({ id, back }: { id: string; back: () => void }) {
  const [data, setData] = useState<SupportDetail>(), [error, setError] = useState(''), [revision, setRevision] = useState(0), [message, setMessage] = useState('');
  const action = useCustomerCommand(value => { setData(value); setMessage(''); });
  useEffect(() => { let active = true; customerClient.readSupportTicket(id).then(v => { if (active) { setData(v); setError(''); } }).catch(e => { if (active) { setData(undefined); setError(errorText(e)); } }); return () => { active = false; }; }, [id, revision]);
  return <section className="pw-panel su-detail"><div className="pw-page-heading"><h2>Chi tiết yêu cầu</h2><button className="pw-secondary" disabled={action.busy || action.uncertain} onClick={back}>Danh sách yêu cầu</button></div>{error ? <><p role="alert">{error}</p><button className="pw-secondary" onClick={() => setRevision(v => v + 1)}>Tải lại yêu cầu</button></> : !data ? <p role="status">Đang tải yêu cầu…</p> : <><span className="su-code">{data.ticket.code}</span><h3>{data.ticket.subject}</h3><div className="pc-pair"><div><CommandFeedback action={action} />
      {!!data.allowedActions.length && <form onSubmit={event => { event.preventDefault(); if (data.allowedActions.includes('REPLY')) void action.submit({ operation: 'REPLY', id, version: data.ticket.version, message }); }}><fieldset disabled={action.busy || action.uncertain}><label htmlFor="support-reply">{data.allowedActions.includes('REQUEST_REVIEW') ? 'Nội dung đề nghị xem xét lại' : 'Nội dung phản hồi'}</label><textarea id="support-reply" rows={4} required maxLength={4000} value={message} onChange={event => setMessage(event.target.value)} /><p>Không gửi mật khẩu, mã xác minh hoặc dữ liệu tài chính nhạy cảm.</p></fieldset><div className="sa-links">{!action.uncertain && data.allowedActions.includes('REPLY') && <button className="pw-primary" disabled={action.busy || !message.trim()} type="submit">Gửi phản hồi</button>}{!action.uncertain && data.allowedActions.includes('REQUEST_REVIEW') && <button type="button" className="pw-secondary" disabled={action.busy || !message.trim()} onClick={() => { void action.submit({ operation: 'REQUEST_REVIEW', id, version: data.ticket.version, message }); }}>Đề nghị xem xét lại</button>}{!action.uncertain && data.allowedActions.includes('ACKNOWLEDGE') && <button type="button" className="pw-primary" disabled={action.busy} onClick={() => { if (window.confirm('Bạn xác nhận kết quả giải quyết và đóng yêu cầu hỗ trợ này? Thao tác không xác nhận giao hàng, thanh toán hoặc bồi thường.')) void action.submit({ operation: 'ACKNOWLEDGE', id, version: data.ticket.version, message: '' }); }}>Xác nhận kết quả & Đóng yêu cầu</button>}</div></form>}
      {!data.allowedActions.length && <p>{data.ticket.state === 'CLOSED' ? 'Yêu cầu đã đóng. Lịch sử trao đổi được giữ nguyên.' : 'Yêu cầu đang chờ bộ phận hỗ trợ xem xét. Bạn chưa có thao tác phản hồi tại trạng thái này.'}</p>}
      {!action.busy && !action.uncertain && <button className="su-refresh" onClick={() => setRevision(v => v + 1)}>Cập nhật hội thoại</button>}</div><aside className="pc-card"><h2>Trao đổi</h2><Conversation data={data} customer /></aside></div>
    </>}</section>;
}
export function CustomerSupportTickets() {
  const [params, setParams] = useSearchParams(), [data, setData] = useState<SupportPage>(), [error, setError] = useState(''), [revision, setRevision] = useState(0), [loadedKey, setLoadedKey] = useState('');
  const page = /^\d{1,5}$/.test(params.get('page') ?? '') ? Number(params.get('page')) : 0, state = params.get('state') ?? '', category = params.get('category') ?? '', target = params.get('ticket'), shipment = params.get('shipment');
  const make = params.get('new') === '1';
  const filterKey = JSON.stringify([page, state, category, revision]);
  function change(values: Record<string, string | undefined>) { const next = new URLSearchParams(params); for (const [key, value] of Object.entries(values)) if (value) next.set(key, value); else next.delete(key); setParams(next); }
  useEffect(() => { if (target || make) return; let active = true; customerClient.listSupportTickets(page, state, category).then(value => { if (active) { setData(value); setError(''); setLoadedKey(filterKey); } }).catch(e => { if (active) { setData(undefined); setError(errorText(e)); setLoadedKey(filterKey); } }); return () => { active = false; }; }, [page, state, category, revision, target, make, filterKey]);
  if (target) return uuid.test(target) ? <TicketDetail key={target} id={target} back={() => change({ ticket: undefined, new: undefined, shipment: undefined })} /> : <p role="alert">Mã yêu cầu không hợp lệ.</p>;
  if (make) return shipment && !uuid.test(shipment) ? <p role="alert">Mã vận đơn không hợp lệ.</p> : <CreateTicket shipmentContext={shipment ?? undefined} cancel={() => change({ new: undefined, shipment: undefined })} saved={value => change({ ticket: value.ticket.id, new: undefined, shipment: undefined })} />;
  return <section className="pw-panel su-tickets"><div className="pw-page-heading"><h2>Yêu cầu của tôi</h2><button className="pw-primary" disabled={!!error || !data || loadedKey !== filterKey} onClick={() => change({ new: '1' })}>Tạo yêu cầu hỗ trợ</button></div><div className="su-filters" role="group" aria-label="Lọc yêu cầu"><div><label htmlFor="support-filter-state">Trạng thái</label><select id="support-filter-state" value={state} onChange={event => change({ state: event.target.value, page: undefined })}><option value="">Tất cả trạng thái</option>{Object.entries(ticketStates).map(([key, title]) => <option value={key} key={key}>{title}</option>)}</select></div><div><label htmlFor="support-filter-category">Nhóm vấn đề</label><select id="support-filter-category" value={category} onChange={event => change({ category: event.target.value, page: undefined })}><option value="">Tất cả nhóm</option>{Object.entries(ticketCategories).map(([key, title]) => <option value={key} key={key}>{title}</option>)}</select></div></div>
    {loadedKey !== filterKey ? <p role="status">Đang tải yêu cầu…</p> : error ? <p role="alert">{error}</p> : !data ? <p role="status">Đang tải yêu cầu…</p> : !data.items.length ? <p>Chưa có yêu cầu phù hợp với bộ lọc.</p> : <ul className="su-ticket-list pc-ticket-list">{data.items.map(ticket => <li key={ticket.id}><button type="button" onClick={() => change({ ticket: ticket.id })}><span className="su-code">{ticket.code}</span><strong>{ticket.subject}</strong><span>{ticketCategories[ticket.category]}</span><span>{date(ticket.updatedAt)}</span><TicketDeadlines ticket={ticket} compact /></button><span className={'su-state su-' + ticket.state.toLowerCase()}>{ticketStates[ticket.state]}</span></li>)}</ul>}
    <nav className="sa-links pc-ticket-pages" aria-label="Phân trang yêu cầu"><button className="pw-secondary" onClick={() => setRevision(v => v + 1)}>Làm mới danh sách</button><button className="pw-secondary" disabled={!page} onClick={() => change({ page: String(page - 1) })}>Trang trước</button><span>Trang {page + 1}</span><button className="pw-secondary" disabled={loadedKey !== filterKey || !!error || !data?.hasNext} onClick={() => change({ page: String(page + 1) })}>Trang sau</button></nav>
  </section>;
}

/** Bounded staff workbench, no self-grant or arbitrary state editor. Backend rechecks every command. */
export function SupportWorkbench() {
  const [params] = useSearchParams();
  const destination = staffSupportPath(params);
  // A document navigation starts the Staff portal with its own session.
  useEffect(() => { window.location.replace(destination); }, [destination]);
  return null;
}
export function PersonalSupportWorkbench({ subject }: { subject: { accountId: string } }) {
  return <SupportDesk key={subject.accountId} account={subject.accountId} organization={null} />;
}

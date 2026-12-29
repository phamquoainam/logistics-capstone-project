import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { CustomerApiError } from './client';
import { staffClient } from './staff-client';
import { errorText, useProtectCommand } from './support-command';
import { ticketCategories, ticketStates, type SupportDetail, type SupportSummary } from './support-ticket-data';
import { organizationTicketCategories, type OrganizationTicket, type OrganizationTicketDetail } from './organization-support-data';
import { shipmentDate } from './shipment-management';
import { TicketDeadlines } from './TicketDeadlines';
import { StaffClaimIntakes } from './StaffClaimIntakes';
import './organization-support.css';
import './support-desk.css';

type Ticket = SupportSummary | OrganizationTicket;
type Case = { ticket: Ticket; publicMessages: SupportDetail['publicMessages'] | OrganizationTicketDetail['publicMessages']; allowedActions: string[] };
type Inbox = Awaited<ReturnType<typeof staffClient.supportInbox>>;
type Query = Parameters<typeof staffClient.supportInbox>[2];
type Command = { ticket: Ticket; action: string; message: string; key: string };
const titles: Record<string, string> = {
  overview: 'Tổng quan hỗ trợ', mine: 'Hồ sơ của tôi', shipment: 'Tra cứu vận đơn',
  sla: 'Hạn xử lý', resolved: 'Hồ sơ đã giải quyết', claims: 'Khiếu nại theo vận đơn',
};
const labels: Record<string, string> = {
  START: 'Bắt đầu xử lý', REPLY: 'Gửi phản hồi CSKH', REQUEST_INFORMATION: 'Yêu cầu bổ sung',
  RESOLVE: 'Gửi kết quả giải quyết', REOPEN: 'Chấp nhận xem xét lại',
};
const confirms: Record<string, string> = { ASSIGN: 'Phân công hồ sơ', RESOLVE: 'Giải quyết yêu cầu', REOPEN: 'Mở lại hồ sơ' };
const categories: Record<string, string> = organizationTicketCategories;
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const codeFormat = /^(?:AP-(?:OS)?T-)?[0-9a-f]{4,32}$/i;

function dialogLabel(action: string) {
  if (action === 'ASSIGN') return 'Xác nhận phân công';
  return action === 'REOPEN' ? 'Xác nhận mở lại' : 'Gửi kết quả';
}

function Confirm({ command, cancel, accept }: { command: Command; cancel(): void; accept(): void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => { const element = dialog.current!; element.showModal(); return () => element.close(); }, []);
  return <dialog ref={dialog} aria-labelledby="sd-confirm" onCancel={cancel}>
    <h2 id="sd-confirm">{confirms[command.action]}</h2>
    <strong>{command.ticket.subject}</strong><small>{command.ticket.code}</small>
    {command.action === 'ASSIGN' ? <p>Bạn sẽ phụ trách hồ sơ này. Hệ thống kiểm tra lại quyền xử lý khi bạn xác nhận.</p>
      : <><h3>Phản hồi công khai</h3><p className="sd-preview">{command.message}</p>
        <p>{command.action === 'REOPEN' ? 'Lịch sử xử lý trước đó được giữ nguyên.' : 'Khách hàng có thể xác nhận đóng hoặc đề nghị xem xét lại.'}</p></>}
    <div className="sd-actions"><button onClick={cancel}>Quay lại</button>
      <button className="sd-primary" onClick={accept}>{dialogLabel(command.action)}</button></div>
  </dialog>;
}

function Deadline({ ticket }: { ticket: Ticket }) {
  const s = ticket.sla;
  if (!s) return <small>Chưa công bố</small>;
  const late = s.firstRespondedAt ? s.resolutionStatus === 'BREACHED' : s.responseStatus === 'BREACHED';
  return <span className={late ? 'sd-late' : ''}><TicketDeadlines ticket={ticket} compact /></span>;
}

function stateLabel(ticket: Ticket) {
  return <span className={'sd-state sd-' + ticket.state}>{ticketStates[ticket.state]}</span>;
}

function Overview({ organization, children }: { organization: string | null; children: ReactNode }) {
  const [counts, setCounts] = useState<(Inbox | null)[]>();
  useEffect(() => {
    let live = true;
    const queries: Query[] = [{ box: 'MINE', state: 'OPEN' }, { box: 'UNASSIGNED' }, { box: 'MINE', state: 'REVIEW' }, { box: 'MINE', deadline: 'OVERDUE' }];
    void Promise.all(queries.map(q => staffClient.supportInbox(organization, 0, q).catch(() => null)))
      .then(results => { if (live) setCounts(results); });
    return () => { live = false; };
  }, [organization]);
  const scope = organization ? 'organization=' + organization : 'scope=personal';
  return <><div className="sd-panel sd-metrics">
    {['Chưa giải quyết của tôi', 'Chưa phân công', 'Đề nghị xem xét lại', 'Quá hạn của tôi'].map((label, i) =>
      <Link key={label} to={'?' + scope + '&view=' + ['mine&state=OPEN', 'inbox', 'mine&state=REVIEW', 'sla&deadline=OVERDUE'][i]}>
        <small>{label}</small><strong>{counts ? counts[i]?.total ?? 'Không khả dụng' : '…'}</strong>
      </Link>)}
  </div>
  <div className="sd-overview">
    {children}
    <section className="sd-panel sd-priority"><h2>Cần ưu tiên</h2>
      {!counts ? <p>Đang tải…</p> : !counts[3] || !counts[2] ? <p>Chưa có đủ dữ liệu hạn xử lý.</p>
        : counts[3].total + counts[2].total === 0 ? <p>Chưa có hồ sơ quá hạn hoặc đề nghị xem xét lại.</p>
        : [...counts[3].items, ...counts[2].items].slice(0, 5).map(t =>
          <Link key={t.id} to={'?' + scope + '&view=mine&box=MINE&case=' + t.id}>
            <strong>{t.subject}</strong>
            {t.state === 'RESOLVED' ? <small>Đề nghị xem xét lại</small> : <Deadline ticket={t} />}
          </Link>)}
      <Link className="sd-primary" to={'?' + scope + '&view=sla'}>Xem hạn xử lý →</Link>
    </section>
  </div></>;
}

export function SupportDesk({ account, organization }: { account: string; organization: string | null }) {
  const [params, setParams] = useSearchParams();
  const target = params.get('case') ?? '';
  const view = params.get('view') || 'inbox';
  const page = /^(0|[1-9]\d{0,5})$/.test(params.get('page') ?? '') ? Number(params.get('page')) : 0;
  const mine = view !== 'inbox' || params.get('box') === 'MINE';
  const state = params.get('state') || (view === 'resolved' ? 'RESOLVED' : '');
  const category = params.get('category') ?? '';
  const deadline = params.get('deadline') || (view === 'sla' ? 'PUBLISHED' : '');
  const code = params.get('code') ?? '', shipment = params.get('shipmentId') ?? '';
  const [revision, setRevision] = useState(0);
  const [inboxRevision, refreshInbox] = useState(0);
  const [read, setRead] = useState<{ key: string; result?: Inbox; error?: string }>();
  const [detail, setDetail] = useState<{ key: string; data?: Case; error?: string }>();
  const [draft, setDraft] = useState({ target, text: '' });
  const message = draft.target === target ? draft.text : '';
  const setMessage = (text: string) => setDraft({ target, text });
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [unknown, setUnknown] = useState(false);
  const [confirmed, setConfirmed] = useState<number>();
  const [confirm, setConfirm] = useState<Command>();
  const [claimTarget, setClaimTarget] = useState('');
  const claims = claimTarget === target && !!target;
  const pending = useRef<Command | null>(null), running = useRef(false);
  const locked = busy || unknown;
  useProtectCommand(locked);
  const key = JSON.stringify([target, revision]);
  const listKey = JSON.stringify([view, mine, page, state, category, code, shipment, deadline, revision, inboxRevision]);
  const showList = !target || params.has('box');
  const inbox = showList && read?.key === listKey ? read.result : undefined;
  const data = target && detail?.key === key ? detail.data : undefined;
  const title = Object.hasOwn(titles, view) ? titles[view] : (organization ? 'Hỗ trợ doanh nghiệp' : 'Xử lý hỗ trợ');
  const current = useRef(true);
  useEffect(() => { current.current = true; return () => { current.current = false; }; }, []);
  useEffect(() => {
    if (!showList) return;
    let live = true;
    const filters: Query = { linked: view === 'claims' ? 'CLAIM' : view === 'shipment' ? 'SHIPMENT' : undefined,
      box: mine ? 'MINE' : 'UNASSIGNED', state, category, deadline, code, shipmentId: shipment };
    void staffClient.supportInbox(organization, page, filters)
      .then(result => { if (live) setRead({ key: listKey, result }); })
      .catch(e => { if (live) setRead({ key: listKey, error: errorText(e) }); });
    return () => { live = false; };
  }, [showList, organization, view, listKey, page, mine, state, category, code, shipment, deadline]);
  useEffect(() => {
    if (!target) return;
    let live = true;
    const request = organization ? staffClient.organizationSupportCase(organization, target).then(v => ({ ticket: v, publicMessages: v.publicMessages, allowedActions: v.allowedActions })) : staffClient.readSupportCase(target);
    void request.then(data => { if (live) setDetail({ key, data }); })
      .catch(e => { if (live) setDetail({ key, error: errorText(e) }); });
    return () => { live = false; };
  }, [key, organization, target]);

  function navigate(changes: Record<string, string>) {
    if (locked) return;
    setError(''); setConfirmed(undefined); setMessage(''); setClaimTarget('');
    const next = new URLSearchParams(params);
    for (const [name, value] of Object.entries({ page: '', case: '', ...changes })) {
      if (value) next.set(name, value); else next.delete(name);
    }
    setDetail(undefined); setParams(next);
  }
  function open(id: string) { navigate({ case: id, box: 'MINE', page: String(page) }); }
  function completed(saved: Command, receipt?: number) {
    pending.current = null; setUnknown(false); setMessage(''); setError(''); setConfirmed(receipt);
    if (target !== saved.ticket.id) {
      const next = new URLSearchParams(params);
      next.set('box', 'MINE'); next.set('case', saved.ticket.id); next.delete('page');
      setParams(next);
    }
    setRevision(v => v + 1);
  }
  async function send(saved: Command) {
    if (running.current || pending.current && pending.current !== saved) return;
    running.current = true; pending.current = saved; setBusy(true); setConfirm(undefined); setError(''); setConfirmed(undefined);
    const { ticket: { id, version }, action, key: operationKey, message: value } = saved;
    try {
      if (action === 'ASSIGN') {
        if (organization) await staffClient.assignOrganizationSupportCase(organization, id, account, version, operationKey);
        else await staffClient.assignSupportCase(id, account, version, operationKey);
        if (current.current) completed(saved);
      } else {
        const response = organization ? await staffClient.commandOrganizationSupportCase(organization, id, action, value, version, operationKey)
          : await staffClient.transitionSupportCase(id, action, value, version, operationKey);
        if (current.current) {
          const updated = 'ticket' in response ? response : { ticket: response, publicMessages: response.publicMessages, allowedActions: response.allowedActions };
          setDetail({ key, data: updated }); pending.current = null; setUnknown(false); setMessage('');
          refreshInbox(v => v + 1);
        }
      }
    } catch (e) {
      if (!current.current) return;
      if (unknown || e instanceof CustomerApiError && (e.code === 'OUTCOME_UNKNOWN' || e.status === 503 && e.code !== 'SUPPORT_DISABLED')) setUnknown(true);
      else pending.current = null;
      if (e instanceof CustomerApiError && [401, 403, 404].includes(e.status ?? 0)) { setDetail(undefined); setRead(undefined); }
      setError(errorText(e));
    } finally { running.current = false; setBusy(false); }
  }
  function act(ticket: Ticket, action: string) {
    if (locked || pending.current) return;
    const command = { ticket, action, message, key: crypto.randomUUID() };
    if (confirms[action]) setConfirm(command); else void send(command);
  }
  async function verify() {
    const saved = pending.current;
    if (!saved || running.current) return;
    running.current = true; setBusy(true); setError('');
    try {
      const receipt = organization
        ? await staffClient.organizationCarrierSupportReceipt(saved.action === 'ASSIGN' ? 'CARRIER_ASSIGN' : saved.action === 'REPLY' ? 'CARRIER_REPLY' : 'CARRIER_TRANSITION', saved.key)
        : await staffClient.readSupportReceipt(saved.action === 'ASSIGN' ? 'ASSIGN' : 'TRANSITION', saved.key);
      if (receipt.targetId !== saved.ticket.id || receipt.version !== saved.ticket.version + 1) throw new CustomerApiError('RESPONSE_INVALID');
      if (current.current) completed(saved, receipt.version);
    } catch (e) {
      if (e instanceof CustomerApiError && ([401, 403, 404].includes(e.status ?? 0) || e.code === 'RESPONSE_INVALID')) { setDetail(undefined); setRead(undefined); }
      setError(e instanceof CustomerApiError && e.status === 404 ? 'Chưa tìm thấy biên nhận. Kết quả vẫn chưa xác định. Không tạo mã thao tác mới.' : errorText(e));
    } finally { running.current = false; setBusy(false); }
  }
  const fields = <form key={listKey} className="sd-filters" onSubmit={event => {
    event.preventDefault();
    const values = new FormData(event.currentTarget);
    const input = String(values.get('code') ?? '').trim();
    // The queue displays a short # prefix. Keep full shipment IDs distinct from ticket fragments.
    const value = /^#[0-9a-f]{4,32}$/i.test(input) ? input.slice(1)
      : uuid.test(input.toLowerCase()) ? input.toLowerCase() : input;
    if (value && !uuid.test(value) && !codeFormat.test(value)) {
      setError('Nhập mã hồ sơ, tối thiểu 4 ký tự của mã hoặc mã định danh vận đơn đầy đủ.'); return;
    }
    navigate({ code: uuid.test(value) ? '' : value, shipmentId: uuid.test(value) ? value : '',
      state: String(values.get('state') ?? ''), category: String(values.get('category') ?? ''), deadline: String(values.get('deadline') ?? '') });
  }}>
    <input type="search" name="code" maxLength={39} placeholder="Mã hồ sơ hoặc ID vận đơn" aria-label="Tìm theo mã hồ sơ hoặc ID vận đơn" defaultValue={shipment || code} disabled={locked} />
    {mine && <select name="state" defaultValue={state} aria-label="Trạng thái" disabled={locked}>
      {view !== 'resolved' && <><option value="">Mọi trạng thái</option><option value="OPEN">Chưa giải quyết</option></>}
      {Object.entries(ticketStates).filter(([id]) => view !== 'resolved' || id === 'RESOLVED' || id === 'CLOSED').map(([id, label]) => <option key={id} value={id}>{label}</option>)}
      <option value="REVIEW">Đề nghị xem xét lại</option>
    </select>}
    <select name="category" defaultValue={category} aria-label="Chủ đề" disabled={locked}>
      <option value="">Mọi chủ đề</option>
      {Object.entries(organization ? categories : ticketCategories).map(([id, label]) => <option key={id} value={id}>{label}</option>)}
    </select>
    {view !== 'resolved' && <select name="deadline" defaultValue={deadline} aria-label="Hạn xử lý" disabled={locked}>
      {view !== 'sla' && <option value="">Mọi thời hạn</option>}<option value="PUBLISHED">Đang tính hạn</option><option value="OVERDUE">Quá hạn</option>
    </select>}
    <button disabled={locked}>Lọc</button>
    {(category || code || shipment || params.has('state') || params.has('deadline')) && <button type="button" disabled={locked}
      onClick={() => navigate({ category: '', deadline: '', code: '', shipmentId: '', state: '' })}>Xóa lọc</button>}
  </form>;
  const queue = showList && <section className={'sd-list' + (target ? ' sd-compact' : ' sd-panel')} aria-label="Danh sách hồ sơ">
    {view === 'inbox' && <div className="sd-tabs">
      <button disabled={locked} aria-pressed={!mine} onClick={() => navigate({ box: 'UNASSIGNED', state: '' })}>Chưa phân công</button>
      <button disabled={locked} aria-pressed={mine} onClick={() => navigate({ box: 'MINE', state: '' })}>Của tôi</button>
    </div>}
    {!target && <h2>{inbox ? inbox.total + ' hồ sơ' : 'Danh sách hồ sơ'}</h2>}
    {!target && fields}
    {read?.key === listKey && read.error ? <p role="alert">{read.error}</p>
      : !inbox ? !error && <p role="status">Đang tải hàng đợi…</p>
      : !inbox.items.length ? <p>{deadline ? 'Không có hồ sơ phù hợp với thời hạn đã công bố.' : 'Chưa có hồ sơ phù hợp.'}</p>
      : target ? <ul>{inbox.items.map(t => <li key={t.id}>
        <button disabled={locked} aria-current={t.id === target ? 'page' : undefined} onClick={() => open(t.id)}>
          <small>{shipmentDate(t.updatedAt)}</small><strong>{t.subject}</strong><Deadline ticket={t} />
        </button>
      </li>)}</ul> : <table>
        <thead><tr><th>Mã hồ sơ</th><th>Yêu cầu</th><th>Chủ đề</th><th>Trạng thái</th><th>Hạn xử lý</th><th>{mine ? 'Cập nhật' : 'Phân công'}</th></tr></thead>
        <tbody>{inbox.items.map(t => <tr key={t.id}>
          <td><span className="sd-code" title={t.code}>#{t.id.slice(0, 8)}</span></td>
          <td>{mine ? <button className="sd-link" disabled={locked} onClick={() => open(t.id)}>{t.subject}</button> : <strong>{t.subject}</strong>}
            {t.shipmentId && (mine
              ? <button type="button" className="sd-shipment" title={t.shipmentId} disabled={locked}
                  aria-label={'Lọc hồ sơ theo vận đơn ' + t.shipmentId}
                  onClick={() => navigate({ shipmentId: t.shipmentId ?? '', code: '' })}>
                  Vận đơn · {t.shipmentId.slice(0, 8)}…{t.shipmentId.slice(-4)}
                </button>
              : <small>ID vận đơn · {t.shipmentId}</small>)}</td>
          <td>{categories[t.category]}</td><td>{stateLabel(t)}</td><td><Deadline ticket={t} /></td>
          <td>{mine ? shipmentDate(t.updatedAt) : <button className="sd-primary" disabled={locked} onClick={() => act(t, 'ASSIGN')}>
            {organization ? 'Nhận xử lý doanh nghiệp' : 'Nhận xử lý'}
          </button>}</td>
        </tr>)}</tbody>
      </table>}
    {inbox && (page > 0 || inbox.hasNext) && <div className="sd-actions">
      <button disabled={locked || page === 0} onClick={() => navigate({ page: String(page - 1) })}>Trang trước</button>
      <span>Trang {page + 1}</span>
      <button disabled={locked || !inbox.hasNext} onClick={() => navigate({ page: String(page + 1) })}>Trang sau</button>
    </div>}
  </section>;
  const scope = organization ? 'organization=' + organization : 'scope=personal';
  return <section className="sd">
    <header>
      <div><h1>{title}</h1>
        <p>{view === 'shipment' ? 'Chọn vận đơn trong danh sách để lọc các hồ sơ đã phân công cho bạn.'
          : view === 'claims' ? 'Chọn một vận đơn có khiếu nại để xem hồ sơ và bằng chứng được cấp quyền.'
          : view === 'sla' ? 'Hồ sơ đang mở có thời hạn đã công bố, xếp theo hạn gần nhất.'
          : organization ? 'Hồ sơ thuộc doanh nghiệp đã chọn' : 'Hồ sơ khách hàng cá nhân'}</p>
      </div>
      <div className="sd-actions">
        {organization && <Link to={'?view=' + view}>Đổi doanh nghiệp</Link>}
        {target && <button disabled={locked} onClick={() => navigate({ page: String(page) })}>Về hàng đợi</button>}
        {!unknown && <button disabled={busy} onClick={() => { setRevision(v => v + 1); setError(''); }}>
          {organization ? 'Cập nhật hồ sơ doanh nghiệp' : 'Tải lại dữ liệu hỗ trợ'}
        </button>}
        {view === 'overview' && <Link className="sd-primary" to={'?' + scope + '&view=inbox'}>Mở hộp thư →</Link>}
      </div>
    </header>
    {error && <p role="alert">{error}</p>}
    {unknown && <><p role="status">Đang giữ nội dung đã gửi. Dữ liệu bên dưới là phiên bản trước khi gửi, chưa xác nhận kết quả hiện tại.</p>
      <div className="sd-actions">
        <button className="sd-primary" disabled={busy} onClick={() => void verify()}>Kiểm tra kết quả gửi</button>
        <button disabled={busy} onClick={() => { if (pending.current) void send(pending.current); }}>Gửi lại đúng thao tác</button>
      </div></>}
    {confirmed !== undefined && <p role="status">Thao tác ban đầu đã được ghi nhận ở phiên bản {confirmed}. Hồ sơ hiện tại được tải riêng theo quyền truy cập hiện hành.</p>}
    {confirm && (confirm.action === 'ASSIGN' ? !target : confirm.ticket.id === target) && <Confirm command={confirm} cancel={() => setConfirm(undefined)} accept={() => void send(confirm)} />}
    {organization && data?.ticket.shipmentId && (claims || view === 'claims') &&
      <StaffClaimIntakes key={data.ticket.id} organization={organization} ticket={data.ticket.id} />}
    {!target ? view === 'overview' ? <Overview key={revision} organization={organization}>{queue}</Overview> : queue : <div className={'sd-panel sd-thread' + (!showList ? ' sd-single' : '')}>
      {queue}
      {detail?.key === key && detail.error ? <p role="alert">{detail.error}</p> : !data ? !error && <p role="status">Đang tải hội thoại…</p> : <>
        <article>
          <small>{data.ticket.code}</small><h2>{data.ticket.subject}</h2>
          <ol className={organization ? 'os-conversation' : 'su-conversation'} aria-label="Lịch sử trao đổi">
            {data.publicMessages.map(m => <li key={m.id} className={m.authorKind === 'SUPPORT' ? 'sd-staff' : ''}>
              <header><strong>{m.authorKind === 'SUPPORT' ? 'CSKH ArgoPost' : organization ? 'Doanh nghiệp' : 'Khách hàng'}</strong>
                <time dateTime={m.createdAt}>{shipmentDate(m.createdAt)}</time></header>
              <p>{m.message}</p>
            </li>)}
          </ol>
          {data.allowedActions.length > 0 && <div className="sd-compose">
            <label>{organization ? 'Nội dung công khai cho doanh nghiệp' : 'Nội dung công khai cho khách hàng'}
              <textarea value={message} rows={3} maxLength={4000} disabled={locked} placeholder="Nhập phản hồi…" onChange={e => setMessage(e.target.value)} />
            </label>
            <div className="sd-actions">
              {data.allowedActions.map(action =>
                <button className={action === 'REPLY' || data.allowedActions.length === 1 ? 'sd-primary' : ''} key={action}
                  disabled={locked || !message.trim()} onClick={() => act(data.ticket, action)}>{labels[action]}</button>)}
            </div>
          </div>}
        </article>
        <section className="sd-facts">
          <h2>Thông tin hồ sơ</h2>
          <dl className="su-metadata">
            <div><dt>Trạng thái</dt><dd>{stateLabel(data.ticket)}</dd></div>
            <div><dt>Chủ đề</dt><dd>{categories[data.ticket.category]}</dd></div>
            <div><dt>Phụ trách</dt><dd>Bạn</dd></div>
            <div><dt>Ngày tạo</dt><dd>{shipmentDate(data.ticket.createdAt)}</dd></div>
            <div><dt>Cập nhật</dt><dd>{shipmentDate(data.ticket.updatedAt)}</dd></div>
            {data.ticket.teamLabel && <div><dt>Bộ phận hỗ trợ</dt><dd>{data.ticket.teamLabel}</dd></div>}
            <div><dt>Ưu tiên</dt><dd>Thông thường</dd></div>
            <div><dt>Hạn xử lý</dt><dd><TicketDeadlines ticket={data.ticket} /></dd></div>
          </dl>
          {data.ticket.shipmentId && <>
            <h3>Vận đơn</h3><p>{data.ticket.shipmentId}</p>
            <Link to={'?' + scope + '&view=shipment&shipmentId=' + data.ticket.shipmentId}>Hồ sơ liên quan →</Link>
            {organization && view !== 'claims' && <button disabled={locked} aria-expanded={claims} onClick={() => setClaimTarget(claims ? '' : target)}>Hồ sơ sự cố vận đơn</button>}
          </>}
        </section>
      </>}
    </div>}
  </section>;
}

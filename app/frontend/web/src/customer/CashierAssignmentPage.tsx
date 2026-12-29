import { useEffect, useRef, useState } from 'react';
import { CustomerApiError } from './client';
import { operationsClient as client } from './operations-client';
import { actions, shiftZone, shiftTime, type Candidate, type Order, type Page, type Row } from './cashier-assignment-data';
import './cashier-count.css';
import './cashier-assignment.css';

const date = (value: string) => new Date(value).toLocaleString('vi-VN', {
  dateStyle: 'short', timeStyle: 'short', timeZone: shiftZone,
});
const denied = (error: unknown) => error instanceof CustomerApiError && [401,403].includes(error.status);
const unavailable = 'Không tải được dữ liệu phân ca. Hãy kiểm tra kết nối và thử lại.';
const forbidden = 'Bạn không còn quyền phân ca tại trạm này.';

export default function CashierAssignmentPage() {
  const [sites,setSites] = useState<{ id: string; code: string }[]>();
  const [site,setSite] = useState('');
  const [failed,setFailed] = useState(false);
  const [reload,setReload] = useState(0);
  const [locked,setLocked] = useState(false);
  useEffect(() => {
    let active = true;
    void client.cashierStations().then(list => {
      if (!active) return;
      setSites(list);
      if (list.length === 1) setSite(list[0].id);
    }).catch(() => { if (active) setFailed(true); });
    return () => { active = false; };
  },[reload]);
  return <section className="cc-desk ca-roster">
    <header><div><p className="cc-context">Vận hành trạm · Giờ Việt Nam</p><h1>Phân ca thu ngân</h1></div>
      {!!sites?.length && <label>Trạm phụ trách<select value={site} disabled={locked} onChange={e => setSite(e.target.value)}>
        <option value="">Chọn trạm</option>{sites.map(s => <option key={s.id} value={s.id}>{s.code}</option>)}
      </select></label>}</header>
    {failed ? <p role="alert">{unavailable} <button onClick={() => { setFailed(false); setReload(reload+1); }}>Thử lại</button></p>
      : !sites ? <p role="status">Đang tải trạm…</p> : !sites.length ? <p role="status">Chưa có trạm trong phạm vi của bạn.</p>
      : site ? <Roster key={site} site={site} lock={setLocked} /> : <p>Chọn trạm để xem ca và danh sách thu ngân.</p>}
  </section>;
}

function Roster({ site, lock }: { site: string; lock: (busy: boolean) => void }) {
  const [data,setData] = useState<{ people: Candidate[]; page: Page }>();
  const [selected,setSelected] = useState<Row>();
  const [history,setHistory] = useState<Row[]>();
  const [cashier,setCashier] = useState('');
  const [error,setError] = useState('');
  const [success,setSuccess] = useState('');
  const [busy,setBusy] = useState(false);
  const [pending,setPending] = useState<{ key: string; order: Order }>();
  const [query,setQuery] = useState<{ after: string | null }>({ after: null });
  const active = useRef(false);
  function reset(row?: Row) {
    setSelected(row); setCashier(''); setHistory(undefined); setError(''); setSuccess('');
  }
  function refresh(after: string | null = null) {
    reset(); setData(undefined); setQuery({ after });
  }
  useEffect(() => {
    let live = true;
    void Promise.all([client.cashierCandidates(site),client.cashierShifts(site,query.after)])
      .then(([people,page]) => { if (live) setData({ people,page }); })
      .catch(e => { if (live) setError(denied(e) ? forbidden : unavailable); });
    return () => { live = false; };
  },[site,query]);
  async function detail(row: Row) {
    if (active.current || pending) return;
    active.current = true; lock(true); setBusy(true); reset(row);
    try { setHistory(await client.cashierHistory(site,row)); }
    catch (e) { setData(undefined); setError(denied(e) ? forbidden : 'Ca có thể đã thay đổi. Hãy tải lại danh sách.'); }
    finally { active.current = false; lock(false); setBusy(false); }
  }
  async function submit(request: { key: string; order: Order }, recover: boolean) {
    if (active.current || (recover ? request !== pending : !!pending)) return;
    active.current = true; lock(true); setBusy(true); setError('');
    let unresolved = false;
    try {
      const result = await client.cashierCommand(site,request.order,request.key,recover);
      setPending(undefined); refresh();
      setSuccess('Đã ghi nhận phân công lúc ' + date(result.recordedAt) + ' · Ca ' + result.shift.id.slice(-8) + '. Thu ngân cần mở ca riêng.');
    } catch (e) {
      setData(undefined);
      unresolved = recover || !(e instanceof CustomerApiError && [400,401,403].includes(e.status));
      if (unresolved) setPending(request);
      setError(denied(e) ? forbidden : unresolved ? 'Chưa xác minh được kết quả. Giữ trang này và tra biên nhận trước khi phân công tiếp.' : 'Yêu cầu chưa hợp lệ. Hãy kiểm tra lại ca.');
    } finally { active.current = false; lock(unresolved); setBusy(false); }
  }
  function plan(form: HTMLFormElement) {
    if (!data || pending || active.current || !data.people.some(p => p.accountId === cashier)) return;
    const values = new FormData(form);
    if (!values.has('verified')) return;
    if (selected) {
      if (!history || !selected.replaceable || selected.cashierId === cashier) return;
      void submit({ key: crypto.randomUUID(), order: { cashierId: cashier, confirmed: true, assign: null,
        replace: { shiftId: selected.shift.id, shiftVersion: selected.shift.version, shiftAssignmentId: selected.assignment.id,
          shiftAssignmentVersion: selected.assignment.version, reason: 'STAFF_CHANGE' } } },false);
      return;
    }
    const start = shiftTime(String(values.get('start'))), end = shiftTime(String(values.get('end')));
    if (!start || !end || start >= end) { setError('Giờ kết thúc phải sau giờ bắt đầu.'); return; }
    void submit({ key: crypto.randomUUID(), order: { cashierId: cashier, confirmed: true, assign: { start,end }, replace: null } },false);
  }
  const name = (id: string) => data?.people.find(p => p.accountId === id)?.displayName ?? 'Mã thu ngân';
  const choices = data?.people.filter(p => p.accountId !== selected?.cashierId);
  return <>
    {success && <p role="status">{success}</p>}
    {error && <p role="alert">{error}</p>}
    {pending ? <button disabled={busy} className="ap-primary" onClick={() => void submit(pending,true)}>Tra biên nhận gốc</button>
      : !data ? error ? <button onClick={() => refresh()}>Tải lại danh sách</button> : <p role="status">Đang kiểm tra quyền và ca…</p>
      : <div className="cc-workspace">
        <section className="cc-journal">
          <div className="cc-controls"><h2>Ca tại trạm</h2><button disabled={busy} onClick={() => refresh()}>Tải lại</button></div>
          {!data.page.rows.length ? <p>Trạm chưa có ca nào.</p>
            : <div className="ca-table" tabIndex={0} role="region" aria-label="Danh sách ca">
              <table data-records=""><thead><tr><th>Thời gian</th><th>Thu ngân</th><th>Trạng thái</th><th>Chi tiết</th></tr></thead>
                <tbody>{data.page.rows.map(r => <tr key={r.shift.id} aria-current={selected?.shift.id === r.shift.id || undefined}>
                  <th data-label="Thời gian" scope="row">{date(r.start)}<br />đến {date(r.end)}</th>
                  <td data-label="Thu ngân">{name(r.cashierId)}<small>{r.cashierId.slice(-8)}</small></td>
                  <td data-label="Trạng thái">{actions[r.action]}</td>
                  <td data-label="Chi tiết"><button disabled={busy} aria-label={'Lịch sử ca ' + r.shift.id.slice(-8)} onClick={() => void detail(r)}>Lịch sử</button></td>
                </tr>)}</tbody></table></div>}
          <div className="cc-controls">
            {query.after && <button disabled={busy} onClick={() => refresh()}>Trang đầu</button>}
            {data.page.nextAfter && <button disabled={busy} onClick={() => refresh(data.page.nextAfter)}>Trang tiếp</button>}
          </div>
        </section>
        <form key={selected?.shift.id || 'new'} onSubmit={e => { e.preventDefault(); plan(e.currentTarget); }}>
          <fieldset disabled={busy}><legend><h2>{selected ? 'Ca ' + selected.shift.id.slice(-8) : 'Phân công ca mới'}</h2></legend>
            {selected ? <>
              <button type="button" onClick={() => reset()}>Tạo ca mới</button>
              {!history ? <p role="status">Đang tải lịch sử…</p> : <ol>{history.map(r => <li key={r.shift.version}>
                {date(r.recordedAt)} · {actions[r.action]}<br />{name(r.cashierId)} · {r.cashierId.slice(-8)}
                {r.reason === 'STAFF_CHANGE' && ' · Thay đổi nhân sự'}</li>)}</ol>}
              {!selected.replaceable && <p>Không thể đổi thu ngân khi ca đã kết thúc, đã đóng hoặc đã có khoản nộp.</p>}
            </> : <>
              <label>Bắt đầu<input required type="datetime-local" name="start" /></label>
              <label>Kết thúc<input required type="datetime-local" name="end" /></label>
            </>}
            {(!selected || (selected.replaceable && history)) && (!choices?.length ? <p>Chưa có thu ngân đủ điều kiện để chọn.</p> : <>
              <label>Thu ngân phụ trách<select value={cashier} required onChange={e => setCashier(e.target.value)}>
                <option value="">Chọn thu ngân</option>
                {choices.map(p => <option key={p.accountId} value={p.accountId}>{p.displayName} · {p.accountId.slice(-8)}</option>)}
              </select></label>
              {selected && <p>Thay đổi nhân sự sẽ kết thúc quyền thao tác của thu ngân cũ. Người mới cần mở ca.</p>}
              <label className="ca-confirm"><input type="checkbox" required name="verified" />Tôi đã kiểm tra trạm, giờ và thu ngân.</label>
              <button className="ap-primary" type="submit" disabled={!cashier}>{selected ? 'Đổi thu ngân' : 'Phân công ca'}</button>
            </>)}
          </fieldset>
        </form>
      </div>}
  </>;
}

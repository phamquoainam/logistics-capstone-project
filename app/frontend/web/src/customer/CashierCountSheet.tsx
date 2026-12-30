import { useId, useLayoutEffect, useRef, useState } from 'react';
import { deskBinding, denominations, matchesReadback, measure, totalVnd, usableDesk } from './cashier-count-data';
import type { CashDesk, CountDraft, CountOrder, CountReadback, Observed } from './cashier-count-data';
import './cashier-count.css';
import './finance-documents.css';

export type Holder = 'COURIER' | 'CASHIER' | 'UNKNOWN';
const holderOptions = { COURIER: 'Người giao hàng', CASHIER: 'Thu ngân', UNKNOWN: 'Chưa xác định' } as const;
type HolderDecision = 'unknown' | 'expired' | 'conflict' | { receiptId: string; recordedAt: string };
type Statement = { holder: Holder; result?: HolderDecision };

type Decision = CountReadback | 'denied' | 'expired' | 'unknown';
/** The owning adapter must journal before writing and authorize both paths independently.
 * Do not open a new sheet while a previous command still needs a receipt lookup. */
export type CashierCountActions = {
  attest?: (collectionId: string, holder: Holder, recover: boolean) => Promise<HolderDecision>;
  confirm: (order: CountOrder) => Promise<Decision>;
  recover: (order: CountOrder) => Promise<Decision>;
};
export type CountView =
  | { status: 'loading' | 'empty' | 'denied' | 'expired' }
  | { status: 'unavailable'; reload: () => void }
  | { status: 'ready'; desk: CashDesk; actions: CashierCountActions };

const currency = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' });
const amount = (n: number) => currency.format(n);
const indexLabel = (index: number) => 'Khoản ' + String(index + 1).padStart(2, '0');
const blank: CountDraft = { quantities: {}, zero: false };

function difference(count: Observed, due: number, declared: number) {
  const delta = count.countedVnd - due;
  if (delta < 0) return 'Thiếu ' + amount(-delta);
  if (delta > 0) return 'Thừa ' + amount(delta);
  return declared === count.countedVnd ? 'Khớp' : 'Lệch số khai';
}

export default function CashierCountSheet({ view, onExit }: { view: CountView; onExit?: () => void }) {
  switch (view.status) {
    case 'loading': return <p role="status">Đang tải đề nghị nộp tiền…</p>;
    case 'denied': return <p role="alert">Bạn không còn quyền kiểm đếm tại trạm này.</p>;
    case 'expired': return <p role="alert">Ca đã hết hiệu lực. Kiểm tra lại biên nhận trước khi bàn giao.</p>;
    case 'empty': return <p role="status">Ca này chưa có đề nghị cần kiểm đếm.</p>;
    case 'unavailable': return <div><p role="alert">Chưa tải được đề nghị nộp tiền.</p>
      <button className="ap-secondary" onClick={view.reload}>Tải lại</button></div>;
    case 'ready': return usableDesk(view.desk)
      ? <CountSheet key={deskBinding(view.desk)} desk={view.desk} actions={view.actions} onExit={onExit} />
      : <p role="alert">Chưa xác minh được ca hoặc các khoản thu. Hãy kiểm tra lại nguồn.</p>;
  }
}

function CountSheet({ desk, actions, onExit }: { desk: CashDesk; actions: CashierCountActions; onExit?: () => void }) {
  const [selected, select] = useState(0);
  const [drafts, setDrafts] = useState<Record<string, CountDraft>>({});
  const [review, setReview] = useState<Observed[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [unavailable, setUnavailable] = useState(false);
  const [unknown, setUnknown] = useState(false);
  const [revoked, setRevoked] = useState<'denied' | 'expired' | null>(null);
  const [receipt, setReceipt] = useState('');
  const [validate, setValidate] = useState(false);
  const inFlight = useRef(false);
  const original = useRef<CountOrder | null>(null);
  const editor = useRef<HTMLFieldSetElement>(null);
  const summary = useRef<HTMLHeadingElement>(null);
  const problem = useId();
  const active = desk.lines[selected];
  const [statements, setStatements] = useState<Record<string, Statement>>({});
  const statement = statements[active.collectionId];
  const unresolved = statement?.result === 'unknown';
  const locked = busy || unresolved;
  const draft = drafts[active.collectionId] ?? blank;
  const results = desk.lines.map(row => measure(row, drafts[row.collectionId]));
  const current = results[selected];
  const message = 'error' in current && (validate || current.denomination) ? current.error : '';
  const invalid = results.findIndex(result => 'error' in result);
  const completed = results.filter(result => 'observed' in result).length;
  const due = totalVnd(desk.lines.map(line => line.dueVnd));
  const declared = totalVnd(desk.lines.map(line => line.declaredVnd));
  const counted = totalVnd(results.flatMap(r => 'observed' in r ? [r.observed.countedVnd] : []));
  const differences = results.filter((r, i) => 'observed' in r &&
    (r.observed.countedVnd !== desk.lines[i].dueVnd || r.observed.countedVnd !== desk.lines[i].declaredVnd)).length;

  const requestedFocus = useRef<'editor' | 'review' | null>(null);
  function focusEditor() {
    const field = editor.current?.querySelector<HTMLInputElement>('input[aria-invalid="true"]')
      ?? editor.current?.querySelector<HTMLInputElement>('input:not(:disabled)');
    field?.focus();
  }
  // Complete navigation with the DOM update, before the next user keystroke.
  useLayoutEffect(() => {
    if (requestedFocus.current === 'editor') focusEditor();
    if (requestedFocus.current === 'review') {
      summary.current?.closest('dialog')?.showModal();
      summary.current?.focus();
    }
    requestedFocus.current = null;
  }, [selected, review]);

  async function recordHolder() {
    if (inFlight.current || !actions.attest || !statement || (statement.result && !unresolved)) return;
    inFlight.current = true;
    setBusy(true);
    let result: HolderDecision;
    try {
      result = await actions.attest(active.collectionId, statement.holder, unresolved);
    } catch {
      result = 'unknown';
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
    if (result === 'expired') setRevoked('expired');
    else setStatements({ ...statements, [active.collectionId]: { ...statement, result } });
  }
  function edit(index: number) {
    if (original.current) return;
    if (selected === index && !review) {
      focusEditor();
      return;
    }
    requestedFocus.current = 'editor';
    select(index);
    setReview(null);
  }
  function change(next: CountDraft) {
    setDrafts(prior => ({ ...prior, [active.collectionId]: next }));
  }
  function reviewAll() {
    setValidate(true);
    if (invalid !== -1) { edit(invalid); return; }
    if (counted === null) return;
    requestedFocus.current = 'review';
    setReview(results.flatMap(result => 'observed' in result ? [result.observed] : []));
  }
  async function execute(recover: boolean) {
    if (!review || inFlight.current || receipt || revoked || recover !== !!original.current) return;
    inFlight.current = true;
    setBusy(true);
    try {
      if (!original.current) {
        try {
          original.current = structuredClone({ key: crypto.randomUUID(), desk, counts: review });
        } catch {
          setUnavailable(true);
          return;
        }
      }
      const order = original.current;
      const result = await (recover ? actions.recover : actions.confirm)(structuredClone(order));
      if (result === 'denied' || result === 'expired') {
        setRevoked(result);
        return;
      }
      if (result === 'unknown' || !matchesReadback(order, result)) { setUnknown(true); return; }
      setUnknown(false);
      setReceipt(result.receiptId);
    } catch {
      setUnknown(true);
    } finally {
      setBusy(false);
      inFlight.current = false;
    }
  }

  const Panel = review && !receipt ? 'dialog' : 'div';
  if (revoked) return <CashierCountSheet view={{ status: revoked }} />;
  return <section className="cc-desk" aria-labelledby={problem + '-title'} aria-busy={busy}>
    <header>
      <div><p className="cc-context">{desk.stationName} · Ca thu ngân · Tiền mặt mô phỏng</p>
        <h1 id={problem + '-title'}>Kiểm đếm COD</h1>
      </div>
      <details><summary>Thông tin đối chiếu</summary>
        <dl><dt>Đề nghị</dt><dd>{desk.requestId}</dd><dt>Ca</dt><dd>{desk.shiftId} · v{desk.shiftVersion}</dd></dl>
      </details>
      {onExit && !locked && !unknown && <button className="ap-secondary" onClick={() => {
        const edited = Object.values(drafts).some(d => d.zero || Object.values(d.quantities).some(Boolean));
        if (receipt || !edited || window.confirm('Bỏ số liệu kiểm đếm chưa gửi và về danh sách?')) onExit();
      }}>Về danh sách</button>}
    </header>
    <Panel className={review && !receipt ? 'cc-review fg-dialog' : receipt ? 'cc-review' : 'cc-workspace'}
      aria-labelledby={problem + '-summary'} onCancel={event => {
        event.preventDefault();
        if (!locked && !unknown) edit(selected);
      }}>
      <div className="cc-journal">
        <h2 id={problem + '-summary'} ref={summary} tabIndex={-1}>{receipt ? 'Biên nhận kiểm đếm' : review ? 'Đối chiếu trước khi xác nhận' : 'Các khoản nộp'}</h2>
        {review && <dl className="fg-record">
          <div><dt>Người nộp</dt><dd>{desk.courierId}</dd></div>
          <div><dt>Đề nghị</dt><dd>{desk.requestId}</dd></div>
          <div><dt>Trạm</dt><dd>{desk.stationName}</dd></div>
        </dl>}
        {receipt ? <p role="status">Đã ghi nhận kiểm đếm. Mã biên nhận <strong>{receipt}</strong></p>
          : <p>{completed}/{desk.lines.length} khoản đã nhập · {differences} khoản chênh lệch</p>}
        <table aria-label="Đối chiếu theo từng khoản thu">
          <thead><tr><th scope="col">Khoản thu</th><th scope="col">Phải nộp</th><th scope="col">Đã khai</th>
            <th scope="col">Thực đếm</th><th scope="col">Kết quả</th></tr></thead>
          <tbody>{desk.lines.map((line, i) => {
            const row = results[i];
            const count = 'observed' in row ? row.observed : undefined;
            const diff = count && (count.countedVnd !== line.dueVnd || count.countedVnd !== line.declaredVnd);
            return <tr key={line.collectionId} className={!review && selected === i ? 'cc-selected' : ''}>
              <th scope="row">{receipt || locked || unknown ? indexLabel(i) :
                <button type="button" aria-current={!review && selected === i ? 'true' : undefined}
                  aria-label={(review ? 'Sửa ' : 'Đếm ') + indexLabel(i)} onClick={() => edit(i)}>{indexLabel(i)}</button>}
                <details><summary>Chứng từ</summary><span>{line.collectionId}</span>
                  {count && <ul>{count.notes.map(note => <li key={note.denominationVnd}>
                    {note.denominationVnd === 1 ? 'Lẻ ' + amount(note.quantity) : note.quantity + ' × ' + amount(note.denominationVnd)}
                  </li>)}</ul>}</details>
              </th>
              <td data-label="Phải nộp">{amount(line.dueVnd)}</td>
              <td data-label="Đã khai">{amount(line.declaredVnd)}</td>
              <td data-label="Thực đếm">{count ? amount(count.countedVnd) : '—'}</td>
              <td data-label="Kết quả" className={diff ? 'cc-mismatch' : ''}>
                {count ? difference(count, line.dueVnd, line.declaredVnd) : 'Chưa đếm'}</td>
            </tr>;
          })}</tbody>
          {due !== null && declared !== null && <tfoot><tr>
            <th scope="row">Tổng cộng</th>
            <td data-label="Phải nộp">{amount(due)}</td>
            <td data-label="Đã khai">{amount(declared)}</td>
            <td data-label="Thực đếm">{counted !== null && invalid === -1 ? amount(counted) : '—'}</td>
            <td data-label="Kết quả">{invalid !== -1 || counted === null ? 'Chưa đủ' : differences ? differences + ' khoản lệch' : 'Khớp'}</td>
          </tr></tfoot>}
        </table>
        {counted === null && <p role="alert">Tổng thực đếm vượt giới hạn. Kiểm tra lại số tờ từng khoản.</p>}
        {!!differences && <p className="cc-warning">Ghi riêng từng khoản thiếu hoặc thừa. Không bù trừ giữa các khoản.</p>}
        {review && !receipt && <div className="cc-controls">
          {unavailable ? <p role="alert">Trình duyệt chưa thể tạo khóa giao dịch. Chưa gửi kiểm đếm.</p>
            : unknown ? <><p role="alert">Chưa xác minh được kết quả. Tra lại lệnh gốc trước khi xử lý tiếp.</p>
            <button className="ap-primary" disabled={busy} onClick={() => void execute(true)}>Tra biên nhận</button></>
            : <><p>Kiểm tra số thực đếm và mệnh giá từng khoản trước khi ghi biên nhận.</p>
              <button className="ap-secondary" type="button" disabled={busy} onClick={() => edit(selected)}>Quay lại</button>
              <button className="ap-primary" disabled={busy} onClick={() => void execute(false)}>Xác nhận số thực đếm</button></>}
          {busy && <span role="status">Đang đối chiếu…</span>}
        </div>}
      </div>
      {!review && <fieldset ref={editor} key={active.collectionId} aria-describedby={message ? problem : undefined}>
        <legend>{indexLabel(selected)} · Nhập số tờ</legend>
        <p>Phải nộp <strong>{amount(active.dueVnd)}</strong> · Đã khai {amount(active.declaredVnd)}</p>
        <div className="cc-notes">{denominations.map(value => {
          const failed = 'error' in current && current.denomination === value;
          return <label key={value}><span>{value === 1 ? 'Lẻ (0–999 đ)' : amount(value)}</span>
            <input value={draft.quantities[value] ?? ''} disabled={locked || draft.zero} aria-invalid={failed}
              aria-describedby={failed ? problem : undefined} type="text" inputMode="numeric" autoComplete="off"
              placeholder="0" onChange={e => change({ zero: false, quantities: { ...draft.quantities, [value]: e.target.value } })} />
          </label>;
        })}</div>
        <label className="cc-zero"><input type="checkbox" checked={draft.zero}
          disabled={locked || Object.values(draft.quantities).some(text => text !== '' && !/^0+$/.test(text))}
          onChange={e => change({ zero: e.target.checked, quantities: {} })}/> Xác nhận thực nhận 0 đồng</label>
        <div className="cc-subtotal"><span>Thực đếm</span><output>{'observed' in current ? amount(current.observed.countedVnd) : '—'}</output></div>
        {message && <p role="alert" id={problem}>{message}</p>}
        {invalid !== -1 && 'observed' in current
          ? <button className="ap-primary" disabled={locked} onClick={() => edit(invalid)}>Đếm tiếp · {indexLabel(invalid)}</button>
          : <button className="ap-primary" disabled={locked || counted === null} onClick={reviewAll}>Kiểm tra trước khi ghi</button>}
        {actions.attest && <details className="cc-holder">
          <summary>Ghi người giữ tiền khi chưa đếm</summary>
          <p>Chỉ ghi lời khai của bạn cho {indexLabel(selected)}. Thao tác này không xác nhận đã nộp đủ.</p>
          <div role="radiogroup" aria-label="Ai đang giữ tiền?">
            {(Object.keys(holderOptions) as Holder[]).map(holder => <label key={holder} className="cc-zero">
              <input type="radio" name={problem} checked={statement?.holder === holder}
                disabled={busy || !!statement?.result}
                onChange={() => setStatements({ ...statements, [active.collectionId]: { holder } })} />
              {holderOptions[holder]}
            </label>)}
          </div>
          {statement?.result === 'conflict'
            ? <p role="alert">Khoản thu đã thay đổi hoặc đã có lời khai. Về danh sách để kiểm tra lại.</p>
            : typeof statement?.result === 'object'
              ? <p role="status">Đã ghi lời khai. Mã biên nhận <strong>{statement.result.receiptId}</strong></p>
              : <>
                {unresolved && <p role="alert">Chưa xác minh được lời khai. Tra biên nhận trước khi tiếp tục.</p>}
                <button className="ap-secondary" type="button" disabled={busy || !statement}
                  onClick={() => void recordHolder()}>{unresolved ? 'Tra biên nhận lời khai' : 'Xác nhận lời khai'}</button>
              </>}
        </details>}
      </fieldset>}
    </Panel>
  </section>;
}

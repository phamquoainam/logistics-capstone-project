import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { CustomerApiError } from './client';
import { operationsClient } from './operations-client';
import { PrivateLabel } from './ShipmentHandling';
import type { CounterCommand, CounterResult } from './station-counter';
import './station-counter.css';

const vnd = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' });
const time = new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'short' });
const steps = ['Xác minh', 'Báo giá', 'Lập đơn', 'Thu cước', 'Nhận kiện'];
type Quote = Extract<CounterResult,{ action:'quote' }>;
type Receipt = Extract<CounterResult,{ action:'acceptance' }>;
type Sites = Awaited<ReturnType<typeof operationsClient.listCounterStations>>;

function accessDenied(failure: unknown) {
  return failure instanceof CustomerApiError && (failure.status === 401 || failure.status === 403
    || failure.code === 'SESSION_INVALID' || failure.code === 'AUTHORITY_REQUIRED');
}

export default function StationCounter() {
  const [denied,setDenied] = useState(false);
  // Unmount the entire slip, including any prepared PDF and pending receipt lookup.
  if (denied) return <div className="so-portal"><div className="so-main">
    <h1>Gửi hàng tại quầy</h1>
    <p className="cp-notice cp-error" role="alert">Phiên hoặc quyền tại trạm không còn hợp lệ. Dừng giao dịch và kiểm tra với quản lý. Không thu cước lần nữa.</p>
  </div></div>;
  return <CounterSlip onDenied={() => setDenied(true)} />;
}

function CounterSlip({ onDenied }: { onDenied: () => void }) {
  const [sites,setSites] = useState<Sites>();
  const [reload,setReload] = useState(0);
  const [site,setSite] = useState('');
  const [transaction,setTransaction] = useState('');
  const [checked,setChecked] = useState(false);
  const [consent,setConsent] = useState(false);
  const [verified,setVerified] = useState(false);
  const [quote,setQuote] = useState<Quote>();
  const [booking,setBooking] = useState<{ shipment: string; key: string }>();
  const [cash,setCash] = useState('');
  const [paid,setPaid] = useState<{ receipt: string; key: string }>();
  const [barcode,setBarcode] = useState('');
  const [scans,setScans] = useState<{ id:string; barcode:string }[]>([]);
  const [matched,setMatched] = useState(false);
  const [receipt,setReceipt] = useState<Receipt>();
  const [pending,setPending] = useState<CounterCommand>();
  const [error,setError] = useState('');
  const [busy,setBusy] = useState(false);
  const running = useRef(false);
  const step = receipt ? steps.length : paid ? 4 : booking ? 3 : quote ? 2 : verified ? 1 : 0;
  const locked = busy || !!pending;
  const scanField = useRef<HTMLInputElement>(null);
  useEffect(() => {
    if (!locked && scans.length > 0 && !error) scanField.current?.focus();
  }, [scans, locked, error]);
  useEffect(() => {
    let live = true;
    void operationsClient.listCounterStations().then(items => {
      if (live) { setSites(items); if (items.length === 1) setSite(items[0].id); }
    }, () => { if (live) setError('Không tải được danh sách trạm. Hãy kiểm tra phiên và quyền nhận hàng.'); });
    return () => { live = false; };
  }, [reload]);
  useEffect(() => {
    if (!locked) return;
    const warn = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = true; };
    window.addEventListener('beforeunload',warn);
    return () => window.removeEventListener('beforeunload',warn);
  },[locked]);

  function resetChecks() {
    setChecked(false);
    setConsent(false);
    setError('');
  }

  async function run(command: CounterCommand) {
    if (running.current || (pending && pending !== command)) return;
    running.current = true;
    setBusy(true);
    setError('');
    const lookup = !!pending;
    try {
      const result = await operationsClient.stationCounter(site,transaction,command,lookup);
      switch (result.action) {
        case 'revision': setVerified(true); break;
        case 'quote': setQuote(result); break;
        case 'booking':
          if (result.amountVnd !== quote?.amountVnd) throw new CustomerApiError('OUTCOME_UNKNOWN');
          setBooking({ shipment:result.shipment, key:command.key }); break;
        case 'payment': setPaid({ receipt:result.receipt, key:command.key }); setCash(''); break;
        case 'scans':
          if (command.action !== 'scans' || scans.some(scan => scan.id === result.scan)) {
            setError('Kiện này đã có trong danh sách. Hãy quét kiện khác.');
          } else setScans([...scans,{ id:result.scan, barcode:command.barcode }]);
          setBarcode(''); break;
        case 'acceptance': setReceipt(result); break;
      }
      setPending(undefined);
    } catch (failure) {
      const api = failure instanceof CustomerApiError ? failure : undefined;
      if (accessDenied(failure)) {
        onDenied();
      } else if (api?.code === 'VALIDATION_FAILED') {
        setError('Kiểm tra lại mã trên phiếu và các thông tin đã nhập.');
      } else if (command.action === 'scans' && api?.status === 409 && !pending) {
        setError('Không ghi nhận được kiện. Kiểm tra lại mã trên nhãn và trạm nhận.');
      } else {
        setPending(command);
        setError(command.action === 'payment' ? 'Chưa xác minh được biên nhận. Không thu cước lần nữa.'
          : 'Chưa xác minh được kết quả. Giữ trang này mở để đối chiếu đúng yêu cầu gốc.');
      }
    } finally { running.current = false; setBusy(false); }
  }

  return <div className="so-portal"><div className="so-main so-intake counter-desk">
    <div className="so-heading"><div><h1>Gửi hàng tại quầy</h1><p>Hàng thường · Không thu hộ · Thu cước mô phỏng</p></div>
      {!locked && <Link className="pw-secondary" to="/ops/station">Tiếp nhận tại trạm</Link>}</div>
    <ol aria-label="Tiến độ gửi hàng">{steps.map((label,i) => <li key={label} aria-current={i === step ? 'step' : undefined}
      className={i < step ? 'finished' : ''}><span>{i < step ? '✓' : i + 1}</span>{label}</li>)}</ol>
    {error && <p className="cp-notice cp-error" role="alert">{error}</p>}
    {pending && <div className="pw-panel"><button className="pw-secondary" disabled={busy} onClick={() => void run(pending)}>
      Tra chứng từ gốc</button></div>}
    <div className="counter-layout"><section className="pw-panel" aria-busy={busy}>
      {!sites && (!error ? <p role="status">Đang tải trạm…</p> : <button className="pw-secondary" onClick={() => { setError(''); setReload(reload+1); }}>Tải lại trạm</button>)}
      {sites?.length === 0 && <p role="status">Bạn chưa có trạm được phép tiếp nhận tại quầy.</p>}
      {!!sites?.length && !verified && <form onSubmit={e => { e.preventDefault(); void run({ action:'revision',key:crypto.randomUUID(),checkedInPerson:checked,consent }); }}>
        <h2>Xác minh người gửi</h2>
        <fieldset disabled={locked}>
          <label>Trạm nhận<select required value={site} onChange={e => { resetChecks(); setSite(e.target.value); }}><option value="">Chọn trạm</option>
            {sites.map(s => <option key={s.id} value={s.id}>{s.code}</option>)}</select></label>
          <label>Mã phiếu tại quầy<input className="ops-scan-input" autoCapitalize="none" spellCheck={false} required value={transaction} autoComplete="off" placeholder="Quét hoặc nhập mã phiếu" onChange={e => { resetChecks(); setTransaction(e.target.value.trim()); }} /></label>
          <p>Đối chiếu phiếu đã chuẩn bị với người gửi trước khi lấy báo giá.</p>
          <label className="so-check"><input type="checkbox" required checked={checked} onChange={e => setChecked(e.target.checked)} />Tôi đã kiểm tra trực tiếp thông tin liên hệ.</label>
          <label className="so-check"><input type="checkbox" required checked={consent} onChange={e => setConsent(e.target.checked)} />Người gửi đã đồng ý sử dụng thông tin để giao hàng.</label>
          <button className="pw-primary">Xác nhận thông tin</button>
        </fieldset></form>}
      {verified && !quote && <><h2>Báo giá vận chuyển</h2><p>Đã xác minh thông tin trên phiếu. Lấy giá hiện hành trước khi lập đơn.</p>
        <button className="pw-primary" disabled={locked} onClick={() => void run({ action:'quote', key:crypto.randomUUID() })}>Lấy báo giá</button></>}
      {quote && !booking && <><h2>{vnd.format(quote.amountVnd)}</h2>
        <p>{quote.parcels} kiện · Báo giá đến {time.format(new Date(quote.expiresAt))}</p>
        <p>Xác nhận giá với người gửi trước khi lập đơn.</p>
        <button className="pw-primary" disabled={locked} onClick={() => {
          if (Date.parse(quote.expiresAt) <= Date.now()) { setError('Báo giá đã hết hạn. Hãy lấy báo giá mới.'); setQuote(undefined); return; }
          void run({ action:'booking',quote:quote.quote,key:crypto.randomUUID() });
        }}>Lập đơn với giá này</button></>}
      {quote && booking && !paid && <form onSubmit={e => { e.preventDefault(); if (Number(cash) === quote.amountVnd)
        void run({ action:'payment',quote:quote.quote,bookingKey:booking.key,receivedVnd:Number(cash),key:crypto.randomUUID() }); }}>
        <h2>Thu đủ {vnd.format(quote.amountVnd)}</h2>
        <label>Tiền mặt đã nhận (VND)<input disabled={locked} value={cash} onChange={e => setCash(e.target.value)}
          inputMode="numeric" pattern="[0-9]+" maxLength={15} autoComplete="off" required /></label>
        {cash && Number(cash) !== quote.amountVnd && <p role="status">Số tiền phải khớp với cước của đơn.</p>}
        <button className="pw-primary" disabled={locked || cash !== String(quote.amountVnd)}>Xác nhận đã thu đủ</button></form>}
      {quote && booking && paid && !receipt && <><h2>In nhãn và nhận kiện</h2>
        <PrivateLabel shipment={booking.shipment} station={site} load={async () => {
          try { return await operationsClient.counterLabel(site,transaction,paid.key); }
          catch (failure) {
            if (accessDenied(failure)) onDenied();
            throw failure;
          }
        }} />
        {scans.length < quote.parcels ? <form onSubmit={e => {
          e.preventDefault();
          if (scans.some(scan => scan.barcode === barcode)) { setError('Mã này đã được quét.'); return; }
          void run({ action:'scans',key:crypto.randomUUID(),paymentKey:paid.key,barcode });
        }}><label>Mã kiện<input ref={scanField} className="ops-scan-input" enterKeyHint="go" autoCapitalize="none" spellCheck={false} required autoComplete="off" value={barcode} disabled={locked} placeholder="Quét mã Code128" onChange={e => setBarcode(e.target.value.trim())} /></label>
          <button className="pw-secondary" disabled={locked || !barcode}>Ghi nhận mã</button></form>
          : <><label className="so-check"><input type="checkbox" disabled={locked} checked={matched} onChange={e => setMatched(e.target.checked)} />Tôi đã đối chiếu đủ kiện, đúng nhãn và tình trạng hàng.</label>
            <button className="pw-primary" disabled={locked || !matched} onClick={() => void run({ action:'acceptance',key:crypto.randomUUID(),paymentKey:paid.key,
              scans:scans.map(scan => scan.id),inspection:'MATCHED' })}>Nhận đủ {quote.parcels} kiện</button></>}</>}
      {receipt && <><h2>Đã nhận {receipt.parcels} kiện tại trạm</h2><p>Biên nhận tại trạm</p><strong>{receipt.receipt}</strong></>}
      {paid && quote && <progress aria-label="Số kiện đã quét tại quầy" max={quote.parcels} value={scans.length} />}
      <div role="status">{busy ? 'Đang kiểm tra với máy chủ…' : receipt ? 'Đã ghi nhận đủ kiện.' : paid && 'Đã quét '+scans.length+' / '+quote?.parcels+' kiện.'}</div>
    </section>
    <aside className="pw-panel"><h2>Thông tin phiếu</h2>
      <dl><dt>Trạm</dt><dd>{sites?.find(s => s.id === site)?.code ?? 'Chưa chọn'}</dd>
        <dt>Cước vận chuyển</dt><dd>{quote ? vnd.format(quote.amountVnd) : 'Chờ báo giá'}</dd>
        {booking && <><dt>Mã đơn</dt><dd>{booking.shipment}</dd></>}
        {paid && <><dt>Biên nhận thu cước</dt><dd>{paid.receipt}</dd></>}</dl>
      {scans.length > 0 && <><h3>Kiện đã quét</h3><ol>{scans.map(scan => <li key={scan.id}>{scan.barcode}</li>)}</ol></>}
    </aside></div>
  </div></div>;
}

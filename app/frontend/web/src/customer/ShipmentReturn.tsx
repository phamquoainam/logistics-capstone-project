import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { customerClient, CustomerApiError, type BusinessShipmentView, type PilotShipment, type ReturnCommand, type ReturnReceipt } from './client';
import type { BusinessContext } from './business-data';
import { shipmentDate } from './shipment-management';
import { ReturnRecipient } from './ReturnRecipient';

type Props = { shipment: PilotShipment | BusinessShipmentView['shipment']; context?: BusinessContext };
export function ShipmentReturn({ shipment, context }: Props) {
  const { subject } = useSyncExternalStore(customerClient.subscribe, customerClient.getSnapshot, customerClient.getSnapshot);
  if (!customerClient.returnsEnabled || shipment.quote.route.dropOffCode === null) return null;
  if (!subject) return <p role="alert">Đăng nhập lại để quản lý yêu cầu hoàn hàng.</p>;
  if (context && !context.permissions.includes('shipment.actions.manage'))
    return <p className="se-hint">Cần quyền quản lý yêu cầu tại kho của vận đơn để yêu cầu hoàn hàng.</p>;
  if ('accountId' in shipment ? !!context || shipment.accountId !== subject.accountId
      : !context || shipment.organizationId !== context.organizationId || !shipment.facilityId) return null;
  const business = context && 'facilityId' in shipment && shipment.facilityId
    ? { organizationId: context.organizationId, facilityId: shipment.facilityId } : undefined;
  const scope = { accountId: subject.accountId, shipmentId: shipment.id, parcelIds: shipment.parcels.map(p => p.id), key: '', business };
  return <ReturnForm key={[scope.accountId, scope.shipmentId, business?.organizationId, business?.facilityId].join(':')} scope={scope} shipment={shipment} />;
}

type Step = 'loading' | 'select' | 'checking' | 'confirm' | 'submitting' | 'unknown' | 'error';
function ReturnForm({ scope, shipment }: { scope: ReturnCommand; shipment: Props['shipment'] }) {
  const original = useRef(customerClient.returnLookup(scope.shipmentId));
  const [step, setStep] = useState<Step>(original.current ? 'unknown' : 'loading');
  const [selected, setSelected] = useState([...scope.parcelIds]);
  const [receipt, setReceipt] = useState<ReturnReceipt>();
  const [message, setMessage] = useState('');
  const [revision, setRevision] = useState(0);
  const running = useRef(false), mounted = useRef(true);
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => { if (step === 'confirm' || receipt) heading.current?.focus(); }, [step, receipt]);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  useEffect(() => {
    if (original.current) return;
    let active = true;
    void customerClient.returnAction('history', { ...scope, key: crypto.randomUUID() }).then(result => {
      if (!active) return;
      if (result && result !== 'CAN_REQUEST') setReceipt(result);
      setStep('select');
    }).catch(() => {
      if (active) { setMessage('Chưa xác minh được lịch sử hoặc quyền yêu cầu hoàn. Không gửi yêu cầu mới khi chưa kiểm tra được.'); setStep('error'); }
    });
    return () => { active = false; };
  }, [scope, revision]);

  async function send(operation: 'preview' | 'request' | 'receipt') {
    if (running.current) return;
    if (operation === 'request' && (step !== 'confirm' || original.current)) return;
    const command = operation === 'receipt' ? original.current
      : { ...scope, parcelIds: [...selected], key: crypto.randomUUID() };
    if (!command || !command.parcelIds.length) return;
    if (operation === 'request') original.current = command;
    running.current = true;
    setStep(operation === 'request' ? 'submitting' : 'checking'); setMessage('');
    try {
      const result = await customerClient.returnAction(operation, command);
      if (!mounted.current) return;
      if (result === 'CAN_REQUEST' && operation === 'preview') setStep('confirm');
      else if (result && result !== 'CAN_REQUEST') setReceipt(result);
      else setStep('unknown');
    } catch (error) {
      if (!mounted.current) return;
      if (operation !== 'preview' && customerClient.returnLookup(scope.shipmentId)) {
        original.current = customerClient.returnLookup(scope.shipmentId); setStep('unknown');
      } else {
        const denied = error instanceof CustomerApiError && [401, 403, 404].includes(error.status);
        setMessage(denied ? 'Không có quyền thực hiện yêu cầu tại vận đơn hoặc kho này.'
          : 'Chưa xác minh được điều kiện hoàn hàng. Nguồn nghiệp vụ hoặc điều kiện xử lý chưa sẵn sàng; hàng được giữ nguyên trạng thái.');
        original.current = undefined; setStep('error');
      }
    } finally { running.current = false; }
  }
  return <section className="sr-request" aria-label="Yêu cầu hoàn hàng">
    <h3 ref={heading} tabIndex={-1}>Yêu cầu hoàn hàng</h3>
    {!receipt && <p>Bạn có thể yêu cầu hoàn các kiện không thu hộ (COD) đủ điều kiện. ArgoPost sẽ kiểm tra từng kiện trước khi duyệt.</p>}
    {receipt ? <><div role="status"><p>Đã ghi nhận yêu cầu cho {receipt.parcelIds.length} kiện.</p>
      <dl className="se-facts"><div><dt>Mã yêu cầu</dt><dd className="pb-code">{receipt.requestId}</dd></div>
        <div><dt>Biên nhận yêu cầu</dt><dd className="pb-code">{receipt.receiptId}</dd></div>
        <div><dt>Thời điểm</dt><dd>{shipmentDate(receipt.recordedAt)}</dd></div></dl>
      <p>Biên nhận yêu cầu không phải biên nhận người gửi đã nhận lại hàng.</p></div>
      <ReturnRecipient owner={{ accountId: scope.accountId, shipmentId: scope.shipmentId, returnId: receipt.requestId, parcelIds: receipt.parcelIds }} /></>
      : ['loading', 'checking', 'submitting'].includes(step) ? <p role="status">{step === 'submitting' ? 'Đang gửi yêu cầu hoàn hàng…' : 'Đang kiểm tra nguồn và biên nhận…'}</p>
      : step === 'unknown' ? <><p role="alert">Chưa xác định kết quả gửi yêu cầu. Chỉ tra lại biên nhận gốc; không gửi thêm yêu cầu.</p>
        <button type="button" className="pw-secondary" onClick={() => void send('receipt')}>Tra biên nhận yêu cầu hoàn</button></>
      : step === 'error' ? <><p role="alert">{message}</p><button type="button" className="pw-secondary" onClick={() => { setStep('loading'); setRevision(v => v + 1); }}>Kiểm tra lại lịch sử yêu cầu</button></>
      : step === 'confirm' ? <><p>Xác nhận yêu cầu Carrier xem xét hoàn {selected.length} kiện của vận đơn {shipment.code}?</p>
        <div className="pb-shipment-heading"><button type="button" className="pw-secondary" onClick={() => setStep('select')}>Chọn lại kiện</button>
          <button type="button" className="pw-primary" onClick={() => void send('request')}>Gửi yêu cầu hoàn hàng</button></div></>
      : <><fieldset><legend>Kiện cần yêu cầu hoàn</legend>{shipment.parcels.map(p => <label className="sr-choice" key={p.id}>
        <input type="checkbox" checked={selected.includes(p.id)} onChange={event => setSelected(ids => event.target.checked ? [...ids, p.id] : ids.filter(id => id !== p.id))} />
        Kiện {p.parcelNumber} · {p.facts.description}</label>)}</fieldset>
        <p className="pw-small" role="status">Đã chọn {selected.length}/{shipment.parcels.length} kiện</p>
        <button type="button" className="pw-secondary" disabled={!selected.length} onClick={() => void send('preview')}>Kiểm tra điều kiện hoàn</button></>}
  </section>;
}

import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { BusinessContext } from './business-data';
import { customerClient, CustomerApiError, type BusinessShipmentView,
  type CancellationReceipt, type PilotHandling, type PilotShipment } from './client';
import { shipmentDate } from './shipment-management';
import { AfterSalesTimeline } from './PrivateShipmentTimeline';

type Props = {
  shipment: PilotShipment | BusinessShipmentView['shipment'];
  context?: BusinessContext;
  handling?: PilotHandling;
  children: ReactNode;
};

function cancellationScope({ shipment, context, handling }: Props) {
  const accountId = customerClient.getSnapshot().subject?.accountId;
  if (!accountId || handling?.shipmentId !== shipment.id || handling.state !== 'WAITING_FOR_HANDOVER') return;
  const parcelIds = shipment.parcels.map(p => p.id);
  const remaining = new Set(parcelIds);
  if (!remaining.size || remaining.size !== parcelIds.length || handling.parcels.length !== remaining.size
      || !handling.parcels.every(p => p.state === 'NOT_ACCEPTED' && remaining.delete(p.parcelId))) return;
  const base = { accountId, shipmentId: shipment.id, parcelIds };
  if ('accountId' in shipment) return !context && shipment.accountId === accountId ? base : undefined;
  if (!context?.permissions.includes('shipment.actions.manage') || shipment.organizationId !== context.organizationId
      || !shipment.facilityId) return;
  return { ...base, business: { organizationId: context.organizationId, facilityId: shipment.facilityId } };
}

type Step = 'idle' | 'confirm' | 'submitting' | 'checking' | 'unknown' | 'denied' | 'ineligible' | 'conflict';

export function ShipmentCancellation(props: Props) {
  if (props.shipment.quote.route.dropOffCode === null) return props.children;
  if (customerClient.preIntakeEnabled && props.context && !props.context.permissions.includes('shipment.actions.manage'))
    return <><p className="se-hint">Quyền xem vận đơn không bao gồm hủy hoặc tra biên nhận hủy. Liên hệ người được phân quyền quản lý thay đổi trước khi gửi hàng.</p>{props.children}</>;

  return <DropOffShipmentCancellation {...props} />;
}

function DropOffShipmentCancellation(props: Props) {
  const original = useRef(customerClient.cancellationLookup(props.shipment.id));
  const [step, setStep] = useState<Step>(() => customerClient.cancellationConflict(props.shipment.id)
    ? 'conflict' : original.current ? 'unknown' : 'idle');
  const [receipt, setReceipt] = useState<CancellationReceipt>();
  const [statusRead, setStatusRead] = useState<'loading' | 'ready' | 'error'>(customerClient.preIntakeEnabled ? 'loading' : 'ready');
  const [readVersion, setReadVersion] = useState(0);
  const running = useRef(false);
  const confirmation = useRef<HTMLDialogElement>(null);
  const shipmentId = props.shipment.id;
  const organizationId = props.context?.organizationId;
  useEffect(() => {
    if (!customerClient.preIntakeEnabled) return;
    let active = true;
    setStatusRead('loading'); setReceipt(undefined);
    void customerClient.cancellationStatus(shipmentId, organizationId).then(result => {
      if (active) { setReceipt(result); setStatusRead('ready'); }
    }).catch(() => { if (active) setStatusRead('error'); });
    return () => { active = false; };
  }, [shipmentId, organizationId, readVersion]);
  const scope = cancellationScope(props);
  const confirming = Boolean(scope) && step === 'confirm';
  useEffect(() => {
    const dialog = confirmation.current;
    if (!confirming || !dialog) return;
    dialog.showModal();
    return () => dialog.close();
  }, [confirming]);
  if (!customerClient.preIntakeEnabled) return props.children;
  const { code, parcels } = props.shipment;
  async function send(operation: 'submit' | 'receipt') {
    if (running.current) return;
    if (operation === 'submit') {
      if (step !== 'confirm' || !scope || original.current) return;
      original.current = { ...scope, key: crypto.randomUUID() };
    }
    if (!original.current) return;
    running.current = true;
    setStep(operation === 'submit' ? 'submitting' : 'checking');
    try {
      const result = await customerClient.cancellation(operation, original.current);
      if (result) setReceipt(result);
      else setStep('unknown');
    } catch (error) {
      if (error instanceof CustomerApiError && error.code === 'LOOKUP_REQUIRED') {
        original.current = customerClient.cancellationLookup(props.shipment.id);
        setStep('unknown');
      } else if (error instanceof CustomerApiError && [401, 403, 404].includes(error.status)) setStep('denied');
      else if (operation === 'submit' && error instanceof CustomerApiError && error.status === 409
          && error.code === 'SHIPMENT_CANCELLED') {
        original.current = undefined;
        setStep('conflict');
      }
      else if (operation === 'submit' && error instanceof CustomerApiError && error.status === 409
          && error.code === 'CANCEL_NOT_ELIGIBLE') setStep('ineligible');
      else setStep('unknown');
    } finally { running.current = false; }
  }
  if (statusRead === 'loading') return <p role="status">Đang kiểm tra trạng thái hủy vận đơn…</p>;
  if (statusRead === 'error') return <section className="pw-panel sd-detail">
    <p role="alert">Chưa xác minh được trạng thái hủy. Hãy kiểm tra lại trước khi gửi hàng.</p>
    <button type="button" className="pw-secondary" onClick={() => setReadVersion(v => v + 1)}>Kiểm tra lại trạng thái hủy</button>
  </section>;
  if (receipt) return <section className="pc-pair" role="status"><div className="pc-card">
    <h2>Đã hủy vận đơn {code}</h2>
    <p>Đã hủy toàn bộ {parcels.length} kiện. Không dùng nhãn cũ để gửi hàng.</p>
    <div className="pc-row"><span>Số kiện</span><strong>{parcels.length}</strong></div>
    <AfterSalesTimeline shipment={props.shipment} context={props.context} /></div>
    <aside className="pc-card"><h2>Lịch sử</h2><dl className="se-facts"><div><dt>Biên nhận hủy</dt><dd className="pb-code">{receipt.id}</dd></div>
      <div><dt>Thời điểm hủy</dt><dd>{shipmentDate(receipt.recordedAt)}</dd></div></dl></aside>
  </section>;
  if (step === 'denied') return <p role="alert">Không thể xác minh quyền truy cập vận đơn này. Hãy kiểm tra tài khoản và tải lại trang.</p>;
  if (step === 'conflict') return <div className="cp-notice cp-error">
    <p role="alert">Yêu cầu này không tạo biên nhận mới cho vận đơn {code}. Hãy kiểm tra biên nhận ở nơi đã gửi yêu cầu hủy trước đó. Không dùng nhãn cũ để gửi hàng.</p>
  </div>;
  if (step === 'ineligible') return <div className="cp-notice cp-error">
    <p role="alert">Vận đơn {code} không đủ điều kiện hủy. Chỉ có thể hủy trước khi trạm tiếp nhận hàng.</p>
    <button type="button" className="pw-secondary" onClick={() => window.location.reload()}>Tải lại vận đơn</button>
  </div>;
  if (step === 'unknown') return <section className="pw-panel sd-detail">
    <h2>Chưa xác nhận hủy vận đơn {code}</h2>
    <p role="alert">Chưa nhận được biên nhận. Giữ trang này mở và tra cứu lại trước khi gửi hàng.</p>
    <button type="button" className="pw-secondary" onClick={() => void send('receipt')}>Tra cứu biên nhận hủy</button>
  </section>;
  if (step === 'submitting' || step === 'checking') return <p role="status">
    {step === 'submitting' ? 'Đang gửi yêu cầu hủy…' : 'Đang tra cứu biên nhận hủy…'}
  </p>;
  return <>
    {scope && <><button type="button" className="pw-secondary pc-cancel-trigger" aria-haspopup="dialog" onClick={() => setStep('confirm')}>Hủy vận đơn</button>
      <dialog ref={confirmation} className="pw-panel sd-detail pc-cancellation" aria-label="Xác nhận hủy vận đơn" aria-describedby="cancel-impact" onCancel={event => { event.preventDefault(); setStep('idle'); }}>
      <h2>Hủy vận đơn?</h2>
      <div className="pc-row"><span>Mã vận đơn</span><strong className="pb-code">{code}</strong></div>
      <div className="pc-row"><span>Số kiện</span><strong>{parcels.length}</strong></div>
      <p id="cancel-impact">Thao tác này áp dụng cho toàn bộ {parcels.length} kiện và không thể hoàn tác. Sau khi hủy, nhãn cũ không còn dùng được.</p>
      <div className="pb-shipment-heading">
        <button type="button" className="pw-secondary" onClick={() => setStep('idle')}>Giữ vận đơn</button>
        <button type="button" className="pw-primary pc-danger" onClick={() => void send('submit')}>Xác nhận hủy vận đơn</button>
      </div>
    </dialog></>}
    {props.children}
  </>;
}

import { BookingSteps } from './ShipmentEntryFields';
import { ShipmentCodStatus } from './MerchantStatement';
import { unifiedCod } from './merchant-statement-target';
import { ShipmentProgress } from './ShipmentProgress';
import { ShipmentCancellation } from './ShipmentCancellation';
import { ShipmentReturn } from './ShipmentReturn';
import './shipment-return.css';
import { ShipmentPickup } from './ShipmentPickup';
import { PickupSchedule, pickupTimeLabel, samePickup } from './PickupSchedule';
import type { PickupSlot, PickupTime, ExtraService } from './client';
import { quoteMatchesDraft } from './business-shipping-tools';
import { areaName, counterName, routeName, roadServices, serviceLabel, bookedService } from './pilot-locations';
import { matchesQuotedRoute, sameQuoteSnapshot, parcelServiceIssues, quotedFeeBreakdown, quoteMatchesParcels } from './shipping-entry';
import { ShipmentManagement } from './ShipmentManagement';
import { ShipmentTrackingBoundary } from './PrivateShipmentTimeline';
import { HandlingBadge, HandlingDetail, useShipmentHandling } from './ShipmentHandling';
import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import type { ReactNode } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import { detailTabs, managementReturn, shipmentDate } from './shipment-management';
import type { PilotCatalog, PilotRoute, PilotQuoteView, PilotShipmentView, ShippingDraft, BusinessPreparation, BusinessQuoteView } from './client';
import type { BusinessContext } from './business-data';

export const pilotMoney = (amount: number) => amount.toLocaleString('vi-VN') + ' VND';
function errorMessage(error: unknown) { const code = error instanceof CustomerApiError ? error.code : ''; return ({ PICKUP_SLOT_UNAVAILABLE: 'Khung giờ đã hết chỗ. Hãy cập nhật lịch và chọn giờ khác.', PICKUP_UNAVAILABLE: 'Chưa thể xác nhận lịch lấy hàng. Vui lòng kiểm tra kết quả.', PILOT_DISABLED: 'Pilot chưa được mở trong môi trường này.', UNSUPPORTED_ROUTE: 'Tuyến này không nằm trong bốn tuyến mô phỏng được hỗ trợ.', PARCEL_NOT_ELIGIBLE: 'Kiện hàng vượt giới hạn trọng lượng, kích thước hoặc chu vi của dịch vụ.', ORDINARY_GOODS_REQUIRED: 'Cần xác nhận hàng thông thường; pilot không nhận hàng cấm, nguy hiểm, dễ hỏng hoặc cần điều kiện đặc biệt.', PRECONDITION_STALE: 'Bản nháp đã thay đổi. Hãy tải lại và lấy báo giá mới.', QUOTE_EXPIRED: 'Báo giá đã hết hạn. Hãy lấy báo giá mới.', QUOTE_CONSUMED: 'Báo giá đã được sử dụng. Hãy kiểm tra danh sách vận đơn.', DRAFT_ALREADY_BOOKED: 'Bản nháp này đã được đặt. Hãy kiểm tra danh sách vận đơn.', IDEMPOTENCY_CONFLICT: 'Mã thao tác đã gắn với một yêu cầu khác.', RESOURCE_NOT_FOUND: 'Dữ liệu không còn khả dụng trong tài khoản này.', OUTCOME_UNKNOWN: 'Chưa xác định kết quả. Kiểm tra kết quả trước khi gửi thao tác mới.', RESPONSE_INVALID: 'Không xác thực được dữ liệu trả về.', VALIDATION_FAILED: 'Thông tin chưa hợp lệ. Hãy kiểm tra lại.' } as Record<string, string>)[code] ?? 'Không thể hoàn tất yêu cầu. Vui lòng thử lại sau.'; }

export function PilotBookingPanel({ draft, onEdit, preferredRoute, business, existingQuoteId, returnTo }: { returnTo?: string; existingQuoteId?: string; draft: ShippingDraft | BusinessPreparation; business?: BusinessContext; onEdit?: () => void; preferredRoute?: { originCode: string; destinationCode: string } }) {
  const [catalog, setCatalog] = useState<Omit<PilotCatalog, 'bookingEnabled'> & { bookingEnabled: boolean }>(), [loadError, setLoadError] = useState(''), [revision, setRevision] = useState(0), [origin, setOrigin] = useState(''), [destination, setDestination] = useState(''), [ordinary, setOrdinary] = useState(false);
  const [quote, setQuote] = useState<PilotQuoteView | BusinessQuoteView>(), [remaining, setRemaining] = useState(0), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [error, setError] = useState('');
  const [collectCash, setCollectCash] = useState(false);
  const [cashInput, setCashInput] = useState('');
  const codLimit = !business || business.permissions.includes('shipment.finance.read')
    && business.permissions.includes('shipment.book') && business.permissions.includes('shipment.draft.write')
    && business.permissions.includes('shipment.draft.read') && business.permissions.includes('shipment.quote')
    ? catalog?.codMaximumVnd : undefined;
  const amount = collectCash && codLimit && /^[1-9][0-9]*$/.test(cashInput)
    && Number.isSafeInteger(Number(cashInput)) && Number(cashInput) <= codLimit ? Number(cashInput) : undefined;
  const invalidAmount = collectCash && amount === undefined;
  const quotedCash = quote?.codAmountVnd;
  const [service, setService] = useState<ExtraService>();
  const [pickup, setPickup] = useState(false);
  const [slot, setSlot] = useState<PickupSlot>();
  function selectSlot(next?: PickupSlot) {
    setSlot(next);
    setQuote(undefined);
    setError('');
  }
  const review = useRef<HTMLDialogElement>(null);
  const pending = useRef<{ kind: 'quote'; key: string; tariff: string; route: PilotRoute; slot?: PickupSlot; amount?: number } | { kind: 'booking'; key: string; amount?: number; accepted: (PilotQuoteView | BusinessQuoteView)['quote']; pickup?: PickupTime } | undefined>(undefined), running = useRef(false), mounted = useRef(true), navigate = useNavigate();
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  useEffect(() => { let active = true; setLoadError(''); (business ? customerClient.readBusinessCatalog(business).then(c => { if (!c.quoteEnabled || !c.tariff) throw new CustomerApiError('PILOT_DISABLED'); return { ...c, quoteEnabled: true as const, tariff: c.tariff }; }) : customerClient.readPilotCatalog()).then(c => { if (active) { setCatalog(c); if (!existingQuoteId) { setService(undefined); setSlot(undefined); setPickup(false); setQuote(undefined); setOrigin(preferredRoute?.originCode ?? c.coverage.routes[0]?.originCode ?? ''); setDestination(preferredRoute?.destinationCode ?? c.coverage.routes[0]?.destinationCode ?? ''); } } }).catch(e => { if (active) setLoadError(errorMessage(e)); }); return () => { active = false; }; }, [revision, preferredRoute?.originCode, preferredRoute?.destinationCode, business, existingQuoteId]);
  useEffect(() => {
    if (!business || !existingQuoteId) return; let active = true;
    void customerClient.readBusinessQuote(business, existingQuoteId).then(q => {
      if (!quoteMatchesDraft(q, draft as BusinessPreparation)) throw new CustomerApiError('RESPONSE_INVALID');
      if (active) {
        setCollectCash(q.codAmountVnd !== undefined);
        setCashInput(q.codAmountVnd?.toString() ?? '');
        setQuote(q); setPickup(!!q.pickup); setOrigin(q.quote.route.originCode); setDestination(q.quote.route.destinationCode); }
    }).catch(e => { if (active) { setQuote(undefined); setError(errorMessage(e)); } });
    return () => { active = false; };
  }, [business, existingQuoteId, draft]);
  useEffect(() => { if (!quote) return; const initial = Date.parse(quote.quote.expiresAt) - Date.parse(quote.serverTime), start = performance.now(); const tick = () => setRemaining(Math.max(0, Math.ceil((initial - (performance.now() - start)) / 1000))); tick(); const interval = window.setInterval(tick, 1000); return () => window.clearInterval(interval); }, [quote]);
  useEffect(() => { if (!uncertain) return; const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); }; window.addEventListener('beforeunload', warn); return () => window.removeEventListener('beforeunload', warn); }, [uncertain]);
  function rejected(e: unknown) { const unknown = e instanceof CustomerApiError && (e.code === 'OUTCOME_UNKNOWN' || e.status >= 500); setUncertain(unknown); setError(errorMessage(unknown ? new CustomerApiError('OUTCOME_UNKNOWN') : e)); if (!unknown) pending.current = undefined; if (e instanceof CustomerApiError && ['QUOTE_EXPIRED', 'QUOTE_CONSUMED', 'PRECONDITION_STALE', 'PICKUP_SLOT_UNAVAILABLE'].includes(e.code)) setQuote(v => v ? { ...v, usable: false } : v); }
  function verifyQuote(view: PilotQuoteView | BusinessQuoteView, requested: PilotRoute, tariff: string, selected?: PickupSlot) {
    const q = view.quote;
    const matchesDraft = 'preparationId' in q
      ? 'organizationId' in draft && q.creatorAccountId === customerClient.getSnapshot().subject?.accountId
        && quoteMatchesDraft({ ...view, quote: q }, draft)
      : 'accountId' in draft && q.draftId === draft.id && q.draftVersion === draft.version
        && quoteMatchesParcels(q, draft.input.parcels);
    const expected = selected ? { ...requested, dropOffCode: null } : requested;
    if (q.tariffVersion !== tariff || !matchesDraft || !matchesQuotedRoute(q, expected) || !samePickup(view.pickup, selected)) {
      // A successful POST may already have committed. Only the original receipt may resolve it.
      throw new CustomerApiError('OUTCOME_UNKNOWN');
    }
  }

  async function price() {
    if (running.current || pending.current || !catalog || !route || !ordinary || invalidAmount || (pickup && collectCash && !catalog.pickupCodEnabled) || (pickup && (!catalog.pickupEnabled || !slot))
        || !selectedTariff || parcelServiceIssues(draft.input.parcels, selectedTariff).length) return;
    running.current = true;
    setBusy(true);
    setError('');
    setQuote(undefined);
    const key = crypto.randomUUID();
    pending.current = { kind: 'quote', key, route, slot, amount, tariff: selectedTariff.version };
    try {
      const view = business
        ? await customerClient.createBusinessQuote(business, draft as BusinessPreparation, origin, destination, ordinary, key, slot ?? amount, service, slot ? amount : undefined)
        : await customerClient.createPilotQuote(draft.id, draft.version, origin, destination, ordinary, key, slot, service, amount);
      verifyQuote(view, route, selectedTariff.version, slot);
      if (view.codAmountVnd !== amount) throw new CustomerApiError('OUTCOME_UNKNOWN');
      if (mounted.current) { pending.current = undefined; setQuote(view); }
    } catch (error) {
      if (mounted.current) rejected(error);
    } finally {
      running.current = false;
      if (mounted.current) setBusy(false);
    }
  }
  const session = useSyncExternalStore(customerClient.subscribe, customerClient.getSnapshot);
  const route = catalog?.coverage.routes.find(r => r.originCode === origin && r.destinationCode === destination);
  const local = route?.classification === 'LOCAL';
  const offers = origin === 'SIM-A1' && (destination === 'SIM-A2' || local)
    && ((!pickup && !collectCash) || (destination === 'SIM-A2' && catalog?.roadOptionsEnabled))
    ? catalog?.dropOffOffers : undefined;
  const card = service ? offers?.[service] : catalog?.tariff;
  const selectedTariff = local && (!card?.local || pickup || collectCash) ? undefined : card;
  const issues = selectedTariff ? parcelServiceIssues(draft.input.parcels, selectedTariff) : [];
  const issuedService = quote && bookedService(quote.quote.tariffVersion);
  const quotedService = issuedService && issuedService !== 'ROAD_STANDARD' ? issuedService :
    (Object.keys(offers ?? {}) as ExtraService[]).find(code => quote && offers?.[code]?.version === quote.quote.tariffVersion);
  const quotedTariff = quotedService ? offers?.[quotedService] : catalog?.tariff;
  const expectedRoute = pickup && route ? { ...route, dropOffCode: null } : route;
  const quoteProblem = quote && 'creatorAccountId' in quote.quote && quote.quote.creatorAccountId !== session.subject?.accountId
    ? 'Bạn đang xem báo giá của đồng nghiệp. Hãy lấy báo giá mới bằng tài khoản của bạn để đặt đơn.'
    : quote && !matchesQuotedRoute(quote.quote, expectedRoute)
      ? 'Tuyến hoặc điểm bàn giao đã thay đổi. Hãy chọn lại tuyến và lấy báo giá mới.'
      : undefined;
  const canBook = !busy && !uncertain && !!quote?.usable && !quoteProblem && remaining > 0
    && !invalidAmount && amount === quotedCash && ordinary && !!catalog?.bookingEnabled && issues.length === 0
    && !!quote.pickup === pickup && (!pickup || !!catalog.pickupEnabled);
  function openShipment(id: string) {
    const base = business ? '/merchant/' + business.organizationId : '/personal';
    const back = business && returnTo ? '?' + new URLSearchParams({ returnTo }) : '';
    navigate(base + '/shipments/' + id + back, { replace: true });
  }
  async function book() {
    if (running.current || pending.current || !quote || !canBook || session !== customerClient.getSnapshot()) return;
    running.current = true;
    setBusy(true);
    setError('');
    const key = crypto.randomUUID();
    pending.current = { kind: 'booking', key, amount, accepted: quote.quote, pickup: quote.pickup };
    try {
      const result = await (business
        ? customerClient.confirmBusinessBooking(business, draft as BusinessPreparation, quote.quote.id, key)
        : customerClient.confirmPilotBooking(draft.id, draft.version, quote.quote.id, key));
      if (result.codAmountVnd !== amount || !sameQuoteSnapshot(quote.quote, result.shipment.quote) || !samePickup(result.pickup, quote.pickup))
        throw new CustomerApiError('OUTCOME_UNKNOWN');
      if (mounted.current) {
        pending.current = undefined;
        openShipment(result.shipment.id);
      }
    } catch (error) {
      if (mounted.current) rejected(error);
    } finally {
      running.current = false;
      if (mounted.current) setBusy(false);
    }
  }
  async function resolve() {
    if (running.current || !pending.current) return;
    running.current = true;
    setBusy(true);
    const request = pending.current;
    try {
      if (request.kind === 'quote') {
        const receipt = business
          ? await customerClient.businessShippingReceipt(business, 'quote', request.key)
          : await customerClient.pilotQuoteReceipt(request.key);
        const view = business
          ? await customerClient.readBusinessQuote(business, receipt.targetId)
          : await customerClient.readPilotQuote(receipt.targetId);
        verifyQuote(view, request.route, request.tariff, request.slot);
        if (view.codAmountVnd !== request.amount) throw new CustomerApiError('RESPONSE_INVALID');
        if (mounted.current) {
          pending.current = undefined;
          setQuote(view);
          setUncertain(false);
          setError('');
        }
      } else {
        const receipt = business
          ? await customerClient.businessShippingReceipt(business, 'booking', request.key)
          : await customerClient.pilotBookingReceipt(request.key);
        const { shipment, pickup: bookedTime, codAmountVnd } = business
          ? await customerClient.readBusinessShipment(business, receipt.targetId)
          : await customerClient.readPilotShipment(receipt.targetId);
        if (('preparationId' in shipment ? shipment.preparationId : shipment.draftId) !== draft.id
            || codAmountVnd !== request.amount || !sameQuoteSnapshot(request.accepted, shipment.quote) || !samePickup(bookedTime, request.pickup)) throw new CustomerApiError('RESPONSE_INVALID');
        if (mounted.current) {
          pending.current = undefined;
          openShipment(shipment.id);
        }
      }
    } catch {
      if (mounted.current) setError('Chưa xác nhận được kết quả. Giữ nguyên trang và kiểm tra lại, không gửi thao tác mới.');
    } finally {
      running.current = false;
      if (mounted.current) setBusy(false);
    }
  }
  return <section className="pw-panel pb-panel" aria-labelledby="pilot-booking-title">
    <BookingSteps step={quote?.usable && !quoteProblem && remaining > 0 ? 3 : 2} />
    <h2 id="pilot-booking-title">Dịch vụ và lịch gửi</h2><p className="pw-small">Chọn khu vực gửi và nhận theo địa chỉ trên bản nháp.</p>{onEdit && <button type="button" className="pw-secondary pb-edit" disabled={busy || uncertain} onClick={() => { if (!running.current && !pending.current) onEdit(); }}>← Chỉnh sửa thông tin</button>}
    {loadError ? <div className="cp-notice cp-error"><p role="alert">{loadError}</p><button className="pw-secondary" onClick={() => setRevision(v => v + 1)}>Tải lại dịch vụ pilot</button></div> : !catalog ? <p role="status">Đang tải dịch vụ và tuyến pilot…</p> : <>
      <div className="pb-options">
      <fieldset disabled={busy || uncertain}><div className="pb-route"><div><label htmlFor="pilot-origin">Khu vực gửi (mô phỏng)</label><select id="pilot-origin" value={origin} onChange={e => { const value = e.target.value; setOrigin(value); setDestination(catalog.coverage.routes.find(r => r.originCode === value)?.destinationCode ?? ''); selectSlot(); }}>{catalog.coverage.areas.filter(a => catalog.coverage.routes.some(r => r.originCode === a.code)).map(a => <option key={a.code} value={a.code}>{areaName(a.code, a.label)}</option>)}</select></div><div><label htmlFor="pilot-destination">Khu vực nhận (mô phỏng)</label><select id="pilot-destination" value={destination} onChange={e => { setDestination(e.target.value); selectSlot(); }}>{catalog.coverage.routes.filter(r => r.originCode === origin && (r.classification !== 'LOCAL' || catalog.tariff.local)).map(r => <option key={r.destinationCode} value={r.destinationCode}>{areaName(r.destinationCode, catalog.coverage.areas.find(a => a.code === r.destinationCode)?.label)}</option>)}</select></div></div>
        {offers && <div className="pb-services" role="group" aria-label="So sánh dịch vụ theo tuyến">
          {(['ROAD_ECO', 'ROAD_STANDARD', 'ROAD_EXPRESS'] as const).map(code => {
            const tariff = code === 'ROAD_STANDARD' ? catalog.tariff : offers[code];
            const amount = local ? tariff?.local?.firstVnd : tariff?.intraFirstVnd;
            if (amount == null) return null;
            const active = (service ?? 'ROAD_STANDARD') === code;
            return <button key={code} type="button" aria-pressed={active} onClick={() => {
              if (active) return;
              setService(code === 'ROAD_STANDARD' ? undefined : code);
              selectSlot();
            }}>
              <strong>{roadServices[code]}</strong>
              <span>{pilotMoney(amount)}</span>
              <small>500 g đầu tiên</small>
            </button>;
          })}
        </div>}
        {(offers || service) && <div className="pb-route">
          <div><label htmlFor="pilot-service">Dịch vụ vận chuyển</label>
            <select id="pilot-service" value={service ?? 'ROAD_STANDARD'} onChange={e => {
              setService(e.target.value === 'ROAD_STANDARD' ? undefined : e.target.value as ExtraService);
              selectSlot();
            }}>
              <option value="ROAD_STANDARD">{roadServices.ROAD_STANDARD}</option>
              {(['ROAD_ECO', 'ROAD_EXPRESS'] as const).filter(code => (local ? offers?.[code]?.local : offers?.[code]) || service === code).map(code =>
                <option value={code} key={code} disabled={!offers?.[code] || (local && !offers[code]?.local)}>{roadServices[code]}</option>)}
            </select>
          </div>
          {selectedTariff ? <p>{local ? 'Nội tỉnh' : 'Liên tỉnh cùng vùng'} · {pilotMoney(local ? selectedTariff.local!.firstVnd : selectedTariff.intraFirstVnd)} cho 500 g đầu mỗi kiện, thêm {pilotMoney(local ? selectedTariff.local!.stepVnd : selectedTariff.intraStepVnd)} mỗi 500 g tiếp theo.</p>
            : <p role="alert">Dịch vụ đã chọn chưa hỗ trợ tuyến hoặc phương thức này. Hãy chọn lại dịch vụ.</p>}
        </div>}
        {offers && <p className="pw-small">Mục tiêu phát lần đầu trước 18h, sau {service === 'ROAD_ECO' ? 3 : service === 'ROAD_EXPRESS' ? 1 : 2} ngày tính từ ngày nhận đủ kiện. Từ 16h tính sang ngày kế tiếp, theo giờ Việt Nam.</p>}
        {catalog.pickupEnabled && <div className="pb-method" role="radiogroup" aria-label="Cách gửi hàng">
          {(['drop-off', 'pickup'] as const).map(method => {
            const atHome = method === 'pickup';
            return <label key={method}>
              <input type="radio" name="pilot-method" value={method} checked={pickup === atHome} disabled={atHome && local}
                onChange={() => {
                  setPickup(atHome);
                  if (atHome && !catalog.pickupCodEnabled) { setCollectCash(false); setCashInput(''); }
                  selectSlot();
                }} />
              <span>{atHome ? 'Lấy tại địa chỉ người gửi' : 'Gửi tại bưu cục'}</span>
            </label>;
          })}
        </div>}
        {pickup ? (route && catalog.pickupEnabled
          ? <PickupSchedule key={[draft.id, draft.version, origin, destination, service].join('/')} draft={draft} service={service}
              business={business} origin={origin} destination={destination} selected={slot} onSelect={selectSlot} />
          : <p role="alert">Lịch lấy hàng hiện không khả dụng.</p>)
          : <p>Gửi tại <strong>{route ? counterName(route.dropOffCode) : 'điểm chưa xác định'}</strong> · Mô phỏng</p>}
        <p className="pw-small">Tối đa {catalog.tariff.maxParcels} kiện; {catalog.tariff.maxActualGrams / 1000} kg/kiện; mỗi chiều {catalog.tariff.maxDimensionMm / 10} cm; L + 2(W + H) ≤ {catalog.tariff.maxGirthMm / 10} cm.</p>{issues.length > 0 && <div className="pb-eligibility" role="alert"><h3>Cần điều chỉnh kiện trước khi báo giá</h3><ul>{issues.map(issue => <li key={issue}>{issue}</li>)}</ul><p>Bản nháp vẫn được giữ. Hãy chỉnh sửa số đo hoặc tách kiện; Backend sẽ kiểm tra lại khi lấy báo giá.</p></div>}
        {local && (pickup || collectCash) && <p role="alert">Tuyến nội tỉnh chỉ nhận đơn gửi tại quầy không thu hộ. Hãy đổi cách gửi hoặc bỏ thu hộ.</p>}
        {(!pickup || catalog.pickupCodEnabled) && codLimit !== undefined && (!local || collectCash) && <>
          <label className="ab-checkbox pb-attestation">
            <input type="checkbox" checked={collectCash} onChange={event => {
              setCollectCash(event.target.checked);
              setCashInput('');
              setQuote(undefined);
            }} />
            <span>Thu hộ người gửi (COD)</span>
          </label>
          {collectCash && <div className="pb-route">
            <div>
              <label htmlFor="business-cod-amount">Số tiền thu hộ (VND)</label>
              <input id="business-cod-amount" type="text" inputMode="numeric" autoComplete="off"
                value={cashInput} aria-describedby="business-cod-hint"
                aria-invalid={invalidAmount && cashInput.length > 0}
                onChange={event => { setCashInput(event.target.value); setQuote(undefined); }} />
            </div>
            <p className="pw-small" id="business-cod-hint" aria-live="polite">
              {amount === undefined ? `Nhập số nguyên từ 1 đến ${pilotMoney(codLimit)}, không dùng dấu phân cách.`
                : `Thu một lần ${pilotMoney(amount)} khi giao đủ ${draft.input.parcels.length} kiện.`}
              {' '}Tiền mặt mô phỏng, tách riêng với cước vận chuyển.
              {pickup && ' Bưu tá không thu COD khi lấy hàng.'}
            </p>
          </div>}
        </>}
        <label className="ab-checkbox pb-attestation"><input type="checkbox" checked={ordinary} onChange={e => { setOrdinary(e.target.checked); if (!e.target.checked) setQuote(undefined); }} /><span>Tôi xác nhận chỉ khai hàng thông thường; không có hàng cấm, nguy hiểm, dễ hỏng hoặc cần điều kiện đặc biệt.</span></label><button className="pw-secondary" disabled={!ordinary || !selectedTariff || invalidAmount || !route || issues.length > 0 || (pickup && !slot)} type="button" onClick={() => { void price(); }}>{busy ? 'Đang xử lý…' : quote ? 'Lấy báo giá mới' : 'Lấy báo giá mô phỏng'}</button></fieldset>
      {error && <p className="cp-notice cp-error" role="alert">{error}</p>}{uncertain && <button className="pw-secondary" disabled={busy} onClick={() => { void resolve(); }}>Kiểm tra kết quả {pending.current?.kind === 'booking' ? 'booking' : 'báo giá'}</button>}
      {quoteProblem && <p role="alert" className="cp-notice cp-error">{quoteProblem}</p>}
      </div>
      {quote && <div className="pb-quote"><div className="pw-panel-heading"><h3>Chi tiết cước mô phỏng{quotedService && ' · ' + roadServices[quotedService]}</h3><span role="timer" aria-label="Thời hạn báo giá">{quote.usable && remaining > 0 ? `${Math.floor(remaining / 60).toString().padStart(2, '0')}:${(remaining % 60).toString().padStart(2, '0')}` : 'Báo giá không còn hiệu lực'}</span></div>{quote.quote.feeLines.map(line => <div className="pb-fee-line" key={line.parcelNumber}><span><strong>Kiện {line.parcelNumber}</strong><small>Thực {line.actualGrams / 1000} kg · Tính cước {line.chargeableGrams / 1000} kg</small>{(() => { const parts = quotedFeeBreakdown(quote.quote, line, quotedTariff ?? catalog.tariff); return parts && <small>Cước đầu: {pilotMoney(parts.base)}{parts.steps > 0 ? ` + ${parts.steps} bậc tiếp: ${pilotMoney(parts.additional)}` : ''}</small>; })()}</span><strong>{pilotMoney(line.feeVnd)}</strong></div>)}<div className="pb-total"><span>Tổng cước mô phỏng</span><strong>{pilotMoney(quote.quote.totalVnd)}</strong></div>{quotedCash !== undefined && <div className="pb-fee-line">
        <span>Người nhận trả khi giao đủ kiện<small>Thu hộ COD · tiền mặt mô phỏng</small></span>
        <strong>{pilotMoney(quotedCash)}</strong>
      </div>}<dl className="se-facts pb-policy-summary"><div><dt>Người trả cước</dt><dd>Người gửi</dd></div><div><dt>Phụ phí / dịch vụ bổ sung</dt><dd>{quote.pickup ? pilotMoney(quote.pickup.surchargeVnd) : 'Không áp dụng'}</dd></div>{quote.pickup && <div><dt>Lấy hàng theo lịch</dt><dd>{pickupTimeLabel(quote.pickup)}</dd></div>}<div><dt>Thuế / chứng từ</dt><dd>Cước mô phỏng, không phải hóa đơn thuế</dd></div><div><dt>ETA</dt><dd>Chưa có cam kết thời gian giao</dd></div></dl><p className="pw-small">Cước được tính theo số lớn hơn giữa trọng lượng thực và quy đổi, làm tròn lên từng {(quotedTariff ?? catalog.tariff).stepGrams} g/kiện. Giá trị khai báo không phải bảo hiểm.</p><p className="pb-unpaid">Sau xác nhận: chờ bàn giao · UNPAID, chưa thu tiền.</p><p className="pw-small">Kiểm tra thông tin trước khi đặt. Đặt đơn thành công chưa xác nhận việc nhận hay giao hàng. {quote.quote.tariffVersion} · {quote.quote.route.datasetVersion}.</p><button type="button" className="pw-primary" aria-haspopup="dialog" disabled={!canBook} onClick={() => review.current?.showModal()}>Xác nhận đặt vận đơn mô phỏng</button>
        <dialog key={quote.quote.id} className="pb-review" ref={review} aria-labelledby="pb-review-title">
          <header><h3 id="pb-review-title">{business ? 'Tạo đơn cho ' + business.displayName + '?' : 'Xác nhận đơn gửi'}</h3>
            <button type="button" aria-label="Đóng" onClick={() => review.current?.close()}>×</button>
          </header>
          <dl>
            {'sourceOrderReference' in draft && draft.sourceOrderReference && <div><dt>Mã đơn nguồn</dt><dd>{draft.sourceOrderReference}</dd></div>}
            <div><dt>Người nhận</dt><dd>{draft.input.recipient.name}</dd></div>
            <div><dt>Kiện hàng</dt><dd>{draft.input.parcels.length} kiện</dd></div>
            <div><dt>Dịch vụ</dt><dd>{serviceLabel(quotedService ?? issuedService ?? (quote.quote.tariffVersion === catalog.tariff.version ? 'ROAD_STANDARD' : undefined))}</dd></div>
            <div><dt>{quote.pickup ? 'Giờ lấy' : 'Cách gửi'}</dt><dd>{quote.pickup ? pickupTimeLabel(quote.pickup) : 'Gửi tại bưu cục'}</dd></div>
            <div><dt>Cước mô phỏng</dt><dd>{pilotMoney(quote.quote.totalVnd)}</dd></div>
            {quotedCash !== undefined && <div><dt>Thu hộ khi giao đủ</dt><dd>{pilotMoney(quotedCash)}</dd></div>}
          </dl>
          <p className="pb-review-warning" role="status">{canBook ? 'Người gửi trả cước. Xác nhận sẽ tạo vận đơn mô phỏng, chưa thu tiền.' : 'Báo giá không còn khả dụng. Quay lại để kiểm tra.'}</p>
          <footer>
            <button type="button" className="pw-secondary" onClick={() => review.current?.close()}>Quay lại</button>
            <button type="button" className="pw-primary" disabled={!canBook} onClick={() => { review.current?.close(); void book(); }}>Xác nhận tạo đơn</button>
          </footer>
        </dialog>
      </div>}
    </>}
  </section>;
}

export function PersonalShipmentManagement({ lookup = false, draftView }: { lookup?: boolean; draftView?: ReactNode }) {
  return <ShipmentManagement lookup={lookup} draftView={draftView} />;
}
export function PilotShipmentDetail() {
  const { id = '' } = useParams();
  return <ShipmentTrackingBoundary key={id}><ShipmentDetail id={id} /></ShipmentTrackingBoundary>;
}
function ShipmentDetail({ id }: { id: string }) {
  const [detailParameters, setDetailParameters] = useSearchParams(), location = useLocation();
  const candidate = (location.state as { analyticsReturn?: unknown } | null)?.analyticsReturn;
  const analyticsReturn = typeof candidate === 'string' && candidate.length <= 4096 && /^\/personal\/(?:overview(?:\/(?:shipments|status|services|routes|fees|parcels))?|billing|reports|statements)(?:\?[^#]*)?$/.test(candidate) ? candidate : undefined;
  const listReturn = managementReturn((location.state as { managementReturn?: unknown } | null)?.managementReturn);
  const [data, setData] = useState<PilotShipmentView>(), [error, setError] = useState(''), [revision, setRevision] = useState(0), navigate = useNavigate();
  const source = useShipmentHandling(id, !!data, data?.shipment);
  const tabIndex = detailTabs.indexOf(detailParameters.get('tab') as typeof detailTabs[number]), tab = tabIndex < 0 ? 0 : tabIndex;
  function selectTab(index: number) { const next = new URLSearchParams(detailParameters); if (index === 0) next.delete('tab'); else next.set('tab', detailTabs[index]); setDetailParameters(next, { replace: true, state: location.state }); }
  useEffect(() => { let active = true; setData(undefined); setError(''); customerClient.readPilotShipment(id).then(v => { if (active) setData(v); }).catch(async e => { if (e instanceof CustomerApiError && e.status === 404) { try { const legacy = await customerClient.readShippingDraft(id); if (active) navigate('/personal/drafts/' + legacy.id, { replace: true }); return; } catch { /* Only known404 permits legacy read fallback, never a mutation. */ } } if (active) setError(errorMessage(e)); }); return () => { active = false; }; }, [id, revision, navigate]);
  function focusTab(index: number) {
    selectTab(index);
    document.getElementById('pilot-detail-tab-' + index)?.focus();
  }
  const tabs = ['Tổng quan', 'Kiện hàng', 'Hành trình', 'Lấy hàng & Giao hàng', 'Cước & COD', 'Chứng từ', 'Yêu cầu & Hỗ trợ', 'Lịch sử'];
  return <section className="sd-page pc-shipment"><div className="pw-page-heading"><div><h1 tabIndex={-1}>Chi tiết vận đơn</h1></div><Link className="pw-secondary" to={analyticsReturn ?? listReturn ?? '/personal/shipments'} state={location.state}>{analyticsReturn ? /^\/personal\/overview(?:\?|$)/.test(analyticsReturn) ? 'Về Tổng quan' : 'Quay lại danh sách' : listReturn?.startsWith('/personal/labels') ? 'Danh sách nhãn' : listReturn?.startsWith('/personal/lookup') ? 'Về tra cứu' : 'Danh sách vận đơn'}</Link></div>
    {error ? <div className="cp-notice cp-error"><p role="alert">{error}</p><button onClick={() => setRevision(v => v + 1)}>Tải lại chi tiết vận đơn</button></div> : !data ? <p role="status">Đang tải vận đơn…</p> : <ShipmentCancellation key={id} shipment={data.shipment} handling={source.value}>
      <div className="pb-shipment-heading pc-shipment-heading"><h2 className="pb-code">{data.shipment.code}</h2><HandlingBadge source={source} /><span className="pb-unpaid">UNPAID</span><button type="button" className="sd-link" onClick={source.reload}>Làm mới trạng thái</button></div>
      <div className="sd-tabs" role="tablist" aria-label="Chi tiết vận đơn">{tabs.map((name, i) => <button role="tab" tabIndex={tab === i ? 0 : -1} aria-selected={tab === i} aria-controls="pilot-detail-panel" id={'pilot-detail-tab-' + i} key={name} onClick={() => selectTab(i)} onKeyDown={event => { const next = event.key === 'ArrowRight' ? (i + 1) % tabs.length : event.key === 'ArrowLeft' ? (i + tabs.length - 1) % tabs.length : event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length - 1 : undefined; if (next !== undefined) { event.preventDefault(); focusTab(next); } }}>{name}</button>)}</div>
      <div className="pc-pair">
      <div>
        {[0, 2, 7].includes(tab) && <section className="pc-card">
          <ShipmentProgress title={source.value?.state === 'AT_STATION' ? 'Đã tiếp nhận tại trạm' : 'Đã tạo vận đơn'}
            subtitle={routeName(data.shipment.quote.route.originCode, data.shipment.quote.route.destinationCode)}
            confirmed={source.value?.state === 'AT_STATION' ? 2 : 1} />
          <p>Thông tin lúc bàn giao. Xem các mốc mới nhất trong Hành trình.</p>
        </section>}
      <section className="pw-panel sd-detail" tabIndex={0} id="pilot-detail-panel" role="tabpanel" aria-labelledby={'pilot-detail-tab-' + tab}>
        {tab === 3 && data.pickup ? source.value?.state === 'AT_STATION'
          ? <><h2>Đã bàn giao tại Station</h2><p>Station đã nhận đủ {data.shipment.parcels.length} kiện. Không cần bàn giao lại.</p></>
          : <><h2>Lấy hàng tại địa chỉ người gửi</h2><ShipmentPickup key={data.shipment.id} shipment={data.shipment} /></> : [1, 2, 3, 5, 7].includes(tab) ? <HandlingDetail shipment={data.shipment} tab={tab} source={source} onViewTracking={() => focusTab(detailTabs.indexOf('tracking'))} /> : tab === 0 ? <>
          <h2>{data.shipment.input.reference ?? 'Thông tin vận đơn'}</h2><dl className="se-facts"><div><dt>Ngày Booking</dt><dd>{shipmentDate(data.shipment.createdAt)}</dd></div><div><dt>Dịch vụ / tuyến</dt><dd>{serviceLabel(bookedService(data.shipment.quote.tariffVersion))} · {routeName(data.shipment.quote.route.originCode, data.shipment.quote.route.destinationCode)}</dd></div><div><dt>Hình thức bàn giao</dt><dd>{data.pickup ? 'Lịch lúc đặt đơn · ' + pickupTimeLabel(data.pickup) : counterName(data.shipment.quote.route.dropOffCode ?? '')}</dd></div><div><dt>Số kiện</dt><dd>{data.shipment.parcels.length}</dd></div><div><dt>ETA</dt><dd>Chưa có cam kết thời gian giao</dd></div></dl>
          {data.shipment.input.instructions && <p className="se-review-note"><strong>Ghi chú:</strong> {data.shipment.input.instructions}</p>}<p className="pw-small">Thông tin được chụp tại Booking; thay đổi sổ địa chỉ không sửa vận đơn này. Customer không thể trực tiếp sửa Tracking hoặc hủy Shipment sau tiếp nhận.</p>
        </> : tab === 4 ? <>
          <h2>Cước xác nhận khi tạo đơn</h2>{data.shipment.quote.feeLines.map(line => <div className="pb-fee-line" key={line.parcelNumber}><span>Kiện {line.parcelNumber}<small>Thực {line.actualGrams / 1000} kg · Tính cước {line.chargeableGrams / 1000} kg</small></span><strong>{pilotMoney(line.feeVnd)}</strong></div>)}<div className="pb-total"><span>Nghĩa vụ người gửi</span><strong>{pilotMoney(data.obligation.amountVnd)}</strong></div><p className="pb-unpaid">{data.obligation.state} · Chưa thu tiền khi tạo đơn</p>
          {unifiedCod() && data.codAmountVnd !== undefined && <>
            <div className="pb-fee-line"><span>COD khi giao hàng</span><strong>{pilotMoney(data.codAmountVnd)}</strong></div>
            <ShipmentCodStatus context={null} shipment={data.shipment.id} expectedVnd={data.codAmountVnd} />
          </>}
          <button className="sd-link" type="button" onClick={() => focusTab(2)}>Xem hành trình và kiểm tra cước hiện tại</button>
          <small>{data.shipment.quote.tariffVersion} · {data.obligation.policyVersion}</small>
        </> : <><h2>Yêu cầu & Hỗ trợ</h2><p>Trao đổi với bộ phận hỗ trợ về vận đơn này. Yêu cầu hỗ trợ không tự thay đổi snapshot, hành trình hoặc cước.</p><Link className="pw-primary" to={'/personal/support?new=1&shipment=' + data.shipment.id}>Tạo yêu cầu cho vận đơn</Link><p>Hủy chỉ áp dụng trước tiếp nhận khi đủ điều kiện; Carrier xác minh riêng giao lại và hoàn hàng.</p><ShipmentReturn shipment={data.shipment} /><Link className="pw-secondary" to="/personal/support?view=help">Hướng dẫn & các quy trình hỗ trợ</Link></>}
      </section>
      </div>
      <aside className="pc-summary">
        <section className="pc-card"><h2>Thông tin giao nhận</h2>
          {(['sender', 'recipient'] as const).map(kind => {
            const contact = data.shipment.input[kind];
            return <div className="pc-contact" key={kind}>
              <div className="pc-row"><span>{kind === 'sender' ? 'Người gửi' : 'Người nhận'}</span><strong>{contact.name}</strong></div>
              <p>{contact.phone}</p><p>{contact.address.addressLine}, {contact.address.locality}, {contact.address.administrativeArea}</p>
            </div>;
          })}
          <p>Địa chỉ tự khai, chưa xác minh</p>
        </section>
        <section className="pc-card"><h2>Tóm tắt đơn gửi</h2>
          <div className="pc-illustrated pc-parcel"><strong>{data.shipment.parcels.length} kiện</strong><img alt="" src="/media/argo/parcel.png" /></div>
          <div className="pc-row"><span>Dịch vụ</span>{serviceLabel(bookedService(data.shipment.quote.tariffVersion))}</div>
          <div className="pc-row"><span>Cước xác nhận</span><strong>{pilotMoney(data.obligation.amountVnd)}</strong></div>
          <button type="button" className="pw-secondary" onClick={() => focusTab(6)}>Cần hỗ trợ →</button>
        </section>
      </aside>
      </div>
    </ShipmentCancellation>}
  </section>;
}

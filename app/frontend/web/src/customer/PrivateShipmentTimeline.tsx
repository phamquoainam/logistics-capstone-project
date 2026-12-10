import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { customerClient, CustomerApiError } from './client';
import type { BusinessContext } from './business-data';
import type { DeliveryTimeline as DeliveryPage, LinehaulTimeline } from './shipment-tracking';
import { summarizeParcelActivities } from './shipment-tracking';
import { shipmentDate } from './shipment-management';

type Shipment = { id: string; parcels: readonly { id: string; parcelNumber: number }[] };
export function PrivateShipmentTimeline({ shipment, context }: { shipment: Shipment; context?: BusinessContext }) {
  const scope = [context?.organizationId, context?.membershipId, context?.authorityVersion, shipment.id].join(':');
  return <><Timeline key={scope} shipment={shipment} context={context} /><DeliveryTimeline key={scope + ":delivery"} shipment={shipment} context={context} /></>;
}

function TrackingActions({ busy, reloadLabel, nextLabel, onReload, onNext }: {
  busy: boolean;
  reloadLabel: string;
  nextLabel: string;
  onReload: () => void;
  onNext?: () => void;
}) {
  const reload = useRef<HTMLButtonElement>(null);
  const next = useRef<HTMLButtonElement>(null);
  const restorePagingFocus = useRef(false);
  useLayoutEffect(() => {
    if (busy || !restorePagingFocus.current) return;
    restorePagingFocus.current = false;
    // Leave focus where the user moved it while the request was pending.
    if (document.activeElement === document.body) (next.current ?? reload.current)?.focus();
  }, [busy]);
  return <div className="sl-actions sl-tracking-actions">
    <button type="button" className="pw-secondary" ref={reload} aria-disabled={busy} onClick={() => {
      if (!busy) onReload();
    }}>{reloadLabel}</button>
    {onNext && <button type="button" className="pw-secondary" ref={next} disabled={busy} onClick={event => {
      restorePagingFocus.current = document.activeElement === event.currentTarget;
      onNext();
    }}>{nextLabel}</button>}
  </div>;
}

function Timeline({ shipment, context }: { shipment: Shipment; context?: BusinessContext }) {
  const [page, setPage] = useState<LinehaulTimeline>(), [busy, setBusy] = useState(true), [error, setError] = useState('');
  const epoch = useRef({ generation: 0 });
  const load = useCallback(async (previous?: LinehaulTimeline) => {
    const generation = ++epoch.current.generation, after = previous?.nextEventId ?? undefined;
    setBusy(true); setError(''); setPage(undefined);
    try {
      const parcels = shipment.parcels.map(p => p.id);
      const read = (schema: LinehaulTimeline['schemaVersion']) => context ? customerClient.readBusinessLinehaulTracking(context, shipment.id, parcels, after, schema) : customerClient.readPersonalLinehaulTracking(shipment.id, parcels, after, schema);
      const schema = previous?.schemaVersion ?? 'PRIVATE_LINEHAUL_TRACKING_2';
      let next: LinehaulTimeline;
      try { next = await read(schema); }
      catch (failure) {
        if (previous || schema !== 'PRIVATE_LINEHAUL_TRACKING_2' || !(failure instanceof CustomerApiError) || failure.status !== 503 || failure.code !== 'TRACKING_SOURCE_UNAVAILABLE') throw failure;
        // Preserve the existing handover view with an explicit limited-coverage
        // notice. Permission failures and malformed responses never fall back.
        next = await read('PRIVATE_LINEHAUL_TRACKING_1');
      }
      if (generation !== epoch.current.generation) return;
      const oldIds = new Set(previous?.events.map(e => e.id));
      if (previous && previous.schemaVersion !== next.schemaVersion || next.events.some(e => oldIds.has(e.id))) throw new CustomerApiError('RESPONSE_INVALID');
      const combined = { ...next, events: [...(previous?.events ?? []), ...next.events] };
      summarizeParcelActivities(combined, shipment.parcels);
      setPage(combined);
    } catch (failure) {
      if (generation !== epoch.current.generation) return;
      setPage(undefined);
      setError(failure instanceof CustomerApiError && failure.status === 401 ? 'Phiên đã hết hiệu lực. Hãy đăng nhập lại.' : failure instanceof CustomerApiError && (failure.status === 403 || failure.status === 404) ? 'Không có quyền xem hành trình này hoặc quyền truy cập đã thay đổi.' : 'Chưa tải được nguồn hành trình vận chuyển. Không suy đoán trạng thái; hãy thử lại.');
    } finally { if (generation === epoch.current.generation) setBusy(false); }
  }, [shipment, context]);
  useEffect(() => { const state = epoch.current; void load(); return () => { state.generation++; }; }, [load]);
  const summary = page && summarizeParcelActivities(page, shipment.parcels);
  return <section aria-label="Hành trình vận chuyển đã ghi nhận" aria-busy={busy}>
    <h3>Hành trình vận chuyển</h3>
    {busy && <p role="status">Đang đọc sự kiện vận chuyển…</p>}
    {error && <p role="alert">{error}</p>}
    {page?.schemaVersion === 'PRIVATE_LINEHAUL_TRACKING_1' && <p role="status">Hiện chỉ đọc được sự kiện bàn giao. Nguồn khởi hành, đến điểm nhận và tiếp nhận chưa sẵn sàng.</p>}
    {summary?.coverage === 'MORE_EVENTS' && <p>Chưa đọc hết lịch sử. Xem sự kiện tiếp theo trước khi tổng hợp ghi nhận gần nhất của từng kiện.</p>}
    {summary?.coverage === 'COMPLETE' && <section aria-label="Ghi nhận gần nhất theo kiện">
      <h4>Ghi nhận gần nhất theo kiện</h4>
      <p>{summary.sameLatest ? `${summary.items.length}/${shipment.parcels.length} kiện có cùng hoạt động ghi nhận gần nhất.` : 'Các kiện có hoạt động ghi nhận khác nhau hoặc chưa có sự kiện vận chuyển.'}</p>
      <dl>{summary.items.map(p => <div key={p.parcelNumber}><dt>Kiện {p.parcelNumber}</dt><dd>{p.latest ? <>
        <strong>{{ HANDOVER_CONFIRMED: 'Bàn giao cho tài xế', DEPARTED: 'Khởi hành', ARRIVED: 'Chuyến đã đến', RECEIVING_CONFIRMED: 'Tiếp nhận tại điểm' }[p.latest.type]} · {p.latest.siteCode}</strong>
        {' · '}<time dateTime={p.latest.occurredAt}>{shipmentDate(p.latest.occurredAt)}</time>
      </> : 'Chưa có sự kiện vận chuyển được ghi nhận.'}</dd></div>)}</dl>
      <p className="pw-small">Đây là hoạt động đã ghi nhận, không tự xác nhận nơi giữ hàng hiện tại, tiếp nhận đủ kiện hoặc giao hàng thành công.</p>
    </section>}
    {page && (page.events.length ? <ol className="sl-timeline">{page.events.map(e => <li key={e.id}>
      <strong>{{ HANDOVER_CONFIRMED: 'Đã bàn giao cho tài xế tại', DEPARTED: 'Đã khởi hành từ', ARRIVED: 'Đã đến', RECEIVING_CONFIRMED: 'Đã tiếp nhận tại' }[e.type]} {e.siteCode}</strong>
      <time dateTime={e.occurredAt}>{shipmentDate(e.occurredAt)}</time>
      <span>Kiện {e.parcelIds.map(id => shipment.parcels.find(p => p.id === id)!.parcelNumber).join(', ')} · {e.parcelIds.length}/{shipment.parcels.length} kiện của vận đơn</span>
      <span>{{ HANDOVER_CONFIRMED: 'Bàn giao không xác nhận đã khởi hành, đến đích hoặc giao hàng.', DEPARTED: 'Khởi hành chỉ phản ánh chặng vận chuyển đã được xác nhận.', ARRIVED: 'Đến điểm nhận không đồng nghĩa đã tiếp nhận các kiện.', RECEIVING_CONFIRMED: 'Chỉ các kiện được liệt kê đã được tiếp nhận; chưa xác nhận giao hàng.' }[e.type]}</span>
    </li>)}</ol> : <p>Chưa có sự kiện vận chuyển được ghi nhận từ nguồn hiện hành.</p>)}
    <TrackingActions busy={busy} reloadLabel="Tải lại hành trình" nextLabel="Xem sự kiện tiếp theo"
      onReload={() => { void load(); }} onNext={page?.nextEventId ? () => { void load(page); } : undefined} />
  </section>;
}


function DeliveryTimeline({ shipment, context }: { shipment: Shipment; context?: BusinessContext }) {
  const [page, setPage] = useState<DeliveryPage>(), [busy, setBusy] = useState(true), [error, setError] = useState('');
  const epoch = useRef({ generation: 0 });
  const load = useCallback(async (previous?: DeliveryPage) => {
    const generation = ++epoch.current.generation;
    setBusy(true); setError(''); setPage(undefined);
    try {
      const parcels = shipment.parcels.map(p => p.id), after = previous?.nextEventId ?? undefined;
      const next = context ? await customerClient.readBusinessDeliveryTracking(context, shipment.id, parcels, after) : await customerClient.readPersonalDeliveryTracking(shipment.id, parcels, after);
      if (generation !== epoch.current.generation) return;
      const events = [...(previous?.events ?? []), ...next.events];
      if (events.length > parcels.length || new Set(events.map(e => e.id)).size !== events.length || new Set(events.map(e => e.parcelIds[0])).size !== events.length
        || previous?.completion.complete && (!next.completion.complete || previous.completion.anchorEventId !== next.completion.anchorEventId || previous.completion.occurredAt !== next.completion.occurredAt)) throw new CustomerApiError('RESPONSE_INVALID');
      setPage({ ...next, events });
    } catch (failure) {
      if (generation !== epoch.current.generation) return;
      setPage(undefined);
      setError(failure instanceof CustomerApiError && failure.status === 401 ? 'Phiên đã hết hiệu lực. Hãy đăng nhập lại.' : failure instanceof CustomerApiError && (failure.status === 403 || failure.status === 404) ? 'Quyền xem kết quả giao hàng không còn hiệu lực.' : 'Chưa đọc được nguồn xác nhận giao hàng. Hãy thử lại; chưa thể xác nhận giao thành công.');
    } finally { if (generation === epoch.current.generation) setBusy(false); }
  }, [shipment, context]);
  useEffect(() => { const state = epoch.current; void load(); return () => { state.generation++; }; }, [load]);
  return <section aria-label="Xác nhận giao hàng đã ghi nhận" aria-busy={busy}>
    <h3>Kết quả giao hàng</h3>
    {busy && <p role="status">Đang đọc xác nhận giao hàng…</p>}
    {error && <p role="alert">{error}</p>}
    {page && <>
      <p role="status">{page.completion.complete ? <>Đã ghi nhận giao đủ tất cả {shipment.parcels.length} kiện.{' '}<time dateTime={page.completion.occurredAt}>{shipmentDate(page.completion.occurredAt)}</time></> : 'Chưa ghi nhận giao thành công cho đủ kiện của vận đơn.'}</p>
      {page.events.length ? <ol className="sl-timeline">{page.events.map(e => <li key={e.id}>
        <strong>Kiện {shipment.parcels.find(p => p.id === e.parcelIds[0])!.parcelNumber} · Đã ghi nhận giao thành công</strong>
        <time dateTime={e.occurredAt}>{shipmentDate(e.occurredAt)}</time>
      </li>)}</ol> : <p>Chưa có xác nhận giao hàng từ nguồn hiện hành.</p>}
      {page.nextEventId && <p>Còn xác nhận chưa hiển thị. Mỗi kiện giữ sự kiện gốc; thứ tự không được sắp lại theo đồng hồ.</p>}
    </>}
    <TrackingActions busy={busy} reloadLabel="Tải lại kết quả giao hàng" nextLabel="Xem xác nhận tiếp theo"
      onReload={() => { void load(); }} onNext={page?.nextEventId ? () => { void load(page); } : undefined} />
  </section>;
}

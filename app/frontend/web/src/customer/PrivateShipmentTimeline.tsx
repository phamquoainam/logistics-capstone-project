import { useCallback, useEffect, useRef, useState } from 'react';
import { customerClient, CustomerApiError } from './client';
import type { BusinessContext } from './business-data';
import type { LinehaulTimeline } from './shipment-tracking';
import { shipmentDate } from './shipment-management';

type Shipment = { id: string; parcels: readonly { id: string; parcelNumber: number }[] };
export function PrivateShipmentTimeline({ shipment, context }: { shipment: Shipment; context?: BusinessContext }) {
  const scope = [context?.organizationId, context?.membershipId, context?.authorityVersion, shipment.id].join(':');
  return <Timeline key={scope} shipment={shipment} context={context} />;
}
function Timeline({ shipment, context }: { shipment: Shipment; context?: BusinessContext }) {
  const [page, setPage] = useState<LinehaulTimeline>(), [busy, setBusy] = useState(true), [error, setError] = useState('');
  const epoch = useRef({ generation: 0 });
  const load = useCallback(async (previous?: LinehaulTimeline) => {
    const generation = ++epoch.current.generation, after = previous?.nextEventId ?? undefined;
    setBusy(true); setError(''); setPage(undefined);
    try {
      const parcels = shipment.parcels.map(p => p.id);
      const next = context ? await customerClient.readBusinessLinehaulTracking(context, shipment.id, parcels, after) : await customerClient.readPersonalLinehaulTracking(shipment.id, parcels, after);
      if (generation !== epoch.current.generation) return;
      const oldIds = new Set(previous?.events.map(e => e.id));
      if (next.events.some(e => oldIds.has(e.id))) throw new CustomerApiError('RESPONSE_INVALID');
      setPage({ ...next, events: [...(previous?.events ?? []), ...next.events] });
    } catch (failure) {
      if (generation !== epoch.current.generation) return;
      setPage(undefined);
      setError(failure instanceof CustomerApiError && failure.status === 401 ? 'Phiên đã hết hiệu lực. Hãy đăng nhập lại.' : failure instanceof CustomerApiError && (failure.status === 403 || failure.status === 404) ? 'Không có quyền xem hành trình này hoặc quyền truy cập đã thay đổi.' : 'Chưa tải được nguồn hành trình vận chuyển. Không suy đoán trạng thái; hãy thử lại.');
    } finally { if (generation === epoch.current.generation) setBusy(false); }
  }, [shipment, context]);
  useEffect(() => { const state = epoch.current; void load(); return () => { state.generation++; }; }, [load]);
  return <section aria-label="Hành trình vận chuyển đã ghi nhận" aria-busy={busy}>
    <h3>Hành trình vận chuyển</h3>
    {busy && <p role="status">Đang đọc sự kiện vận chuyển…</p>}
    {error && <p role="alert">{error}</p>}
    {page && (page.events.length ? <ol className="sl-timeline">{page.events.map(e => <li key={e.id}>
      <strong>Đã bàn giao cho tài xế tại {e.siteCode}</strong>
      <time dateTime={e.occurredAt}>{shipmentDate(e.occurredAt)}</time>
      <span>Kiện {e.parcelIds.map(id => shipment.parcels.find(p => p.id === id)!.parcelNumber).join(', ')} · {e.parcelIds.length}/{shipment.parcels.length} kiện của vận đơn</span>
      <span>Bàn giao không xác nhận đã khởi hành, đến đích hoặc giao hàng.</span>
    </li>)}</ol> : <p>Chưa có sự kiện bàn giao vận chuyển được ghi nhận từ nguồn hiện hành.</p>)}
    <div className="sl-actions"><button type="button" className="pw-secondary" disabled={busy} onClick={() => { void load(); }}>Tải lại hành trình</button>
      {page?.nextEventId && <button type="button" className="pw-secondary" disabled={busy} onClick={() => { void load(page); }}>Xem sự kiện tiếp theo</button>}</div>
  </section>;
}

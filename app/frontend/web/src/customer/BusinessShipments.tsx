import { ShipmentCancellation } from './ShipmentCancellation';
import { counterName } from './pilot-locations';
import { samePickup } from './PickupSchedule';
import { useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import type { BusinessPreparation, BusinessShipmentView } from './client';
import type { BusinessContext } from './business-data';
import { intakeLabel, type OrganizationManagementItem } from './business-management-data';
import { SavedShippingSnapshot } from './ShipmentEntryFields';
import { pilotMoney } from './PilotShipping';
import { BusinessShipmentTabs } from './BusinessShipmentTabs';
import { PublicTrackingShare } from './PublicTrackingShare';
import { PrivateShipmentTimeline, ShipmentTrackingBoundary } from './PrivateShipmentTimeline';
import { OrganizationAssignment, OrganizationInternalHistory } from './OrganizationAssignment';
import { detailTabs, shipmentDate } from './shipment-management';
import { organizationReturn } from './organization-management';
import './organization-management.css';
export { OrganizationShipmentList as BusinessShipmentList } from './OrganizationManagement';

function message(error: unknown) { return error instanceof CustomerApiError && error.status === 404 ? 'Vận đơn không tồn tại hoặc quyền truy cập đã thay đổi.' : 'Chưa tải được dữ liệu. Hãy kiểm tra kết nối và thử lại.'; }
function SourceFacts({ data, item }: { data: BusinessPreparation; item: OrganizationManagementItem }) {
  return <section className="om-info"><h2>Nguồn đơn doanh nghiệp</h2>
    <dl className="se-facts"><div><dt>Nguồn đơn</dt><dd>{data.sourceChannel ?? 'Không khai báo'}</dd></div><div><dt>Mã đơn nguồn</dt><dd>{data.sourceOrderReference ?? 'Không khai báo'}</dd></div><div><dt>Kho / điểm gửi</dt><dd>{data.facilityId ? 'Đã gắn địa điểm gửi' : 'Không gắn kho'}</dd></div></dl>
    <details className="om-advanced om-source-details"><summary>Thông tin đối chiếu nguồn</summary><dl className="se-facts">
      {data.facilityId && <div><dt>Mã kho / điểm gửi</dt><dd><code className="bp-parcel-code">{data.facilityId}</code></dd></div>}
      <div><dt>Mã tài khoản người tạo</dt><dd><code className="bp-parcel-code">{item.record.shipment.creatorAccountId}</code></dd></div>
      <div><dt>Mã đợt nhập file</dt><dd>{item.source.importJobIds.length ? item.source.importJobIds.map(id => <code className="bp-parcel-code" key={id}>{id}</code>) : 'Không có'}</dd></div>
    </dl></details>
    <p className="se-hint">Dữ liệu nguồn được gắn tại Booking. Kho Merchant và đợt nhập không phải Station hoặc đợt Carrier nhận hàng.</p>
  </section>;
}
// Management binds each Station event to its own copy of the Booking. Verify
// that binding again before using its history and actions on the detail page.
function sameBooking(detail: BusinessShipmentView, listed: BusinessShipmentView) {
  const a = detail.shipment, b = listed.shipment;
  const route = a.quote.route, other = b.quote.route;
  return samePickup(detail.pickup, listed.pickup) && a.id === b.id && a.organizationId === b.organizationId && a.facilityId === b.facilityId
    && a.preparationId === b.preparationId && a.preparationVersion === b.preparationVersion
    && a.creatorAccountId === b.creatorAccountId && a.quote.id === b.quote.id
    && a.totalVnd === b.totalVnd && detail.obligation.id === listed.obligation.id
    && route.datasetVersion === other.datasetVersion && route.originCode === other.originCode
    && route.destinationCode === other.destinationCode && route.dropOffCode === other.dropOffCode
    && route.classification === other.classification
    && a.parcels.length === b.parcels.length && a.parcels.every((parcel, i) => parcel.id === b.parcels[i].id);
}
type DetailProps = { context: BusinessContext; id: string };
export function BusinessShipmentDetail({ context, id }: DetailProps) {
  return <ShipmentTrackingBoundary key={[context.organizationId, context.membershipId, context.authorityVersion, id].join(':')}>
    <BusinessDetail context={context} id={id} />
  </ShipmentTrackingBoundary>;
}
function BusinessDetail({ context, id }: DetailProps) {
  const [params, setParams] = useSearchParams(), tabValue = params.get('tab') ?? 'overview', tab = (detailTabs as readonly string[]).includes(tabValue) ? tabValue : 'overview';
  const [result, setResult] = useState<{ key: string; data?: BusinessShipmentView; preparation?: BusinessPreparation; item?: OrganizationManagementItem; error?: string }>();
  const [revision, setRevision] = useState(0), [historyRevision, setHistoryRevision] = useState(0), [busy, setBusy] = useState(false), [downloadError, setDownloadError] = useState('');
  const lifecycle = useRef({ active: true, running: false, generation: 0 });
  const key = context.organizationId + ':' + context.authorityVersion + ':' + id + ':' + revision;
  const back = organizationReturn(context.organizationId, params.get('returnTo'));
  const actionReturn = back.startsWith('/merchant/' + context.organizationId + '/shipments?') && new URL(back, 'https://local.invalid').searchParams.get('category') === 'ACTION';
  useEffect(() => { const state = lifecycle.current; state.active = true; state.generation++; return () => { state.active = false; state.generation++; }; }, [context, id]);
  useEffect(() => { let active = true;
    void customerClient.readBusinessShipment(context, id).then(async data => {
      const preparation = await customerClient.readBusinessPreparation(context, data.shipment.preparationId);
      const page = await customerClient.readOrganizationManagement(context, new URLSearchParams({ search: data.shipment.code }));
      const item = page.items.find(row => row.record.shipment.id === id);
      if (!item || !sameBooking(data, item.record) || preparation.state !== 'BOOKED'
          || preparation.version !== data.shipment.preparationVersion + 1 || preparation.facilityId !== data.shipment.facilityId
          || preparation.sourceChannel !== item.source.sourceChannel
          || preparation.sourceOrderReference !== item.source.sourceOrderReference) {
        if (active) setResult({ key, error: 'Dữ liệu vận đơn chưa khớp. Hãy tải lại trước khi tiếp tục.' });
        return;
      }
      if (active) setResult({ key, data, preparation, item });
    }).catch(error => { if (active) setResult({ key, error: message(error) }); });
    return () => { active = false; };
  }, [context, id, key]);
  const current = result?.key === key ? result : undefined, data = current?.data, item = current?.item;
  function change(value: string) { const next = new URLSearchParams(params); if (value === 'overview') next.delete('tab'); else next.set('tab', value); setParams(next, { replace: true }); }
  async function label() {
    const state = lifecycle.current, generation = state.generation, identity = customerClient.getSnapshot();
    if (state.running || !item?.allowedActions.includes('READ_LABEL')) return;
    state.running = true; setBusy(true); setDownloadError('');
    try { const blob = await customerClient.downloadBusinessLabel(context, id);
      if (!state.active || state.generation !== generation || customerClient.getSnapshot() !== identity) return;
      const url = URL.createObjectURL(blob), anchor = document.createElement('a'); anchor.href = url; anchor.download = 'argopost-' + id + '.pdf'; anchor.click(); window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) { if (state.active && state.generation === generation) setDownloadError(message(error)); }
    finally { state.running = false; if (state.active && state.generation === generation) setBusy(false); }
  }
  return <section className="sd-page se-entry om-detail"><div className="pw-page-heading"><h1 tabIndex={-1}>Chi tiết vận đơn doanh nghiệp</h1><Link className="pw-secondary" to={back}>{back.includes('/imports?job=') ? 'Quay lại đợt nhập' : actionReturn ? 'Quay lại đơn cần xử lý' : back.startsWith('/merchant/' + context.organizationId + '/reports') ? 'Quay lại báo cáo' : back.startsWith('/merchant/' + context.organizationId + '/finance') ? 'Quay lại cước & đối soát' : back.includes('/support') ? 'Quay lại hỗ trợ doanh nghiệp' : back.endsWith('/lookup') ? 'Quay lại tra cứu' : back.endsWith('/labels') ? 'Quay lại nhãn' : 'Danh sách vận đơn'}</Link></div>
    {!current ? <p role="status">Đang tải vận đơn…</p> : current.error ? <div className="cp-notice cp-error"><p role="alert">{current.error}</p><button className="sd-link" onClick={() => setRevision(v => v + 1)}>Tải lại</button></div> : data && item && <ShipmentCancellation key={key + ':' + context.membershipId} shipment={data.shipment} context={context} handling={item.handling}>
      <div className="pb-shipment-heading mw-shipment-id">
        <h2 className="pb-code">{data.shipment.code}</h2>
        <span className="om-status" data-state={item.handling?.state}>{intakeLabel(item)}</span>
        <span className="pb-unpaid" title="Cước chưa thanh toán khi tạo đơn">UNPAID</span>
      </div>
      <BusinessShipmentTabs context={context} data={data} transportTracking={<PrivateShipmentTimeline shipment={data.shipment} context={context} />} handling={item.handling} tab={tab} change={change} download={() => { void label(); }} busy={busy} canLabel={item.allowedActions.includes('READ_LABEL')} history={<OrganizationInternalHistory key={context.organizationId + ':' + id + ':' + context.authorityVersion} context={context} id={id} revision={historyRevision} />} publicTracking={<PublicTrackingShare scopeKey={context.organizationId + ':' + context.membershipId + ':' + context.authorityVersion + ':' + id} load={() => customerClient.readBusinessTrackingReference(context, id)} />} />
      {tab === 'overview' && <div id="business-panel-overview" role="tabpanel" tabIndex={0} aria-labelledby="business-tab-overview" className="se-review-grid mw-shipment-overview">
        <div className="se-column"><SavedShippingSnapshot input={data.shipment.input} />
        {current.preparation && <SourceFacts data={current.preparation} item={item} />}
        </div>
        <div className="se-column">
        <section className="om-info"><h2>Cước & bàn giao</h2><dl className="se-facts"><div><dt>Ngày tạo</dt><dd>{shipmentDate(data.shipment.createdAt)}</dd></div><div><dt>Tuyến</dt><dd>{data.shipment.quote.route.originCode} → {data.shipment.quote.route.destinationCode}</dd></div><div><dt>Điểm bàn giao dự kiến</dt><dd>{data.shipment.quote.route.dropOffCode ? counterName(data.shipment.quote.route.dropOffCode) : 'Lấy tại địa chỉ'}</dd></div></dl><div className="pb-total"><span>Cước đã xác nhận</span><strong>{pilotMoney(data.obligation.amountVnd)}</strong></div><p className="se-hint">{item.status === 'AT_STATION' ? 'Bưu cục đã nhận đủ kiện trong lần tiếp nhận ban đầu. Xem các chặng tiếp theo ở Hành trình.' : 'Thông tin đặt đơn chưa xác nhận đã thu cước.'}</p></section>
        <section className="om-info"><h2>Kiện hàng & nhãn</h2><p>{data.shipment.parcels.length} kiện đã có định danh riêng.</p>{item.allowedActions.includes('READ_LABEL') ? <button type="button" className="pw-primary" disabled={busy} onClick={() => { void label(); }}>{busy ? 'Đang tải…' : 'Tải nhãn tất cả kiện'}</button> : <p>Cần quyền đọc nhãn tại kho của vận đơn.</p>}<p className="se-hint">PDF 100 × 150 mm, Code128 và đầy đủ trang tiếp nối.</p></section>
        <OrganizationAssignment key={context.organizationId + ':' + id + ':' + context.authorityVersion} context={context} item={item} changed={() => setHistoryRevision(v => v + 1)} />
      </div></div>}
    </ShipmentCancellation>}{downloadError && <p role="alert">{downloadError}</p>}
  </section>;
}

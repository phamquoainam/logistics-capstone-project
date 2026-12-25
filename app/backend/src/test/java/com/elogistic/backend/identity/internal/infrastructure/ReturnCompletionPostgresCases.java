package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CarrierNetworkCommands.SiteConfiguration;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcBusinessReturnEligibility;
import com.elogistic.backend.workflow.internal.BusinessReturnRequester;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import static org.junit.jupiter.api.Assertions.*;

/** One fresh Business Return basis through the existing real Booking/physical Release fixture.
 * Facility and Booking use genuine Web commands; no Return decision, attempt, receipt or movement is seeded. */
final class ReturnCompletionPostgresCases extends ReleaseFailureSourcePostgresCases implements AutoCloseable {
    private UUID facility;
    private final AtomicBoolean ownedV38=new AtomicBoolean(true);
    private DataSource source;
    private UUID organization,owner,originalKey;
    private JdbcBusinessReturnEligibility eligibility;
    private final String priorMode=System.getProperty("test.return-source");
    private boolean completedBasis;
    private record HandbackInput(com.elogistic.backend.dispatch.api.CourierHandbacks.Selection selected,
                                  UUID confirmationKey,UUID stationScanKey,UUID stationReceiptKey) {}
    private List<HandbackInput> handbacks=List.of();

    ReturnCompletionPostgresCases(){System.setProperty("test.return-source","true");}
    static SiteConfiguration origin(SiteConfiguration current) {
        var capabilities=new ArrayList<>(current.capabilities());
        if(!capabilities.contains("LINEHAUL_RECEIVING"))capabilities.add("LINEHAUL_RECEIVING");
        return new SiteConfiguration(current.name(),current.locationText(),current.areaCode(),current.latitude(),
                current.longitude(),current.timezone(),current.operatingHours(),capabilities,current.state(),
                current.effectiveFrom(),current.effectiveTo());
    }
    void prepare(AdminOnboardingPostgresFixture fixture,DataSource source,UUID organization)throws Exception {
        if(this.source!=null || organization==null)throw new IllegalStateException("RETURN_FIXTURE_BINDING_REQUIRED");
        this.source=source;this.organization=organization;
        owner=new JdbcTemplate(source).queryForObject("SELECT account_id FROM identity.customer_identifier WHERE exact_email='customer@example.invalid' AND status='ACTIVE'",UUID.class);
        fixture.database().ownerExecute("BEGIN; SET LOCAL argopost.operator_environment='TEST'; SELECT merchant.configure_local_workspace('"+
                UUID.randomUUID()+"','GRANT','"+organization+"','Owned Return basis','"+owner+
                "','OWNER',ARRAY['dashboard.read','shipment.draft.read','shipment.draft.write','shipment.quote','shipment.book','shipment.label.read','shipment.actions.manage'],'Return source fixture'); "
                +"SELECT merchant.configure_local_facility_grants('"+UUID.randomUUID()+"','GRANT','"+organization+"','"+owner+
                "',NULL,ARRAY['facility.read','facility.manage']::text[],'Return reference fixture'); COMMIT;");
    }
    void capture(ConfigurableApplicationContext host) {
        host.getBeanFactory().registerSingleton("returnSourceBeforeBooking",new WebMvcConfigurer() {
            @Override public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new HandlerInterceptor() {
                    @Override public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,
                            jakarta.servlet.http.HttpServletResponse response,Object handler) {
                        String prefix="/api/v1/merchant-organizations/"+organization+"/shipment-preparations/";
                        String path=request.getRequestURI();
                        if(!"POST".equals(request.getMethod()) || !path.startsWith(prefix) || !path.endsWith("/bookings"))return true;
                        synchronized(ReturnCompletionPostgresCases.this) {
                            if(eligibility!=null)return true;
                            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
                            var preparation=UUID.fromString(path.substring(prefix.length(),path.length()-"/bookings".length()));
                            facility=new JdbcTemplate(source).queryForObject("""
                                    SELECT p.facility_id FROM orders.organization_preparation p
                                    JOIN merchant.facility f ON f.id=p.facility_id AND f.organization_id=p.organization_id
                                    WHERE p.id=? AND p.organization_id=? AND p.state='DRAFT'
                                      AND f.code='RETURN-SOURCE' AND f.state='ACTIVE'
                                      AND EXISTS(SELECT FROM merchant.facility_command_receipt r WHERE r.target_id=f.id
                                          AND r.organization_id=f.organization_id AND r.operation='CREATE' AND r.actor_account_id=?)
                                    """,UUID.class,preparation,organization,owner);
                            assertNotNull(facility);
                            originalKey=UUID.fromString(request.getHeader("Idempotency-Key"));
                            var merchants=new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(source,true,"TEST");
                            var owners=new com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients(source,merchants,true,"TEST");
                            var requester=new BusinessReturnRequester(source,new JdbcCustomerRecipientEligibility(source),merchants,owners);
                            eligibility=new JdbcBusinessReturnEligibility(source,requester,organization,facility,originalKey,ownedV38::get);
                        }
                        return true;
                    }
                });
            }
        });
    }
    @Override void verifyReattemptCompletion(DataSource source,JdbcCourierAdmission courier,JdbcStationDeliveryRelease released,
            OperationalStaffAdmission ops,JdbcDeliveryAssignments assignments,UUID site,
            StationDeliveryRelease.Reference original,StationParcelReads.Label second) {
        // Return both exact members; the inherited ordinary case still exercises reattempt/POD.
        verifyRequestLookup(source,courier,released,original,second);
        assertSame(this.source,source);assertNotNull(eligibility);assertNotNull(originalKey);
        var jdbc=new JdbcTemplate(source);
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.organization_booking_receipt WHERE operation_key=? AND organization_id=? AND facility_id=? AND target_id=?",
                Integer.class,originalKey,organization,facility,second.shipmentId()));
        com.elogistic.backend.orders.internal.infrastructure.ReturnClaimPostgresCases.requireFresh(
                source,eligibility,second.shipmentId(),owner);
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt WHERE shipment_id=?",Integer.class,second.shipmentId()));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.handback_request_item WHERE shipment_id=?",Integer.class,second.shipmentId()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt WHERE shipment_id=?",Integer.class,second.shipmentId()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_evidence WHERE shipment_id=?",Integer.class,second.shipmentId()));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=? AND current_holder_kind='COURIER'",Integer.class,second.shipmentId()));
        prepareHandbacks(source,courier,released,site,original,second.shipmentId());
        completedBasis=true;
    }
    /** Read-only preparation before any new physical-operation grants or clock. */
    private void prepareHandbacks(DataSource source,JdbcCourierAdmission courier,JdbcStationDeliveryRelease released,
            UUID station,StationDeliveryRelease.Reference original,UUID shipment) {
        var jdbc=new JdbcTemplate(source);
        record Locator(UUID request,long revision,UUID parcel) {}
        var locators=jdbc.query("""
                SELECT h.id,h.revision,i.parcel_id FROM orders.handback_request h
                JOIN orders.handback_request_item i ON i.request_id=h.id
                WHERE i.shipment_id=? ORDER BY h.id,i.parcel_id
                """,(r,n)->new Locator(r.getObject(1,UUID.class),r.getLong(2),r.getObject(3,UUID.class)),shipment);
        assertEquals(2,locators.size());
        var requests=new com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery(source,"TEST",ownedV38::get);
        var prepared=new ArrayList<HandbackInput>();
        for(var locator:locators) {
            var selected=courier.execute("assignment-courier",UUID.randomUUID(),actor->released.withCurrent(
                    DeliveryAssignmentNativePostgresCases.releasedCourier(courier,actor),original,
                    new StationParcelReads.Binding(locator.parcel(),shipment),physical->{
                var resource=org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source);
                var revision=new com.elogistic.backend.orders.api.FailedDeliveryReads.Revision(locator.request(),locator.revision());
                var access=new com.elogistic.backend.orders.api.HandbackRequestReads.Access() {
                    public void requireCurrent(Object actual,com.elogistic.backend.orders.api.FailedDeliveryReads.Revision expected) {
                        assertSame(resource,actual);assertEquals(revision,expected);
                        courier.requireCurrent(actor,actual);physical.requireCurrent(actual);
                        physical.requireReleased(new StationParcelReads.Binding(locator.parcel(),shipment));
                    }
                    public void requireDesignation(Object actual,com.elogistic.backend.orders.api.HandbackRequestReads.Designation designated) {
                        requireCurrent(actual,designated.request());
                        assertEquals(station,designated.station().id());assertEquals(shipment,designated.shipmentId());
                        assertEquals(actor.actor().accountId(),designated.courierId());assertEquals(1,designated.items().size());
                        var item=designated.items().getFirst();assertEquals(locator.parcel(),item.release().binding().parcelId());
                        assertEquals(original.assignmentId(),item.release().assignment().id());
                        assertEquals(original.assignmentVersion(),item.release().assignment().version());
                    }
                };
                return requests.read(access,revision,view->{
                    view.requireCurrent(resource);
                    var current=assertInstanceOf(com.elogistic.backend.orders.api.HandbackRequestReads.Current.class,view.result());
                    var designated=current.designation();
                    assertEquals(revision,designated.request());assertEquals(station,designated.station().id());
                    assertEquals(shipment,designated.shipmentId());assertEquals(actor.actor().accountId(),designated.courierId());
                    assertEquals(1,designated.items().size());
                    var item=designated.items().getFirst();assertEquals(locator.parcel(),item.release().binding().parcelId());
                    assertEquals(original.assignmentId(),item.release().assignment().id());
                    assertEquals(original.assignmentVersion(),item.release().assignment().version());
                    assertEquals(3,item.history().version());
                    return new com.elogistic.backend.dispatch.api.CourierHandbacks.Selection(station,designated.station().version(),
                            revision.id(),revision.version(),List.of(new com.elogistic.backend.dispatch.api.CourierHandbacks.Parcel(
                            locator.parcel(),original.assignmentId(),original.assignmentVersion())));
                });
            }));
            prepared.add(new HandbackInput(selected,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID()));
        }
        handbacks=List.copyOf(prepared);
        assertEquals(2,handbacks.stream().map(h->h.selected().requestId()).distinct().count());
        assertEquals(6,handbacks.stream().flatMap(h->java.util.stream.Stream.of(h.confirmationKey(),h.stationScanKey(),h.stationReceiptKey())).distinct().count());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=? AND current_holder_kind='COURIER'",Integer.class,shipment));
        // This preparation creates no Courier confirmation, Station receipt, grant or physical movement.
    }
    void requireCompletedBasis(){assertTrue(completedBasis,"Genuine pre-Booking coverage, Release and both independent failures/Handback Requests are required");}
    @Override public void close(){ownedV38.set(false);if(priorMode==null)System.clearProperty("test.return-source");else System.setProperty("test.return-source",priorMode);}
}

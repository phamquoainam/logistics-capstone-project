package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDestinationDeliveryFacts;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcDeliveryRestrictionReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelRoutingReads;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices;
import com.elogistic.backend.workflow.internal.DestinationRestrictionChecks;
import com.elogistic.backend.workflow.internal.DestinationPhysicalChecks;
import java.sql.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;

/** Continues the existing genuine native command cohort. Not Mobile/UAT and
 * never a complete Delivery-eligibility/assignment/terminal-source substitute. */
final class DestinationDeliveryPhysicalPostgresCases {
    static DestinationDeliveryFacts.Access access(JdbcOperationalStaffAdmission issuer,OperationalStaffAdmission.Context c){
        return new DestinationDeliveryFacts.Access(){
            public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object resource){issuer.requireCurrent(c,resource);}
        };
    }
    private static WorkforceSiteAssignments.Grant active(AdminOnboardingPostgresFixture fixture,UUID staff,UUID site,String permission)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("SELECT id,account_id,site_id,permission,state,effective_from,effective_to,version FROM dispatch.operational_site_assignment WHERE account_id=? AND site_id=? AND permission=? AND state='ACTIVE'")){
                q.setObject(1,staff);q.setObject(2,site);q.setString(3,permission);
                try(var r=q.executeQuery()){
                    assertTrue(r.next());var result=new WorkforceSiteAssignments.Grant(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getString(4),r.getString(5),r.getTimestamp(6).toInstant(),r.getTimestamp(7).toInstant(),r.getLong(8));assertFalse(r.next());return result;
                }
            }
        }
    }
    private static void revoke(CurrentLegCommandPostgresCases.Scope scope,UUID staff,WorkforceSiteAssignments.Grant grant){
        scope.administration().execute(scope.request(),staff,c->{
            var input=new WorkforceCommands.ScopeMutation(staff,grant.version(),"REVOKE_SITE",null,grant.id(),null,null,null,"Retire completed receiving write before bounded read");
            var plan=scope.workforce().prepareScope(c,UUID.randomUUID(),input);
            return scope.assignments().revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),grant.version());
        });
    }
    private static IdentitySessions sessions(DataSource source){
        return IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
    }
    private static Map<String,String> physical(AdminOnboardingPostgresFixture fixture)throws Exception{
        var result=new TreeMap<String,String>();
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            for(String table:List.of("pilot_custody","custody_movement","custody_movement_item","linehaul_trip","linehaul_trip_assignment",
                "linehaul_trip_revision","linehaul_handover_scan","linehaul_handover_confirmation","linehaul_transport_event",
                "linehaul_receiving_scan","linehaul_receiving_receipt","linehaul_receiving_item","linehaul_receiving_discrepancy",
                "linehaul_shipment_occurrence","station_manifest","station_manifest_revision","station_manifest_item","station_manifest_seal","station_command_receipt","station_command_audit")){
                try(var r=s.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM dispatch."+table+" t")){assertTrue(r.next());result.put(table,r.getString(1));}
            }
        }return result;
    }
    private static void affected(AdminOnboardingPostgresFixture fixture,DestinationDeliveryFacts.Held held)throws Exception{
        var expected=new TreeSet<UUID>();
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("SELECT id FROM dispatch.linehaul_receiving_discrepancy WHERE environment='TEST' AND state='OPEN' AND held_parcel_ids @> ARRAY[?]::UUID[] ORDER BY id")){
                q.setObject(1,held.parcelId());try(var r=q.executeQuery()){while(r.next())expected.add(r.getObject(1,UUID.class));}
            }
        }
        assertFalse(expected.isEmpty(),"Retained OPEN affected holds remain explicit even after later actual receiving");
        assertEquals(expected,new TreeSet<>(held.discrepancies().stream().map(DestinationDeliveryFacts.Discrepancy::id).toList()));
    }
    private static DestinationDeliveryFacts.Page restrictionComposition(DataSource source,JdbcDestinationDeliveryFacts reader,
            JdbcOperationalStaffAdmission ops,OperationalStaffAdmission.Context context,UUID site,boolean completeSource){
        var policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
        var checks=new DestinationRestrictionChecks(new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(policy)),policy);
        var paths=new DestinationPhysicalChecks(new JdbcStationParcelRoutingReads(source,new JdbcStationParcelReads(source,true),new JdbcHistoricalTariffServices(source,true),true));
        return reader.list(access(ops,context),site,null,null,25,view->{
            var page=view.page();
            var issued=new StationParcelReads.Access(){
                public void requireCurrent(Object resource){view.requireCurrent(resource);}
                public void requireHeld(StationParcelReads.Binding binding){view.requireHeld(binding.parcelId(),binding.shipmentId());}
            };
            // Both scenarios use the genuine Booking writer: old Bookings stay
            // incomplete, fresh post69 Bookings retain their persisted source.
            String restrictionBefore=new org.springframework.jdbc.core.JdbcTemplate(source).queryForObject("SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY parcel_id,revision)::text),'EMPTY') FROM orders.delivery_restriction_revision r",String.class);
            for(var held:page.items()){
                var binding=new StationParcelReads.Binding(held.parcelId(),held.shipmentId());
                var path=assertInstanceOf(DestinationPhysicalChecks.Verified.class,paths.read(view,binding,value->value));
                assertEquals(page.site().areaCode(),path.original().destinationCode());
                // The actual Hub is already in the booked final area. It must
                // still remain intermediate; later final Station Receiving is
                // independently matched to original service/dataset/area.
                var expected=new ArrayList<DestinationPhysicalChecks.Blocker>();
                if("HUB".equals(page.site().type()))expected.add(DestinationPhysicalChecks.Blocker.INTERMEDIATE_SITE);
                expected.add(DestinationPhysicalChecks.Blocker.OPEN_DISCREPANCY);
                assertEquals(expected,path.blockers());
                var restriction=checks.read(issued,binding,value->value);
                if(completeSource){
                    var verified=assertInstanceOf(DestinationRestrictionChecks.Verified.class,restriction);
                    assertEquals(binding,verified.source().binding());assertEquals(policy,verified.source().policy());
                    assertEquals(1,verified.source().revision());assertTrue(verified.blockers().isEmpty());
                }else assertEquals(new DestinationRestrictionChecks.Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE),restriction);
            }
            assertEquals(restrictionBefore,new org.springframework.jdbc.core.JdbcTemplate(source).queryForObject("SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY parcel_id,revision)::text),'EMPTY') FROM orders.delivery_restriction_revision r",String.class));
            return page;
        });
    }
    /** Real owning V71 sources after genuine Booking and issued native custody.
     * The surrounding physical command inputs remain component fixtures, not Mobile UAT. */
    static DestinationDeliveryEligibility.Page currentEligibility(DataSource source,JdbcDestinationDeliveryFacts reader,
            JdbcOperationalStaffAdmission ops,OperationalStaffAdmission.Context context,UUID site,boolean enabled){
        var policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
        var labels=new JdbcStationParcelReads(source,true);
        var routing=new JdbcStationParcelRoutingReads(source,labels,new JdbcHistoricalTariffServices(source,true),true);
        var terminal=new com.elogistic.backend.orders.internal.infrastructure.JdbcTerminalDeliveryFacts(source,"TEST",()->enabled);
        var current=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcCurrentDeliveryFacts(source,reader,terminal,"TEST",()->enabled);
        var reads=new com.elogistic.backend.workflow.internal.DestinationDeliveryEligibilityWorkflow(reader,labels,routing,
            new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(policy)),policy,current);
        return reads.list(access(ops,context),site,null,null,25);
    }
    static void verifyAfterDelivery(AdminOnboardingPostgresFixture fixture, DataSource source,
            JdbcOperationalStaffAdmission ops, UUID site, List<UUID> delivered) throws Exception {
        var before = physical(fixture);
        var reader = new JdbcDestinationDeliveryFacts(source, true, "TEST");
        var pool = ops.execute("scoped-issued-ops", UUID.randomUUID(),
            c -> currentEligibility(source, reader, ops, c, site, true));
        assertEquals(site, pool.site().id());
        assertEquals(0, pool.totalHeld());
        assertTrue(pool.items().isEmpty());
        assertNull(pool.nextAfter());

        // The original Final receipt is still present. It cannot authorize an old
        // detail link once those parcels have left the Station's custody.
        for (var parcel : delivered) {
            assertEquals(DestinationDeliveryFacts.Code.RESOURCE_NOT_FOUND,
                assertThrows(DestinationDeliveryFacts.Failure.class, () ->
                    ops.execute("scoped-issued-ops", UUID.randomUUID(), c ->
                        reader.detail(access(ops, c), site, parcel, DestinationDeliveryFacts.View::page))).code());
        }
        assertEquals(DestinationDeliveryFacts.Code.ELIGIBILITY_UNAVAILABLE,
            assertThrows(DestinationDeliveryFacts.Failure.class, () ->
                ops.execute("scoped-issued-ops", UUID.randomUUID(),
                    c -> currentEligibility(source, reader, ops, c, site, false))).code());
        assertEquals(before, physical(fixture), "Eligibility reads must preserve the original movement and receipt");
    }
    private static void verifiedCurrentEligibility(DestinationDeliveryEligibility.Page result,DestinationDeliveryFacts.Page physical){
        assertEquals(physical.site(),result.site());assertEquals(physical.total(),result.totalHeld());
        assertEquals(physical.items().stream().map(DestinationDeliveryFacts.Held::parcelId).toList(),result.items().stream().map(DestinationDeliveryEligibility.Item::parcelId).toList());
        for(var item:result.items()){
            assertEquals(DestinationDeliveryEligibility.Status.INELIGIBLE,item.status());
            assertTrue(item.reasons().contains(DestinationDeliveryEligibility.Reason.OPEN_DISCREPANCY));
            assertFalse(item.reasons().contains(DestinationDeliveryEligibility.Reason.ACTIVE_ASSIGNMENT));
            assertFalse(item.reasons().contains(DestinationDeliveryEligibility.Reason.TERMINAL_DELIVERY));
            assertNotNull(item.route());
            assertEquals("HUB".equals(result.site().type()),item.reasons().contains(DestinationDeliveryEligibility.Reason.INTERMEDIATE_SITE));
        }
    }
    private static DestinationDeliveryFacts.Page emptyRestrictionAvailability(DataSource source,JdbcDestinationDeliveryFacts reader,
            JdbcOperationalStaffAdmission ops,OperationalStaffAdmission.Context context,UUID site,
            boolean enabled,DeliveryRestrictionReads.Policy configured,DeliveryRestrictionReads.Availability expected){
        var policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
        var checks=new DestinationRestrictionChecks(new JdbcDeliveryRestrictionReads(source,enabled,()->Optional.ofNullable(configured)),policy);
        return reader.list(access(ops,context),site,null,null,25,view->{
            var page=view.page();assertEquals(0,page.total());assertTrue(page.items().isEmpty());
            var issued=new StationParcelReads.Access(){
                public void requireCurrent(Object resource){view.requireCurrent(resource);}
                public void requireHeld(StationParcelReads.Binding binding){throw new AssertionError("EMPTY_PAGE_CANNOT_INVENT_A_BINDING");}
            };
            return checks.readAvailability(issued,value->{assertEquals(expected,value);return page;});
        });
    }
    static void atHub(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
                      UUID hub,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels)throws Exception{
        atHub(fixture,source,password,staff,staffName,hub,scope,labels,false);
    }
    static void atHub(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
                      UUID hub,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels,boolean completeSource)throws Exception{
        UUID realm=scope.administration().execute(scope.request(),staff,c->c.realmId());
        if(completeSource){assertEquals(0,fixture.database().flyway("70",realm).migrate().migrationsExecuted);fixture.database().flyway("70",realm).validate();}
        else DestinationDeliverySchemaPostgresCases.install(fixture.database(),realm);
        var reader=new JdbcDestinationDeliveryFacts(source,true,"TEST");
        try(var login=sessions(source).loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()))){
            var ops=StationSortingCommandPostgresCases.admission(source,login.access());
            assertEquals(DestinationDeliveryFacts.Code.AUTHORITY_REQUIRED,assertThrows(DestinationDeliveryFacts.Failure.class,
                ()->ops.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.list(access(ops,c),hub,null,null,25,DestinationDeliveryFacts.View::page))).code());
        }
        // Replace one completed Hub write scope: no added actor, site or scope-count budget.
        revoke(scope,staff,active(fixture,staff,hub,"RECEIVING_CONFIRM"));
        LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),staff,hub,"DELIVERY_ELIGIBILITY_READ",scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        try(var login=sessions(source).loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()))){
            var ops=StationSortingCommandPostgresCases.admission(source,login.access());var before=physical(fixture);
            var page=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->restrictionComposition(source,reader,ops,c,hub,completeSource));
            assertEquals("HUB",page.site().type());assertEquals(labels.size(),page.total());
            if(completeSource){
                verifiedCurrentEligibility(ops.execute("scoped-issued-ops",UUID.randomUUID(),c->currentEligibility(source,reader,ops,c,hub,true)),page);
                assertEquals(DestinationDeliveryFacts.Code.ELIGIBILITY_UNAVAILABLE,assertThrows(DestinationDeliveryFacts.Failure.class,
                    ()->ops.execute("scoped-issued-ops",UUID.randomUUID(),c->currentEligibility(source,reader,ops,c,hub,false))).code());
            }
            assertEquals(new TreeSet<>(labels.stream().map(StationParcelReads.Label::parcelId).toList()),new TreeSet<>(page.items().stream().map(DestinationDeliveryFacts.Held::parcelId).toList()));
            for(var item:page.items()){assertEquals(3,item.custodyVersion());assertEquals(1,item.completedLegs());assertNotNull(item.receiving());assertEquals(hub,item.receiving().route().destinationSiteId());affected(fixture,item);}
            assertEquals(before,physical(fixture));
        }
    }
    static void atDestination(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
                             UUID hub,UUID destination,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels)throws Exception{
        atDestination(fixture,source,password,staff,staffName,hub,destination,scope,labels,false);
    }
    static void atDestination(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
                             UUID hub,UUID destination,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels,boolean completeSource)throws Exception{
        var reader=new JdbcDestinationDeliveryFacts(source,true,"TEST");
        try(var login=sessions(source).loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()))){
            var ops=StationSortingCommandPostgresCases.admission(source,login.access());
            assertEquals(0,ops.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.list(access(ops,c),hub,null,null,25,DestinationDeliveryFacts.View::page)).total());
            // Actual previous Hub is now empty after genuine receiving at the
            // next Station. Attest owning source readiness under its issued V70
            // proof, without inventing a Parcel or claiming global eligibility.
            var beforeEmpty=physical(fixture);
            var policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->emptyRestrictionAvailability(source,reader,ops,c,hub,true,policy,
                new DeliveryRestrictionReads.SourceAvailable(DeliveryRestrictionReads.SCHEMA,policy)));
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->emptyRestrictionAvailability(source,reader,ops,c,hub,false,policy,
                new DeliveryRestrictionReads.SourceUnavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE)));
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->emptyRestrictionAvailability(source,reader,ops,c,hub,true,null,
                new DeliveryRestrictionReads.SourceUnavailable(DeliveryRestrictionReads.UnavailableReason.POLICY_UNAVAILABLE)));
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->emptyRestrictionAvailability(source,reader,ops,c,hub,true,
                new DeliveryRestrictionReads.Policy(policy.reference(),"2"),
                new DeliveryRestrictionReads.SourceUnavailable(DeliveryRestrictionReads.UnavailableReason.POLICY_INCOMPATIBLE)));

            if(completeSource){
                var empty=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->currentEligibility(source,reader,ops,c,hub,true));
                assertEquals(0,empty.totalHeld());assertTrue(empty.items().isEmpty());
                assertEquals(DestinationDeliveryFacts.Code.ELIGIBILITY_UNAVAILABLE,assertThrows(DestinationDeliveryFacts.Failure.class,
                    ()->ops.execute("scoped-issued-ops",UUID.randomUUID(),c->currentEligibility(source,reader,ops,c,hub,false))).code());
            }
            assertEquals(beforeEmpty,physical(fixture));
            assertEquals(DestinationDeliveryFacts.Code.AUTHORITY_REQUIRED,assertThrows(DestinationDeliveryFacts.Failure.class,
                ()->ops.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.list(access(ops,c),destination,null,null,25,DestinationDeliveryFacts.View::page))).code());
        }
        revoke(scope,staff,active(fixture,staff,destination,"RECEIVING_CONFIRM"));
        Instant until=Instant.now().plusSeconds(15);assertTrue(until.isBefore(scope.until()));
        var finite=LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),staff,destination,"DELIVERY_ELIGIBILITY_READ",until,scope.administration(),scope.workforce(),scope.assignments());
        try(var login=sessions(source).loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()))){
            var ops=StationSortingCommandPostgresCases.admission(source,login.access());var before=physical(fixture);
            var page=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->restrictionComposition(source,reader,ops,c,destination,completeSource));
            assertEquals("STATION",page.site().type());assertEquals(labels.size(),page.total());
            if(completeSource)verifiedCurrentEligibility(ops.execute("scoped-issued-ops",UUID.randomUUID(),c->currentEligibility(source,reader,ops,c,destination,true)),page);
            for(var item:page.items()){
                assertEquals(5,item.custodyVersion());assertEquals(2,item.completedLegs());assertEquals(destination,item.receiving().route().destinationSiteId());affected(fixture,item);
                var detail=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.detail(access(ops,c),destination,item.parcelId(),v->{v.requireHeld(item.parcelId(),item.shipmentId());return v.page();}));
                assertEquals(item,detail.items().getFirst());
            }
            var first=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.list(access(ops,c),destination,null,null,1,DestinationDeliveryFacts.View::page));
            assertNotNull(first.nextAfter());var second=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.list(access(ops,c),destination,null,first.nextAfter(),1,DestinationDeliveryFacts.View::page));
            assertNull(second.nextAfter());assertNotEquals(first.items().getFirst().parcelId(),second.items().getFirst().parcelId());
            assertEquals(DestinationDeliveryFacts.Code.RESOURCE_NOT_FOUND,assertThrows(DestinationDeliveryFacts.Failure.class,
                ()->ops.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.detail(access(ops,c),destination,UUID.randomUUID(),DestinationDeliveryFacts.View::page))).code());
            assertEquals(DestinationDeliveryFacts.Code.AUTHORITY_REQUIRED,assertThrows(DestinationDeliveryFacts.Failure.class,
                ()->ops.execute("scoped-issued-ops",UUID.randomUUID(),c->reader.detail(access(ops,c),destination,labels.getFirst().parcelId(),v->{
                    long wait=Math.max(1,Duration.between(Instant.now(),finite.effectiveTo()).toMillis()+150);
                    try{Thread.sleep(wait);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("BOUNDED_EXPIRY_WAIT_INTERRUPTED");}
                    return v.page();
                }))).code());
            assertEquals(before,physical(fixture));
        }
    }
}

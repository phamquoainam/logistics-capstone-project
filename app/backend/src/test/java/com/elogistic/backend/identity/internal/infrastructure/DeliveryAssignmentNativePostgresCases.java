package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcHistoricalTariffServices;
import com.elogistic.backend.workflow.internal.*;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Real owning commands/Identity/PG after genuine fresh Booking and two receiving legs.
 * Token verifier and scan observations remain component fixtures, never Mobile/UAT. */
final class DeliveryAssignmentNativePostgresCases {
    private static DeliveryAssignments.OpsAccess ops(JdbcOperationalStaffAdmission issuer,OperationalStaffAdmission.Context c){
        return new DeliveryAssignments.OpsAccess(){
            public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object actual){issuer.requireCurrent(c,actual);}
        };
    }
    private static DeliveryAssignments.CourierAccess courier(JdbcCourierAdmission issuer,CourierAdmission.Context c){
        return new DeliveryAssignments.CourierAccess(){
            public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
            public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
            public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
            public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
            public void requireCurrent(Object actual){issuer.requireCurrent(c,actual);}
        };
    }
    private static JdbcCourierAdmission admission(DataSource source,IdentitySessionCommands.AccessGrant grant){
        return new JdbcCourierAdmission(source,token->{
            assertEquals("assignment-courier",token);
            return new CustomerAccessVerifier.Claim(grant.sessionId(),grant.accountId(),grant.authVersion(),grant.issuedAt(),grant.expiresAt());
        },(id,session)->assertEquals(grant.sessionId(),session),Clock.systemUTC());
    }
    private static String custody(AdminOnboardingPostgresFixture fixture)throws Exception{
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            try(var r=s.executeQuery("SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t")){
                assertTrue(r.next());return r.getString(1);
            }
        }
    }
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID staff,String staffName,
            UUID driver,String driverName,UUID site,CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels)throws Exception{
        UUID other;String otherName;
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("SELECT account_id,exact_email FROM identity.local_staff_principal WHERE purpose='COURIER' AND environment='TEST' AND state='ACTIVE' AND account_id<>? ORDER BY account_id")){
                q.setObject(1,driver);try(var r=q.executeQuery()){assertTrue(r.next());other=r.getObject(1,UUID.class);otherName=r.getString(2);}
            }
        }
        for(String permission:List.of("DELIVERY_ELIGIBILITY_READ","DELIVERY_ASSIGNMENT_READ","DELIVERY_ASSIGNMENT_WRITE"))
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),staff,site,permission,scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        for(UUID account:List.of(driver,other)){
            if(account.equals(other))LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),account,site,"SITE_READ",scope.until(),scope.administration(),scope.workforce(),scope.assignments());
            LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),account,site,"DELIVERY_ASSIGNMENT_READ",scope.until(),scope.administration(),scope.workforce(),scope.assignments());
        }
        var policy=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
        var physical=new JdbcDestinationDeliveryFacts(source,true,"TEST");var parcels=new JdbcStationParcelReads(source,true);
        var terminal=new JdbcTerminalDeliveryFacts(source,"TEST",()->true);
        var assignments=new JdbcDeliveryAssignments(source,"TEST",()->true);
        var commands=new DeliveryAssignmentCommands(assignments,physical,
            new JdbcStationParcelRoutingReads(source,parcels,new JdbcHistoricalTariffServices(source,true),true),
            new JdbcDeliveryRestrictionReads(source,true,()->Optional.of(policy)),policy,terminal);
        var loads=new DeliveryAssignmentLoadReads(assignments,parcels);
        var facts=new JdbcCurrentDeliveryFacts(source,physical,terminal,"TEST",()->true);
        var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        var courierSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        var jdbc=new JdbcTemplate(source);String before=custody(fixture);
        try(var login=opsSessions.loginIdentity(new IdentitySessionCommands.Login(staffName,password,UUID.randomUUID()));
            var firstLogin=courierSessions.loginIdentity(new IdentitySessionCommands.Login(driverName,password,UUID.randomUUID()));
            var otherLogin=courierSessions.loginIdentity(new IdentitySessionCommands.Login(otherName,password,UUID.randomUUID()))){
            var issuer=StationSortingCommandPostgresCases.admission(source,login.access());
            var first=admission(source,firstLogin.access());var second=admission(source,otherLogin.access());
            var items=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->physical.list(ops(issuer,c),site,null,null,50,v->v.page().items().stream()
                .map(i->new DeliveryAssignments.Item(new StationParcelReads.Binding(i.parcelId(),i.shipmentId()),i.custodyVersion())).toList()));
            assertEquals(2,items.size());UUID key=UUID.randomUUID();var create=new DeliveryAssignments.Create(driver,items);
            var created=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,key,create));
            assertFalse(created.receipt().replayed());assertEquals(1,created.assignment().version());assertEquals(DeliveryAssignments.State.ASSIGNED,created.assignment().state());
            var replay=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,key,create));
            assertTrue(replay.receipt().replayed());assertEquals(created.assignment(),replay.assignment());
            assertEquals(DeliveryAssignments.Code.IDEMPOTENCY_CONFLICT,assertThrows(DeliveryAssignments.Failure.class,
                ()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,key,new DeliveryAssignments.Create(other,items)))).code());
            UUID id=created.assignment().id();
            var own=first.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(first,c),id));
            assertEquals(created.assignment(),own.assignment());assertEquals(new HashSet<>(labels),new HashSet<>(own.labels()));
            assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND,assertThrows(DeliveryAssignments.Failure.class,
                ()->second.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(second,c),id))).code());
            var bindings=items.stream().map(DeliveryAssignments.Item::binding).toList();
            var active=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->facts.read(ops(issuer,c),site,bindings,CurrentDeliveryFacts.View::result));
            for(var fact:assertInstanceOf(CurrentDeliveryFacts.Available.class,active).snapshot().items())
                assertEquals(new CurrentDeliveryFacts.ActiveAssignment(id,driver,site,1),assertInstanceOf(CurrentDeliveryFacts.Present.class,fact.assignment()).value());
            long revisions=jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_revision",Long.class);
            assertThrows(IllegalStateException.class,()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->{
                commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Reassign(id,1,other));
                throw new IllegalStateException("OWNED_AFTER_WRITE_ROLLBACK");
            }));
            assertEquals(revisions,jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_revision",Long.class));
            assertEquals(1,first.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(first,c),id)).assignment().version());
            var reassigned=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Reassign(id,1,other)));
            assertEquals(2,reassigned.assignment().version());
            assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND,assertThrows(DeliveryAssignments.Failure.class,
                ()->first.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(first,c),id))).code());
            assertEquals(other,second.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(second,c),id)).assignment().courierId());
            assertEquals(DeliveryAssignments.Code.PRECONDITION_STALE,assertThrows(DeliveryAssignments.Failure.class,
                ()->issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Reassign(id,1,driver)))).code());
            var revoked=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Revoke(id,2)));
            assertEquals(DeliveryAssignments.State.REVOKED,revoked.assignment().state());assertEquals(3,revoked.assignment().version());
            assertEquals(DeliveryAssignments.Code.RESOURCE_NOT_FOUND,assertThrows(DeliveryAssignments.Failure.class,
                ()->second.execute("assignment-courier",UUID.randomUUID(),c->loads.courier(courier(second,c),id))).code());
            var absent=issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->facts.read(ops(issuer,c),site,bindings,CurrentDeliveryFacts.View::result));
            for(var fact:assertInstanceOf(CurrentDeliveryFacts.Available.class,absent).snapshot().items())assertInstanceOf(CurrentDeliveryFacts.None.class,fact.assignment());
            // Independent original native transactions contend for the same exact
            // Parcel set. Only one new assignment may become current.
            try(var executor=Executors.newFixedThreadPool(2)){
                var go=new CountDownLatch(1);var tasks=new ArrayList<Future<Object>>();
                for(UUID target:List.of(driver,other))tasks.add(executor.submit(()->{
                    assertTrue(go.await(5,TimeUnit.SECONDS));
                    try{return issuer.execute("scoped-issued-ops",UUID.randomUUID(),c->commands.execute(ops(issuer,c),site,UUID.randomUUID(),new DeliveryAssignments.Create(target,items)));}
                    catch(DeliveryAssignments.Failure failure){return failure.code();}
                }));
                go.countDown();var outcomes=new ArrayList<Object>();for(var task:tasks)outcomes.add(task.get(30,TimeUnit.SECONDS));
                assertEquals(1,outcomes.stream().filter(DeliveryAssignments.Result.class::isInstance).count());
                assertEquals(1,outcomes.stream().filter(DeliveryAssignments.Code.STATE_CONFLICT::equals).count());
            }
        }
        assertEquals(before,custody(fixture));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.terminal_delivery_revision WHERE observation<>'NONE'",Integer.class));
    }
}

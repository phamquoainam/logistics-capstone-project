package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelReads;
import com.elogistic.backend.workflow.internal.LinehaulPlanningWorkflow;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Continues the genuine browser Booking/Intake/Sort/Seal cohort. Native session verification
 * is component-scoped here; this does not replace real HTTP, Mobile or browser acceptance. */
final class LinehaulPlanningCommandPostgresCases {
    private static <T>T run(JdbcOperationalStaffAdmission admission,Function<OperationalStaffAdmission.Context,T> work){
        return admission.execute("scoped-issued-ops",UUID.randomUUID(),work);
    }
    static WorkforceSiteAssignments.Grant grant(DataSource source,UUID request,UUID account,UUID site,String permission,Instant until,
        JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments){
        // PostgreSQL stores microseconds. The JSON intent and JDBC Timestamp
        // must use identical precision, including Windows half-microsecond clocks.
        Instant from=Instant.now().truncatedTo(ChronoUnit.MICROS),ends=until.truncatedTo(ChronoUnit.MICROS);var queries=new JdbcWorkforceQueries(source,administration);
        return administration.execute(request,account,c->{long version=queries.detail(c,account).version();
            var input=new WorkforceCommands.ScopeMutation(account,version,"GRANT_SITE",site,null,permission,from,ends,"Owned finite linehaul component verification");
            var plan=workforce.prepareScope(c,UUID.randomUUID(),input);
            return assignments.grant(StationSortingCommandPostgresCases.grantAccess(c,plan),new WorkforceSiteAssignments.GrantInput(site,permission,from,ends));});
    }
    private static UUID invite(AdminOnboardingPostgresFixture fixture,DataSource source,String password,String username,UUID request,JdbcWorkforceCommands workforce)throws Exception{
        UUID account=workforce.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic linehaul Driver",username,WorkforceCommands.Purpose.COURIER,"Owned genuine native linehaul component")).targetId();
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
            var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"courier-sender@example.invalid",Set.of("example.invalid"),"https://courier.example.invalid",true),Clock.systemUTC());
            assertTrue(StaffInvitationDeliveryWorker.courier(JdbcInvitationOutbox.courier(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC()),transport,()->true).runOne());
            var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getLast()));
            var match=java.util.regex.Pattern.compile("v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43}").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(match.find(),"LINEHAUL_NATIVE_SMTP_PROOF_REQUIRED");
            try(var proof=CourierProofEnvelope.parse(match.group())){byte[] raw=proof.verifier();try{
                JdbcStaffInvitationActivation.courier(source,fixture.protection(),Clock.systemUTC()).accept(proof.proofId(),raw,password,UUID.randomUUID(),UUID.randomUUID());
            }finally{Arrays.fill(raw,(byte)0);}}
        }return account;
    }
    private static LinehaulPlanningWorkflow workflow(DataSource source,JdbcOperationalStaffAdmission ops,JdbcCourierAdmission courier,boolean courierLabels){
        return new LinehaulPlanningWorkflow(ops,courier,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),
            new JdbcLinehaulPlanning(source,true,"TEST"),new JdbcStationParcelReads(source,true),new JdbcOperationsCoverageReads(source,true,"TEST"),courierLabels);
    }
    private static LinehaulPlanningWorkflow currentLegWorkflow(DataSource source,JdbcOperationalStaffAdmission ops){
        boolean courierLabels=false;JdbcCourierAdmission courier=null;
        // Match the actual Spring composition: current-leg coverage must be supplied
        // during REASSIGN too, not bypassed by the legacy seven-argument constructor.
        var beans=new org.springframework.beans.factory.support.StaticListableBeanFactory();
        beans.addBean("manifestWorkflow",StationManifestCommandPostgresCases.workflow(source,ops));
        return new LinehaulPlanningWorkflow(ops,courier,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),
            new JdbcLinehaulPlanning(source,true,"TEST"),new JdbcStationParcelReads(source,true),new JdbcOperationsCoverageReads(source,true,"TEST"),courierLabels,
            beans.getBeanProvider(com.elogistic.backend.workflow.internal.StationManifestWorkflow.class));
    }
    private static <T>T planningAccess(DataSource source,JdbcOperationalStaffAdmission admission,OperationalStaffAdmission.Context context,UUID site,
        Function<LinehaulPlanning.OpsAccess,T> work){
        return new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST").read(new StationInventory.Access(){
            public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
            public void requireCurrent(Object resource){admission.requireCurrent(context,resource);}
        },site,view->work.apply(new LinehaulPlanning.OpsAccess(){
            public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
            public UUID sessionId(){admission.requireCurrent(context);return context.sessionId();}
            public long securityVersion(){admission.requireCurrent(context);return context.actor().securityVersion();}
            public UUID requestId(){admission.requireCurrent(context);return context.requestId();}
            public void requireCurrent(Object resource){admission.requireCurrent(context,resource);view.requireCurrent(resource);}
            public void requireHeld(UUID parcel,UUID shipment){view.requireHeld(parcel,shipment);}
        }));
    }
    private static JdbcCourierAdmission courier(DataSource source,IdentitySessionCommands.AccessGrant access){
        return new JdbcCourierAdmission(source,token->{if(!"scoped-issued-courier".equals(token))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            return new CustomerAccessVerifier.Claim(access.sessionId(),access.accountId(),access.authVersion(),access.issuedAt(),access.expiresAt());},(request,session)->assertEquals(access.sessionId(),session),Clock.systemUTC());
    }
    private static LinehaulPlanning.CourierAccess access(JdbcCourierAdmission admission,CourierAdmission.Context c){return new LinehaulPlanning.CourierAccess(){
        public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){admission.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){admission.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){admission.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}
    };}
    private static Map<String,String> snapshot(AdminOnboardingPostgresFixture fixture,boolean planning)throws Exception{
        var tables=new ArrayList<>(List.of("dispatch.pilot_custody","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal","dispatch.station_parcel_allocation","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","pricing.pilot_quote","finance.pilot_shipping_obligation"));
        if(planning)tables.addAll(List.of("dispatch.linehaul_trip","dispatch.linehaul_trip_assignment","dispatch.linehaul_trip_revision","dispatch.linehaul_manifest_allocation","dispatch.station_command_receipt","dispatch.station_command_audit"));
        var hashes=new TreeMap<String,String>();try(var connection=fixture.database().migrationConnection();var q=connection.createStatement()){
            q.execute("SET ROLE "+fixture.database().owner());for(String table:tables){try(var r=q.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t")){assertTrue(r.next());hashes.put(table,r.getString(1));}}
        }return hashes;
    }
    void exercise(AdminOnboardingPostgresFixture fixture,DataSource source,String password,UUID site,UUID staff,String username,UUID request,
        JdbcStaffAdministration administration,JdbcWorkforceCommands workforce,JdbcWorkforceSiteAssignments assignments)throws Exception{
        Instant until=Instant.now().plusSeconds(3600);var cargo=snapshot(fixture,false);
        grant(source,request,staff,site,"TRANSFER_READ",until,administration,workforce,assignments);
        var opsSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.OPS),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
        try(var login=opsSessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var ops=StationSortingCommandPostgresCases.admission(source,login.access());var flow=workflow(source,ops,null,false);
            assertFalse(run(ops,c->flow.list(c,site,null,null,null,25)).canPrepare());
            assertEquals(1,run(ops,c->flow.eligible(c,site,null,25)).total());
            assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.drivers(c,site,UUID.randomUUID(),null,25))).code());
        }
        grant(source,request,staff,site,"TRANSFER_PREPARE",until,administration,workforce,assignments);
        String firstName="linehaul-first-"+UUID.randomUUID()+"@example.invalid",secondName="linehaul-second-"+UUID.randomUUID()+"@example.invalid";
        UUID first=invite(fixture,source,password,firstName,request,workforce),second=invite(fixture,source,password,secondName,request,workforce);
        try(var login=opsSessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
            var ops=StationSortingCommandPostgresCases.admission(source,login.access());var flow=workflow(source,ops,null,false);
            var eligible=run(ops,c->flow.eligible(c,site,null,25));assertEquals(1,eligible.total());var manifest=eligible.items().getFirst();assertEquals(2,manifest.itemCount());UUID destination=manifest.route().destinationSiteId();
            WorkforceSiteAssignments.Grant firstDestination=null;
            for(UUID driver:List.of(first,second))for(UUID end:List.of(site,destination))for(String permission:List.of("SITE_READ","LINEHAUL_TRIP_READ")){
                if(driver.equals(second)&&end.equals(destination)&&permission.equals("LINEHAUL_TRIP_READ"))continue;
                var granted=grant(source,request,driver,end,permission,until,administration,workforce,assignments);
                if(driver.equals(first)&&end.equals(destination)&&permission.equals("LINEHAUL_TRIP_READ"))firstDestination=granted;
            }
            assertEquals(List.of(first),run(ops,c->flow.drivers(c,site,manifest.id(),null,25)).items().stream().map(LinehaulPlanning.Driver::accountId).toList());
            var invalid=new LinehaulPlanning.Command(null,0,manifest.id(),manifest.version(),manifest.seal().id(),second);
            assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.command(c,site,UUID.randomUUID(),"CREATE",invalid))).code());
            grant(source,request,second,destination,"LINEHAUL_TRIP_READ",until,administration,workforce,assignments);
            assertEquals(2,run(ops,c->flow.drivers(c,site,manifest.id(),null,25)).total());
            var manifests=StationManifestCommandPostgresCases.workflow(source,ops);
            var draft=run(ops,c->manifests.list(c,site,null,"DRAFT",null,null,null,25)).items().getFirst();
            assertEquals(STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.command(c,site,UUID.randomUUID(),"CREATE",new LinehaulPlanning.Command(null,0,draft.id(),draft.version(),manifest.seal().id(),first)))).code());
            assertEquals(STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.command(c,site,UUID.randomUUID(),"CREATE",new LinehaulPlanning.Command(null,0,manifest.id(),manifest.version(),UUID.randomUUID(),first)))).code());
            assertEquals(PRECONDITION_STALE,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.command(c,site,UUID.randomUUID(),"CREATE",new LinehaulPlanning.Command(null,0,manifest.id(),manifest.version()+1,manifest.seal().id(),first)))).code());
            var input=new LinehaulPlanning.Command(null,0,manifest.id(),manifest.version(),manifest.seal().id(),first);UUID key=UUID.randomUUID();LinehaulPlanning.Result created;
            try(var pool=Executors.newFixedThreadPool(2)){
                var ready=new CountDownLatch(2);var go=new CountDownLatch(1);var futures=new ArrayList<Future<LinehaulPlanning.Result>>();
                for(int i=0;i<2;i++)futures.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));return run(ops,c->flow.command(c,site,key,"CREATE",input));}));
                assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();created=futures.getFirst().get(20,TimeUnit.SECONDS);var duplicate=futures.get(1).get(20,TimeUnit.SECONDS);
                assertEquals(created.trip(),duplicate.trip());assertNotEquals(created.receipt().replayed(),duplicate.receipt().replayed());
            }
            var currentLegFlow=currentLegWorkflow(source,ops);
            var trip=created.trip();assertEquals("ASSIGNED",trip.state());assertEquals(1,trip.version());assertEquals(first,trip.assignment().driverId());assertEquals(manifest.seal(),trip.seal());assertEquals(2,trip.items().size());
            assertTrue(trip.items().stream().allMatch(i->i.barcode().equals("AP-P-"+i.parcelId().toString().replace("-",""))));assertEquals(cargo,snapshot(fixture,false),"Planning must not move cargo or mutate its sealed source");
            assertEquals(0,run(ops,c->flow.eligible(c,site,null,25)).total());assertEquals(trip,run(ops,c->flow.detail(c,site,trip.id())));
            assertEquals(trip,run(ops,c->flow.recover(c,site,key)).trip());
            assertEquals(STATE_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.command(c,site,UUID.randomUUID(),"CREATE",input))).code());
            assertEquals(IDEMPOTENCY_CONFLICT,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.command(c,site,key,"CREATE",invalid))).code());
            var nativeSessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,s,p)->{},Clock.systemUTC());
            try(var firstLogin=nativeSessions.loginIdentity(new IdentitySessionCommands.Login(firstName,password,UUID.randomUUID()));var secondLogin=nativeSessions.loginIdentity(new IdentitySessionCommands.Login(secondName,password,UUID.randomUUID()))){
                var d1=courier(source,firstLogin.access());var d2=courier(source,secondLogin.access());var reads=new JdbcLinehaulPlanning(source,true,"TEST");
                // Nam7387005471: first-leg, pre-handover get() only on the issued native Trip view.
                var firstFlow=workflow(source,ops,d1,true);var secondFlow=workflow(source,ops,d2,true);
                assertEquals(1,d1.execute("scoped-issued-courier",UUID.randomUUID(),c->reads.courierList(access(d1,c),null,25)).total());
                assertEquals(0,d2.execute("scoped-issued-courier",UUID.randomUUID(),c->reads.courierList(access(d2,c),null,25)).total());
                assertEquals(trip,d1.execute("scoped-issued-courier",UUID.randomUUID(),c->firstFlow.courierDetail(c,trip.id())),"Owning Orders.get must enrich exactly the assigned Manifest set on the original native connection");
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->d2.execute("scoped-issued-courier",UUID.randomUUID(),c->secondFlow.courierDetail(c,trip.id()))).code());
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->d2.execute("scoped-issued-courier",UUID.randomUUID(),c->reads.courierDetail(access(d2,c),trip.id(),LinehaulPlanning.TripView::trip))).code());
                var escaped=new AtomicReference<LinehaulPlanning.TripView>();
                d1.execute("scoped-issued-courier",UUID.randomUUID(),c->reads.courierDetail(access(d1,c),trip.id(),view->{escaped.set(view);assertEquals(trip.id(),view.trip().id());
                    assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->view.requireCurrent(new Object())).code());
                    assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->view.requireHeld(UUID.randomUUID(),UUID.randomUUID())).code());
                    try(var pool=Executors.newSingleThreadExecutor()){
                        var failure=assertThrows(ExecutionException.class,()->pool.submit(view::trip).get(3,TimeUnit.SECONDS));
                        assertInstanceOf(LinehaulPlanning.Failure.class,failure.getCause());assertEquals(AUTHORITY_REQUIRED,((LinehaulPlanning.Failure)failure.getCause()).code());
                    }
                    for(var item:trip.items())view.requireHeld(item.parcelId(),item.shipmentId());return true;}));
                assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->escaped.get().trip()).code());
                var change=new LinehaulPlanning.Command(trip.id(),1,null,0,null,second);UUID fault=UUID.randomUUID();var before=snapshot(fixture,true);
                // Genuine pre-write proof: original holder/physical connection/thread only;
                // no copied DTO or escaped callback may authorize a later mutation.
                var escapedSource=new AtomicReference<LinehaulPlanning.ReassignmentView>();
                var kernel=new JdbcLinehaulPlanning(source,true,"TEST");
                var aborted=assertThrows(IllegalStateException.class,()->run(ops,c->planningAccess(source,ops,c,site,a->
                    kernel.reassignWithSource(a,site,UUID.randomUUID(),change,view->{
                        escapedSource.set(view);var physical=TransactionSynchronizationManager.getResource(source);
                        assertEquals(trip.id(),view.trip().id());assertEquals(trip.version(),view.trip().version());
                        assertEquals(trip.route(),view.trip().route());assertEquals(trip.items().size(),view.trip().items().size());
                        assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->view.requireCurrent(new Object())).code());
                        try(var pool=Executors.newSingleThreadExecutor()){
                            var failure=assertThrows(ExecutionException.class,()->pool.submit(view::trip).get(3,TimeUnit.SECONDS));
                            assertInstanceOf(LinehaulPlanning.Failure.class,failure.getCause());assertEquals(AUTHORITY_REQUIRED,((LinehaulPlanning.Failure)failure.getCause()).code());
                        }
                        var holder=(org.springframework.jdbc.datasource.ConnectionHolder)physical;
                        TransactionSynchronizationManager.unbindResource(source);
                        try{
                            TransactionSynchronizationManager.bindResource(source,new org.springframework.jdbc.datasource.ConnectionHolder(holder.getConnection()));
                            assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,view::trip).code());
                        }finally{TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,physical);}
                        throw new IllegalStateException("OWNED_REASSIGNMENT_PREWRITE_ABORT");
                    },LinehaulPlanning.RecordedView::result))));
                assertEquals("OWNED_REASSIGNMENT_PREWRITE_ABORT",aborted.getMessage());
                assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->escapedSource.get().trip()).code());
                assertEquals(before,snapshot(fixture,true));
                UUID nestedKey=UUID.randomUUID();
                assertEquals(PRECONDITION_STALE,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->planningAccess(source,ops,c,site,a->
                    kernel.reassignWithSource(a,site,UUID.randomUUID(),change,view->{
                        assertEquals(1,view.trip().version());
                        flow.command(c,site,nestedKey,"REASSIGN",change);
                        return null; // Owning adapter rechecks the issued old source BEFORE writing.
                    },LinehaulPlanning.RecordedView::result)))).code());
                assertEquals(before,snapshot(fixture,true));
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.recover(c,site,nestedKey))).code());
                // Ordinary read stability remains strict; only the new command-scoped
                // pre-write proof closes before the legitimate assignment transition.
                assertEquals(AUTHORITY_REQUIRED,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->{
                    flow.detail(c,site,trip.id());return currentLegFlow.command(c,site,UUID.randomUUID(),"REASSIGN",change);
                })).code());assertEquals(before,snapshot(fixture,true));
                UUID rolledKey=UUID.randomUUID();var wrote=new java.util.concurrent.atomic.AtomicBoolean();
                assertThrows(IllegalStateException.class,()->run(ops,c->{
                    currentLegFlow.command(c,site,rolledKey,"REASSIGN",change);wrote.set(true);
                    throw new IllegalStateException("OWNED_AFTER_REASSIGN_WRITE_ROLLBACK");
                }));assertTrue(wrote.get());assertEquals(before,snapshot(fixture,true));
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.recover(c,site,rolledKey))).code());
                fixture.database().ownerExecute("CREATE FUNCTION dispatch.reject_linehaul_audit_test() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.operation='TRIP_REASSIGN' THEN RAISE EXCEPTION 'OWNED_LINEHAUL_AUDIT_FAILURE';END IF;RETURN NEW;END $$;CREATE TRIGGER reject_linehaul_audit_test BEFORE INSERT ON dispatch.station_command_audit FOR EACH ROW EXECUTE FUNCTION dispatch.reject_linehaul_audit_test()");
                try{assertThrows(RuntimeException.class,()->run(ops,c->currentLegFlow.command(c,site,fault,"REASSIGN",change)));}finally{fixture.database().ownerExecute("DROP TRIGGER reject_linehaul_audit_test ON dispatch.station_command_audit;DROP FUNCTION dispatch.reject_linehaul_audit_test()");}
                assertEquals(before,snapshot(fixture,true));assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.recover(c,site,fault))).code());
                var changed=run(ops,c->currentLegFlow.command(c,site,fault,"REASSIGN",change));assertEquals(2,changed.trip().version());assertEquals(second,changed.trip().assignment().driverId());
                assertTrue(run(ops,c->currentLegFlow.command(c,site,fault,"REASSIGN",change)).receipt().replayed());
                assertEquals(PRECONDITION_STALE,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->currentLegFlow.command(c,site,UUID.randomUUID(),"REASSIGN",change))).code());
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->d1.execute("scoped-issued-courier",UUID.randomUUID(),c->reads.courierDetail(access(d1,c),trip.id(),LinehaulPlanning.TripView::trip))).code());
                assertEquals(second,d2.execute("scoped-issued-courier",UUID.randomUUID(),c->reads.courierDetail(access(d2,c),trip.id(),LinehaulPlanning.TripView::trip)).assignment().driverId());
                assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->d1.execute("scoped-issued-courier",UUID.randomUUID(),c->firstFlow.courierDetail(c,trip.id()))).code());
                assertEquals(changed.trip(),d2.execute("scoped-issued-courier",UUID.randomUUID(),c->secondFlow.courierDetail(c,trip.id())));
                assertEquals(trip,run(ops,c->flow.command(c,site,key,"CREATE",input)).trip(),"Original receipt remains immutable after reassignment");
            }
            UUID oldGrant=Objects.requireNonNull(firstDestination).id();administration.execute(request,first,c->{var plan=workforce.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(first,1,"REVOKE_SITE",null,oldGrant,null,null,null,"Owned short Driver grant verification"));return assignments.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),1);});
            assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->currentLegFlow.command(c,site,UUID.randomUUID(),"REASSIGN",
                new LinehaulPlanning.Command(trip.id(),2,null,0,null,first)))).code(),"Revoked Driver authority cannot be reused");
            Instant ends=Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(8);grant(source,request,first,destination,"LINEHAUL_TRIP_READ",ends,administration,workforce,assignments);
            UUID lateKey=UUID.randomUUID();var before=snapshot(fixture,true);var staged=new java.util.concurrent.atomic.AtomicBoolean();
            RuntimeException denied=assertThrows(RuntimeException.class,()->run(ops,c->{var result=currentLegFlow.command(c,site,lateKey,"REASSIGN",new LinehaulPlanning.Command(trip.id(),2,null,0,null,first));staged.set(true);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public int getOrder(){return Integer.MIN_VALUE;}@Override public void beforeCommit(boolean readOnly){
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);while(Instant.now().isBefore(ends.plusMillis(500))){assertTrue(System.nanoTime()<deadline,"LINEHAUL_REAL_DRIVER_EXPIRY_DEADLINE");try{Thread.sleep(20);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}}
                }});return result;}));assertTrue(staged.get());boolean classified=false;
            for(Throwable cause=denied;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql&&sql.getMessage().lines().findFirst().orElse("").equals("ERROR: AUTHORITY_REQUIRED"))classified=true;
            assertTrue(classified,"Deferred completion must reject actual expired Driver authority");assertEquals(before,snapshot(fixture,true));
            assertEquals(RESOURCE_NOT_FOUND,assertThrows(LinehaulPlanning.Failure.class,()->run(ops,c->flow.recover(c,site,lateKey))).code());assertEquals(cargo,snapshot(fixture,false));
        }
    }
}

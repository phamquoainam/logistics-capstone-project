package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.TariffPublications.*;
import com.elogistic.backend.pricing.internal.application.*;
import com.elogistic.backend.pricing.internal.infrastructure.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcPilotCoverage;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.PricingPublicationExecution;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Real controlled IAM/SMTP/activation, physical PG transaction and owning Pricing adapter.
 * Component evidence only; browser/HTTPS feature acceptance is separate. */
final class TariffPublisherPostgresCases {
    private final PricingPublicationPostgresCases producer;
    TariffPublisherPostgresCases(PostgreSQLContainer pg)throws Exception{producer=new PricingPublicationPostgresCases(pg);}
    private final class Setup implements AutoCloseable {
        final PricingPublicationPostgresCases.MutableClock clock=new PricingPublicationPostgresCases.MutableClock();
        final PricingPublicationPostgresCases.Fixture f=producer.new Fixture(clock);
        final ThreadLocal<StaffRequestContext.Request> request=new ThreadLocal<>();
        final PricingPublicationExecution execution=new PricingPublicationExecution(f.admission,request::get,new JdbcPilotCoverage(f.source,null,clock,null,"TEST"));
        final JdbcPilotQuoteStore quoteStore;
        final JdbcTariffPublicationStore store;
        final TariffPublicationCommands commands;
        final String email="publisher-"+UUID.randomUUID()+"@example.invalid";
        final UUID actor;
        Setup()throws Exception{this(false);}
        Setup(boolean road)throws Exception{
            if (road) {
                var db=f.admin.database();
                var calendar=ReturnRecipientSchemaPostgresCases.roadServices(db,db.flyway("latest",f.admin.realm()));
                String security="""
                        SELECT jsonb_agg(jsonb_build_array(oid,proowner,proacl,prosecdef,proconfig) ORDER BY oid)::text
                        FROM pg_proc WHERE proname IN ('valid_tariff_draft_snapshot','commit_tariff_mutation')
                        """;
                var prior=f.jdbc.queryForObject(security,String.class);
                String schema="SELECT nspacl::text FROM pg_namespace WHERE nspname='pricing'";
                var acl=f.jdbc.queryForObject(schema,String.class);
                var pricing=org.flywaydb.core.Flyway.configure().configuration(calendar.getConfiguration()).target("120").load();
                assertEquals(1,pricing.migrate().migrationsExecuted);
                pricing.validate();
                assertEquals(0,pricing.migrate().migrationsExecuted);
                assertEquals(prior,f.jdbc.queryForObject(security,String.class));
                assertEquals(acl,f.jdbc.queryForObject(schema,String.class));
                assertFalse(f.jdbc.queryForObject("SELECT has_schema_privilege('pricing_tariff_writer','pricing','CREATE')",Boolean.class));
                assertFalse(f.jdbc.queryForObject("SELECT has_table_privilege('pricing.pilot_tariff_version','INSERT')",Boolean.class));
            }
            byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);
            quoteStore=new JdbcPilotQuoteStore(f.source,Map.of("v1",key),"v1",road);Arrays.fill(key,(byte)0);
            store=new JdbcTariffPublicationStore(f.source,execution,quoteStore,clock);
            commands=new TariffPublicationCommandApplication(new TariffPublicationApplication(store,clock,UUID::randomUUID,true),execution);
            actor=f.principal(email);
        }
        <T>T call(java.util.function.Supplier<T> work){
            try(var login=f.login(email)){
                request.set(new StaffRequestContext.Request(UUID.randomUUID(),f.tokens.issue(login.access())));
                try{return work.get();}finally{request.remove();}
            }
        }
        List<Route> routes(){return call(()->execution.execute(Permission.TARIFF_DRAFT,a->store.catalog().routes()));}
        void grant(boolean publish){
            grant(routes(),publish);
        }
        void grant(List<Route> routes,boolean publish){
            for(var r:routes)for(var p:publish?List.of(Permission.TARIFF_DRAFT,Permission.TARIFF_PUBLISH):List.of(Permission.TARIFF_DRAFT)){
                var s=r.scope();f.capabilities.grant(f.command(actor,LocalPricingCapabilityProvisioner.Profile.R28,
                    com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Permission.valueOf(p.name()),
                    new com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Scope(s.serviceCode(),s.datasetVersion(),s.originCode(),s.destinationCode())));
            }
        }
        Change change(Instant at,long first){return new Change(at,new Rates(first,3000,38000,5000));}
        Instant future(){return clock.instant().plusSeconds(120).truncatedTo(java.time.temporal.ChronoUnit.MICROS);}
        long count(String table){return f.jdbc.queryForObject("SELECT count(*) FROM pricing."+table,Long.class);}
        public void close()throws Exception{f.close();}
    }
    void genuineDraftPreviewPublishReplayAndImmutableReader()throws Exception{
        roadPublications();
        try(var s=new Setup()){
            s.grant(true);var catalog=s.call(()->s.commands.list(0).catalog());var original=catalog.policy();var at=s.future();var key=UUID.randomUUID();
            var draft=s.call(()->s.commands.create(s.change(at,27000),key));
            assertEquals(draft,s.call(()->s.commands.create(s.change(at,27000),key)));assertEquals(1,s.count("tariff_draft_revision"));
            var route=catalog.routes().getFirst().scope();var preview=s.call(()->s.commands.preview(draft.id(),route,List.of(new PilotQuotes.Parcel(700,100,100,100))));
            assertTrue(preview.totalVnd()>0);assertEquals(0,s.count("pilot_quote"));assertEquals(1,s.count("pilot_tariff_version"));
            var updated=s.call(()->s.commands.update(draft.id(),1,s.change(at,29000),UUID.randomUUID()));assertEquals(2,updated.version());
            var publishKey=UUID.randomUUID();var published=s.call(()->s.commands.publish(draft.id(),2,publishKey));assertEquals(3,published.version());assertNotNull(published.publishedVersion());
            assertEquals(published,s.call(()->s.commands.publish(draft.id(),2,publishKey)));
            assertEquals(published,s.call(()->s.commands.receipt(publishKey,Operation.PUBLISH).result()));
            assertEquals(1,s.count("tariff_publication"));assertEquals(3,s.count("tariff_command_receipt"));assertEquals(3,s.count("tariff_draft_revision"));
            assertEquals(TariffPublicationFailure.Code.ALREADY_PUBLISHED,assertThrows(TariffPublicationFailure.class,()->s.call(()->s.commands.update(draft.id(),3,s.change(s.future(),1),UUID.randomUUID()))).code());
            assertEquals(original,s.call(()->s.execution.execute(Permission.TARIFF_DRAFT,a->s.quoteStore.rules(at.minusSeconds(1)))));
            var current=s.call(()->s.execution.execute(Permission.TARIFF_DRAFT,a->s.quoteStore.rules(at.plusSeconds(1))));assertEquals(published.publishedVersion(),current.version());assertEquals(29000,current.intraFirstVnd());
            assertEquals(original,s.call(()->s.execution.execute(Permission.TARIFF_DRAFT,a->s.quoteStore.issuedRules(original.version(),at.minusSeconds(1)).orElseThrow())));
            assertThrows(IllegalStateException.class,s.store::requireJoinedWriteTransaction);
        }
    }
    /** Combined V55/V56 compatibility: genuine R28 publication and anonymous owner reads at physical PG time. */
    void networkReaderTracksGenuinePublicationCutover()throws Exception{
        try(var s=new Setup();var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()){
            s.grant(true);
            context.getEnvironment().setActiveProfiles("customer","identity");
            context.registerBean("identityHttpClock",Clock.class,()->s.clock);
            context.registerBean(com.elogistic.backend.merchant.api.customer.PilotCoverage.class,()->new JdbcPilotCoverage(s.f.source,null,s.clock,null,"TEST"));
            context.registerBean(PublicPilotEstimates.class,()->new PilotEstimateApplication(s.quoteStore,s.clock,true));
            context.register(com.elogistic.backend.workflow.internal.NetworkCoverageComposition.class);context.refresh();
            var reader=context.getBean(NetworkTariffAvailability.class);
            var manager=new org.springframework.jdbc.datasource.DataSourceTransactionManager(s.f.source);manager.setEnforceReadOnly(true);
            var read=new org.springframework.transaction.support.TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            var clockRelation=new java.util.concurrent.atomic.AtomicReference<String>("NETWORK_PRICING_TIME_UNOBSERVED");
            java.util.function.Function<String,NetworkTariffAvailability.Result> available=dataset->read.execute(status->{
                var asOf=s.f.jdbc.queryForObject("SELECT transaction_timestamp()",java.sql.Timestamp.class).toInstant();
                clockRelation.set("NETWORK_PRICING_DB_AHEAD_MICROS="+java.time.temporal.ChronoUnit.MICROS.between(s.clock.instant(),asOf));
                return reader.current(new NetworkTariffAvailability.Request(dataset,"ROAD_STANDARD","SIM-A1","SIM-B1",asOf));
            });
            var before=available.apply("ARGO-SIM-COVERAGE-1");assertEquals(NetworkTariffAvailability.State.AVAILABLE,before.state(),clockRelation::get);
            var at=s.clock.instant().plusSeconds(12).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            var draft=s.call(()->s.commands.create(s.change(at,31000),UUID.randomUUID()));
            var publication=s.call(()->s.commands.publish(draft.id(),1,UUID.randomUUID()));
            assertNotEquals(before.tariffVersion(),publication.publishedVersion());assertEquals(before,available.apply("ARGO-SIM-COVERAGE-1"));
            var missing=available.apply("UNMAPPED-DATASET");assertEquals(NetworkTariffAvailability.State.UNAVAILABLE,missing.state());assertNull(missing.tariffVersion());
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
            while(s.clock.instant().isBefore(at.plusMillis(100))){assertTrue(System.nanoTime()<deadline,"NETWORK_PRICING_CUTOVER_DEADLINE");Thread.sleep(50);}
            var after=available.apply("ARGO-SIM-COVERAGE-1");assertEquals(NetworkTariffAvailability.State.AVAILABLE,after.state(),clockRelation::get);assertEquals(publication.publishedVersion(),after.tariffVersion());
            assertEquals(1,s.count("tariff_publication"));assertEquals(2,s.count("tariff_command_receipt"));assertEquals(0,s.count("pilot_quote"));
        }
    }
    private void roadPublications()throws Exception{
        try(var s=new Setup(true)){
            var at=s.future();
            for(var service:RoadService.values()){
                var commands=s.commands.forService(service);
                var catalog=s.call(()->s.execution.execute(Permission.TARIFF_DRAFT,a->s.store.catalog(service)));
                s.grant(catalog.routes(),true);
                var original=s.call(()->commands.list(0)).catalog().policy();
                var rate=new PilotQuotes.LocalRate(original.local().firstVnd()+1000,original.local().stepVnd()+100);
                var change=new Change(at,new Rates(28000,3200,43000,5500,rate));
                var draft=s.call(()->commands.create(change,UUID.randomUUID()));
                var local=catalog.routes().stream().filter(r->r.classification().equals("LOCAL")).findFirst().orElseThrow();
                for(int grams:List.of(500,501)){
                    var preview=s.call(()->commands.preview(draft.id(),local.scope(),List.of(new PilotQuotes.Parcel(grams,100,100,100))));
                    assertEquals(rate.firstVnd()+(grams==500?0:rate.stepVnd()),preview.totalVnd());
                }
                var key=UUID.randomUUID();
                var published=s.call(()->commands.publish(draft.id(),1,key));
                assertEquals(published,s.call(()->commands.publish(draft.id(),1,key)));
                java.util.function.Function<Instant,PilotQuotes.Rules> lookup=time->s.call(()->s.execution.execute(
                    Permission.TARIFF_DRAFT,a->service==RoadService.ROAD_STANDARD?s.quoteStore.rules(time):s.quoteStore.dropOffOffers(time).get(service)));
                assertEquals(original,lookup.apply(at.minusNanos(1000)));
                var current=lookup.apply(at);
                assertEquals(published.publishedVersion(),current.version());
                assertEquals(rate,current.local());
                assertEquals(28000,current.intraFirstVnd());
                assertEquals(43000,current.interFirstVnd());
                assertEquals(original,s.call(()->s.execution.execute(Permission.TARIFF_DRAFT,a->s.quoteStore.issuedRules(original.version(),at).orElseThrow())));
            }
            assertEquals(3,s.count("tariff_publication"));
            assertEquals(6,s.count("tariff_command_receipt"));
            assertEquals(6,s.count("pilot_tariff_version"));
            assertEquals(0,s.count("pilot_quote"));
        }
    }
    void scopeDenialAndMandatoryAuditFailureRollbackMutation()throws Exception{
        try(var s=new Setup()){
            var route=s.routes().getFirst().scope();s.f.capabilities.grant(s.f.command(s.actor,LocalPricingCapabilityProvisioner.Profile.R28,
                com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Permission.TARIFF_DRAFT,
                new com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Scope(route.serviceCode(),route.datasetVersion(),route.originCode(),route.destinationCode())));
            assertThrows(com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Failure.class,()->s.call(()->s.commands.create(s.change(s.future(),27000),UUID.randomUUID())));assertEquals(0,s.count("tariff_draft"));
            // Remaining scopes are genuinely provisioned, never a role label or a mock Access.
            for(var r:s.routes().stream().skip(1).toList()){
                var v=r.scope();s.f.capabilities.grant(s.f.command(s.actor,LocalPricingCapabilityProvisioner.Profile.R28,com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Permission.TARIFF_DRAFT,new com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Scope(v.serviceCode(),v.datasetVersion(),v.originCode(),v.destinationCode())));
            }
            s.f.admin.database().ownerExecute("ALTER TABLE pricing.tariff_audit ADD CONSTRAINT synthetic_audit_failure CHECK(false) NOT VALID");
            try{assertThrows(RuntimeException.class,()->s.call(()->s.commands.create(s.change(s.future(),27000),UUID.randomUUID())));}finally{s.f.admin.database().ownerExecute("ALTER TABLE pricing.tariff_audit DROP CONSTRAINT synthetic_audit_failure");}
            for(var table:List.of("tariff_draft","tariff_draft_revision","tariff_command_receipt","tariff_audit"))assertEquals(0,s.count(table));
            var draft=s.call(()->s.commands.create(s.change(s.future(),27000),UUID.randomUUID()));
            assertThrows(com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Failure.class,()->s.call(()->s.commands.publish(draft.id(),1,UUID.randomUUID())));
            assertEquals(1,s.count("pilot_tariff_version"));assertEquals(0,s.count("tariff_publication"));
            // Genuine admission beforeCommit expiry must roll back already-executed Pricing SQL.
            long rows=s.count("tariff_draft");
            assertThrows(RuntimeException.class,()->s.call(()->s.execution.execute(Permission.TARIFF_DRAFT,a->{
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public int getOrder(){return Integer.MIN_VALUE;}public void beforeCommit(boolean readOnly){s.clock.advance(Duration.ofHours(2));}});
                return new TariffPublicationApplication(s.store,s.clock,UUID::randomUUID,true).create(a,s.change(s.future(),28000),UUID.randomUUID());
            })));
            assertEquals(rows,s.count("tariff_draft"));assertEquals(1,s.count("tariff_command_receipt"));
        }
    }
    void concurrentPublicationHasOneEffectiveVersion()throws Exception{
        try(var s=new Setup()){
            s.grant(true);var at=s.future();
            var first=s.call(()->s.commands.create(s.change(at,27000),UUID.randomUUID()));
            var second=s.call(()->s.commands.create(s.change(at,28000),UUID.randomUUID()));
            var start=new CountDownLatch(1);
            try(var workers=Executors.newFixedThreadPool(2)){
                var futures=new ArrayList<Future<Object>>();
                for(var draft:List.of(first,second))futures.add(workers.submit(()->{
                    assertTrue(start.await(10,TimeUnit.SECONDS));
                    try{return s.call(()->s.commands.publish(draft.id(),1,UUID.randomUUID()));}
                    catch(TariffPublicationFailure failure){return failure.code();}
                }));
                start.countDown();var results=new ArrayList<Object>();for(var future:futures)results.add(future.get(30,TimeUnit.SECONDS));
                assertEquals(1,results.stream().filter(Draft.class::isInstance).count());
                assertEquals(1,results.stream().filter(TariffPublicationFailure.Code.EFFECTIVE_DATE_CONFLICT::equals).count());
            }
            assertEquals(2,s.count("pilot_tariff_version"));assertEquals(1,s.count("tariff_publication"));
            assertEquals(3,s.count("tariff_draft_revision"));assertEquals(3,s.count("tariff_command_receipt"));
        }
    }
}

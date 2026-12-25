package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcReturnDropOffOrigins;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Reuses the genuine two-party Release fixture, including rollback, concurrency and replay.
 * This proves provider composition on isolated PG; it is not Mobile acceptance. */
class ReleaseFailureSourcePostgresCases implements ReleasedCompletionCohortConsumer {
    private JdbcFailedDelivery failures;

    FailedDeliveryCommands install(AdminOnboardingPostgresFixture fixture, DataSource source) {
        var db = fixture.database();
        var schema = Flyway.configure().configuration(db.flyway("latest").getConfiguration())
                .locations("classpath:db/migration","classpath:remittance-workforce","classpath:cod-remittance-migration",
                        "classpath:persistent-admin-compatibility").target("96.3").load();
        assertEquals(5, schema.migrate().migrationsExecuted);
        var placeholders=new java.util.HashMap<>(schema.getConfiguration().getPlaceholders());
        placeholders.put("persistentTestDatabase",db.name());
        schema=Flyway.configure().configuration(schema.getConfiguration()).locations("classpath:db/migration",
                "classpath:remittance-workforce","classpath:cod-remittance-migration","classpath:persistent-admin-compatibility",
                "classpath:persistent-exception-compatibility","classpath:persistent-reattempt-pod-compatibility")
                .placeholders(placeholders).target("100").load();
        assertEquals(2, schema.migrate().migrationsExecuted);
        schema.validate();
        failures = new JdbcFailedDelivery(source, "TEST", () -> true);
        return failures;
    }

    @Override public void accept(AdminOnboardingPostgresFixture fixture, DataSource source, JdbcCourierAdmission issuer,
            JdbcStationDeliveryRelease released, StationDeliveryRelease.Reference reference,
            List<StationParcelReads.Label> labels, String login, String password) {
        var jdbc = new JdbcTemplate(source);
        var origins=new JdbcReturnDropOffOrigins(source,()->true);
        assertEquals(labels.size(), jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_source", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt", Integer.class));
        assertTrue(jdbc.queryForObject("SELECT has_table_privilege(current_user,'dispatch.pilot_intake_acceptance','SELECT')",Boolean.class));
        assertFalse(jdbc.queryForObject("SELECT has_table_privilege(current_user,'dispatch.pilot_intake_acceptance','UPDATE')",Boolean.class));
        assertThrows(IllegalStateException.class,()->origins.requireOriginal(new Object(),labels.getFirst().shipmentId(),"wrong-code"));
        assertThrows(IllegalStateException.class,()->issuer.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                origins.requireOriginal(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),
                        labels.getFirst().shipmentId(),"wrong-code")));
        assertThrows(IllegalStateException.class,()->issuer.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                new JdbcReturnDropOffOrigins(source,()->false).requireOriginal(
                        org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),
                        labels.getFirst().shipmentId(),"wrong-code")));
        for (var label : labels) {
            var binding = new StationParcelReads.Binding(label.parcelId(), label.shipmentId());
            issuer.execute("assignment-courier", java.util.UUID.randomUUID(), actor -> {
                var access = DeliveryAssignmentNativePostgresCases.releasedCourier(issuer, actor);
                return released.withCurrent(access, reference, binding, view -> {
                    var resource=org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source);
                    var booked=jdbc.queryForObject("SELECT q.drop_off_code FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id WHERE s.id=?",
                            String.class,binding.shipmentId());
                    var origin=origins.requireOriginal(resource,binding.shipmentId(),booked);
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance a JOIN dispatch.carrier_site_version v ON v.id=a.site_version_id WHERE a.shipment_id=? AND a.site_id=? AND v.version=?",
                            Integer.class,binding.shipmentId(),origin.originalStation().id(),origin.originalStation().version()));
                    var snapshot = view.snapshot();
                    var item = snapshot.items().stream().filter(p -> p.binding().equals(binding)).findFirst().orElseThrow();
                    var original = new FailedDeliveryReads.Release(binding,
                            new FailedDeliveryReads.Revision(reference.assignmentId(), reference.assignmentVersion()),
                            actor.actor().accountId(), snapshot.movementId(), item.custodyVersion());
                    var root = failures.initial((tx, actual) -> {
                        assertEquals(original, actual);
                        view.requireCurrent(tx);
                        view.requireReleased(actual.binding());
                    }, original);
                    assertEquals(1, root.version());
                    assertEquals(1, jdbc.queryForObject("""
                            SELECT count(*) FROM orders.failed_delivery_source
                             WHERE id=? AND parcel_id=? AND shipment_id=? AND assignment_id=?
                               AND assignment_version=? AND courier_id=? AND movement_id=? AND custody_version=?
                            """, Integer.class, root.id(), binding.parcelId(), binding.shipmentId(),
                            reference.assignmentId(), reference.assignmentVersion(), original.courierId(),
                            snapshot.movementId(), item.custodyVersion()));
                    return root;
                });
            });
        }
        assertEquals(labels.size(), jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_source", Integer.class));
    }

    private static com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands.Access completionAccess(
            JdbcCourierAdmission issuer,com.elogistic.backend.identity.api.staff.CourierAdmission.Context actor) {
        return new com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands.Access() {
            public java.util.UUID accountId(){return actor.actor().accountId();}
            public java.util.UUID sessionId(){return actor.sessionId();}
            public long securityVersion(){return actor.actor().securityVersion();}
            public java.util.UUID requestId(){return actor.requestId();}
            public String environment(){return "TEST";}
            public void requireCurrent(Object resource){issuer.requireCurrent(actor,resource);}
        };
    }

    /** Genuine Release and Orders writes; Station/Courier operation callbacks remain Source/Test fixtures. */
    void verifyRequestLookup(DataSource source,JdbcCourierAdmission issuer,JdbcStationDeliveryRelease released,
            StationDeliveryRelease.Reference reference,StationParcelReads.Label label) {
        var jdbc=new JdbcTemplate(source);
        int attemptsBefore=jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt",Integer.class);
        int requestsBefore=jdbc.queryForObject("SELECT count(*) FROM orders.handback_request",Integer.class);
        var binding=new StationParcelReads.Binding(label.parcelId(),label.shipmentId());
        var failureKey=java.util.UUID.randomUUID();var requestKey=java.util.UUID.randomUUID();
        class Read {
            <T> T run(java.util.function.BiFunction<com.elogistic.backend.orders.api.FailedDeliveryReads.Release,
                    com.elogistic.backend.orders.api.FailedDeliveryCommands.Authority,T> work) {
                return issuer.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                        released.withCurrent(DeliveryAssignmentNativePostgresCases.releasedCourier(issuer,actor),reference,binding,view->{
                    var snapshot=view.snapshot();var item=snapshot.items().stream().filter(p->p.binding().equals(binding)).findFirst().orElseThrow();
                    var original=new FailedDeliveryReads.Release(binding,new FailedDeliveryReads.Revision(reference.assignmentId(),reference.assignmentVersion()),
                            actor.actor().accountId(),snapshot.movementId(),item.custodyVersion());
                    var proof=new FailedDeliveryCommands.Authority() {
                        public void requireCurrent(Object resource,FailedDeliveryReads.Release load) {
                            issuer.requireCurrent(actor,resource);assertEquals(original,load);view.requireCurrent(resource);view.requireReleased(binding);
                        }
                        public void requireReceipt(Object resource,FailedDeliveryReads.Release load,java.util.UUID key) {
                            requireCurrent(resource,load);assertEquals(failureKey,key);
                        }
                        public void requireLineage(Object resource,FailedDeliveryReads.Release first,FailedDeliveryReads.Release next,FailedDeliveryReads.Revision decision) {
                            requireCurrent(resource,next);assertEquals(first,next);assertNull(decision);
                        }
                    };
                    return work.apply(original,proof);
                }));
            }
        }
        var read=new Read();
        assertThrows(IllegalStateException.class,()->read.run((load,proof)->failures.input(proof,load,requestKey)));
        var attempt=read.run((load,proof)->failures.confirm(proof,new FailedDeliveryCommands.FailureInput(failureKey,load,
                failures.initial(proof,load),1,FailedDeliveryReads.Reason.REFUSED,FailedDeliveryReads.ContactOutcome.RECIPIENT_REFUSED,
                FailedDeliveryReads.SiteVerification.NOT_VERIFIED,true)));
        assertEquals(2,attempt.history().version());
        // A failed original assignment cannot begin a successful POD, even before a handback exists.
        var writer=new com.elogistic.backend.orders.internal.infrastructure.JdbcCourierDeliveryCompletions(
                source,"TEST",()->true,java.time.Clock.systemUTC(),java.time.Duration.ofMinutes(5),failures);
        var denied=assertThrows(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Failure.class,()->
                issuer.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                    new com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands(writer,released).reserve(
                        completionAccess(issuer,actor),new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference(
                            reference.assignmentId(),reference.assignmentVersion()),binding,1,java.util.UUID.randomUUID(),
                        new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Content("image/jpeg",32,"a".repeat(64)))));
        assertEquals(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Code.STATE_CONFLICT,denied.code());
        // The INVOKER/deferred DB guard must also reject a caller that bypasses the optional application gate.
        var rejected=assertThrows(org.springframework.dao.DataAccessException.class,()->
                issuer.execute("assignment-courier",java.util.UUID.randomUUID(),actor->jdbc.update("""
                    INSERT INTO orders.delivery_pod_reservation(original_key,actor_id,session_id,security_version,request_id,
                     environment,site_id,assignment_id,assignment_version,parcel_id,shipment_id,release_movement_id,custody_version,
                     expected_version,declared_mime,declared_bytes,declared_sha256,expires_at)
                    SELECT ?,?,?,?,?,s.environment,a.site_id,s.assignment_id,s.assignment_version,s.parcel_id,s.shipment_id,
                     s.movement_id,s.custody_version,1,'image/png',68,?,clock_timestamp()+interval '2 minutes'
                    FROM orders.failed_delivery_source s JOIN dispatch.delivery_assignment a
                     ON a.id=s.assignment_id AND a.version=s.assignment_version WHERE s.parcel_id=?
                    """,java.util.UUID.randomUUID(),actor.actor().accountId(),actor.sessionId(),actor.actor().securityVersion(),actor.requestId(),"a".repeat(64),binding.parcelId())));
        assertTrue(rejected.getMostSpecificCause().getMessage().contains("COURIER_COMPLETION_FAILED_HISTORY_CONFLICT"));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_reservation",Integer.class));
        assertTrue(read.run((load,proof)->failures.receipt(proof,load,requestKey)).isEmpty());
        var input=read.run((load,proof)->failures.input(proof,load,requestKey));
        assertEquals(attempt.attempt(),input.attempt());assertEquals(attempt.history(),input.history());
        var saved=read.run((load,proof)->{
            var resource=org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source);
            var station=jdbc.queryForObject("SELECT a.site_id,v.version FROM dispatch.delivery_assignment a JOIN LATERAL (SELECT version FROM dispatch.carrier_site_version v WHERE v.site_id=a.site_id AND v.effective_from<=clock_timestamp() ORDER BY version DESC LIMIT 1) v ON true WHERE a.id=? AND a.version=?",
                    (r,n)->new FailedDeliveryReads.Revision(r.getObject(1,java.util.UUID.class),r.getLong(2)),reference.assignmentId(),reference.assignmentVersion());
            var network=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcHandbackStations(source,"TEST",()->true);
            return network.with(new com.elogistic.backend.dispatch.api.HandbackStations.Assignments() {
                public void requireCurrent(Object actual){assertSame(resource,actual);proof.requireCurrent(actual,load);}
                public FailedDeliveryReads.Revision requireAssignedStation(Object actual,FailedDeliveryReads.Release selected,
                        FailedDeliveryReads.Revision selectedAttempt,FailedDeliveryReads.Revision history) {
                    requireCurrent(actual);assertEquals(load,selected);assertEquals(input.attempt(),selectedAttempt);return station;
                }
            },issued->failures.request(issued,requestKey,List.of(failures.input(proof,load,requestKey))));
        });
        assertEquals(saved,read.run((load,proof)->failures.receipt(proof,load,requestKey).orElseThrow()));
        assertEquals(input,read.run((load,proof)->failures.input(proof,load,requestKey)));
        assertThrows(IllegalStateException.class,()->read.run((load,proof)->failures.input(proof,load,java.util.UUID.randomUUID())));
        assertEquals(attemptsBefore+1,jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt",Integer.class));
        assertEquals(requestsBefore+1,jdbc.queryForObject("SELECT count(*) FROM orders.handback_request",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt",Integer.class));
    }

    /** Real failed attempt, Dispatcher successor and POD metadata; inspection is the existing COMPONENT fixture. */
    void verifyReattemptCompletion(DataSource source,JdbcCourierAdmission courier,JdbcStationDeliveryRelease released,
            com.elogistic.backend.identity.api.staff.OperationalStaffAdmission ops,
            com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments assignments,
            java.util.UUID site,StationDeliveryRelease.Reference original,StationParcelReads.Label label) {
        var jdbc=new JdbcTemplate(source);var binding=new StationParcelReads.Binding(label.parcelId(),label.shipmentId());
        var history=courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                released.withCurrent(DeliveryAssignmentNativePostgresCases.releasedCourier(courier,actor),original,binding,view->{
            var item=view.snapshot().items().stream().filter(i->i.binding().equals(binding)).findFirst().orElseThrow();
            var load=new FailedDeliveryReads.Release(binding,new FailedDeliveryReads.Revision(original.assignmentId(),original.assignmentVersion()),
                    actor.actor().accountId(),view.snapshot().movementId(),item.custodyVersion());
            var key=java.util.UUID.randomUUID();
            var proof=new FailedDeliveryCommands.Authority(){
                public void requireCurrent(Object resource,FailedDeliveryReads.Release exact){
                    courier.requireCurrent(actor,resource);view.requireCurrent(resource);view.requireReleased(binding);assertEquals(load,exact);
                }
                public void requireReceipt(Object resource,FailedDeliveryReads.Release exact,java.util.UUID originalKey){requireCurrent(resource,exact);assertEquals(key,originalKey);}
                public void requireLineage(Object resource,FailedDeliveryReads.Release first,FailedDeliveryReads.Release exact,FailedDeliveryReads.Revision decision){
                    requireCurrent(resource,exact);assertEquals(load,first);assertNull(decision);
                }
            };
            return failures.confirm(proof,new FailedDeliveryCommands.FailureInput(key,load,failures.initial(proof,load),1,
                    FailedDeliveryReads.Reason.RECIPIENT_ABSENT,FailedDeliveryReads.ContactOutcome.RECIPIENT_CONFIRMED_ABSENCE,
                    FailedDeliveryReads.SiteVerification.NOT_VERIFIED,true));
        }));
        assertEquals(2,history.history().version());
        var dispatcher=new com.elogistic.backend.workflow.internal.DispatcherFirstFailure(ops,assignments.reattemptOriginals(()->true),failures,
                new com.elogistic.backend.workflow.internal.DispatcherReattemptCommands("TEST",ops,assignments.reattempts(()->true),failures));
        var assignmentKey=java.util.UUID.randomUUID();
        var next=ops.execute("scoped-issued-ops",java.util.UUID.randomUUID(),actor->dispatcher.submit(actor,site,binding,
                new FailedDeliveryReads.Revision(original.assignmentId(),original.assignmentVersion()),assignmentKey));
        assertNotEquals(original.assignmentId(),next.assignment().id());assertEquals(1,next.assignment().version());
        var replay=ops.execute("scoped-issued-ops",java.util.UUID.randomUUID(),actor->dispatcher.recover(actor,site,binding,
                new FailedDeliveryReads.Revision(original.assignmentId(),original.assignmentVersion()),assignmentKey));
        assertTrue(replay.receipt().replayed());assertEquals(next.receipt().id(),replay.receipt().id());
        var lineage=assignments.reattempts(()->true);
        var reporting=new com.elogistic.backend.dispatch.api.DeliveryFailureAccess.Reporting(assignments.failureSelections(()->true),
                assignments.failureAccess(()->true),lineage::requireRecordedSuccessor);
        var writer=new com.elogistic.backend.orders.internal.infrastructure.JdbcCourierDeliveryCompletions(
                source,"TEST",()->true,java.time.Clock.systemUTC(),java.time.Duration.ofMinutes(5),failures);
        var commands=new com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands(writer,released,java.util.Optional.of(reporting));
        var reference=new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference(next.assignment().id(),1);
        var content=new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Content("image/png",68,"a".repeat(64));
        assertThrows(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Failure.class,()->
                courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->commands.reserve(completionAccess(courier,actor),
                        new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference(original.assignmentId(),original.assignmentVersion()),
                        binding,1,java.util.UUID.randomUUID(),content)));
        assertThrows(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Failure.class,()->
                courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->commands.detail(completionAccess(courier,actor),
                        new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference(reference.assignmentId(),2),binding)));
        assertThrows(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Failure.class,()->
                courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                    new com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands(writer,released)
                        .reserve(completionAccess(courier,actor),reference,binding,1,java.util.UUID.randomUUID(),content)));
        assertThrows(IllegalStateException.class,()->courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->{
            commands.reserve(completionAccess(courier,actor),reference,binding,1,java.util.UUID.randomUUID(),content);
            throw new IllegalStateException("OWNED_SUCCESSOR_RESERVATION_ROLLBACK");
        }));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_reservation",Integer.class));
        var reserved=courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                commands.reserve(completionAccess(courier,actor),reference,binding,1,java.util.UUID.randomUUID(),content));
        var lookup=courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->
                commands.reservationBinding(completionAccess(courier,actor),reference.assignmentId(),binding.parcelId(),reserved.podId()));
        var permit=courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->commands.uploadPermit(completionAccess(courier,actor),lookup,1));
        var inspected=CourierCompletionWriterPostgresCases.componentInspection(permit);
        courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->commands.accept(completionAccess(courier,actor),lookup,1,
                java.util.UUID.randomUUID(),permit,inspected));
        var key=java.util.UUID.randomUUID();
        var completed=courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->commands.complete(
                completionAccess(courier,actor),reference,binding,1,key,reserved.podId(),true));
        assertEquals(com.elogistic.backend.orders.api.TerminalDeliveryFacts.State.DELIVERED,completed.detail().state());
        var recovered=courier.execute("assignment-courier",java.util.UUID.randomUUID(),actor->commands.complete(
                completionAccess(courier,actor),reference,binding,1,key,reserved.podId(),true));
        assertTrue(recovered.receipt().replayed());assertEquals(completed.receipt().operationId(),recovered.receipt().operationId());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt WHERE parcel_id=? AND assignment_id=?",Integer.class,binding.parcelId(),reference.assignmentId()));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt WHERE parcel_id=?",Integer.class,binding.parcelId()));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link WHERE parcel_id=?",Integer.class,binding.parcelId()));
        assertEquals(next.assignment().items().getFirst().custodyVersion(),jdbc.queryForObject("SELECT custody_version FROM dispatch.pilot_custody WHERE parcel_id=?",Long.class,binding.parcelId()));
    }
}

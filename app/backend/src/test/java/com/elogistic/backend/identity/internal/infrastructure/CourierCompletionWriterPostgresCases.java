package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.elogistic.backend.orders.api.CourierDeliveryCompletions.*;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine Booking/two-leg Receiving/Assignment/Release and actual Orders JDBC.
 * The opaque inspection issuer here is an explicit COMPONENT fixture only.
 * It proves the writer protocol, not actual camera/ClamAV/HTTP/POD acceptance. */
final class CourierCompletionWriterPostgresCases {
    private static Access ordersAccess(JdbcCourierAdmission issuer,CourierAdmission.Context c){return new Access(){
        public void requireCurrent(Object resource){issuer.requireCurrent(c,resource);}
        public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
        public String environment(){issuer.requireCurrent(c);return "TEST";}
    };}
    private static ReleasedDeliveryAssignments.CourierAccess releaseAccess(JdbcCourierAdmission issuer,CourierAdmission.Context c){return new ReleasedDeliveryAssignments.CourierAccess(){
        public void requireCurrent(Object resource){issuer.requireCurrent(c,resource);}
        public UUID accountId(){issuer.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){issuer.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){issuer.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){issuer.requireCurrent(c);return c.requestId();}
    };}
    private static ReleasedProof proof(ReleasedDeliveryAssignments.View original,Reference ref,StationParcelReads.Binding binding){return new ReleasedProof(){
        public void requireCurrent(Object resource){original.requireCurrent(resource);}
        public void requireExact(Reference actual,StationParcelReads.Binding exact){assertEquals(ref,actual);assertEquals(binding,exact);original.requireReleased(exact);}
        public UUID courierId(){return original.snapshot().courierId();}
        public UUID siteId(){return original.snapshot().siteId();}
        public UUID releaseMovementId(){return original.snapshot().movementId();}
        public long currentCustodyVersion(){return original.snapshot().items().stream().filter(i->i.binding().equals(binding)).findFirst().orElseThrow().custodyVersion();}
    };}
    private record Runner(JdbcCourierAdmission issuer,JdbcCourierDeliveryCompletions writer,JdbcStationDeliveryRelease release,StationDeliveryRelease.Reference reference){
        <T>T run(StationParcelReads.Binding binding,BiFunction<Pending,ReleasedProof,T> operation){
            var ref=new Reference(reference.assignmentId(),reference.assignmentVersion());
            return issuer.execute("assignment-courier",UUID.randomUUID(),c->writer.withPending(ordersAccess(issuer,c),ref,binding,1,
                pending->release.withCurrent(releaseAccess(issuer,c),reference,binding,view->operation.apply(pending,proof(view,ref,binding)))));
        }
    }
    private static <T>T retained(JdbcCourierAdmission issuer,java.util.function.Supplier<T> read){
        return issuer.execute("assignment-courier",UUID.randomUUID(),c->{issuer.requireCurrent(c);return read.get();});
    }
    private static InspectedPod componentInspection(UploadPermit original){
        original.requireCurrent();var observed=new InspectionMetadata(original.serverObjectId(),original.expectedContent(),Instant.now());
        return new InspectedPod(){
            public void requireOriginal(UploadPermit candidate){assertSame(original,candidate);original.requireCurrent();}
            public InspectionMetadata metadata(){requireOriginal(original);return observed;}
        };
    }
    private static Map<String,String> unrelated(AdminOnboardingPostgresFixture fixture)throws Exception{
        var values=new TreeMap<>(StationReleaseNativePostgresCases.immutable(fixture));
        values.keySet().removeIf(k->k.contains("delivery_pod_reservation")||k.contains("delivery_pod_evidence")||k.contains("delivery_attempt")||k.contains("orders.terminal_delivery_revision"));
        values.put("original-terminal-NONE",StationReleaseNativePostgresCases.scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY parcel_id)::text) FROM orders.terminal_delivery_revision r WHERE revision=1"));
        values.put("actual-custody",StationReleaseNativePostgresCases.scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(c) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody c"));
        return values;
    }
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,JdbcCourierAdmission issuer,
                       JdbcStationDeliveryRelease release,StationDeliveryRelease.Reference reference,List<StationParcelReads.Label> labels)throws Exception{
        assertEquals(2,labels.size());CourierCompletionStoragePostgresCases.apply(fixture.database());
        var baseline=unrelated(fixture);var jdbc=new JdbcTemplate(source);
        var writer=new JdbcCourierDeliveryCompletions(source,"TEST",()->true,Clock.systemUTC(),Duration.ofMinutes(5));
        var run=new Runner(issuer,writer,release,reference);var occurrences=new JdbcCompletedDeliveryOccurrences(source,"TEST",()->true);
        assertTrue(retained(issuer,()->occurrences.read(0,50)).items().isEmpty());
        long last=0;
        for(var label:labels){
            var binding=new StationParcelReads.Binding(label.parcelId(),label.shipmentId());
            var ref=new Reference(reference.assignmentId(),reference.assignmentVersion());
            assertEquals(1,run.run(binding,(pending,released)->pending.detail()).completionVersion());
            var content=new Content("image/png",32,"42".repeat(32));UUID reserveKey=UUID.randomUUID();
            var abandoned=run.run(binding,(pending,released)->pending.reservePod(reserveKey,content,released));
            abandoned.receipt().requireBinding(Operation.RESERVE,reserveKey,abandoned.id(),binding.parcelId());
            var changed=new Content("image/png",33,"43".repeat(32));
            assertEquals(Code.IDEMPOTENCY_CONFLICT,assertThrows(Failure.class,()->run.run(binding,(p,r)->p.reservePod(reserveKey,changed,r))).code());
            UUID replacementKey=UUID.randomUUID();var reserved=run.run(binding,(p,r)->p.reservePod(replacementKey,content,r));
            assertNotEquals(abandoned.id(),reserved.id());
            var replay=run.run(binding,(p,r)->p.reservePod(reserveKey,content,r));
            assertTrue(replay.receipt().replayed());assertEquals(abandoned.receipt().operationId(),replay.receipt().operationId());assertEquals(abandoned.expiresAt(),replay.expiresAt());
            assertEquals(Code.PRECONDITION_STALE,assertThrows(Failure.class,()->run.run(binding,(p,r)->p.uploadPermit(abandoned.id(),r))).code());
            var discovered=issuer.execute("assignment-courier",UUID.randomUUID(),c->writer.reservationBinding(ordersAccess(issuer,c),reference.assignmentId(),binding.parcelId(),reserved.id()));
            assertEquals(new ReservationBinding(ref,binding,reserved.id(),1),discovered);
            assertEquals(Code.STATE_CONFLICT,assertThrows(Failure.class,()->issuer.execute("assignment-courier",UUID.randomUUID(),c->{
                writer.reservationBinding(ordersAccess(issuer,c),reference.assignmentId(),binding.parcelId(),reserved.id());
                return writer.withPending(ordersAccess(issuer,c),ref,binding,1,p->p.detail());
            })).code());
            long reservations=jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_reservation",Long.class);
            assertThrows(IllegalStateException.class,()->run.run(binding,(p,r)->{p.reservePod(UUID.randomUUID(),content,r);throw new IllegalStateException("OWNED_AFTER_RESERVATION_ROLLBACK");}));
            assertEquals(reservations,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_reservation",Long.class));
            var escaped=new AtomicReference<Pending>();run.run(binding,(p,r)->{escaped.set(p);return p.detail();});assertThrows(Failure.class,()->escaped.get().detail());
            var permit=run.run(binding,(p,r)->p.uploadPermit(reserved.id(),r));
            permit.requireCurrent();assertEquals(reserved.id(),permit.reservationId());assertEquals(reserved.serverObjectId(),permit.serverObjectId());
            var inspected=componentInspection(permit);UUID acceptKey=UUID.randomUUID();
            var accepted=run.run(binding,(p,r)->p.acceptCleanPod(acceptKey,permit,inspected,r));
            accepted.requireBinding(Operation.ACCEPT,acceptKey,reserved.id(),binding.parcelId());
            var acceptedReplay=run.run(binding,(p,r)->p.acceptCleanPod(acceptKey,permit,inspected,r));
            assertTrue(acceptedReplay.replayed());assertEquals(accepted.operationId(),acceptedReplay.operationId());assertEquals(accepted.recordedAt(),acceptedReplay.recordedAt());
            assertEquals(reserved.id(),run.run(binding,(p,r)->p.detail()).acceptedPodId());
            UUID completionKey=UUID.randomUUID();assertEquals(Code.VALIDATION_FAILED,assertThrows(Failure.class,()->run.run(binding,(p,r)->p.complete(completionKey,reserved.id(),false,r))).code());
            assertThrows(IllegalStateException.class,()->run.run(binding,(p,r)->{p.complete(completionKey,reserved.id(),true,r);throw new IllegalStateException("OWNED_AFTER_COMPLETION_ROLLBACK");}));
            assertEquals(last,retained(issuer,()->occurrences.read(0,50)).items().size());assertEquals(TerminalDeliveryFacts.State.NONE,run.run(binding,(p,r)->p.detail()).state());
            Receipt completed;
            try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
                java.util.concurrent.Callable<Receipt> action=()->run.run(binding,(p,r)->p.complete(completionKey,reserved.id(),true,r));
                var first=pool.submit(action);var second=pool.submit(action);
                var replies=List.of(first.get(30,java.util.concurrent.TimeUnit.SECONDS),second.get(30,java.util.concurrent.TimeUnit.SECONDS));
                assertEquals(1,replies.stream().filter(Receipt::replayed).count());
                assertEquals(1,replies.stream().map(Receipt::operationId).distinct().count());
                completed=replies.stream().filter(r->!r.replayed()).findFirst().orElseThrow();
            }
            completed.requireBinding(Operation.COMPLETE,completionKey,reserved.id(),binding.parcelId());
            var completeReplay=run.run(binding,(p,r)->p.complete(completionKey,reserved.id(),true,r));
            assertTrue(completeReplay.replayed());assertEquals(completed.operationId(),completeReplay.operationId());assertEquals(completed.recordedAt(),completeReplay.recordedAt());
            var detail=run.run(binding,(p,r)->p.detail());assertEquals(2,detail.completionVersion());assertEquals(TerminalDeliveryFacts.State.DELIVERED,detail.state());assertEquals(reserved.id(),detail.acceptedPodId());
            long afterPosition=last;var page=retained(issuer,()->occurrences.forShipment(binding.shipmentId(),afterPosition,50));assertEquals(1,page.items().size());var event=page.items().getFirst();
            assertEquals(++last,event.position());assertEquals(binding,event.binding());assertEquals(ref,event.assignment());assertEquals(detail.deliveredAt(),event.occurredAt());
            assertEquals(event,retained(issuer,()->occurrences.find(event.id())).orElseThrow());
            assertEquals(last,jdbc.queryForObject("SELECT count(*) FROM orders.terminal_delivery_revision WHERE revision=2",Long.class));
            assertEquals(baseline,unrelated(fixture));
        }
        assertEquals(2,retained(issuer,()->occurrences.read(0,50)).items().size());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt",Long.class));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_evidence WHERE retain_until=accepted_at+INTERVAL '7 days'",Long.class));
        assertEquals(baseline,unrelated(fixture));
    }
}

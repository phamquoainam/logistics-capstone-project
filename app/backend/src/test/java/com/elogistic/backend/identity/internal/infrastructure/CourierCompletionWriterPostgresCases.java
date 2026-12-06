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
        var expiryReady=new java.util.concurrent.atomic.AtomicBoolean(true);
        var expiries=new JdbcCourierPodExpiryReads(source,"TEST",expiryReady::get,Clock.systemUTC());
        assertTrue(expiries.due(null,50).items().isEmpty());
        var orphanRun=new Runner(issuer,new JdbcCourierDeliveryCompletions(source,"TEST",()->true,Clock.systemUTC(),Duration.ofSeconds(2)),release,reference);
        var abandonedObjects=new ArrayList<Reservation>();var acceptedObjects=new ArrayList<Reservation>();
        // Synthetic PNG/private I/O fixture, not Camera or actual AV certification.
        byte[] png=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLbtAAAAABJRU5ErkJggg==");
        String imageHash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(png));
        var privateBase=java.nio.file.Files.createTempDirectory(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")),"expiry-bytes-");
        try(var files=new org.springframework.context.annotation.AnnotationConfigApplicationContext()){
        files.getEnvironment().setActiveProfiles("customer","identity","postgres");
        files.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("ownedExpiryFixture",Map.of(
            "customer.rollout","SANDBOX","shipping.pilot.environment","TEST",
            "shipping.pilot.courier-pod-evidence-enabled","true",
            "shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206",
            "shipping.pilot.courier-pod-evidence-policy-version","1",
            "shipping.pilot.courier-pod-private-root",privateBase.resolve("pod").toString(),
            "shipping.pilot.courier-pod-excluded-roots",privateBase.resolve("other").toString(),
            "public.media.local-root",privateBase.resolve("public").toString(),
            "support.claim-evidence.private-root",privateBase.resolve("claims").toString())));
        files.register(com.elogistic.backend.platform.internal.infrastructure.PodPrivateEvidenceConfiguration.class);files.refresh();
        var store=files.getBean("courierPodEvidenceStore",com.elogistic.backend.platform.api.PrivateEvidenceStore.class);
        var sink=files.getBean("courierPodEvidenceRetention",com.elogistic.backend.platform.api.PrivateEvidenceRetention.class);
        var sibling=store.put(new java.io.ByteArrayInputStream(png));
        long last=0;
        for(var label:labels){
            var binding=new StationParcelReads.Binding(label.parcelId(),label.shipmentId());
            var ref=new Reference(reference.assignmentId(),reference.assignmentVersion());
            assertEquals(1,run.run(binding,(pending,released)->pending.detail()).completionVersion());
            var content=new Content("image/png",png.length,imageHash);UUID reserveKey=UUID.randomUUID();
            var abandoned=orphanRun.run(binding,(pending,released)->pending.reservePod(reserveKey,content,released));
            abandonedObjects.add(abandoned);store.put(abandoned.serverObjectId(),new java.io.ByteArrayInputStream(png));
            abandoned.receipt().requireBinding(Operation.RESERVE,reserveKey,abandoned.id(),binding.parcelId());
            var changed=new Content("image/png",33,"43".repeat(32));
            assertEquals(Code.IDEMPOTENCY_CONFLICT,assertThrows(Failure.class,()->run.run(binding,(p,r)->p.reservePod(reserveKey,changed,r))).code());
            UUID replacementKey=UUID.randomUUID();var reserved=run.run(binding,(p,r)->p.reservePod(replacementKey,content,r));
            acceptedObjects.add(reserved);store.put(reserved.serverObjectId(),new java.io.ByteArrayInputStream(png));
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
        String metadataBefore=StationReleaseNativePostgresCases.scalar(fixture,"SELECT md5(jsonb_build_array((SELECT jsonb_agg(to_jsonb(r) ORDER BY id) FROM orders.delivery_pod_reservation r),(SELECT jsonb_agg(to_jsonb(e) ORDER BY id) FROM orders.delivery_pod_evidence e),(SELECT jsonb_agg(to_jsonb(a) ORDER BY id) FROM orders.delivery_attempt a),(SELECT jsonb_agg(to_jsonb(t) ORDER BY parcel_id,revision) FROM orders.terminal_delivery_revision t))::text)");
        var latestExpiry=abandonedObjects.stream().map(Reservation::expiresAt).max(Instant::compareTo).orElseThrow();
        long expiryWait=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while(!Instant.now().isAfter(latestExpiry.plusMillis(50))){assertTrue(System.nanoTime()<expiryWait);Thread.sleep(20);}
        var dueFirst=expiries.due(null,1);assertEquals(1,dueFirst.items().size());assertNotNull(dueFirst.next());
        var dueSecond=expiries.due(dueFirst.next(),1);assertEquals(1,dueSecond.items().size());assertNull(dueSecond.next());
        Set<UUID> expectedDue=new HashSet<>(abandonedObjects.stream().map(Reservation::serverObjectId).toList());
        assertEquals(expectedDue,Set.of(dueFirst.items().getFirst().serverObjectId(),dueSecond.items().getFirst().serverObjectId()));
        for(var due:List.of(dueFirst.items().getFirst(),dueSecond.items().getFirst())){
            due.requireCurrent();assertEquals(new Content("image/png",png.length,imageHash),due.content());
            assertTrue(abandonedObjects.stream().anyMatch(r->r.serverObjectId().equals(due.serverObjectId())&&r.expiresAt().equals(due.notBefore())));
        }
        var futureHost=new JdbcCourierPodExpiryReads(source,"TEST",()->true,Clock.offset(Clock.systemUTC(),Duration.ofDays(8)));
        assertEquals(expectedDue,new HashSet<>(futureHost.due(null,50).items().stream().map(CourierPodExpiryReads.DueObject::serverObjectId).toList()),"Caller/app clock cannot make accepted seven-day files due before DB time");
        expiryReady.set(false);assertThrows(CourierPodExpiryReads.Unavailable.class,dueFirst.items().getFirst()::requireCurrent);expiryReady.set(true);
        assertThrows(CourierPodExpiryReads.Unavailable.class,()->issuer.execute("assignment-courier",UUID.randomUUID(),c->expiries.due(null,1)));
        try(var pool=java.util.concurrent.Executors.newSingleThreadExecutor()){
            var wrongThread=pool.submit(()->assertThrows(CourierPodExpiryReads.Unavailable.class,dueFirst.items().getFirst()::requireCurrent));wrongThread.get(5,java.util.concurrent.TimeUnit.SECONDS);
        }
        var processor=new com.elogistic.backend.workflow.internal.CourierPodRetention(expiries,sink);
        var firstPurge=processor.purgeBatch(null,1);assertEquals(1,firstPurge.purged());assertNotNull(firstPurge.next());
        var secondPurge=processor.purgeBatch(firstPurge.next(),1);assertEquals(1,secondPurge.purged());assertNull(secondPurge.next());
        var repeatPurge=processor.purgeBatch(null,50);assertEquals(0,repeatPurge.purged());assertEquals(2,repeatPurge.alreadyAbsent());
        for(var row:abandonedObjects)assertThrows(com.elogistic.backend.platform.api.PrivateEvidenceStore.Unavailable.class,()->store.read(new com.elogistic.backend.platform.api.PrivateEvidenceStore.Blob(row.serverObjectId(),png.length,imageHash)));
        for(var row:acceptedObjects)try(var bytes=store.read(new com.elogistic.backend.platform.api.PrivateEvidenceStore.Blob(row.serverObjectId(),png.length,imageHash))){assertArrayEquals(png,bytes.bytes());}
        try(var bytes=store.read(sibling)){assertArrayEquals(png,bytes.bytes());}
        assertEquals(metadataBefore,StationReleaseNativePostgresCases.scalar(fixture,"SELECT md5(jsonb_build_array((SELECT jsonb_agg(to_jsonb(r) ORDER BY id) FROM orders.delivery_pod_reservation r),(SELECT jsonb_agg(to_jsonb(e) ORDER BY id) FROM orders.delivery_pod_evidence e),(SELECT jsonb_agg(to_jsonb(a) ORDER BY id) FROM orders.delivery_attempt a),(SELECT jsonb_agg(to_jsonb(t) ORDER BY parcel_id,revision) FROM orders.terminal_delivery_revision t))::text)"));
        assertEquals(baseline,unrelated(fixture));
        }finally{Arrays.fill(png,(byte)0);}
    }
}

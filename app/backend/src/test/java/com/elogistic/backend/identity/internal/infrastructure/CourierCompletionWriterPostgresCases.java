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
import com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.elogistic.backend.orders.api.CourierDeliveryCompletions.*;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine Booking/two-leg Receiving/Assignment/Release and actual Orders JDBC.
 * Default opaque inspection is an explicit COMPONENT fixture. Optional owned
 * test.pod.real-av-port composes actual Platform private bytes/ClamAV instead.
 * Both modes use synthetic photo/attestation inputs, not Native camera/HTTP UAT. */
final class CourierCompletionWriterPostgresCases {
    private static CourierDeliveryCompletionCommands.Access ordersAccess(JdbcCourierAdmission issuer,CourierAdmission.Context c){return new CourierDeliveryCompletionCommands.Access(){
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
        <T>T command(BiFunction<CourierDeliveryCompletionCommands,CourierDeliveryCompletionCommands.Access,T> operation){
            return issuer.execute("assignment-courier",UUID.randomUUID(),c->operation.apply(new CourierDeliveryCompletionCommands(writer,release),ordersAccess(issuer,c)));
        }
        <T>T run(StationParcelReads.Binding binding,BiFunction<Pending,ReleasedProof,T> operation){
            var ref=new Reference(reference.assignmentId(),reference.assignmentVersion());
            return issuer.execute("assignment-courier",UUID.randomUUID(),c->writer.withPending(ordersAccess(issuer,c),ref,binding,1,
                pending->release.withCurrent(releaseAccess(issuer,c),reference,binding,view->operation.apply(pending,proof(view,ref,binding)))));
        }
    }
    private static <T>T retained(JdbcCourierAdmission issuer,java.util.function.Supplier<T> read){
        return issuer.execute("assignment-courier",UUID.randomUUID(),c->{issuer.requireCurrent(c);return read.get();});
    }
    private static <T>T nativeCall(JdbcCourierAdmission issuer,java.util.function.Function<com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands.Access,T> work){
        return issuer.execute("assignment-courier",UUID.randomUUID(),context->{
            var original=ordersAccess(issuer,context);
            return work.apply(new com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands.Access(){
                public void requireCurrent(Object resource){original.requireCurrent(resource);}
                public UUID accountId(){return original.accountId();}public UUID sessionId(){return original.sessionId();}
                public long securityVersion(){return original.securityVersion();}public UUID requestId(){return original.requestId();}
                public String environment(){return original.environment();}
            });
        });
    }
    static InspectedPod componentInspection(UploadPermit original){
        original.requireCurrent();var observed=new InspectionMetadata(original.serverObjectId(),original.expectedContent(),Instant.now());
        return new InspectedPod(){
            public void requireOriginal(UploadPermit candidate){assertSame(original,candidate);original.requireCurrent();}
            public InspectionMetadata metadata(){requireOriginal(original);return observed;}
        };
    }
    private record InspectionInputs(Content content,byte[] fixtureBytes,java.util.function.Function<UploadPermit,InspectedPod> inspect,Runnable cleanup) implements AutoCloseable{
        @Override public void close(){cleanup.run();}
    }
    private static InspectionInputs inspectionInputs(java.nio.file.Path sharedPrivateBase)throws Exception{
        String configured=System.getProperty("test.pod.real-av-port","");
        if(configured.isEmpty()){
            byte[] fixture=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLbtAAAAABJRU5ErkJggg==");
            var declared=new Content("image/png",fixture.length,HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(fixture)));
            return new InspectionInputs(declared,fixture,CourierCompletionWriterPostgresCases::componentInspection,()->Arrays.fill(fixture,(byte)0));
        }
        int port=Integer.parseInt(configured);if(port<1||port>65535)throw new IllegalArgumentException("OWNED_REAL_AV_PORT_INVALID");
        String owned=System.getenv("TASK_C_PRIVATE_DIRECTORY");if(owned==null||owned.isBlank())throw new IllegalStateException("OWNED_PRIVATE_TEST_ROOT_REQUIRED");
        var root=sharedPrivateBase;assertTrue(root.toAbsolutePath().normalize().startsWith(java.nio.file.Path.of(owned).toAbsolutePath().normalize()));
        var output=new java.io.ByteArrayOutputStream();assertTrue(javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",output));byte[] bytes=output.toByteArray();
        var content=new Content("image/png",bytes.length,HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
        var env=new HashMap<String,Object>();env.put("customer.rollout","SANDBOX");env.put("shipping.pilot.environment","TEST");env.put("shipping.pilot.courier-pod-evidence-enabled","true");env.put("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206");env.put("shipping.pilot.courier-pod-evidence-policy-version","1");env.put("shipping.pilot.courier-pod-private-root",root.resolve("pod").toString());env.put("shipping.pilot.courier-pod-excluded-roots",root.resolve("other").toString());env.put("public.media.local-root",root.resolve("public").toString());env.put("support.claim-evidence.private-root",root.resolve("claims").toString());env.put("shipping.pilot.courier-pod-clamav-host","127.0.0.1");env.put("shipping.pilot.courier-pod-clamav-port",Integer.toString(port));
        var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext();
        try{
            context.getEnvironment().setActiveProfiles("customer","identity","postgres");context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("owned-real-av-test-only",env));
            context.register(Class.forName("com.elogistic.backend.platform.internal.infrastructure.PodPrivateEvidenceConfiguration"),Class.forName("com.elogistic.backend.platform.internal.infrastructure.ScreenedPodPrivateEvidenceInspection"),com.elogistic.backend.workflow.internal.CourierPodInspection.class);context.refresh();
            var bridge=context.getBean(com.elogistic.backend.workflow.internal.CourierPodInspection.class);
            System.out.println("POD_JDBC_INSPECTION_MODE_REAL_AV_PRIVATE_BYTES_SYNTHETIC_PHOTO_ATTESTATION");
            return new InspectionInputs(content,bytes,permit->{assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());return bridge.inspect(permit,new java.io.ByteArrayInputStream(bytes));},()->{context.close();Arrays.fill(bytes,(byte)0);});
        }catch(Exception|Error failure){context.close();Arrays.fill(bytes,(byte)0);throw failure;}
    }
    private static com.elogistic.backend.workflow.internal.RetainedShipmentNotices notices(DataSource source,
            JdbcCompletedDeliveryOccurrences occurrences, com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences transportSource) {
        var noticeStorage=new com.elogistic.backend.notifications.internal.infrastructure.JdbcShipmentNotices(source,Clock.systemUTC());
        return new com.elogistic.backend.workflow.internal.RetainedShipmentNotices(source,transportSource,
            new JdbcShipmentNoticeBindings(source,true),new com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients(source,
                new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(source,true,"TEST"),true,"TEST"),
            new JdbcCustomerRecipientEligibility(source),noticeStorage,true,()->occurrences);
    }

    // Reuse the STANDARD component evidence adapter. This is not a device camera test.
    static void roadPod(DataSource source, JdbcCourierAdmission issuer, JdbcStationDeliveryRelease release,
                        StationDeliveryRelease.Reference reference, List<StationParcelReads.Label> labels) throws Exception {
        var writer=new JdbcCourierDeliveryCompletions(source,"TEST",()->true,Clock.systemUTC(),Duration.ofMinutes(5));
        var commands=new com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands(writer,release);
        var ref=new Reference(reference.assignmentId(),reference.assignmentVersion());
        var occurrences=new JdbcCompletedDeliveryOccurrences(source,"TEST",()->true);
        var root=java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY"));
        try(var input=inspectionInputs(java.nio.file.Files.createTempDirectory(root,"road-pod-"))){
            for(var label:labels){
                var binding=new StationParcelReads.Binding(label.parcelId(),label.shipmentId());
                var reserved=nativeCall(issuer,a->commands.reserve(a,ref,binding,1,UUID.randomUUID(),input.content()));
                var pod=reserved.podId();
                var target=nativeCall(issuer,a->commands.reservationBinding(a,ref.assignmentId(),binding.parcelId(),pod));
                var permit=nativeCall(issuer,a->commands.uploadPermit(a,target,1));
                var inspected=input.inspect().apply(permit);
                var accepted=nativeCall(issuer,a->commands.accept(a,target,1,UUID.randomUUID(),permit,inspected));
                assertEquals(pod,accepted.podId());
                assertEquals(TerminalDeliveryFacts.State.NONE,nativeCall(issuer,a->commands.detail(a,ref,binding)).state());
                var key=UUID.randomUUID();
                var done=nativeCall(issuer,a->commands.complete(a,ref,binding,1,key,pod,true));
                assertFalse(done.receipt().replayed());
                var replay=nativeCall(issuer,a->commands.complete(a,ref,binding,1,key,pod,true));
                assertTrue(replay.receipt().replayed());
                assertEquals(done.receipt().operationId(),replay.receipt().operationId());
                var detail=nativeCall(issuer,a->commands.detail(a,ref,binding));
                assertEquals(TerminalDeliveryFacts.State.DELIVERED,detail.state());
                assertEquals(pod,detail.acceptedPodId());
                assertEquals(2,detail.completionVersion());
            }
            var events=retained(issuer,()->occurrences.forShipment(labels.getFirst().shipmentId(),0,50)).items();
            assertEquals(2,events.size());
            var notices=notices(source,occurrences,new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences(source,true,"TEST",true));
            var tx=new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
            tx.setIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);
            for(int pass=0;pass<2;pass++) for(var event:events)
                tx.executeWithoutResult(s->notices.processDelivery(event.id()));
            assertEquals(List.of(events.getLast().id()),new JdbcTemplate(source).queryForList("""
                SELECT source_event_id FROM notification.shipment_notice
                 WHERE shipment_id=? AND source_kind='DELIVERY' AND notice_type='DELIVERY_COMPLETED' AND state='PUBLISHED'
                """,UUID.class,labels.getFirst().shipmentId()));
            assertTrue(events.stream().allMatch(e->ref.equals(e.assignment())));
            assertEquals(labels.stream().map(StationParcelReads.Label::parcelId).collect(java.util.stream.Collectors.toSet()),
                events.stream().map(e->e.binding().parcelId()).collect(java.util.stream.Collectors.toSet()));
        }
    }

    static boolean completionWrite(String key) {
        return switch (key) {
            case "commercial:orders.delivery_pod_reservation", "commercial:orders.delivery_pod_evidence",
                    "commercial:orders.delivery_attempt", "commercial:orders.terminal_delivery_revision",
                    "orders.terminal_delivery_revision" -> true;
            default -> false;
        };
    }
    static Map<String,String> unrelated(AdminOnboardingPostgresFixture fixture)throws Exception{
        var values=new TreeMap<>(StationReleaseNativePostgresCases.immutable(fixture));
        values.keySet().removeIf(CourierCompletionWriterPostgresCases::completionWrite);
        values.put("original-terminal-NONE",StationReleaseNativePostgresCases.scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY parcel_id)::text) FROM orders.terminal_delivery_revision r WHERE revision=1"));
        values.put("actual-custody",StationReleaseNativePostgresCases.scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(c) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody c"));
        return values;
    }
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,JdbcCourierAdmission issuer,
                       JdbcStationDeliveryRelease release,StationDeliveryRelease.Reference reference,List<StationParcelReads.Label> labels)throws Exception{
        assertEquals(2,labels.size());CourierCompletionStoragePostgresCases.requireInstalled(fixture.database());
        var baseline=unrelated(fixture);var jdbc=new JdbcTemplate(source);
        var writer=new JdbcCourierDeliveryCompletions(source,"TEST",()->true,Clock.systemUTC(),Duration.ofMinutes(5));
        var run=new Runner(issuer,writer,release,reference);var occurrences=new JdbcCompletedDeliveryOccurrences(source,"TEST",()->true);
        var transportSource=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences(source,true,"TEST",true);
        var noticeComposition=notices(source,occurrences,transportSource);
        var noticeManager=new org.springframework.jdbc.datasource.DataSourceTransactionManager(source);
        var noticeTx=new org.springframework.transaction.support.TransactionTemplate(noticeManager);noticeTx.setIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);noticeTx.setTimeout(10);
        long deliveryNotices=jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_kind='DELIVERY'",Long.class);

        var nativeCommands=new com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands(writer,release);
        System.out.println("POD_GENUINE_NATIVE_COMMAND_ADAPTER_WITH_ORIGINAL_ISSUER_AND_RELEASED_PROOF");
        var privateBase=java.nio.file.Files.createTempDirectory(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")),"expiry-bytes-");
        try(var inspection=inspectionInputs(privateBase)){
        assertTrue(retained(issuer,()->occurrences.read(0,50)).items().isEmpty());
        var expiryReady=new java.util.concurrent.atomic.AtomicBoolean(true);
        var expiries=new JdbcCourierPodExpiryReads(source,"TEST",expiryReady::get,Clock.systemUTC());
        assertTrue(expiries.due(null,50).items().isEmpty());
        var orphanRun=new Runner(issuer,new JdbcCourierDeliveryCompletions(source,"TEST",()->true,Clock.systemUTC(),Duration.ofSeconds(2)),release,reference);
        var abandonedObjects=new ArrayList<Reservation>();var acceptedObjects=new ArrayList<Reservation>();
        // Synthetic PNG/private I/O fixture, not Camera or actual AV certification.
        byte[] png=inspection.fixtureBytes();
        String imageHash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(png));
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
            var expectedDestination = jdbc.queryForObject("""
                SELECT draft_snapshot->'recipient'->'address'->>'addressLine',
                       draft_snapshot->'recipient'->'address'->>'locality',
                       draft_snapshot->'recipient'->'address'->>'administrativeArea'
                  FROM orders.pilot_shipment WHERE id=?
                """, (rs, n) -> new DeliveryAddress(rs.getString(1), rs.getString(2), rs.getString(3)),
                binding.shipmentId());
            var expiredPending = new AtomicReference<Pending>();
            var expiredProof = new AtomicReference<ReleasedProof>();
            var destination = run.run(binding, (pending, released) -> {
                expiredPending.set(pending);
                expiredProof.set(released);
                return pending.deliveryAddress(released);
            });
            assertEquals(expectedDestination, destination.orElseThrow());
            assertEquals(Code.AUTHORITY_REQUIRED, assertThrows(Failure.class,
                () -> expiredPending.get().deliveryAddress(expiredProof.get())).code());
            assertEquals(Code.AUTHORITY_REQUIRED, assertThrows(Failure.class,
                () -> run.run(binding, (pending, released) -> pending.deliveryAddress(null))).code());
            var initialNative=nativeCall(issuer,a->nativeCommands.detail(a,ref,binding));
            assertEquals(NativeDetail.from(run.run(binding,(pending,released)->pending.detail())),initialNative);
            var beforeMissingPod=unrelated(fixture);
            assertEquals(Code.RESOURCE_NOT_FOUND,assertThrows(Failure.class,()->nativeCall(issuer,
                a->nativeCommands.complete(a,ref,binding,1,UUID.randomUUID(),UUID.randomUUID(),true))).code());
            assertEquals(beforeMissingPod,unrelated(fixture));
            var content=inspection.content();assertEquals(new Content("image/png",png.length,imageHash),content);UUID reserveKey=UUID.randomUUID();
            var abandoned=orphanRun.run(binding,(pending,released)->pending.reservePod(reserveKey,content,released));
            abandonedObjects.add(abandoned);store.put(abandoned.serverObjectId(),new java.io.ByteArrayInputStream(png));
            abandoned.receipt().requireBinding(Operation.RESERVE,reserveKey,abandoned.id(),binding.parcelId());
            var changed=new Content("image/png",33,"43".repeat(32));
            assertEquals(Code.IDEMPOTENCY_CONFLICT,assertThrows(Failure.class,()->run.run(binding,(p,r)->p.reservePod(reserveKey,changed,r))).code());
            UUID replacementKey=UUID.randomUUID();
            var nativeReserved=nativeCall(issuer,a->nativeCommands.reserve(a,ref,binding,1,replacementKey,content));assertFalse(nativeReserved.receipt().replayed());
            var reserved=run.run(binding,(p,r)->p.reservePod(replacementKey,content,r));
            assertTrue(reserved.receipt().replayed());assertEquals(reserved.id(),nativeReserved.podId());assertEquals(reserved.expiresAt(),nativeReserved.expiresAt());assertEquals(reserved.receipt().operationId(),nativeReserved.receipt().operationId());
            nativeReserved.receipt().requireBinding(Operation.RESERVE,replacementKey,reserved.id(),binding.parcelId());
            acceptedObjects.add(reserved);
            // Real AV mode must create the accepted file through the original upload permit, in the same store later checked by due retention.
            if(System.getProperty("test.pod.real-av-port","").isEmpty())store.put(reserved.serverObjectId(),new java.io.ByteArrayInputStream(png));
            assertNotEquals(abandoned.id(),reserved.id());
            var replay=run.run(binding,(p,r)->p.reservePod(reserveKey,content,r));
            assertTrue(replay.receipt().replayed());assertEquals(abandoned.receipt().operationId(),replay.receipt().operationId());assertEquals(abandoned.expiresAt(),replay.expiresAt());
            assertEquals(Code.PRECONDITION_STALE,assertThrows(Failure.class,()->run.run(binding,(p,r)->p.uploadPermit(abandoned.id(),r))).code());
            var discovered=nativeCall(issuer,a->nativeCommands.reservationBinding(a,reference.assignmentId(),binding.parcelId(),reserved.id()));
            assertEquals(new ReservationBinding(ref,binding,reserved.id(),1),discovered);
            assertEquals(Code.STATE_CONFLICT,assertThrows(Failure.class,()->issuer.execute("assignment-courier",UUID.randomUUID(),c->{
                writer.reservationBinding(ordersAccess(issuer,c),reference.assignmentId(),binding.parcelId(),reserved.id());
                return writer.withPending(ordersAccess(issuer,c),ref,binding,1,p->p.detail());
            })).code());
            long reservations=jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_reservation",Long.class);
            assertThrows(IllegalStateException.class,()->run.command((commands,access)->{commands.reserve(access,ref,binding,1,UUID.randomUUID(),content);throw new IllegalStateException("OWNED_AFTER_RESERVATION_ROLLBACK");}));
            assertEquals(reservations,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_reservation",Long.class));
            var escaped=new AtomicReference<Pending>();run.run(binding,(p,r)->{escaped.set(p);return p.detail();});assertThrows(Failure.class,()->escaped.get().detail());
            var permit=nativeCall(issuer,a->nativeCommands.uploadPermit(a,discovered,1));
            permit.requireCurrent();assertEquals(reserved.id(),permit.reservationId());assertEquals(reserved.serverObjectId(),permit.serverObjectId());
            var inspected=inspection.inspect().apply(permit);UUID acceptKey=UUID.randomUUID();
            var nativeAccepted=nativeCall(issuer,a->nativeCommands.accept(a,discovered,1,acceptKey,permit,inspected));assertFalse(nativeAccepted.receipt().replayed());
            var accepted=run.run(binding,(p,r)->p.acceptCleanPod(acceptKey,permit,inspected,r));
            assertTrue(accepted.replayed());assertEquals(accepted.operationId(),nativeAccepted.receipt().operationId());assertEquals(reserved.id(),nativeAccepted.podId());assertEquals(1,nativeAccepted.completionVersion());
            assertEquals(TerminalDeliveryFacts.State.NONE,nativeCall(issuer,a->nativeCommands.detail(a,ref,binding)).state(),"Accepted photo alone is not Delivered");
            accepted.requireBinding(Operation.ACCEPT,acceptKey,reserved.id(),binding.parcelId());
            var acceptedReplay=run.command((commands,access)->commands.accept(access,discovered,1,acceptKey,permit,inspected)).receipt();
            assertTrue(acceptedReplay.replayed());assertEquals(accepted.operationId(),acceptedReplay.operationId());assertEquals(accepted.recordedAt(),acceptedReplay.recordedAt());
            assertEquals(reserved.id(),run.run(binding,(p,r)->p.detail()).acceptedPodId());
            UUID completionKey=UUID.randomUUID();assertEquals(Code.VALIDATION_FAILED,assertThrows(Failure.class,()->run.run(binding,(p,r)->p.complete(completionKey,reserved.id(),false,r))).code());
            assertThrows(IllegalStateException.class,()->run.command((commands,access)->{commands.complete(access,ref,binding,1,completionKey,reserved.id(),true);throw new IllegalStateException("OWNED_AFTER_COMPLETION_ROLLBACK");}));
            assertEquals(last,retained(issuer,()->occurrences.read(0,50)).items().size());assertEquals(TerminalDeliveryFacts.State.NONE,run.run(binding,(p,r)->p.detail()).state());
            Receipt completed;
            try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
                java.util.concurrent.Callable<Receipt> action=()->nativeCall(issuer,a->nativeCommands.complete(a,ref,binding,1,completionKey,reserved.id(),true)).receipt();
                var first=pool.submit(action);var second=pool.submit(action);
                var replies=List.of(first.get(30,java.util.concurrent.TimeUnit.SECONDS),second.get(30,java.util.concurrent.TimeUnit.SECONDS));
                assertEquals(1,replies.stream().filter(Receipt::replayed).count());
                assertEquals(1,replies.stream().map(Receipt::operationId).distinct().count());
                completed=replies.stream().filter(r->!r.replayed()).findFirst().orElseThrow();
            }
            completed.requireBinding(Operation.COMPLETE,completionKey,reserved.id(),binding.parcelId());
            var completeReplay=run.command((commands,access)->commands.complete(access,ref,binding,1,completionKey,reserved.id(),true)).receipt();
            assertTrue(completeReplay.replayed());assertEquals(completed.operationId(),completeReplay.operationId());assertEquals(completed.recordedAt(),completeReplay.recordedAt());
            var detail=run.run(binding,(p,r)->p.detail());
            assertEquals(NativeDetail.from(detail),nativeCall(issuer,a->nativeCommands.detail(a,ref,binding)));
            var nativeReplay=nativeCall(issuer,a->nativeCommands.complete(a,ref,binding,1,completionKey,reserved.id(),true));assertTrue(nativeReplay.receipt().replayed());assertEquals(completed.operationId(),nativeReplay.receipt().operationId());assertEquals(NativeDetail.from(detail),nativeReplay.detail());
            assertEquals(2,detail.completionVersion());assertEquals(TerminalDeliveryFacts.State.DELIVERED,detail.state());assertEquals(reserved.id(),detail.acceptedPodId());
            assertTrue(run.run(binding, (pending, released) -> pending.deliveryAddress(released)).isEmpty());
            long afterPosition=last;var page=retained(issuer,()->occurrences.forShipment(binding.shipmentId(),afterPosition,50));assertEquals(1,page.items().size());var event=page.items().getFirst();
            assertEquals(++last,event.position());assertEquals(binding,event.binding());assertEquals(ref,event.assignment());assertEquals(detail.deliveredAt(),event.occurredAt());
            assertEquals(event,retained(issuer,()->occurrences.find(event.id())).orElseThrow());
            assertEquals(last,jdbc.queryForObject("SELECT count(*) FROM orders.terminal_delivery_revision WHERE revision=2",Long.class));
            if(last==2){
                assertThrows(IllegalStateException.class,()->noticeTx.executeWithoutResult(status->{noticeComposition.processDelivery(event.id());throw new IllegalStateException("OWNED_DELIVERY_NOTICE_ROLLBACK");}));
                assertEquals(deliveryNotices,jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_kind='DELIVERY'",Long.class));
            }
            var noticeOutcome=noticeTx.execute(status->noticeComposition.processDelivery(event.id()));
            assertEquals(last==1?com.elogistic.backend.notifications.api.ShipmentNotices.Outcome.NO_WORK:com.elogistic.backend.notifications.api.ShipmentNotices.Outcome.PUBLISHED,noticeOutcome);
            assertEquals(deliveryNotices+(last==2?1:0),jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_kind='DELIVERY'",Long.class));

            assertEquals(baseline,unrelated(fixture));
        }
        assertEquals(2,retained(issuer,()->occurrences.read(0,50)).items().size());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt",Long.class));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_pod_evidence WHERE retain_until=accepted_at+INTERVAL '7 days'",Long.class));
        assertEquals(baseline,unrelated(fixture));
        UUID completedShipment=labels.getFirst().shipmentId();assertTrue(labels.stream().allMatch(l->completedShipment.equals(l.shipmentId())));
        var replayWorker=new com.elogistic.backend.workflow.internal.ShipmentNoticeReconciliation(noticeManager,transportSource,noticeComposition,Clock.systemUTC(),true,()->occurrences);
        replayWorker.reconcile();replayWorker.reconcile();
        new com.elogistic.backend.workflow.internal.ShipmentNoticeReconciliation(noticeManager,transportSource,noticeComposition,Clock.systemUTC(),true,()->occurrences).reconcile();
        var finalOccurrence=retained(issuer,()->occurrences.forShipment(completedShipment,0,50)).items().getLast();
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_kind='DELIVERY' AND shipment_id=? AND source_event_id=? AND notice_type='DELIVERY_COMPLETED' AND state='PUBLISHED' AND attempts=1 AND read_at IS NULL",Integer.class,completedShipment,finalOccurrence.id()));
        assertEquals(baseline,unrelated(fixture));

        UUID completedOrganization=jdbc.queryForObject("SELECT organization_id FROM orders.pilot_shipment WHERE id=?",UUID.class,completedShipment);
        S003CustomerBrowserRuntime.verifyDeliveryTracking(source,completedShipment,completedOrganization,new HashSet<>(labels.stream().map(StationParcelReads.Label::parcelId).toList()));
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
}

package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real JDBC/workflow + original native IAM/Orders/labels/terminal transaction.
 * Test scan/manual inputs remain component observations, not native Camera UAT. */
final class StationReleaseWorkflowPostgresCases {
    interface Call {StationDeliveryRelease.Result run(UUID key,StationDeliveryRelease.Command command,Runnable afterWrite);}
    interface Read {StationDeliveryRelease.Workspace run(Function<StationDeliveryRelease.View,StationDeliveryRelease.Workspace> projection);}
    interface Recover {StationDeliveryRelease.Workspace run(UUID key, StationDeliveryRelease.Command command);}
    private static StationDeliveryRelease.Command scan(StationDeliveryRelease.Reference reference,StationParcelReads.Label label){return new StationDeliveryRelease.Command(reference,StationDeliveryRelease.Operation.SCAN,new StationDeliveryRelease.Scan(new StationParcelReads.Binding(label.parcelId(),label.shipmentId()),label.barcode()),null);}

    @FunctionalInterface
    interface StationBrowser {
        LinehaulOnwardFinalPostgresCases.BrowserReceipt run(StationDeliveryRelease.Reference reference) throws Exception;
    }

    static void verifyStationBrowser(AdminOnboardingPostgresFixture fixture, List<StationParcelReads.Label> labels,
            Call ops, Call courier, Read opsRead, Read courierRead, StationBrowser station) throws Exception {
        var load = opsRead.run(StationDeliveryRelease.View::workspace).load();
        var reference = load.reference();
        assertEquals(load, courierRead.run(StationDeliveryRelease.View::workspace).load());
        assertEquals(2, labels.size());
        var heldBefore = StationReleaseNativePostgresCases.scalar(fixture,
            "SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t");
        var immutable = StationReleaseNativePostgresCases.immutable(fixture);
        // This mode supplies Courier confirmation from the owning fixture, before the real Station UI acts.
        for (var label:labels) courier.run(UUID.randomUUID(),scan(reference,label),null);
        var confirm = new StationDeliveryRelease.Command(reference,StationDeliveryRelease.Operation.CONFIRM,null,true);
        var courierKey = UUID.randomUUID();
        var ready = courier.run(courierKey,confirm,null).workspace();
        assertTrue(ready.courierConfirmed());
        assertNull(ready.completed());
        assertEquals(heldBefore, StationReleaseNativePostgresCases.scalar(fixture,
            "SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t"));

        finishWithStationBrowser(fixture, labels, ops, opsRead, courierRead, station, load, confirm);
        var completed = StationReleaseNativePostgresCases.mutableDigest(fixture);
        assertTrue(courier.run(courierKey, confirm, null).receipt().replayed());
        assertEquals(completed, StationReleaseNativePostgresCases.mutableDigest(fixture));
        assertEquals(immutable, StationReleaseNativePostgresCases.immutable(fixture));
    }

    private static void finishWithStationBrowser(AdminOnboardingPostgresFixture fixture, List<StationParcelReads.Label> labels,
            Call ops, Read opsRead, Read courierRead, StationBrowser station, StationDeliveryRelease.Load load,
            StationDeliveryRelease.Command confirm) throws Exception {
        var reference = load.reference();
        var receipt = station.run(reference);
        assertEquals(reference.assignmentId(), receipt.assignmentId());
        var persisted = opsRead.run(StationDeliveryRelease.View::workspace);
        assertEquals(load, persisted.load());
        assertTrue(persisted.opsConfirmed());
        assertEquals(receipt.movementId(), persisted.completed().movementId());
        assertEquals(persisted.completed(), courierRead.run(StationDeliveryRelease.View::workspace).completed());
        assertEquals("2", StationReleaseNativePostgresCases.scalar(fixture,
            "SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER' AND custody_version=6 AND current_movement_id='"
                +receipt.movementId()+"' AND current_courier_id='"+load.courierId()+"'"));
        var completed = StationReleaseNativePostgresCases.mutableDigest(fixture);
        var replay = ops.run(receipt.operationKey(), confirm, null);
        assertTrue(replay.receipt().replayed());
        assertEquals(persisted.load(), replay.workspace().load());
        assertEquals(persisted.completed(), replay.workspace().completed());
        assertTrue(persisted.scans().parcelIds().isEmpty(), "The read-back Ops session did not scan this load");
        assertEquals(labels.stream().map(StationParcelReads.Label::parcelId).sorted(Comparator.comparing(UUID::toString)).toList(),
            replay.workspace().scans().parcelIds(), "The original receipt retains the Browser session's exact scan set");
        assertEquals(completed, StationReleaseNativePostgresCases.mutableDigest(fixture));
    }

    /** Recover the phone's original operations only. Never issue a replacement scan or confirmation. */
    static StationDeliveryRelease.Load recoverDeviceLoad(List<StationParcelReads.Label> labels,
            StationDeliveryRelease.Reference reference, CourierNativeHttpsHost.LoadReceipts receipts,
            Recover courierReplay) {
        assertEquals(2, labels.size());
        var expected = new HashSet<>(labels.stream().map(StationParcelReads.Label::parcelId).toList());
        assertEquals(2, expected.size());
        StationDeliveryRelease.Load load = null;
        var scanned = new HashSet<UUID>();
        for (int i = 0; i < labels.size(); i++) {
            var label = labels.get(i);
            scanned.add(label.parcelId());
            var recorded = courierReplay.run(receipts.scans().get(i), scan(reference, label));
            assertEquals(StationDeliveryRelease.Side.COURIER, recorded.side());
            if (i == 0) load = recorded.load();
            else assertEquals(load, recorded.load());
            assertEquals(reference, recorded.load().reference());
            assertEquals(scanned, new HashSet<>(recorded.scans().parcelIds()));
            assertFalse(recorded.courierConfirmed());
            assertNull(recorded.completed());
        }
        var confirm = new StationDeliveryRelease.Command(reference, StationDeliveryRelease.Operation.CONFIRM, null, true);
        var recorded = courierReplay.run(receipts.confirmation(), confirm);
        assertEquals(StationDeliveryRelease.Side.COURIER, recorded.side());
        assertEquals(load, recorded.load());
        assertEquals(reference, recorded.load().reference());
        assertEquals(expected, new HashSet<>(recorded.scans().parcelIds()));
        assertTrue(recorded.courierConfirmed());
        assertFalse(recorded.opsConfirmed());
        assertNull(recorded.completed());
        return recorded.load();
    }

    static void completeDeviceLoad(AdminOnboardingPostgresFixture fixture, List<StationParcelReads.Label> labels,
            StationDeliveryRelease.Reference reference, CourierNativeHttpsHost.LoadReceipts receipts,
            Recover courierReplay, Call ops, Read opsRead, Read courierRead, StationBrowser station) throws Exception {
        var load = recoverDeviceLoad(labels,reference,receipts,courierReplay);
        var confirm = new StationDeliveryRelease.Command(reference, StationDeliveryRelease.Operation.CONFIRM, null, true);
        var before = opsRead.run(StationDeliveryRelease.View::workspace);
        assertEquals(load, before.load());
        assertTrue(before.courierConfirmed());
        assertFalse(before.opsConfirmed());
        assertNull(before.completed());
        if (station != null) {
            var immutable = StationReleaseNativePostgresCases.immutable(fixture);
            finishWithStationBrowser(fixture, labels, ops, opsRead, courierRead, station, load, confirm);
            assertEquals(immutable, StationReleaseNativePostgresCases.immutable(fixture));
            return;
        }
        for (var label : labels) ops.run(UUID.randomUUID(), scan(reference, label), null);
        var key = UUID.randomUUID();
        var released = ops.run(key, confirm, null);
        assertFalse(released.receipt().replayed());
        assertEquals(reference, released.workspace().load().reference());
        assertTrue(released.workspace().opsConfirmed());
        assertNotNull(released.workspace().completed());
        var movementId = released.workspace().completed().movementId();
        assertEquals("2", StationReleaseNativePostgresCases.scalar(fixture,
            "SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER' AND custody_version=6 AND current_movement_id='" + movementId + "'"));
        assertEquals(released.workspace().completed(), courierRead.run(StationDeliveryRelease.View::workspace).completed());
        assertTrue(ops.run(key, confirm, null).receipt().replayed());
    }
    static void verify(AdminOnboardingPostgresFixture fixture,List<StationParcelReads.Label> labels,AtomicBoolean enabled,AtomicBoolean terminalEnabled,Call ops,Call courier,Read opsRead,Read courierRead,Runnable verifyFailureSource)throws Exception {
        var initial=opsRead.run(StationDeliveryRelease.View::workspace);var reference=initial.load().reference();
        assertEquals(2,initial.load().items().size());assertNull(initial.completed());assertFalse(initial.canConfirm());
        assertEquals(initial.load(),courierRead.run(StationDeliveryRelease.View::workspace).load());
        var escaped=new AtomicReference<StationDeliveryRelease.View>();opsRead.run(view->{escaped.set(view);return view.workspace();});
        assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,assertThrows(StationDeliveryRelease.Failure.class,()->escaped.get().workspace()).code());
        assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,assertThrows(StationDeliveryRelease.Failure.class,()->opsRead.run(view->{view.requireCurrent(new Object());return view.workspace();})).code());
        try {
            var error=assertThrows(StationDeliveryRelease.Failure.class,()->opsRead.run(view->{
                var result=view.workspace();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                    @Override public int getOrder(){return Integer.MIN_VALUE;}
                    @Override public void beforeCommit(boolean readOnly){enabled.set(false);}
                });return result;
            }));assertEquals(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE,error.code());
        }finally{enabled.set(true);}
        String heldBefore=StationReleaseNativePostgresCases.scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t");
        String before=StationReleaseNativePostgresCases.mutableDigest(fixture);var immutable=StationReleaseNativePostgresCases.immutable(fixture);
        terminalEnabled.set(false);
        try {assertEquals(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE,assertThrows(StationDeliveryRelease.Failure.class,()->ops.run(UUID.randomUUID(),scan(reference,labels.getFirst()),null)).code());}
        finally{terminalEnabled.set(true);}
        assertEquals(before,StationReleaseNativePostgresCases.mutableDigest(fixture));
        var stale=new StationDeliveryRelease.Command(new StationDeliveryRelease.Reference(reference.assignmentId(),reference.assignmentVersion()+1),StationDeliveryRelease.Operation.CONFIRM,null,true);
        assertEquals(StationDeliveryRelease.Code.PRECONDITION_STALE,assertThrows(StationDeliveryRelease.Failure.class,()->ops.run(UUID.randomUUID(),stale,null)).code());
        UUID scanKey=UUID.randomUUID();var scan=scan(reference,labels.getFirst());var first=ops.run(scanKey,scan,null);assertFalse(first.receipt().replayed());
        String afterScan=StationReleaseNativePostgresCases.mutableDigest(fixture);assertTrue(ops.run(scanKey,scan,null).receipt().replayed());assertEquals(afterScan,StationReleaseNativePostgresCases.mutableDigest(fixture));
        var confirm=new StationDeliveryRelease.Command(reference,StationDeliveryRelease.Operation.CONFIRM,null,true);
        assertEquals(StationDeliveryRelease.Code.STATE_CONFLICT,assertThrows(StationDeliveryRelease.Failure.class,()->ops.run(UUID.randomUUID(),confirm,null)).code());
        courier.run(UUID.randomUUID(),scan,null);
        assertEquals(StationDeliveryRelease.Code.STATE_CONFLICT,assertThrows(StationDeliveryRelease.Failure.class,()->courier.run(UUID.randomUUID(),confirm,null)).code());
        for(var label:labels.subList(1,labels.size())) {ops.run(UUID.randomUUID(),scan(reference,label),null);courier.run(UUID.randomUUID(),scan(reference,label),null);}
        assertEquals(StationDeliveryRelease.Code.STATE_CONFLICT,assertThrows(StationDeliveryRelease.Failure.class,()->ops.run(UUID.randomUUID(),confirm,null)).code());
        UUID courierKey=UUID.randomUUID();var confirmed=courier.run(courierKey,confirm,null);
        assertTrue(confirmed.workspace().courierConfirmed());assertNull(confirmed.workspace().completed());assertFalse(confirmed.workspace().opsConfirmed());
        assertEquals(heldBefore,StationReleaseNativePostgresCases.scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t"));
        String beforeFinal=StationReleaseNativePostgresCases.mutableDigest(fixture);
        fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit ADD CONSTRAINT injected_release_workflow_audit_failure CHECK(operation<>'RELEASE_OPS_CONFIRM') NOT VALID");
        try{assertEquals(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE,assertThrows(StationDeliveryRelease.Failure.class,()->ops.run(UUID.randomUUID(),confirm,null)).code());}
        finally{fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit DROP CONSTRAINT injected_release_workflow_audit_failure");}
        assertEquals(beforeFinal,StationReleaseNativePostgresCases.mutableDigest(fixture));
        var rolledBack=assertThrows(IllegalStateException.class,()->ops.run(UUID.randomUUID(),confirm,()->{throw new IllegalStateException("WORKFLOW_RELEASE_AFTER_WRITE_ROLLBACK");}));
        assertEquals("WORKFLOW_RELEASE_AFTER_WRITE_ROLLBACK",rolledBack.getMessage());assertEquals(beforeFinal,StationReleaseNativePostgresCases.mutableDigest(fixture));
        UUID winningKey=null;StationDeliveryRelease.Result released=null;
        try(var executor=Executors.newFixedThreadPool(2)) {
            var go=new CountDownLatch(1);var keys=List.of(UUID.randomUUID(),UUID.randomUUID());var futures=new ArrayList<Future<Object>>();
            for(UUID key:keys)futures.add(executor.submit(()->{assertTrue(go.await(5,TimeUnit.SECONDS));try{return ops.run(key,confirm,null);}catch(StationDeliveryRelease.Failure failure){return failure.code();}}));
            go.countDown();int successes=0,denials=0;
            for(int i=0;i<futures.size();i++){Object result=futures.get(i).get(30,TimeUnit.SECONDS);if(result instanceof StationDeliveryRelease.Result actual){successes++;winningKey=keys.get(i);released=actual;}else{assertTrue(result==StationDeliveryRelease.Code.STATE_CONFLICT||result==StationDeliveryRelease.Code.PRECONDITION_STALE);denials++;}}
            assertEquals(1,successes);assertEquals(1,denials);
        }
        assertNotNull(released);assertNotNull(released.workspace().completed());assertTrue(released.workspace().opsConfirmed());
        var opsReload=opsRead.run(StationDeliveryRelease.View::workspace);var courierReload=courierRead.run(StationDeliveryRelease.View::workspace);
        assertEquals(released.workspace(),opsReload);assertEquals(opsReload.completed(),courierReload.completed());assertEquals(opsReload.load(),courierReload.load());
        assertFalse(courierReload.canConfirm());assertTrue(courierReload.opsConfirmed());
        assertEquals("2",StationReleaseNativePostgresCases.scalar(fixture,"SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER' AND custody_version=6 AND current_movement_id='"+opsReload.completed().movementId()+"'"));
        String completed=StationReleaseNativePostgresCases.mutableDigest(fixture);
        assertTrue(ops.run(Objects.requireNonNull(winningKey),confirm,null).receipt().replayed());assertTrue(courier.run(courierKey,confirm,null).receipt().replayed());
        assertEquals(completed,StationReleaseNativePostgresCases.mutableDigest(fixture));
        var actual=StationReleaseNativePostgresCases.immutable(fixture);
        if(verifyFailureSource!=null) {
            verifyFailureSource.run();
            String source="commercial:orders.failed_delivery_source";
            assertEquals("EMPTY",immutable.get(source));
            assertNotNull(actual.get(source));assertNotEquals("EMPTY",actual.get(source));
            // Only the independently verified Release roots are new. Every other commercial fact is immutable.
            immutable.put(source,actual.get(source));
        }
        assertEquals(immutable,actual);
    }
}

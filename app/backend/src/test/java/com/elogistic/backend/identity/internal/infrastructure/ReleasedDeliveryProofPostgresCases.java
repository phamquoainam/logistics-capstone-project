package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine completed release/current holders, never a fabricated attempt/POD. */
final class ReleasedDeliveryProofPostgresCases {
    interface Read {ReleasedDeliveryAssignments.Snapshot run(Function<ReleasedDeliveryAssignments.View,ReleasedDeliveryAssignments.Snapshot> work);}
    static void verify(AdminOnboardingPostgresFixture fixture,DataSource source,StationDeliveryRelease.Reference reference,
        StationParcelReads.Binding binding,Read own,Read foreign,Runnable revokeLoad,Runnable revokeConfirm,java.util.function.Supplier<java.time.Instant> finiteConfirm)throws Exception {
        var before=StationReleaseNativePostgresCases.mutableDigest(fixture);
        var initial=own.run(ReleasedDeliveryAssignments.View::snapshot);
        assertEquals(reference,initial.reference());assertEquals(2,initial.items().size());
        assertTrue(initial.items().stream().allMatch(item->item.custodyVersion()==6));assertNotNull(initial.movementId());
        assertEquals(StationDeliveryRelease.Code.RESOURCE_NOT_FOUND,assertThrows(StationDeliveryRelease.Failure.class,()->foreign.run(ReleasedDeliveryAssignments.View::snapshot)).code());
        var escaped=new AtomicReference<ReleasedDeliveryAssignments.View>();
        own.run(view->{
            escaped.set(view);var snapshot=view.snapshot();view.requireReleased(binding);assertEquals(binding,view.binding());
            Object original = TransactionSynchronizationManager.getResource(source);
            assertEquals(snapshot, ReleasedDeliveryAssignments.currentSnapshot(view, original, binding));
            assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED, assertThrows(StationDeliveryRelease.Failure.class,
                    () -> ReleasedDeliveryAssignments.currentSnapshot(view, new Object(), binding)).code());
            var wrongShipment = new StationParcelReads.Binding(binding.parcelId(), UUID.randomUUID());
            assertEquals(StationDeliveryRelease.Code.RESOURCE_NOT_FOUND, assertThrows(StationDeliveryRelease.Failure.class,
                    () -> ReleasedDeliveryAssignments.currentSnapshot(view, original, wrongShipment)).code());
            assertEquals(StationDeliveryRelease.Code.RESOURCE_NOT_FOUND,assertThrows(StationDeliveryRelease.Failure.class,()->view.requireReleased(new StationParcelReads.Binding(UUID.randomUUID(),binding.shipmentId()))).code());
            assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,assertThrows(StationDeliveryRelease.Failure.class,()->view.requireCurrent(new Object())).code());
            try(var pool=Executors.newSingleThreadExecutor()){
                var error=assertThrows(ExecutionException.class,()->pool.submit(view::snapshot).get(3,TimeUnit.SECONDS));
                assertInstanceOf(StationDeliveryRelease.Failure.class,error.getCause());
                assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,((StationDeliveryRelease.Failure)error.getCause()).code());
            }
            var holder=(ConnectionHolder)TransactionSynchronizationManager.unbindResource(source);
            try{
                TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(holder.getConnection()));
                assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,assertThrows(StationDeliveryRelease.Failure.class,view::snapshot).code());
            }finally{TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,holder);}
            return snapshot;
        });
        assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,assertThrows(StationDeliveryRelease.Failure.class,()->escaped.get().snapshot()).code());
        assertThrows(IllegalStateException.class,()->own.run(view->{view.snapshot();throw new IllegalStateException("OWNED_RELEASED_PROOF_ROLLBACK");}));
        // A valid completed physical observation remains readable after historical
        // LOAD_CONFIRM is revoked. It is not the permission for delivery completion.
        revokeLoad.run();assertEquals(initial,own.run(ReleasedDeliveryAssignments.View::snapshot));
        revokeConfirm.run();assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,assertThrows(StationDeliveryRelease.Failure.class,()->own.run(ReleasedDeliveryAssignments.View::snapshot)).code());
        var expires=finiteConfirm.get();var staged=new java.util.concurrent.atomic.AtomicBoolean();
        assertEquals(StationDeliveryRelease.Code.AUTHORITY_REQUIRED,assertThrows(StationDeliveryRelease.Failure.class,()->own.run(view->{
            var snapshot=view.snapshot();staged.set(true);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public int getOrder(){return Integer.MIN_VALUE;}
                @Override public void beforeCommit(boolean readOnly){
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
                    while(java.time.Instant.now().isBefore(expires.plusMillis(100))){
                        assertTrue(System.nanoTime()<deadline,"RELEASED_PROOF_REAL_CONFIRM_EXPIRY_DEADLINE");
                        try{Thread.sleep(20);}catch(InterruptedException error){Thread.currentThread().interrupt();throw new AssertionError(error);}
                    }
                }
            });return snapshot;
        })).code());assertTrue(staged.get(),"Private commit must recheck after the public callback closed");
        assertEquals(before,StationReleaseNativePostgresCases.mutableDigest(fixture),"Read proof creates no release/attempt/custody mutation");
    }
}

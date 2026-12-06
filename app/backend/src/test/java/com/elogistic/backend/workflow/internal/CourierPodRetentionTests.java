package com.elogistic.backend.workflow.internal;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.platform.api.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
class CourierPodRetentionTests {
    private CourierPodExpiryReads.DueObject fixture(UUID object,AtomicBoolean live){return new CourierPodExpiryReads.DueObject(){
        public void requireCurrent(){if(!live.get())throw new CourierPodExpiryReads.Unavailable();}
        public UUID serverObjectId(){requireCurrent();return object;}
        public CourierDeliveryCompletions.Content content(){requireCurrent();return new CourierDeliveryCompletions.Content("image/png",32,"42".repeat(32));}
        public Instant notBefore(){requireCurrent();return Instant.parse("2026-12-01T00:00:00Z");}
    };}
    @Test void exactOwningObjectsMapToExistingRetentionWithoutDeletingHistory(){
        var live=new AtomicBoolean(true);UUID object=UUID.randomUUID();var original=fixture(object,live);var next=new CourierPodExpiryReads.Cursor(Instant.now(),object);
        var processor=new CourierPodRetention((after,limit)->{assertNull(after);assertEquals(1,limit);return new CourierPodExpiryReads.Page(List.of(original),next);},due->{
            due.requireCurrent();assertEquals(new PrivateEvidenceStore.Blob(object,32,"42".repeat(32)),due.expected());assertEquals(original.notBefore(),due.notBefore());return PrivateEvidenceRetention.Result.PURGED;
        });assertEquals(new CourierPodRetention.Result(1,1,0,next),processor.purgeBatch(null,1));
    }
    @Test void failedCurrentnessReturnsNoAdvancedCursorAndReplayUsesIdempotentSink(){
        var live=new AtomicBoolean(true);var original=fixture(UUID.randomUUID(),live);var calls=new AtomicInteger();
        var processor=new CourierPodRetention((after,limit)->new CourierPodExpiryReads.Page(List.of(original),null),due->{if(calls.getAndIncrement()==0){live.set(false);due.requireCurrent();}due.requireCurrent();return PrivateEvidenceRetention.Result.ALREADY_ABSENT;});
        assertThrows(CourierPodExpiryReads.Unavailable.class,()->processor.purgeBatch(null,1));live.set(true);
        assertEquals(new CourierPodRetention.Result(1,0,1,null),processor.purgeBatch(null,1));assertEquals(2,calls.get());
    }
    @Test void unavailableSourceOrActiveBusinessTransactionNeverCallsFilesystem(){
        var calls=new AtomicInteger();var processor=new CourierPodRetention((after,limit)->{throw new CourierPodExpiryReads.Unavailable();},due->{calls.incrementAndGet();throw new AssertionError();});
        assertThrows(CourierPodExpiryReads.Unavailable.class,()->processor.purgeBatch(null,1));
        TransactionSynchronizationManager.setActualTransactionActive(true);try{assertThrows(CourierPodExpiryReads.Unavailable.class,()->processor.purgeBatch(null,1));}finally{TransactionSynchronizationManager.clear();}assertEquals(0,calls.get());
    }
}

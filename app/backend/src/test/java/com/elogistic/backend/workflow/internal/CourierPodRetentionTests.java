package com.elogistic.backend.workflow.internal;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.platform.api.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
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

    private Clock mutable(AtomicReference<Instant> now){return new Clock(){
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId ignored){return this;}public Instant instant(){return now.get();}
    };}
    @Test void scheduledRetentionRetriesTheSameCursorAfterFailureAndRestartsFromZero(){
        var processor=mock(CourierPodRetention.class);var next=new CourierPodExpiryReads.Cursor(Instant.parse("2026-12-01T00:00:00Z"),UUID.randomUUID());
        var calls=new ArrayList<CourierPodExpiryReads.Cursor>();var attempts=new AtomicInteger();
        when(processor.purgeBatch(any(),eq(25))).thenAnswer(i->{CourierPodExpiryReads.Cursor after=i.getArgument(0);calls.add(after);
            if(after==null)return new CourierPodRetention.Result(25,25,0,next);
            if(attempts.getAndIncrement()==0)throw new CourierPodExpiryReads.Unavailable();return new CourierPodRetention.Result(1,0,1,null);
        });
        var worker=new CourierPodRetentionSchedule(processor,()->true,Clock.systemUTC());worker.runBatch();assertThrows(CourierPodExpiryReads.Unavailable.class,worker::runBatch);worker.runBatch();
        new CourierPodRetentionSchedule(processor,()->true,Clock.systemUTC()).runBatch();
        assertEquals(Arrays.asList(null,next,next,null),calls);
        var bad=mock(CourierPodRetention.class);when(bad.purgeBatch(any(),eq(25))).thenReturn(new CourierPodRetention.Result(0,0,0,next));
        var invalid=new CourierPodRetentionSchedule(bad,()->true,Clock.systemUTC());assertThrows(CourierPodExpiryReads.Unavailable.class,invalid::runBatch);
        doReturn(new CourierPodRetention.Result(0,0,0,null)).when(bad).purgeBatch(null,25);invalid.runBatch();verify(bad,times(2)).purgeBatch(null,25);
    }
    @Test void scheduledRetentionBackoffAndTransactionDenialNeverStartUnauthorizedIo(){
        var processor=mock(CourierPodRetention.class);var enabled=new AtomicBoolean(true);var now=new AtomicReference<>(Instant.parse("2035-01-01T00:00:00Z"));
        when(processor.purgeBatch(null,25)).thenThrow(new CourierPodExpiryReads.Unavailable()).thenReturn(new CourierPodRetention.Result(0,0,0,null));
        var worker=new CourierPodRetentionSchedule(processor,enabled::get,mutable(now));worker.reconcile();worker.reconcile();verify(processor).purgeBatch(null,25);
        now.set(now.get().plusSeconds(31));worker.reconcile();verify(processor,times(2)).purgeBatch(null,25);
        TransactionSynchronizationManager.setActualTransactionActive(true);try{assertThrows(CourierPodExpiryReads.Unavailable.class,worker::runBatch);}finally{TransactionSynchronizationManager.clear();}
        enabled.set(false);now.set(now.get().plusSeconds(3600));worker.runBatch();verifyNoMoreInteractions(processor);
    }
    private AnnotationConfigApplicationContext scheduledContext(boolean enabled,boolean production,Map<String,Object> extra,CourierPodRetention processor){
        var context=new AnnotationConfigApplicationContext();context.getEnvironment().setActiveProfiles(production?new String[]{"customer","identity","postgres","prod"}:new String[]{"customer","identity","postgres"});
        var flags=new HashMap<String,Object>();flags.put("shipping.pilot.courier-pod-retention-worker-enabled",enabled);flags.putAll(extra);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-policy-fixture",flags));context.registerBean(CourierPodRetention.class,()->processor);context.register(CourierPodRetentionScheduleConfiguration.class);return context;
    }
    @Test void retentionScheduleIsDefaultOffAndProductionCannotRegisterItOrTouchPrivateObjects(){
        var processor=mock(CourierPodRetention.class);
        try(var context=scheduledContext(false,false,Map.of(),processor)){context.refresh();assertTrue(context.getBeansOfType(CourierPodRetentionSchedule.class).isEmpty());}
        try(var context=scheduledContext(true,true,Map.of(),processor)){context.refresh();assertTrue(context.getBeansOfType(CourierPodRetentionSchedule.class).isEmpty());}
        try(var context=scheduledContext(true,false,Map.of(),processor)){assertThrows(org.springframework.beans.BeansException.class,context::refresh);}
        verifyNoInteractions(processor);
    }
    @Test void retentionScheduleRequiresCurrentOwningPolicyAndDoesNotRequireAHumanSessionOrWriter(){
        var processor=mock(CourierPodRetention.class);when(processor.purgeBatch(null,25)).thenReturn(new CourierPodRetention.Result(0,0,0,null));
        var flags=new HashMap<String,Object>();flags.put("shipping.pilot.environment","TEST");flags.put("customer.rollout","SANDBOX");
        flags.put("shipping.pilot.courier-pod-retention-source-enabled",true);flags.put("shipping.pilot.courier-pod-evidence-enabled",true);
        flags.put("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206");flags.put("shipping.pilot.courier-pod-evidence-policy-version","1");
        try(var context=scheduledContext(true,false,flags,processor)){
            context.refresh();var worker=context.getBean(CourierPodRetentionSchedule.class);worker.runBatch();verify(processor).purgeBatch(null,25);
            var source=(MapPropertySource)context.getEnvironment().getPropertySources().get("owned-policy-fixture");source.getSource().put("shipping.pilot.courier-pod-retention-source-enabled",false);
            worker.runBatch();verifyNoMoreInteractions(processor);
        }
    }
}

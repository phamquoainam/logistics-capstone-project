package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.CourierPodExpiryReads;
import java.time.*;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bounded scheduling only. Owning DB-time due capabilities and the existing
 * private sink remain the authority; no human session, metadata delete or queue. */
public final class CourierPodRetentionSchedule {
    private final CourierPodRetention processor;private final BooleanSupplier enabled;private final Clock clock;
    private CourierPodExpiryReads.Cursor after;private Instant notBefore=Instant.EPOCH;
    public CourierPodRetentionSchedule(CourierPodRetention processor,BooleanSupplier enabled,Clock clock){
        this.processor=Objects.requireNonNull(processor);this.enabled=Objects.requireNonNull(enabled);this.clock=Objects.requireNonNull(clock);
    }
    private static int compare(CourierPodExpiryReads.Cursor a,CourierPodExpiryReads.Cursor b){
        int time=a.notBefore().compareTo(b.notBefore());
        return time!=0?time:a.serverObjectId().toString().compareTo(b.serverObjectId().toString());
    }
    synchronized void runBatch(){
        if(!enabled.getAsBoolean())return;
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new CourierPodExpiryReads.Unavailable();
        Instant now=clock.instant();if(now.isBefore(notBefore))return;
        // Expiry never comes from this application clock. The original owning
        // source/sink recheck actual DB due time and exact object at every I/O.
        var result=processor.purgeBatch(after,25);
        if(result==null||result.inspected()<0||result.inspected()>25||result.purged()<0||result.alreadyAbsent()<0
            ||result.purged()+result.alreadyAbsent()!=result.inspected()
            ||result.next()!=null&&(result.inspected()!=25||after!=null&&compare(result.next(),after)<=0))throw new CourierPodExpiryReads.Unavailable();
        if(!enabled.getAsBoolean())throw new CourierPodExpiryReads.Unavailable();
        // Failed/partial batches leave the optimization cursor unchanged. Restart
        // begins at zero; exact-object ALREADY_ABSENT replay is idempotent.
        after=result.next();if(after==null)notBefore=now.plusSeconds(60);
    }
    @Scheduled(fixedDelay=1000) public synchronized void reconcile(){
        try{runBatch();}
        catch(RuntimeException unavailable){notBefore=clock.instant().plusSeconds(30);org.slf4j.LoggerFactory.getLogger(CourierPodRetentionSchedule.class).warn("COURIER_POD_RETENTION_RECONCILIATION_UNAVAILABLE");}
    }
}

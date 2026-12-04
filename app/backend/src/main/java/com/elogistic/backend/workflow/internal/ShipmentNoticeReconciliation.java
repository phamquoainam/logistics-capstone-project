package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import java.time.*;
import java.util.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bounded reconciliation of the retained source; no second queue/checkpoint
 * table. Volatile position is only an optimization: restart replays from zero.
 * Each inbox effect/dedup commits before advancing, independently of other events. */
public final class ShipmentNoticeReconciliation {
    private final TransactionTemplate transactions;
    private final LinehaulOccurrences occurrences;
    private final RetainedShipmentNotices composition;
    private final Clock clock;
    private long after;
    private Instant nextReplay=Instant.EPOCH,notBefore=Instant.EPOCH;
    public ShipmentNoticeReconciliation(PlatformTransactionManager manager,LinehaulOccurrences occurrences,RetainedShipmentNotices composition,Clock clock){
        transactions=new TransactionTemplate(manager);transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);transactions.setTimeout(10);
        this.occurrences=Objects.requireNonNull(occurrences);this.composition=Objects.requireNonNull(composition);this.clock=Objects.requireNonNull(clock);
    }
    /** Package-visible for deterministic crash/replay verification. */
    synchronized void runBatch(){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("NOTICE_WORKER_REQUIRES_OWN_TRANSACTION");
        Instant now=clock.instant();if(now.isBefore(notBefore))return;
        LinehaulOccurrences.Page page=transactions.execute(s->occurrences.read(after,10));
        if(page==null||page.items().size()>10)throw new IllegalStateException("NOTICE_FEED_INVALID");
        long previous=after;var ids=new HashSet<UUID>();
        for(var event:page.items()){
            if(event==null||event.id()==null||!ids.add(event.id())||event.position()<=previous||event.position()>9_007_199_254_740_991L)throw new IllegalStateException("NOTICE_FEED_INVALID");
            previous=event.position();
        }
        if(page.nextPosition()!=null&&(page.items().size()!=10||page.nextPosition()!=previous))throw new IllegalStateException("NOTICE_FEED_INVALID");
        for(var event:page.items()){
            // execute() returns only after the actual commit, including owning
            // Identity's beforeCommit checks. Failure leaves this cursor intact.
            transactions.execute(s->composition.process(event.id()));after=event.position();
        }
        // Poll again even without lookahead. Periodic retained replay also
        // revisits eligible-again recipients and persisted retry candidates.
        if(page.items().isEmpty()&&!now.isBefore(nextReplay)){after=0;nextReplay=now.plusSeconds(60);}
    }
    @Scheduled(fixedDelay=1000) public void reconcile(){
        try{runBatch();}
        catch(RuntimeException unavailable){notBefore=clock.instant().plusSeconds(30);org.slf4j.LoggerFactory.getLogger(ShipmentNoticeReconciliation.class).warn("SHIPMENT_NOTICE_RECONCILIATION_UNAVAILABLE");}
    }
}

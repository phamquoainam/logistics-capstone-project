package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import java.util.function.Supplier;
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
    private final boolean lifecycle;
    private final Supplier<CompletedDeliveryOccurrences> deliveries;
    private long after,deliveryAfter;
    private Instant deliveryNextReplay=Instant.EPOCH,deliveryNotBefore=Instant.EPOCH;
    private Instant nextReplay=Instant.EPOCH,notBefore=Instant.EPOCH;
    public ShipmentNoticeReconciliation(PlatformTransactionManager manager,LinehaulOccurrences occurrences,RetainedShipmentNotices composition,Clock clock){
        this(manager,occurrences,composition,clock,false);
    }
    public ShipmentNoticeReconciliation(PlatformTransactionManager manager,LinehaulOccurrences occurrences,RetainedShipmentNotices composition,Clock clock,boolean lifecycle){
        this(manager,occurrences,composition,clock,lifecycle,null);
    }
    public ShipmentNoticeReconciliation(PlatformTransactionManager manager,LinehaulOccurrences occurrences,RetainedShipmentNotices composition,Clock clock,boolean lifecycle,Supplier<CompletedDeliveryOccurrences> deliveries){
        this.deliveries=deliveries;
        transactions=new TransactionTemplate(manager);transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);transactions.setTimeout(10);
        this.occurrences=Objects.requireNonNull(occurrences);this.composition=Objects.requireNonNull(composition);this.clock=Objects.requireNonNull(clock);
        this.lifecycle=lifecycle;
    }
    private record Position(UUID id,long position){}
    private record Feed(List<Position> items,Long nextPosition){}
    private Feed read(){
        if(lifecycle){var page=occurrences.readLifecycle(after,10);return page==null?null:new Feed(page.items().stream().map(e->e==null?null:new Position(e.id(),e.position())).toList(),page.nextPosition());}
        var page=occurrences.read(after,10);return page==null?null:new Feed(page.items().stream().map(e->e==null?null:new Position(e.id(),e.position())).toList(),page.nextPosition());
    }
    /** Package-visible for deterministic crash/replay verification. */
    synchronized void runBatch(){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("NOTICE_WORKER_REQUIRES_OWN_TRANSACTION");
        Instant now=clock.instant();if(now.isBefore(notBefore))return;
        Feed page=transactions.execute(s->read());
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
    /** Independent retained Delivery cursor; never share a position namespace
     * with Dispatch, and never acknowledge before the notice commit. */
    synchronized void runDeliveryBatch(){
        if(deliveries==null)return;
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("NOTICE_WORKER_REQUIRES_OWN_TRANSACTION");
        Instant now=clock.instant();if(now.isBefore(deliveryNotBefore))return;
        var page=transactions.execute(s->{var feed=deliveries.get();if(feed==null)throw new CompletedDeliveryOccurrences.Unavailable();return feed.read(deliveryAfter,10);});
        if(page==null||page.items().size()>10)throw new IllegalStateException("NOTICE_DELIVERY_FEED_INVALID");
        long previous=deliveryAfter;var ids=new HashSet<UUID>();
        for(var event:page.items()){
            if(event==null||!ids.add(event.id())||event.position()<=previous)throw new IllegalStateException("NOTICE_DELIVERY_FEED_INVALID");
            previous=event.position();
        }
        if(page.nextPosition()!=previous)throw new IllegalStateException("NOTICE_DELIVERY_FEED_INVALID");
        for(var event:page.items()){
            transactions.execute(s->composition.processDelivery(event.id()));deliveryAfter=event.position();
        }
        if(page.items().isEmpty()&&!now.isBefore(deliveryNextReplay)){deliveryAfter=0;deliveryNextReplay=now.plusSeconds(60);}
    }
    @Scheduled(fixedDelay=1000) public void reconcile(){
        try{runBatch();}
        catch(RuntimeException unavailable){notBefore=clock.instant().plusSeconds(30);org.slf4j.LoggerFactory.getLogger(ShipmentNoticeReconciliation.class).warn("SHIPMENT_NOTICE_RECONCILIATION_UNAVAILABLE");}
        try{runDeliveryBatch();}
        catch(RuntimeException unavailable){deliveryNotBefore=clock.instant().plusSeconds(30);org.slf4j.LoggerFactory.getLogger(ShipmentNoticeReconciliation.class).warn("SHIPMENT_NOTICE_DELIVERY_RECONCILIATION_UNAVAILABLE");}
    }
}

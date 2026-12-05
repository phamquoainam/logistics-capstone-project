package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.CurrentDeliveryPoolEligibility;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Composes only current assignment/terminal predicates with an issued physical
 * read. No provider registration, final eligibility decision or write authority. */
public final class DestinationCurrentDeliveryChecks {
    public enum Blocker { ACTIVE_ASSIGNMENT, TERMINAL_DELIVERY }
    public sealed interface Result permits Verified, Unavailable {}
    public record Item(StationParcelReads.Binding binding, List<Blocker> blockers) {
        public Item { Objects.requireNonNull(binding); blockers=List.copyOf(blockers); }
    }
    public record Verified(CurrentDeliveryFacts.Snapshot source, List<Item> items) implements Result {
        public Verified { Objects.requireNonNull(source); items=List.copyOf(items); }
    }
    public record Unavailable(CurrentDeliveryFacts.UnavailableReason reason) implements Result {
        public Unavailable { Objects.requireNonNull(reason); }
    }

    private final DestinationDeliveryFacts physical;
    private final CurrentDeliveryFacts currentDelivery;
    public DestinationCurrentDeliveryChecks(DestinationDeliveryFacts physical, CurrentDeliveryFacts currentDelivery) {
        this.physical=Objects.requireNonNull(physical); this.currentDelivery=currentDelivery;
    }
    public <T>T list(DestinationDeliveryFacts.Access access, UUID site, UUID parcel, UUID after,
                     int limit, Function<Result,T> projection) {
        Objects.requireNonNull(access); Objects.requireNonNull(projection);
        return physical.list(access,site,parcel,after,limit,view->compose(access,site,view,projection));
    }
    public <T>T detail(DestinationDeliveryFacts.Access access, UUID site, UUID parcel,
                       Function<Result,T> projection) {
        Objects.requireNonNull(access); Objects.requireNonNull(projection);
        return physical.detail(access,site,parcel,view->compose(access,site,view,projection));
    }
    private static IllegalStateException invalid() {
        return new IllegalStateException("DESTINATION_CURRENT_DELIVERY_BINDING_INVALID");
    }
    private static boolean id(UUID value) { return value!=null&&!value.equals(new UUID(0,0)); }

    private <T>T compose(DestinationDeliveryFacts.Access nativeAccess, UUID site,
                         DestinationDeliveryFacts.View physicalView, Function<Result,T> projection) {
        Objects.requireNonNull(physicalView);
        var page=physicalView.page();
        if(page==null||!DestinationDeliveryFacts.SCHEMA.equals(page.schemaVersion())
            ||page.site()==null||!id(site)||!site.equals(page.site().id())||page.items().size()>50)throw invalid();
        var bindings=page.items().stream().map(row->new StationParcelReads.Binding(row.parcelId(),row.shipmentId())).toList();
        if(bindings.stream().anyMatch(b->!id(b.parcelId())||!id(b.shipmentId()))
            ||new HashSet<>(bindings.stream().map(StationParcelReads.Binding::parcelId).toList()).size()!=bindings.size())throw invalid();
        Runnable held=()->{
            if(!page.equals(physicalView.page()))throw invalid();
            for(var binding:bindings)physicalView.requireHeld(binding.parcelId(),binding.shipmentId());
        };
        held.run();
        if(currentDelivery==null){
            T value=projection.apply(new Unavailable(CurrentDeliveryFacts.UnavailableReason.SOURCE_UNAVAILABLE));
            held.run(); return value;
        }
        var thread=Thread.currentThread(); boolean[] live={true}, invoked={false}; Object[] resource={null};
        var issued=new DestinationDeliveryFacts.Access(){
            private void active(){if(!live[0]||Thread.currentThread()!=thread)throw invalid();}
            public UUID accountId(){active();return nativeAccess.accountId();}
            public UUID sessionId(){active();return nativeAccess.sessionId();}
            public long securityVersion(){active();return nativeAccess.securityVersion();}
            public UUID requestId(){active();return nativeAccess.requestId();}
            public void requireCurrent(Object actual){
                active(); if(actual==null||resource[0]!=null&&resource[0]!=actual)throw invalid();
                nativeAccess.requireCurrent(actual); physicalView.requireCurrent(actual);
                resource[0]=actual;
            }
        };
        try{
            T outcome=currentDelivery.read(issued,site,bindings,view->{
                if(!live[0]||Thread.currentThread()!=thread||invoked[0]||view==null||resource[0]==null)throw invalid();
                invoked[0]=true; Object actual=resource[0];
                issued.requireCurrent(actual); view.requireCurrent(actual); held.run();
                var original=view.result(); Result result;
                if(original==null)result=new Unavailable(CurrentDeliveryFacts.UnavailableReason.SOURCE_INCOMPLETE);
                else if(original instanceof CurrentDeliveryFacts.Unavailable missing)result=new Unavailable(missing.reason());
                else{
                    var snapshot=((CurrentDeliveryFacts.Available)original).snapshot();
                    // This validates both source attestations on an empty page too.
                    snapshot.requireExactRequest(site,bindings);
                    var items=new ArrayList<Item>();
                    for(var binding:bindings){
                        var decision=CurrentDeliveryPoolEligibility.evaluate(view,actual,site,bindings,binding);
                        var blockers=switch(decision.outcome()){
                            case ELIGIBLE->List.<Blocker>of();
                            case ACTIVE_ASSIGNMENT_PRESENT->List.of(Blocker.ACTIVE_ASSIGNMENT);
                            case TERMINAL_DELIVERY_PRESENT->List.of(Blocker.TERMINAL_DELIVERY);
                            case BOTH_BLOCKERS_PRESENT->List.of(Blocker.ACTIVE_ASSIGNMENT,Blocker.TERMINAL_DELIVERY);
                            case FACTS_UNAVAILABLE->throw invalid();
                        };
                        items.add(new Item(binding,blockers));
                    }
                    result=new Verified(snapshot,items);
                }
                T value=projection.apply(result);
                view.requireCurrent(actual); issued.requireCurrent(actual); held.run();
                if(!Objects.equals(original,view.result()))throw invalid();
                return value;
            });
            if(!invoked[0])throw invalid();
            issued.requireCurrent(resource[0]); held.run();
            return outcome;
        }finally{live[0]=false;}
    }
}

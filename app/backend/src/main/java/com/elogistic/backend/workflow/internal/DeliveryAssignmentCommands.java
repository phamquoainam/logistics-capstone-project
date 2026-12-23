package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** One original native transaction. Assignment is the only intended state change. */
public final class DeliveryAssignmentCommands {
    private final DeliveryAssignments assignments;
    private final DestinationDeliveryFacts physical;
    private final DestinationPhysicalChecks routing;
    private final DestinationRestrictionChecks restrictions;
    private final TerminalDeliveryFacts terminal;
    private final Optional<DeliveryAssignmentGroups> groups;
    public DeliveryAssignmentCommands(DeliveryAssignments assignments,DestinationDeliveryFacts physical,
            StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,
            DeliveryRestrictionReads.Policy policy,TerminalDeliveryFacts terminal){
        this(assignments,physical,routing,restrictions,policy,terminal,Optional.empty());
    }
    DeliveryAssignmentCommands(DeliveryAssignments assignments,DestinationDeliveryFacts physical,
            StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,
            DeliveryRestrictionReads.Policy policy,TerminalDeliveryFacts terminal,Optional<DeliveryAssignmentGroups> groups){
        this.groups=Objects.requireNonNull(groups);
        this.assignments=Objects.requireNonNull(assignments);this.physical=Objects.requireNonNull(physical);
        this.routing=new DestinationPhysicalChecks(routing);this.restrictions=new DestinationRestrictionChecks(restrictions,policy);
        this.terminal=Objects.requireNonNull(terminal);
    }
    private static DeliveryAssignments.Failure unavailable(){return new DeliveryAssignments.Failure(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE);}
    private static DeliveryAssignments.Failure conflict(){return new DeliveryAssignments.Failure(DeliveryAssignments.Code.STATE_CONFLICT);}
    public DeliveryAssignments.Result execute(DeliveryAssignments.OpsAccess nativeAccess,UUID site,UUID key,DeliveryAssignments.Command command){
        return assignments.command(nativeAccess,site,key,command,pending->{
            var replay=pending.replay();if(replay.isPresent())return replay.get();
            pending.stabilize();
            var selected=List.copyOf(pending.items());
            if(selected.isEmpty()||!site.equals(pending.siteId()))throw unavailable();
            var held=new LinkedHashMap<StationParcelReads.Binding,DestinationDeliveryFacts.View>();
            var terminalViews=new ArrayList<TerminalDeliveryFacts.View>();
            var thread=Thread.currentThread();boolean[] live={true};Object[] resource={null};
            var access=new StationParcelReads.Access(){
                public void requireCurrent(Object actual){
                    if(!live[0]||Thread.currentThread()!=thread||actual==null||resource[0]!=null&&resource[0]!=actual)throw unavailable();
                    nativeAccess.requireCurrent(actual);pending.requireCurrent(actual);held.values().forEach(view->view.requireCurrent(actual));resource[0]=actual;
                }
                public void requireHeld(StationParcelReads.Binding binding){
                    if(!live[0]||Thread.currentThread()!=thread)throw unavailable();
                    var view=held.get(binding);if(view==null)throw unavailable();view.requireHeld(binding.parcelId(),binding.shipmentId());
                }
            };
            try{
                return withPhysical(nativeAccess,site,selected,0,held,()->
                    withRouting(selected,0,held,()->withRestrictions(access,
                        groups.map(checks->checks.check(access,selected)).orElse(selected),0,()->
                        withTerminal(access,selected,0,terminalViews,()->{
                            if(resource[0]==null)throw unavailable();
                            var eligibility=new DeliveryAssignments.Eligibility(){
                                public void requireCurrent(Object actual){
                                    access.requireCurrent(actual);terminalViews.forEach(view->view.requireCurrent(actual));
                                }
                                public void requireItem(DeliveryAssignments.Item item){
                                    if(!selected.contains(item))throw unavailable();
                                    access.requireHeld(item.binding());
                                    requirePhysical(item,held.get(item.binding()));
                                }
                            };
                            eligibility.requireCurrent(resource[0]);
                            return pending.commit(eligibility);
                        }))));
            }finally{live[0]=false;}
        });
    }
    private <T>T withPhysical(DeliveryAssignments.OpsAccess access,UUID site,List<DeliveryAssignments.Item> items,int index,
            Map<StationParcelReads.Binding,DestinationDeliveryFacts.View> held,Supplier<T> work){
        if(index==items.size())return work.get();
        var item=items.get(index);var binding=item.binding();
        return physical.detail(access,site,binding.parcelId(),view->{
            if(view==null)throw unavailable();view.requireHeld(binding.parcelId(),binding.shipmentId());requirePhysical(item,view);
            var station=view.page().site();
            if(station==null||!site.equals(station.id())||held.containsKey(binding)
                ||!held.isEmpty()&&!station.equals(held.values().iterator().next().page().site()))throw unavailable();
            held.put(binding,view);
            try{return withPhysical(access,site,items,index+1,held,work);}
            finally{held.remove(binding);}
        });
    }
    private static void requirePhysical(DeliveryAssignments.Item item,DestinationDeliveryFacts.View view){
        var rows=view.page().items();
        if(rows.size()!=1||!item.binding().parcelId().equals(rows.getFirst().parcelId())
            ||!item.binding().shipmentId().equals(rows.getFirst().shipmentId()))throw unavailable();
        if(rows.getFirst().custodyVersion()!=item.custodyVersion())throw new DeliveryAssignments.Failure(DeliveryAssignments.Code.PRECONDITION_STALE);
    }
    private <T>T withRouting(List<DeliveryAssignments.Item> items,int index,Map<StationParcelReads.Binding,DestinationDeliveryFacts.View> held,Supplier<T> work){
        if(index==items.size())return work.get();var binding=items.get(index).binding();
        return routing.read(held.get(binding),binding,result->{
            if(!(result instanceof DestinationPhysicalChecks.Verified verified))throw unavailable();
            if(!verified.blockers().isEmpty())throw conflict();
            return withRouting(items,index+1,held,work);
        });
    }
    private <T>T withRestrictions(StationParcelReads.Access access,List<DeliveryAssignments.Item> items,int index,Supplier<T> work){
        if(index==items.size())return work.get();
        return restrictions.read(access,items.get(index).binding(),result->{
            if(!(result instanceof DestinationRestrictionChecks.Verified verified))throw unavailable();
            if(!verified.blockers().isEmpty())throw conflict();
            return withRestrictions(access,items,index+1,work);
        });
    }
    private <T>T withTerminal(StationParcelReads.Access access,List<DeliveryAssignments.Item> items,int index,
            List<TerminalDeliveryFacts.View> views,Supplier<T> work){
        if(index==items.size())return work.get();
        var batch=items.subList(index,Math.min(index+50,items.size())).stream().map(DeliveryAssignments.Item::binding).toList();
        return terminal.read(access,batch,view->{
            if(view==null)throw unavailable();
            if(!(view.result() instanceof TerminalDeliveryFacts.Available available))throw unavailable();
            available.snapshot().requireExactRequest(batch);
            if(available.snapshot().items().stream().anyMatch(fact->fact.state()!=TerminalDeliveryFacts.State.NONE))throw conflict();
            views.add(view);try{return withTerminal(access,items,index+batch.size(),views,work);}
            finally{views.removeLast();}
        });
    }
}

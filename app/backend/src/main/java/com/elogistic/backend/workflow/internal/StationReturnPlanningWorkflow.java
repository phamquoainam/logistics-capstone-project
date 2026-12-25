package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Return composition over existing planners. Domain results are internal; HTTP must project them without command keys. */
public final class StationReturnPlanningWorkflow {
    public record Selection(Revision action,UUID shipment) {
        public Selection {
            if(action==null || action.version()!=2 || shipment==null || shipment.equals(new UUID(0,0)))throw unavailable();
        }
    }
    public record Workspace(Selection selected,String stationCode,List<StationSorting.Facts> facts,
            List<StationSorting.LegState> sorting,StationManifest.Page manifests,StationManifest.View manifest,
            LinehaulPlanning.Trip trip,LinehaulPlanning.Drivers drivers) {
        public Workspace {facts=List.copyOf(facts);sorting=List.copyOf(sorting);}
    }
    private record Context(CurrentReturnEvidence.PlanningAccess actor,ReturnRoutingReads.Selection selected,
            List<StationSorting.Facts> facts,String stationCode) {}
    private final DataSource source;
    private final OperationalStaffAdmission operations;
    private final ReturnHandoverReads.Approval approvals;
    private final ReturnRoutingReads.Services services;
    private final StationInventory inventory;
    private final StationParcelReads parcels;
    private final OperationsCoverageReads coverage;
    private final StationNetworkRoutes network;
    private final StationSorting sorting;
    private final StationManifest manifests;
    private final LinehaulPlanning planning;
    private final BiFunction<LinehaulHandover.OpsAccess,UUID,StationHandbackReads> receipts;

    public StationReturnPlanningWorkflow(DataSource source,OperationalStaffAdmission operations,
            ReturnHandoverReads.Approval approvals,ReturnRoutingReads.Services services,StationInventory inventory,
            StationParcelReads parcels,OperationsCoverageReads coverage,StationNetworkRoutes network,StationSorting sorting,
            StationManifest manifests,LinehaulPlanning planning,
            BiFunction<LinehaulHandover.OpsAccess,UUID,StationHandbackReads> receipts) {
        this.source=Objects.requireNonNull(source);this.operations=Objects.requireNonNull(operations);
        this.approvals=Objects.requireNonNull(approvals);this.services=Objects.requireNonNull(services);
        this.inventory=Objects.requireNonNull(inventory);this.parcels=Objects.requireNonNull(parcels);
        this.coverage=Objects.requireNonNull(coverage);this.network=Objects.requireNonNull(network);
        this.sorting=Objects.requireNonNull(sorting);this.manifests=Objects.requireNonNull(manifests);
        this.planning=Objects.requireNonNull(planning);this.receipts=Objects.requireNonNull(receipts);
    }

    public Workspace current(StaffRequestContext.Request request,UUID site,Selection selected,UUID manifestId,UUID afterManifest) {
        return within(request,site,selected,c->{
            var states=c.facts().stream().map(f->sorting.currentLeg(c.actor(),site,f.parcelId())).toList();
            var route=c.facts().getFirst().route();
            var page=manifests.list(c.actor(),site,null,null,route.linkId(),route.destinationSiteId(),afterManifest,50);
            StationManifest.View chosen=manifestId==null?null:manifests.detail(c.actor(),site,manifestId);
            LinehaulPlanning.Trip trip=null;LinehaulPlanning.Drivers drivers=null;
            if(chosen!=null) {
                requireManifest(c,chosen.manifest());
                if("SEALED".equals(chosen.manifest().state())) {
                    UUID cursor=null;
                    do {
                        var trips=planning.list(c.actor(),site,null,null,cursor,50);
                        for(var item:trips.items())if(item.manifestId().equals(manifestId)) {
                            if(trip!=null)throw unavailable();trip=planning.detail(c.actor(),site,item.id());requireTrip(c,trip);
                        }
                        cursor=trips.nextAfter();
                    }while(cursor!=null);
                    if(trip==null)drivers=planning.drivers(c.actor(),site,manifestId,null,50);
                }
            }
            return new Workspace(selected,c.stationCode(),c.facts(),states,page,chosen,trip,drivers);
        });
    }
    public StationSorting.Result sort(StaffRequestContext.Request request,UUID site,Selection selected,UUID key,StationSorting.Command command) {
        return within(request,site,selected,c->{
            var fact=c.facts().stream().filter(f->f.parcelId().equals(command.parcelId())).findFirst().orElseThrow(StationReturnPlanningWorkflow::unavailable);
            return sorting.confirm(c.actor(),site,key,command,()->fact);
        });
    }
    public StationSorting.Result sortReceipt(StaffRequestContext.Request request,UUID site,Selection selected,UUID key,StationSorting.Command command) {
        return within(request,site,selected,c->{
            var saved=sorting.recover(c.actor(),site,key);var decision=saved.decision();
            if(!decision.parcelId().equals(command.parcelId()) || decision.version()!=command.expectedDecisionVersion()+1
                    || decision.handlingVersion()!=command.handlingVersion() || !reference(decision.route()).equals(command.route())
                    || !Objects.equals(decision.reason(),command.reason()))throw unavailable();
            return saved;
        });
    }
    public StationManifest.Result manifest(StaffRequestContext.Request request,UUID site,Selection selected,UUID key,
            String operation,StationManifest.Command command) {
        if(!Set.of("CREATE","SEAL").contains(operation))throw unavailable();
        return within(request,site,selected,c->{
            requireItems(c,command.items().stream().map(StationManifest.Selection::parcelId).toList());
            if(command.manifestId()!=null)requireManifest(c,manifests.detail(c.actor(),site,command.manifestId()).manifest());
            var first=c.facts().getFirst();
            return manifests.command(c.actor(),site,key,operation,command,
                    ()->new StationManifest.Facts(first.route(),first.coverage(),c.facts()));
        });
    }
    public StationManifest.Result manifestReceipt(StaffRequestContext.Request request,UUID site,Selection selected,UUID key,
            String operation,StationManifest.Command command) {
        if(!Set.of("CREATE","SEAL").contains(operation))throw unavailable();
        return within(request,site,selected,c->{
            var saved=manifests.recover(c.actor(),site,key);var value=saved.manifest();requireManifest(c,value);
            var actual=value.items().stream().map(i->new StationManifest.Selection(i.parcelId(),i.decisionId(),i.decisionVersion(),i.handlingVersion())).toList();
            if(!("MANIFEST_"+operation).equals(saved.receipt().operation()) || value.version()!=command.expectedVersion()+1
                    || command.manifestId()!=null && !command.manifestId().equals(value.id())
                    || !reference(value.route()).equals(command.route()) || !new HashSet<>(actual).equals(new HashSet<>(command.items()))
                    || actual.size()!=command.items().size())throw unavailable();
            return saved;
        });
    }
    public LinehaulPlanning.Result trip(StaffRequestContext.Request request,UUID site,Selection selected,UUID key,LinehaulPlanning.Command command) {
        if(command.tripId()!=null || command.expectedVersion()!=0)throw unavailable();
        return within(request,site,selected,c->{
            requireManifest(c,manifests.detail(c.actor(),site,command.manifestId()).manifest());
            return planning.command(c.actor(),site,key,"CREATE",command,route->{
                var first=c.facts().getFirst();if(!route.equals(first.route()))throw unavailable();return first.coverage();
            });
        });
    }
    public LinehaulPlanning.Result tripReceipt(StaffRequestContext.Request request,UUID site,Selection selected,UUID key,LinehaulPlanning.Command command) {
        if(command.tripId()!=null || command.expectedVersion()!=0)throw unavailable();
        return within(request,site,selected,c->{
            var saved=planning.recover(c.actor(),site,key);var trip=saved.trip();requireTrip(c,trip);
            if(!command.manifestId().equals(trip.manifestId()) || command.manifestVersion()!=trip.manifestVersion()
                    || !command.sealId().equals(trip.seal().id()) || !command.driverId().equals(trip.assignment().driverId())
                    || trip.version()!=1)throw unavailable();
            return saved;
        });
    }
    private <T>T within(StaffRequestContext.Request request,UUID site,Selection expected,Function<Context,T> work) {
        Objects.requireNonNull(expected);Objects.requireNonNull(site);
        return operations.execute(request.encodedAccess(),request.requestId(),admitted->inventory.read(new StationInventory.Access() {
            public UUID accountId(){operations.requireCurrent(admitted);return admitted.actor().accountId();}
            public void requireCurrent(Object resource){operations.requireCurrent(admitted,resource);}
        },site,held->{
            Object resource=TransactionSynchronizationManager.getResource(source);if(resource==null)throw unavailable();
            var approved=approvals.approved(resource,expected.action(),expected.shipment());
            if(!expected.action().equals(approved.authorization()) || !expected.shipment().equals(approved.booking().shipmentId()))throw unavailable();
            var selected=new ReturnRoutingReads.Selection(approved.authorization(),expected.shipment(),approved.parcels());
            var physical=new StationSorting.Access() {
                public UUID accountId(){operations.requireCurrent(admitted);return admitted.actor().accountId();}
                public UUID sessionId(){operations.requireCurrent(admitted);return admitted.sessionId();}
                public long securityVersion(){operations.requireCurrent(admitted);return admitted.actor().securityVersion();}
                public UUID requestId(){operations.requireCurrent(admitted);return admitted.requestId();}
                public void requireCurrent(Object actual){operations.requireCurrent(admitted,actual);held.requireCurrent(actual);}
                public void requireHeld(UUID parcel,UUID shipment){held.requireHeld(parcel,shipment);}
            };
            var station=receipts.apply(LinehaulHandoverWorkflow.opsAccess(operations,admitted),site);
            var scope=new ReturnRoutingReads.Access() {
                public void requireCurrent(Object actual,ReturnRoutingReads.Selection value){
                    if(actual!=resource || !selected.equals(value))throw unavailable();physical.requireCurrent(actual);
                }
                public UUID plannerId(Object actual,ReturnRoutingReads.Selection value){requireCurrent(actual,value);return physical.accountId();}
                public void requirePlanning(Object actual,ReturnRoutingReads.Route route,List<ReturnRoutingReads.Handback> proof){
                    requireCurrent(actual,route.selection());station.requireReturnPlanning(actual,new StationSorting.ReturnPlan(selected,proof));
                }
            };
            return CurrentReturnEvidence.plan(resource,selected,scope,physical,services,(booked,actor)->{
                var first=held.find(selected.parcels().getFirst().parcelId()).orElseThrow(StationReturnPlanningWorkflow::unavailable);
                var access=new StationParcelReads.Access() {
                    public void requireCurrent(Object actual){actor.requireCurrent(actual);}
                    public void requireHeld(StationParcelReads.Binding binding){actor.requireHeld(binding.parcelId(),binding.shipmentId());}
                };
                var rows=parcels.get(access,selected.parcels());
                requireItems(selected,rows.stream().map(StationParcelReads.Parcel::parcelId).toList());
                var facts=rows.stream().map(p->CurrentReturnEvidence.reverseLeg(resource,booked,actor,site,first.stationCode(),p,coverage,network)).toList();
                if(facts.isEmpty() || facts.stream().anyMatch(f->!facts.getFirst().route().equals(f.route()) || !facts.getFirst().coverage().equals(f.coverage())))throw unavailable();
                return work.apply(new Context(actor,selected,facts,first.stationCode()));
            });
        }));
    }
    private static void requireItems(Context context,List<UUID> actual){requireItems(context.selected(),actual);}
    private static void requireItems(ReturnRoutingReads.Selection selected,List<UUID> actual) {
        var expected=selected.parcels().stream().map(StationParcelReads.Binding::parcelId).collect(java.util.stream.Collectors.toSet());
        if(actual.size()!=expected.size() || !expected.equals(new HashSet<>(actual)))throw unavailable();
    }
    private static void requireManifest(Context context,StationManifest.Snapshot manifest) {
        requireItems(context,manifest.items().stream().map(StationManifest.Item::parcelId).toList());
        if(!context.facts().getFirst().route().equals(manifest.route())
                || manifest.items().stream().anyMatch(i->!context.selected().shipmentId().equals(i.shipmentId())))throw unavailable();
    }
    private static void requireTrip(Context context,LinehaulPlanning.Trip trip) {
        requireItems(context,trip.items().stream().map(LinehaulPlanning.Item::parcelId).toList());
        if(!context.facts().getFirst().route().equals(trip.route())
                || trip.items().stream().anyMatch(i->!context.selected().shipmentId().equals(i.shipmentId())))throw unavailable();
    }
    private static StationSorting.RouteReference reference(StationNetworkRoutes.Route route) {
        return new StationSorting.RouteReference(route.destinationSiteId(),route.linkId(),route.linkVersion(),route.originSiteVersion(),route.destinationSiteVersion());
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("RETURN_PLANNING_UNAVAILABLE");}
}

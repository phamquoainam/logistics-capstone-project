package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.StationInventory;
import com.elogistic.backend.dispatch.api.StationNetworkRoutes;
import com.elogistic.backend.dispatch.api.StationSorting;
import com.elogistic.backend.dispatch.api.StationManifest;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import java.util.*;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import static com.elogistic.backend.dispatch.api.StationSorting.Code.*;

/** Coordinate genuine owning public ports in the original issued physical OPS transaction. */
@Component @Profile("customer & identity")
public final class StationSortingWorkflow {
    public record Item(UUID parcelId,UUID shipmentId,String barcode,UUID siteId,String stationCode,
                       long handlingVersion,StationNetworkRoutes.Route proposedRoute,
                       StationSorting.Decision currentDecision,String readiness,boolean canWrite) {}
    public record Page(UUID siteId,List<Item> items,long total,UUID nextAfter) {
        public Page {items=List.copyOf(items);}
    }
    public record LegItem(Item item,long expectedDecisionVersion) {}
    public record LegPage(UUID siteId,List<LegItem> items,long total,UUID nextAfter){public LegPage{items=List.copyOf(items);}}
    private record Resolved(StationInventory.Held held,StationParcelReads.Parcel parcel,StationSorting.Facts facts,boolean laterLeg) {}
    private final OperationalStaffAdmission admission;
    private final StationInventory inventory;
    private final StationParcelReads parcels;
    private final ObjectProvider<StationParcelRoutingReads> routing;
    private final OperationsCoverageReads coverage;
    private final StationNetworkRoutes network;
    private final StationSorting sorting;
    public StationSortingWorkflow(OperationalStaffAdmission admission,StationInventory inventory,StationParcelReads parcels,
        ObjectProvider<StationParcelRoutingReads> routing,OperationsCoverageReads coverage,StationNetworkRoutes network,StationSorting sorting) {
        this.admission=admission;this.inventory=inventory;this.parcels=parcels;this.routing=routing;
        this.coverage=coverage;this.network=network;this.sorting=sorting;
    }
    private static StationSorting.Failure fail(StationSorting.Code code){return new StationSorting.Failure(code);}
    private <T>T within(OperationalStaffAdmission.Context context,UUID site,Function<StationInventory.View,T> action) {
        return inventory.read(new StationInventory.Access(){
            public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
            public void requireCurrent(Object resource){admission.requireCurrent(context,resource);}
        },site,action);
    }
    private static StationParcelReads.Access projection(StationInventory.View view) {
        return new StationParcelReads.Access(){
            public void requireCurrent(Object resource){view.requireCurrent(resource);}
            public void requireHeld(StationParcelReads.Binding binding){view.requireHeld(binding.parcelId(),binding.shipmentId());}
        };
    }
    private StationSorting.Access access(OperationalStaffAdmission.Context context,StationInventory.View view) {
        return new StationSorting.Access(){
            public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
            public UUID sessionId(){admission.requireCurrent(context);return context.sessionId();}
            public long securityVersion(){admission.requireCurrent(context);return context.actor().securityVersion();}
            public UUID requestId(){admission.requireCurrent(context);return context.requestId();}
            public void requireCurrent(Object resource){admission.requireCurrent(context,resource);view.requireCurrent(resource);}
            public void requireHeld(UUID parcel,UUID shipment){view.requireHeld(parcel,shipment);}
        };
    }
    private Resolved resolve(StationInventory.View view,UUID site,UUID parcelId){return resolve(view,site,parcelId,false);}
    private Resolved resolve(StationInventory.View view,UUID site,UUID parcelId,boolean leg) {
        StationInventory.Held held=view.find(parcelId).orElseThrow(()->fail(RESOURCE_NOT_FOUND));
        var binding=new StationParcelReads.Binding(parcelId,held.shipmentId());
        var rows=parcels.get(projection(view),List.of(binding));
        if(rows==null||rows.size()!=1)throw fail(SORTING_UNAVAILABLE);
        var parcel=rows.getFirst();
        if(!parcelId.equals(parcel.parcelId())||!held.shipmentId().equals(parcel.shipmentId())
            ||!"AT_STATION".equals(parcel.parcelState())||!"AT_STATION".equals(parcel.handlingState())||parcel.handlingVersion()!=1)throw fail(SORTING_UNAVAILABLE);
        var producer=routing.getIfAvailable();if(producer==null)throw fail(SORTING_UNAVAILABLE);
        var booked=producer.get(projection(view),binding);
        if(booked==null||!parcelId.equals(booked.parcelId())||!held.shipmentId().equals(booked.shipmentId())
            ||booked.handlingVersion()!=parcel.handlingVersion())throw fail(SORTING_UNAVAILABLE);
        boolean later=!held.stationCode().equals(booked.dropOffCode());
        if(later&&!leg)throw fail(SORTING_UNAVAILABLE);
        var networkAccess=new StationNetworkRoutes.Access(){
            public void requireCurrent(Object resource){view.requireCurrent(resource);}
            public void requireHeld(UUID p,UUID shipment,UUID origin){if(!site.equals(origin))throw fail(ROUTE_STALE);view.requireHeld(p,shipment);}
        };
        StationNetworkRoutes.Route route;OperationsCoverageReads.Validity validity;
        if(later){
            var original=new OperationsCoverageReads.BookedService(booked.datasetVersion(),booked.serviceCode(),booked.originCode(),booked.destinationCode());
            var published=coverage.resolveBookedService(view::requireCurrent,original);
            if(published==null||!original.equals(published.booked()))throw fail(SORTING_UNAVAILABLE);
            route=network.next(networkAccess,new StationNetworkRoutes.BookedLeg(parcelId,held.shipmentId(),site,
                booked.datasetVersion(),booked.serviceCode(),booked.originCode(),booked.destinationCode(),booked.dropOffCode()));
            validity=published.validity();
        }else{
        var resolution=coverage.resolve(view::requireCurrent,booked.originCode(),booked.destinationCode(),booked.serviceCode());
        if(resolution==null||resolution.availability()==null)throw fail(SORTING_UNAVAILABLE);
        var current=resolution.availability();
        if(current==null||!current.available())throw fail(ROUTE_UNAVAILABLE);
        if(!site.equals(current.originSiteId())||!booked.serviceCode().equals(current.serviceCode()))throw fail(ROUTE_STALE);
        var candidate=new StationNetworkRoutes.Candidate(parcelId,held.shipmentId(),site,current.destinationSiteId(),
            current.linkId(),current.linkVersion(),current.datasetVersion(),booked.serviceCode(),booked.originCode(),booked.destinationCode(),booked.dropOffCode());
        route=network.validate(networkAccess,candidate);
        validity=resolution.validity();
        }
        if(validity==null||validity.coverageId()==null||validity.coverageId().equals(new UUID(0,0))||validity.publishedVersion()!=2
            ||validity.effectiveFrom()==null||validity.effectiveTo()!=null&&!validity.effectiveTo().isAfter(validity.effectiveFrom()))throw fail(SORTING_UNAVAILABLE);
        var window=new StationSorting.CoverageWindow(validity.coverageId(),validity.publishedVersion(),validity.effectiveFrom(),validity.effectiveTo());
        return new Resolved(held,parcel,new StationSorting.Facts(parcelId,held.shipmentId(),booked.handlingVersion(),booked.datasetVersion(),booked.dropOffCode(),route,window),later);
    }
    private Item item(OperationalStaffAdmission.Context context,StationInventory.View view,UUID site,UUID parcel) {
        Resolved source=resolve(view,site,parcel);StationSorting.State state=sorting.current(access(context,view),site,parcel);
        return item(source,site,parcel,state.decision(),state.allocated(),state.canWrite());
    }
    private static Item item(Resolved source,UUID site,UUID parcel,StationSorting.Decision decision,boolean allocated,boolean canWrite){
        boolean same=decision!=null&&decision.handlingVersion()==source.facts().handlingVersion()
            &&decision.bookingDatasetVersion().equals(source.facts().bookingDatasetVersion())
            &&decision.dropOffCode().equals(source.facts().dropOffCode())&&decision.route().equals(source.facts().route());
        String readiness=allocated?"ALLOCATED":decision==null?"UNSORTED":same?"READY":"STALE";
        return new Item(parcel,source.held().shipmentId(),source.parcel().barcode(),site,source.held().stationCode(),
            source.parcel().handlingVersion(),source.facts().route(),decision,readiness,canWrite);
    }
    private LegItem legItem(OperationalStaffAdmission.Context context,StationInventory.View view,UUID site,UUID parcel){
        var source=resolve(view,site,parcel,true);var state=sorting.currentLeg(access(context,view),site,parcel);
        return new LegItem(item(source,site,parcel,state.decision(),state.allocated(),state.canWrite()),state.expectedDecisionVersion());
    }
    public LegItem detailLeg(OperationalStaffAdmission.Context context,UUID site,UUID parcel){return within(context,site,view->legItem(context,view,site,parcel));}
    public LegPage listLeg(OperationalStaffAdmission.Context context,UUID site,String barcode,UUID after,int limit){
        return within(context,site,view->{
            UUID exact=null;
            if(barcode!=null){
                Optional<StationParcelReads.Binding> found;
                try{found=parcels.resolve(projection(view),barcode);}
                catch(StationInventory.Failure denied){if(denied.code()!=StationInventory.Code.RESOURCE_NOT_FOUND)throw denied;return new LegPage(site,List.of(),0,null);}
                if(found.isEmpty())return new LegPage(site,List.of(),0,null);exact=found.get().parcelId();
            }
            var page=view.list(exact,after,limit);
            return new LegPage(site,page.items().stream().map(h->legItem(context,view,site,h.parcelId())).toList(),page.total(),page.nextAfter());
        });
    }
    public StationSorting.Result confirmLeg(OperationalStaffAdmission.Context context,UUID site,UUID key,StationSorting.Command command){
        return within(context,site,view->{var result=sorting.confirm(access(context,view),site,key,command,()->resolve(view,site,command.parcelId(),true).facts());
            admission.meaningfulAction(context);return result;});
    }
    public Page list(OperationalStaffAdmission.Context context,UUID site,String barcode,UUID after,int limit) {
        return within(context,site,view->{
            UUID exact=null;
            if(barcode!=null){
                Optional<StationParcelReads.Binding> found;
                try{found=parcels.resolve(projection(view),barcode);}
                catch(StationInventory.Failure denied){if(denied.code()!=StationInventory.Code.RESOURCE_NOT_FOUND)throw denied;return new Page(site,List.of(),0,null);}
                if(found.isEmpty())return new Page(site,List.of(),0,null);exact=found.get().parcelId();
            }
            var page=view.list(exact,after,limit);
            return new Page(site,page.items().stream().map(h->item(context,view,site,h.parcelId())).toList(),page.total(),page.nextAfter());
        });
    }
    public Item detail(OperationalStaffAdmission.Context context,UUID site,UUID parcel) {
        return within(context,site,view->item(context,view,site,parcel));
    }
    public StationSorting.History history(OperationalStaffAdmission.Context context,UUID site,UUID parcel,Long before,int limit) {
        return within(context,site,view->sorting.history(access(context,view),site,parcel,before,limit));
    }
    public StationSorting.Result confirm(OperationalStaffAdmission.Context context,UUID site,UUID key,StationSorting.Command command) {
        return within(context,site,view->{
            var result=sorting.confirm(access(context,view),site,key,command,()->resolve(view,site,command.parcelId()).facts());
            admission.meaningfulAction(context);return result;
        });
    }
    public StationSorting.Result recover(OperationalStaffAdmission.Context context,UUID site,UUID key) {
        return within(context,site,view->sorting.recover(access(context,view),site,key));
    }
    record ManifestFact(StationSorting.Facts facts,String barcode) {}
    StationSorting.CoverageWindow currentLegCoverage(OperationalStaffAdmission.Context context,StationInventory.View view,UUID site,
        StationNetworkRoutes.Route route,List<StationParcelReads.Binding> bindings){
        if(bindings==null||bindings.isEmpty()||bindings.size()>200||new HashSet<>(bindings).size()!=bindings.size())throw fail(SORTING_UNAVAILABLE);
        StationSorting.CoverageWindow result=null;
        for(var binding:bindings){var resolved=resolve(view,site,binding.parcelId(),true);
            if(!binding.shipmentId().equals(resolved.facts().shipmentId())||!route.equals(resolved.facts().route()))throw fail(ROUTE_STALE);
            if(result!=null&&!result.equals(resolved.facts().coverage()))throw fail(ROUTE_STALE);result=resolved.facts().coverage();
        }return result;
    }
    /** Whole immutable booked service only. Dispatch separately validates the
     * actual approved physical leg; no replacement quote, route or approval is created. */
    StationSorting.CoverageWindow bookedServiceCoverage(StationInventory.View view,List<StationParcelReads.Binding> bindings){
        if(bindings==null||bindings.isEmpty()||bindings.size()>200||new HashSet<>(bindings).size()!=bindings.size())throw fail(SORTING_UNAVAILABLE);
        var source=routing.getIfAvailable();if(source==null)throw fail(SORTING_UNAVAILABLE);
        StationSorting.CoverageWindow combined=null;
        for(var binding:bindings){
            view.requireHeld(binding.parcelId(),binding.shipmentId());var booked=source.get(projection(view),binding);
            if(booked==null||!binding.parcelId().equals(booked.parcelId())||!binding.shipmentId().equals(booked.shipmentId()))throw fail(SORTING_UNAVAILABLE);
            var original=new OperationsCoverageReads.BookedService(booked.datasetVersion(),booked.serviceCode(),booked.originCode(),booked.destinationCode());
            var published=coverage.resolveBookedService(view::requireCurrent,original);
            if(published==null||!original.equals(published.booked()))throw fail(SORTING_UNAVAILABLE);
            var validity=published.validity();
            if(validity==null||validity.coverageId()==null||validity.coverageId().equals(new UUID(0,0))||validity.publishedVersion()!=2
                ||validity.effectiveFrom()==null||validity.effectiveTo()!=null&&!validity.effectiveTo().isAfter(validity.effectiveFrom()))throw fail(SORTING_UNAVAILABLE);
            var window=new StationSorting.CoverageWindow(validity.coverageId(),validity.publishedVersion(),validity.effectiveFrom(),validity.effectiveTo());
            if(combined!=null&&!combined.equals(window))throw fail(ROUTE_STALE);combined=window;
        }return combined;
    }

    /** An empty Draft has no selected bindings yet. Resolve its window from an
     * actual currently-held booking on this exact registered physical route. */
    StationSorting.CoverageWindow currentLegCoverage(OperationalStaffAdmission.Context context,StationInventory.View view,UUID site,StationNetworkRoutes.Route route){
        UUID after=null;
        do{var page=view.list(null,after,100);
            for(var held:page.items()){var resolved=resolve(view,site,held.parcelId(),true);
                if(route.equals(resolved.facts().route()))return resolved.facts().coverage();}
            after=page.nextAfter();
        }while(after!=null);
        throw fail(ROUTE_UNAVAILABLE);
    }
    /** Reuse the same owner resolution inside the consumer's genuine issued Inventory View. */
    ManifestFact manifestFact(OperationalStaffAdmission.Context context,StationInventory.View view,UUID site,
        StationManifest.Selection expected,StationNetworkRoutes.Route route) {
        var resolved=resolve(view,site,expected.parcelId(),true);
        var decision=resolved.laterLeg()?sorting.currentLeg(access(context,view),site,expected.parcelId()).decision():sorting.current(access(context,view),site,expected.parcelId()).decision();
        if(decision==null||!expected.decisionId().equals(decision.id())||expected.decisionVersion()!=decision.version()
            ||expected.handlingVersion()!=resolved.facts().handlingVersion())throw fail(PRECONDITION_STALE);
        if(!route.equals(resolved.facts().route())||!route.equals(decision.route()))throw fail(ROUTE_STALE);
        return new ManifestFact(resolved.facts(),resolved.parcel().barcode());
    }
}

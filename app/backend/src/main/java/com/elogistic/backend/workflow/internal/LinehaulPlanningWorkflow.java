package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads;
import java.util.*;
import java.util.function.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Compose owning ports on the admitted native connection; never source cargo/proof from a request body. */
@Component @Profile("customer & identity")
public final class LinehaulPlanningWorkflow {
    private final OperationalStaffAdmission ops;private final CourierAdmission couriers;private final StationInventory inventory;
    private final LinehaulPlanning trips;private final StationParcelReads parcels;private final OperationsCoverageReads coverage;
    private final boolean courierLabelsEnabled;
    private final org.springframework.beans.factory.ObjectProvider<StationManifestWorkflow> manifestWorkflow;
    private final Optional<ReturnHandoverReads.Approval> returns;
    public LinehaulPlanningWorkflow(OperationalStaffAdmission ops,CourierAdmission couriers,StationInventory inventory,
        LinehaulPlanning trips,StationParcelReads parcels,OperationsCoverageReads coverage){
        this(ops,couriers,inventory,trips,parcels,coverage,false);
    }
    public LinehaulPlanningWorkflow(OperationalStaffAdmission ops,CourierAdmission couriers,StationInventory inventory,
        LinehaulPlanning trips,StationParcelReads parcels,OperationsCoverageReads coverage,
        @org.springframework.beans.factory.annotation.Value("${shipping.pilot.linehaul-courier-labels-enabled:false}") boolean courierLabelsEnabled){
        this(ops,couriers,inventory,trips,parcels,coverage,courierLabelsEnabled,null);
    }
    public LinehaulPlanningWorkflow(OperationalStaffAdmission ops,CourierAdmission couriers,StationInventory inventory,
        LinehaulPlanning trips,StationParcelReads parcels,OperationsCoverageReads coverage,
        boolean courierLabelsEnabled,org.springframework.beans.factory.ObjectProvider<StationManifestWorkflow> manifestWorkflow){
        this(ops,couriers,inventory,trips,parcels,coverage,courierLabelsEnabled,manifestWorkflow,Optional.empty());
    }
    @org.springframework.beans.factory.annotation.Autowired
    public LinehaulPlanningWorkflow(OperationalStaffAdmission ops,CourierAdmission couriers,StationInventory inventory,
        LinehaulPlanning trips,StationParcelReads parcels,OperationsCoverageReads coverage,
        @org.springframework.beans.factory.annotation.Value("${shipping.pilot.linehaul-courier-labels-enabled:false}") boolean courierLabelsEnabled,
        org.springframework.beans.factory.ObjectProvider<StationManifestWorkflow> manifestWorkflow,
        Optional<ReturnHandoverReads.Approval> returns){
        this.returns=returns;
        this.ops=ops;this.couriers=couriers;this.inventory=inventory;this.trips=trips;this.parcels=parcels;this.coverage=coverage;
        this.courierLabelsEnabled=courierLabelsEnabled;
        this.manifestWorkflow=manifestWorkflow;
    }
    private static LinehaulPlanning.Failure fail(LinehaulPlanning.Code code){return new LinehaulPlanning.Failure(code);}
    private <T>T within(OperationalStaffAdmission.Context context,UUID site,BiFunction<LinehaulPlanning.OpsAccess,StationInventory.View,T> work){
        return inventory.read(new StationInventory.Access(){
            public UUID accountId(){ops.requireCurrent(context);return context.actor().accountId();}
            public void requireCurrent(Object resource){ops.requireCurrent(context,resource);}
        },site,view->work.apply(new LinehaulPlanning.OpsAccess(){
            public UUID accountId(){ops.requireCurrent(context);return context.actor().accountId();}
            public UUID sessionId(){ops.requireCurrent(context);return context.sessionId();}
            public long securityVersion(){ops.requireCurrent(context);return context.actor().securityVersion();}
            public UUID requestId(){ops.requireCurrent(context);return context.requestId();}
            public void requireCurrent(Object resource){ops.requireCurrent(context,resource);view.requireCurrent(resource);}
            public void requireHeld(UUID parcel,UUID shipment){view.requireHeld(parcel,shipment);}
        },view));
    }
    public LinehaulPlanning.Page list(OperationalStaffAdmission.Context c,UUID site,String code,UUID driver,UUID after,int limit){return within(c,site,(a,v)->trips.list(a,site,code,driver,after,limit));}
    public LinehaulPlanning.EligiblePage eligible(OperationalStaffAdmission.Context c,UUID site,UUID after,int limit){return within(c,site,(a,v)->trips.eligible(a,site,after,limit));}
    public LinehaulPlanning.Drivers drivers(OperationalStaffAdmission.Context c,UUID site,UUID manifest,UUID after,int limit){return within(c,site,(a,v)->trips.drivers(a,site,manifest,after,limit));}
    private LinehaulPlanning.Trip labelled(LinehaulPlanning.Trip trip,Consumer<Object> current,BiConsumer<UUID,UUID> held){
        var access=new StationParcelReads.Access(){
            public void requireCurrent(Object resource){current.accept(resource);}
            public void requireHeld(StationParcelReads.Binding binding){held.accept(binding.parcelId(),binding.shipmentId());}
        };
        var labels=new ArrayList<LinehaulPlanning.Item>();
        for(int start=0;start<trip.items().size();start+=100){
            var refs=trip.items().subList(start,Math.min(start+100,trip.items().size())).stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
            var rows=parcels.get(access,refs);if(rows==null||rows.size()!=refs.size())throw fail(TRANSFER_UNAVAILABLE);
            for(int n=0;n<refs.size();n++){var ref=refs.get(n);var row=rows.get(n);
                if(row==null||!ref.parcelId().equals(row.parcelId())||!ref.shipmentId().equals(row.shipmentId())||row.handlingVersion()!=1
                    ||!"AT_STATION".equals(row.handlingState())||!"AT_STATION".equals(row.parcelState())
                    ||!Objects.equals(row.barcode(),"AP-P-"+row.parcelId().toString().replace("-","")))throw fail(TRANSFER_UNAVAILABLE);
                labels.add(new LinehaulPlanning.Item(row.parcelId(),row.shipmentId(),row.barcode()));
            }
        }
        return trip.labels(labels);
    }
    public LinehaulPlanning.Trip detail(OperationalStaffAdmission.Context c,UUID site,UUID id){return within(c,site,(a,v)->labelled(trips.detail(a,site,id),a::requireCurrent,a::requireHeld));}
    private StationSorting.CoverageWindow currentCoverage(StationInventory.View view,StationNetworkRoutes.Route route){
        return currentCoverage(view::requireCurrent,route);
    }
    StationSorting.CoverageWindow currentCoverage(Consumer<Object> current,StationNetworkRoutes.Route route){
        var result=coverage.resolve(current::accept,route.originAreaCode(),route.destinationAreaCode(),route.serviceCode());
        if(result==null||result.availability()==null)throw fail(TRANSFER_UNAVAILABLE);var source=result.availability();
        if(!source.available()||!route.originSiteId().equals(source.originSiteId())||!route.destinationSiteId().equals(source.destinationSiteId())
            ||!route.linkId().equals(source.linkId())||!Objects.equals(route.linkVersion(),source.linkVersion())
            ||!route.datasetVersion().equals(source.datasetVersion())||!route.serviceCode().equals(source.serviceCode()))throw fail(ROUTE_STALE);
        var window=result.validity();if(window==null||window.coverageId()==null||window.publishedVersion()!=2||window.effectiveFrom()==null
            ||window.effectiveTo()!=null&&!window.effectiveTo().isAfter(window.effectiveFrom()))throw fail(TRANSFER_UNAVAILABLE);
        return new StationSorting.CoverageWindow(window.coverageId(),window.publishedVersion(),window.effectiveFrom(),window.effectiveTo());
    }
    private StationManifestWorkflow manifestWorkflow(){return manifestWorkflow==null?null:manifestWorkflow.getIfAvailable();}
    boolean hasCurrentLegCoverage(){return manifestWorkflow()!=null;}
    StationSorting.CoverageWindow currentCoverage(OperationalStaffAdmission.Context context,UUID site,LinehaulPlanning.Trip trip){
        var route=trip.route();if(!site.equals(route.originSiteId()))throw fail(ROUTE_STALE);
        var producer=manifestWorkflow();if(producer==null)return currentCoverage(resource->ops.requireCurrent(context,resource),route);
        return within(context,site,(access,view)->{
            var bindings=trip.items().stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
            // Only an approved return uses the independently published leg back to the frozen origin.
            if(returns.isPresent() && returns.get().approvedDropOffLeg(new StationParcelReads.Access(){
                public void requireCurrent(Object resource){access.requireCurrent(resource);}
                public void requireHeld(StationParcelReads.Binding b){access.requireHeld(b.parcelId(),b.shipmentId());}
            },bindings,new Revision(route.destinationSiteId(),route.destinationSiteVersion())))
                return currentCoverage(view,route);
            return producer.currentLegCoverage(context,view,site,route,bindings);
        });
    }
    StationSorting.CoverageWindow currentRoutedCoverage(OperationalStaffAdmission.Context context,UUID site,LinehaulHandover.RoutedWorkspace workspace){
        if(workspace==null||workspace.trip()==null||workspace.effectiveRoute()==null||!site.equals(workspace.trip().route().originSiteId()))throw fail(TRANSFER_UNAVAILABLE);
        if(workspace.effectiveRoute().routeKind()==LinehaulEffectiveRoute.RouteKind.ORIGINAL)return currentCoverage(context,site,workspace.trip());
        var producer=manifestWorkflow();if(producer==null)throw fail(TRANSFER_UNAVAILABLE);
        // Approval expiry prevents new reroutes, not retained physical handling.
        // Current Inventory/Orders/whole-service publication and SQL Network proof remain mandatory.
        return within(context,site,(access,view)->producer.bookedServiceCoverage(view,workspace.trip().items().stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList()));
    }

    private LinehaulPlanning.Result recorded(LinehaulPlanning.RecordedView view){
        var result=view.result();var items=new ArrayList<LinehaulPlanning.Item>();
        for(int start=0;start<result.trip().items().size();start+=100){
            var bindings=result.trip().items().subList(start,Math.min(start+100,result.trip().items().size())).stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
            var labels=parcels.recordedLabels(new StationParcelReads.RecordedAccess(){
                public void requireCurrent(Object resource){view.requireCurrent(resource);}
                public void requireRecorded(StationParcelReads.Binding b){view.requireRecorded(b.parcelId(),b.shipmentId());}
            },bindings);
            if(labels==null||labels.size()!=bindings.size())throw fail(TRANSFER_UNAVAILABLE);
            for(int n=0;n<bindings.size();n++){var binding=bindings.get(n);var label=labels.get(n);
                if(label==null||!binding.parcelId().equals(label.parcelId())||!binding.shipmentId().equals(label.shipmentId())||label.barcode()==null||!label.barcode().matches("AP-P-[0-9a-f]{32}"))throw fail(TRANSFER_UNAVAILABLE);
                items.add(new LinehaulPlanning.Item(label.parcelId(),label.shipmentId(),label.barcode()));
            }
        }
        return new LinehaulPlanning.Result(result.trip().labels(items),result.receipt());
    }
    public LinehaulPlanning.Result command(OperationalStaffAdmission.Context c,UUID site,UUID key,String operation,LinehaulPlanning.Command command){
        return within(c,site,(a,v)->{
            var producer=manifestWorkflow();LinehaulPlanning.Result result;
            if(producer!=null&&"REASSIGN".equals(operation))result=trips.reassignWithSource(a,site,key,command,source->{
                var trip=source.trip();var bindings=trip.items().stream().map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
                return producer.currentLegCoverage(c,v,site,trip.route(),bindings);
            },this::recorded);
            else result=trips.command(a,site,key,operation,command,route->{
                if(producer==null)return currentCoverage(v,route);
                var bindings=producer.bindings(c,v,site,command.manifestId());
                return producer.currentLegCoverage(c,v,site,route,bindings);
            },this::recorded);
            ops.meaningfulAction(c);return result;
        });
    }
    public LinehaulPlanning.Result recover(OperationalStaffAdmission.Context c,UUID site,UUID key){return within(c,site,(a,v)->trips.recover(a,site,key,this::recorded));}
    private LinehaulPlanning.CourierAccess access(CourierAdmission.Context c){return new LinehaulPlanning.CourierAccess(){
        public UUID accountId(){couriers.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){couriers.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){couriers.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){couriers.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){couriers.requireCurrent(c,resource);}
    };}
    public LinehaulPlanning.RoutedPage courierRoutedList(CourierAdmission.Context c,UUID after,int limit){
        return trips.courierRoutedList(access(c),after,limit);
    }
    public LinehaulPlanning.RoutedTrip courierRoutedDetail(CourierAdmission.Context c,UUID trip){
        if(!courierLabelsEnabled)throw fail(TRANSFER_UNAVAILABLE);
        return trips.courierRoutedDetail(access(c),trip,view->{
            var snapshot=view.routedTrip();var original=snapshot.trip();var items=new ArrayList<LinehaulPlanning.Item>();
            var expected=new StationParcelReads.ExpectedTransferAccess(){
                public void requireCurrent(Object resource){couriers.requireCurrent(c,resource);view.requireCurrent(resource);}
                public void requireExpectedBinding(StationParcelReads.Binding binding){view.requireExpected(binding.parcelId(),binding.shipmentId());}
            };
            for(int start=0;start<original.items().size();start+=100){
                var refs=original.items().subList(start,Math.min(start+100,original.items().size())).stream()
                    .map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
                var labels=parcels.expectedTransferLabels(expected,refs);
                if(labels==null||labels.size()!=refs.size())throw fail(TRANSFER_UNAVAILABLE);
                for(int n=0;n<refs.size();n++){
                    var ref=refs.get(n);var label=labels.get(n);
                    if(label==null||!ref.parcelId().equals(label.parcelId())||!ref.shipmentId().equals(label.shipmentId())
                        ||!Objects.equals("AP-P-"+ref.parcelId().toString().replace("-",""),label.barcode()))throw fail(TRANSFER_UNAVAILABLE);
                    items.add(new LinehaulPlanning.Item(ref.parcelId(),ref.shipmentId(),label.barcode()));
                }
            }
            return new LinehaulPlanning.RoutedTrip(snapshot.schemaVersion(),original.labels(items),snapshot.effectiveRoute());
        });
    }
    public LinehaulPlanning.CourierPage courierList(CourierAdmission.Context c,UUID after,int limit){return trips.courierList(access(c),after,limit);}
    public LinehaulPlanning.Trip courierDetail(CourierAdmission.Context c,UUID trip){
        // Orders currently documents an Operations-only Access. Keep this path unavailable
        // until its owner supplies the coordinated native Courier get() compatibility.
        if(!courierLabelsEnabled)throw fail(TRANSFER_UNAVAILABLE);
        return trips.courierDetail(access(c),trip,view->labelled(view.trip(),view::requireCurrent,view::requireHeld));
    }
}

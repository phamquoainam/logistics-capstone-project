package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.*;
import java.util.function.Function;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import static com.elogistic.backend.dispatch.api.StationManifest.Code.*;

/** Compose current owner facts, with no foreign internal imports or private SQL. */
@Component @Profile("customer & identity")
public final class StationManifestWorkflow {
    public record ParcelLabel(UUID parcelId,UUID shipmentId,String barcode) {}
    public record Detail(StationManifest.Snapshot manifest,boolean canWrite,boolean canSeal,List<ParcelLabel> parcels) {
        public Detail {parcels=List.copyOf(parcels);}
    }
    public record EligibleItem(StationManifest.Item reference,String barcode) {}
    public record Eligible(List<EligibleItem> items,long total,UUID nextAfter) {public Eligible {items=List.copyOf(items);}}
    private final OperationalStaffAdmission admission;private final StationInventory inventory;private final StationManifest manifests;
    private final StationSortingWorkflow sorting;private final StationParcelReads parcels;private final OperationsCoverageReads coverage;
    public StationManifestWorkflow(OperationalStaffAdmission admission,StationInventory inventory,StationManifest manifests,
        StationSortingWorkflow sorting,StationParcelReads parcels,OperationsCoverageReads coverage){
        this.admission=admission;this.inventory=inventory;this.manifests=manifests;this.sorting=sorting;this.parcels=parcels;this.coverage=coverage;
    }
    private static StationManifest.Failure fail(StationManifest.Code code){return new StationManifest.Failure(code);}
    private <T>T within(OperationalStaffAdmission.Context context,UUID site,Function<StationInventory.View,T> work){
        return inventory.read(new StationInventory.Access(){
            public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
            public void requireCurrent(Object resource){admission.requireCurrent(context,resource);}
        },site,work);
    }
    private StationManifest.Access access(OperationalStaffAdmission.Context context,StationInventory.View view){
        return new StationManifest.Access(){
            public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
            public UUID sessionId(){admission.requireCurrent(context);return context.sessionId();}
            public long securityVersion(){admission.requireCurrent(context);return context.actor().securityVersion();}
            public UUID requestId(){admission.requireCurrent(context);return context.requestId();}
            public void requireCurrent(Object resource){admission.requireCurrent(context,resource);view.requireCurrent(resource);}
            public void requireHeld(UUID parcel,UUID shipment){view.requireHeld(parcel,shipment);}
        };
    }
    private StationSorting.CoverageWindow coverageWindow(StationInventory.View view,StationNetworkRoutes.Route route){
        var resolution=coverage.resolve(view::requireCurrent,route.originAreaCode(),route.destinationAreaCode(),route.serviceCode());
        if(resolution==null||resolution.availability()==null)throw fail(MANIFEST_UNAVAILABLE);var current=resolution.availability();
        boolean matches=current.available()&&route.originSiteId().equals(current.originSiteId())&&route.destinationSiteId().equals(current.destinationSiteId())
            &&route.linkId().equals(current.linkId())&&Objects.equals(route.linkVersion(),current.linkVersion())
            &&route.datasetVersion().equals(current.datasetVersion())&&route.serviceCode().equals(current.serviceCode());
        if(!matches)return null;var validity=resolution.validity();
        if(validity==null||validity.coverageId()==null||validity.coverageId().equals(new UUID(0,0))||validity.publishedVersion()!=2
            ||validity.effectiveFrom()==null||validity.effectiveTo()!=null&&!validity.effectiveTo().isAfter(validity.effectiveFrom()))throw fail(MANIFEST_UNAVAILABLE);
        return new StationSorting.CoverageWindow(validity.coverageId(),validity.publishedVersion(),validity.effectiveFrom(),validity.effectiveTo());
    }
    public StationManifest.Page list(OperationalStaffAdmission.Context context,UUID site,String code,String state,UUID link,UUID destination,UUID after,int limit){
        return within(context,site,view->manifests.list(access(context,view),site,code,state,link,destination,after,limit));
    }
    public Detail detail(OperationalStaffAdmission.Context context,UUID site,UUID id){
        return within(context,site,view->{
            var current=manifests.detail(access(context,view),site,id);var labels=new ArrayList<ParcelLabel>();var items=current.manifest().items();
            var parcelAccess=new StationParcelReads.Access(){public void requireCurrent(Object resource){view.requireCurrent(resource);}public void requireHeld(StationParcelReads.Binding binding){view.requireHeld(binding.parcelId(),binding.shipmentId());}};
            for(int start=0;start<items.size();start+=100){
                var bindings=items.subList(start,Math.min(start+100,items.size())).stream().map(item->new StationParcelReads.Binding(item.parcelId(),item.shipmentId())).toList();
                var rows=parcels.get(parcelAccess,bindings);if(rows==null||rows.size()!=bindings.size())throw fail(MANIFEST_UNAVAILABLE);
                for(int n=0;n<rows.size();n++){var row=rows.get(n);var binding=bindings.get(n);
                    if(row==null||!binding.parcelId().equals(row.parcelId())||!binding.shipmentId().equals(row.shipmentId())||row.handlingVersion()!=1)throw fail(MANIFEST_UNAVAILABLE);
                    labels.add(new ParcelLabel(row.parcelId(),row.shipmentId(),row.barcode()));
                }
            }
            return new Detail(current.manifest(),current.canWrite(),current.canSeal(),labels);
        });
    }
    public StationManifest.Routes routes(OperationalStaffAdmission.Context context,UUID site,UUID after,int limit){
        return within(context,site,view->{var page=manifests.routes(access(context,view),site,after,limit);
            return new StationManifest.Routes(page.items().stream().filter(route->coverageWindow(view,route)!=null).toList(),page.nextAfter());});
    }
    public StationManifest.Routes routesLeg(OperationalStaffAdmission.Context context,UUID site,UUID after,int limit){
        return within(context,site,view->manifests.routes(access(context,view),site,after,limit));
    }
    List<StationParcelReads.Binding> bindings(OperationalStaffAdmission.Context context,StationInventory.View view,UUID site,UUID manifest){
        return manifests.detail(access(context,view),site,manifest).manifest().items().stream()
            .map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
    }
    StationSorting.CoverageWindow bookedServiceCoverage(StationInventory.View view,List<StationParcelReads.Binding> bindings){return sorting.bookedServiceCoverage(view,bindings);}

    StationSorting.CoverageWindow currentLegCoverage(OperationalStaffAdmission.Context context,StationInventory.View view,UUID site,
        StationNetworkRoutes.Route route,List<StationParcelReads.Binding> bindings){return sorting.currentLegCoverage(context,view,site,route,bindings);}
    public Eligible eligible(OperationalStaffAdmission.Context context,UUID site,StationSorting.RouteReference reference,UUID editable,String barcode,UUID after,int limit){
        return eligible(context,site,reference,editable,barcode,after,limit,false);
    }
    public Eligible eligibleLeg(OperationalStaffAdmission.Context context,UUID site,StationSorting.RouteReference reference,UUID editable,String barcode,UUID after,int limit){
        return eligible(context,site,reference,editable,barcode,after,limit,true);
    }
    private Eligible eligible(OperationalStaffAdmission.Context context,UUID site,StationSorting.RouteReference reference,UUID editable,String barcode,UUID after,int limit,boolean leg){
        return within(context,site,view->{
            var access=access(context,view);var route=manifests.route(access,site,reference,"READ");if(!leg&&coverageWindow(view,route)==null)throw fail(ROUTE_STALE);
            UUID exact=null;if(barcode!=null){
                var found=parcels.resolve(new StationParcelReads.Access(){public void requireCurrent(Object resource){view.requireCurrent(resource);}public void requireHeld(StationParcelReads.Binding binding){view.requireHeld(binding.parcelId(),binding.shipmentId());}},barcode);
                if(found.isEmpty())return new Eligible(List.of(),0,null);exact=found.get().parcelId();
            }
            var page=manifests.eligible(access,site,reference,editable,exact,after,limit);var result=new ArrayList<EligibleItem>();
            for(var item:page.items()){
                var selection=new StationManifest.Selection(item.parcelId(),item.decisionId(),item.decisionVersion(),item.handlingVersion());
                var fresh=sorting.manifestFact(context,view,site,selection,route);if(!item.shipmentId().equals(fresh.facts().shipmentId()))throw fail(MANIFEST_UNAVAILABLE);
                result.add(new EligibleItem(item,fresh.barcode()));
            }return new Eligible(result,page.total(),page.nextAfter());
        });
    }
    public StationManifest.Result command(OperationalStaffAdmission.Context context,UUID site,UUID key,String operation,StationManifest.Command command){
        return command(context,site,key,operation,command,false);
    }
    public StationManifest.Result commandLeg(OperationalStaffAdmission.Context context,UUID site,UUID key,String operation,StationManifest.Command command){
        return command(context,site,key,operation,command,true);
    }
    private StationManifest.Result command(OperationalStaffAdmission.Context context,UUID site,UUID key,String operation,StationManifest.Command command,boolean leg){
        return within(context,site,view->{
            var access=access(context,view);var result=manifests.command(access,site,key,operation,command,()->{
                var route=manifests.route(access,site,command.route(),operation);
                var legacyWindow=leg?null:coverageWindow(view,route);if(!leg&&legacyWindow==null)throw fail(ROUTE_STALE);
                var facts=command.items().stream().map(item->sorting.manifestFact(context,view,site,item,route).facts()).toList();
                var window=leg?(facts.isEmpty()?emptyLegCoverage(context,view,site,route):facts.getFirst().coverage()):legacyWindow;
                if(window==null)throw fail(ROUTE_STALE);
                if(leg&&facts.stream().anyMatch(f->!window.equals(f.coverage())))throw fail(ROUTE_STALE);
                return new StationManifest.Facts(route,window,facts);
            });admission.meaningfulAction(context);return result;
        });
    }
    private StationSorting.CoverageWindow emptyLegCoverage(OperationalStaffAdmission.Context context,StationInventory.View view,UUID site,StationNetworkRoutes.Route route){
        var initial=coverageWindow(view,route);return initial!=null?initial:sorting.currentLegCoverage(context,view,site,route);
    }
    public StationManifest.Result recover(OperationalStaffAdmission.Context context,UUID site,UUID key){return within(context,site,view->manifests.recover(access(context,view),site,key));}
}

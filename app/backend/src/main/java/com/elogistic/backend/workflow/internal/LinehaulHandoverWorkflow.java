package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.*;

/** Native admitted composition; Dispatch alone issues the physical/receipt proof. */
@Component @Profile("customer & identity")
public final class LinehaulHandoverWorkflow {
    private final OperationalStaffAdmission ops;private final CourierAdmission couriers;
    private final LinehaulHandover handovers;private final StationParcelReads parcels;
    private final LinehaulPlanningWorkflow planning;
    public LinehaulHandoverWorkflow(OperationalStaffAdmission ops,CourierAdmission couriers,
        LinehaulHandover handovers,StationParcelReads parcels,LinehaulPlanningWorkflow planning){
        this.ops=ops;this.couriers=couriers;this.handovers=handovers;this.parcels=parcels;this.planning=planning;
    }
    private LinehaulHandover.OpsAccess access(OperationalStaffAdmission.Context c){return opsAccess(ops, c);}

    public static LinehaulHandover.OpsAccess opsAccess(OperationalStaffAdmission ops, OperationalStaffAdmission.Context c) {
        return new LinehaulHandover.OpsAccess(){
        public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
    };}
    private LinehaulHandover.CourierAccess access(CourierAdmission.Context c){return new LinehaulHandover.CourierAccess(){
        public UUID accountId(){couriers.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){couriers.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){couriers.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){couriers.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){couriers.requireCurrent(c,resource);}
    };}
    private LinehaulHandover.Workspace labelled(LinehaulHandover.View view,boolean ownOpsReceipt,boolean originDetail){
        var workspace=view.workspace();var trip=workspace.trip();var items=new ArrayList<LinehaulPlanning.Item>();
        // The issued callbacks are checked by Orders on the same physical connection.
        // A receipt never substitutes for present custody in the current-label path.
        for(int start=0;start<trip.items().size();start+=100){
            var bindings=trip.items().subList(start,Math.min(start+100,trip.items().size())).stream()
                .map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
            List<StationParcelReads.Label> labels;
            if(ownOpsReceipt){
                if(view.receipt()==null)throw new LinehaulPlanning.Failure(TRANSFER_UNAVAILABLE);
                labels=parcels.recordedLabels(new StationParcelReads.RecordedAccess(){
                    public void requireCurrent(Object resource){view.requireCurrent(resource);}
                    public void requireRecorded(StationParcelReads.Binding b){view.requireRecorded(b.parcelId(),b.shipmentId());}
                },bindings);
            }else if(originDetail && workspace.handover()!=null){
                labels=parcels.originTransferLabels(new StationParcelReads.OriginTransferAccess(){
                    public void requireCurrent(Object resource){view.requireCurrent(resource);}
                    public void requireCommittedBinding(StationParcelReads.Binding b){view.requireCommittedOrigin(b.parcelId(),b.shipmentId());}
                },bindings);
            }else labels=parcels.labels(new StationParcelReads.Access(){
                public void requireCurrent(Object resource){view.requireCurrent(resource);}
                public void requireHeld(StationParcelReads.Binding b){view.requireHeld(b.parcelId(),b.shipmentId());}
            },bindings);
            if(labels==null||labels.size()!=bindings.size())throw new LinehaulPlanning.Failure(TRANSFER_UNAVAILABLE);
            for(int i=0;i<bindings.size();i++){
                var binding=bindings.get(i);var label=labels.get(i);
                if(label==null||!binding.parcelId().equals(label.parcelId())||!binding.shipmentId().equals(label.shipmentId())
                    ||label.barcode()==null||!label.barcode().matches("AP-P-[0-9a-f]{32}"))throw new LinehaulPlanning.Failure(TRANSFER_UNAVAILABLE);
                items.add(new LinehaulPlanning.Item(label.parcelId(),label.shipmentId(),label.barcode()));
            }
        }
        return new LinehaulHandover.Workspace(trip.labels(items),workspace.scans(),workspace.driverConfirmed(),workspace.handover(),workspace.canHandover());
    }
    private LinehaulHandover.RoutedWorkspace routedLabelled(LinehaulHandover.RoutedView view,boolean ownOpsReceipt,boolean originDetail){
        var original=view.routedWorkspace();return original.labels(labelled(view,ownOpsReceipt,originDetail));
    }
    private LinehaulHandover.RoutedResult routedResult(LinehaulHandover.RoutedView view,boolean ownOpsReceipt){return new LinehaulHandover.RoutedResult(routedLabelled(view,ownOpsReceipt,false),view.receipt());}
    public LinehaulHandover.RoutedPage routedList(OperationalStaffAdmission.Context c,UUID site,UUID after,int limit){return handovers.routedList(access(c),site,after,limit);}
    public LinehaulHandover.RoutedPage courierRoutedList(CourierAdmission.Context c,UUID after,int limit){return handovers.courierRoutedList(access(c),after,limit);}
    public LinehaulHandover.RoutedWorkspace routedDetail(OperationalStaffAdmission.Context c,UUID site,UUID trip){return handovers.routedDetail(access(c),site,trip,true,v->routedLabelled(v,false,true));}
    public LinehaulHandover.RoutedWorkspace courierRoutedDetail(CourierAdmission.Context c,UUID trip){return handovers.courierRoutedDetail(access(c),trip,v->routedLabelled(v,false,false));}
    public LinehaulHandover.RoutedResult routedRecover(OperationalStaffAdmission.Context c,UUID site,UUID key){return handovers.routedRecover(access(c),site,key,v->routedResult(v,true));}
    public LinehaulHandover.RoutedResult courierRoutedRecover(CourierAdmission.Context c,UUID key){return handovers.courierRoutedRecover(access(c),key,v->routedResult(v,false));}
    public LinehaulHandover.RoutedResult routedCommand(OperationalStaffAdmission.Context c,UUID site,UUID key,LinehaulHandover.Operation operation,LinehaulHandover.RoutedCommand command){
        var result=handovers.routedCommandWithSource(access(c),site,key,operation,command,current->planning.currentRoutedCoverage(c,site,current),v->routedResult(v,true));
        ops.meaningfulAction(c);return result;
    }
    public LinehaulHandover.RoutedResult courierRoutedCommand(CourierAdmission.Context c,UUID key,LinehaulHandover.Operation operation,LinehaulHandover.RoutedCommand command){return handovers.courierRoutedCommand(access(c),key,operation,command,v->routedResult(v,false));}

    private LinehaulHandover.Result result(LinehaulHandover.View view,boolean ownOpsReceipt){return new LinehaulHandover.Result(labelled(view,ownOpsReceipt,false),view.receipt());}
    public LinehaulHandover.Page list(OperationalStaffAdmission.Context c,UUID site,UUID after,int limit){return handovers.list(access(c),site,after,limit);}
    public LinehaulHandover.Workspace detail(OperationalStaffAdmission.Context c,UUID site,UUID trip){return handovers.detail(access(c),site,trip,v->labelled(v,false,true));}
    public LinehaulHandover.Workspace detailLifecycle(OperationalStaffAdmission.Context c,UUID site,UUID trip){return handovers.detailLifecycle(access(c),site,trip,v->labelled(v,false,true));}
    public LinehaulHandover.Result recover(OperationalStaffAdmission.Context c,UUID site,UUID key){return handovers.recover(access(c),site,key,v->result(v,true));}
    public LinehaulHandover.Result command(OperationalStaffAdmission.Context c,UUID site,UUID key,LinehaulHandover.Operation operation,LinehaulHandover.Command command){
        var result=planning.hasCurrentLegCoverage()
            ?handovers.commandWithSource(access(c),site,key,operation,command,trip->planning.currentCoverage(c,site,trip),v->result(v,true))
            :handovers.command(access(c),site,key,operation,command,route->planning.currentCoverage(resource->ops.requireCurrent(c,resource),route),v->result(v,true));
        ops.meaningfulAction(c);return result;
    }
    public LinehaulPlanning.CourierPage courierList(CourierAdmission.Context c,UUID after,int limit){return handovers.courierList(access(c),after,limit);}
    public LinehaulHandover.Workspace courierDetail(CourierAdmission.Context c,UUID trip){return handovers.courierDetail(access(c),trip,v->labelled(v,false,false));}
    public LinehaulHandover.Result courierRecover(CourierAdmission.Context c,UUID key){return handovers.courierRecover(access(c),key,v->result(v,false));}
    public LinehaulHandover.Result courierCommand(CourierAdmission.Context c,UUID key,LinehaulHandover.Operation operation,LinehaulHandover.Command command){return handovers.courierCommand(access(c),key,operation,command,v->result(v,false));}
}

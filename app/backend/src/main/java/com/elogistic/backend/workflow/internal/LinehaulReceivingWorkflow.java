package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Native composition over the owning Dispatch transactions, never a second engine. */
@Component @Profile("customer & identity")
public final class LinehaulReceivingWorkflow {
    private final OperationalStaffAdmission ops;private final CourierAdmission couriers;
    private final LinehaulTransport transport;private final LinehaulReceiving receiving;private final StationParcelReads parcels;
    public LinehaulReceivingWorkflow(OperationalStaffAdmission ops,CourierAdmission couriers,
        LinehaulTransport transport,LinehaulReceiving receiving,StationParcelReads parcels){
        this.ops=ops;this.couriers=couriers;this.transport=transport;this.receiving=receiving;this.parcels=parcels;
    }
    private LinehaulTransport.Access access(CourierAdmission.Context c){return new LinehaulTransport.Access(){
        public UUID accountId(){couriers.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){couriers.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){couriers.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){couriers.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){couriers.requireCurrent(c,resource);}
    };}
    private LinehaulReceiving.Access access(OperationalStaffAdmission.Context c){return new LinehaulReceiving.Access(){
        public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
    };}
    private static LinehaulPlanning.Failure unavailable(){return new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);}
    private LinehaulPlanning.Trip labels(LinehaulPlanning.Trip trip,StationParcelReads.ExpectedTransferAccess access){
        var items=new ArrayList<LinehaulPlanning.Item>();
        for(int start=0;start<trip.items().size();start+=100){
            var bindings=trip.items().subList(start,Math.min(start+100,trip.items().size())).stream()
                .map(i->new StationParcelReads.Binding(i.parcelId(),i.shipmentId())).toList();
            var labels=parcels.expectedTransferLabels(access,bindings);
            if(labels==null||labels.size()!=bindings.size())throw unavailable();
            for(int i=0;i<bindings.size();i++){
                var expected=bindings.get(i);var label=labels.get(i);
                if(label==null||!expected.parcelId().equals(label.parcelId())||!expected.shipmentId().equals(label.shipmentId())
                    ||label.barcode()==null||!label.barcode().matches("AP-P-[0-9a-f]{32}"))throw unavailable();
                items.add(new LinehaulPlanning.Item(label.parcelId(),label.shipmentId(),label.barcode()));
            }
        }
        return trip.labels(items);
    }
    private LinehaulTransport.Workspace labelled(LinehaulTransport.View view){
        var w=view.workspace();var trip=labels(w.trip(),new StationParcelReads.ExpectedTransferAccess(){
            public void requireCurrent(Object resource){view.requireCurrent(resource);}
            public void requireExpectedBinding(StationParcelReads.Binding b){view.requireExpected(b.parcelId(),b.shipmentId());}
        });
        return new LinehaulTransport.Workspace(w.schemaVersion(),trip,w.handoverId(),w.departure(),w.arrival(),w.courierHeldParcelIds(),w.canDepart(),w.canArrive());
    }
    private LinehaulReceiving.Workspace labelled(LinehaulReceiving.View view){
        var w=view.workspace();var trip=labels(w.trip(),new StationParcelReads.ExpectedTransferAccess(){
            public void requireCurrent(Object resource){view.requireCurrent(resource);}
            public void requireExpectedBinding(StationParcelReads.Binding b){view.requireExpected(b.parcelId(),b.shipmentId());}
        });
        return new LinehaulReceiving.Workspace(w.schemaVersion(),w.destinationSiteId(),trip,w.arrival(),w.scans(),w.reconciliation(),w.receivingReceipts(),w.destinationHeldParcelIds(),w.canConfirm());
    }
    private LinehaulTransport.Result transportResult(LinehaulTransport.View v){return new LinehaulTransport.Result(labelled(v),v.receipt());}
    private LinehaulReceiving.Result receivingResult(LinehaulReceiving.View v){return new LinehaulReceiving.Result(labelled(v),v.receipt());}
    public LinehaulPlanning.CourierPage transportList(CourierAdmission.Context c,UUID after,int limit){return transport.list(access(c),after,limit);}
    public LinehaulTransport.Workspace transportDetail(CourierAdmission.Context c,UUID trip){return transport.detail(access(c),trip,this::labelled);}
    public LinehaulTransport.Result transportRecover(CourierAdmission.Context c,UUID key){return transport.recover(access(c),key,this::transportResult);}
    public LinehaulTransport.Result transportCommand(CourierAdmission.Context c,UUID key,LinehaulTransport.Operation operation,LinehaulTransport.Command command){
        var result=transport.command(access(c),key,operation,command,this::transportResult);couriers.meaningfulAction(c);return result;
    }
    private LinehaulTransport.RoutedWorkspace labelled(LinehaulTransport.RoutedView view){return view.routedWorkspace().labels(labelled((LinehaulTransport.View)view));}
    private LinehaulTransport.RoutedResult transportRoutedResult(LinehaulTransport.RoutedView v){return new LinehaulTransport.RoutedResult(labelled(v),v.receipt());}
    public LinehaulPlanning.RoutedPage transportRoutedList(CourierAdmission.Context c,UUID after,int limit){return transport.routedList(access(c),after,limit);}
    public LinehaulTransport.RoutedWorkspace transportRoutedDetail(CourierAdmission.Context c,UUID trip){return transport.routedDetail(access(c),trip,this::labelled);}
    public LinehaulTransport.RoutedResult transportRoutedRecover(CourierAdmission.Context c,UUID key){return transport.routedRecover(access(c),key,this::transportRoutedResult);}
    public LinehaulTransport.RoutedResult transportRoutedCommand(CourierAdmission.Context c,UUID key,LinehaulTransport.Operation operation,LinehaulTransport.RoutedCommand command){
        var result=transport.routedCommand(access(c),key,operation,command,this::transportRoutedResult);couriers.meaningfulAction(c);return result;
    }
    public LinehaulReceiving.Page incoming(OperationalStaffAdmission.Context c,UUID site,UUID after,int limit){return receiving.list(access(c),site,after,limit);}
    public LinehaulReceiving.Workspace receivingDetail(OperationalStaffAdmission.Context c,UUID site,UUID trip){return receiving.detail(access(c),site,trip,this::labelled);}
    public LinehaulReceiving.Result receivingRecover(OperationalStaffAdmission.Context c,UUID site,UUID key){return receiving.recover(access(c),site,key,this::receivingResult);}
    public LinehaulReceiving.Result receivingCommand(OperationalStaffAdmission.Context c,UUID site,UUID key,LinehaulReceiving.Operation operation,LinehaulReceiving.Command command){
        var result=receiving.command(access(c),site,key,operation,command,this::receivingResult);ops.meaningfulAction(c);return result;
    }

    private LinehaulReceiving.RoutedWorkspace labelled(LinehaulReceiving.RoutedView v){return v.routedWorkspace().labels(labelled((LinehaulReceiving.View)v));}
    private LinehaulReceiving.RoutedResult receivingRoutedResult(LinehaulReceiving.RoutedView v){return new LinehaulReceiving.RoutedResult(labelled(v),v.receipt());}
    public LinehaulReceiving.RoutedPage incomingRouted(OperationalStaffAdmission.Context c,UUID site,UUID after,int limit){return receiving.routedList(access(c),site,after,limit);}
    public LinehaulReceiving.RoutedWorkspace receivingRoutedDetail(OperationalStaffAdmission.Context c,UUID site,UUID trip){return receiving.routedDetail(access(c),site,trip,this::labelled);}
    public LinehaulReceiving.RoutedResult receivingRoutedRecover(OperationalStaffAdmission.Context c,UUID site,UUID key){return receiving.routedRecover(access(c),site,key,this::receivingRoutedResult);}
    public LinehaulReceiving.RoutedResult receivingRoutedCommand(OperationalStaffAdmission.Context c,UUID site,UUID key,LinehaulReceiving.Operation operation,LinehaulReceiving.RoutedCommand command){
        var result=receiving.routedCommand(access(c),site,key,operation,command,this::receivingRoutedResult);ops.meaningfulAction(c);return result;
    }
}

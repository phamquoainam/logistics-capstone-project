package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.dispatch.api.StationSorting;
import com.elogistic.backend.dispatch.api.StationManifest;
import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.RequestedReturns;
import com.elogistic.backend.orders.api.ReturnApprovals;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Coordinate current T14 proofs with their owning decision and existing physical planners. */
public final class CurrentReturnEvidence {
    private CurrentReturnEvidence() {}

    public static ReturnApprovals.Receipt approve(Object resource, ReturnApprovals.Command command,
            ReturnApprovals.Access access, RequestedReturns orders, Function<UUID,StationHandbackReads> stationReads,
            ReturnApprovals approvals) {
        return approvals.approve(access,command,writer ->
                review(resource,command.request(),access,orders,stationReads,rows ->
                        writer.apply(rows.stream().map(row -> new Handback(
                                row.parcel(),row.designation(),row.receiptId())).toList())));
    }

    public interface PlanningAccess extends StationManifest.Access, LinehaulPlanning.OpsAccess {}

    /** Bind existing Sorting/Manifest/Trip adapters only while the genuine Orders route view lives.
     * Network must still validate a separate reverse leg against this immutable booked service. */
    public static <T> T plan(Object resource,
            ReturnRoutingReads.Selection selected,
            ReturnRoutingReads.Access access, StationSorting.Access physical,
            ReturnRoutingReads.Services services,
            BiFunction<ReturnRoutingReads.BookedRoute,PlanningAccess,T> work) {
        var original=Thread.currentThread();
        class Admission implements ReturnRoutingReads.Access {
            StationSorting.ReturnPlan plan;
            public void requireCurrent(Object physical,
                    ReturnRoutingReads.Selection expected) {
                if (original!=Thread.currentThread() || physical!=resource || !selected.equals(expected)) throw unavailable();
                access.requireCurrent(physical,expected);
            }
            public UUID plannerId(Object physical,
                    ReturnRoutingReads.Selection expected) {
                requireCurrent(physical,expected);return access.plannerId(physical,expected);
            }
            public void requirePlanning(Object physical,
                    ReturnRoutingReads.Route route,List<Handback> rows) {
                requireCurrent(physical,route.selection());
                access.requirePlanning(physical,route,rows);
                var current=new StationSorting.ReturnPlan(selected,rows);
                if(plan!=null && !plan.equals(current))throw unavailable();
                plan=current;
            }
        }
        var admitted=new Admission();
        return services.withBookedRoute(admitted,selected,(view,booked)->{
            view.requireCurrent(resource,selected);
            if(admitted.plan==null || !selected.equals(booked.selection()))throw unavailable();
            var plan=admitted.plan;
            class Bound implements PlanningAccess {
                boolean open=true;
                private void current() {
                    if(!open || Thread.currentThread()!=original)throw unavailable();
                    physical.requireCurrent(resource);view.requireCurrent(resource,selected);
                    if(!plan.equals(admitted.plan) || !java.util.Objects.equals(access.plannerId(resource,selected),physical.accountId()))
                        throw unavailable();
                }
                public UUID accountId(){current();return physical.accountId();}
                public UUID sessionId(){current();return physical.sessionId();}
                public long securityVersion(){current();return physical.securityVersion();}
                public UUID requestId(){current();return physical.requestId();}
                public void requireCurrent(Object actual){if(actual!=resource)throw unavailable();current();}
                public void requireHeld(UUID parcel,UUID shipment){
                    current();
                    if(!selected.parcels().contains(new com.elogistic.backend.orders.api.StationParcelReads.Binding(parcel,shipment)))
                        throw unavailable();
                    physical.requireHeld(parcel,shipment);
                }
                public StationSorting.ReturnPlan returnPlan(Object actual){requireCurrent(actual);return plan;}
            }
            var bound=new Bound();
            try {bound.current();var result=work.apply(booked,bound);bound.current();return result;}
            finally {bound.open=false;}
        });
    }

    public static <T> T review(Object resource, Revision action, RequestedReturns.Access access,
                               RequestedReturns orders, Function<UUID,StationHandbackReads> stationReads,
                               Function<List<StationHandbackReads.Received>,T> work) {
        return orders.withRequest(access,action,request -> {
            var locked = request.requireCurrent(resource);
            if (!action.equals(locked.action())) throw unavailable();
            var selected = new StationHandbackReads.Selection(action,locked.shipment(),locked.items().stream()
                    .map(p -> new StationHandbackReads.Expected(p.parcel(),p.designation())).toList());
            var provider = stationReads.apply(locked.station());
            if (provider == null) throw unavailable();
            return provider.withCurrent((physical, queried) -> {
                if (physical!=resource || !selected.equals(queried)
                        || !locked.equals(request.requireCurrent(physical))) throw unavailable();
            },selected,proof -> {
                var rows = List.copyOf(proof.requireCurrent(resource,selected));
                if (rows.size()!=selected.parcels().size()) throw unavailable();
                for (int i=0;i<rows.size();i++) {
                    var expected = selected.parcels().get(i);
                    var row = rows.get(i);
                    if (!expected.parcelId().equals(row.parcel().parcelId())
                            || !expected.designation().equals(row.designation())
                            || !locked.shipment().equals(row.parcel().shipmentId())
                            || !locked.station().equals(row.station().id())) throw unavailable();
                }
                var result = work.apply(rows);
                if (!rows.equals(proof.requireCurrent(resource,selected))) throw unavailable();
                return result;
            });
        });
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("RETURN_EVIDENCE_UNAVAILABLE"); }
}

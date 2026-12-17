package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference;
import com.elogistic.backend.orders.api.ReleasedCodLoads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.*;
import java.util.function.Supplier;

/** Every Parcel callback remains live until the grouped projection or confirmation finishes. */
final class CourierCodLoad {
    private final ReleasedCodLoads loads;
    private final CourierDeliveryCompletionCommands completions;
    private final DeliveryAssignments assignments;

    CourierCodLoad(ReleasedCodLoads loads,CourierDeliveryCompletionCommands completions,DeliveryAssignments assignments) {
        this.loads=Objects.requireNonNull(loads);
        this.completions=Objects.requireNonNull(completions);
        this.assignments=Objects.requireNonNull(assignments);
    }

    interface Operation<T> {
        T run(Object resource,DeliveryAssignments.View assignment,Map<Binding,CourierCodDelivery.Parcel> items);
    }

    <T> T withCurrent(CourierDeliveryCompletionCommands.Access admission,Reference reference,UUID shipment,Operation<T> work) {
        return withCurrent(admission,reference,shipment,work,()->{ throw denied(); });
    }

    <T> T withCurrent(CourierDeliveryCompletionCommands.Access admission,Reference reference,UUID shipment,
                      Operation<T> work,Supplier<T> recoverOriginal) {
        return loads.withLoad(admission,reference,shipment,(resource,locked)->{
            admission.requireCurrent(resource);
            var selected=List.copyOf(locked);
            if (selected.isEmpty() || selected.stream().anyMatch(b->!shipment.equals(b.shipmentId()))
                    || new HashSet<>(selected).size()!=selected.size()) throw denied();
            var items=new LinkedHashMap<Binding,CourierCodDelivery.Parcel>();
            return open(admission,reference,selected,items,()->assignments.courierDetail(admission,reference.assignmentId(),view->{
                view.requireCurrent(resource);
                var active=view.assignment();
                if (!reference.assignmentId().equals(active.id()) || reference.assignmentVersion()!=active.version()
                        || !admission.accountId().equals(active.courierId())) throw denied();
                var members=active.items().stream().map(DeliveryAssignments.Item::binding)
                        .filter(b->shipment.equals(b.shipmentId())).toList();
                if (members.size()!=selected.size() || !items.keySet().equals(new HashSet<>(members))) throw denied();
                var scope=Map.copyOf(items);
                CourierCodDelivery.released(resource,shipment,view,scope);
                T result=work.run(resource,view,scope);
                view.requireCurrent(resource);
                admission.requireCurrent(resource);
                return result;
            }));
        },recoverOriginal);
    }

    private <T> T open(CourierDeliveryCompletionCommands.Access access,Reference reference,List<Binding> selected,
                       Map<Binding,CourierCodDelivery.Parcel> items,Supplier<T> operation) {
        if (items.size()==selected.size()) return operation.get();
        var binding=selected.get(items.size());
        return completions.pending(access,reference,binding,1,(pending,proof)->{
            items.put(binding,new CourierCodDelivery.Parcel(pending,proof));
            try { return open(access,reference,selected,items,operation); }
            finally { items.remove(binding); }
        });
    }
    private static SecurityException denied() {return new SecurityException("COD_AUTHORITY_REQUIRED");}
}

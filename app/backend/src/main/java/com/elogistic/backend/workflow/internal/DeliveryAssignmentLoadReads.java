package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** Full canonical assignment plus immutable labels. This read grants no custody authority. */
@Service
@Profile("customer & identity")
public final class DeliveryAssignmentLoadReads {
    public record Load(DeliveryAssignments.Assignment assignment, List<StationParcelReads.Label> labels) {
        public Load { Objects.requireNonNull(assignment);labels=List.copyOf(labels); }
    }
    private final DeliveryAssignments assignments;
    private final StationParcelReads labels;
    public DeliveryAssignmentLoadReads(DeliveryAssignments assignments, StationParcelReads labels) {
        this.assignments=Objects.requireNonNull(assignments);this.labels=Objects.requireNonNull(labels);
    }
    public Load ops(DeliveryAssignments.OpsAccess access, UUID site, UUID assignment) {
        return assignments.detail(access,site,assignment,this::project);
    }
    public Load courier(DeliveryAssignments.CourierAccess access, UUID assignment) {
        return assignments.courierDetail(access,assignment,this::project);
    }
    private Load project(DeliveryAssignments.View view) {
        var full=view.assignment();
        var bindings=full.items().stream().map(DeliveryAssignments.Item::binding).toList();
        var result=new ArrayList<StationParcelReads.Label>(bindings.size());
        var issued=new StationParcelReads.DeliveryAssignmentAccess() {
            public void requireCurrent(Object actual){view.requireCurrent(actual);}
            public void requireAssigned(StationParcelReads.Binding binding){view.requireAssigned(binding);}
        };
        // The source's bounded batch is not the canonical load. Discover the
        // complete assignment first, then render every binding without truncation.
        for(int start=0;start<bindings.size();start+=100){
            var batch=bindings.subList(start,Math.min(start+100,bindings.size()));
            var projected=labels.deliveryAssignmentLabels(issued,batch);
            if(projected==null||!projected.stream().map(label->new StationParcelReads.Binding(label.parcelId(),label.shipmentId())).toList().equals(batch)) {
                throw new IllegalStateException("DELIVERY_ASSIGNMENT_LABELS_UNAVAILABLE");
            }
            for(var label:projected){
                if(!("AP-P-"+label.parcelId().toString().replace("-","")).equals(label.barcode())) {
                    throw new IllegalStateException("DELIVERY_ASSIGNMENT_LABELS_UNAVAILABLE");
                }
            }
            result.addAll(projected);
        }
        if(!full.equals(view.assignment()))throw new IllegalStateException("DELIVERY_ASSIGNMENT_CHANGED");
        return new Load(full,result);
    }
}

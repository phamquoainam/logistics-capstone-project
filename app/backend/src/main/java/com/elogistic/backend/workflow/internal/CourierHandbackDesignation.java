package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.HandbackStations;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Single-Parcel designation from committed failure facts; never a custody or receiving command. */
public final class CourierHandbackDesignation {
    public record Result(Optional<HandbackRequestReads.Designation> designation,boolean created) {}
    private final DataSource source;
    private final DeliveryFailureAccess.Selections selections;
    private final HandbackStations.Admission admission;
    private final HandbackRequestReads.Requests originals;
    private final CourierHandbackRequests requests;

    public CourierHandbackDesignation(DataSource source,DeliveryFailureAccess.Selections selections,
            HandbackStations.Admission admission,HandbackStations stations,HandbackRequestReads.Requests originals,
            FailedDeliveryCommands orders,CourierFailureAdmission.BookingCheck booking) {
        this.source=Objects.requireNonNull(source);this.selections=Objects.requireNonNull(selections);
        this.admission=Objects.requireNonNull(admission);this.originals=Objects.requireNonNull(originals);
        requests=new CourierHandbackRequests("TEST",stations,orders,booking);
    }

    public Result execute(CourierAccess actor,UUID station,Binding parcel,Revision assignment,UUID key,boolean lookup) {
        if(key==null||key.equals(new UUID(0,0)))throw new IllegalArgumentException("INVALID_KEY");
        return admission.withCurrent(actor,station,scope->selections.withCurrent(actor,station,parcel,assignment,selected->{
            var release=selected.effective();
            if(!release.binding().equals(parcel)||!release.assignment().equals(assignment)
                    ||!release.courierId().equals(actor.accountId()))throw new ScopeChanged();
            var resource=TransactionSynchronizationManager.getResource(source);
            var thread=Thread.currentThread();
            class Proof implements FailedDeliveryReads.Access {
                boolean live=true;
                public void requireCurrent(Object actual,FailedDeliveryReads.Release expected) {
                    if(!live||resource==null||actual!=resource||thread!=Thread.currentThread()
                            ||resource!=TransactionSynchronizationManager.getResource(source)||!release.equals(expected))
                        throw new ScopeChanged();
                    actor.requireCurrent(resource);scope.requireCurrent(resource);
                    requests.requireNonCod(actor,resource,release,()->scope.requireCurrent(resource),
                            ()->scope.requireCurrent(resource));
                }
            }
            var proof=new Proof();
            try {
                proof.requireCurrent(resource,release);
                var saved=originals.receipt(proof,release,key);
                if(lookup||saved.isPresent())return new Result(saved,false);
                var original=originals.input(proof,release,key);
                if(!original.release().equals(release))throw new ScopeChanged();
                var result=requests.request(actor,resource,scope,key,List.of(original));
                proof.requireCurrent(resource,release);
                return new Result(Optional.of(result),true);
            }finally{proof.live=false;}
        }));
    }
}

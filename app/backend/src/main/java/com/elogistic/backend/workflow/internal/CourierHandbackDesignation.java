package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.HandbackStations;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The selected parcel anchors a server-resolved failure group. Designation never moves custody. */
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
            if(resource==null)throw new ScopeChanged();
            Runnable current=()->{
                if(thread!=Thread.currentThread() || resource!=TransactionSynchronizationManager.getResource(source))
                    throw new ScopeChanged();
                actor.requireCurrent(resource);
                scope.requireCurrent(resource);
            };
            current.run();
            var group=requests.group(actor,resource,release,current,current);
            List<Release> members=group.stream().map(binding->{
                if(binding.equals(parcel))return release;
                return selections.withCurrent(actor,station,binding,assignment,other->{
                    var item=other.effective();
                    if(!binding.equals(item.binding())||!assignment.equals(item.assignment())
                            ||!release.courierId().equals(item.courierId())||!release.movementId().equals(item.movementId())
                            ||other.approval().isPresent()||selected.approval().isPresent())throw new ScopeChanged();
                    return item;
                });
            }).toList();
            class Proof implements FailedDeliveryReads.Access {
                boolean live=true;
                public void requireCurrent(Object actual,Release expected) {
                    if(!live||actual!=resource||!members.contains(expected))throw new ScopeChanged();
                    current.run();
                    if(!group.equals(requests.group(actor,resource,expected,current,current)))throw new ScopeChanged();
                }
            }
            var proof=new Proof();
            try {
                proof.requireCurrent(resource,release);
                var saved=originals.receipt(proof,release,key);
                saved.ifPresent(receipt->{
                    if(!receipt.station().id().equals(station)||receipt.request().version()!=1
                            ||!receipt.items().stream().map(HandbackRequestReads.Item::release).toList().equals(members))
                        throw new ScopeChanged();
                    requests.verifyReceipt(resource,scope,proof,receipt);
                });
                if(lookup||saved.isPresent())return new Result(saved,false);
                var input=members.stream().map(member->{
                    var original=originals.input(proof,member,key);
                    if(!original.release().equals(member))throw new ScopeChanged();
                    return original;
                }).toList();
                var result=requests.request(actor,resource,scope,key,input);
                proof.requireCurrent(resource,release);
                if(!result.station().id().equals(station))throw new ScopeChanged();
                return new Result(Optional.of(result),true);
            }finally{proof.live=false;}
        }));
    }
}

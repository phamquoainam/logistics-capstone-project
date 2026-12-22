package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import static com.elogistic.backend.orders.api.CourierDeliveryCompletions.Code.*;

/** Orders locks precede the live Dispatch proof. No external I/O or escaped View.
 * Upload's short committed permit is deliberately distinct from either DB View. */
@Component @Profile("customer & identity")
public final class CourierDeliveryCompletionCommands {
    public interface Access extends CourierDeliveryCompletions.Access, ReleasedDeliveryAssignments.CourierAccess {}
    private final CourierDeliveryCompletions completions;
    private final ReleasedDeliveryAssignments released;
    @FunctionalInterface
    public interface RecordedSuccessor {
        void verify(Access courier, Object resource, UUID site, Release original, Release effective,
                    Revision history, Revision decision);
    }

    private final RecordedSuccessor successor;

    @org.springframework.beans.factory.annotation.Autowired
    public CourierDeliveryCompletionCommands(CourierDeliveryCompletions completions, ReleasedDeliveryAssignments released) {
        this(completions, released, (actor,resource,site,original,effective,history,decision) -> {
            throw failure(STATE_CONFLICT);
        });
    }

    /** Explicit TEST composition with Dispatch.requireRecordedSuccessor. No automatic activation. */
    public CourierDeliveryCompletionCommands(CourierDeliveryCompletions completions, ReleasedDeliveryAssignments released,
                                              RecordedSuccessor successor) {
        this.completions=Objects.requireNonNull(completions);
        this.released=Objects.requireNonNull(released);
        this.successor=Objects.requireNonNull(successor);
    }
    public CourierDeliveryCompletions.ReservationBinding reservationBinding(Access access,UUID assignment,UUID parcel,UUID pod) {
        return completions.reservationBinding(access,assignment,parcel,pod);
    }
    public CourierDeliveryCompletions.NativeDetail detail(Access access,CourierDeliveryCompletions.Reference reference,StationParcelReads.Binding binding) {
        return pending(access,reference,binding,1,(p,proof)->CourierDeliveryCompletions.NativeDetail.from(p.detail()));
    }
    /** GET-only projection. Mutations and their replay receipts use NativeDetail unchanged. */
    public record Destination(CourierDeliveryCompletions.NativeDetail detail,
                              CourierDeliveryCompletions.DeliveryAddress deliveryAddress) {
        @Override public String toString() { return "Destination[redacted]"; }
    }
    public Destination destination(Access access, CourierDeliveryCompletions.Reference reference,
                                   StationParcelReads.Binding binding) {
        String environment = access.environment();
        if (!"TEST".equals(environment) && !"LOCAL".equals(environment)) throw failure(AUTHORITY_REQUIRED);
        return pending(access, reference, binding, 1, (p, proof) -> {
            proof.requireExact(reference, binding);
            var detail = p.detail();
            if (!reference.equals(detail.reference()) || !binding.equals(detail.binding())) throw failure(SOURCE_UNAVAILABLE);
            var address = p.deliveryAddress(proof);
            proof.requireExact(reference, binding);
            if (address == null || address.isPresent() != (detail.state() == TerminalDeliveryFacts.State.NONE)
                    || !detail.equals(p.detail())) throw failure(SOURCE_UNAVAILABLE);
            return new Destination(CourierDeliveryCompletions.NativeDetail.from(detail), address.orElse(null));
        });
    }
    public CourierDeliveryCompletions.NativeReservation reserve(Access access,CourierDeliveryCompletions.Reference reference,
            StationParcelReads.Binding binding,long version,UUID key,CourierDeliveryCompletions.Content content) {
        return pending(access,reference,binding,version,(p,proof)->CourierDeliveryCompletions.NativeReservation.from(p.reservePod(key,content,proof)));
    }
    public CourierDeliveryCompletions.UploadPermit uploadPermit(Access access,CourierDeliveryCompletions.ReservationBinding original,long version) {
        if(version!=original.originalCompletionVersion())throw failure(PRECONDITION_STALE);
        return pending(access,original.reference(),original.binding(),version,(p,proof)->p.uploadPermit(original.podId(),proof));
    }
    public CourierDeliveryCompletions.NativeAcceptedPod accept(Access access,CourierDeliveryCompletions.ReservationBinding original,
            long version,UUID key,CourierDeliveryCompletions.UploadPermit permit,CourierDeliveryCompletions.InspectedPod inspected) {
        if(version!=original.originalCompletionVersion())throw failure(PRECONDITION_STALE);
        return pending(access,original.reference(),original.binding(),version,(p,proof)->{
            if(!original.podId().equals(permit.reservationId()))throw failure(AUTHORITY_REQUIRED);
            var receipt=p.acceptCleanPod(key,permit,inspected,proof);
            var detail=p.detail();
            if(!original.podId().equals(detail.acceptedPodId()))throw failure(SOURCE_UNAVAILABLE);
            receipt.requireBinding(CourierDeliveryCompletions.Operation.ACCEPT,key,original.podId(),original.binding().parcelId());
            return new CourierDeliveryCompletions.NativeAcceptedPod(original.podId(),receipt.committedVersion(),receipt.recordedAt(),receipt);
        });
    }
    public CourierDeliveryCompletions.NativeCompletion complete(Access access,CourierDeliveryCompletions.Reference reference,
            StationParcelReads.Binding binding,long version,UUID key,UUID pod,boolean delivered) {
        if(!delivered)throw failure(VALIDATION_FAILED);
        return pending(access,reference,binding,version,(p,proof)->{
            var receipt=p.complete(key,pod,true,proof);
            return new CourierDeliveryCompletions.NativeCompletion(CourierDeliveryCompletions.NativeDetail.from(p.detail()),receipt);
        });
    }
    private <T>T pending(Access access,CourierDeliveryCompletions.Reference reference,StationParcelReads.Binding binding,
            long version,BiFunction<CourierDeliveryCompletions.Pending,CourierDeliveryCompletions.ReleasedProof,T> work) {
        Object[] original={null};var thread=Thread.currentThread();boolean[] live={true};
        Access observed=new Access(){
            public UUID accountId(){return access.accountId();}public UUID sessionId(){return access.sessionId();}
            public long securityVersion(){return access.securityVersion();}public UUID requestId(){return access.requestId();}
            public String environment(){return access.environment();}
            public void requireCurrent(Object resource){
                if(!live[0]||Thread.currentThread()!=thread||resource==null||original[0]!=null&&original[0]!=resource)throw failure(AUTHORITY_REQUIRED);
                access.requireCurrent(resource);original[0]=resource;
            }
        };
        try {
            return completions.withPending(observed,reference,binding,version,p->{
                if(original[0]==null)throw failure(SOURCE_UNAVAILABLE);
                p.requireCurrent(original[0]);
                return released.withCurrent(observed,new StationDeliveryRelease.Reference(reference.assignmentId(),reference.assignmentVersion()),binding,view->{
                    var snapshot=view.snapshot();
                    var item=snapshot.items().stream().filter(i->i.binding().equals(binding)).findFirst().orElseThrow(()->failure(RESOURCE_NOT_FOUND));
                    if(!snapshot.reference().assignmentId().equals(reference.assignmentId())||snapshot.reference().assignmentVersion()!=reference.assignmentVersion()
                        ||!snapshot.courierId().equals(observed.accountId())||!binding.equals(view.binding()))throw failure(AUTHORITY_REQUIRED);
                    var proof=new CourierDeliveryCompletions.ReleasedProof(){
                        public void requireCurrent(Object resource){
                            observed.requireCurrent(resource);p.requireCurrent(resource);view.requireCurrent(resource);view.requireReleased(binding);
                            if(!snapshot.equals(view.snapshot()))throw failure(PRECONDITION_STALE);
                        }
                        private void current(){requireCurrent(original[0]);}
                        public void requireExact(CourierDeliveryCompletions.Reference exact,StationParcelReads.Binding selected){
                            current();if(!reference.equals(exact)||!binding.equals(selected))throw failure(RESOURCE_NOT_FOUND);
                        }
                        public UUID courierId(){current();return snapshot.courierId();}
                        public UUID siteId(){current();return snapshot.siteId();}
                        public UUID releaseMovementId(){current();return snapshot.movementId();}
                        public long currentCustodyVersion(){current();return item.custodyVersion();}
                        public void requireRecordedSuccessor(Object resource, Release first, Release effective,
                                                             Revision history, Revision decision) {
                            requireCurrent(resource);
                            if (!"TEST".equals(observed.environment()) || snapshot.items().size()!=1
                                    || reference.assignmentVersion()!=1 || history.version()!=3 || decision.version()!=3
                                    || !reference.assignmentId().equals(effective.assignment().id())
                                    || effective.assignment().version()!=1 || !binding.equals(effective.binding())
                                    || !snapshot.courierId().equals(effective.courierId())
                                    || !snapshot.movementId().equals(effective.movementId())
                                    || item.custodyVersion()!=effective.custodyVersion())
                                throw failure(STATE_CONFLICT);
                            successor.verify(observed,resource,snapshot.siteId(),first,effective,history,decision);
                            requireCurrent(resource);
                        }
                    };
                    proof.requireCurrent(original[0]);
                    return work.apply(p,proof);
                });
            });
        }finally{live[0]=false;}
    }
    private static CourierDeliveryCompletions.Failure failure(CourierDeliveryCompletions.Code code){return new CourierDeliveryCompletions.Failure(code);}
}

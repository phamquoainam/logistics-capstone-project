package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Orders predicate of OPS-09.a only. CLEAR here never means dispatch eligible. */
public final class DestinationRestrictionChecks {
    public sealed interface Result permits Verified, Unavailable {}
    public record Verified(DeliveryRestrictionReads.Snapshot source,
                           List<DeliveryRestrictionReads.Reason> blockers) implements Result {
        public Verified { Objects.requireNonNull(source); blockers=List.copyOf(blockers); }
    }
    public record Unavailable(DeliveryRestrictionReads.UnavailableReason reason) implements Result {
        public Unavailable { Objects.requireNonNull(reason); }
    }
    private final DeliveryRestrictionReads source;
    private final DeliveryRestrictionReads.Policy policy;

    /** Policy applicability must already be enforced by the owning provider.
     * A missing provider/policy stays unavailable; this class creates no source. */
    public DestinationRestrictionChecks(DeliveryRestrictionReads source, DeliveryRestrictionReads.Policy policy) {
        this.source=source;this.policy=policy;
    }

    /** Source readiness for an issued physical page, including zero holdings.
     * This is not a Parcel predicate, CLEAR or eligibility. The physical issuer
     * and Orders provider retain their private checks through transaction commit. */
    public <T>T readAvailability(StationParcelReads.Access access,
                                Function<DeliveryRestrictionReads.Availability,T> projection) {
        Objects.requireNonNull(access);Objects.requireNonNull(projection);
        if(source==null||policy==null)
            throw new IllegalStateException("DELIVERY_RESTRICTION_SOURCE_UNAVAILABLE");
        Object[] physicalResource={null};var thread=Thread.currentThread();
        var issued=new StationParcelReads.Access(){
            public void requireCurrent(Object actual){
                if(actual==null||Thread.currentThread()!=thread
                    ||physicalResource[0]!=null&&physicalResource[0]!=actual)
                    throw new IllegalStateException("DELIVERY_RESTRICTION_RESOURCE_INVALID");
                access.requireCurrent(actual);physicalResource[0]=actual;
            }
            public void requireHeld(StationParcelReads.Binding binding){
                throw new IllegalStateException("DELIVERY_RESTRICTION_BINDING_INVALID");
            }
        };
        return source.readAvailability(issued,view->{
            if(view==null||physicalResource[0]==null)
                throw new IllegalStateException("DELIVERY_RESTRICTION_SOURCE_UNAVAILABLE");
            Object resource=physicalResource[0];
            view.requireCurrent(resource);issued.requireCurrent(resource);
            DeliveryRestrictionReads.Availability availability=view.result();
            if(availability==null)
                availability=new DeliveryRestrictionReads.SourceUnavailable(
                    DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE);
            else if(availability instanceof DeliveryRestrictionReads.SourceAvailable available
                    &&!policy.equals(available.policy()))
                availability=new DeliveryRestrictionReads.SourceUnavailable(
                    DeliveryRestrictionReads.UnavailableReason.POLICY_INCOMPATIBLE);
            T result=projection.apply(availability);
            view.requireCurrent(resource);issued.requireCurrent(resource);
            return result;
        });
    }

    /** All projections run inside the owning source callback. The actual resource
     * is observed only after the provider proves it to the issued public Access;
     * workflow never obtains a ConnectionHolder/DataSource. No snapshot is later write authority.
     * The provider retains its own transaction-time source/writer protocol. */
    public <T>T read(StationParcelReads.Access access, StationParcelReads.Binding binding,
                    Function<Result,T> projection) {
        Objects.requireNonNull(access);Objects.requireNonNull(binding);Objects.requireNonNull(projection);
        // The genuine issued held check itself revalidates its owning resource.
        access.requireHeld(binding);
        if(source==null||policy==null){
            T result=projection.apply(new Unavailable(source==null
                ?DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE
                :DeliveryRestrictionReads.UnavailableReason.POLICY_UNAVAILABLE));
            access.requireHeld(binding);return result;
        }
        Object[] physicalResource={null};var thread=Thread.currentThread();
        var issued=new StationParcelReads.Access(){
            public void requireCurrent(Object actual){
                if(actual==null||Thread.currentThread()!=thread
                    ||physicalResource[0]!=null&&physicalResource[0]!=actual)
                    throw new IllegalStateException("DELIVERY_RESTRICTION_RESOURCE_INVALID");
                access.requireCurrent(actual);
                physicalResource[0]=actual;
            }
            public void requireHeld(StationParcelReads.Binding supplied){
                if(Thread.currentThread()!=thread||!binding.equals(supplied))
                    throw new IllegalStateException("DELIVERY_RESTRICTION_BINDING_INVALID");
                access.requireHeld(supplied);
            }
        };
        return source.read(issued,binding,view->{
            if(view==null||physicalResource[0]==null)
                throw new IllegalStateException("DELIVERY_RESTRICTION_SOURCE_UNAVAILABLE");
            Object resource=physicalResource[0];
            view.requireCurrent(resource);issued.requireCurrent(resource);issued.requireHeld(binding);
            Result assessment=assess(binding,view.result());
            T result=projection.apply(assessment);
            view.requireCurrent(resource);
            issued.requireCurrent(resource);issued.requireHeld(binding);
            return result;
        });
    }

    private Result assess(StationParcelReads.Binding binding,DeliveryRestrictionReads.Result result) {
        if(result==null)return new Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE);
        if(result instanceof DeliveryRestrictionReads.Unavailable absent)return new Unavailable(absent.reason());
        var snapshot=((DeliveryRestrictionReads.Available)result).snapshot();
        // A foreign row is an authority/source-binding failure, never a successful
        // unknown response containing another Shipment's metadata.
        if(!binding.equals(snapshot.binding()))throw new IllegalStateException("DELIVERY_RESTRICTION_BINDING_INVALID");
        if(!policy.equals(snapshot.policy()))return new Unavailable(DeliveryRestrictionReads.UnavailableReason.POLICY_INCOMPATIBLE);
        var blockers=new ArrayList<DeliveryRestrictionReads.Reason>();
        if(!check(snapshot.restriction(),List.of(DeliveryRestrictionReads.Reason.ACTIVE_RESTRICTION),blockers)
            ||!check(snapshot.hold(),List.of(DeliveryRestrictionReads.Reason.ACTIVE_HOLD),blockers)
            ||!check(snapshot.cancellation(),List.of(DeliveryRestrictionReads.Reason.EFFECTIVE_CANCELLATION,
                DeliveryRestrictionReads.Reason.BLOCKING_PENDING_CANCELLATION),blockers)
            ||!check(snapshot.returnDisposition(),List.of(DeliveryRestrictionReads.Reason.ACTIVE_RETURN),blockers))
            return new Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE);
        return new Verified(snapshot,blockers);
    }

    private static boolean check(DeliveryRestrictionReads.Check check,List<DeliveryRestrictionReads.Reason> blocking,
                                 List<DeliveryRestrictionReads.Reason> blockers) {
        return switch(check.disposition()){
            case CLEAR -> check.reason()==DeliveryRestrictionReads.Reason.NONE;
            case NOT_APPLICABLE -> check.reason()==DeliveryRestrictionReads.Reason.NOT_APPLICABLE_BY_POLICY;
            case BLOCKING -> { boolean valid=blocking.contains(check.reason());if(valid)blockers.add(check.reason());yield valid; }
        };
    }
}

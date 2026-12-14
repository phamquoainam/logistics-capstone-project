package com.elogistic.backend.orders.api;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Orders facts only: this port never grants Dispatch eligibility or write authority. */
public interface DeliveryRestrictionReads {
    String SCHEMA = "ORDERS_DELIVERY_RESTRICTIONS_1";
    enum Disposition { CLEAR, BLOCKING, NOT_APPLICABLE }
    enum Reason {
        NONE, ACTIVE_RESTRICTION, ACTIVE_HOLD, EFFECTIVE_CANCELLATION,
        BLOCKING_PENDING_CANCELLATION, ACTIVE_RETURN, NOT_APPLICABLE_BY_POLICY
    }
    enum UnavailableReason {
        SOURCE_UNAVAILABLE, SOURCE_INCOMPLETE, POLICY_UNAVAILABLE,
        POLICY_INCOMPATIBLE, SOURCE_STALE, OUTSIDE_POLICY_SCOPE
    }
    record Policy(String reference, String version) {
        public Policy {
            if (reference == null || reference.isBlank() || version == null || version.isBlank())
                throw new IllegalArgumentException("RESTRICTION_POLICY_REQUIRED");
        }
    }
    record Check(Disposition disposition, Reason reason) {
        public Check {
            Objects.requireNonNull(disposition); Objects.requireNonNull(reason);
            if ((disposition == Disposition.CLEAR) != (reason == Reason.NONE)
                || (disposition == Disposition.NOT_APPLICABLE) != (reason == Reason.NOT_APPLICABLE_BY_POLICY))
                throw new IllegalArgumentException("RESTRICTION_DISPOSITION_INVALID");
        }
    }
    /** A complete, exact-Parcel source revision; absence is represented by Unavailable. */
    record Snapshot(StationParcelReads.Binding binding, UUID sourceReference, long revision,
                    Policy policy, Check restriction, Check hold, Check cancellation, Check returnDisposition) {
        public Snapshot {
            Objects.requireNonNull(binding); Objects.requireNonNull(sourceReference);
            Objects.requireNonNull(policy); Objects.requireNonNull(restriction); Objects.requireNonNull(hold);
            Objects.requireNonNull(cancellation); Objects.requireNonNull(returnDisposition);
            if (sourceReference.equals(new UUID(0, 0)) || revision < 1)
                throw new IllegalArgumentException("RESTRICTION_SOURCE_REQUIRED");
        }
    }
    sealed interface Result permits Available, Unavailable {}
    record Available(Snapshot snapshot) implements Result {
        public Available { Objects.requireNonNull(snapshot); }
    }
    record Unavailable(UnavailableReason reason) implements Result {
        public Unavailable { Objects.requireNonNull(reason); }
    }
    interface View {
        Result result();
        /** Same live owning transaction, resource, thread and current source/policy. */
        void requireCurrent(Object physicalResource);
    }
    /** Source/policy readiness only; never a Parcel snapshot, CLEAR or eligibility. */
    sealed interface Availability permits SourceAvailable, SourceUnavailable {}
    record SourceAvailable(String schemaVersion, Policy policy) implements Availability {
        public SourceAvailable {
            if (!SCHEMA.equals(schemaVersion)) throw new IllegalArgumentException("RESTRICTION_SCHEMA_INVALID");
            Objects.requireNonNull(policy);
        }
    }
    record SourceUnavailable(UnavailableReason reason) implements Availability {
        public SourceUnavailable { Objects.requireNonNull(reason); }
    }
    interface AvailabilityView {
        Availability result();
        void requireCurrent(Object physicalResource);
    }
    /**
     * Metadata-only attestation for an issued, authorized physical page, including
     * zero held bindings. The same live transaction/resource/thread and current
     * native Site authority remain mandatory. No fake binding or requireHeld
     * call is needed here; every nonempty Parcel still requires read below.
     * Legacy providers fail closed instead of asserting availability from bean
     * presence. The issuer retains its private authority recheck through commit;
     * the owning provider rechecks its source/policy without an expired Access.
     */
    default <T> T readAvailability(StationParcelReads.Access access, Function<AvailabilityView, T> projection) {
        throw new IllegalStateException("DELIVERY_RESTRICTION_SOURCE_UNAVAILABLE");
    }
    /**
     * Exact existing restriction facts under the distinct current Dispatch-issued
     * reroute Trip proof, including a genuine Courier-held load. Never fabricate
     * Site holding or infer CLEAR from availability. Same writable READ_COMMITTED
     * resource/thread/Connection and exact Trip binding before/after the callback;
     * the issuer retains private Trip/authority checks and locks through commit.
     * The provider retains private source/policy checks without reusing an expired
     * public TripAccess. Existing View/dispositions/policy/locking are unchanged.
     * Legacy providers fail closed; this method issues no authority or mutation.
     */
    default <T> T readForTrip(StationParcelRoutingReads.TripAccess access,
            StationParcelReads.Binding binding, Function<View, T> projection) {
        throw new IllegalStateException("DELIVERY_RESTRICTION_SOURCE_UNAVAILABLE");
    }
    /**
     * Access is an issued current-held Operations proof, not caller-authored IDs.
     * A provider must recheck it and the source at read/commit. A returned source
     * revision is historical evidence, never authority for later assignment/release.
     */
    <T> T read(StationParcelReads.Access access, StationParcelReads.Binding binding, Function<View, T> projection);
}

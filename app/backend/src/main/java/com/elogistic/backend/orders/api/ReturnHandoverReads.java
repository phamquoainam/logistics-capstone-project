package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** T14 after authorized return, distinct from BC-077 Station handback and RETURN_REVIEW.
 * Internal observations only. No address, contact, role label, barcode or money. */
public interface ReturnHandoverReads {
    /** Exact frozen origin, not today's sender address or an inferred receiving depot. */
    sealed interface Origin permits DropOff, Pickup {}
    record DropOff(Revision originalStation) implements Origin {
        public DropOff { Objects.requireNonNull(originalStation); }
    }
    /** The original Pickup request revision identifies the frozen pickup point, not its receiving Station. */
    record Pickup(Revision originalRequest) implements Origin {
        public Pickup { Objects.requireNonNull(originalRequest); }
    }

    sealed interface Sender permits Personal, Business {}
    record Personal(UUID ownerId) implements Sender {
        public Personal { id(ownerId); }
        @Override public String toString() { return "Personal[redacted]"; }
    }
    record Business(UUID organizationId, UUID facilityId) implements Sender {
        public Business { id(organizationId); id(facilityId); }
        @Override public String toString() { return "Business[redacted]"; }
    }

    /** Preparation is the immutable pre-BOOK draft/preparation revision, never the latest edit. */
    record Booking(Revision preparation, UUID quoteId, UUID shipmentId, Sender sender, Origin origin) {
        public Booking {
            Objects.requireNonNull(preparation);
            id(quoteId);
            id(shipmentId);
            Objects.requireNonNull(sender);
            Objects.requireNonNull(origin);
        }
        @Override public String toString() { return "ReturnBooking[redacted]"; }
    }

    /** Only a genuine, versioned Orders return decision can identify this exact handover set. */
    record Decision(Revision authorization, Booking booking, List<Binding> parcels) {
        public Decision {
            Objects.requireNonNull(authorization);
            Objects.requireNonNull(booking);
            parcels = exact(booking.shipmentId(), parcels);
        }
        @Override public String toString() { return "ReturnDecision[redacted]"; }
    }

    /** Identity verified by the owning workflow. Matching IDs alone never prove authorization. */
    record Recipient(UUID accountId, Sender scope) {
        public Recipient { id(accountId); Objects.requireNonNull(scope); }
        @Override public String toString() { return "ReturnRecipient[redacted]"; }
    }

    sealed interface Result permits Unavailable, Current {}
    record Unavailable(DeliveryRestrictionReads.UnavailableReason reason) implements Result {
        public Unavailable { Objects.requireNonNull(reason); }
    }
    record Current(Decision decision, Recipient recipient) implements Result {
        public Current {
            var sender = decision.booking().sender();
            if (!sender.equals(recipient.scope())
                    || sender instanceof Personal p && !p.ownerId().equals(recipient.accountId()))
                throw new SecurityException("RETURN_RECIPIENT_MISMATCH");
        }
        @Override public String toString() { return "CurrentReturn[redacted]"; }
    }

    /** Current original-requester admission, issued by workflow using owning Identity/Merchant ports.
     * The issuer retains private subject/membership/permission checks through commit;
     * this never creates a session, role, mandate or Return decision. */
    record OriginalRequester(UUID accountId, UUID organizationId, UUID facilityId) {
        public OriginalRequester { id(accountId);id(organizationId);id(facilityId); }
        @Override public String toString(){return "OriginalReturnRequester[redacted]";}
    }
    interface RequesterAccess {
        void requireCurrent(Object resource, OriginalRequester requester);
        default void requirePersonal(Object resource, Personal owner) {
            throw new IllegalStateException("RETURN_REQUESTER_UNAVAILABLE");
        }
    }

    /** Current approved disposition and complete owning source coverage, not physical custody.
     * The owning source retains private locks/checks after admission callbacks expire. */
    interface Approval {
        void requireApproved(Object resource, Revision action, UUID shipmentId, List<UUID> parcels);
        /** Select the reverse coverage reader only for an exact, currently approved Drop-off load.
         * Dispatch independently verifies the committed Trip plan before releasing any parcel. */
        default boolean approvedDropOffLeg(StationParcelReads.Access access, List<Binding> load, Revision destination) {
            throw new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");
        }
        /** Internal discovery of immutable resources from the same current approved source.
         * Dispatch must still check the actual recipient/Station before HTTP disclosure. */
        default Decision approved(Object resource, Revision action, UUID shipmentId) {
            throw new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");
        }
    }

    interface Access {
        /** Trusted workflow only. Verify actor, operation, exact scope and authority before lookup. */
        void requireCurrent(Object resource, Revision authorization);
        /** Verify the actual recipient with Identity and, for Business, active membership and
         * the specific receiving permission on both Organization and Facility. Check physical
         * point eligibility, current holder, exact set and applicable holds/restrictions/disputes. */
        void requireHandover(Object resource, Current current);
    }

    interface View {
        Result result();
        void requireCurrent(Object resource);
        /** Actual independently verified observations, never an issuance or mutation primitive. */
        void requireExact(Object resource, Origin point, UUID verifiedRecipient, List<Binding> actual);
    }

    /** Same transaction/connection/thread. Verify current authorization, immutable Booking
     * and original point, Parcel membership and verified recipient before disclosure.
     * Retain private checks and locks through commit after the public callback expires.
     * Missing/incompatible evidence can never be Current. No mutation or RETURNED event. */
    <T> T read(Access access, Revision authorization, Function<View, T> projection);

    private static List<Binding> exact(UUID shipment, List<Binding> parcels) {
        var copy = List.copyOf(parcels);
        var seen = new HashSet<UUID>();
        if (copy.isEmpty()) throw new IllegalArgumentException("RETURN_EMPTY_SET");
        for (var binding : copy) {
            id(binding.parcelId());
            if (!shipment.equals(binding.shipmentId()) || !seen.add(binding.parcelId()))
                throw new IllegalArgumentException("RETURN_INVALID_SET");
        }
        return copy.stream().sorted(Comparator.comparing(Binding::parcelId)).toList();
    }

    private static void id(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("RETURN_ID_REQUIRED");
    }
}

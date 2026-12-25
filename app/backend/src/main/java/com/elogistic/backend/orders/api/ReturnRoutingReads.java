package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.Decision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.Origin;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** T14 reverse planning only. No recipient, requester, account, address, fee or custody mutation. */
public interface ReturnRoutingReads {
    /** Authorization is the Orders action ID and its decided revision. A request is never enough. */
    record Selection(Revision authorization, UUID shipmentId, List<Binding> parcels) {
        public Selection {
            if (Objects.requireNonNull(authorization).version() < 2) throw invalid();
            id(shipmentId);
            parcels = List.copyOf(parcels);
            var seen = new HashSet<UUID>();
            if (parcels.isEmpty()) throw invalid();
            for (var parcel : parcels) {
                id(parcel.parcelId());
                if (!shipmentId.equals(parcel.shipmentId()) || !seen.add(parcel.parcelId())) throw invalid();
            }
            parcels = parcels.stream().sorted(Comparator.comparing(Binding::parcelId,
                    (a,b) -> a.toString().compareTo(b.toString()))).toList();
        }
        @Override public String toString() { return "ReturnRoutingSelection[redacted]"; }
    }

    /** The preparation and quote identify the original Booking. Never infer an origin from a holder. */
    record Route(Selection selection, Revision preparation, UUID quoteId, Origin origin) {
        public Route {
            Objects.requireNonNull(selection);
            Objects.requireNonNull(preparation);
            id(quoteId);
            Objects.requireNonNull(origin);
        }
        public static Route from(Decision decision) {
            var booking = decision.booking();
            return new Route(new Selection(decision.authorization(),booking.shipmentId(),decision.parcels()),
                    booking.preparation(),booking.quoteId(),booking.origin());
        }
        @Override public String toString() { return "ReturnRoute[redacted]"; }
    }

    /** Immutable booked metadata for validating an independently published reverse Network leg.
     * This does not reverse a Quote, reprice freight or select a destination/route. */
    record BookedRoute(Selection selection, String serviceCode, String datasetVersion,
                       String originCode, String destinationCode, String dropOffCode, Origin origin) {
        public BookedRoute {
            Objects.requireNonNull(selection);
            if (selection.authorization().version()!=2 || serviceCode==null
                    || !serviceCode.matches("[A-Z][A-Z0-9_]{0,31}")
                    || datasetVersion==null || datasetVersion.isBlank()
                    || originCode==null || originCode.isBlank()
                    || destinationCode==null || destinationCode.isBlank()
                    || dropOffCode==null || !dropOffCode.matches("[A-Z0-9][A-Z0-9-]{0,31}")
                    || origin==null) throw invalid();
        }
        @Override public String toString() { return "ReturnBookedRoute[redacted]"; }
    }
    interface Services {
        /** Same admitted Orders view. Pricing resolves only the exact historical tariff version;
         * no fee, current tariff or customer address is disclosed. Missing source denies. */
        <T> T withBookedRoute(Access access, Selection selection,
                              java.util.function.BiFunction<View,BookedRoute,T> work);
    }

    /** For the physical owner's private comparison only. Not part of the public planning result. */
    record Handback(Binding parcel, Revision designation, UUID receiptId) {
        public Handback {
            id(parcel.parcelId());
            id(parcel.shipmentId());
            Objects.requireNonNull(designation);
            id(receiptId);
        }
        @Override public String toString() { return "ReturnHandback[redacted]"; }
    }

    interface Access {
        /** Owning admission must retain private session, duty and exact scope guards through commit. */
        void requireCurrent(Object resource, Selection selection);
        /** Underlying actor from the current OPS session. Never a role, client field or session ID.
         * The issuer retains this identity and planning duty independently through commit. */
        UUID plannerId(Object resource, Selection selection);
        /** Verify each committed receipt against its parcel and designation. Retain guards for
         * original point, operational eligibility, holder and blocking conditions through commit. */
        void requirePlanning(Object resource, Route route, List<Handback> handbacks);
    }

    interface View {
        Route requireCurrent(Object resource, Selection expected);
    }

    /** One issued transaction. The view expires at callback exit. A copied route is never authority. */
    <T> T withCurrent(Access access, Selection selection, Function<View,T> work);

    private static void id(UUID id) {
        if (id == null || id.equals(new UUID(0,0))) throw invalid();
    }
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("RETURN_ROUTE_BINDING_INVALID");
    }
}

package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CourierCodCollections.Confirmation;
import com.elogistic.backend.finance.api.CourierCodCollections.Evidence;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.util.Map;
import java.util.Objects;

/**
 * Cross-check only for a NEW collection. The owner must resolve the grouped attempt
 * independently and hold all Orders locks before acquiring Dispatch proofs. Never
 * reopen a per-item transaction here or use these observations to authorize a write.
 */
final class CourierCodDelivery {
    private CourierCodDelivery() {}

    record Parcel(CourierDeliveryCompletions.View orders, CourierDeliveryCompletions.ReleasedProof release) {
        Parcel {
            Objects.requireNonNull(orders);
            Objects.requireNonNull(release);
        }

        void requireCurrent(Object resource) {
            orders.requireCurrent(resource);
            release.requireCurrent(resource);
        }

        @Override public String toString() { return "CodParcel[redacted]"; }
    }

    /** Called inside the owning callbacks. No proof escapes and no POD substitutes for cash. */
    static void requireConsistent(Object resource, Confirmation command, Evidence currentAttempt,
                                  Map<Binding, Parcel> issued) {
        if (resource == null || command == null || currentAttempt == null || issued == null)
            throw new IllegalStateException("COD_SOURCE_UNAVAILABLE");
        if (!command.evidence().equals(currentAttempt))
            throw new IllegalStateException("COD_ATTEMPT_MISMATCH");

        var delivery = command.delivery();
        var assignment = new CourierDeliveryCompletions.Reference(
                delivery.assignment().id(), delivery.assignment().version());
        var scope = Map.copyOf(issued);
        if (scope.size() != delivery.parcels().size())
            throw new IllegalStateException("COD_INCOMPLETE_DELIVERY");

        // Confirmation enforces the same unique Parcel IDs in canonical order on both sides.
        for (int i = 0; i < delivery.parcels().size(); i++) {
            var item = delivery.parcels().get(i);
            var binding = new Binding(item.parcelId(), delivery.shipmentId());
            var parcel = scope.get(binding);
            if (parcel == null) throw new IllegalStateException("COD_INCOMPLETE_DELIVERY");
            parcel.requireCurrent(resource);
            var release = parcel.release();
            release.requireExact(assignment, binding);
            if (!delivery.courierId().equals(release.courierId()) || !delivery.siteId().equals(release.siteId())
                    || !item.movementId().equals(release.releaseMovementId())
                    || item.custodyVersion() != release.currentCustodyVersion())
                throw new IllegalStateException("COD_RELEASE_MISMATCH");

            var detail = parcel.orders().detail();
            var pod = currentAttempt.pods().get(i);
            if (detail == null || !assignment.equals(detail.reference()) || !binding.equals(detail.binding())
                    || detail.state() != TerminalDeliveryFacts.State.NONE || detail.completionVersion() != 1
                    || !pod.podId().equals(detail.acceptedPodId()))
                throw new IllegalStateException("COD_POD_MISMATCH");
        }
        // A revocation during a later Parcel check also invalidates earlier observations.
        scope.values().forEach(parcel -> parcel.requireCurrent(resource));
    }
}

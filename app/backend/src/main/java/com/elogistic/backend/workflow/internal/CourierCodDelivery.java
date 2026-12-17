package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.finance.api.CourierCodCollections;
import com.elogistic.backend.finance.api.RemittanceDeliveryEvidence;
import com.elogistic.backend.orders.api.OriginalCodDeliveryReads;
import java.util.UUID;
import com.elogistic.backend.finance.api.CourierCodCollections.Confirmation;
import com.elogistic.backend.finance.api.CourierCodCollections.Evidence;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.util.Map;
import java.util.Objects;

/**
 * Separate original receipt recovery from checks for a NEW collection. The owner must resolve the grouped attempt
 * independently and hold all Orders locks before acquiring Dispatch proofs. Never
 * reopen a per-item transaction here or use these observations to authorize a write.
 */
final class CourierCodDelivery {
    private CourierCodDelivery() {}

    /** For OriginalAccess only. Identity and site come from current admission.
     * Group and obligation must come from the Finance receipt, never from an HTTP body. */
    static CourierCodCollections.CompletedLoad originalLoad(
            Object resource, OriginalCodDeliveryReads history, OriginalCodDeliveryReads.Access access,
            UUID courier, UUID site, UUID group, UUID obligation) {
        if (resource == null || access == null) throw new IllegalStateException("COD_AUTHORITY_REQUIRED");
        var items = history.requireCompleted((bound, env, actor, station, attempt, debt) -> {
            if (bound != resource || !courier.equals(actor) || !site.equals(station)
                    || !group.equals(attempt) || !obligation.equals(debt))
                throw new IllegalStateException("COD_RECEIPT_SCOPE_MISMATCH");
            access.requireOriginal(bound, env, actor, station, attempt, debt);
        }, courier, site, group, obligation);
        return completed(items, courier, site, group);
    }

    static RemittanceDeliveryEvidence remittance(OriginalCodDeliveryReads.Remittance orders) {
        Objects.requireNonNull(orders);
        return (access, courier, shipment, attempt, obligation) -> {
            var group = orders.requireGroup(access::requireCurrent, courier, shipment, attempt, obligation);
            var load = completed(group.items(), courier, group.station(), attempt);
            if (!shipment.equals(load.delivery().shipmentId()))
                throw new IllegalStateException("COD_RECEIPT_SCOPE_MISMATCH");
            return load;
        };
    }

    private static CourierCodCollections.CompletedLoad completed(java.util.List<OriginalCodDeliveryReads.Item> items,
                                                                  UUID courier, UUID site, UUID group) {
        if (items.isEmpty()) throw new IllegalStateException("COD_INCOMPLETE_DELIVERY");
        var first = items.getFirst().event();
        var assignment = new CourierCodCollections.Reference(
                first.assignment().assignmentId(), first.assignment().assignmentVersion());
        var reference = new CourierCodCollections.Reference(group, 1);
        var parcels = new java.util.ArrayList<CourierCodCollections.ReleasedParcel>();
        var pods = new java.util.ArrayList<CourierCodCollections.ParcelPod>();
        var attempts = new java.util.HashMap<UUID, UUID>();
        for (var item : items) {
            var event = item.event();
            if (!first.assignment().equals(event.assignment()) || !courier.equals(event.courierId())
                    || !first.binding().shipmentId().equals(event.binding().shipmentId())
                    || !first.releaseMovementId().equals(event.releaseMovementId()))
                throw new IllegalStateException("COD_RECEIPT_SCOPE_MISMATCH");
            var parcel = event.binding().parcelId();
            parcels.add(new CourierCodCollections.ReleasedParcel(parcel, event.releaseMovementId(), item.custodyVersion()));
            pods.add(new CourierCodCollections.ParcelPod(parcel, item.podId(), reference, assignment, courier));
            attempts.put(parcel, event.attemptId());
        }
        return new CourierCodCollections.CompletedLoad(
                new CourierCodCollections.Delivery(first.binding().shipmentId(), assignment, site, courier, parcels),
                new Evidence(reference, pods), attempts);
    }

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

    /** Project only this Shipment from a possibly mixed assignment. The released set may
     * still be smaller than the Booking. Finance checks that separately before revealing money.
     * Call inside the issued Orders, assignment and released callbacks with locks already held. */
    static CourierCodCollections.Delivery released(Object resource, UUID shipment, DeliveryAssignments.View view,
                                                     Map<Binding, Parcel> issued) {
        if (resource == null || shipment == null || issued == null || view == null)
            throw new IllegalStateException("COD_SOURCE_UNAVAILABLE");
        view.requireCurrent(resource);
        var assignment = view.assignment();
        if (assignment.state() != DeliveryAssignments.State.ASSIGNED)
            throw new IllegalStateException("COD_ASSIGNMENT_UNAVAILABLE");
        var reference = new CourierDeliveryCompletions.Reference(assignment.id(), assignment.version());
        var scope = Map.copyOf(issued);
        var released = new java.util.ArrayList<CourierCodCollections.ReleasedParcel>();
        for (var item : assignment.items()) {
            var binding = item.binding();
            if (!shipment.equals(binding.shipmentId())) continue;
            var parcel = scope.get(binding);
            if (parcel == null) throw new IllegalStateException("COD_INCOMPLETE_DELIVERY");
            view.requireAssigned(binding);
            parcel.requireCurrent(resource);
            var release = parcel.release();
            release.requireExact(reference, binding);
            long version = release.currentCustodyVersion();
            if (!assignment.courierId().equals(release.courierId()) || !assignment.siteId().equals(release.siteId())
                    || version != Math.incrementExact(item.custodyVersion()))
                throw new IllegalStateException("COD_RELEASE_MISMATCH");
            requirePending(parcel, reference, binding);
            released.add(new CourierCodCollections.ReleasedParcel(binding.parcelId(), release.releaseMovementId(), version));
        }
        if (released.isEmpty() || released.size() != scope.size())
            throw new IllegalStateException("COD_INCOMPLETE_DELIVERY");
        scope.values().forEach(parcel -> parcel.requireCurrent(resource));
        view.requireCurrent(resource);
        if (!assignment.equals(view.assignment())) throw new IllegalStateException("COD_ASSIGNMENT_UNAVAILABLE");
        return new CourierCodCollections.Delivery(shipment,
                new CourierCodCollections.Reference(assignment.id(), assignment.version()),
                assignment.siteId(), assignment.courierId(), released);
    }

    private static CourierDeliveryCompletions.Detail requirePending(Parcel parcel,
            CourierDeliveryCompletions.Reference reference, Binding binding) {
        var detail = parcel.orders().detail();
        if (detail == null || !reference.equals(detail.reference()) || !binding.equals(detail.binding())
                || detail.state() != TerminalDeliveryFacts.State.NONE || detail.completionVersion() != 1)
            throw new IllegalStateException("COD_DELIVERY_NOT_PENDING");
        return detail;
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

            var detail = requirePending(parcel, assignment, binding);
            var pod = currentAttempt.pods().get(i);
            if (!pod.podId().equals(detail.acceptedPodId()))
                throw new IllegalStateException("COD_POD_MISMATCH");
        }
        // A revocation during a later Parcel check also invalidates earlier observations.
        scope.values().forEach(parcel -> parcel.requireCurrent(resource));
    }
}

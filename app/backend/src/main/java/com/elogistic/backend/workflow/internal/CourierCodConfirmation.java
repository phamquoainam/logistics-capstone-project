package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.finance.api.CourierCodCollections;
import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.orders.api.CodDeliveryAttempts;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Join an already issued native, Orders, assignment and release scope.
 * No new connection or external I/O. Original receipt recovery remains independent. */
final class CourierCodConfirmation {
    private final CourierCodRecovery recovery;
    private final PendingCodBookings bookings;
    private final CodDeliveryAttempts attempts;
    private final CourierCodCollections finance;

    CourierCodConfirmation(CourierCodRecovery recovery, PendingCodBookings bookings,
                           CodDeliveryAttempts attempts, CourierCodCollections finance) {
        this.recovery = Objects.requireNonNull(recovery);
        this.bookings = Objects.requireNonNull(bookings);
        this.attempts = Objects.requireNonNull(attempts);
        this.finance = Objects.requireNonNull(finance);
    }

    static CodDeliveryAttempts.Load load(Delivery delivery) {
        var ref = delivery.assignment();
        var custody = new HashMap<UUID, Long>();
        delivery.parcels().forEach(p -> custody.put(p.parcelId(), p.custodyVersion()));
        return new CodDeliveryAttempts.Load(delivery.shipmentId(), delivery.siteId(), delivery.courierId(),
                new CourierDeliveryCompletions.Reference(ref.id(), ref.version()),
                delivery.parcels().getFirst().movementId(), custody);
    }

    static Evidence evidence(Delivery delivery, CodDeliveryAttempts.Attempt attempt) {
        if (!load(delivery).equals(attempt.load())) throw denied();
        var group = new Reference(attempt.id(), attempt.revision());
        return new Evidence(group, delivery.parcels().stream().map(p -> new ParcelPod(p.parcelId(),
                attempt.pods().get(p.parcelId()), group, delivery.assignment(), delivery.courierId())).toList());
    }

    Recorded confirm(Object resource, CourierDeliveryCompletionCommands.Access admission, UUID shipment,
                     DeliveryAssignments.View assignment, Map<Binding, CourierCodDelivery.Parcel> issued,
                     Submission input) {
        admission.requireCurrent(resource);
        var parcels = Map.copyOf(issued);
        var delivery = CourierCodDelivery.released(resource, shipment, assignment, parcels);
        if (!delivery.courierId().equals(admission.accountId())) throw denied();
        var environment = admission.environment();
        var ids = delivery.parcels().stream().map(ReleasedParcel::parcelId).toList();
        var load = load(delivery);
        UUID key = input.key();
        return recovery.authorized(admission, delivery.siteId(), key, original -> {
            class Scope implements CollectionAccess, PendingCodBookings.Access, CodDeliveryAttempts.Confirmation {
                private BookedLoad booking;
                private CodDeliveryAttempts.Attempt attempt;
                private Confirmation command;
                private boolean completing;
                private boolean issuedOnce;

                public void requireCurrent(Object bound) {
                    if (bound != resource || !environment.equals(admission.environment())) throw denied();
                    original.requireCurrent(bound);
                    assignment.requireCurrent(bound);
                }

                public UUID courierId() { return original.courierId(); }
                public UUID siteId() { return original.siteId(); }
                public void requireSitePermission(Object bound, UUID actor, UUID site, SitePermission permission) {
                    requireCurrent(bound);
                    original.requireSitePermission(bound, actor, site, permission);
                }
                public void requireCurrent(Object bound, String mode, CodDeliveryAttempts.Load requested) {
                    requireCurrent(bound);
                    if (!environment.equals(mode) || !load.equals(requested)) throw denied();
                }
                public void requireDelivery(Delivery requested) {
                    requireCurrent(resource);
                    if (!delivery.equals(requested) || !delivery.equals(
                            CourierCodDelivery.released(resource, shipment, assignment, parcels))) throw denied();
                }
                public void requireReleased(Object bound, String mode, UUID id, List<UUID> items) {
                    requireCurrent(bound);
                    if (!environment.equals(mode) || !shipment.equals(id) || !ids.equals(items)) throw denied();
                    requireDelivery(delivery);
                }
                public BookedLoad requireBooking(Object bound, Delivery requested) {
                    requireCurrent(bound);
                    if (booking == null || !delivery.equals(requested)) throw denied();
                    return booking;
                }
                public void requireEvidence(Confirmation requested) {
                    requireCurrent(resource);
                    if (command == null || !command.equals(requested)) throw denied();
                    CourierCodDelivery.requireConsistent(resource, requested, evidence(delivery, attempt), parcels);
                }
                public Map<UUID, CodDeliveryAttempts.Parcel> requireConfirmed(Object bound,
                        CodDeliveryAttempts.Attempt expected, UUID obligation) {
                    requireCurrent(bound);
                    if (!completing || issuedOnce || !attempt.equals(expected)
                            || !command.terms().obligation().id().equals(obligation)) throw denied();
                    requireEvidence(command);
                    issuedOnce = true;
                    var result = new HashMap<UUID, CodDeliveryAttempts.Parcel>();
                    parcels.forEach((binding, parcel) -> {
                        if (!(parcel.orders() instanceof CourierDeliveryCompletions.Pending pending)) throw denied();
                        result.put(binding.parcelId(), new CodDeliveryAttempts.Parcel(pending, parcel.release()));
                    });
                    return Map.copyOf(result);
                }
                public void completeDelivery(Object bound, Confirmation requested) {
                    requireCurrent(bound);
                    if (completing || issuedOnce) throw denied();
                    requireEvidence(requested);
                    completing = true;
                    try {
                        attempts.complete(this, attempt, requested.terms().obligation().id());
                        if (!issuedOnce) throw denied();
                    } finally {
                        completing = false;
                    }
                    requireCurrent(resource);
                }
                public CompletedLoad requireOriginalAttempt(Object bound, UUID group, UUID debt) {
                    requireCurrent(bound);
                    if (command == null || !attempt.id().equals(group)
                            || !command.terms().obligation().id().equals(debt)) throw denied();
                    return original.requireOriginalAttempt(bound, group, debt);
                }
                public void requireReceipt(Recorded recorded) {
                    requireCurrent(resource);
                    if (command == null || !command.equals(recorded.original())) throw denied();
                    original.requireReceipt(recorded);
                }
            }

            var scope = new Scope();
            Operation.CONFIRM.requireScope(resource, scope, delivery);
            scope.requireDelivery(delivery);
            var booked = bookings.findReleased(scope, environment, shipment, ids).orElseThrow(
                    () -> new IllegalStateException("COD_INCOMPLETE_DELIVERY"));
            scope.booking = CourierCodPending.booked(booked, delivery, environment);
            scope.attempt = attempts.preview(scope, load);
            // Client-supplied obligation and revision are preconditions only.
            // The Finance adapter resolves the independent obligation under both locks.
            var expected = new Terms(input.obligation(), shipment, scope.booking.quoted(),
                    scope.booking.policyVersion(), ids);
            var evidence = evidence(delivery, scope.attempt);
            var command = input.bind(expected, delivery, evidence);
            if (!key.equals(command.key()) || !expected.equals(command.terms())
                    || !delivery.equals(command.delivery()) || !evidence.equals(command.evidence())) throw denied();
            scope.command = command;
            scope.requireEvidence(command);
            var result = finance.confirm(scope, command);
            scope.requireReceipt(result);
            return result;
        });
    }

    private static SecurityException denied() { return new SecurityException("COD_AUTHORITY_REQUIRED"); }
}

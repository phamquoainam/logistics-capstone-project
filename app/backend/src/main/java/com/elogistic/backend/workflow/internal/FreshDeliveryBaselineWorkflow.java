package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignmentBaselines;
import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.BookedLoad;
import com.elogistic.backend.finance.api.CourierCodCollections.Terms;
import com.elogistic.backend.orders.api.BusinessShipments.Shipment;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Policy;
import com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.Selection;
import java.time.Clock;
import java.util.function.Supplier;
import java.util.function.Consumer;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.BookingView;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.orders.api.FreshPickupBookings;
import com.elogistic.backend.orders.api.PickupRequestReads.Current;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.util.Comparator;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Runs inside genuine Booking admission, after its fresh Orders/Finance writes. */
@Component
@Profile("customer & identity")
public final class FreshDeliveryBaselineWorkflow {
    private final TerminalDeliveryFacts terminal;
    private final DeliveryAssignmentBaselines assignments;

    public FreshDeliveryBaselineWorkflow(TerminalDeliveryFacts terminal, DeliveryAssignmentBaselines assignments) {
        this.terminal = terminal;
        this.assignments = assignments;
    }

    public void initializeFresh(UUID shipment, UUID operation) {
        terminal.initializeFresh(shipment, operation, assignments::initializeFresh);
    }

    /** Only after freight and the fresh Orders receipt. Never invoke on original-key replay. */
    Terms initializeFreshCod(UUID operation, Shipment booked, BusinessObligations.Access access,
                             Selection stored, String environment, Supplier<Policy> currentPolicy,
                             Clock clock, BusinessObligations.CodBookings finance) {
        if (!BusinessCodQuotePolicy.selection(booked.quote(), environment).equals(stored))
            throw new IllegalStateException("COD_FRESH_BOOKING_MISMATCH");
        return initializeFreshCod(booked.id(), operation, receipt ->
                recordMerchantCod(operation,booked,access,stored,environment,currentPolicy,clock,finance,receipt));
    }

    Terms initializeFreshCod(UUID shipment, UUID operation, java.util.function.Function<BookingView,Terms> record) {
        var result = new java.util.concurrent.atomic.AtomicReference<Terms>();
        terminal.initializeFresh(shipment, operation, receipt -> {
            if (result.get() != null) throw new IllegalStateException("COD_DUPLICATE_INITIALIZATION");
            assignments.initializeFresh(receipt);
            result.set(record.apply(receipt));
        });
        if (result.get() == null) throw new IllegalStateException("COD_BASELINES_REQUIRED");
        return result.get();
    }

    Terms recordMerchantCod(UUID operation, Shipment booked, BusinessObligations.Access access,
                            Selection stored, String environment, Supplier<Policy> currentPolicy,
                            Clock clock, BusinessObligations.CodBookings finance, BookingView receipt) {
        return finance.recordFresh((resource, reference) -> {
            var ids = booked.parcels().stream().map(p -> p.id()).toList();
            var terms = new Terms(reference, booked.id(), stored.amount(), stored.policy().edition().name(), ids);
            BusinessCodQuotePolicy.requireFreshTerms(resource, access, operation, receipt, booked,
                    currentPolicy.get(), stored, terms, clock.instant());
            return new BookedLoad(booked.id(), booked.organizationId(), stored.quoteId(), operation,
                    environment, terms.policyVersion(), terms.expected(), terms.bookedParcelIds());
        });
    }

    /** Join the original sender transaction. The issuer retains its CHANGE lock and
     * the private IAM, Coverage and slot checks until completion, including on rollback. */
    void recordFreshPickup(PickupRequestLock lock, Object resource, UUID operation, Snapshot expected,
                           PickupSlotSelection.Decision quoted, PickupAssignmentHistory.FreshBooking access,
                           PickupAssignmentHistory.Factory history, FreshPickupBookings requests) {
        recordFreshPickup(lock,resource,operation,expected,quoted,access,history,requests,null);
    }

    void recordFreshPickup(PickupRequestLock lock, Object resource, UUID operation, Snapshot expected,
                           PickupSlotSelection.Decision quoted, PickupAssignmentHistory.FreshBooking access,
                           PickupAssignmentHistory.Factory history, FreshPickupBookings requests, Consumer<BookingView> cod) {
        if (resource == null || operation == null || operation.equals(new UUID(0, 0))
                || expected == null || expected.request().version() != 1 || quoted == null || !quoted.matches(expected)
                || lock == null || access == null || history == null || requests == null)
            throw new IllegalStateException("PICKUP_BOOKING_UNAVAILABLE");
        var owner = Thread.currentThread();
        boolean[] open = {true};
        FreshPickupBookings.Admission admission = (physical, key, actual) -> {
            if (!open[0] || owner != Thread.currentThread() || resource != physical
                    || !operation.equals(key) || !expected.equals(actual))
                throw new IllegalStateException("PICKUP_RECEIPT_MISMATCH");
            lock.requireCurrent(resource, expected.request().id(), PickupRequestLock.Mode.CHANGE);
            access.requireCurrent(resource, expected);
            access.requireNewBooking(resource, expected);
        };
        boolean[] completed = {false};
        try {
            admission.requireFresh(resource, operation, expected);
            requests.initialize(resource, operation, expected, admission, verified -> {
                if (completed[0] || verified == null || !expected.equals(verified.snapshot()))
                    throw new IllegalStateException("PICKUP_RECEIPT_MISMATCH");
                admission.requireFresh(resource, operation, verified.snapshot());
                // Dispatch binds only the original receipt verified inside this transaction.
                initializeFreshPickup(resource, operation, verified, quoted, access, lock.history(history, verified), cod);
                completed[0] = true;
            });
            if (!completed[0]) throw new IllegalStateException("PICKUP_BASELINE_UNAVAILABLE");
            admission.requireFresh(resource, operation, expected);
        } finally {
            open[0] = false;
        }
    }

    /**
     * Only after original-key recovery has missed and Orders has issued the new v1
     * request, receipt and complete load. The issuer holds the exclusive request
     * lock before any parcel locks. Keep the owner's private rechecks until commit.
     * No controller calls this path until the Pickup source policies are available.
     */
    void initializeFreshPickup(Object resource, UUID operation, Current orders,
                               PickupSlotSelection.Decision quoted, PickupAssignmentHistory.FreshBooking access,
                               PickupAssignmentHistory history) {
        initializeFreshPickup(resource,operation,orders,quoted,access,history,null);
    }

    private void initializeFreshPickup(Object resource, UUID operation, Current orders,
                               PickupSlotSelection.Decision quoted, PickupAssignmentHistory.FreshBooking access,
                               PickupAssignmentHistory history, Consumer<BookingView> cod) {
        var snapshot = orders.snapshot();
        if (resource == null || operation == null || operation.equals(new UUID(0, 0))
                || snapshot.request().version() != 1 || quoted == null || !quoted.matches(snapshot)
                || access == null || history == null)
            throw new IllegalStateException("PICKUP_BOOKING_UNAVAILABLE");

        access.requireCurrent(resource, snapshot);
        access.requireNewBooking(resource, snapshot);
        var shipment = snapshot.booking().shipmentId();
        boolean[] initialized = {false};
        terminal.initializeFresh(shipment, operation, booking -> {
            if (initialized[0]) throw new IllegalStateException("DUPLICATE_BOOKING_CALLBACK");
            booking.requireCurrent(resource);
            if (!shipment.equals(booking.shipmentId()) || !operation.equals(booking.operationKey()))
                throw new IllegalStateException("PICKUP_RECEIPT_MISMATCH");
            // PostgreSQL and Java order UUIDs differently. Compare the exact set
            // without reordering owner locks or removing duplicates.
            var issued = booking.bindings().stream().sorted(Comparator.comparing(Binding::parcelId)).toList();
            if (!snapshot.parcels().equals(issued)) throw new IllegalStateException("PICKUP_LOAD_MISMATCH");
            access.requireCurrent(resource, snapshot);
            access.requireNewBooking(resource, snapshot);
            assignments.initializeFresh(booking);
            booking.requireCurrent(resource);
            if (cod != null) {
                cod.accept(booking);
                booking.requireCurrent(resource);
            }
            // Do not pass the issuer's longer-lived authorization to Dispatch.
            // Private source guards remain the responsibility of their owners.
            var issuer = Thread.currentThread();
            var proof = new PickupAssignmentHistory.FreshBooking() {
                private boolean open = true;

                @Override public void requireCurrent(Object physical, Snapshot locked) {
                    if (Thread.currentThread() != issuer || !open || resource != physical || !snapshot.equals(locked))
                        throw new IllegalStateException("PICKUP_BOOKING_PROOF_EXPIRED");
                    access.requireCurrent(resource, snapshot);
                }

                @Override public void requireNewBooking(Object physical, Snapshot booked) {
                    requireCurrent(physical, booked);
                    booking.requireCurrent(resource);
                    access.requireNewBooking(resource, snapshot);
                }
            };
            try {
                history.initializeFresh(proof, snapshot);
            } finally {
                proof.open = false;
            }
            booking.requireCurrent(resource);
            initialized[0] = true;
        });
        // The legacy Drop-off provider can return without invoking the callback
        // when disabled. A Pickup may never silently omit these mandatory sources.
        if (!initialized[0]) throw new IllegalStateException("PICKUP_BASELINE_UNAVAILABLE");
        access.requireCurrent(resource, snapshot);
        access.requireNewBooking(resource, snapshot);
    }
}

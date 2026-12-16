package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Enter only inside the owning Native, Orders, assignment and release callbacks. */
final class CourierCodPending {
    private final CourierSites.CodStations stations;
    private final PendingCodBookings bookings;
    private final PendingReads finance;

    CourierCodPending(CourierSites.CodStations stations, PendingCodBookings bookings, PendingReads finance) {
        this.stations = Objects.requireNonNull(stations);
        this.bookings = Objects.requireNonNull(bookings);
        this.finance = Objects.requireNonNull(finance);
    }

    Result read(Object resource, CourierDeliveryCompletionCommands.Access nativeAccess, UUID shipment,
                DeliveryAssignments.View assignment, Map<Binding, CourierCodDelivery.Parcel> parcels) {
        nativeAccess.requireCurrent(resource);
        String environment = nativeAccess.environment();
        if (!("TEST".equals(environment) || "LOCAL".equals(environment))) throw denied();
        var scope = Map.copyOf(parcels);
        var delivery = CourierCodDelivery.released(resource, shipment, assignment, scope);
        if (!delivery.courierId().equals(nativeAccess.accountId())) throw denied();
        var ids = delivery.parcels().stream().map(ReleasedParcel::parcelId).toList();
        Thread thread = Thread.currentThread();
        return stations.withStation(nativeAccess, delivery.siteId(), CourierSites.CodOperation.READ, proof -> {
            class ReadScope implements PendingAccess, PendingCodBookings.Access {
                private boolean active = true;
                private BookedLoad booking;

                public void requireCurrent(Object bound) {
                    if (!active || bound != resource || thread != Thread.currentThread()) throw denied();
                    nativeAccess.requireCurrent(resource);
                    if (!environment.equals(nativeAccess.environment())
                            || !delivery.courierId().equals(nativeAccess.accountId())) throw denied();
                    proof.requireCurrent(resource, environment, delivery.courierId(), delivery.siteId(),
                            CourierSites.CodOperation.READ);
                }

                public void requireSitePermission(Object bound, UUID actor, UUID site, SitePermission permission) {
                    if (!delivery.courierId().equals(actor) || !delivery.siteId().equals(site)
                            || permission == null || permission == SitePermission.COD_COLLECTION_CONFIRM) throw denied();
                    requireCurrent(bound);
                }

                public void requireDelivery(Delivery requested) {
                    requireCurrent(resource);
                    if (!delivery.equals(requested)
                            || !delivery.equals(CourierCodDelivery.released(resource, shipment, assignment, scope)))
                        throw denied();
                }

                public void requireReleased(Object bound, String mode, UUID id, List<UUID> released) {
                    if (!environment.equals(mode) || !shipment.equals(id) || !ids.equals(released)) throw denied();
                    requireCurrent(bound);
                    requireDelivery(delivery);
                }

                public BookedLoad requireBooking(Object bound, Delivery requested) {
                    requireCurrent(bound);
                    if (booking == null || !delivery.equals(requested)) throw denied();
                    return booking;
                }

                public void requireEvidence(Confirmation command) { throw denied(); }
                public void requireReceipt(Recorded receipt) { throw denied(); }
            }

            var access = new ReadScope();
            try {
                access.requireDelivery(delivery);
                var found = bookings.findReleased(access, environment, shipment, ids);
                access.requireDelivery(delivery);
                if (found.isEmpty()) return Unavailable.INCOMPLETE;
                access.booking = booked(found.get(), delivery, environment);
                Result result = finance.readPending(access, delivery, View::result);
                access.requireDelivery(delivery);
                if (result instanceof Unavailable) return result;
                if (!(result instanceof Pending pending) || !delivery.equals(pending.delivery())
                        || !access.booking.quoted().equals(pending.terms().expected())
                        || !access.booking.policyVersion().equals(pending.terms().policyVersion())) throw denied();
                return pending;
            } finally {
                access.active = false;
            }
        });
    }

    static BookedLoad booked(PendingCodBookings.Booking booked, Delivery delivery, String environment) {
        var selection = booked.selection();
        var ids = delivery.parcels().stream().map(ReleasedParcel::parcelId).toList();
        if (!delivery.shipmentId().equals(booked.shipment()) || !ids.equals(booked.parcels())
                || !environment.equals(selection.environment())) throw denied();
        return new BookedLoad(delivery.shipmentId(), booked.organization(), booked.quote(), booked.operation(),
                environment, selection.policyVersion(), new Money(selection.amountVnd(), selection.currency()), ids);
    }

    private static SecurityException denied() { return new SecurityException("COD_AUTHORITY_REQUIRED"); }
}

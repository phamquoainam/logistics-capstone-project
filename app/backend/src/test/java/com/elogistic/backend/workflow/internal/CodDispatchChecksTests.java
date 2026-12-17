package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.BookedLoad;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CodDispatchChecksTests implements StationParcelReads.Access, PendingCodBookings.BeforeRelease,
                                        BusinessObligations.CodDispatch {
    private final Object resource = new Object();
    private final UUID shipment = randomUUID();
    private final Binding first = new Binding(randomUUID(), shipment), second = new Binding(randomUUID(), shipment);
    private final List<Binding> group = List.of(first, second);
    private final CodDispatchChecks checks = new CodDispatchChecks(this, this, "TEST");
    private Optional<List<Binding>> found = Optional.of(group);
    private String policy = "BUSINESS_COD_CASH_V1", environment = "TEST";
    private List<Binding> held = group;
    private Object financeResource = resource;
    private Function<Object, BookedLoad> escaped;
    private boolean active = true;
    private boolean revoke;

    public void requireCurrent(Object actual) {
        if (!active || actual != resource) throw new SecurityException();
    }
    public void requireHeld(Binding b) {
        if (!held.contains(b)) throw new SecurityException();
    }
    public Optional<List<Binding>> requiredGroup(StationParcelReads.Access access, Binding anchor) {
        access.requireCurrent(resource);
        access.requireHeld(anchor);
        return found;
    }
    public PendingCodBookings.Booking requireComplete(StationParcelReads.Access access, String env,
                                                        List<Binding> selected) {
        assertEquals("TEST", env);
        access.requireCurrent(resource);
        selected.forEach(access::requireHeld);
        var terms = new CodSelection(800000, "VND", policy, environment,
                Instant.EPOCH, Instant.parse("2100-01-01T00:00:00Z"));
        return new PendingCodBookings.Booking(shipment, randomUUID(), randomUUID(), randomUUID(), terms,
                group.stream().map(Binding::parcelId).toList());
    }
    public void requireUncollected(Function<Object, BookedLoad> proof) {
        escaped = proof;
        var booking = proof.apply(financeResource);
        assertEquals(shipment, booking.shipmentId());
        assertEquals(800000, booking.quoted().minorUnits());
        assertEquals(group.stream().map(Binding::parcelId).sorted().toList(), booking.parcelIds());
        if (revoke) active = false;
    }

    @Test void pageAnchorDiscoversInternalSetButNeverAuthorizesOtherParcel() {
        held = List.of(first);
        assertEquals(group, checks.requiredGroup(this, first).orElseThrow());
        assertThrows(SecurityException.class, () -> checks.requiredGroup(this, second));
        assertThrows(SecurityException.class, () -> checks.requireComplete(this, group));
        assertThrows(IllegalStateException.class, () -> checks.requireComplete(this, held));
        assertNull(escaped);
        held = group;
        checks.requireComplete(this, group.reversed());
        assertThrows(IllegalStateException.class, () -> escaped.apply(resource));
    }

    @Test void wrongOrDuplicateBookingCannotReachFinance() {
        for (var bindings : List.of(List.of(first, first), List.of(first, new Binding(randomUUID(), randomUUID())))) {
            found = Optional.of(bindings);
            assertThrows(IllegalStateException.class, () -> checks.requiredGroup(this, first));
            assertThrows(IllegalStateException.class, () -> checks.requireComplete(this, bindings));
        }
        found = Optional.of(List.of(second));
        assertThrows(IllegalStateException.class, () -> checks.requiredGroup(this, first));
        found = Optional.empty();
        assertTrue(checks.requiredGroup(this, first).isEmpty());
        assertNull(escaped);
    }

    @Test void neverFallsBackOnDisabledEnvironmentOrIncompatiblePolicy() {
        var disabled = new CodDispatchChecks(this, this, "DISABLED");
        assertThrows(IllegalStateException.class, () -> disabled.requiredGroup(this, first));
        assertThrows(IllegalStateException.class, () -> disabled.requireComplete(this, group));
        environment = "LOCAL";
        assertThrows(IllegalStateException.class, () -> checks.requireComplete(this, group));
        environment = "TEST";
        policy = "M3-OPS09A-LOCAL-20261204";
        assertThrows(IllegalStateException.class, () -> checks.requireComplete(this, group));
        assertNull(escaped);
    }

    @Test void rejectsForeignConnectionAndLossOfSiteAuthorityInsideFinance() {
        var silent = new CodDispatchChecks(this, proof -> {}, "TEST");
        assertThrows(IllegalStateException.class, () -> silent.requireComplete(this, group));
        financeResource = new Object();
        assertThrows(IllegalStateException.class, () -> checks.requireComplete(this, group));
        financeResource = resource;
        revoke = true;
        assertThrows(SecurityException.class, () -> checks.requireComplete(this, group));
        assertThrows(IllegalStateException.class, () -> escaped.apply(resource));
    }
}

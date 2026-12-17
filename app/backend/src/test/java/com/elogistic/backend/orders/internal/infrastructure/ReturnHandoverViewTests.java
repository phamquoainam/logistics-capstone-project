package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads.UnavailableReason;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class ReturnHandoverViewTests {
    private final Object tx = new Object();
    private final Revision authorization = new Revision(randomUUID(), 3);
    private final Origin original = new DropOff(new Revision(randomUUID(), 1));
    private final UUID account = randomUUID(), shipment = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Business business = new Business(randomUUID(), randomUUID());
    private boolean membership = true, source = true, hold;

    private Current current(Sender sender, Origin point) {
        var booking = new Booking(new Revision(randomUUID(), 1), randomUUID(), shipment, sender, point);
        return new Current(new Decision(authorization, booking, List.of(a, b)), new Recipient(account, sender));
    }

    private final Access access = new Access() {
        public void requireCurrent(Object resource, Revision ref) {
            assertSame(tx, resource);
            assertEquals(authorization, ref);
        }
        public void requireHandover(Object resource, Current c) {
            if (hold || !membership) throw new SecurityException();
        }
    };

    private View verify(Result result) {
        return ReturnHandoverView.project(tx, authorization, access, result, () -> {
            if (!source) throw new IllegalStateException();
        }, v -> {
            assertSame(result, v.result());
            if (result instanceof Current c)
                v.requireExact(tx, c.decision().booking().origin(), account, List.of(b, a));
            return v;
        });
    }

    @Test void requiresVerifiedOwnerOrExactOrganizationAndFacility() {
        var personal = new Personal(account);
        var home = current(personal, original);
        verify(home);
        assertThrows(SecurityException.class, () -> new Current(home.decision(), new Recipient(randomUUID(), personal)));
        var pickup = current(business, new Pickup(new Revision(randomUUID(), 2)));
        verify(pickup);
        for (Sender wrong : List.of(personal, new Business(randomUUID(), business.facilityId()),
                new Business(business.organizationId(), randomUUID()))) {
            assertThrows(SecurityException.class, () -> new Current(pickup.decision(), new Recipient(account, wrong)));
        }
        assertFalse(pickup.toString().contains(account.toString()));
        assertThrows(IllegalStateException.class, () -> ReturnHandoverView.project(tx,
                new Revision(authorization.id(), 4), access, pickup, () -> {}, v -> fail()));
    }

    @Test void rejectsWrongOriginRecipientAndAnyMismatchInAuthorizedSet() {
        var current = current(business, original);
        ReturnHandoverView.project(tx, authorization, access, current, () -> {}, view -> {
            var correct = List.of(a, b);
            for (Origin other : List.of(new Pickup(((DropOff) original).originalStation()),
                    new DropOff(new Revision(randomUUID(), 1))))
                assertThrows(SecurityException.class, () -> view.requireExact(tx, other, account, correct));
            assertThrows(SecurityException.class, () -> view.requireExact(tx, original, randomUUID(), correct));
            for (var wrong : List.of(List.of(a), List.of(a, b, new Binding(randomUUID(), shipment))))
                assertThrows(SecurityException.class, () -> view.requireExact(tx, original, account, wrong));
            for (var wrong : List.of(List.<Binding>of(), List.of(a, a), List.of(a, new Binding(b.parcelId(), randomUUID()))))
                assertThrows(IllegalArgumentException.class, () -> view.requireExact(tx, original, account, wrong));
            return null;
        });
    }

    @Test void staleSourceHoldRevocationAndEscapedViewsFailClosed() {
        var current = current(business, original);
        var closed = verify(current);
        assertThrows(IllegalStateException.class, closed::result);
        var missing = new Unavailable(UnavailableReason.SOURCE_UNAVAILABLE);
        ReturnHandoverView.project(tx, authorization, access, missing, () -> {}, view -> {
            assertThrows(IllegalStateException.class, () -> view.requireExact(tx, original, account, List.of(a, b)));
            return null;
        });
        assertThrows(SecurityException.class, () -> ReturnHandoverView.project(tx, authorization,
                access, current, () -> {}, view -> {
                    assertThrows(IllegalStateException.class, () -> view.requireCurrent(new Object()));
                    CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class, view::result)).join();
                    view.requireExact(tx, original, account, List.of(a, b));
                    membership = false;
                    return null;
                }));
        membership = true;
        hold = true;
        assertThrows(SecurityException.class, () -> verify(current));
        hold = false;
        source = false;
        assertThrows(IllegalStateException.class, () -> verify(current));
    }
}

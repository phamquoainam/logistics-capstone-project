package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IsolatedHolderIssuerTests {
    @Test void freshPairPerLockedLineAndNoCountOrCrossStationFallback() {
        var people = mock(IsolatedCashierShiftPeople.class);
        var access = mock(RemittanceAccess.class);
        var resource = new Object();
        var site = UUID.randomUUID();
        var courier = UUID.randomUUID();
        var cashier = UUID.randomUUID();
        var issuer = IsolatedHolderIssuer.from(people);
        assertThrows(SecurityException.class, () -> issuer.bind(Action.COUNT, cashier, site, access));
        for (var action : new Action[]{Action.SUBMIT, Action.CLOSE}) {
            var actor = action == Action.CLOSE ? cashier : courier;
            var pair = mock(IsolatedCashierShiftPeople.HolderPair.class);
            doAnswer(call -> {
                Function<IsolatedCashierShiftPeople.HolderPair, Boolean> work = call.getArgument(4);
                return work.apply(pair);
            }).when(people).withHolder(eq(action), eq(actor), eq(site), same(access), any());
            var proof = issuer.bind(action, actor, site, access);
            assertThrows(SecurityException.class, () -> proof.requireDistinct(resource, UUID.randomUUID(), courier, cashier));
            assertThrows(SecurityException.class, () -> proof.requireDistinct(resource, site, cashier, courier));
            CompletableFuture.runAsync(() -> assertThrows(SecurityException.class,
                    () -> proof.requireDistinct(resource, site, courier, cashier))).join();
            verifyNoInteractions(pair);
            proof.requireDistinct(resource, site, courier, cashier);
            doThrow(new SecurityException()).when(pair).requireDistinct(resource, site, courier, cashier);
            assertThrows(SecurityException.class, () -> proof.requireDistinct(resource, site, courier, cashier));
            verify(people, times(2)).withHolder(eq(action), eq(actor), eq(site), same(access), any());
            verify(pair, times(2)).requireDistinct(resource, site, courier, cashier);
        }
    }
}

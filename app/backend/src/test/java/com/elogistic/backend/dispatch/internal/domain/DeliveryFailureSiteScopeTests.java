package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DeliveryFailureSiteScopeTests {
    private final Instant now = Instant.parse("2026-12-16T01:00:00Z");
    private final UUID courier = UUID.randomUUID(), station = UUID.randomUUID();
    private final ActiveAssignment assigned = new ActiveAssignment(UUID.randomUUID(), courier, station, 2);
    private final Object resource = new Object();
    private final UUID session = UUID.randomUUID(), request = UUID.randomUUID();
    private boolean revoked;
    private final CourierAccess actor = new CourierAccess() {
        public UUID accountId() { return courier; }
        public UUID sessionId() { return session; }
        public UUID requestId() { return request; }
        public long securityVersion() { return 1; }
        public void requireCurrent(Object actual) {
            if (actual != resource || revoked) throw new ScopeChanged();
        }
    };

    private Grant grant(String permission) {
        return new Grant(UUID.randomUUID(), courier, station, permission, "ACTIVE", now, now.plusSeconds(60), 1);
    }
    private final Grant site = grant("SITE_READ"), read = grant("DELIVERY_ASSIGNMENT_READ");
    private final Grant write = grant("DELIVERY_FAILURE_CONFIRM");
    private final List<Grant> rows = List.of(site, read, write);

    private DeliveryFailureSiteScope admit(List<Grant> grants) {
        return DeliveryFailureSiteScope.require("TEST", actor, resource, assigned, grants, now);
    }

    @Test void successfulDeliveryOrReadAloneCannotAdmitAFailure() {
        assertDoesNotThrow(() -> admit(rows));
        for (var incomplete : List.of(List.of(site, read, grant("DELIVERY_CONFIRM")), List.of(site, write),
                List.of(read, write), List.of(site, read, write, grant(write.permission())))) {
            assertThrows(ScopeChanged.class, () -> admit(incomplete));
        }
        assertThrows(ScopeChanged.class, () ->
                DeliveryFailureSiteScope.require("PRODUCTION", actor, resource, assigned, rows, now));
    }

    @Test void receiptAccessAndReplayRequireCurrentCourierAtTheExactStation() {
        admit(rows);
        for (var other : List.of(new ActiveAssignment(assigned.id(), courier, UUID.randomUUID(), 2),
                new ActiveAssignment(assigned.id(), UUID.randomUUID(), station, 2))) {
            assertThrows(ScopeChanged.class, () ->
                    DeliveryFailureSiteScope.require("TEST", actor, resource, other, rows, now));
        }
        assertThrows(ScopeChanged.class, () ->
                DeliveryFailureSiteScope.require("TEST", actor, new Object(), assigned, rows, now));
        revoked = true;
        assertThrows(ScopeChanged.class, () -> admit(rows));
    }

    @Test void commitCheckRejectsExpiryRevocationReissueOrChangedAssignment() {
        var scope = admit(rows);
        scope.requireUnchanged("TEST", assigned, rows.reversed(), now.plusSeconds(59));
        assertThrows(ScopeChanged.class, () -> scope.requireUnchanged("TEST", assigned, rows, now.plusSeconds(60)));
        assertThrows(ScopeChanged.class, () -> scope.requireUnchanged("TEST", assigned, List.of(site, read), now));
        assertThrows(ScopeChanged.class, () ->
                scope.requireUnchanged("TEST", assigned, List.of(site, read, grant(write.permission())), now));
        assertThrows(ScopeChanged.class, () ->
                scope.requireUnchanged("TEST", new ActiveAssignment(assigned.id(), courier, station, 3), rows, now));
        for (var changed : List.of(
                new Grant(write.id(), courier, station, write.permission(), "REVOKED", now, write.effectiveTo(), 1),
                new Grant(write.id(), courier, station, write.permission(), "ACTIVE", now, null, 1),
                new Grant(write.id(), courier, station, write.permission(), "ACTIVE", now, write.effectiveTo(), 2))) {
            assertThrows(ScopeChanged.class, () ->
                    scope.requireUnchanged("TEST", assigned, List.of(site, read, changed), now));
        }
        assertThrows(ScopeChanged.class, () -> scope.requireUnchanged("LOCAL", assigned, rows, now));
    }
}

package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantStatementReads;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Context;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Scope;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

public class MerchantStatementReadTests {
    private final UUID org = randomUUID(), id = randomUUID(), membership = randomUUID();
    private static final String READ = "cod.statement.read";

    /** Called inside the existing PostgreSQL booking owner's workspace before and after revocation. */
    public static void verifyBooking(Scope scope, UUID org, UUID shipment, MerchantStatementReads finance, boolean granted) {
        if (!granted) {
            assertThrows(SecurityException.class, () -> MerchantStatementRead.shipment(scope,org,shipment,finance));
            return;
        }
        assertEquals(new MerchantStatementReads.Progress(org,shipment,"345678",false,false,null,null,null,null),
                MerchantStatementRead.shipment(scope,org,shipment,finance).orElseThrow());
        assertTrue(MerchantStatementRead.shipment(scope,org,randomUUID(),finance).isEmpty());
        assertThrows(SecurityException.class, () -> MerchantStatementRead.shipment(scope,randomUUID(),shipment,finance));
    }

    private final class Workspace implements Scope {
        boolean active = true, global = true;
        long version = 1;
        List<String> rights = List.of(READ);
        public Context context() { return new Context(org, "Test", membership, "OWNER", rights, version); }
        public void requireCurrent() { if (!active) throw new SecurityException(); }
        public boolean permits(String permission, UUID facility) {
            assertNull(facility);
            return READ.equals(permission) && global;
        }
        public Set<UUID> facilities(String permission) { throw new AssertionError(); }
        public void requireActiveFacility(UUID facility) { throw new AssertionError(); }
    }

    private MerchantCodStatement rows(UUID organization, UUID settlement) {
        return new MerchantCodStatement(organization, settlement, LocalDate.of(2026, 12, 1),
                List.of(new MerchantCodStatement.Shipment(randomUUID(), 53_000)), List.of(),
                53_000, 0, 53_000, MerchantCodStatement.Payment.AWAITING_RESULT);
    }

    @Test void admitsOnlyExplicitOrganizationWideStatementRead() {
        var scope = new Workspace();
        assertEquals(id, MerchantStatementRead.lookup(scope, org, a -> Optional.of(rows(a.requireOrganization(), id))).orElseThrow().settlement());
        scope.global = false;
        assertThrows(SecurityException.class, () -> MerchantStatementRead.lookup(scope, org, a -> fail("facility grant")));
        scope.global = true;
        scope.rights = List.of("dashboard.finance.read", "shipment.finance.read");
        assertThrows(SecurityException.class, () -> MerchantStatementRead.lookup(scope, org, a -> fail("owner role or unrelated grant")));
    }

    @Test void rejectsWrongOrganizationAndSubstitutionWithUniformDenial() {
        var scope = new Workspace();
        var denied = assertThrows(SecurityException.class, () -> MerchantStatementRead.lookup(
                scope, randomUUID(), a -> fail("foreign query")));
        var thrown = assertThrows(SecurityException.class, () -> MerchantStatementRead.lookup(
                scope, org, a -> Optional.of(rows(randomUUID(), id))));
        assertEquals(denied.getMessage(), thrown.getMessage());
    }

    @Test void withholdsResultOnRevocationOrMembershipChangeDuringRead() {
        for (int change : List.of(1, 2, 3)) {
            var scope = new Workspace();
            assertThrows(SecurityException.class, () -> MerchantStatementRead.lookup(scope, org, a -> {
                if (change == 1) scope.active = false;
                if (change == 2) scope.version++;
                if (change == 3) scope.global = false;
                return Optional.of(rows(org, id));
            }));
        }
    }
}

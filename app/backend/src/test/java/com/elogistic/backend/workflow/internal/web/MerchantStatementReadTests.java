package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Context;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Scope;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class MerchantStatementReadTests {
    private final UUID org = randomUUID(), id = randomUUID(), membership = randomUUID();
    private static final String READ = "cod.statement.read";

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
        assertEquals(id, MerchantStatementRead.detail(scope, org, id, this::rows).settlement());
        scope.global = false;
        assertThrows(SecurityException.class, () -> MerchantStatementRead.detail(scope, org, id,
                (o, s) -> fail("facility grant")));
        scope.global = true;
        scope.rights = List.of("dashboard.finance.read", "shipment.finance.read");
        assertThrows(SecurityException.class, () -> MerchantStatementRead.detail(scope, org, id,
                (o, s) -> fail("owner role or unrelated grant")));
    }

    @Test void rejectsWrongOrganizationAndSubstitutionWithUniformDenial() {
        var scope = new Workspace();
        var denied = assertThrows(SecurityException.class, () -> MerchantStatementRead.detail(
                scope, randomUUID(), id, (o, s) -> fail("foreign query")));
        for (var other : List.of(rows(randomUUID(), id), rows(org, randomUUID()))) {
            var thrown = assertThrows(SecurityException.class, () -> MerchantStatementRead.detail(
                    scope, org, id, (o, s) -> other));
            assertEquals(denied.getMessage(), thrown.getMessage());
        }
    }

    @Test void withholdsResultOnRevocationOrMembershipChangeDuringRead() {
        for (int change : List.of(1, 2, 3)) {
            var scope = new Workspace();
            assertThrows(SecurityException.class, () -> MerchantStatementRead.detail(scope, org, id, (o, s) -> {
                if (change == 1) scope.active = false;
                if (change == 2) scope.version++;
                if (change == 3) scope.global = false;
                return rows(o, s);
            }));
        }
    }
}

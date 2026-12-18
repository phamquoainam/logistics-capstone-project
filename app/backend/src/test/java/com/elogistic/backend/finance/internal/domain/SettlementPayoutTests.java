package com.elogistic.backend.finance.internal.domain;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.SettlementPayout.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class SettlementPayoutTests {
    private final UUID org = randomUUID(), settlement = randomUUID(), actor = randomUUID();
    private final Approval approved = new Approval(org,settlement,2,randomUUID(),75_000);
    private final Command command = new Command(org,settlement,2,actor,randomUUID());
    private final Attempt attempt = new Attempt(randomUUID(),command,75_000);
    private final Pending pending = new Pending(approved,attempt);

    private Receipt receipt(Outcome outcome) {
        return new Receipt(randomUUID(),attempt.id(),org,settlement,75_000,outcome);
    }

    @Test void distinguishesMissingHistoryFromAuthorizedFirstAttemptAndRejectsNonPositiveAmounts() {
        assertThrows(IllegalArgumentException.class,()->decide(approved,command,null));
        assertEquals(Next.REQUEST_ONCE,decide(approved,command,new Unattempted(approved)));
        for (long invalid : List.of(0L,-1L))
            assertThrows(IllegalArgumentException.class,()->new Approval(org,settlement,2,actor,invalid));
    }

    @Test void blocksTheApproverAcrossSessionsAndRejectsForeignOrStaleApproval() {
        var own = new Command(org,settlement,2,approved.approver(),randomUUID());
        assertThrows(SecurityException.class,()->decide(approved,own,new Unattempted(approved)));
        assertThrows(SecurityException.class,()->new Pending(approved,new Attempt(randomUUID(),own,75_000)));
        for (var foreign : List.of(new Command(randomUUID(),settlement,2,actor,command.key()),
                new Command(org,randomUUID(),2,actor,command.key()),
                new Command(org,settlement,1,actor,command.key())))
            assertThrows(IllegalArgumentException.class,()->decide(approved,foreign,new Unattempted(approved)));
        var other = new Approval(org,settlement,2,randomUUID(),75_000);
        assertThrows(IllegalArgumentException.class,()->decide(approved,command,new Unattempted(other)));
    }

    @Test void recoversUncertainResultsOnlyThroughTheOriginalCommand() {
        assertEquals(Next.LOOK_UP_ORIGINAL,decide(approved,command,pending));
        for (var changed : List.of(new Command(org,settlement,2,actor,randomUUID()),
                new Command(org,settlement,2,randomUUID(),command.key()))) {
            assertThrows(IllegalArgumentException.class,()->decide(approved,changed,pending));
            var resolved = new Resolved(pending,receipt(Outcome.SUCCEEDED));
            assertThrows(IllegalArgumentException.class,()->decide(approved,changed,resolved));
        }
        assertFalse(pending.toString().contains(command.key().toString()));
    }

    @Test void requiresExactPaymentEvidenceAndNeverPaysAgainOnReplay() {
        assertThrows(IllegalArgumentException.class,()->new Pending(approved,new Attempt(attempt.id(),command,74_999)));
        assertThrows(IllegalArgumentException.class,()->new Resolved(pending,null));
        var ok = Outcome.SUCCEEDED;
        for (var wrong : List.of(new Receipt(randomUUID(),randomUUID(),org,settlement,75_000,ok),
                new Receipt(randomUUID(),attempt.id(),randomUUID(),settlement,75_000,ok),
                new Receipt(randomUUID(),attempt.id(),org,randomUUID(),75_000,ok),
                new Receipt(randomUUID(),attempt.id(),org,settlement,75_001,ok)))
            assertThrows(IllegalArgumentException.class,()->new Resolved(pending,wrong));
        var failed = new Resolved(pending,receipt(Outcome.FAILED));
        var paid = new Resolved(pending,receipt(ok));
        for (int i=0;i<2;i++) {
            assertEquals(Next.KEEP_OUTSTANDING,decide(approved,command,failed));
            assertEquals(Next.ALREADY_PAID,decide(approved,command,paid));
        }
    }
}

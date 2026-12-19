package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Assignment;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.SettlementPayout.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class SettlementPayoutTests {
    private final UUID org = randomUUID(), settlement = randomUUID(), actor = randomUUID();
    private final String digest = "b".repeat(64);
    private final Approval approved = new Approval(org,settlement,2,randomUUID(),75_000,digest);
    private final Command command = new Command(org,settlement,2,actor,randomUUID());
    private final Attempt attempt = new Attempt(randomUUID(),command,75_000);
    private final Pending pending = new Pending(approved,attempt);

    private final Object resource = new Object();
    private final Operation operation = new Operation(org, Action.PAYOUT, command.key());
    private final Assignment issued = new Assignment(actor,randomUUID(),1,operation);

    private final class Proof implements CodSettlementAccess {
        Operation expected = operation;
        Assignment first = issued, last = issued;
        boolean alias;
        int calls, comparisons;
        @Override public Assignment requireCurrent(Object actual, Operation scope) {
            if (resource != actual || !expected.equals(scope)) throw new SecurityException();
            return calls++ == 0 ? first : last;
        }
        @Override public void requireDistinct(Object actual, Operation scope, UUID approver) {
            assertSame(resource,actual);
            assertEquals(expected,scope);
            assertEquals(approved.approver(),approver);
            comparisons++;
            if (alias) throw new SecurityException();
        }
    }

    private Next decide(Approval current, Command requested, History history) {
        var proof = new Proof();
        var next = SettlementPayout.decide(resource,proof,current,requested,history);
        assertEquals(2,proof.calls);
        assertEquals(1,proof.comparisons);
        return next;
    }

    @Test void requiresAnExactIssuedPayoutOperationBeforeAndAfterCheckingPeople() {
        for (var wrong : List.of(
                new Assignment(randomUUID(),issued.assignmentId(),1,operation),
                new Assignment(actor,issued.assignmentId(),1,new Operation(randomUUID(),Action.PAYOUT,command.key())),
                new Assignment(actor,issued.assignmentId(),1,new Operation(org,Action.APPROVE,command.key())),
                new Assignment(actor,issued.assignmentId(),1,new Operation(org,Action.PAYOUT,randomUUID())),
                new Assignment(actor,issued.assignmentId(),1,new Operation(org,Action.READ,null)))) {
            var proof = new Proof();
            proof.first = wrong;
            assertThrows(SecurityException.class,()->SettlementPayout.decide(resource,proof,approved,command,pending));
            assertEquals(0,proof.comparisons);
        }
        assertThrows(IllegalArgumentException.class,()->new Operation(org,Action.READ,command.key()));
        assertThrows(IllegalArgumentException.class,()->new Operation(org,Action.PAYOUT,null));
        assertThrows(SecurityException.class,()->SettlementPayout.decide(new Object(),new Proof(),approved,command,pending));
        assertThrows(SecurityException.class,()->SettlementPayout.decide(resource,null,approved,command,pending));
        assertFalse(issued.toString().contains(actor.toString()));
        assertFalse(operation.toString().contains(command.key().toString()));
    }

    @Test void deniesAccountAliasesAndLateRevocationEvenOnSuccessfulReceiptReplay() {
        for (History state : List.of(new Unattempted(approved),pending,new Resolved(pending,receipt(Outcome.SUCCEEDED)))) {
            var proof = new Proof();
            proof.alias = true;
            assertThrows(SecurityException.class,()->SettlementPayout.decide(resource,proof,approved,command,state));
            assertEquals(1,proof.comparisons);
            for (var last : new Assignment[]{null,new Assignment(actor,issued.assignmentId(),2,operation)}) {
                var changed = new Proof();
                changed.last = last;
                assertThrows(SecurityException.class,()->SettlementPayout.decide(resource,changed,approved,command,state));
                assertEquals(2,changed.calls);
            }
        }
    }

    private Receipt receipt(Outcome outcome) {
        return new Receipt(randomUUID(),attempt.id(),org,settlement,75_000,outcome);
    }

    @Test void distinguishesMissingHistoryFromAuthorizedFirstAttemptAndRejectsNonPositiveAmounts() {
        assertThrows(IllegalArgumentException.class,()->decide(approved,command,null));
        assertEquals(Next.REQUEST_ONCE,decide(approved,command,new Unattempted(approved)));
        for (long invalid : List.of(0L,-1L))
            assertThrows(IllegalArgumentException.class,()->new Approval(org,settlement,2,actor,invalid,digest));
    }

    @Test void blocksTheApproverAcrossSessionsAndRejectsForeignOrStaleApproval() {
        var own = new Command(org,settlement,2,approved.approver(),randomUUID());
        assertThrows(SecurityException.class,()->decide(approved,own,new Unattempted(approved)));
        assertThrows(SecurityException.class,()->new Pending(approved,new Attempt(randomUUID(),own,75_000)));
        for (var foreign : List.of(new Command(randomUUID(),settlement,2,actor,command.key()),
                new Command(org,randomUUID(),2,actor,command.key()),
                new Command(org,settlement,1,actor,command.key())))
            assertThrows(IllegalArgumentException.class,()->decide(approved,foreign,new Unattempted(approved)));
        var changed = new Approval(org, settlement, 2, approved.approver(), 75_000, "a".repeat(64));
        assertThrows(IllegalArgumentException.class, () -> decide(changed, command, pending));
        assertThrows(IllegalArgumentException.class, () -> new Approval(org, settlement, 2, actor, 75_000, null));
        var other = new Approval(org,settlement,2,approved.approver(),75_001,digest);
        assertThrows(IllegalArgumentException.class,()->decide(approved,command,new Unattempted(other)));
    }

    @Test void recoversUncertainResultsOnlyThroughTheOriginalCommand() {
        assertEquals(Next.LOOK_UP_ORIGINAL,decide(approved,command,pending));
        for (var changed : List.of(new Command(org,settlement,2,actor,randomUUID()),
                new Command(org,settlement,2,randomUUID(),command.key()))) {
            assertThrows(SecurityException.class,()->decide(approved,changed,pending));
            var resolved = new Resolved(pending,receipt(Outcome.SUCCEEDED));
            assertThrows(SecurityException.class,()->decide(approved,changed,resolved));
            // Even a fresh valid admission does not own the previous attempt under a different key or actor.
            for (History history : List.of(pending,resolved)) {
                var fresh = new Proof();
                fresh.expected = new Operation(org,Action.PAYOUT,changed.key());
                fresh.first = fresh.last = new Assignment(changed.executor(),randomUUID(),1,fresh.expected);
                assertThrows(IllegalArgumentException.class,()->
                        SettlementPayout.decide(resource,fresh,approved,changed,history));
                assertEquals(1,fresh.comparisons);
            }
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

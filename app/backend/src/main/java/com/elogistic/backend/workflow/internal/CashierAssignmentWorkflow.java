package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CashierShiftDirectory;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Isolated Operations composition only. Each call requires fresh Station admission through commit. */
public interface CashierAssignmentWorkflow {
    record Candidate(UUID accountId, String displayName) {
        @Override public String toString() { return "Candidate[redacted]"; }
    }
    List<Candidate> candidates(String encoded, UUID request, UUID station);
    <T> T withDirectory(String encoded, UUID request, UUID station, Function<CashierShiftDirectory.Access, T> work);
    <T> T withAssignment(String encoded, UUID request, UUID station, UUID cashier, CashierShiftAccess.Action action,
                         BiFunction<UUID, CashierShiftAccess, T> work);
}

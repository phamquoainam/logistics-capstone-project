package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CashierShiftDirectory;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Explicit isolated TEST composition. Each call acquires a fresh manager and Station proof. */
public final class StationCashierAssignmentWorkflow implements CashierAssignmentWorkflow {
    private final CashierShiftWorkflow shifts;

    public StationCashierAssignmentWorkflow(CashierShiftWorkflow shifts) {
        this.shifts = Objects.requireNonNull(shifts);
    }

    @Override public List<Candidate> candidates(String encoded, UUID request, UUID station) {
        return shifts.candidates(encoded, request, station).stream()
                .map(row -> new Candidate(row.accountId(), row.displayName())).toList();
    }

    @Override public <T> T withDirectory(String encoded, UUID request, UUID station,
                                         Function<CashierShiftDirectory.Access, T> work) {
        return shifts.withDirectory(encoded, request, station, check -> work.apply(check::accept));
    }

    @Override public <T> T withAssignment(String encoded, UUID request, UUID station, UUID cashier,
            CashierShiftAccess.Action action, BiFunction<UUID, CashierShiftAccess, T> work) {
        return shifts.withAssignment(encoded, request, station, cashier, action, work);
    }
}

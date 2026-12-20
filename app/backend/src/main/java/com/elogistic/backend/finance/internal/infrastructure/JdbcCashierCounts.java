package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierCounts;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Item;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Original;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceDeliveryEvidence;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.NoteCount;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import com.elogistic.backend.finance.internal.infrastructure.JdbcRemittancePostings.PendingCount;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.sql.DataSource;

public final class JdbcCashierCounts implements CashierCounts {
    private final DataSource source;
    private final JdbcRemittancePostings postings;
    private final RemittanceDeliveryEvidence orders;
    private final JdbcRemittanceRequests originals;

    public JdbcCashierCounts(DataSource source, RemittanceDeliveryEvidence orders, String environment, String policy) {
        this(source, orders, environment, policy, new JdbcCashierShiftCommands(source, environment).openings());
    }

    JdbcCashierCounts(DataSource source, RemittanceDeliveryEvidence orders, String environment, String policy,
                      JdbcRemittanceShifts.OpeningSource openings) {
        this.source = Objects.requireNonNull(source);
        this.orders = Objects.requireNonNull(orders);
        this.postings = new JdbcRemittancePostings(source, environment, policy, openings);
        this.originals = new JdbcRemittanceRequests(source, environment);
    }

    private static Form form(PendingCount proof) {
        var selection = proof.selection();
        var items = IntStream.range(0, selection.items().size()).mapToObj(i -> {
            var due = selection.items().get(i);
            var declared = proof.declarations().get(i);
            if (!due.collectionId().equals(declared.collectionId())) throw unavailable();
            return new Item(due.collectionId(), due.assignmentVersion(), due.dueVnd(), declared.declaredVnd());
        }).toList();
        return new Form(proof.requestId(), selection.courierId(), proof.policyVersion(),
                new Original(new Reference(selection.shiftId(), selection.shiftVersion()),
                        new Reference(selection.shiftAssignmentId(), selection.shiftAssignmentVersion()), items));
    }

    private static void requireCount(CodTransaction tx, RemittanceAccess access, CashierShiftAccess staff,
                                     UUID cashier, UUID station) {
        RemittanceAccess.Action.COUNT.requireScope(tx.requireCurrent(), access, cashier, station);
        if (staff == null) throw new SecurityException();
        staff.requireCurrent(tx.requireCurrent(), CashierShiftAccess.Action.COUNT, cashier, station, cashier);
        tx.requireCurrent();
    }

    @Override public Form preview(RemittanceAccess access, CashierShiftAccess staff, UUID cashier, UUID station,
                                  UUID request, Reference shift, Reference assignment) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            requireCount(tx, access, staff, cashier, station);
            var result = form(postings.pendingCount(access, cashier, station, request, staff));
            if (!result.original().shift().equals(shift) || !result.original().shiftAssignment().equals(assignment))
                throw unavailable();
            requireCount(tx, access, staff, cashier, station);
            return result;
        } catch (RuntimeException | Error error) {
            holder.setRollbackOnly();
            throw error;
        }
    }

    @Override public Receipt confirm(RemittanceAccess access, CashierShiftAccess staff, UUID cashier, UUID station,
                                     UUID key, Command command) {
        return resolve(access, Objects.requireNonNull(staff), cashier, station, key, command, true);
    }

    @Override public Receipt receipt(RemittanceAccess access, UUID cashier, UUID station, UUID key, Command original) {
        return resolve(access, null, cashier, station, key, original, false);
    }

    private Receipt resolve(RemittanceAccess access, CashierShiftAccess staff, UUID cashier, UUID station,
                            UUID key, Command command, boolean write) {
        var tx = new CodTransaction(source, write);
        var holder = tx.requireCurrent();
        try {
            if (write) requireCount(tx, access, staff, cashier, station);
            var request = command.form().requestId();
            var proof = postings.originalCount(access, cashier, station, request);
            if (!form(proof).equals(command.form())) throw conflict();
            var observed = measurements(command);
            var receipt = write
                    ? postings.countVerified(access, staff, orders, cashier, station, request, key, observed)
                    : originals.recoverCount(access, cashier, key, request, proof.selection(), proof.policyVersion(), observed);
            var lines = originals.readReceipt(request, proof.selection()).lines();
            for (var line : lines)
                if (!receipt.equals(line.count().orElseThrow(JdbcCashierCounts::unavailable).receiptId()))
                    throw unavailable();
            if (write) requireCount(tx, access, staff, cashier, station);
            else RemittanceAccess.Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, station);
            tx.requireCurrent();
            return new Receipt(request, lines);
        } catch (RuntimeException | Error error) {
            holder.setRollbackOnly();
            throw error;
        }
    }

    static List<Observed> measurements(Command command) {
        var remaining = new HashSet<UUID>();
        command.form().original().items().forEach(i -> remaining.add(i.collectionId()));
        var result = command.observations().stream().map(row -> {
            if (!remaining.remove(row.collectionId()) || row.zeroConfirmed() != row.notes().isEmpty()) throw conflict();
            var notes = row.notes().stream().map(n -> new NoteCount(n.denominationVnd(), n.quantity())).toList();
            long amount = 0;
            for (var note : notes)
                amount = Math.addExact(amount, Math.multiplyExact(note.denominationVnd(), note.quantity()));
            return new Observed(row.collectionId(), amount, notes);
        }).toList();
        if (!remaining.isEmpty()) throw conflict();
        return result;
    }

    private static IllegalArgumentException conflict() { return new IllegalArgumentException("COD_COUNT_RECEIPT_CONFLICT"); }
    private static IllegalStateException unavailable() { return new IllegalStateException("COD_COUNT_UNAVAILABLE"); }
}

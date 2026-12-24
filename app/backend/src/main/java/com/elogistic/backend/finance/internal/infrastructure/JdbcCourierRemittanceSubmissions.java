package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Original;
import com.elogistic.backend.finance.api.CourierRemittanceSubmissions;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceDeliveryEvidence;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;

/** V91 collection, Orders proof and V96.1 opening on the admission transaction. */
public final class JdbcCourierRemittanceSubmissions implements CourierRemittanceSubmissions {
    private final DataSource source;
    private final RemittanceDeliveryEvidence orders;
    private final JdbcRemittancePostings postings;

    public JdbcCourierRemittanceSubmissions(DataSource source, RemittanceDeliveryEvidence orders,
                                           String environment, String denominationPolicy) {
        this.source = Objects.requireNonNull(source);
        this.orders = Objects.requireNonNull(orders);
        this.postings = new JdbcRemittancePostings(source, environment, denominationPolicy,
                new JdbcCashierShiftCommands(source, environment).openings());
    }

    @Override public List<Amount> review(RemittanceAccess access, UUID courier, UUID station, Reference shift,
                                         Reference assignment, List<UUID> collections) {
        var review = postings.reviewVerified(access, orders, courier, station, shift, assignment, collections);
        var proof = review.admission();
        if (!proof.cashierOpened() || !proof.submitAuthorized() || !courier.equals(proof.courierId())
                || !station.equals(proof.stationId()) || !shift.id().equals(proof.shiftId())
                || shift.version() != proof.shiftVersion() || !assignment.id().equals(proof.shiftAssignmentId())
                || assignment.version() != proof.shiftAssignmentVersion())
            throw new IllegalStateException("COD_REMITTANCE_UNAVAILABLE");
        return review.selection().items().stream()
                .map(d -> new Amount(d.collectionId(), d.assignmentVersion(), d.dueVnd())).toList();
    }

    @Override public UUID submit(RemittanceAccess access, UUID courier, UUID station, UUID key, Original original) {
        var tx = new CodTransaction(source, true);
        var holder = tx.requireCurrent();
        try {
            // The internal recovery path only needs READ. This command requires SUBMIT even for replay.
            RemittanceAccess.Action.SUBMIT.requireScope(holder, access, courier, station);
            var request = postings.submitVerified(access, orders, courier, key,
                    JdbcRemittanceRequests.selection(courier, station, original),
                    JdbcRemittanceRequests.declarations(original));
            RemittanceAccess.Action.SUBMIT.requireScope(tx.requireCurrent(), access, courier, station);
            tx.requireCurrent();
            return request;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }
}

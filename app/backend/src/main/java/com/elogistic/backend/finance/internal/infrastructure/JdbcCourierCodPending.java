package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.finance.api.BusinessObligations;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Read under the owning delivery locks. No read-side initialization or payment command. */
public final class JdbcCourierCodPending implements PendingReads, BusinessObligations.CodDispatch {
    private static final String QUERY = """
        SELECT o.id, o.revision, o.amount_vnd, o.currency
        FROM finance.cod_obligation o
        WHERE o.shipment_id=? AND o.organization_id=? AND o.quote_id=?
          AND o.booking_operation_key=? AND o.environment=? AND o.policy_version=?
          AND NOT EXISTS (SELECT 1 FROM finance.cod_collection c WHERE c.obligation_id=o.id)
        """;
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;

    public JdbcCourierCodPending(DataSource source, String environment) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.environment = environment;
    }

    @Override
    public <T> T readPending(PendingAccess access, Delivery delivery, Function<View, T> projection) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment))) throw unavailable();
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        Operation.READ.requireScope(holder, access, delivery);
        access.requireDelivery(delivery);
        var booking = access.requireBooking(holder, delivery);
        if (booking == null || !delivery.shipmentId().equals(booking.shipmentId())
                || !environment.equals(booking.environment())) throw unavailable();
        tx.requireCurrent();
        Result captured = lookup(booking, delivery);
        Runnable current = () -> {
            tx.requireCurrent();
            if (!captured.equals(lookup(booking, delivery))) throw unavailable();
        };
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                // Do not retain or re-open the issuer's public Access after its callback.
                current.run();
            }
        });
        return CourierCodView.project(holder, access, delivery, captured, () -> {
            tx.requireCurrent();
            if (!booking.equals(access.requireBooking(holder, delivery))) throw unavailable();
            current.run();
        }, projection);
    }

    Result lookup(BookedLoad booking, Delivery delivery) {
        if (!booking.parcelIds().equals(delivery.parcels().stream().map(ReleasedParcel::parcelId).toList()))
            return Unavailable.INCOMPLETE;
        Terms terms = uncollected(booking);
        return terms == null ? Unavailable.SOURCE_UNAVAILABLE : new Pending(terms, delivery, Method.SIMULATED_CASH);
    }

    private Terms uncollected(BookedLoad booking) {
        var rows = jdbc.query(QUERY, (rs, index) -> new Terms(
                new Reference(rs.getObject("id", UUID.class), rs.getLong("revision")), booking.shipmentId(),
                new Money(rs.getLong("amount_vnd"), rs.getString("currency")), booking.policyVersion(),
                booking.parcelIds()), booking.shipmentId(), CodBeneficiaries.resolve(jdbc, booking), booking.quoteId(),
                booking.operationKey(), environment, booking.policyVersion());
        return rows.size() == 1 && rows.getFirst().expected().equals(booking.quoted()) ? rows.getFirst() : null;
    }

    @Override public void requireUncollected(Function<Object, BookedLoad> proof) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment))) throw unavailable();
        var tx = new CodTransaction(source, true);
        var booking = proof.apply(tx.requireCurrent());
        if (booking == null || !environment.equals(booking.environment())) throw unavailable();
        tx.requireCurrent();
        var terms = uncollected(booking);
        if (terms == null) throw unavailable();
        tx.lockObligation(jdbc, terms.obligation().id(), true);
        // A competing collection may have committed while waiting. Always read again.
        Runnable current = () -> {
            tx.requireCurrent();
            if (!terms.equals(uncollected(booking))) throw unavailable();
        };
        current.run();
        if (!booking.equals(proof.apply(tx.requireCurrent()))) throw unavailable();
        current.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { current.run(); }
        });
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_SOURCE_UNAVAILABLE");
    }
}

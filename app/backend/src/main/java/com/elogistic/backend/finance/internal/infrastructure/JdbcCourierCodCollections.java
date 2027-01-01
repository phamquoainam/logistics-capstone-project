package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections;
import com.elogistic.backend.finance.internal.domain.CodCollectionCheck;
import com.elogistic.backend.finance.internal.domain.CodCollectionCheck.ResultCode;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Default off. One native command per owning READ COMMITTED transaction. */
public final class JdbcCourierCodCollections implements CourierCodCollections {
    private final DataSource source;
    private final String environment;
    private final JdbcTemplate jdbc;
    private final JdbcCourierCodPending pending;
    private final JdbcOriginalCodReceipts receipts;

    public JdbcCourierCodCollections(DataSource source, String environment) {
        this.source = Objects.requireNonNull(source);
        this.environment = environment;
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        pending = new JdbcCourierCodPending(source, environment);
        receipts = new JdbcOriginalCodReceipts(source, environment);
    }

    @Override public <T> T read(Access access, Delivery delivery, Function<View, T> projection) {
        if (!(access instanceof PendingAccess scope)) throw denied();
        return pending.readPending(scope, delivery, projection);
    }

    @Override public Recorded confirm(Access access, Confirmation command) {
        if (!(access instanceof CollectionAccess scope) || command == null
                || !("LOCAL".equals(environment) || "TEST".equals(environment))) throw denied();
        var tx = new CodTransaction(source, true);
        var holder = tx.requireCurrent();
        try {
            var delivery = command.delivery();
            var obligation = command.terms().obligation();
            Runnable authorized = () -> {
                Operation.CONFIRM.requireScope(tx.requireCurrent(), scope, delivery);
                if (!delivery.courierId().equals(scope.courierId()) || !delivery.siteId().equals(scope.siteId()))
                    throw denied();
                tx.requireCurrent();
            };
            authorized.run();
            lock("key/" + environment + "/" + delivery.courierId() + "/" + command.key());
            tx.lockObligation(jdbc, obligation.id(), false);
            authorized.run();
            // Read after both locks in a separate statement. An unreadable existing
            // receipt must never be classified as a fresh collection.
            if (hasOriginalKey(delivery.courierId(), command.key()))
                return original(receipts.recover(scope, command.key()), command, authorized);

            scope.requireDelivery(delivery);
            var booking = scope.requireBooking(holder, delivery);
            if (booking == null || !delivery.shipmentId().equals(booking.shipmentId())
                    || !environment.equals(booking.environment())) throw denied();
            authorized.run();
            var current = pending.lookup(booking, delivery);
            require(current, command, ResultCode.MATCH);
            scope.requireEvidence(command);
            scope.requireDelivery(delivery);
            if (!booking.equals(scope.requireBooking(holder, delivery))) throw denied();
            authorized.run();
            scope.completeDelivery(holder, command);
            authorized.run();
            var group = command.evidence().attempt();
            var load = scope.requireOriginalAttempt(holder, group.id(), obligation.id());
            if (load == null || !delivery.equals(load.delivery()) || !command.evidence().equals(load.evidence()))
                throw denied();
            authorized.run();
            var result = receipts.insertAndVerify(scope, command.key(),
                    collection -> persist(collection, command, booking, load));
            return original(result, command, authorized);
        } catch (RuntimeException | Error failure) {
            // The caller may catch a failure after the owning delivery writes.
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private void lock(String identity) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",
                (rs, i) -> 0, "finance.cod_collection/v1/" + identity);
    }

    private boolean hasOriginalKey(UUID courier, UUID key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM finance.cod_collection
                           WHERE courier_id=? AND environment=? AND original_key=?)
            """, Boolean.class, courier, environment, key));
    }

    private static Recorded original(Result result, Confirmation command, Runnable authorized) {
        require(result, command, ResultCode.REPLAY);
        authorized.run();
        return (Recorded) result;
    }

    private static void require(Result result, Confirmation command, ResultCode expected) {
        var actual = CodCollectionCheck.compare(result, command);
        if (actual != expected) throw new IllegalStateException("COD_" + actual.name());
    }

    private void persist(UUID collection, Confirmation command, BookedLoad booking, CompletedLoad load) {
        var terms = command.terms();
        // The independently confirmed amount is a predicate. Only the obligation supplies money.
        int inserted = jdbc.update("""
            INSERT INTO finance.cod_collection
              (id,obligation_id,attempt_id,environment,courier_id,original_key,received_vnd,cash_confirmed,method)
            SELECT ?,o.id,?,o.environment,?,?,o.amount_vnd,?,? FROM finance.cod_obligation o
            WHERE o.id=? AND o.revision=? AND o.shipment_id=? AND o.environment=?
              AND o.organization_id=? AND o.quote_id=? AND o.booking_operation_key=?
              AND o.policy_version=? AND o.currency='VND' AND o.amount_vnd=?
            """, collection, load.evidence().attempt().id(), load.delivery().courierId(), command.key(),
                command.cash().confirmed(), command.method().name(), terms.obligation().id(),
                terms.obligation().version(), booking.shipmentId(), environment, CodBeneficiaries.resolve(jdbc, booking),
                booking.quoteId(), booking.operationKey(), booking.policyVersion(), command.cash().received().minorUnits());
        if (inserted != 1) throw denied();
        for (var pod : load.evidence().pods()) {
            if (jdbc.update("""
                INSERT INTO finance.cod_collection_item(collection_id,parcel_id,delivery_attempt_id,pod_id)
                VALUES (?,?,?,?)
                """, collection, pod.parcelId(), load.attempts().get(pod.parcelId()), pod.podId()) != 1)
                throw denied();
        }
    }

    private static SecurityException denied() { return new SecurityException("COD_AUTHORITY_REQUIRED"); }
}

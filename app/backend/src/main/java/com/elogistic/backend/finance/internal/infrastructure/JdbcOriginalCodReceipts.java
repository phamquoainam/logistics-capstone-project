package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.finance.api.RemittanceDeliveryEvidence;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Original Finance evidence. Neither the recovery nor the remittance path can start a collection. */
public final class JdbcOriginalCodReceipts implements OriginalReceipts {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;

    public JdbcOriginalCodReceipts(DataSource source, String environment) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.environment = environment;
    }

    private record Header(UUID collection, UUID attempt, UUID obligation, long revision,
                          UUID shipment, String policy, Money amount, Instant collected) {}
    private record Item(UUID parcel, UUID deliveryAttempt, UUID pod) {}
    private record Snapshot(Header header, List<Item> items) {}

    private Snapshot persisted(UUID actor, UUID key) {
        var headers = jdbc.query("""
            SELECT c.id,c.attempt_id,c.obligation_id,o.revision,o.shipment_id,o.policy_version,
                   o.amount_vnd,o.currency,c.collected_at
            FROM finance.cod_collection c
            JOIN finance.cod_obligation o ON o.id=c.obligation_id AND o.environment=c.environment
            WHERE c.courier_id=? AND c.environment=? AND c.original_key=?
              AND c.method='SIMULATED_CASH' AND c.cash_confirmed AND c.received_vnd=o.amount_vnd
            """, (r, n) -> new Header(r.getObject(1, UUID.class), r.getObject(2, UUID.class),
                r.getObject(3, UUID.class), r.getLong(4), r.getObject(5, UUID.class), r.getString(6),
                new Money(r.getLong(7), r.getString(8)), r.getTimestamp(9).toInstant()), actor, environment, key);
        if (headers.size() != 1) return null;
        Header row = headers.getFirst();
        var items = jdbc.query("""
            SELECT parcel_id,delivery_attempt_id,pod_id FROM finance.cod_collection_item
            WHERE collection_id=? ORDER BY parcel_id
            """, (r, n) -> new Item(r.getObject(1, UUID.class), r.getObject(2, UUID.class),
                r.getObject(3, UUID.class)), row.collection());
        return new Snapshot(row, List.copyOf(items));
    }

    // PostgreSQL exposes a transaction's own inserts. Only the writer may inspect that
    // particular row before commit, even across multiple reader instances on the same resource.
    private record Insertion(Object holder, UUID collection) implements TransactionSynchronization {}

    Result insertAndVerify(CollectionAccess access, UUID key, Consumer<UUID> insert) {
        var tx = new CodTransaction(source, true);
        var pending = new Insertion(tx.requireCurrent(), UUID.randomUUID());
        TransactionSynchronizationManager.registerSynchronization(pending);
        insert.accept(pending.collection());
        tx.requireCurrent();
        return read(access, key, pending);
    }

    static void requireCommitted(Object holder, UUID collection) {
        for (var sync : TransactionSynchronizationManager.getSynchronizations()) {
            if (sync instanceof Insertion row && row.holder() == holder && row.collection().equals(collection))
                throw unavailable();
        }
    }

    @Override public Result recover(OriginalAccess access, UUID originalKey) {
        return read(access, originalKey, null);
    }

    private Result read(OriginalAccess access, UUID originalKey, Insertion pending) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment)) || originalKey == null
                || originalKey.equals(new UUID(0, 0))) throw unavailable();
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        access.requireCurrent(holder);
        UUID actor = access.courierId(), site = access.siteId();
        Runnable authorized = () -> {
            Operation.CONFIRM.requireScope(tx.requireCurrent(), access, actor, site);
            if (!actor.equals(access.courierId()) || !site.equals(access.siteId())) throw unavailable();
            tx.requireCurrent();
        };
        authorized.run();
        var snapshot = persisted(actor, originalKey);
        authorized.run();
        if (snapshot == null || snapshot.items().isEmpty()) return Unavailable.SOURCE_UNAVAILABLE;
        var h = snapshot.header();
        if (pending == null) requireCommitted(holder, h.collection());
        else if (pending.holder() != holder || !pending.collection().equals(h.collection())) throw unavailable();
        var load = access.requireOriginalAttempt(holder, h.attempt(), h.obligation());
        if (load == null || !site.equals(load.delivery().siteId())) throw unavailable();
        var receipt = verified(actor, originalKey, snapshot, load);
        access.requireReceipt(receipt);
        authorized.run();
        Runnable current = () -> {
            tx.requireCurrent();
            if (!snapshot.equals(persisted(actor, originalKey))) throw unavailable();
        };
        current.run();
        if (!load.equals(access.requireOriginalAttempt(holder, h.attempt(), h.obligation()))) throw unavailable();
        authorized.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { current.run(); }
        });
        return receipt;
    }

    private static Recorded verified(UUID actor, UUID originalKey, Snapshot snapshot, CompletedLoad load) {
        var h = snapshot.header();
        if (load == null || !actor.equals(load.delivery().courierId())
                || !h.shipment().equals(load.delivery().shipmentId())
                || !h.attempt().equals(load.evidence().attempt().id())
                || load.attempts().size() != snapshot.items().size()) throw unavailable();
        // PostgreSQL and Java order UUIDs differently. Compare exact bindings by identity.
        var expected = load.evidence().pods().stream()
                .map(p -> new Item(p.parcelId(), load.attempts().get(p.parcelId()), p.podId()))
                .collect(java.util.stream.Collectors.toSet());
        if (!expected.equals(java.util.Set.copyOf(snapshot.items()))) throw unavailable();
        var terms = new Terms(new Reference(h.obligation(), h.revision()), h.shipment(), h.amount(),
                h.policy(), snapshot.items().stream().map(Item::parcel).toList());
        var confirmation = new Confirmation(originalKey, terms, load.delivery(),
                new CashAcknowledgement(h.amount(), true), load.evidence());
        return new Recorded(h.collection(), confirmation, h.collected());
    }

    /** Only inside the locked review, submission or count path. The original collection key stays in Finance. */
    Recorded remittance(Object resource, UUID courier, UUID collection, Runnable authorized,
                         RemittanceDeliveryEvidence history) {
        // Reading an immutable receipt also serves a read-only Courier review.
        // Posting entry points independently require a writable physical transaction.
        var tx = new CodTransaction(source, false);
        if (resource != tx.requireCurrent() || !"TEST".equals(environment) || history == null) throw unavailable();
        authorized.run();
        requireCommitted(tx.requireCurrent(), collection);
        var keys = jdbc.query("""
                SELECT original_key FROM finance.cod_collection
                 WHERE id=? AND courier_id=? AND environment=? AND cash_confirmed AND method='SIMULATED_CASH'
                """, (rs, n) -> rs.getObject(1, UUID.class), collection, courier, environment);
        if (keys.size() != 1 || keys.getFirst() == null) throw unavailable();
        var key = keys.getFirst();
        var snapshot = persisted(courier, key);
        if (snapshot == null || snapshot.items().isEmpty()) throw unavailable();
        var h = snapshot.header();
        if (!collection.equals(h.collection()) || !CodBeneficiaries.supported(h.policy(), environment)) throw unavailable();
        final class Binding implements RemittanceDeliveryEvidence.Access {
            boolean live = true;
            boolean checked;
            public void requireCurrent(Object bound, String env, UUID owner, UUID shipment, UUID attempt, UUID debt) {
                if (!live || bound != resource || tx.requireCurrent() != bound || !environment.equals(env)
                        || !courier.equals(owner) || !h.shipment().equals(shipment)
                        || !h.attempt().equals(attempt) || !h.obligation().equals(debt)) throw unavailable();
                authorized.run();
                tx.requireCurrent();
                checked = true;
            }
        }
        var binding = new Binding();
        CompletedLoad load;
        try {
            load = history.requireCompleted(binding, courier, h.shipment(), h.attempt(), h.obligation());
        } finally {
            binding.live = false;
        }
        if (!binding.checked || load == null) throw unavailable();
        var receipt = verified(courier, key, snapshot, load);
        authorized.run();
        Runnable current = () -> {
            tx.requireCurrent();
            if (!snapshot.equals(persisted(courier, key))) throw unavailable();
        };
        current.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { current.run(); }
        });
        return receipt;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_RECEIPT_UNAVAILABLE");
    }
}

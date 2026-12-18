package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Item;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Receipt;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Collection;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Obligation;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Checks;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Restriction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bind V91 receipt items to Orders evidence. Controls and uncollected outcomes need independent sources. */
final class JdbcReconciliationSources implements JdbcReconciliationJournal.Sources {
    record Control(Restriction restriction, EvidenceTime observed) {}
    interface Controls {
        Control requireCurrent(Object resource, CodReconciliationDay day, Obligation obligation);
        Checks requireUncollected(Object resource, CodReconciliationDay day, Obligation obligation);
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final ReconciliationDeliveryEvidence deliveries;
    private final Controls controls;

    JdbcReconciliationSources(DataSource source, ReconciliationDeliveryEvidence deliveries, Controls controls) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.deliveries = Objects.requireNonNull(deliveries);
        this.controls = Objects.requireNonNull(controls);
    }

    @Override public List<Checks> verify(JdbcReconciliationJournal.Scope scope, CodReconciliationDay day,
                                         List<Obligation> obligations) {
        var pending = new HashMap<UUID,Optional<Collection>>();
        for (var row : scope.observations()) {
            if (pending.putIfAbsent(row.obligation(), row.line().map(l -> l.collection())) != null)
                throw new Unavailable();
        }
        var result = new ArrayList<Checks>();
        for (var due : obligations) {
            var item = pending.remove(due.id());
            if (item == null || !scope.assignment().organizationId().equals(due.organization())) throw new Unavailable();
            if (item.isEmpty()) {
                var proof = controls.requireUncollected(scope.resource(), day, due);
                if (proof == null || !proof.obligation().equals(due) || proof.delivered().isPresent()
                        || !proof.pods().isEmpty()) throw new Unavailable();
                result.add(proof);
            } else {
                result.add(collected(scope, day, due, item.orElseThrow()));
            }
        }
        if (!pending.isEmpty()) throw new Unavailable();
        return List.copyOf(result);
    }

    private Checks collected(JdbcReconciliationJournal.Scope scope, CodReconciliationDay day,
                             Obligation due, Collection cash) {
        if (!cash.organization().equals(due.organization()) || !cash.shipment().equals(due.shipment())
                || !cash.obligation().equals(due.id()) || cash.receivedVnd() != due.expectedVnd()
                || TransactionSynchronizationManager.getResource(source) != scope.resource()) throw new Unavailable();
        var receipt = load(cash);
        var thread = Thread.currentThread();
        class Admission implements ReconciliationDeliveryEvidence.Access {
            boolean open = true;
            boolean verified;
            public Receipt requireCurrent(Object resource) {
                if (thread != Thread.currentThread() || !open || resource != scope.resource()
                        || TransactionSynchronizationManager.getResource(source) != resource
                        || !scope.assignment().equals(scope.access().requireCurrent(resource, due.organization())))
                    throw new SecurityException();
                verified = true;
                return receipt;
            }
        }
        var access = new Admission();
        List<ReconciliationDeliveryEvidence.Time> times;
        try {
            times = List.copyOf(deliveries.verify(access));
        } finally {
            access.open = false;
        }
        if (!access.verified || !receipt.equals(load(cash))) throw new Unavailable();
        var expected = new HashSet<UUID>();
        for (var item : receipt.items()) if (!expected.add(item.parcel())) throw new Unavailable();
        var pods = new HashMap<UUID,EvidenceTime>();
        Instant occurred = null, recorded = null;
        for (var fact : times) {
            if (!expected.contains(fact.parcel()) || fact.deliveredAt().isAfter(receipt.collectedAt())
                    || fact.podAcceptedAt().isAfter(fact.deliveredAt())
                    || fact.deliveryRecordedAt().isBefore(fact.deliveredAt())
                    || fact.podRecordedAt().isBefore(fact.podAcceptedAt())
                    || pods.putIfAbsent(fact.parcel(),new EvidenceTime(fact.podAcceptedAt(),fact.podRecordedAt())) != null)
                throw new Unavailable();
            if (occurred == null || fact.deliveredAt().isAfter(occurred)) occurred = fact.deliveredAt();
            if (recorded == null || fact.deliveryRecordedAt().isAfter(recorded)) recorded = fact.deliveryRecordedAt();
        }
        if (!pods.keySet().equals(expected)) throw new Unavailable();
        var control = controls.requireCurrent(scope.resource(),day,due);
        if (control == null) throw new Unavailable();
        return new Checks(due,expected,pods,Optional.of(new EvidenceTime(occurred,recorded)),
                control.restriction(),control.observed());
    }

    private Receipt load(Collection cash) {
        return jdbc.query("""
            SELECT c.attempt_id,i.parcel_id,i.delivery_attempt_id,i.pod_id
            FROM finance.cod_collection c
            JOIN finance.cod_collection_item i ON i.collection_id=c.id
            WHERE c.id=? AND c.obligation_id=? AND c.environment='TEST' AND c.courier_id=?
              AND c.received_vnd=? AND c.collected_at=? AND c.cash_confirmed AND c.method='SIMULATED_CASH'
            ORDER BY i.parcel_id
            """, rows -> {
                var items = new ArrayList<Item>();
                UUID group = null;
                while (rows.next()) {
                    var current = rows.getObject("attempt_id",UUID.class);
                    if (current == null || (group != null && !group.equals(current))) throw new Unavailable();
                    group = current;
                    items.add(new Item(rows.getObject("parcel_id",UUID.class),
                            rows.getObject("delivery_attempt_id",UUID.class), rows.getObject("pod_id",UUID.class)));
                }
                if (items.isEmpty()) throw new Unavailable();
                return new Receipt(cash.organization(),cash.shipment(),cash.obligation(),cash.collection(),
                        group,cash.courier(),cash.time().occurredAt(),items);
            },cash.collection(),cash.obligation(),cash.courier(),cash.receivedVnd(),
                java.sql.Timestamp.from(cash.time().occurredAt()));
    }
}

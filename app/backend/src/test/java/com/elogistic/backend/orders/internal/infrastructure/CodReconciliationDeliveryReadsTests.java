package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import com.elogistic.backend.testsupport.ReconciliationPreviewTestHost;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads.Collection;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads.Item;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads.Pending;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;

/** H2 decoder tests only. No operational receipt, role or delivery is issued. */
class CodReconciliationDeliveryReadsTests {
    private final CompletedDeliveryOccurrencesTests fixture = new CompletedDeliveryOccurrencesTests();
    private final UUID organization = UUID.randomUUID(), shipment = UUID.randomUUID(), courier = UUID.randomUUID();
    private final UUID group = UUID.randomUUID(), obligation = UUID.randomUUID(), receipt = UUID.randomUUID();
    private final Instant midnight = Instant.parse("2026-12-17T17:00:00Z");
    private JdbcCodReconciliationDeliveryReads reader;
    private JdbcTemplate sql;
    private Item first, second;

    @BeforeEach void prepare() {
        fixture.setup();
        sql = fixture.jdbc;
        first = parcel(1);
        second = parcel(2);
        UUID assignment = UUID.randomUUID(), site = UUID.randomUUID(), movement = UUID.randomUUID();
        sql.execute("CREATE TABLE orders.pilot_shipment(id UUID,organization_id UUID,owner_type TEXT)");
        sql.execute("CREATE TABLE orders.pilot_parcel(id UUID,shipment_id UUID)");
        sql.execute("""
                CREATE TABLE orders.cod_delivery_attempt(id UUID,obligation_id UUID,revision BIGINT,
                    shipment_id UUID,environment TEXT,courier_id UUID,site_id UUID,assignment_id UUID,
                    assignment_version BIGINT,release_movement_id UUID)
                """);
        sql.update("INSERT INTO orders.pilot_shipment VALUES (?,?,'BUSINESS')", shipment, organization);
        sql.update("INSERT INTO orders.pilot_parcel VALUES (?,?),(?,?)", first.parcel(), shipment, second.parcel(), shipment);
        sql.update("INSERT INTO orders.cod_delivery_attempt VALUES (?,?,1,?,'TEST',?,?,?,1,?)",
                group, obligation, shipment, courier, site, assignment, movement);
        for (String table : List.of("delivery_attempt", "delivery_pod_reservation", "delivery_pod_evidence")) {
            String name = "orders." + table;
            sql.execute("ALTER TABLE " + name + " ADD site_id UUID");
            sql.execute("ALTER TABLE " + name + " ADD custody_version BIGINT DEFAULT 2");
            if (!table.equals("delivery_attempt")) sql.execute("ALTER TABLE " + name + " ADD release_movement_id UUID");
            sql.update("UPDATE " + name + " SET actor_id=?,assignment_id=?,site_id=?,release_movement_id=?",
                    courier, assignment, site, movement);
        }
        sql.execute("ALTER TABLE orders.delivery_attempt ADD delivered_attested BOOLEAN DEFAULT TRUE");
        sql.execute("ALTER TABLE orders.delivery_attempt ADD created_at TIMESTAMP WITH TIME ZONE");
        sql.execute("ALTER TABLE orders.delivery_pod_evidence ADD created_at TIMESTAMP WITH TIME ZONE");
        sql.execute("ALTER TABLE orders.terminal_delivery_revision ADD created_at TIMESTAMP WITH TIME ZONE");
        sql.execute("UPDATE orders.delivery_attempt SET created_at=occurred_at");
        sql.execute("UPDATE orders.delivery_pod_evidence SET created_at=accepted_at");
        sql.execute("UPDATE orders.terminal_delivery_revision SET created_at=occurred_at");
        reader = new JdbcCodReconciliationDeliveryReads(fixture.ds, () -> true);
    }

    private Item parcel(int n) {
        var sample = fixture.sample(shipment, n, midnight.minusSeconds(3 - n));
        return new Item(sample.parcel(), sample.attempt(), sample.evidence());
    }

    private Collection collection(Item... items) {
        return new Collection(organization, shipment, obligation, receipt, group, courier,
                midnight.minusNanos(1000), List.of(items));
    }

    private final UUID quote = UUID.randomUUID(), operation = UUID.randomUUID();
    private JdbcPendingCodDeliveries pending() {
        // Separate H2 fixture state, before any physical delivery or receipt.
        for (String name : List.of("delivery_attempt","delivery_pod_evidence","delivery_pod_reservation",
                "cod_delivery_attempt","terminal_delivery_revision")) sql.execute("DELETE FROM orders." + name);
        sql.execute("ALTER TABLE orders.pilot_shipment ADD quote_id UUID");
        sql.update("UPDATE orders.pilot_shipment SET quote_id=?",quote);
        sql.execute("CREATE TABLE orders.organization_booking_receipt(target_id UUID,quote_id UUID,operation_key UUID)");
        sql.update("INSERT INTO orders.organization_booking_receipt VALUES(?,?,?)",shipment,quote,operation);
        for (var item : List.of(first,second))
            sql.update("""
                INSERT INTO orders.terminal_delivery_revision
                    (parcel_id,shipment_id,revision,source_reference,booking_operation_key,observation,created_at)
                VALUES (?,?,1,?,?,'NONE',?)
                """,item.parcel(),shipment,fixture.catalog,operation,Timestamp.from(midnight.minusSeconds(60)));
        return new JdbcPendingCodDeliveries(fixture.ds, () -> true);
    }

    private Pending due() { return new Pending(organization,shipment,obligation,quote,operation); }

    private MockEnvironment policy() {
        var env = new MockEnvironment()
                .withProperty("shipping.pilot.environment", "TEST")
                .withProperty("customer.rollout", "SANDBOX")
                .withProperty("shipping.pilot.delivery-completed-source-enabled", "true")
                .withProperty("shipping.pilot.courier-pod-evidence-policy-reference", "M4-COURIER-POD-LOCAL-20261206")
                .withProperty("shipping.pilot.courier-pod-evidence-policy-version", "1")
                .withProperty("identity.finance-charges.environment", "TEST")
                .withProperty("identity.finance-charges.enabled", "true")
                .withProperty("finance.reconciliation.preview.enabled", "true");
        env.setActiveProfiles("customer", "identity", "postgres");
        return env;
    }

    private void register(AnnotationConfigApplicationContext context, MockEnvironment env) {
        context.setEnvironment(env);
        context.registerBean(javax.sql.DataSource.class, () -> fixture.ds);
        context.register(ReconciliationPreviewTestHost.class);
    }

    @Test void explicitPreviewHostBindsOneBridgeToBothOrdersReadersAndRechecksReadiness() {
        var env = policy();
        try (var context = new AnnotationConfigApplicationContext()) {
            register(context, env);
            context.register(ReconciliationPreviewTestHost.class);
            context.refresh();
            assertEquals(1, context.getBeansOfType(CodReconciliationPreview.class).size());
            assertEquals(1, context.getBeansOfType(ReconciliationDeliveryEvidence.class).size());
            var bridge = context.getBean(ReconciliationDeliveryEvidence.class);
            var original = collection(first, second);
            var proof = new ReconciliationDeliveryEvidence.Receipt(organization, shipment, obligation, receipt,
                    group, courier, original.collectedAt(), original.items().stream()
                    .map(i -> new ReconciliationDeliveryEvidence.Item(i.parcel(), i.attempt(), i.pod())).toList());
            ReconciliationDeliveryEvidence.Access access = holder -> {
                assertSame(TransactionSynchronizationManager.getResource(fixture.ds), holder);
                return proof;
            };
            assertThrows(Unavailable.class, () -> bridge.verify(access));
            var rows = fixture.tx.execute(status -> bridge.verify(access));
            assertEquals(java.util.Set.of(first.parcel(), second.parcel()), rows.stream()
                    .map(ReconciliationDeliveryEvidence.Time::parcel).collect(java.util.stream.Collectors.toSet()));
            assertThrows(Unavailable.class, () -> fixture.tx.executeWithoutResult(status -> {
                assertEquals(2, bridge.verify(access).size());
                env.withProperty("shipping.pilot.delivery-completed-source-enabled", "false");
            }));
            env.withProperty("shipping.pilot.delivery-completed-source-enabled", "true");
            pending();
            var pendingReader = context.getBean(ReconciliationDeliveryEvidence.PendingReads.class);
            var ids = fixture.tx.execute(status -> pendingReader.requirePending(holder ->
                    new ReconciliationDeliveryEvidence.Pending(organization, shipment, obligation, quote, operation)));
            assertEquals(java.util.Set.of(first.parcel(), second.parcel()), java.util.Set.copyOf(ids));
        }
    }

    @Test void isolatedCompositionRejectsDuplicateProofAndDisabledOrForeignPolicy() {
        for (var env : List.of(policy().withProperty("shipping.pilot.environment", "LOCAL"),
                policy().withProperty("finance.reconciliation.preview.enabled", "false"),
                policy().withProperty("shipping.pilot.courier-pod-evidence-policy-version", "2"))) {
            try (var context = new AnnotationConfigApplicationContext()) {
                register(context, env);
                assertThrows(BeanCreationException.class, context::refresh);
            }
        }
        try (var context = new AnnotationConfigApplicationContext()) {
            register(context, policy());
            context.registerBean("extraProof", ReconciliationDeliveryEvidence.class,
                    () -> access -> { throw new AssertionError(); });
            var error = assertThrows(BeanCreationException.class, context::refresh);
            assertEquals("DELIVERY_EVIDENCE_AMBIGUOUS", error.getMostSpecificCause().getMessage());
        }
    }

    @Test void requiresExplicitNoneForEveryParcelOfTheOriginalBooking() {
        var source = pending();
        var rows = fixture.tx.execute(status -> source.requirePending(holder -> {
            assertSame(TransactionSynchronizationManager.getResource(fixture.ds),holder);
            return due();
        }));
        assertEquals(java.util.Set.of(first.parcel(),second.parcel()),java.util.Set.copyOf(rows));
        assertThrows(Unavailable.class, () -> fixture.tx.execute(status ->
                source.requirePending(holder -> new Pending(organization,shipment,obligation,quote,UUID.randomUUID()))));
        sql.update("DELETE FROM orders.terminal_delivery_revision WHERE parcel_id=?",second.parcel());
        assertThrows(Unavailable.class, () -> fixture.tx.execute(status -> source.requirePending(holder -> due())));
    }

    @Test void rejectsALaterDeliveryOrAConflictingGroupBeforeCommit() {
        var source = pending();
        assertThrows(Unavailable.class, () -> fixture.tx.executeWithoutResult(status -> {
            assertEquals(2,source.requirePending(holder -> due()).size());
            sql.update("INSERT INTO orders.terminal_delivery_revision(parcel_id,revision) VALUES (?,2)",first.parcel());
        }));
        sql.update("INSERT INTO orders.cod_delivery_attempt(shipment_id,obligation_id) VALUES (?,?)",shipment,obligation);
        assertThrows(Unavailable.class, () -> fixture.tx.execute(status -> source.requirePending(holder -> due())));
    }

    private void rejects(Collection binding) {
        assertThrows(Unavailable.class, () -> fixture.tx.execute(s -> reader.requireCollected(r -> binding)));
    }

    @Test void retainsSeparatePodAndTerminalRecordingTimesOnTheOriginalResource() {
        sql.update("UPDATE orders.terminal_delivery_revision SET created_at=? WHERE parcel_id=?",
                Timestamp.from(midnight), second.parcel());
        sql.update("UPDATE orders.delivery_pod_evidence SET created_at=? WHERE parcel_id=?",
                Timestamp.from(midnight.plusSeconds(1)), first.parcel());
        var calls = new AtomicInteger();
        var rows = fixture.tx.execute(status -> reader.requireCollected(holder -> {
            assertSame(TransactionSynchronizationManager.getResource(fixture.ds), holder);
            assertTrue(calls.incrementAndGet() <= 2);
            return collection(second, first);
        }));
        assertEquals(2, calls.get());
        assertEquals(2, rows.size());
        var a = rows.stream().filter(r -> r.parcel().equals(first.parcel())).findFirst().orElseThrow();
        var b = rows.stream().filter(r -> r.parcel().equals(second.parcel())).findFirst().orElseThrow();
        assertEquals(midnight.minusSeconds(3), a.podAcceptedAt());
        assertEquals(midnight.plusSeconds(1), a.podRecordedAt());
        assertEquals(midnight.minusSeconds(1), b.deliveredAt());
        assertEquals(midnight.minusSeconds(1), b.deliveryRecordedAt());
        assertEquals(midnight, b.terminalRecordedAt());
        assertFalse(rows.toString().contains(first.parcel().toString()));
    }

    @Test void rejectsIncompleteDuplicateSwappedAndForeignReceiptMembers() {
        rejects(collection(first));
        assertThrows(Unavailable.class, () -> collection(first, first));
        rejects(collection(new Item(first.parcel(), first.attempt(), second.pod()),
                new Item(second.parcel(), second.attempt(), first.pod())));
        rejects(collection(first, new Item(UUID.randomUUID(), second.attempt(), second.pod())));
        sql.update("INSERT INTO orders.pilot_parcel VALUES (?,?)", UUID.randomUUID(), shipment);
        rejects(collection(first, second));
    }

    @Test void refusesWrongScopeStaleAssignmentOrMissingProof() {
        var input = collection(first, second);
        rejects(new Collection(UUID.randomUUID(), shipment, obligation, receipt, group, courier,
                input.collectedAt(), input.items()));
        rejects(new Collection(organization, shipment, obligation, receipt, group, UUID.randomUUID(),
                input.collectedAt(), input.items()));
        sql.update("UPDATE orders.cod_delivery_attempt SET assignment_version=2");
        rejects(input);
        sql.update("UPDATE orders.cod_delivery_attempt SET assignment_version=1");
        sql.update("UPDATE orders.delivery_pod_evidence SET created_at=NULL WHERE parcel_id=?", first.parcel());
        rejects(input);
        sql.execute("UPDATE orders.delivery_pod_evidence SET created_at=accepted_at");
        sql.update("DELETE FROM orders.terminal_delivery_revision WHERE parcel_id=?", second.parcel());
        rejects(input);
    }

    @Test void refusesEscapedAccessAndRechecksThePrivateSourceAtCommit() {
        var input = collection(first, second);
        assertThrows(Unavailable.class, () -> reader.requireCollected(holder -> input));
        var calls = new AtomicInteger();
        assertThrows(SecurityException.class, () -> fixture.tx.execute(status -> reader.requireCollected(holder -> {
            if (calls.incrementAndGet() > 1) throw new SecurityException();
            return input;
        })));
        assertThrows(Unavailable.class, () -> fixture.tx.executeWithoutResult(status -> {
            assertEquals(2, reader.requireCollected(holder -> input).size());
            sql.update("UPDATE orders.terminal_delivery_revision SET created_at=?", Timestamp.from(midnight));
        }));
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM orders.terminal_delivery_revision WHERE created_at=?",
                Integer.class, Timestamp.from(midnight)));
    }
}

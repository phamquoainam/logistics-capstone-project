package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.finance.internal.domain.CodCollectionCheck;
import com.elogistic.backend.finance.api.RemittanceDeliveryEvidence;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Finance JDBC fixtures only. No live Assignment, POD, payment or disclosure is implied. */
class JdbcOriginalCodReceiptsTests {
    private final JdbcDataSource source = new JdbcDataSource();
    private final JdbcTemplate jdbc = new JdbcTemplate(source);
    private final TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
    private final OriginalReceipts reads = new JdbcOriginalCodReceipts(source, "TEST");
    private final UUID key = randomUUID(), collection = randomUUID(), obligation = randomUUID();
    private final UUID courier = randomUUID(), station = randomUUID(), movement = randomUUID();
    private final UUID a = new UUID(-1, 1), b = new UUID(1, 1);
    private final Reference assignment = new Reference(randomUUID(), 3), group = new Reference(randomUUID(), 1);
    private final Delivery delivery = new Delivery(randomUUID(), assignment, station, courier,
            List.of(new ReleasedParcel(b, movement, 7), new ReleasedParcel(a, movement, 4)));
    private final Evidence evidence = new Evidence(group, List.of(
            new ParcelPod(b, randomUUID(), group, assignment, courier),
            new ParcelPod(a, randomUUID(), group, assignment, courier)));
    private final Map<UUID, UUID> attempts = Map.of(a, randomUUID(), b, randomUUID());
    private final CompletedLoad load = new CompletedLoad(delivery, evidence, attempts);
    private final Instant at = Instant.parse("2026-12-16T12:42:00Z");
    private UUID currentActor = courier, currentSite = station;
    private SitePermission denied;
    private Runnable duringRead = () -> {};
    private int authorized;
    private final OriginalAccess access = new OriginalAccess() {
        public UUID courierId() { return currentActor; }
        public UUID siteId() { return currentSite; }
        public void requireCurrent(Object resource) {
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
        }
        public void requireSitePermission(Object r, UUID actor, UUID site, SitePermission permission) {
            requireCurrent(r);
            if (permission == denied || !actor.equals(currentActor) || !site.equals(currentSite))
                throw new SecurityException();
        }
        public CompletedLoad requireOriginalAttempt(Object resource, UUID attempt, UUID requested) {
            requireCurrent(resource);
            if (!group.id().equals(attempt) || !obligation.equals(requested)) throw new SecurityException();
            return load;
        }
        public void requireDelivery(Delivery d) { fail("Cannot re-open custody"); }
        public void requireEvidence(Confirmation command) { fail("Cannot initiate a new collection"); }
        public void requireReceipt(Recorded receipt) {
            assertEquals(collection, receipt.collectionId());
            authorized++;
            duringRead.run();
        }
    };

    @BeforeEach void setup() {
        source.setURL("jdbc:h2:mem:" + randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        jdbc.execute("CREATE SCHEMA finance");
        jdbc.execute("""
            CREATE TABLE finance.cod_obligation(id UUID, revision BIGINT, shipment_id UUID,
                policy_version VARCHAR, amount_vnd BIGINT, currency VARCHAR, environment VARCHAR)
            """);
        jdbc.execute("""
            CREATE TABLE finance.cod_collection(id UUID, attempt_id UUID, obligation_id UUID, courier_id UUID,
                original_key UUID, method VARCHAR, cash_confirmed BOOLEAN, received_vnd BIGINT,
                collected_at TIMESTAMP WITH TIME ZONE, environment VARCHAR)
            """);
        jdbc.execute("""
            CREATE TABLE finance.cod_collection_item(collection_id UUID, parcel_id UUID,
                delivery_attempt_id UUID, pod_id UUID)
            """);
        jdbc.update("INSERT INTO finance.cod_obligation VALUES (?,1,?,'BUSINESS_COD_CASH_V1',125000,'VND','TEST')",
                obligation, delivery.shipmentId());
        jdbc.update("INSERT INTO finance.cod_collection VALUES (?,?,?,?,?,'SIMULATED_CASH',true,125000,?,'TEST')",
                collection, group.id(), obligation, courier, key, java.sql.Timestamp.from(at));
        for (var pod : evidence.pods())
            jdbc.update("INSERT INTO finance.cod_collection_item VALUES (?,?,?,?)",
                    collection, pod.parcelId(), attempts.get(pod.parcelId()), pod.podId());
    }

    private Recorded verifyRemittance(Runnable authority, RemittanceDeliveryEvidence sourceProof) {
        return ((JdbcOriginalCodReceipts) reads).remittance(TransactionSynchronizationManager.getResource(source),
                courier, collection, authority, sourceProof);
    }

    @Test void remittanceBindsOriginalCollectionWithoutBorrowingCourierConfirm() {
        var retained = new java.util.concurrent.atomic.AtomicReference<RemittanceDeliveryEvidence.Access>();
        RemittanceDeliveryEvidence history = (scope, c, shipment, attempt, debt) -> {
            assertEquals(courier, c);
            assertEquals(delivery.shipmentId(), shipment);
            assertEquals(group.id(), attempt);
            assertEquals(obligation, debt);
            var resource = TransactionSynchronizationManager.getResource(source);
            scope.requireCurrent(resource, "TEST", c, shipment, attempt, debt);
            retained.set(scope);
            return load;
        };
        var expected = assertInstanceOf(Recorded.class, recover());
        denied = SitePermission.COD_COLLECTION_CONFIRM;
        assertThrows(SecurityException.class, this::recover);
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var saved = transaction.execute(tx -> {
            var result = verifyRemittance(checks::incrementAndGet, history);
            assertThrows(IllegalStateException.class, () -> retained.get().requireCurrent(
                    TransactionSynchronizationManager.getResource(source), "TEST", courier, delivery.shipmentId(),
                    group.id(), obligation));
            return result;
        });
        assertEquals(3, checks.get());
        assertEquals(expected, saved);
        var read = new org.springframework.transaction.support.TransactionTemplate(transaction.getTransactionManager());
        read.setReadOnly(true);
        assertEquals(expected, read.execute(tx -> verifyRemittance(() -> {}, history)));
        assertThrows(SecurityException.class, () -> transaction.execute(tx -> verifyRemittance(() -> {
            if (checks.incrementAndGet() == 6) throw new SecurityException();
        }, history)));
        assertThrows(IllegalStateException.class, () -> transaction.execute(tx -> verifyRemittance(() -> {},
                (scope, c, shipment, attempt, debt) -> load)));
        assertThrows(IllegalStateException.class, () -> transaction.execute(tx -> verifyRemittance(() -> {},
                (scope, c, shipment, attempt, debt) -> {
                    scope.requireCurrent(TransactionSynchronizationManager.getResource(source),
                            "TEST", c, shipment, attempt, randomUUID());
                    return load;
                })));
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(tx -> {
            verifyRemittance(() -> {}, history);
            jdbc.update("UPDATE finance.cod_collection_item SET pod_id=? WHERE parcel_id=?", randomUUID(), a);
        }));
        assertEquals(expected, transaction.execute(tx -> verifyRemittance(() -> {}, history)));
        jdbc.update("DELETE FROM finance.cod_collection_item WHERE parcel_id=?", b);
        assertThrows(IllegalStateException.class, () -> transaction.execute(tx -> verifyRemittance(() -> {}, history)));
    }

    private Result recover() { return transaction.execute(tx -> reads.recover(access, key)); }

    @Test void recoversOneImmutableOriginalReceiptWithPerParcelEvidence() {
        var saved = assertInstanceOf(Recorded.class, recover());
        assertEquals(saved, recover());
        assertEquals(2, authorized);
        assertEquals(at, saved.collectedAt());
        assertEquals(key, saved.original().key());
        assertEquals(125000, saved.original().cash().received().minorUnits());
        assertEquals(evidence, saved.original().evidence());
        assertEquals(CodCollectionCheck.ResultCode.REPLAY, CodCollectionCheck.compare(saved, saved.original()));
        var changed = new Confirmation(key, saved.original().terms(), delivery,
                new CashAcknowledgement(new Money(125001, "VND"), true), evidence);
        assertEquals(CodCollectionCheck.ResultCode.KEY_CONFLICT, CodCollectionCheck.compare(saved, changed));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM finance.cod_collection", Integer.class));
    }

    @Test void foreignActorOriginalKeyOrEnvironmentNeverReturnsPendingOrSuccess() {
        currentActor = randomUUID();
        assertSame(Unavailable.SOURCE_UNAVAILABLE, recover());
        currentActor = courier;
        assertSame(Unavailable.SOURCE_UNAVAILABLE, transaction.execute(tx -> reads.recover(access, randomUUID())));
        var local = new JdbcOriginalCodReceipts(source, "LOCAL");
        assertSame(Unavailable.SOURCE_UNAVAILABLE, transaction.execute(tx -> local.recover(access, key)));
        assertEquals(0, authorized);
    }

    @Test void lostPermissionOrWrongSiteBlocksOriginalRecovery() {
        for (var permission : SitePermission.values()) {
            denied = permission;
            assertThrows(SecurityException.class, this::recover);
        }
        denied = null;
        currentSite = randomUUID();
        assertThrows(IllegalStateException.class, this::recover);
        assertEquals(0, authorized);
        currentSite = station;
        duringRead = () -> denied = SitePermission.COD_COLLECTION_CONFIRM;
        assertThrows(SecurityException.class, this::recover);
    }

    @Test void unconfirmedCashOrMismatchedAmountNeverProvesPayment() {
        jdbc.update("UPDATE finance.cod_collection SET cash_confirmed=false");
        assertSame(Unavailable.SOURCE_UNAVAILABLE, recover());
        jdbc.update("UPDATE finance.cod_collection SET cash_confirmed=true,received_vnd=1");
        assertSame(Unavailable.SOURCE_UNAVAILABLE, recover());
        assertEquals(0, authorized);
    }

    @Test void rejectsMissingSwappedOrDuplicatedDeliveryAttemptProof() {
        assertThrows(IllegalArgumentException.class, () -> new CompletedLoad(delivery, evidence, Map.of(a, randomUUID())));
        assertThrows(IllegalArgumentException.class, () ->
                new CompletedLoad(delivery, evidence, Map.of(a, attempts.get(a), b, attempts.get(a))));
        for (var foreign : List.of(new ParcelPod(a, randomUUID(), group, assignment, randomUUID()),
                new ParcelPod(a, randomUUID(), group, new Reference(assignment.id(), 4), courier))) {
            var mixed = new Evidence(group, List.of(foreign, new ParcelPod(b, randomUUID(), group, assignment, courier)));
            assertThrows(IllegalArgumentException.class, () -> new CompletedLoad(delivery, mixed, attempts));
        }
        jdbc.update("UPDATE finance.cod_collection_item SET delivery_attempt_id=? WHERE parcel_id=?", attempts.get(a), b);
        assertThrows(IllegalStateException.class, this::recover);
        jdbc.update("DELETE FROM finance.cod_collection_item WHERE parcel_id=?", b);
        assertThrows(IllegalStateException.class, this::recover);
        assertEquals(0, authorized);
    }

    @Test void rejectsForeignPodAndReceiptChangedBeforeCommit() {
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(tx -> {
            assertInstanceOf(Recorded.class, reads.recover(access, key));
            jdbc.update("UPDATE finance.cod_collection_item SET pod_id=? WHERE parcel_id=?", randomUUID(), a);
        }));
        assertInstanceOf(Recorded.class, recover());
        jdbc.update("UPDATE finance.cod_collection_item SET pod_id=? WHERE parcel_id=?", randomUUID(), b);
        assertThrows(IllegalStateException.class, this::recover);
    }

    @Test void refusesUnboundOrDisabledReceiptRecovery() {
        assertThrows(IllegalStateException.class, () -> reads.recover(access, key));
        var disabled = new JdbcOriginalCodReceipts(source, "DISABLED");
        assertThrows(IllegalStateException.class, () -> transaction.execute(tx -> disabled.recover(access, key)));
        assertThrows(IllegalStateException.class, () -> transaction.execute(tx -> reads.recover(access, new UUID(0, 0))));
        assertEquals(0, authorized);
    }
}

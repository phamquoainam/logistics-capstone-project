package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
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

/** H2 Finance boundary fixtures. Alias functions only exercise SQL syntax, not PG locking. */
public class JdbcCourierCodCollectionsTests {
    public static long fixtureHash(String value, long seed) { return seed + value.hashCode(); }
    public static int fixtureLock(long key) { return 0; }

    private final JdbcDataSource source = new JdbcDataSource();
    private final JdbcTemplate sql = new JdbcTemplate(source);
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    private final JdbcCourierCodCollections writer = new JdbcCourierCodCollections(source, "TEST");
    private final UUID first = randomUUID(), second = randomUUID(), movement = randomUUID();
    private final BookedLoad booking = new BookedLoad(randomUUID(), randomUUID(), randomUUID(), randomUUID(),
            "TEST", "BUSINESS_COD_CASH_V1", new Money(650000, "VND"), List.of(first, second));
    private final Terms terms = new Terms(new Reference(randomUUID(), 1), booking.shipmentId(), booking.quoted(),
            booking.policyVersion(), booking.parcelIds());
    private final Delivery delivery = new Delivery(booking.shipmentId(), new Reference(randomUUID(), 2),
            randomUUID(), randomUUID(), List.of(new ReleasedParcel(first, movement, 6),
            new ReleasedParcel(second, movement, 4)));
    private final Reference group = new Reference(randomUUID(), 1);
    private final Evidence evidence = new Evidence(group, List.of(
            new ParcelPod(first, randomUUID(), group, delivery.assignment(), delivery.courierId()),
            new ParcelPod(second, randomUUID(), group, delivery.assignment(), delivery.courierId())));
    private final Confirmation command = new Confirmation(randomUUID(), terms, delivery,
            new CashAcknowledgement(booking.quoted(), true), evidence);
    private final CompletedLoad load = new CompletedLoad(delivery, evidence,
            Map.of(first, randomUUID(), second, randomUUID()));
    private SitePermission missing;
    private boolean released = true;
    private Runnable afterDelivery = () -> {};
    private Runnable afterReceipt = () -> {};
    private int invoked;

    private final CollectionAccess access = new CollectionAccess() {
        public void requireCurrent(Object resource) {
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
        }
        public UUID courierId() { return delivery.courierId(); }
        public UUID siteId() { return delivery.siteId(); }
        public void requireSitePermission(Object r, UUID actor, UUID site, SitePermission permission) {
            requireCurrent(r);
            if (permission == missing || !actor.equals(courierId()) || !site.equals(siteId()))
                throw new SecurityException();
        }
        public void requireDelivery(Delivery d) {
            if (!released || !delivery.equals(d)) throw new SecurityException();
        }
        public BookedLoad requireBooking(Object r, Delivery d) {
            requireCurrent(r);
            requireDelivery(d);
            return booking;
        }
        public void requireEvidence(Confirmation c) {
            if (!command.evidence().equals(c.evidence())) throw new SecurityException();
        }
        public void completeDelivery(Object r, Confirmation c) {
            requireCurrent(r);
            assertEquals(command, c);
            invoked++;
            sql.update("INSERT INTO fixture_group VALUES (?)", group.id());
            afterDelivery.run();
        }
        public CompletedLoad requireOriginalAttempt(Object r, UUID attempt, UUID obligation) {
            requireCurrent(r);
            assertEquals(terms.obligation().id(), obligation);
            assertEquals(group.id(), sql.queryForObject("SELECT id FROM fixture_group WHERE id=?", UUID.class, attempt));
            return load;
        }
        public void requireReceipt(Recorded receipt) { afterReceipt.run(); }
    };

    @BeforeEach void setup() {
        source.setURL("jdbc:h2:mem:" + randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        String type = getClass().getName();
        sql.execute("CREATE ALIAS pg_catalog.hashtextextended FOR \"" + type + ".fixtureHash\"");
        sql.execute("CREATE ALIAS pg_catalog.pg_advisory_xact_lock FOR \"" + type + ".fixtureLock\"");
        sql.execute("CREATE SCHEMA finance");
        sql.execute("CREATE TABLE fixture_group(id UUID PRIMARY KEY)");
        sql.execute("""
            CREATE TABLE finance.cod_obligation(id UUID PRIMARY KEY, revision BIGINT, shipment_id UUID UNIQUE,
                organization_id UUID, quote_id UUID, booking_operation_key UUID, environment VARCHAR,
                policy_version VARCHAR, amount_vnd BIGINT, currency VARCHAR)
            """);
        sql.execute("""
            CREATE TABLE finance.cod_collection(id UUID PRIMARY KEY, obligation_id UUID UNIQUE, attempt_id UUID UNIQUE,
                environment VARCHAR, courier_id UUID, original_key UUID, received_vnd BIGINT, cash_confirmed BOOLEAN,
                method VARCHAR, collected_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                UNIQUE(courier_id, environment, original_key))
            """);
        sql.execute("""
            CREATE TABLE finance.cod_collection_item(collection_id UUID, parcel_id UUID UNIQUE,
                delivery_attempt_id UUID UNIQUE, pod_id UUID UNIQUE)
            """);
        sql.update("INSERT INTO finance.cod_obligation VALUES (?,?,?,?,?,?,?,?,?,?)",
                terms.obligation().id(), 1, booking.shipmentId(), booking.organizationId(), booking.quoteId(),
                booking.operationKey(), booking.environment(), booking.policyVersion(), booking.quoted().minorUnits(), "VND");
    }

    private Recorded confirm(Confirmation c) { return tx.execute(status -> writer.confirm(access, c)); }
    private void counts(int expected) {
        assertEquals(expected, sql.queryForObject("SELECT count(*) FROM fixture_group", Integer.class));
        assertEquals(expected, sql.queryForObject("SELECT count(*) FROM finance.cod_collection", Integer.class));
        assertEquals(2 * expected, sql.queryForObject("SELECT count(*) FROM finance.cod_collection_item", Integer.class));
    }

    @Test void recoveryCannotDiscloseProvisionalCashEvenThroughAnotherReader() {
        var reader = new JdbcOriginalCodReceipts(source, "TEST");
        tx.executeWithoutResult(status -> {
            writer.confirm(access, command);
            afterReceipt = () -> fail("provisional receipt escaped to the Courier");
            assertThrows(IllegalStateException.class, () -> reader.recover(access, command.key()));
            status.setRollbackOnly();
        });
        counts(0);
        afterReceipt = () -> {};
        var receipt = confirm(command);
        assertEquals(receipt, tx.execute(status -> reader.recover(access, command.key())));
        counts(1);
    }

    @Test void readbackDuringWriterCallbackDoesNotAuthorizeNestedRecovery() {
        var reader = new JdbcOriginalCodReceipts(source, "TEST");
        var callbacks = new java.util.concurrent.atomic.AtomicInteger();
        afterReceipt = () -> {
            assertEquals(1, callbacks.incrementAndGet(), "reader entered the writer callback");
            assertThrows(IllegalStateException.class, () -> reader.recover(access, command.key()));
        };
        var receipt = confirm(command);
        assertEquals(1, callbacks.get());
        afterReceipt = callbacks::incrementAndGet;
        assertEquals(receipt, tx.execute(status -> reader.recover(access, command.key())));
        assertEquals(2, callbacks.get());
        counts(1);
    }

    @Test void remittanceRequiresCommittedCollectionBeforeCallingDeliveryEvidence() {
        var reader = new JdbcOriginalCodReceipts(source, "TEST");
        tx.executeWithoutResult(status -> {
            var receipt = writer.confirm(access, command);
            var holder = TransactionSynchronizationManager.getResource(source);
            assertThrows(IllegalStateException.class, () -> reader.remittance(holder, delivery.courierId(),
                    receipt.collectionId(), () -> access.requireCurrent(holder),
                    (scope, owner, shipment, attempt, obligation) -> fail("provisional collection reached Orders")));
            status.setRollbackOnly();
        });
        counts(0);
        var receipt = confirm(command);
        var read = tx.execute(status -> {
            var holder = TransactionSynchronizationManager.getResource(source);
            return reader.remittance(holder, delivery.courierId(), receipt.collectionId(),
                    () -> access.requireCurrent(holder), (scope, owner, shipment, attempt, obligation) -> {
                        scope.requireCurrent(holder, "TEST", owner, shipment, attempt, obligation);
                        return load;
                    });
        });
        assertEquals(receipt, read);
        counts(1);
    }

    @Test void recordsServerAmountAndTwoItemsOnceAcrossLostResponse() {
        var receipt = confirm(command);
        assertEquals(command, receipt.original());
        assertEquals(650000L, sql.queryForObject("SELECT received_vnd FROM finance.cod_collection", Long.class));
        released = false;
        assertEquals(receipt, confirm(command));
        for (var permission : SitePermission.values()) {
            missing = permission;
            assertThrows(SecurityException.class, () -> confirm(command));
        }
        counts(1);
        assertEquals(1, invoked);
    }

    @Test void sameKeyDifferentPayloadAndSecondKeyCannotCollectAgain() {
        confirm(command);
        var other = new CashAcknowledgement(new Money(650001, "VND"), true);
        assertEquals("COD_KEY_CONFLICT", assertThrows(IllegalStateException.class, () -> confirm(
                new Confirmation(command.key(), terms, delivery, other, evidence))).getMessage());
        assertThrows(IllegalStateException.class, () -> confirm(
                new Confirmation(randomUUID(), terms, delivery, command.cash(), evidence)));
        counts(1);
        assertEquals(1, invoked);
    }

    @Test void existingBrokenReceiptCannotAuthorizeNewDelivery() {
        confirm(command);
        sql.update("DELETE FROM finance.cod_collection_item WHERE parcel_id=?", first);
        assertThrows(IllegalStateException.class, () -> confirm(command));
        assertEquals(1, invoked);
    }

    @Test void staleObligationIncorrectCashOrForeignPodPreventsCompletion() {
        var stale = new Terms(new Reference(terms.obligation().id(), 2), terms.shipmentId(),
                booking.quoted(), terms.policyVersion(), terms.bookedParcelIds());
        assertThrows(IllegalStateException.class, () -> confirm(
                new Confirmation(command.key(), stale, delivery, command.cash(), evidence)));
        var shortCash = new CashAcknowledgement(new Money(649999, "VND"), true);
        assertThrows(IllegalStateException.class, () -> confirm(
                new Confirmation(command.key(), terms, delivery, shortCash, evidence)));
        var pods = evidence.pods();
        var wrong = new Evidence(group, List.of(pods.getFirst(), new ParcelPod(pods.getLast().parcelId(),
                randomUUID(), group, delivery.assignment(), delivery.courierId())));
        assertThrows(SecurityException.class, () -> confirm(
                new Confirmation(command.key(), terms, delivery, command.cash(), wrong)));
        counts(0);
        assertEquals(0, invoked);
    }

    @Test void refusesDisabledReadOnlyAndMissingAuthority() {
        assertThrows(IllegalStateException.class, () -> writer.confirm(access, command));
        var off = new JdbcCourierCodCollections(source, "DISABLED");
        assertThrows(SecurityException.class, () -> tx.execute(s -> off.confirm(access, command)));
        tx.setReadOnly(true);
        assertThrows(IllegalStateException.class, () -> confirm(command));
        tx.setReadOnly(false);
        for (var permission : SitePermission.values()) {
            missing = permission;
            assertThrows(SecurityException.class, () -> confirm(command));
        }
        counts(0);
        assertEquals(0, invoked);
    }

    @Test void revocationAfterDeliveryOrReceiptInvalidatesEntireTransaction() {
        afterDelivery = () -> missing = SitePermission.COD_COLLECTION_CONFIRM;
        assertThrows(SecurityException.class, () -> confirm(command));
        counts(0);
        missing = null;
        afterDelivery = () -> {};
        afterReceipt = () -> missing = SitePermission.DELIVERY_CONFIRM;
        assertThrows(SecurityException.class, () -> confirm(command));
        counts(0);
    }

    @Test void caughtFailureAfterFirstItemStillMarksOuterTransactionRollbackOnly() {
        sql.execute("ALTER TABLE finance.cod_collection_item ADD CONSTRAINT fail_second CHECK (parcel_id <> '"
                + delivery.parcels().getLast().parcelId() + "')");
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class, () ->
            tx.executeWithoutResult(status -> {
                assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                        () -> writer.confirm(access, command));
                assertTrue(status.isRollbackOnly());
            }));
        counts(0);
        assertEquals(1, invoked);
    }

    @Test void mutationAfterReceiptReadFailsBeforeCommit() {
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            writer.confirm(access, command);
            sql.update("UPDATE finance.cod_collection SET cash_confirmed=false");
        }));
        counts(0);
    }
}

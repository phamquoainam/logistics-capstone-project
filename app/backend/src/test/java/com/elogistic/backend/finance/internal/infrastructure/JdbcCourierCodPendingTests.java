package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import java.util.List;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class JdbcCourierCodPendingTests {
    private final UUID shipment = randomUUID(), movement = randomUUID(), obligation = randomUUID();
    private final ReleasedParcel first = new ReleasedParcel(randomUUID(), movement, 2);
    private final ReleasedParcel second = new ReleasedParcel(randomUUID(), movement, 3);
    private final Delivery delivery = new Delivery(shipment, new Reference(randomUUID(), 2),
            randomUUID(), randomUUID(), List.of(second, first));
    private final BookedLoad booked = new BookedLoad(shipment, randomUUID(), randomUUID(), randomUUID(),
            "TEST", "BUSINESS_COD_CASH_V1", new Money(300000, "VND"), List.of(first.parcelId(), second.parcelId()));
    private final JdbcDataSource source = new JdbcDataSource();
    private final JdbcTemplate jdbc = new JdbcTemplate(source);
    private final PendingReads reader = new JdbcCourierCodPending(source, "TEST");
    private final TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
    private boolean active = true;
    private BookedLoad current = booked;
    private SitePermission missing;

    private final PendingAccess access = new PendingAccess() {
        public void requireCurrent(Object resource) {
            if (!active) throw new SecurityException();
        }
        public void requireSitePermission(Object resource, UUID actor, UUID site, SitePermission permission) {
            if (missing == permission || !actor.equals(delivery.courierId()) || !site.equals(delivery.siteId()))
                throw new SecurityException();
        }
        public void requireDelivery(Delivery requested) {
            if (!delivery.assignment().equals(requested.assignment())) throw new SecurityException();
        }
        public BookedLoad requireBooking(Object resource, Delivery requested) { return current; }
        public void requireEvidence(Confirmation command) { fail("No writes"); }
        public void requireReceipt(Recorded receipt) { fail("No receipt disclosure"); }
    };

    @BeforeEach void setup() {
        source.setURL("jdbc:h2:mem:" + randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        jdbc.execute("CREATE SCHEMA finance");
        jdbc.execute("""
            CREATE TABLE finance.cod_obligation(id UUID, revision BIGINT, shipment_id UUID UNIQUE, organization_id UUID,
            quote_id UUID, booking_operation_key UUID, environment VARCHAR, policy_version VARCHAR,
            amount_vnd BIGINT, currency VARCHAR)
            """);
        jdbc.execute("CREATE TABLE finance.cod_collection(obligation_id UUID)");
        jdbc.update("INSERT INTO finance.cod_obligation VALUES (?,?,?,?,?,?,?,?,?,?)", obligation, 1, shipment,
                booked.organizationId(), booked.quoteId(), booked.operationKey(), booked.environment(),
                booked.policyVersion(), booked.quoted().minorUnits(), "VND");
    }

    private Result read(Delivery load) {
        return transaction.execute(tx -> reader.readPending(access, load, View::result));
    }

    private final JdbcBusinessCodBookings writer = new JdbcBusinessCodBookings(source, "TEST");

    @Test void dispatchRequiresAnUncollectedObligationThroughCommitWithoutEscapingTheProof() {
        String type = JdbcCourierCodCollectionsTests.class.getName();
        jdbc.execute("CREATE ALIAS pg_catalog.hashtextextended FOR \"" + type + ".fixtureHash\"");
        jdbc.execute("CREATE ALIAS pg_catalog.pg_advisory_xact_lock_shared FOR \"" + type + ".fixtureLock\"");
        var predicate = new JdbcCourierCodPending(source, "TEST");
        transaction.executeWithoutResult(s -> {
            predicate.requireUncollected(resource -> {
                assertTrue(active);
                assertSame(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source), resource);
                return booked;
            });
            active = false;
        });
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(s -> {
            predicate.requireUncollected(resource -> booked);
            jdbc.update("INSERT INTO finance.cod_collection VALUES (?)", obligation);
        }));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_collection", Integer.class));
        jdbc.update("INSERT INTO finance.cod_collection VALUES (?)", obligation);
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(s ->
                predicate.requireUncollected(resource -> booked)));
        assertThrows(IllegalStateException.class, () -> predicate.requireUncollected(resource -> booked));
    }

    @Test void personalTermsBindOneScopeForAllParcels() {
        var account = randomUUID();
        var scope = randomUUID();
        jdbc.execute("CREATE TABLE finance.cod_beneficiary(id UUID, kind VARCHAR, account_id UUID UNIQUE)");
        jdbc.update("INSERT INTO finance.cod_beneficiary VALUES (?, 'PERSONAL', ?)", scope, account);
        jdbc.update("UPDATE finance.cod_obligation SET policy_version='PERSONAL_COD_CASH_V1', organization_id=?", scope);
        current = personal(account, booked.quoted().minorUnits());
        assertEquals(booked.quoted(), assertInstanceOf(Pending.class, read(delivery)).terms().expected());
        jdbc.update("UPDATE finance.cod_obligation SET organization_id=?", account);
        assertEquals(Unavailable.SOURCE_UNAVAILABLE, read(delivery));
        current = personal(randomUUID(), 300_000);
        assertThrows(org.springframework.dao.EmptyResultDataAccessException.class, () -> read(delivery));
        assertThrows(IllegalStateException.class, () -> transaction.execute(s ->
                writer.recordFresh((resource, ref) -> current)));
    }

    @Test void rejectMixedOwnerScopeOrWrongCashPolicyAndEnforceBothCeilings() {
        assertEquals(5_000_000, personal(randomUUID(), 5_000_000).quoted().minorUnits());
        assertThrows(IllegalArgumentException.class, () -> personal(randomUUID(), 5_000_001));
        assertThrows(IllegalArgumentException.class, () -> personal(null, 1));
        assertThrows(IllegalArgumentException.class, () -> new BookedLoad(shipment, booked.organizationId(),
                randomUUID(), booked.quoteId(), booked.operationKey(), "TEST", "PERSONAL_COD_CASH_V1",
                booked.quoted(), booked.parcelIds()));
        assertThrows(IllegalArgumentException.class, () -> new BookedLoad(shipment, booked.organizationId(),
                booked.quoteId(), booked.operationKey(), "TEST", "PERSONAL_COD_CASH_V1",
                booked.quoted(), booked.parcelIds()));
        assertThrows(IllegalArgumentException.class, () -> new BookedLoad(shipment, booked.organizationId(),
                booked.quoteId(), booked.operationKey(), "TEST", booked.policyVersion(),
                new Money(10_000_001, "VND"), booked.parcelIds()));
    }

    private BookedLoad personal(UUID account, long amount) {
        return new BookedLoad(shipment, null, account, booked.quoteId(), booked.operationKey(),
                "TEST", "PERSONAL_COD_CASH_V1", new Money(amount, "VND"), booked.parcelIds());
    }

    @Test void freshObligationRoundTripsTheOriginalQuoteAndExactLoad() {
        jdbc.update("DELETE FROM finance.cod_obligation");
        var terms = transaction.execute(tx -> writer.recordFresh((resource, ref) -> {
            assertSame(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source), resource);
            return booked;
        }));
        assertEquals(1, terms.obligation().version());
        assertEquals(booked.quoted(), terms.expected());
        assertEquals(terms, assertInstanceOf(Pending.class, read(delivery)).terms());
        assertThrows(org.springframework.dao.DuplicateKeyException.class, () ->
                transaction.execute(tx -> writer.recordFresh((resource, ref) -> booked)));
        assertEquals(terms, assertInstanceOf(Pending.class, read(delivery)).terms());
    }

    @Test void revocationAfterInsertRollsBackBothObligationAndCallingTransaction() {
        jdbc.update("DELETE FROM finance.cod_obligation");
        jdbc.execute("CREATE TABLE caller_marker(id UUID)");
        JdbcBusinessCodBookings.FreshCoverage denied=(resource,organization,order,ref)->{
            assertSame(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(booked.organizationId(),organization);
            assertEquals(shipment,order);
            assertEquals(ref,jdbc.queryForObject("SELECT id FROM finance.cod_obligation WHERE shipment_id=?",UUID.class,order));
            throw new SecurityException();
        };
        assertThrows(IllegalStateException.class,()->new JdbcBusinessCodBookings(source,"LOCAL",java.util.Optional.of(denied)));
        var isolated=new JdbcBusinessCodBookings(source,"TEST",java.util.Optional.of(denied));
        assertThrows(SecurityException.class,()->transaction.executeWithoutResult(tx->{
            jdbc.update("INSERT INTO caller_marker VALUES (?)",shipment);
            isolated.recordFresh((resource,ref)->booked);
        }));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_obligation",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM caller_marker",Integer.class));
        assertThrows(SecurityException.class, () -> transaction.execute(tx -> {
            jdbc.update("INSERT INTO caller_marker VALUES (?)", shipment);
            return writer.recordFresh((resource, ref) -> {
                if (jdbc.queryForObject("SELECT count(*) FROM finance.cod_obligation", Integer.class) > 0)
                    throw new SecurityException();
                return booked;
            });
        }));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_obligation", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM caller_marker", Integer.class));
    }

    @Test void deniesUnjoinedReadOnlyWrongIsolationAndEnvironmentWrites() {
        assertThrows(IllegalStateException.class, () -> writer.recordFresh((resource, ref) -> booked));
        var readonly = new TransactionTemplate(transaction.getTransactionManager());
        readonly.setReadOnly(true);
        assertThrows(IllegalStateException.class, () ->
                readonly.execute(tx -> writer.recordFresh((resource, ref) -> fail("Read-only"))));
        var stale = new TransactionTemplate(transaction.getTransactionManager());
        stale.setIsolationLevel(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class, () ->
                stale.execute(tx -> writer.recordFresh((resource, ref) -> fail("Wrong isolation"))));
        for (String environment : List.of("LOCAL", "DISABLED")) {
            var wrong = new JdbcBusinessCodBookings(source, environment);
            assertThrows(IllegalStateException.class, () ->
                    transaction.execute(tx -> wrong.recordFresh((resource, ref) -> booked)));
        }
    }

    @Test void returnsOnlyServerTermsForCompleteAuthorizedLoad() {
        missing = SitePermission.COD_COLLECTION_CONFIRM;
        Pending pending = assertInstanceOf(Pending.class, read(delivery));
        assertEquals(new Reference(obligation, 1), pending.terms().obligation());
        assertEquals(booked.quoted(), pending.terms().expected());
        assertEquals(booked.parcelIds(), pending.terms().bookedParcelIds());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_collection", Integer.class));
        assertFalse(booked.toString().contains("300000"));
    }

    @Test void partialOrForeignParcelSetNeverDisclosesAmount() {
        assertSame(Unavailable.INCOMPLETE, read(load(List.of(first))));
        assertSame(Unavailable.INCOMPLETE, read(load(List.of(first, new ReleasedParcel(randomUUID(), movement, 2)))));
    }

    private Delivery load(List<ReleasedParcel> items) {
        return new Delivery(shipment, delivery.assignment(), delivery.siteId(), delivery.courierId(), items);
    }

    @Test void missingOrCollectedObligationIsNeverPending() {
        jdbc.update("INSERT INTO finance.cod_collection VALUES (?)", obligation);
        assertSame(Unavailable.SOURCE_UNAVAILABLE, read(delivery));
        jdbc.update("DELETE FROM finance.cod_collection");
        jdbc.update("DELETE FROM finance.cod_obligation");
        assertSame(Unavailable.SOURCE_UNAVAILABLE, read(delivery));
    }

    @Test void quotePolicyMerchantAndOperationMustMatch() {
        for (String assignment : List.of("amount_vnd=1", "policy_version='OTHER'", "quote_id=random_uuid()",
                "organization_id=random_uuid()", "booking_operation_key=random_uuid()", "environment='LOCAL'")) {
            transaction.executeWithoutResult(tx -> {
                jdbc.update("UPDATE finance.cod_obligation SET " + assignment);
                assertSame(Unavailable.SOURCE_UNAVAILABLE, reader.readPending(access, delivery, View::result));
                tx.setRollbackOnly();
            });
        }
        current = null;
        assertThrows(IllegalStateException.class, () -> read(delivery));
    }

    @Test void deniesMissingPermissionWrongSiteOrRevocationDuringRead() {
        assertThrows(SecurityException.class, () -> read(new Delivery(shipment, delivery.assignment(), randomUUID(),
                delivery.courierId(), delivery.parcels())));
        missing = SitePermission.COD_COLLECTION_READ;
        assertThrows(SecurityException.class, () -> read(delivery));
        missing = null;
        assertThrows(SecurityException.class, () -> transaction.execute(tx ->
                reader.readPending(access, delivery, view -> {
                    Result result = view.result();
                    active = false;
                    return result;
                })));
    }

    @Test void lateReceiptRollsBackWithoutReusingExpiredAccess() {
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(tx -> {
            assertInstanceOf(Pending.class, reader.readPending(access, delivery, View::result));
            active = false;
            jdbc.update("INSERT INTO finance.cod_collection VALUES (?)", obligation);
        }));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_collection", Integer.class));
    }

    @Test void refusesUnboundTransactionOrOtherEnvironment() {
        assertThrows(IllegalStateException.class, () -> reader.readPending(access, delivery, View::result));
        var disabled = new JdbcCourierCodPending(source, "DISABLED");
        assertThrows(IllegalStateException.class, () -> transaction.execute(tx ->
                disabled.readPending(access, delivery, View::result)));
        transaction.setIsolationLevel(TransactionTemplate.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class, () -> read(delivery));
    }
}

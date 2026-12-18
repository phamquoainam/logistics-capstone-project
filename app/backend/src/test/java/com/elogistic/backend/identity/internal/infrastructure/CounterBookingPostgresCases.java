package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentitySessionCommands.AccessGrant;
import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.finance.api.CounterFreightPayments;
import com.elogistic.backend.finance.api.CounterObligations;
import com.elogistic.backend.workflow.internal.IsolatedCounterFreightIssuer;
import com.elogistic.backend.workflow.internal.CounterBookingFreight;
import com.elogistic.backend.workflow.internal.IsolatedCounterBookingIssuer;
import com.elogistic.backend.finance.internal.infrastructure.JdbcCounterObligations;
import com.elogistic.backend.orders.api.CounterBookings;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCounterBookings;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCounterBookingReads;
import com.elogistic.backend.pricing.api.CounterQuoteReads;
import com.elogistic.backend.pricing.api.CounterQuotes;
import com.elogistic.backend.pricing.api.PilotQuoteFailure;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcCounterQuotes;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcCounterQuoteReads;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronization;
import com.elogistic.backend.orders.api.CounterBookingReads.*;
import com.elogistic.backend.orders.api.CounterStationInputs.*;
import com.elogistic.backend.orders.api.ShippingDrafts.*;
import com.elogistic.backend.orders.internal.application.StationInputFingerprint;
import com.elogistic.backend.pricing.api.PilotQuotes.Route;
import com.elogistic.backend.pricing.internal.application.StationInputProtection;
import com.elogistic.backend.pricing.internal.infrastructure.JdbcPilotQuoteStore;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated J3 migration, OPS admission and Orders input proofs. No financial or custody transition. */
final class CounterBookingPostgresCases {
    static void migrate(Database db, UUID realm, boolean fresh) {
        var flyway = Flyway.configure().configuration(db.flyway("latest",realm).getConfiguration())
                .locations("classpath:db/migration","classpath:counter-migration").load();
        assertEquals((fresh ? ReviewedMigrationBaseline.COUNT : 0) + 3, flyway.migrate().migrationsExecuted);
        flyway.validate();
        assertEquals("98.2",flyway.info().current().getVersion().toString());
        assertEquals(0,flyway.migrate().migrationsExecuted);
        var runtime = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                db.url(),db.runtime(),db.runtimePassword()));
        assertEquals(Boolean.FALSE,runtime.queryForObject("""
                SELECT has_table_privilege(current_user,'dispatch.counter_transaction_revision',
                    'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
                    OR has_any_column_privilege(current_user,'dispatch.counter_transaction_revision',
                    'SELECT,INSERT,UPDATE,REFERENCES')
                """, Boolean.class));
        assertEquals(5, runtime.queryForObject("""
                SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                 WHERE (n.nspname,p.proname) IN (('orders','guard_counter_revision'),('pricing','guard_counter_quote'),
                     ('pricing','require_counter_consumer'),('orders','require_counter_booking'),
                     ('orders','guard_counter_parcel'))
                   AND NOT p.prosecdef AND NOT has_function_privilege(current_user,p.oid,'EXECUTE')
                """, Integer.class));
    }

    private final JdbcTemplate db;
    private final TransactionTemplate transaction;
    private final StationInputFingerprint signer;
    private final CounterQuotes quotes;
    private final UUID originalKey = randomUUID();
    private final byte[] originalDigest = bytes();
    private final AccessGrant ops;
    private final UUID counter = randomUUID(), station, versionId;
    private final long version;

    CounterBookingPostgresCases(DataSource source, AccessGrant ops, UUID station) {
        this.ops = ops;
        this.station = station;
        db = new JdbcTemplate(source);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        version = db.queryForObject("SELECT version FROM dispatch.carrier_site_version WHERE site_id=?",Long.class,station);
        versionId = db.queryForObject("SELECT id FROM dispatch.carrier_site_version WHERE site_id=?",UUID.class,station);
        var secret = bytes();
        quotes = new JdbcCounterQuotes(source, "TEST", Map.of("quote", bytes()), "quote");
        var tariff = new JdbcPilotQuoteStore(source,Map.of("isolated",secret),"isolated");
        signer = new StationInputFingerprint(new StationInputProtection(tariff));
    }

    private static byte[] bytes() {
        var value = new byte[32];
        new SecureRandom().nextBytes(value);
        return value;
    }

    private Selection input(long revision) {
        var scope = new Scope(new Revision(counter,revision),new Station(new Revision(station,version)),ops.accountId());
        var route = new Route("ARGO-SIM-COVERAGE-1","SIM-A1","SIM-B1","INTER","SIM-DROP-A1");
        var address = new Address("VN","Vùng","Xã","Số 1");
        var input = new Input(null,null,new Contact("Gửi","0901234567",address),
                new Contact("Nhận","0901234568",address),List.of(new Parcel("A",1,501,50,60,70,0),
                        new Parcel("B",1,700,120,70,80,0)));
        return new Selection(scope,route,"ROAD_STANDARD",true,true,input);
    }

    private long record(long next, UUID key, byte[] digest) {
        var mac = signer.fingerprint(input(next));
        return db.queryForObject("SELECT dispatch.record_counter_revision(?,?,?,?,?,?,?,?,?,?,?,?,?,?)", Long.class,
                ops.accountId(),ops.sessionId(),ops.authVersion(),counter,next-1,station,version,versionId,
                true,true,mac.keyId(),mac.digest(),key,digest);
    }

    private Fingerprint lockCurrent(long revision) {
        db.queryForMap("""
                SELECT set_config('argopost.counter_ops_session',?,true) AS ops_session,
                       set_config('argopost.counter_ops_auth',?,true) AS ops_version
                """,ops.sessionId().toString(),Long.toString(ops.authVersion()));
        return db.queryForObject("SELECT * FROM dispatch.lock_counter_revision(?,?,?,?,?)",
                (rs,n)->new Fingerprint(rs.getString("input_fingerprint_key_id"),rs.getBytes("input_fingerprint")),
                counter,revision,station,version,ops.accountId());
    }

    private void verify(long revision) {
        transaction.executeWithoutResult(status -> signer.verify(input(revision),lockCurrent(revision)));
    }

    private CounterQuotes.Access admission(long revision) {
        return resource -> {
            assertSame(TransactionSynchronizationManager.getResource(db.getDataSource()), resource);
            return signer.forPricing(input(revision), lockCurrent(revision));
        };
    }

    private UUID quote(long revision, UUID key) {
        var access = admission(revision);
        var receipt = transaction.execute(status -> quotes.issue(access, key));
        assertNotNull(receipt);
        assertEquals(2, receipt.lines().size());
        assertEquals(receipt, transaction.execute(status -> quotes.recover(access, key)));
        assertEquals(receipt, transaction.execute(status -> quotes.issue(access, key)));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM pricing.pilot_quote WHERE operation_key=?",
                Integer.class, key));
        return receipt.id();
    }

    private CounterBookings bookings(CounterObligations obligations) {
        return new JdbcCounterBookings(db.getDataSource(), "TEST", signer, quotes, new CounterBookingFreight(obligations));
    }

    private CounterBookings.Receipt concurrentReplay(CounterBookings orders, CounterBookings.Access current,
                                                      CounterBookings.Command command, Runnable beforeCommit) {
        var pid = new CompletableFuture<Integer>();
        var replay = new AtomicReference<Future<CounterBookings.Receipt>>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = transaction.execute(status -> {
                var receipt = orders.book(current, command, randomUUID());
                beforeCommit.run();
                int owner = db.queryForObject("SELECT pg_backend_pid()", Integer.class);
                replay.set(pool.submit(() -> transaction.execute(second -> {
                    db.execute("SET LOCAL lock_timeout='8s'");
                    pid.complete(db.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    return orders.book(current, command, randomUUID());
                })));
                try {
                    int other = pid.get(5,TimeUnit.SECONDS);
                    assertNotEquals(owner,other);
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
                    while (!Boolean.TRUE.equals(db.queryForObject(
                            "SELECT ?=ANY(pg_blocking_pids(?))",Boolean.class,owner,other))) {
                        if (replay.get().isDone()) fail("Unexpected early reply " + replay.get().get());
                        assertTrue(System.nanoTime()<deadline,"Second Booking never waited on the original transaction");
                        Thread.sleep(10);
                    }
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
                return receipt;
            });
            assertEquals(first,replay.get().get(10,TimeUnit.SECONDS));
            return first;
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    // This is the private TEST issuer's last check. No public Access is retained past its callback.
    private void checkAtCommit(long revision) {
        var source = db.getDataSource();
        var holder = TransactionSynchronizationManager.getResource(source);
        assertNotNull(holder);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                assertSame(holder, TransactionSynchronizationManager.getResource(source));
                signer.verify(input(revision), lockCurrent(revision));
            }
        });
    }

    private void verifyBooking() {
        var orderReader = new JdbcCounterBookingReads(db.getDataSource(),"TEST",signer);
        var quoteReader = new JdbcCounterQuoteReads(db.getDataSource(),"TEST");
        var scope = input(2).scope();
        var key = randomUUID();
        var access = admission(2);
        var deniedKey = randomUUID();
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(SecurityException.class, () -> transaction.execute(status -> quotes.issue(resource -> {
            if (checks.incrementAndGet() == 2) throw new SecurityException();
            return access.requireCurrent(resource);
        }, deniedKey)));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM pricing.pilot_quote WHERE operation_key=?",
                Integer.class, deniedKey));
        assertEquals(PilotQuoteFailure.Code.RESOURCE_NOT_FOUND, assertThrows(PilotQuoteFailure.class,
                () -> transaction.execute(status -> quotes.recover(access, deniedKey))).code());
        var id = quote(2,key);
        var approvalChecks = new java.util.concurrent.atomic.AtomicInteger();
        CounterBookingReads.Access read = (resource,requested) -> {
            assertSame(TransactionSynchronizationManager.getResource(db.getDataSource()),resource);
            assertEquals(scope,requested);
            approvalChecks.incrementAndGet();
        };
        CounterQuoteReads.Access price = (resource,requested) -> {
            assertSame(TransactionSynchronizationManager.getResource(db.getDataSource()),resource);
            assertEquals(id,requested);
            approvalChecks.incrementAndGet();
        };
        assertThrows(IllegalStateException.class,()->orderReader.confirmed(read,scope));
        assertThrows(IllegalStateException.class,()->quoteReader.consumed(price,id));
        assertEquals(0,approvalChecks.get());
        var obligations = new JdbcCounterObligations(db.getDataSource(),"TEST");
        var orders = bookings(obligations);
        var command = new CounterBookings.Command(input(2),id,randomUUID());
        CounterBookings.Access current = (resource,issued) -> {
            assertSame(resource,TransactionSynchronizationManager.getResource(db.getDataSource()));
            assertEquals(scope,issued.selection().scope());
            return lockCurrent(2);
        };
        assertThrows(IllegalStateException.class, () -> transaction.execute(status -> orders.recover(current,command)));
        // Simulate a broken participant that returns a reference without persisting the obligation.
        var incomplete = bookings(new CounterObligations() {
            public UUID recordUnpaid(Access a, Binding b, UUID requestId) { return randomUUID(); }
            public UUID original(Access a, Binding b) { throw new AssertionError(); }
        });
        denied("23514",()->transaction.executeWithoutResult(status -> {
            incomplete.book(current,command,randomUUID());
            db.execute("SET CONSTRAINTS ALL IMMEDIATE");
        }));
        assertNull(db.queryForObject("SELECT consumed_by FROM pricing.pilot_quote WHERE id=?",UUID.class,id));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM orders.pilot_shipment WHERE quote_id=?",Integer.class,id));
        var receipt = concurrentReplay(orders,current,command,() -> {
            checkAtCommit(2);
            assertThrows(IllegalStateException.class,()->orderReader.confirmed(read,scope));
            assertThrows(IllegalStateException.class,()->quoteReader.consumed(price,id));
        });
        assertNotNull(receipt);
        var shipment = receipt.shipment();
        assertEquals(receipt,transaction.execute(status -> orders.recover(current,command)));
        assertEquals(receipt,transaction.execute(status -> orders.book(current,command,randomUUID())));
        for (var conflicting : List.of(new CounterBookings.Command(input(2),id,randomUUID()),
                new CounterBookings.Command(input(2),randomUUID(),command.key()))) {
            assertEquals("COUNTER_BOOKING_CONFLICT",assertThrows(IllegalStateException.class,
                    () -> transaction.execute(status -> orders.book(current,conflicting,randomUUID()))).getMessage());
        }
        assertEquals(receipt.obligation(), db.queryForObject(
                "SELECT id FROM finance.pilot_shipping_obligation WHERE shipment_id=?",UUID.class,shipment));
        assertEquals(2,db.queryForObject("SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=?",
                Integer.class,shipment));
        approvalChecks.set(0);
        assertEquals(id, transaction.execute(status -> quotes.recover(access,key)).id());
        assertEquals(PilotQuoteFailure.Code.QUOTE_CONSUMED, assertThrows(PilotQuoteFailure.class,
                () -> transaction.execute(status -> quotes.consume(access,id,randomUUID()))).code());
        transaction.executeWithoutResult(status -> {
            verify(2);
            var booked = orderReader.confirmed(read,scope);
            var charged = quoteReader.consumed(price,booked.quote());
            assertEquals(shipment,booked.shipment());
            assertEquals(2,booked.parcels().size());
            assertEquals(shipment,charged.consumedBy());
            assertEquals(booked.amountVnd(),charged.amountVnd());
            assertEquals(counter,charged.transaction());
            assertEquals(station,charged.station());
            assertEquals(2,charged.version());
            assertEquals(4,approvalChecks.get());
            assertThrows(SecurityException.class,()->quoteReader.consumed((r,q)->{throw new SecurityException();},id));
            assertThrows(SecurityException.class,()->orderReader.confirmed((r,s)->{throw new SecurityException();},scope));
            assertEquals("UNPAID",db.queryForObject(
                    "SELECT state FROM finance.pilot_shipping_obligation WHERE shipment_id=?",String.class,shipment));
        });
        denied("23505",()->record(3,randomUUID(),bytes()));
    }

    // Another original counter transaction in the same fixture, with the actual OPS transaction owner.
    Runnable stationWorkflow() {
        var source = db.getDataSource();
        var session = StationSortingCommandPostgresCases.admission(source, ops);
        var enabled = new java.util.concurrent.atomic.AtomicBoolean();
        var stationFlow = new IsolatedCounterBookingIssuer(source, session, signer, quotes,
                bookings(new JdbcCounterObligations(source,"TEST")), enabled::get);
        var selection = input(1);
        var token = "scoped-issued-ops";
        var key = randomUUID();
        assertEquals(1, record(1,randomUUID(),bytes()));
        assertThrows(IllegalStateException.class, () -> stationFlow.quote(token,randomUUID(),selection,key,false));
        enabled.set(true);
        assertThrows(IllegalStateException.class, () -> transaction.execute(status ->
                stationFlow.quote(token,randomUUID(),selection,key,false)));
        var wrong = new Selection(new Scope(selection.scope().transaction(),selection.scope().counter(),randomUUID()),
                selection.route(),selection.service(),true,true,selection.snapshot());
        assertThrows(IllegalStateException.class, () -> stationFlow.quote(token,randomUUID(),wrong,key,false));
        assertEquals(PilotQuoteFailure.Code.RESOURCE_NOT_FOUND, assertThrows(PilotQuoteFailure.class,
                () -> stationFlow.quote(token,randomUUID(),selection,key,true)).code());
        var revokedAtCommit = new java.util.concurrent.atomic.AtomicBoolean();
        var interrupted = new IsolatedCounterBookingIssuer(source, session, signer, quotes,
                bookings(new JdbcCounterObligations(source,"TEST")), () -> {
                    if (TransactionSynchronizationManager.isSynchronizationActive() && !revokedAtCommit.get()) {
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            @Override public int getOrder() { return Integer.MIN_VALUE; }
                            @Override public void beforeCommit(boolean readOnly) { revokedAtCommit.set(true); }
                        });
                    }
                    return !revokedAtCommit.get();
                });
        assertThrows(IllegalStateException.class, () -> interrupted.quote(token,randomUUID(),selection,key,false));
        assertTrue(revokedAtCommit.get());
        assertEquals(0,db.queryForObject("SELECT count(*) FROM pricing.pilot_quote WHERE operation_key=?",
                Integer.class,key));
        var issued = stationFlow.quote(token,randomUUID(),selection,key,false);
        assertEquals(issued,stationFlow.quote(token,randomUUID(),selection,key,true));
        var command = new CounterBookings.Command(selection,issued.id(),randomUUID());
        assertThrows(IllegalStateException.class, () -> stationFlow.book(token,randomUUID(),command,true));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM orders.pilot_shipment WHERE quote_id=?",
                Integer.class,issued.id()));
        var booked = stationFlow.book(token,randomUUID(),command,false);
        assertEquals(issued.totalVnd(),booked.amountVnd());
        assertEquals(booked,stationFlow.book(token,randomUUID(),command,true));
        assertEquals(booked,stationFlow.book(token,randomUUID(),command,false));
        var scope = selection.scope();
        var duty = new IsolatedCounterFreightIssuer.Duty(ops.accountId(), IsolatedCounterFreightIssuer.Role.CLERK,
                scope.counter().station(), scope.transaction(), true, true, booked.bookedAt(), booked.bookedAt().plusSeconds(60));
        var orders = new JdbcCounterBookingReads(source,"TEST",signer);
        var pricing = new JdbcCounterQuoteReads(source,"TEST");
        var cash = new CounterFreightPayments.Command(booked.obligation(),randomUUID(),booked.amountVnd());
        var shortCash = new CounterFreightPayments.Command(booked.obligation(),randomUUID(),booked.amountVnd()-1);
        CounterFeeReceipts unavailable = (access,id,revision,original) -> {
            access.requireReceipt(TransactionSynchronizationManager.getResource(source),id,revision,original);
            assertEquals(scope.transaction(), new Revision(id,revision));
            assertEquals(cash.originalKey(),original);
            throw new IllegalStateException("RECEIPT_UNAVAILABLE");
        };
        var underpaid = stationFlow.freight(selection,duty,shortCash);
        assertEquals("COUNTER_FREIGHT_UNVERIFIED", assertThrows(SecurityException.class, () ->
                session.execute(token,randomUUID(),ctx -> underpaid.collect(ctx,shortCash,orders,pricing,unavailable,
                        (access,issuedCash) -> fail("Underpayment reached Finance")))).getMessage());
        var payment = stationFlow.freight(selection,duty,cash);
        assertEquals("RECEIPT_UNAVAILABLE", assertThrows(IllegalStateException.class, () ->
                session.execute(token,randomUUID(),ctx -> payment.recover(ctx,cash,orders,pricing,unavailable))).getMessage());
        assertEquals(0,db.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE shipment_id=?",
                Integer.class,booked.shipment()));
        assertEquals(1,db.queryForObject("""
                SELECT count(*) FROM finance.pilot_shipping_obligation
                 WHERE shipment_id=? AND id=? AND state='UNPAID'
                """,Integer.class,booked.shipment(),booked.obligation()));
        return () -> {
            try {
                stationFlow.book(token,randomUUID(),command,true);
                fail("Revoked Station operator obtained a booking");
            } catch (com.elogistic.backend.identity.api.IdentityCommandFailure failure) {
                assertEquals(com.elogistic.backend.identity.api.IdentityCommandFailure.Code.SESSION_INVALID, failure.code());
            } catch (DataAccessException failure) {
                assertEquals("42501",assertInstanceOf(SQLException.class,failure.getMostSpecificCause()).getSQLState());
            }
        };
    }

    void currentRevision() {
        CounterRevisionPostgresCases.sessionBinding(db,ops,station,version);
        UUID key = originalKey;
        byte[] digest = originalDigest;
        transaction.executeWithoutResult(status -> {
            assertEquals(1,record(1,key,digest));
            status.setRollbackOnly();
        });
        denied("42501",()->verify(1));
        assertEquals(1,record(1,key,digest));
        assertEquals(1,record(1,key,digest));
        denied("23505",()->record(1,key,bytes()));
        verify(1);
        var changedBeforeCommit = randomUUID();
        denied("42501", () -> transaction.executeWithoutResult(status -> {
            checkAtCommit(1);
            quotes.issue(admission(1),changedBeforeCommit);
            assertEquals(2,record(2,randomUUID(),bytes()));
        }));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM pricing.pilot_quote WHERE operation_key=?",
                Integer.class,changedBeforeCommit));
        verify(1);
        var key1 = randomUUID();
        var superseded = quote(1,key1);
        assertEquals(2,record(2,randomUUID(),bytes()));
        assertEquals(PilotQuoteFailure.Code.IDEMPOTENCY_CONFLICT, assertThrows(PilotQuoteFailure.class,
                () -> transaction.execute(status -> quotes.issue(admission(2),key1))).code());
        denied("42501",()->transaction.executeWithoutResult(status -> {
            lockCurrent(2);
            db.update("UPDATE pricing.pilot_quote SET consumed_by=?,consumed_at=clock_timestamp() WHERE id=?",
                    randomUUID(),superseded);
        }));
        assertEquals(1,record(1,key,digest));
        denied("42501",()->verify(1));
        denied("23505",()->record(2,randomUUID(),bytes()));
        verify(2);
        verifyBooking();
    }

    void revoked() {
        denied("42501",()->verify(2));
        denied("42501",()->record(1,originalKey,originalDigest));
    }

    private static void denied(String state, Runnable attempt) {
        var error = assertThrows(DataAccessException.class,attempt::run);
        assertEquals(state,assertInstanceOf(SQLException.class,error.getMostSpecificCause()).getSQLState());
    }
}

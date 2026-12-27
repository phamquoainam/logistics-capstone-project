package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentitySessionCommands.AccessGrant;
import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.orders.api.CounterStationLabels;
import com.elogistic.backend.orders.api.CounterStationIntake;
import com.elogistic.backend.orders.internal.infrastructure.PilotLabelRenderer;
import com.elogistic.backend.finance.api.CounterObligations;
import com.elogistic.backend.finance.api.CounterFreightPayments;
import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.finance.internal.infrastructure.JdbcCounterCash;
import com.elogistic.backend.workflow.internal.CounterBookingFreight;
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

/** Isolated J3 migration, OPS admission, Booking, simulated Station cash and scanned intake. */
final class CounterBookingPostgresCases {
    // V44 stamps the invitation and its earliest claim in PostgreSQL. Use that clock for J3 only.
    static java.time.Clock stationClock(DataSource source, java.time.ZoneId zone) {
        var jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(3);
        return new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return zone; }
            @Override public java.time.Clock withZone(java.time.ZoneId next) { return stationClock(source,next); }
            @Override public java.time.Instant instant() {
                return jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();
            }
        };
    }

    static void migrate(Database db, UUID realm, boolean fresh) throws Exception {
        var flyway = Flyway.configure().configuration(db.flyway("latest",realm).getConfiguration())
                .locations("classpath:db/migration","classpath:counter-migration").load();
        assertEquals((fresh ? ReviewedMigrationBaseline.COUNT : 0) + 4, flyway.migrate().migrationsExecuted);
        flyway.validate();
        assertEquals("98.3",flyway.info().current().getVersion().toString());
        assertEquals(0,flyway.migrate().migrationsExecuted);
        if(!fresh)CounterRevisionPostgresCases.rollbackTemporaryCreate(db);
        var duty = Flyway.configure().configuration(flyway.getConfiguration())
                .locations("classpath:db/migration","classpath:counter-migration","classpath:counter-duty-migration").load();
        assertEquals(1,duty.migrate().migrationsExecuted);
        duty.validate();
        assertEquals("114",duty.info().current().getVersion().toString());
        assertEquals(0,duty.migrate().migrationsExecuted);
        var runtime = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                db.url(),db.runtime(),db.runtimePassword()));
        assertEquals(Boolean.FALSE,runtime.queryForObject("""
                SELECT has_schema_privilege('dispatch_network_writer','dispatch','CREATE')
                    OR has_schema_privilege(current_user,'dispatch','CREATE')
                    OR pg_has_role(current_user,'dispatch_network_writer','MEMBER')
                    OR has_table_privilege(current_user,'dispatch.operational_site_assignment','INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN')
                    OR has_any_column_privilege(current_user,'dispatch.operational_site_assignment','INSERT,UPDATE,REFERENCES')
                    OR has_function_privilege(current_user,
                      'dispatch.configure_local_operational_assignment(uuid,uuid,uuid,text,text,timestamptz,timestamptz,bigint,text)',
                      'EXECUTE')
                """,Boolean.class));
        assertEquals(2,runtime.queryForObject("""
                SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                 WHERE n.nspname='finance' AND c.relname IN ('freight_transaction','freight_entry')
                   AND c.relowner=n.nspowner AND NOT pg_has_role(current_user,c.relowner,'MEMBER')
                   AND has_table_privilege(current_user,c.oid,'SELECT')
                   AND has_table_privilege(current_user,c.oid,'INSERT')
                   AND NOT has_table_privilege(current_user,c.oid,
                     'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN,SELECT WITH GRANT OPTION,INSERT WITH GRANT OPTION')
                   AND NOT has_any_column_privilege(current_user,c.oid,'UPDATE,REFERENCES')
                   AND NOT EXISTS (SELECT FROM aclexplode(c.relacl) a WHERE a.grantee<>c.relowner
                      AND (a.grantee<>current_user::regrole OR a.is_grantable OR a.privilege_type NOT IN ('SELECT','INSERT')))
                """,Integer.class));
        assertEquals(2,runtime.queryForObject("""
                SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                 WHERE n.nspname='finance' AND p.proname IN ('guard_station_payment','reject_freight_change')
                   AND NOT p.prosecdef AND NOT has_function_privilege(current_user,p.oid,'EXECUTE')
                """,Integer.class));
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
    private final java.util.function.Consumer<Boolean> changeDuty;

    private final Runnable grantShortDuty;

    CounterBookingPostgresCases(DataSource source, AccessGrant ops, UUID station,
            java.util.function.Consumer<Boolean> changeDuty, Runnable grantShortDuty) {
        this.grantShortDuty = grantShortDuty;
        this.ops = ops;
        this.changeDuty = changeDuty;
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
        return concurrentReplay(() -> orders.book(current, command, randomUUID()),beforeCommit);
    }

    private <T> T concurrentReplay(java.util.function.Supplier<T> operation, Runnable beforeCommit) {
        var pid = new CompletableFuture<Integer>();
        var replay = new AtomicReference<Future<T>>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = transaction.execute(status -> {
                var receipt = operation.get();
                beforeCommit.run();
                int owner = db.queryForObject("SELECT pg_backend_pid()", Integer.class);
                replay.set(pool.submit(() -> transaction.execute(second -> {
                    db.execute("SET LOCAL lock_timeout='8s'");
                    pid.complete(db.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    return operation.get();
                })));
                try {
                    int other = pid.get(5,TimeUnit.SECONDS);
                    assertNotEquals(owner,other);
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
                    while (!Boolean.TRUE.equals(db.queryForObject(
                            "SELECT ?=ANY(pg_blocking_pids(?))",Boolean.class,owner,other))) {
                        if (replay.get().isDone()) fail("Unexpected early reply " + replay.get().get());
                        assertTrue(System.nanoTime()<deadline,"Replay never waited on the original transaction");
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
        verifyCash(receipt.obligation(),shipment,id);
        denied("23505",()->record(3,randomUUID(),bytes()));
    }

    private void verifyLabels(JdbcCounterCash cash, CounterFeeReceipts.Access reader, CounterFeeReceipts.CommittedCash paid) {
        var source=db.getDataSource();
        var orders=new JdbcCounterBookingReads(source,"TEST",signer);
        var scope=input(2).scope();
        class Access implements CounterStationLabels.Access, CounterStationIntake.Accepted {
            int checks;
            boolean withdraw;
            CounterStationIntake.Acceptance acceptance;
            public CounterStationIntake.Acceptance requireAcceptance(Object resource,Booking booking) {
                requireBooking(resource,booking.scope());
                return acceptance;
            }
            public void requireIntake(Object resource,Booking booking) { requireLabel(resource,booking); }
            public void requireBooking(Object resource,Scope selected) {
                assertSame(TransactionSynchronizationManager.getResource(source),resource);
                assertEquals(scope,selected);
                signer.verify(input(2),lockCurrent(2));
            }
            public void requireLabel(Object resource,Booking booking) {
                requireBooking(resource,booking.scope());
                if (++checks==2 && withdraw) throw new SecurityException();
                var receipt=cash.byOriginalKey(reader,counter,2,paid.originalKey());
                assertEquals(paid,receipt);
                assertEquals(booking.shipment(),receipt.shipment());
                assertEquals(booking.quote(),receipt.quote());
                assertEquals(booking.amountVnd(),receipt.receivedVnd());
                assertEquals(station,receipt.station());
            }
        }
        var access=new Access();
        var booked=transaction.execute(s -> orders.confirmed(access,scope));
        assertThrows(IllegalStateException.class,()->orders.render(access,booked));
        for (var wrong:List.of(booked.parcels().reversed(),booked.parcels().subList(0,1))) {
            var changed=new Booking(scope,booked.quote(),booked.shipment(),booked.amountVnd(),
                    true,true,booked.bookedAt(),wrong);
            assertThrows(IllegalStateException.class,()->transaction.execute(s->orders.render(access,changed)));
        }
        assertEquals(0,access.checks);
        var late=new Access();
        late.withdraw=true;
        assertThrows(SecurityException.class,()->transaction.execute(s->orders.render(late,booked)));
        assertEquals(2,late.checks);
        var pdf=transaction.execute(s -> {
            checkAtCommit(2);
            return orders.render(access,booked);
        });
        assertEquals(2,access.checks);
        var labels=new ArrayList<String>();
        try(var document=org.apache.pdfbox.Loader.loadPDF(pdf)) {
            assertEquals(2,document.getNumberOfPages());
            var text=new org.apache.pdfbox.text.PDFTextStripper().getText(document);
            assertTrue(text.contains("GỬI TẠI QUẦY"));
            assertFalse(text.contains("UNPAID"));
            assertFalse(text.contains(paid.originalKey().toString()));
            var renderer=new org.apache.pdfbox.rendering.PDFRenderer(document);
            for(int page=0;page<2;page++) {
                var bitmap=new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(
                        new com.google.zxing.client.j2se.BufferedImageLuminanceSource(renderer.renderImageWithDPI(page,300))));
                var decoded=new com.google.zxing.MultiFormatReader().decode(bitmap,java.util.Map.of(
                        com.google.zxing.DecodeHintType.POSSIBLE_FORMATS,List.of(com.google.zxing.BarcodeFormat.CODE_128),
                        com.google.zxing.DecodeHintType.TRY_HARDER,true));
                assertEquals(booked.parcels().get(page).parcelId(),PilotLabelRenderer.parcelId(decoded.getText()));
                assertEquals(booked.parcels().get(page),
                        transaction.execute(s->orders.resolve(access,booked,decoded.getText())));
                labels.add(decoded.getText());
            }
        } catch(Exception failure) { throw new AssertionError("J3_LABEL_INVALID",failure); }
        finally { java.util.Arrays.fill(pdf,(byte)0); }
        var code=PilotLabelRenderer.barcode(booked.parcels().getFirst().parcelId());
        for (String invalid:List.of(code+" ",PilotLabelRenderer.barcode(randomUUID())))
            assertThrows(IllegalStateException.class,()->transaction.execute(s->orders.resolve(access,booked,invalid)));
        var revoked=new Access();
        revoked.withdraw=true;
        assertThrows(SecurityException.class,()->transaction.execute(s->orders.resolve(revoked,booked,code)));
        assertThrows(IllegalArgumentException.class,()->new CounterStationIntake.Acceptance(
                randomUUID(),1,input(2).route().dropOffCode(),paid.committedAt()));
        assertThrows(IllegalStateException.class,()->transaction.executeWithoutResult(s->orders.append(access,booked)));
        access.acceptance=new CounterStationIntake.Acceptance(randomUUID(),0,"WRONG",paid.committedAt());
        assertThrows(IllegalStateException.class,()->transaction.executeWithoutResult(s->orders.append(access,booked)));
        // A callback alone is not a Station acceptance. The exact V48 parent must exist.
        access.acceptance=new CounterStationIntake.Acceptance(randomUUID(),0,input(2).route().dropOffCode(),paid.committedAt());
        denied("23503",()->transaction.executeWithoutResult(s->orders.append(access,booked)));
        for(String table:List.of("pilot_tracking_event","pilot_parcel_event"))
            assertEquals(0,db.queryForObject("SELECT count(*) FROM orders."+table+" WHERE shipment_id=?",
                    Integer.class,booked.shipment()));
        verifyIntake(cash,paid,orders,access,booked,labels);
    }

    private void verifyIntake(JdbcCounterCash cash, CounterFeeReceipts.CommittedCash paid,
                              JdbcCounterBookingReads orders, CounterStationIntake.Access access,
                              Booking booked, List<String> labels) {
        var source=db.getDataSource();
        var clock=stationClock(source,java.time.ZoneOffset.UTC);
        var admission=StationSortingCommandPostgresCases.admission(source,ops,clock);
        var intake=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationIntake(
                source,clock,true,"TEST",admission);
        var documents=new com.elogistic.backend.workflow.internal.CounterIntakeDocuments(
                orders,new JdbcCounterQuoteReads(source,"TEST"),cash);
        class AtCounter {
            <T> T execute(java.util.function.Function<
                    com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context,T> action) {
                return admission.execute("scoped-issued-ops",randomUUID(),context -> {
                    intake.require(context,station);
                    checkAtCommit(2);
                    return documents.read(TransactionSynchronizationManager.getResource(source),
                            (resource,scope,key)->{
                                admission.requireCurrent(context,resource);
                                assertEquals(paid.originalKey(),key);
                                access.requireBooking(resource,scope);
                            },booked.scope(),paid.originalKey(),clock.instant(),docs->{
                                assertEquals(booked,docs.booking());
                                assertEquals(paid,docs.receipt());
                                return action.apply(context);
                            });
                });
            }
        }
        var counter=new AtCounter();
        var ids=labels.stream().map(code->counter.execute(ctx->
                intake.scanWalkIn(ctx,station,booked,orders,access,code,randomUUID()).id())).toList();
        var key=randomUUID();
        assertThrows(com.elogistic.backend.orders.api.PilotHandlingFailure.class,()->counter.execute(ctx->
                intake.acceptWalkIn(ctx,station,booked,orders,access,ids.subList(0,1),"MATCHED",key)));
        var rolledBack=assertThrows(IllegalStateException.class,()->counter.execute(ctx->{
            assertTrue(intake.acceptWalkIn(ctx,station,booked,orders,access,ids,"MATCHED",key).newlyCommitted());
            throw new IllegalStateException("J3_ROLLBACK");
        }));
        assertEquals("J3_ROLLBACK",rolledBack.getMessage());
        assertEquals(0,db.queryForObject("SELECT count(*) FROM dispatch.pilot_custody",Integer.class));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance",Integer.class));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));
        var accepted=counter.execute(ctx->intake.acceptWalkIn(ctx,station,booked,orders,access,ids,"MATCHED",key));
        assertTrue(accepted.newlyCommitted());
        var recovered=counter.execute(ctx->intake.receipt(ctx,station,key));
        assertEquals(accepted.id(),recovered.targetId());
        assertEquals(booked.shipment(),recovered.shipmentId());
        var replay=counter.execute(ctx->intake.acceptWalkIn(ctx,station,booked,orders,access,ids,"MATCHED",key));
        assertFalse(replay.newlyCommitted());
        assertEquals(accepted.id(),replay.id());
        assertEquals(1,db.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_audit WHERE target_id=? AND operation='ACCEPT'",
                Integer.class,accepted.id()));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_receipt WHERE target_id=? AND operation='ACCEPT'",
                Integer.class,accepted.id()));
        assertEquals(2,db.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE acceptance_id=?",
                Integer.class,accepted.id()));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event WHERE source_acceptance_id=? AND owner_type='WALK_IN'",
                Integer.class,accepted.id()));
        assertEquals(2,db.queryForObject("SELECT count(*) FROM orders.pilot_parcel_event WHERE shipment_id=?",
                Integer.class,booked.shipment()));
    }

    private void requirePaymentDuty() {
        // lockCurrent holds the same transaction lock as the operational grant/revocation writer.
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT FROM dispatch.operational_site_assignment
                    WHERE site_id=? AND account_id=? AND state='ACTIVE'
                      AND permission='FREIGHT_PAYMENT_RECORD'
                      AND isfinite(effective_from) AND isfinite(effective_to)
                      AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp())
                """,Boolean.class,station,ops.accountId()))) throw new SecurityException("COUNTER_DUTY_REQUIRED");
    }

    private void verifyCash(UUID obligation, UUID shipment, UUID quote) {
        var enabled = new java.util.concurrent.atomic.AtomicBoolean(true);
        var source = db.getDataSource();
        var cash = new JdbcCounterCash(source,"TEST",enabled::get);
        long amount = db.queryForObject("SELECT amount_vnd FROM finance.pilot_shipping_obligation WHERE id=?",
                Long.class,obligation);
        var payment = new CounterFreightPayments.Command(obligation,randomUUID(),amount);
        CounterFreightPayments.Access issuer = (resource,input) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            signer.verify(input(2),lockCurrent(2));
            requirePaymentDuty();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    signer.verify(input(2),lockCurrent(2));
                    requirePaymentDuty();
                }
            });
            return new CounterFreightPayments.Binding(ops.accountId(),counter,2,station,quote,shipment,amount);
        };
        CounterFeeReceipts.Access reader = (resource,transactionId,revision,key) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(counter,transactionId);
            signer.verify(input(revision),lockCurrent(revision));
        };
        var key = payment.originalKey();
        assertThrows(IllegalStateException.class,()->cash.record(issuer,payment));
        assertThrows(IllegalStateException.class,()->transaction.execute(s->cash.byOriginalKey(reader,counter,2,key)));
        assertThrows(SecurityException.class,()->transaction.execute(s->cash.record((r,c)->{
            throw new SecurityException();
        },payment)));
        assertThrows(SecurityException.class,()->transaction.execute(s->cash.record(issuer,payment)));
        // An incorrect admission callback must still fail the BEFORE INSERT guard.
        var missingDuty = (org.junit.jupiter.api.function.Executable) () -> denied("42501",()->transaction.executeWithoutResult(s->{
            s.setRollbackOnly();
            cash.record((r,c)->{
                signer.verify(input(2),lockCurrent(2));
                return new CounterFreightPayments.Binding(ops.accountId(),counter,2,station,quote,shipment,amount);
            },payment);
        }));
        // The independent negative probe always rolls back even if the guard is missing.
        assertAll(missingDuty, () -> {
            grantShortDuty.run();
            try {
                transaction.executeWithoutResult(s -> {
                    s.setRollbackOnly();
                    cash.record(issuer,payment);
                    db.execute("SELECT pg_sleep(2.05)");
                    denied("42501",()->db.execute("SET CONSTRAINTS finance.verify_station_entries IMMEDIATE"));
                });
                assertThrows(SecurityException.class,this::requirePaymentDuty);
            } finally {
                changeDuty.accept(true);
            }
            changeDuty.accept(false);
            try {
                for (long received : new long[]{amount-1,amount+1}) {
                    var incorrect = new CounterFreightPayments.Command(obligation,randomUUID(),received);
                    assertThrows(IllegalStateException.class,()->transaction.execute(s -> cash.record(issuer,incorrect)));
                }
                transaction.executeWithoutResult(s -> {
                    cash.record(issuer,payment);
                    assertThrows(IllegalStateException.class,()->cash.byOriginalKey(reader,counter,2,key));
                    s.setRollbackOnly();
                });
                assertThrows(IllegalStateException.class,()->transaction.execute(s -> {
                    cash.record(issuer,payment);
                    enabled.set(false);
                    return true;
                }));
                enabled.set(true);
                // Negative SQL probes on the isolated database. Never commit a synthetic receipt.
                for (String violation : List.of("missing", "wrong amount", "wrong side", "duplicate", "null")) {
                    String state = switch (violation) {
                        case "wrong amount" -> "23503";
                        case "duplicate" -> "23505";
                        case "null" -> "23502";
                        default -> "23514";
                    };
                    denied(state, () -> transaction.executeWithoutResult(s -> {
                        s.setRollbackOnly();
                        signer.verify(input(2),lockCurrent(2));
                        var receipt = randomUUID();
                        assertEquals(1,db.update("""
                                INSERT INTO finance.freight_transaction(receipt_id,obligation_id,counter_id,
                                   counter_version,site_id,actor_id,operation_key,amount_vnd,currency,policy,content_digest)
                                VALUES (?,?,?,2,?,?,?,?,'VND','DEC11_STATION_CASH_V1',
                                        sha256(uuid_send(?) || uuid_send(?) || int8send(?)))
                                """,receipt,obligation,counter,station,ops.accountId(),key,amount,obligation,key,amount));
                        String insert = """
                                INSERT INTO finance.freight_entry(receipt_id,site_id,amount_vnd,side,account)
                                VALUES (?,?,?,'DEBIT',?)
                                """;
                        db.update(insert,receipt,station,violation.equals("wrong amount") ? amount+1 : amount,
                                switch (violation) {
                                    case "null" -> null;
                                    case "wrong side" -> "FREIGHT_OFFSET";
                                    default -> "STATION_CASH";
                                });
                        if (violation.equals("duplicate")) db.update(insert,receipt,station,amount,"STATION_CASH");
                        db.execute("SET CONSTRAINTS finance.verify_station_entries IMMEDIATE");
                    }));
                }
                assertEquals(0,db.queryForObject("SELECT count(*) FROM finance.freight_transaction",Integer.class));
                assertEquals(0,db.queryForObject("SELECT count(*) FROM finance.freight_entry",Integer.class));
                var paid = concurrentReplay(() -> cash.record(issuer,payment), () -> checkAtCommit(2));
                assertEquals(paid,transaction.execute(s -> cash.record(issuer,payment)));
                assertThrows(IllegalStateException.class,()->transaction.execute(s -> cash.record((r,c) ->
                        new CounterFreightPayments.Binding(ops.accountId(),counter,2,randomUUID(),quote,shipment,amount),
                        payment)));
                assertThrows(SecurityException.class,()->transaction.execute(s -> {
                    var checks = new java.util.concurrent.atomic.AtomicInteger();
                    return cash.byOriginalKey((r,t,v,k) -> {
                        if (checks.incrementAndGet()!=1) throw new SecurityException();
                        reader.requireReceipt(r,t,v,k);
                    },counter,2,key);
                }));
                assertEquals(amount,paid.receivedVnd());
                assertEquals(shipment,paid.shipment());
                assertEquals(quote,paid.quote());
                assertEquals(paid,transaction.execute(s->cash.byOriginalKey(reader,counter,2,key)));
                verifyLabels(cash,reader,paid);
                assertThrows(IllegalStateException.class,
                        ()->transaction.execute(s->cash.byOriginalKey(reader,counter,2,randomUUID())));
                assertThrows(SecurityException.class,()->transaction.execute(s->cash.byOriginalKey(
                        (r,t,v,k)->{throw new SecurityException();},counter,2,key)));
                for (var changed : List.of(new CounterFreightPayments.Command(obligation,key,amount+1),
                        new CounterFreightPayments.Command(obligation,randomUUID(),amount),
                        new CounterFreightPayments.Command(randomUUID(),key,amount))) {
                    assertEquals("COUNTER_PAYMENT_CONFLICT",assertThrows(IllegalStateException.class,
                            () -> transaction.execute(s->cash.record(issuer,changed))).getMessage());
                }
                assertEquals(1,db.queryForObject("SELECT count(*) FROM finance.freight_transaction",Integer.class));
                assertEquals(2,db.queryForObject("SELECT count(*) FROM finance.freight_entry WHERE receipt_id=? AND amount_vnd=?",
                        Integer.class,paid.receiptId(),amount));
            } finally {
                changeDuty.accept(true);
            }
            assertThrows(SecurityException.class,()->transaction.execute(s->cash.record(issuer,payment)));
            assertEquals("UNPAID",db.queryForObject(
                    "SELECT state FROM finance.pilot_shipping_obligation WHERE id=?",String.class,obligation));
            denied("42501",()->db.update("UPDATE finance.freight_transaction SET amount_vnd=1 WHERE false"));
            denied("42501",()->db.update("DELETE FROM finance.freight_entry WHERE false"));
            denied("42501",()->transaction.executeWithoutResult(s -> {
                db.execute("TRUNCATE finance.freight_entry");
                s.setRollbackOnly();
            }));
        });
    }

    void currentRevision() {
        CounterRevisionPostgresCases.sessionBinding(db,ops,station,version);
        assertEquals(2, db.queryForObject("""
                SELECT count(*) FROM dispatch.operational_site_assignment
                 WHERE site_id=? AND account_id=? AND state='ACTIVE'
                   AND permission IN ('SITE_READ','STATION_INTAKE')
                   AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp()
                """,Integer.class,station,ops.accountId()),"Both J3 grants must already be effective");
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

package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites;
import static org.mockito.Mockito.*;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import com.elogistic.backend.finance.api.CourierCodCollections;
import com.elogistic.backend.finance.internal.infrastructure.JdbcCourierCodCollections;
import com.elogistic.backend.finance.internal.infrastructure.JdbcOriginalCodReceipts;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCodDeliveryAttempts;
import com.elogistic.backend.orders.internal.infrastructure.JdbcOriginalCodDeliveryReads;
import com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection;
import java.util.List;
import java.util.Optional;

import com.elogistic.backend.orders.api.CodDeliveryAttempts.*;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.State;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** H2 transaction and adapter fixtures. V74 callback doubles do not prove a physical delivery. */
public class CourierCodConfirmationTests {
    private final DriverManagerDataSource ds = new DriverManagerDataSource(
            "jdbc:h2:mem:" + randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
    private final JdbcTemplate sql = new JdbcTemplate(ds);
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    private final JdbcCodDeliveryAttempts groups = new JdbcCodDeliveryAttempts(ds, "TEST", () -> true);
    private final UUID catalog = randomUUID(), obligation = randomUUID(), a = new UUID(-1, 1), b = new UUID(1, 1);
    private final Load load = new Load(randomUUID(), randomUUID(), randomUUID(), new Reference(randomUUID(), 2),
            randomUUID(), Map.of(a, 3L, b, 8L));
    private final Map<UUID, UUID> pods = Map.of(a, randomUUID(), b, randomUUID());
    private final Map<UUID, Parcel> items = new HashMap<>();
    private final HashSet<UUID> keys = new HashSet<>();
    private int revokeAfter = 3;
    private boolean replay;

    private final Confirmation scope = new Confirmation() {
        public void requireCurrent(Object resource, String env, Load observed) {
            assertSame(TransactionSynchronizationManager.getResource(ds), resource);
            assertEquals("TEST", env);
            assertEquals(load, observed);
            if (keys.size() >= revokeAfter) throw new SecurityException();
        }
        public Map<UUID, Parcel> requireConfirmed(Object resource, Attempt attempt, UUID id) {
            requireCurrent(resource, "TEST", attempt.load());
            assertEquals(obligation, id);
            assertEquals(pods, attempt.pods());
            return items;
        }
    };

    @BeforeEach void setup() {
        sql.execute("CREATE SCHEMA orders");
        sql.execute("CREATE TABLE orders.pilot_parcel(id UUID PRIMARY KEY, shipment_id UUID)");
        sql.execute("""
            CREATE TABLE orders.terminal_delivery_revision(parcel_id UUID, shipment_id UUID, revision BIGINT,
            observation VARCHAR, source_reference UUID, booking_operation_key UUID, attempt_id UUID,
            event_id UUID, occurred_at TIMESTAMP)
            """);
        sql.execute("""
            CREATE TABLE orders.terminal_delivery_source(reference UUID, revision BIGINT, environment VARCHAR,
            schema_version VARCHAR, policy_reference VARCHAR, policy_version VARCHAR)
            """);
        sql.update("""
            INSERT INTO orders.terminal_delivery_source VALUES(?,1,'TEST','TERMINAL_DELIVERY_SOURCE_1',
            'M4-CURRENT-DELIVERY-FACTS-20261206','1')
            """, catalog);
        sql.execute("""
            CREATE TABLE orders.delivery_attempt(id UUID, event_id UUID, source_position BIGINT, source_schema VARCHAR,
            actor_id UUID, assignment_id UUID, assignment_version BIGINT, release_movement_id UUID, parcel_id UUID,
            shipment_id UUID, accepted_pod_id UUID, result_version BIGINT, outcome VARCHAR, occurred_at TIMESTAMP,
            environment VARCHAR, site_id UUID, custody_version BIGINT, delivered_attested BOOLEAN)
            """);
        sql.execute("""
            CREATE TABLE orders.delivery_pod_evidence(id UUID, reservation_id UUID, server_object_id UUID,
            actor_id UUID, site_id UUID, environment VARCHAR, assignment_id UUID, assignment_version BIGINT,
            release_movement_id UUID, custody_version BIGINT, shipment_id UUID, parcel_id UUID, actual_mime VARCHAR,
            actual_bytes BIGINT, actual_sha256 VARCHAR, screening_status VARCHAR,
            screened_at TIMESTAMP,accepted_at TIMESTAMP,retain_until TIMESTAMP)
            """);
        sql.execute("""
            CREATE TABLE orders.cod_delivery_attempt(id UUID PRIMARY KEY, revision BIGINT, obligation_id UUID UNIQUE,
            shipment_id UUID, environment VARCHAR, site_id UUID, courier_id UUID, assignment_id UUID,
            assignment_version BIGINT, release_movement_id UUID)
            """);
        pods.forEach((parcel, pod) -> {
            sql.update("INSERT INTO orders.pilot_parcel VALUES(?,?)", parcel, load.shipment());
            sql.update("INSERT INTO orders.terminal_delivery_revision(parcel_id,shipment_id,revision,observation) VALUES(?,?,1,'NONE')", parcel, load.shipment());
            sql.update("""
                INSERT INTO orders.delivery_pod_evidence VALUES(?,?,?,?,?,'TEST',?,2,?,?,?,?,
                'image/png',256,?,'CLEAN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + INTERVAL '7' DAY)
                """, pod, pod, randomUUID(), load.courier(), load.site(), load.assignment().assignmentId(),
                    load.movement(), load.custody().get(parcel), load.shipment(), parcel, "a".repeat(64));
            items.put(parcel, fixture(parcel, pod));
        });
        sql.execute("""
            CREATE TABLE orders.delivery_pod_reservation AS
            SELECT *, actual_mime AS declared_mime, actual_bytes AS declared_bytes,
                   actual_sha256 AS declared_sha256 FROM orders.delivery_pod_evidence
            """);
    }

    private Parcel fixture(UUID id, UUID pod) {
        var binding = new Binding(id, load.shipment());
        var pending = mock(Pending.class);
        var release = mock(ReleasedProof.class);
        when(release.courierId()).thenReturn(load.courier());
        when(release.siteId()).thenReturn(load.site());
        when(release.releaseMovementId()).thenReturn(load.movement());
        when(release.currentCustodyVersion()).thenReturn(load.custody().get(id));
        when(pending.detail()).thenAnswer(call -> {
            boolean delivered = sql.queryForObject(
                    "SELECT count(*) FROM orders.terminal_delivery_revision WHERE parcel_id=? AND revision=2",
                    Integer.class, id) == 1;
            return new Detail(load.assignment(), binding, delivered ? 2 : 1,
                    delivered ? State.DELIVERED : State.NONE, pod, delivered ? Instant.now() : null);
        });
        when(pending.complete(any(), eq(pod), eq(true), same(release))).thenAnswer(call -> {
            assertTrue(keys.add(call.getArgument(0)));
            UUID attempt = randomUUID(), event = randomUUID();
            sql.update("""
                INSERT INTO orders.delivery_attempt VALUES(?,?,?,'DELIVERY_COMPLETED_1',?,?,2,?,?,?,?,2,'DELIVERED',
                CURRENT_TIMESTAMP,'TEST',?,?,true)
                """, attempt, event, keys.size(), load.courier(), load.assignment().assignmentId(), load.movement(),
                    id, load.shipment(), pod, load.site(), load.custody().get(id));
            sql.update("""
                INSERT INTO orders.terminal_delivery_revision VALUES(?,?,2,'DELIVERED',?,?,?, ?,CURRENT_TIMESTAMP)
                """, id, load.shipment(), catalog, randomUUID(), attempt, event);
            return new Receipt(randomUUID(), id, 2, replay, Instant.now());
        });
        return new Parcel(pending, release);
    }

    private Attempt preview() { return tx.execute(s -> groups.preview(scope, load)); }
    private void complete(Attempt attempt) { tx.executeWithoutResult(s -> groups.complete(scope, attempt, obligation)); }
    private void unchanged() {
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM orders.cod_delivery_attempt", Integer.class));
        assertEquals(0, sql.queryForObject(
                "SELECT count(*) FROM orders.terminal_delivery_revision WHERE revision=2", Integer.class));
    }

    private final class Native implements CourierSites.CodStations, CourierDeliveryCompletionCommands.Access {
        boolean active = true;
        public UUID accountId() { return load.courier(); }
        public UUID sessionId() { return session; }
        public long securityVersion() { return 1; }
        public UUID requestId() { return request; }
        public String environment() { return "TEST"; }
        public void requireCurrent(Object bound) {
            if (!active || bound == null || bound != TransactionSynchronizationManager.getResource(ds))
                throw new SecurityException();
        }
        public <T> T withStation(LinehaulPlanning.CourierAccess access, UUID station, CourierSites.CodOperation op,
                java.util.function.Function<CourierSites.CodStation, T> work) {
            assertSame(this, access);
            assertEquals(load.site(), station);
            assertEquals(CourierSites.CodOperation.CONFIRM, op);
            return work.apply((bound, env, actor, actual, operation) -> {
                requireCurrent(bound);
                assertEquals(environment(), env);
                assertEquals(accountId(), actor);
                assertEquals(station, actual);
                assertEquals(op, operation);
                if (keys.size() >= revokeAfter) throw new SecurityException();
            });
        }
    }

    private final UUID request = randomUUID(), session = randomUUID(), key = randomUUID();
    private final Native admission = new Native();
    private final CourierCodRecovery recovery = new CourierCodRecovery(admission,
            new JdbcOriginalCodReceipts(ds, "TEST"), new JdbcOriginalCodDeliveryReads(ds, "TEST", () -> true));

    private void setupFinance() {
        String type = "com.elogistic.backend.finance.internal.infrastructure.JdbcCourierCodCollectionsTests";
        sql.execute("CREATE ALIAS pg_catalog.hashtextextended FOR \"" + type + ".fixtureHash\"");
        sql.execute("CREATE ALIAS pg_catalog.pg_advisory_xact_lock FOR \"" + type + ".fixtureLock\"");
        sql.execute("CREATE SCHEMA finance");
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
        sql.update("INSERT INTO finance.cod_obligation VALUES (?,?,?,?,?,?,?,?,?,?)", obligation, 1, load.shipment(),
                booking.organization(), booking.quote(), booking.operation(), "TEST", booking.selection().policyVersion(),
                booking.selection().amountVnd(), "VND");
    }

    private final PendingCodBookings.Booking booking = new PendingCodBookings.Booking(load.shipment(),
            randomUUID(), randomUUID(), randomUUID(), new CodSelection(650000, "VND", "BUSINESS_COD_CASH_V1",
            "TEST", Instant.EPOCH, Instant.parse("2100-01-01T00:00:00Z")), List.of(a, b));

    private CourierCodCollections.Recorded submit(Attempt preview, long cash) {
        var released = new HashMap<Binding, CourierCodDelivery.Parcel>();
        items.forEach((id, item) -> released.put(new Binding(id, load.shipment()),
                new CourierCodDelivery.Parcel(item.pending(), item.release())));
        var now = Instant.now();
        var assignment = new DeliveryAssignments.Assignment(load.assignment().assignmentId(), load.site(),
                load.courier(), load.assignment().assignmentVersion(), DeliveryAssignments.State.ASSIGNED,
                released.keySet().stream().map(binding -> new DeliveryAssignments.Item(binding,
                        load.custody().get(binding.parcelId()) - 1)).toList(), now, now);
        var view = new DeliveryAssignments.View() {
            public DeliveryAssignments.Assignment assignment() { return assignment; }
            public void requireCurrent(Object resource) { admission.requireCurrent(resource); }
            public void requireAssigned(Binding binding) { assertTrue(released.containsKey(binding)); }
        };
        var flow = new CourierCodConfirmation(recovery, (access, env, id, ids) -> {
            access.requireReleased(TransactionSynchronizationManager.getResource(ds), env, id, ids);
            return Optional.of(booking);
        }, groups, new JdbcCourierCodCollections(ds, "TEST"));
        return tx.execute(s -> flow.confirm(TransactionSynchronizationManager.getResource(ds), admission,
                load.shipment(), view, released, new CourierCodCollections.Submission() {
                    public UUID key() { return key; }
                    public CourierCodCollections.Reference obligation() {
                        return new CourierCodCollections.Reference(obligation, 1);
                    }
                    public CourierCodCollections.Confirmation bind(CourierCodCollections.Terms terms,
                            CourierCodCollections.Delivery delivery, CourierCodCollections.Evidence accepted) {
                        assertEquals(preview.id(), accepted.attempt().id());
                        var amount = new CourierCodCollections.Money(cash, "VND");
                        return new CourierCodCollections.Confirmation(key, terms, delivery,
                                new CourierCodCollections.CashAcknowledgement(amount, true), accepted);
                    }
                }));
    }

    @Test void financeReadsBackBothOrdersOutcomesAndRecoversWithoutNewDelivery() {
        setupFinance();
        var saved = submit(preview(), 650000);
        assertEquals(key, saved.original().key());
        assertEquals(2, keys.size());
        assertEquals(2, sql.queryForObject("SELECT count(*) FROM finance.cod_collection_item", Integer.class));
        items.clear();
        assertEquals(saved, tx.execute(s -> recovery.recover(admission, load.site(), key)));
        admission.active = false;
        assertThrows(SecurityException.class, () -> tx.execute(s -> recovery.recover(admission, load.site(), key)));
    }

    @Test void financeUnderpaymentStopsBeforeFirstParcelAndRevocationRollsBackBothDomains() {
        setupFinance();
        var observed = preview();
        assertThrows(IllegalStateException.class, () -> submit(observed, 649999));
        assertTrue(keys.isEmpty());
        revokeAfter = 1;
        assertThrows(SecurityException.class, () -> submit(observed, 650000));
        assertEquals(1, keys.size());
        unchanged();
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM finance.cod_collection", Integer.class));
    }

    @Test void rejectedSecondFinanceAssociationUndoesAllOrdersCompletions() {
        setupFinance();
        sql.execute("ALTER TABLE finance.cod_collection_item ADD CONSTRAINT fail_second CHECK (parcel_id <> '" + b + "')");
        var observed = preview();
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> submit(observed, 650000));
        assertEquals(2, keys.size());
        unchanged();
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM finance.cod_collection", Integer.class));
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM finance.cod_collection_item", Integer.class));
    }

    @Test void stablePreviewHasNoEffectsAndGroupsTwoDistinctV74Completions() {
        var started = preview();
        assertEquals(started, preview());
        assertEquals(pods, started.pods());
        assertEquals(8, started.id().version());
        unchanged();
        complete(started);
        assertEquals(2, keys.size());
        assertEquals(started.id(), sql.queryForObject("""
            SELECT id FROM orders.cod_delivery_attempt WHERE obligation_id=? AND shipment_id=?
                AND courier_id=? AND site_id=? AND assignment_id=? AND assignment_version=2
                AND release_movement_id=? AND environment='TEST' AND revision=1
            """, UUID.class, obligation, load.shipment(), load.courier(), load.site(),
                load.assignment().assignmentId(), load.movement()));
        assertThrows(Unavailable.class, this::preview);
        assertThrows(Unavailable.class, () -> complete(started));
        assertEquals(2, keys.size());
    }

    @Test void missingOrExpiredOrRejectedOrMismatchedProofCannotShrinkLoad() {
        var saved = preview();
        for (String mutation : java.util.List.of("screening_status='REJECTED'", "retain_until=CURRENT_TIMESTAMP",
                "actual_bytes=255", "custody_version=7", "assignment_version=3", "actor_id=NULL",
                "release_movement_id=NULL", "shipment_id=NULL", "reservation_id=NULL", "environment='LOCAL'")) {
            assertThrows(Unavailable.class, () -> tx.executeWithoutResult(s -> {
                sql.update("UPDATE orders.delivery_pod_evidence SET " + mutation + " WHERE parcel_id=?", a);
                groups.preview(scope, load);
            }), mutation);
        }
        sql.update("DELETE FROM orders.delivery_pod_evidence WHERE parcel_id=?", b);
        assertThrows(Unavailable.class, () -> complete(saved));
        unchanged();
    }

    @Test void unboundReadOnlyDisabledOrStaleAttemptIsRejectedBeforeMutation() {
        assertThrows(Unavailable.class, () -> groups.preview(scope, load));
        var disabled = new JdbcCodDeliveryAttempts(ds, "TEST", () -> false);
        assertThrows(Unavailable.class, () -> tx.execute(s -> disabled.preview(scope, load)));
        var expected = preview();
        assertThrows(Unavailable.class, () -> complete(new Attempt(randomUUID(), load, pods)));
        tx.setReadOnly(true);
        assertThrows(Unavailable.class, () -> complete(expected));
        assertTrue(keys.isEmpty());
        unchanged();
    }

    @Test void verifiesEveryParcelBeforeFirstWrite() {
        var expected = preview();
        when(items.get(b).release().siteId()).thenReturn(randomUUID());
        assertThrows(Unavailable.class, () -> complete(expected));
        items.remove(b);
        assertThrows(Unavailable.class, () -> complete(expected));
        assertTrue(keys.isEmpty());
        unchanged();
    }

    @Test void lostAuthorityDuringSecondItemRollsBackEarlierDelivery() {
        revokeAfter = 1;
        var expected = preview();
        assertThrows(SecurityException.class, () -> complete(expected));
        assertEquals(1, keys.size());
        unchanged();
    }

    @Test void replayedIndividualOperationCannotCreateFreshGroup() {
        replay = true;
        var expected = preview();
        assertThrows(Unavailable.class, () -> complete(expected));
        unchanged();
    }

    @Test void lateFinanceFailureRollsBackCompletedGroupAndParcels() {
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            groups.complete(scope, groups.preview(scope, load), obligation);
            assertEquals(1, sql.queryForObject("SELECT count(*) FROM orders.cod_delivery_attempt", Integer.class));
            throw new SecurityException();
        }));
        unchanged();
    }

    @Test void originalReceiptLookupBindsStationLoadAndPolicyThroughCommit() {
        setupFinance();
        var saved = submit(preview(), 650000);
        var assignments = mock(DeliveryAssignments.class);
        var view = mock(DeliveryAssignments.View.class);
        var id = load.assignment().assignmentId();
        var selected = new DeliveryAssignments.Assignment(id, load.site(), load.courier(),
                load.assignment().assignmentVersion(), DeliveryAssignments.State.ASSIGNED,
                load.custody().entrySet().stream().map(entry -> new DeliveryAssignments.Item(
                        new Binding(entry.getKey(), load.shipment()), entry.getValue() - 1)).toList(),
                Instant.EPOCH, Instant.EPOCH);
        when(view.assignment()).thenReturn(selected);
        doAnswer(call -> call.<java.util.function.Function<DeliveryAssignments.View, CourierCodCollections.Result>>
                getArgument(2).apply(view)).when(assignments).courierDetail(same(admission), eq(id), any());
        boolean[] live = {true};
        var lookup = new CourierCodReceiptLookup(assignments, recovery, () -> {
            if (!live[0]) throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        });
        assertEquals(saved, tx.execute(s -> lookup.find(admission, id, key)));
        verify(view).requireAssigned(new Binding(a, load.shipment()));
        verify(view).requireAssigned(new Binding(b, load.shipment()));
        assertEquals(CourierCodCollections.Unavailable.SOURCE_UNAVAILABLE,
                tx.execute(s -> lookup.find(admission, id, randomUUID())));
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            assertEquals(saved, lookup.find(admission, id, key));
            live[0] = false;
        }));
        live[0] = true;
        when(view.assignment()).thenReturn(new DeliveryAssignments.Assignment(id, load.site(), load.courier(),
                selected.version(), selected.state(), List.of(selected.items().getFirst()), Instant.EPOCH, Instant.EPOCH));
        assertThrows(SecurityException.class, () -> tx.execute(s -> lookup.find(admission, id, key)));
        verify(assignments, times(4)).courierDetail(same(admission), eq(id), any());
        verifyNoMoreInteractions(assignments);
        assertEquals(1, sql.queryForObject("SELECT count(*) FROM finance.cod_collection", Integer.class));
    }
}

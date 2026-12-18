package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationHandbackInbox;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Reattempt;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.dispatch.internal.application.StationHandbackScans;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Receipt;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackCommands.Evidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.StationHistory;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

/** Each invocation requires a fresh TEST identity transaction and live Station admission. */
public final class StationHandbackCommandPostgresCases {
    private StationHandbackCommandPostgresCases() {}

    @FunctionalInterface public interface Transactions {
        Object execute(Work work);
    }
    @FunctionalInterface public interface Work {
        Object apply(Object resource, OpsAccess actor, StationReceivingScope scope);
    }
    public record Result(List<Scan> scans, StationHandbackReceiptPostgresCases.Recorded saved) {
        @Override public String toString() { return "HandbackTestResult[redacted]"; }
    }

    public static <T extends FailedDeliveryReads & HandbackRequestReads & StationHistory> Result verify(
            DataSource data, Transactions calls, T orders, UUID clerk, Designation original,
            Committed courier, List<Label> labels, Map<Binding,Reattempt> retries) {
        return verify(data, calls, orders, clerk, original, courier, labels, retries, parcel -> {}, () -> {});
    }

    /** Test observations run outside both transactions. No browser action can release custody. */
    public static <T extends FailedDeliveryReads & HandbackRequestReads & StationHistory> Result verify(
            DataSource data, Transactions calls, T orders, UUID clerk, Designation original,
            Committed courier, List<Label> labels, Map<Binding,Reattempt> retries,
            java.util.function.Consumer<UUID> afterFirstScan, Runnable afterReceipt) {
        var enabled = new AtomicBoolean(true);
        var service = new JdbcStationHandbackCommands(data, enabled::get, orders);
        var assignmentEnabled = new AtomicBoolean(true);
        var releaseEnabled = new AtomicBoolean(true);
        var assignments = new JdbcDeliveryAssignments(data, "TEST", assignmentEnabled::get);
        var releases = new JdbcStationDeliveryRelease(data, "TEST", releaseEnabled::get);
        var history = new JdbcStationHandbackRecovery(data, enabled::get);
        var inbox = new JdbcStationHandbackQueue(data, enabled::get, orders);
        var target = new Target(original.station().id(), original.station().version(), clerk,
                original.request(), courier.confirmed().id());
        var jdbc = new JdbcTemplate(data);
        assertEquals(2, labels.size());
        class Steps {
            JsonNode queue(String mode, Map<String, Object> input) {
                return (JsonNode) calls.execute((tx, actor, scope) -> {
                    actor.requireCurrent(tx);
                    scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, actor.accountId(),
                            target.station(), target.stationVersion());
                    var json = JsonMapper.builder().build();
                    var reply = jdbc.queryForObject("""
                            SELECT dispatch.station_handback_read(?,?,?,'TEST',?,?,?::jsonb)::text
                            """, String.class, actor.accountId(), actor.sessionId(), actor.securityVersion(),
                            target.station(), mode, json.writeValueAsString(input));
                    actor.requireCurrent(tx);
                    return json.readTree(reply);
                });
            }
            Map<String, Object> originalProof(Binding parcel, Reattempt retry) {
                var item = original.items().stream().filter(i -> i.release().binding().equals(parcel))
                        .findFirst().orElseThrow();
                var first = retry.link().approvalEvidence().failure();
                var approval = ((FailedDeliveryReads.Decision) first.disposition()).reference();
                var release = first.release();
                var input = new java.util.HashMap<String, Object>();
                input.put("confirmation", target.confirmationId());
                input.put("stationVersion", target.stationVersion());
                input.put("parcel", parcel.parcelId());
                input.put("shipment", parcel.shipmentId());
                input.put("movement", release.movementId());
                input.put("custodyVersion", release.custodyVersion());
                input.put("original", release.assignment().id());
                input.put("version", release.assignment().version());
                input.put("successor", item.release().assignment().id());
                input.put("successorVersion", item.release().assignment().version());
                input.put("source", first.source().history().id());
                input.put("firstAttempt", first.attempt().id());
                input.put("approval", approval.id());
                input.put("revision", approval.version());
                input.put("secondAttempt", item.attempt().id());
                return input;
            }
            void verifyOriginal(Binding parcel, Reattempt retry) {
                var input = originalProof(parcel, retry);
                var result = queue("STATION_ORIGINAL_PROOF", input);
                assertTrue(result.isBoolean() && result.asBoolean());
                for (var field : List.of("parcel", "movement", "approval", "secondAttempt", "operationKey")) {
                    var forged = new java.util.HashMap<>(input);
                    forged.put(field, UUID.randomUUID());
                    var denied = queue("STATION_ORIGINAL_PROOF", forged);
                    assertTrue(denied.isBoolean() && !denied.asBoolean());
                }
            }
            void pending(int expected) {
                var page = (StationHandbackInbox.Page) calls.execute((tx, actor, scope) ->
                        inbox.pending(tx, actor, scope, target.station(), null, 20));
                assertEquals(expected, page.items().size());
                assertEquals(target.stationVersion(), page.stationVersion());
                assertNull(page.next());
                if (expected > 0) {
                    var first = page.items().getFirst();
                    assertEquals(target.confirmationId(), first.confirmation());
                    assertEquals(original.shipmentId(), first.shipment());
                    assertEquals(2, first.count());
                }
                var result = queue("STATION_PENDING", Map.of("limit", 20));
                assertEquals(3, result.size());
                assertEquals(target.stationVersion(), result.get("stationVersion").asLong());
                assertTrue(result.get("next").isNull());
                assertEquals(expected, result.get("items").size());
                if (expected > 0) {
                    var row = result.get("items").get(0);
                    assertEquals(6, row.size());
                    assertEquals(target.confirmationId().toString(), row.get("confirmation").asString());
                    assertEquals(target.request().id().toString(), row.get("request").asString());
                    assertEquals(target.request().version(), row.get("requestVersion").asLong());
                    assertEquals(original.shipmentId().toString(), row.get("shipment").asString());
                    assertEquals(2, row.get("count").asInt());
                    assertTrue(row.get("confirmedAt").isString());
                }
            }
            void detail(List<Scan> committed) {
                var view = (StationHandbackInbox.Detail) calls.execute((tx, actor, scope) ->
                        inbox.detail(tx, actor, scope, target.station(), target.confirmationId()));
                assertEquals(target.stationVersion(), view.stationVersion());
                assertEquals(original.shipmentId(), view.summary().shipment());
                assertEquals(2, view.parcels().size());
                assertEquals(committed.stream().map(Scan::id).sorted().toList(), view.parcels().stream()
                        .map(StationHandbackInbox.Parcel::scan).filter(java.util.Objects::nonNull).sorted().toList());
                var rows = queue("STATION_DETAIL", Map.of("confirmation", target.confirmationId())).get("items");
                assertEquals(1, rows.size());
                assertEquals(7, rows.get(0).size());
                var items = rows.get(0).get("parcels");
                assertEquals(2, items.size());
                var remaining = new java.util.HashSet<>(labels.stream().map(Label::parcelId).toList());
                for (var item : items) {
                    assertEquals(3, item.size());
                    UUID id = UUID.fromString(item.get("parcel").asString());
                    assertTrue(remaining.remove(id));
                    var saved = committed.stream().filter(scan -> scan.binding().parcelId().equals(id)).findFirst();
                    if (saved.isPresent()) {
                        assertEquals(saved.get().id().toString(), item.get("scan").asString());
                        assertTrue(item.get("scannedAt").isString());
                    } else {
                        assertTrue(item.get("scan").isNull());
                        assertTrue(item.get("scannedAt").isNull());
                    }
                }
                assertTrue(remaining.isEmpty());
            }
            Scan scan(UUID key, Label parcel, String value) {
                var expected = new Binding(parcel.parcelId(), parcel.shipmentId());
                var saved = (Scan) calls.execute((tx, actor, scope) -> service.scanPending(tx, actor, scope,
                        target.station(), target.stationVersion(), target.confirmationId(), key, expected, value,
                        assignments, releases));
                assertEquals(expected, saved.binding());
                assertEquals(target.clerk(), saved.clerkId());
                return saved;
            }
            Scan recover(UUID key, Scan saved) {
                return (Scan) calls.execute((tx, actor, scope) -> history.recoverScan(tx, actor, scope, target,
                        key, saved.binding(), saved.labelSha256(), original, courier));
            }
            Receipt confirm(UUID key, List<Scan> scans, boolean consent, boolean withdraw) {
                var ids = scans.stream().map(Scan::id).toList().reversed();
                return (Receipt) calls.execute((tx, actor, scope) -> {
                    var receipt = service.confirm(tx, actor, scope, target, key,
                            new Evidence(original, courier, scans, retries), ids, consent);
                    if (withdraw) enabled.set(false);
                    return receipt;
                });
            }
            Receipt confirmPending(UUID key, UUID shipment, List<UUID> scanIds, boolean consent, boolean withdraw) {
                return (Receipt) calls.execute((tx, actor, scope) -> {
                    var receipt = service.confirmPending(tx, actor, scope, target.station(), target.stationVersion(),
                            target.confirmationId(), shipment, key, scanIds, consent, assignments, releases);
                    if (withdraw) enabled.set(false);
                    return receipt;
                });
            }
            void courierStillHoldsBoth() {
                assertEquals(2, jdbc.queryForObject("""
                        SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?
                          AND current_holder_kind='COURIER' AND current_courier_id=?
                        """, Integer.class, original.shipmentId(), original.courierId()));
            }
        }
        var steps = new Steps();
        steps.pending(1);
        retries.forEach(steps::verifyOriginal);
        steps.detail(List.of());
        assertThrows(DataAccessException.class, () -> steps.queue("STATION_PENDING", Map.of("limit", 21)));
        assertThrows(DataAccessException.class, () -> steps.queue("STATION_PENDING",
                Map.of("limit", 1, "after", target.confirmationId(), "stationVersion", target.stationVersion() + 1)));
        assertEquals(0, steps.queue("STATION_PENDING", Map.of("limit", 1, "after", target.confirmationId(),
                "stationVersion", target.stationVersion())).get("items").size());
        assertThrows(DataAccessException.class, () -> steps.queue("STATION_DETAIL",
                Map.of("confirmation", target.confirmationId(), "clerk", clerk)));
        assertThrows(DataAccessException.class, () -> steps.queue("STATION_DETAIL",
                Map.of("confirmation", UUID.randomUUID())));
        var fetched = new AtomicBoolean();
        try {
            assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) -> {
                var page = inbox.pending(tx, actor, scope, target.station(), null, 20);
                assertEquals(1, page.items().size());
                fetched.set(true);
                enabled.set(false);
                return page;
            }));
        } finally { enabled.set(true); }
        assertTrue(fetched.get());
        assertThrows(IllegalArgumentException.class, () -> calls.execute((tx, actor, scope) ->
                inbox.pending(tx, actor, scope, target.station(), null, 21)));
        var one = labels.getFirst();
        var two = labels.getLast();
        var key = UUID.randomUUID();
        var scanKey = UUID.randomUUID();
        assertThrows(DataAccessException.class, () -> steps.scan(scanKey, one, two.barcode()));
        var binding = new Binding(one.parcelId(), one.shipmentId());
        var digest = StationHandbackScans.digest(one.barcode());
        class PendingLookup {
            Object read(UUID operation, Binding selected, String label) {
                return calls.execute((tx, actor, scope) -> inbox.recoverPendingScan(tx, actor, scope,
                        target.station(), target.stationVersion(), target.confirmationId(), selected, operation, label));
            }
        }
        var pending = new PendingLookup();
        assertThrows(IllegalStateException.class, () -> pending.read(scanKey, binding, one.barcode()));
        // The NEW key is safe to submit only through the explicit command. Lookup must never create a scan.
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) ->
                history.recoverScan(tx, actor, scope, target, scanKey, binding, digest, original, courier)));
        var scanReturned = new AtomicBoolean();
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) -> {
            service.scan(tx, actor, scope, target, scanKey, new Evidence(original, courier, List.of(), retries),
                    binding, one.barcode());
            scanReturned.set(true);
            return history.recoverScan(tx, actor, scope, target, scanKey, binding, digest, original, courier);
        }));
        assertTrue(scanReturned.get());
        steps.detail(List.of());
        steps.courierStillHoldsBoth();
        if (!retries.isEmpty()) {
            var denied = assertThrows(com.elogistic.backend.dispatch.api.StationDeliveryRelease.Failure.class,
                    () -> calls.execute((tx, actor, scope) -> service.scanPending(tx, actor, scope,
                            target.station(), target.stationVersion(), target.confirmationId(), scanKey,
                            binding, one.barcode(), assignments, new JdbcStationDeliveryRelease(data, "TEST", () -> false))));
            assertEquals(com.elogistic.backend.dispatch.api.StationDeliveryRelease.Code.RELEASE_UNAVAILABLE, denied.code());
            var lostAssignment = assertThrows(com.elogistic.backend.dispatch.api.DeliveryAssignments.Failure.class,
                    () -> calls.execute((tx, actor, scope) -> {
                        var scan = service.scanPending(tx, actor, scope, target.station(), target.stationVersion(),
                                target.confirmationId(), scanKey, binding, one.barcode(), assignments, releases);
                        assignmentEnabled.set(false);
                        return scan;
                    }));
            assertFalse(assignmentEnabled.get());
            assertEquals(com.elogistic.backend.dispatch.api.DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE, lostAssignment.code());
            assignmentEnabled.set(true);
            steps.detail(List.of());
            steps.courierStillHoldsBoth();
            var lostRelease = assertThrows(com.elogistic.backend.dispatch.api.StationDeliveryRelease.Failure.class,
                    () -> calls.execute((tx, actor, scope) -> {
                        var scan = service.scanPending(tx, actor, scope, target.station(), target.stationVersion(),
                                target.confirmationId(), scanKey, binding, one.barcode(), assignments, releases);
                        releaseEnabled.set(false);
                        return scan;
                    }));
            assertFalse(releaseEnabled.get());
            assertEquals(com.elogistic.backend.dispatch.api.StationDeliveryRelease.Code.RELEASE_UNAVAILABLE, lostRelease.code());
            releaseEnabled.set(true);
            steps.detail(List.of());
            steps.courierStillHoldsBoth();
            steps.detail(List.of());
        }
        var returned = new AtomicBoolean();
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) -> {
            var scan = service.scanPending(tx, actor, scope, target.station(), target.stationVersion(),
                    target.confirmationId(), scanKey, binding, one.barcode(), assignments, releases);
            returned.set(true);
            enabled.set(false);
            return scan;
        }));
        assertTrue(returned.get());
        enabled.set(true);
        steps.detail(List.of());
        steps.courierStillHoldsBoth();
        var first = steps.scan(scanKey, one, one.barcode());
        steps.detail(List.of(first));
        assertThrows(com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged.class,
                () -> calls.execute((tx, actor, scope) -> inbox.recoverPendingScan(tx, actor, scope,
                        target.station(), target.stationVersion() + 1, target.confirmationId(), binding, scanKey, one.barcode())));
        assertThrows(DataAccessException.class, () -> calls.execute((tx, actor, scope) ->
                inbox.recoverPendingScan(tx, actor, scope, target.station(), target.stationVersion(),
                        UUID.randomUUID(), binding, scanKey, one.barcode())));
        assertEquals(first.id(), pending.read(scanKey, binding, one.barcode()));
        assertThrows(DataAccessException.class, () -> pending.read(UUID.randomUUID(), binding, one.barcode()));
        assertThrows(DataAccessException.class, () -> pending.read(scanKey, binding, two.barcode()));
        assertThrows(IllegalStateException.class, () -> pending.read(scanKey,
                new Binding(two.parcelId(), two.shipmentId()), two.barcode()));
        assertThrows(IllegalStateException.class, () -> pending.read(scanKey,
                new Binding(one.parcelId(), UUID.randomUUID()), one.barcode()));
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) -> {
            var saved = inbox.recoverPendingScan(tx, actor, scope, target.station(), target.stationVersion(),
                    target.confirmationId(), binding, scanKey, one.barcode());
            assertEquals(first.id(), saved);
            enabled.set(false);
            return saved;
        }));
        assertFalse(enabled.get());
        enabled.set(true);
        steps.detail(List.of(first));
        afterFirstScan.accept(first.binding().parcelId());
        assertThrows(DataAccessException.class, () -> steps.recover(UUID.randomUUID(), first));
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) -> {
            var stored = history.recoverScan(tx, actor, scope, target, scanKey, binding, digest, original, courier);
            enabled.set(false);
            return stored;
        }));
        assertFalse(enabled.get());
        enabled.set(true);
        assertEquals(first, steps.recover(scanKey, first));
        assertEquals(first, steps.scan(scanKey, one, one.barcode()));
        assertThrows(DataAccessException.class, () -> steps.confirm(key, List.of(first), true, false));
        var second = steps.scan(UUID.randomUUID(), two, two.barcode());
        steps.detail(List.of(first, second));
        var scans = List.of(first, second);
        assertThrows(DataAccessException.class, () -> steps.recover(scanKey, second));
        assertThrows(IllegalStateException.class, () -> steps.confirm(key, scans, false, false));
        steps.courierStillHoldsBoth();
        assertThrows(IllegalStateException.class, () -> steps.confirm(key, scans, true, true));
        assertFalse(enabled.get());
        enabled.set(true);
        steps.courierStillHoldsBoth();
        // After rollback a lost confirmation must remain unavailable, even with the complete original set.
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) ->
                history.recover(tx, actor, scope, target, key, scans.stream().map(Scan::id).toList(),
                        original, courier, scans)));
        steps.courierStillHoldsBoth();
        var ids = scans.stream().map(Scan::id).toList();
        var shipment = original.shipmentId();
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) ->
                history.lookup(tx, actor, scope, target, key, shipment, ids, (access, k, record) -> {
                    throw new AssertionError("UNUSED key cannot issue a Station history proof");
                })));
        // A provisional receipt is available to the writer for its internal checks only.
        var confirmationReturned = new AtomicBoolean();
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) -> {
            service.confirm(tx, actor, scope, target, key, new Evidence(original, courier, scans, retries), ids, true);
            confirmationReturned.set(true);
            return history.recover(tx, actor, scope, target, key, ids, original, courier, scans);
        }));
        assertTrue(confirmationReturned.get());
        steps.courierStillHoldsBoth();
        confirmationReturned.set(false);
        var failure = assertThrows(DataAccessException.class, () -> calls.execute((tx, actor, scope) -> {
            service.confirm(tx, actor, scope, target, key, new Evidence(original, courier, scans, retries), ids, true);
            confirmationReturned.set(true);
            return history.lookup(tx, actor, scope, target, key, shipment, ids, (access, k, record) -> {
                throw new AssertionError("A provisional receipt cannot issue a history proof");
            });
        }));
        assertTrue(confirmationReturned.get());
        assertTrue(failure.getMostSpecificCause().getMessage().contains("HANDBACK_COMMITTED_RECEIPT_REQUIRED"));
        steps.courierStillHoldsBoth();
        steps.pending(1);
        assertThrows(IllegalStateException.class, () -> steps.confirmPending(key, shipment, ids, false, false));
        assertThrows(IllegalStateException.class, () -> steps.confirmPending(key, UUID.randomUUID(), ids, true, false));
        assertThrows(IllegalStateException.class, () -> steps.confirmPending(key, shipment, List.of(first.id()), true, false));
        assertThrows(IllegalStateException.class, () -> steps.confirmPending(key, shipment,
                List.of(first.id(), first.id()), true, false));
        assertThrows(IllegalStateException.class, () -> steps.confirmPending(key, shipment,
                List.of(first.id(), UUID.randomUUID()), true, false));
        assertThrows(IllegalStateException.class, () -> steps.confirmPending(key, shipment, ids, true, true));
        assertFalse(enabled.get());
        enabled.set(true);
        steps.courierStillHoldsBoth();
        steps.pending(1);
        var receipt = steps.confirmPending(key, shipment, ids.reversed(), true, false);
        steps.pending(0);
        retries.forEach((parcel, retry) -> assertThrows(DataAccessException.class,
                () -> steps.queue("STATION_ORIGINAL_PROOF", steps.originalProof(parcel, retry))));
        afterReceipt.run();
        assertThrows(DataAccessException.class, () -> pending.read(scanKey, binding, one.barcode()));
        assertThrows(DataAccessException.class, () -> steps.detail(scans));
        verifyLookup(data, calls, orders, target, key, shipment, ids, receipt);
        assertEquals(receipt, steps.confirm(key, scans.reversed(), true, false));
        assertEquals(first, steps.recover(scanKey, first));
        assertThrows(DataAccessException.class, () -> steps.confirm(UUID.randomUUID(), scans, true, false));
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM dispatch.pilot_custody h JOIN dispatch.carrier_site s ON s.code=h.current_site_code
                 WHERE h.shipment_id=? AND h.current_holder_kind='SITE' AND h.current_courier_id IS NULL
                   AND s.id=? AND h.current_movement_id=?
                """, Integer.class, original.shipmentId(), target.station(), receipt.movementId()));
        return new Result(scans, new StationHandbackReceiptPostgresCases.Recorded(key, receipt.id(), receipt.movementId()));
    }

    private static void verifyLookup(DataSource data, Transactions calls, StationHistory orders,
                                     Target target, UUID key, UUID shipment, List<UUID> ids, Receipt expected) {
        var enabled = new AtomicBoolean(true);
        var jdbc = new JdbcTemplate(data);
        assertEquals(Boolean.FALSE, jdbc.queryForObject("""
                SELECT has_function_privilege(current_user,
                    'dispatch.handback_before_station_history_read(uuid,uuid,bigint,text,uuid,text,jsonb)','EXECUTE')
                """, Boolean.class));
        assertThrows(DataAccessException.class, () -> calls.execute((tx, actor, scope) ->
                jdbc.queryForObject("""
                        SELECT dispatch.station_handback_read(?,?,?,'TEST',?,'STATION_RECEIPT',
                            '{"stored":false}'::jsonb)::text
                        """, String.class, actor.accountId(), actor.sessionId(), actor.securityVersion(), target.station())));
        var reader = new JdbcStationHandbackRecovery(data, enabled::get);
        var expired = new AtomicReference<Runnable>();
        Work read = (tx, actor, scope) -> {
            var saved = reader.lookup(tx, actor, scope, target, key, shipment, ids.reversed(), (access, k, record) -> {
                assertEquals(key, k);
                assertEquals(shipment, record.shipmentId());
                assertEquals(2, record.parcelIds().size());
                assertThrows(IllegalStateException.class, () -> access.requireRecorded(new Object(), k, record));
                assertThrows(IllegalStateException.class, () -> access.requireRecorded(tx, UUID.randomUUID(), record));
                var other = new HandbackRequestReads.StationRecord(record.request(), record.station(),
                        record.shipmentId(), List.of(record.parcelIds().getFirst()));
                assertThrows(IllegalStateException.class, () -> access.requireRecorded(tx, k, other));
                expired.set(() -> access.requireRecorded(tx, k, record));
                return orders.originalStation(access, k, record);
            });
            assertThrows(IllegalStateException.class, expired.get()::run);
            return saved;
        };
        var saved = (JdbcStationHandbackRecovery.Acknowledged) calls.execute(read);
        assertEquals(expected.id(), saved.id());
        assertEquals(expected.movementId(), saved.movementId());
        assertEquals(expected.confirmedAt(), saved.confirmedAt());
        assertEquals(ids.size(), saved.count());
        assertEquals(Boolean.FALSE, jdbc.queryForObject("""
                SELECT has_function_privilege(current_user,
                    'dispatch.handback_before_station_locator(uuid,uuid,bigint,text,uuid,text,jsonb)','EXECUTE')
                """, Boolean.class));
        class Lookup {
            Object recorded(long version, UUID confirmation, UUID operation, UUID load, List<UUID> scans) {
                return calls.execute((tx, actor, scope) -> reader.lookupRecorded(tx, actor, scope,
                        target.station(), version, confirmation, operation, load, scans, orders));
            }
        }
        var locator = new Lookup();
        long version = target.stationVersion();
        var confirmation = target.confirmationId();
        assertEquals(saved, locator.recorded(version, confirmation, key, shipment, ids.reversed()));
        assertThrows(DataAccessException.class, () -> locator.recorded(version + 1, confirmation, key, shipment, ids));
        assertThrows(DataAccessException.class, () -> locator.recorded(version, UUID.randomUUID(), key, shipment, ids));
        assertThrows(DataAccessException.class, () -> locator.recorded(version, confirmation, UUID.randomUUID(), shipment, ids));
        assertThrows(DataAccessException.class, () -> locator.recorded(version, confirmation, key, UUID.randomUUID(), ids));
        assertThrows(DataAccessException.class, () -> locator.recorded(version, confirmation, key, shipment, List.of(ids.getFirst())));
        assertThrows(DataAccessException.class, () -> locator.recorded(version, confirmation, key, shipment,
                List.of(ids.getFirst(), ids.getFirst())));
        assertThrows(DataAccessException.class, () -> calls.execute((tx, actor, scope) ->
                reader.lookup(tx, actor, scope, target, UUID.randomUUID(), shipment, ids, orders)));
        assertThrows(DataAccessException.class, () -> calls.execute((tx, actor, scope) ->
                reader.lookup(tx, actor, scope, target, key, UUID.randomUUID(), ids, orders)));
        assertThrows(DataAccessException.class, () -> calls.execute((tx, actor, scope) ->
                reader.lookup(tx, actor, scope, target, key, shipment, List.of(ids.getFirst()), orders)));
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) ->
                reader.lookup(tx, actor, scope, target, key, shipment, List.of(ids.getFirst(), ids.getFirst()), orders)));
        assertThrows(DataAccessException.class, () -> calls.execute((tx, actor, scope) ->
                reader.lookup(tx, actor, scope, target, key, shipment,
                        List.of(ids.getFirst(), ids.getLast(), UUID.randomUUID()), orders)));
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) ->
                reader.lookup(tx, actor, scope, target, key, shipment, ids, (access, k, record) -> {
                    var stored = orders.originalStation(access, k, record);
                    return new Designation(stored.request(), stored.station(), stored.shipmentId(),
                            stored.courierId(), List.of(stored.items().getFirst()));
                })));
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) -> {
            var result = read.apply(tx, actor, scope);
            enabled.set(false);
            return result;
        }));
        assertFalse(enabled.get());
        enabled.set(true);
        assertEquals(saved, calls.execute(read));
    }
}

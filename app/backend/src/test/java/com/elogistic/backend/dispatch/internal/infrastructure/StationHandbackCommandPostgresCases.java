package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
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
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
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

    public static <T extends FailedDeliveryReads & HandbackRequestReads> Result verify(
            DataSource data, Transactions calls, T orders, UUID clerk, Designation original,
            Committed courier, List<Label> labels, Map<Binding,Reattempt> retries) {
        var enabled = new AtomicBoolean(true);
        var service = new JdbcStationHandbackCommands(data, enabled::get, orders);
        var history = new JdbcStationHandbackRecovery(data, enabled::get);
        var target = new Target(original.station().id(), original.station().version(), clerk,
                original.request(), courier.confirmed().id());
        var jdbc = new JdbcTemplate(data);
        assertEquals(2, labels.size());
        class Steps {
            Scan scan(UUID key, Label parcel, String value, List<Scan> previous) {
                var expected = new Binding(parcel.parcelId(), parcel.shipmentId());
                return (Scan) calls.execute((tx, actor, scope) -> service.scan(tx, actor, scope, target, key,
                        new Evidence(original, courier, previous, retries), expected, value));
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
            void courierStillHoldsBoth() {
                assertEquals(2, jdbc.queryForObject("""
                        SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?
                          AND current_holder_kind='COURIER' AND current_courier_id=?
                        """, Integer.class, original.shipmentId(), original.courierId()));
            }
        }
        var steps = new Steps();
        var one = labels.getFirst();
        var two = labels.getLast();
        var key = UUID.randomUUID();
        var scanKey = UUID.randomUUID();
        assertThrows(DataAccessException.class, () -> steps.scan(scanKey, one, two.barcode(), List.of()));
        var binding = new Binding(one.parcelId(), one.shipmentId());
        var digest = StationHandbackScans.digest(one.barcode());
        // The NEW key is safe to submit only through the explicit command. Lookup must never create a scan.
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) ->
                history.recoverScan(tx, actor, scope, target, scanKey, binding, digest, original, courier)));
        var first = steps.scan(scanKey, one, one.barcode(), List.of());
        assertThrows(DataAccessException.class, () -> steps.recover(UUID.randomUUID(), first));
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, actor, scope) -> {
            var stored = history.recoverScan(tx, actor, scope, target, scanKey, binding, digest, original, courier);
            enabled.set(false);
            return stored;
        }));
        assertFalse(enabled.get());
        enabled.set(true);
        assertEquals(first, steps.recover(scanKey, first));
        assertEquals(first, steps.scan(scanKey, one, one.barcode(), List.of()));
        assertThrows(DataAccessException.class, () -> steps.confirm(key, List.of(first), true, false));
        var second = steps.scan(UUID.randomUUID(), two, two.barcode(), List.of(first));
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
        var receipt = steps.confirm(key, scans, true, false);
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
}

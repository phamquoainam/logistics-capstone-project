package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.internal.application.CourierHandback.Command;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.CourierLookupAccess;
import com.elogistic.backend.orders.api.HandbackRequestReads.CourierRecovery;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.sql.DataSource;

/** BC-077 TEST. Restore the exact server command in a new native transaction.
 * No authority to confirm, retry, scan or transfer. Publish only after commit. */
public final class JdbcCourierHandbackLookup {
    private final DataSource data;
    private final BooleanSupplier enabled;
    private final JdbcStationReceivingScope stations;
    private final CourierRecovery orders;

    public JdbcCourierHandbackLookup(DataSource data, String environment, BooleanSupplier enabled,
                                    CourierRecovery orders) {
        if (!"TEST".equals(environment)) throw new ScopeChanged();
        this.data = Objects.requireNonNull(data);
        this.enabled = Objects.requireNonNull(enabled);
        this.stations = new JdbcStationReceivingScope(data, environment, enabled);
        this.orders = Objects.requireNonNull(orders);
    }

    public Committed recover(CourierAccess actor, UUID site, Revision request, UUID key) {
        return recover(actor, site, request, key, original -> {});
    }

    Committed recover(CourierAccess actor, UUID site, Revision request, UUID key, Consumer<Designation> verifyOriginal) {
        if (request == null || key == null || key.equals(new UUID(0, 0))) throw new ScopeChanged();
        return stations.courierLookup(actor, site, (resource, courier, scope) -> {
            JdbcCourierHandbackEvidence.requireSeparateTransaction();
            var thread = Thread.currentThread();
            class Bound implements CourierLookupAccess {
                boolean active = true;
                boolean admitted;
                boolean entered;
                boolean rechecked;
                Committed receipt;

                public void requireLookup(Object actual, Revision ref, UUID station, UUID owner, UUID operation) {
                    if (!active || Thread.currentThread() != thread || actual != resource || !request.equals(ref)
                            || !site.equals(station) || !courier.equals(owner) || !key.equals(operation))
                        throw new ScopeChanged();
                    current();
                    admitted = true;
                    if (receipt != null) rechecked = true;
                }

                void current() {
                    if (!active || Thread.currentThread() != thread || !enabled.getAsBoolean()) throw new ScopeChanged();
                    actor.requireCurrent(resource);
                    if (!courier.equals(actor.accountId())) throw new ScopeChanged();
                }
            }
            var bound = new Bound();
            try {
                var result = orders.withOriginal(bound, request, site, courier, key, (original, history) -> {
                    bound.current();
                    if (!bound.admitted || bound.entered || original == null || history == null
                            || !request.equals(original.request()) || !site.equals(original.station().id())
                            || !courier.equals(original.courierId())) throw new ScopeChanged();
                    bound.entered = true;
                    scope.require(Operation.COURIER_HANDBACK_LOOKUP, courier, site, original.station().version());
                    // Compare the supplied envelope even when there is no stored receipt to compare later.
                    verifyOriginal.accept(original);
                    var reader = new JdbcCourierHandbackRecovery(data, "TEST", enabled, history);
                    bound.receipt = reader.recover(actor, new Command(key, original, true));
                    bound.current();
                    return bound.receipt;
                });
                if (!bound.rechecked || result == null || result != bound.receipt) throw new ScopeChanged();
                return result;
            } finally {
                bound.active = false;
            }
        });
    }
}

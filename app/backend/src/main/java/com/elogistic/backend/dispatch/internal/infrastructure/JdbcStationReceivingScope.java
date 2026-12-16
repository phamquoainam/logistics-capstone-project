package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingReview;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Station;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Receiving;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result;
import com.elogistic.backend.orders.api.PickupRequestReads;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Joins an existing Identity transaction. Uses V45 SELECT only. No bean registration,
 * grant writer, change of holder, or fallback to a different environment.
 */
public final class JdbcStationReceivingScope {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final BooleanSupplier enabled;

    public JdbcStationReceivingScope(DataSource source, String environment, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(3);
        this.environment = environment;
        this.enabled = Objects.requireNonNull(enabled);
    }

    public Result pickup(LinehaulHandover.OpsAccess ops, UUID site, UUID proofId,
                         PickupRequestReads orders, PickupRequestReads.Access issued, PickupRequestReads.Ref request,
                         Supplier<PickupReceivingReview.DispatchFacts> dispatch) {
        return operations(ops, site, Operation.PICKUP_CONFIRM, (resource, actor, stationVersion) -> {
            var receiving = new Receiving(proofId, site, actor);
            return PickupReceivingReview.check(orders, issued, resource, request, receiving, () -> {
                var facts = dispatch.get();
                if (facts != null && facts.selected() != null && facts.selected().station().version() != stationVersion)
                    throw new ScopeChanged();
                return facts;
            });
        });
    }

    /** Command recovery, including original-key replay, needs the original confirm permission. */
    public <T> T operations(LinehaulHandover.OpsAccess ops, UUID site, Operation operation, Work<T> work) {
        if (operation == null || operation == Operation.COURIER_HANDBACK) throw new ScopeChanged();
        return with(ops, site, operation, (resource, station) ->
                StationReceivingScope.ops(operation, environment, ops, resource, site, station), work);
    }

    public <T> T courier(DeliveryAssignments.CourierAccess courier, ActiveAssignment assignment, Work<T> work) {
        if (assignment == null) throw new ScopeChanged();
        return with(courier, assignment.siteId(), Operation.COURIER_HANDBACK, (resource, station) ->
                StationReceivingScope.courier(environment, courier, resource, assignment, station), work);
    }

    @FunctionalInterface
    public interface Work<T> {
        T apply(Object resource, UUID actor, long stationVersion);
    }

    private interface Admission {
        StationReceivingScope check(Object resource, Station station);
    }

    private <T> T with(CourierSites.Access access, UUID site, Operation operation, Admission admission,
                       Work<T> work) {
        if (access == null || site == null || work == null) throw new ScopeChanged();
        var original = physical();
        access.requireCurrent(original.holder());
        var actor = access.accountId();
        if (actor == null) throw new ScopeChanged();
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(730021,1)", (row, index) -> 0);
        var station = read(actor, site);
        var scope = admission.check(original.holder(), station);
        scope.require(operation, actor, site, station.version());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                // Public Identity callbacks have expired. Re-read private Station facts on the same connection.
                if (readOnly) throw new ScopeChanged();
                same(original);
                scope.requireUnchanged(read(actor, site));
            }
        });
        same(original);
        var result = work.apply(original.holder(), actor, station.version());
        same(original);
        access.requireCurrent(original.holder());
        if (!actor.equals(access.accountId())) throw new ScopeChanged();
        scope.requireUnchanged(read(actor, site));
        return result;
    }

    private record Physical(ConnectionHolder holder, Connection connection, Thread thread) {}

    private Physical physical() {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment)) || !enabled.getAsBoolean()
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw new ScopeChanged();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.isReadOnly()
                    || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw new ScopeChanged();
            return new Physical(holder, connection, Thread.currentThread());
        } catch (SQLException error) {
            throw new ScopeChanged();
        }
    }

    private void same(Physical original) {
        var current = physical();
        if (current.thread() != original.thread() || current.holder() != original.holder()
                || current.connection() != original.connection()) throw new ScopeChanged();
    }

    private Station read(UUID actor, UUID site) {
        // One database instant for the complete set, including an effective version change while waiting.
        return jdbc.query("""
            WITH t AS MATERIALIZED (SELECT clock_timestamp() AS observed)
            SELECT a.id,a.permission,a.effective_from,a.effective_to,a.version,v.version AS site_version,t.observed
            FROM t CROSS JOIN dispatch.carrier_site s
            JOIN dispatch.carrier_site_version v ON v.site_id=s.id
            JOIN dispatch.operational_site_assignment a ON a.site_id=s.id
            WHERE s.id=? AND s.type='STATION' AND a.account_id=? AND a.state='ACTIVE'
              AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                             WHERE x.site_id=s.id AND x.effective_from<=t.observed)
              AND v.environment=? AND v.state='ACTIVE' AND 'SITE_READ'=ANY(v.capabilities)
              AND (v.effective_to IS NULL OR v.effective_to>t.observed)
              AND a.permission IN ('SITE_READ','PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM',
                                  'STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM','DELIVERY_HANDBACK_CONFIRM')
            """, rows -> {
                if (!rows.next()) throw new ScopeChanged();
                long version = rows.getLong("site_version");
                var observed = rows.getTimestamp("observed").toInstant();
                var grants = new java.util.ArrayList<Grant>();
                do {
                    grants.add(new Grant(rows.getObject("id", UUID.class), actor, site, rows.getString("permission"),
                            "ACTIVE", rows.getTimestamp("effective_from").toInstant(),
                            rows.getTimestamp("effective_to").toInstant(), rows.getLong("version")));
                } while (rows.next());
                return new Station(environment, site, version, observed, grants);
            }, site, actor, environment);
    }
}

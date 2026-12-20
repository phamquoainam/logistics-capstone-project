package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Route;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Selection;
import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** C only. Immutable outbound areas constrain a separate reverse Network decision.
 * No price or outward coverage authorization leaves Orders. */
public final class JdbcBusinessReturnService {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final JdbcReturnRoutingReads routing;
    private final HistoricalTariffServices tariffs;

    public JdbcBusinessReturnService(DataSource source, String environment, BooleanSupplier enabled,
                                     HistoricalTariffServices tariffs) {
        this.routing = new JdbcReturnRoutingReads(source, environment, enabled);
        this.source = source;
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.tariffs = Objects.requireNonNull(tariffs);
    }

    public <T> T withCurrent(ReturnRoutingReads.Access access, Selection selection,
                             BiFunction<ReturnRoutingReads.View,String,T> work) {
        return withBookedRoute(access, selection, (view, booked) -> work.apply(view, booked.serviceCode()));
    }

    public record BookedRoute(Selection selection, String serviceCode, String datasetVersion,
                              String originCode, String destinationCode) {
        @Override public String toString() { return "BookedRoute[redacted]"; }
    }

    record Source(JdbcStationParcelRoutingReads.Booked snapshot, BookedRoute booked) {
        @Override public String toString() { return "ReturnServiceSource[redacted]"; }
    }

    public <T> T withBookedRoute(ReturnRoutingReads.Access access, Selection selection,
                                 BiFunction<ReturnRoutingReads.View,BookedRoute,T> work) {
        return routing.withCurrent(access, selection, view -> {
            var resource = TransactionSynchronizationManager.getResource(source);
            var route = view.requireCurrent(resource, selection);
            var service = read(resource, route);
            // The original T14 reader retains its private authority guards. Do not
            // invoke the public view after the callback has expired.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (!service.equals(read(resource, route))) throw unavailable();
                }
            });
            return work.apply(view, service.booked());
        });
    }

    private Source read(Object resource, Route route) {
        if (!(route.origin() instanceof DropOff point)) throw unavailable();
        var selected = route.selection();
        var snapshots = jdbc.query("""
                SELECT jsonb_build_object('id',s.quote_snapshot->'id',
                         'tariffVersion',s.quote_snapshot->'tariffVersion','route',s.quote_snapshot->'route')::text
                FROM orders.pilot_shipment s
                JOIN orders.organization_booking_receipt b
                  ON b.target_id=s.id AND b.organization_id=s.organization_id AND b.facility_id=s.facility_id
                 AND b.preparation_id=s.organization_preparation_id AND b.quote_id=s.quote_id
                JOIN orders.shipment_action_revision a ON a.shipment_id=s.id AND a.current_booking_ref=b.operation_key
                WHERE a.action_id=? AND a.revision=? AND a.kind='RETURN' AND a.decision='APPROVED'
                  AND a.origin_kind='DROP_OFF' AND a.origin_ref=? AND a.origin_version=?
                  AND s.id=? AND s.owner_type='BUSINESS' AND s.booking_state='CONFIRMED'
                  AND s.organization_preparation_id=? AND s.organization_preparation_version=? AND s.quote_id=?
                  AND s.quote_snapshot->>'id'=s.quote_id::text AND s.quote_snapshot->>'consumedBy'=s.id::text
                  AND s.quote_snapshot->>'organizationId'=s.organization_id::text
                  AND s.quote_snapshot->>'facilityId'=s.facility_id::text
                  AND s.quote_snapshot->>'preparationId'=s.organization_preparation_id::text
                  AND s.quote_snapshot->>'preparationVersion'=s.organization_preparation_version::text
                  AND jsonb_typeof(s.quote_snapshot->'tariffVersion')='string'
                """, (r,n) -> r.getString(1), selected.authorization().id(), selected.authorization().version(),
                point.originalStation().id(), point.originalStation().version(), selected.shipmentId(),
                route.preparation().id(), route.preparation().version(), route.quoteId());
        if (snapshots.size()!=1) throw unavailable();
        return project(resource, route, snapshots.getFirst());
    }

    Source project(Object resource, Route route, String raw) {
        var selected = route.selection();
        if (!(route.origin() instanceof DropOff) || selected.authorization().version()!=2) throw unavailable();
        var snapshot = JdbcStationParcelRoutingReads.snapshot(route.quoteId(), raw);
        var service = resolve(tariffs, resource, source, snapshot.tariffVersion());
        return new Source(snapshot, new BookedRoute(selected, service.serviceCode(), snapshot.datasetVersion(),
                snapshot.originCode(), snapshot.destinationCode()));
    }

    static HistoricalTariffServices.Service resolve(HistoricalTariffServices tariffs, Object resource,
                                                      DataSource source, String version) {
        if (version==null || !version.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) throw unavailable();
        var thread = Thread.currentThread();
        class Scoped implements HistoricalTariffServices.Access {
            boolean live = true;
            @Override public void requireCurrent(Object actual) {
                if (thread!=Thread.currentThread() || !live || resource==null || resource!=actual
                        || !TransactionSynchronizationManager.isActualTransactionActive()
                        || TransactionSynchronizationManager.getResource(source)!=resource) throw unavailable();
            }
        }
        var bound = new Scoped();
        HistoricalTariffServices.Service result;
        try {
            bound.requireCurrent(resource);
            result = tariffs.get(bound, version);
            bound.requireCurrent(resource);
        } finally { bound.live = false; }
        if (result==null || !version.equals(result.tariffVersion()) || result.serviceCode()==null
                || !result.serviceCode().matches("[A-Z][A-Z0-9_]{0,31}")) throw unavailable();
        return result;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("RETURN_SERVICE_UNAVAILABLE");
    }
}

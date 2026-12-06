package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.DeliveryAssignmentBaselines;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.sql.Connection;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Fresh-booking absence producer. Positive transitions need their owning writers. */
public final class JdbcCurrentDeliveryFacts implements CurrentDeliveryFacts, DeliveryAssignmentBaselines {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final DestinationDeliveryFacts physical;
    private final TerminalDeliveryFacts terminal;
    private final String environment;
    private final BooleanSupplier enabled;

    public JdbcCurrentDeliveryFacts(DataSource source, DestinationDeliveryFacts physical,
                                    TerminalDeliveryFacts terminal, String environment, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.physical = Objects.requireNonNull(physical);
        this.terminal = Objects.requireNonNull(terminal);
        this.environment = environment;
        this.enabled = Objects.requireNonNull(enabled);
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("CURRENT_DELIVERY_SOURCE_UNAVAILABLE"); }

    private ConnectionHolder joined() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.isSynchronizationActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)) throw unavailable();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.isReadOnly()
                || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED) throw unavailable();
        } catch (java.sql.SQLException failure) { throw unavailable(); }
        return holder;
    }

    private void lock(UUID parcel, boolean shared) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock" + (shared ? "_shared" : "")
            + "(pg_catalog.hashtextextended('dispatch.delivery_assignment_revision/v1:'||?::text,0))",
            (row, index) -> 0, parcel);
    }

    private Optional<Source> catalog() {
        if (!enabled.getAsBoolean()) return Optional.empty();
        return jdbc.query("SELECT reference,revision FROM dispatch.delivery_assignment_source"
            + " WHERE environment=? AND schema_version='DELIVERY_ASSIGNMENT_SOURCE_1'"
            + " AND policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND policy_version='1'",
            (row, index) -> new Source(row.getObject(1, UUID.class), row.getLong(2)), environment).stream().findFirst();
    }

    private record AssignmentSnapshot(Source source, List<StationParcelReads.Binding> bindings) {}

    private Optional<AssignmentSnapshot> stored(List<StationParcelReads.Binding> bindings) {
        var catalog = catalog();
        if (catalog.isEmpty()) return Optional.empty();
        jdbc.query("SELECT parcel_id,shipment_id,revision,source_reference,observation,booking_operation_key"
            + " FROM dispatch.delivery_assignment_revision WHERE FALSE", (row, index) -> 0);
        for (var binding : bindings) {
            var rows = jdbc.query("SELECT observation FROM dispatch.delivery_assignment_revision"
                + " WHERE parcel_id=? AND shipment_id=? AND source_reference=? ORDER BY revision DESC LIMIT 1",
                (row, index) -> row.getString(1), binding.parcelId(), binding.shipmentId(), catalog.get().reference());
            if (rows.size() != 1 || !"NONE".equals(rows.getFirst())) return Optional.empty();
        }
        return Optional.of(new AssignmentSnapshot(catalog.get(), bindings));
    }

    private <T> T withHeld(DestinationDeliveryFacts.Access access, UUID site,
                           List<StationParcelReads.Binding> bindings, int index,
                           Map<StationParcelReads.Binding, DestinationDeliveryFacts.View> views,
                           java.util.function.Supplier<T> work) {
        if (index == bindings.size()) return work.get();
        var binding = bindings.get(index);
        return physical.detail(access, site, binding.parcelId(), view -> {
            view.requireHeld(binding.parcelId(), binding.shipmentId());
            views.put(binding, view);
            try { return withHeld(access, site, bindings, index + 1, views, work); }
            finally { views.remove(binding); }
        });
    }

    @Override
    public <T> T read(DestinationDeliveryFacts.Access access, UUID site,
                      List<StationParcelReads.Binding> requested, Function<View, T> projection) {
        var bindings = List.copyOf(requested);
        if (site == null || site.equals(new UUID(0, 0)) || bindings.size() > 50
            || bindings.stream().map(StationParcelReads.Binding::parcelId).distinct().count() != bindings.size()) throw unavailable();
        Objects.requireNonNull(projection);
        ConnectionHolder holder = joined();
        access.requireCurrent(holder);
        // Even an empty page must have genuine current exact-site admission.
        return physical.list(access, site, null, null, 1, siteView -> {
            var held = new HashMap<StationParcelReads.Binding, DestinationDeliveryFacts.View>();
            return withHeld(access, site, bindings, 0, held, () -> {
                var terminalAccess = new StationParcelReads.Access() {
                    public void requireCurrent(Object resource) {
                        access.requireCurrent(resource);
                        siteView.requireCurrent(resource);
                    }
                    public void requireHeld(StationParcelReads.Binding binding) {
                        var view = held.get(binding);
                        if (view == null) throw unavailable();
                        view.requireHeld(binding.parcelId(), binding.shipmentId());
                    }
                };
                return terminal.read(terminalAccess, bindings, terminalView -> {
                    bindings.stream().map(StationParcelReads.Binding::parcelId)
                        .sorted(Comparator.comparing(UUID::toString)).forEach(parcel -> lock(parcel, true));
                    return project(holder, terminalAccess, site, bindings, terminalView, projection);
                });
            });
        });
    }

    private <T> T project(ConnectionHolder holder, StationParcelReads.Access access, UUID site,
                           List<StationParcelReads.Binding> bindings, TerminalDeliveryFacts.View terminalView,
                           Function<View, T> projection) {
        Thread thread = Thread.currentThread();
        Connection connection = holder.getConnection();
        Optional<AssignmentSnapshot> assignment;
        try { assignment = stored(bindings); }
        catch (DataAccessException failure) { assignment = Optional.empty(); }
        var captured = assignment;
        Result result = compose(site, bindings, captured, terminalView.result());
        Runnable current = () -> {
            if (Thread.currentThread() != thread || joined() != holder || holder.getConnection() != connection) throw unavailable();
            if (!captured.equals(stored(bindings))) throw unavailable();
        };
        boolean[] live = {true};
        View view = new View() {
            public Result result() { requireCurrent(holder); return result; }
            public void requireCurrent(Object resource) {
                if (!live[0] || resource != holder) throw unavailable();
                current.run();
                access.requireCurrent(resource);
                bindings.forEach(access::requireHeld);
                terminalView.requireCurrent(resource);
            }
            public void requireBinding(StationParcelReads.Binding binding) {
                if (!live[0] || Thread.currentThread() != thread || joined() != holder
                    || holder.getConnection() != connection) throw unavailable();
                if (!bindings.contains(binding)) throw unavailable();
                // Whole-source checks surround projection and remain registered through
                // commit. Each item still verifies live native authority and its holder.
                // Re-reading both full sources for every item would make a page quadratic.
                access.requireCurrent(holder);
                access.requireHeld(binding);
            }
        };
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw unavailable();
                current.run();
            }
        });
        try {
            T value = projection.apply(view);
            view.requireCurrent(holder);
            return value;
        } finally { live[0] = false; }
    }

    private Result compose(UUID site, List<StationParcelReads.Binding> bindings,
                            Optional<AssignmentSnapshot> assignment, TerminalDeliveryFacts.Result terminalResult) {
        if (assignment.isEmpty()) return new Unavailable(UnavailableReason.SOURCE_INCOMPLETE);
        if (!(terminalResult instanceof TerminalDeliveryFacts.Available available)) return new Unavailable(UnavailableReason.SOURCE_UNAVAILABLE);
        var snapshot = available.snapshot();
        if (!bindings.equals(snapshot.items().stream().map(TerminalDeliveryFacts.Fact::binding).toList())
            || snapshot.items().stream().anyMatch(fact -> fact.state() != TerminalDeliveryFacts.State.NONE)) {
            return new Unavailable(UnavailableReason.UNSUPPORTED_FACT);
        }
        return new Available(new Snapshot(SCHEMA, site, assignment.get().source(),
            new Source(snapshot.source().reference(), snapshot.source().revision()),
            bindings.stream().map(binding -> new ParcelFact(binding, new None<ActiveAssignment>(), new None<Delivered>())).toList()));
    }

    @Override
    public void initializeFresh(TerminalDeliveryFacts.BookingView booking) {
        if (!enabled.getAsBoolean()) throw unavailable();
        ConnectionHolder holder = joined();
        booking.requireCurrent(holder);
        var bindings = List.copyOf(booking.bindings());
        var catalog = catalog().orElseThrow(JdbcCurrentDeliveryFacts::unavailable);
        for (var binding : bindings) {
            lock(binding.parcelId(), false);
            jdbc.update("INSERT INTO dispatch.delivery_assignment_revision"
                + "(parcel_id,shipment_id,revision,source_reference,booking_operation_key,observation) VALUES (?,?,1,?,?,'NONE')",
                binding.parcelId(), binding.shipmentId(), catalog.reference(), booking.operationKey());
        }
        var captured = stored(bindings);
        if (captured.isEmpty()) throw unavailable();
        Thread thread = Thread.currentThread();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || Thread.currentThread() != thread || joined() != holder
                    || !captured.equals(stored(bindings))) throw unavailable();
            }
        });
        booking.requireCurrent(holder);
    }
}

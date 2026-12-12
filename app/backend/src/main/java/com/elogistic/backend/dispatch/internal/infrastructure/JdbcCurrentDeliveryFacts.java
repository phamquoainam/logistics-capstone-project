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

/** Owning current assignment source, composed with independent terminal facts. */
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

    private record AssignmentRow(StationParcelReads.Binding binding, long revision,
                                 UUID sourceReference, UUID bookingKey, String state,
                                 UUID assignmentId, Long assignmentVersion,
                                 Observation<ActiveAssignment> observation) {}
    private record AssignmentSnapshot(Source source, List<AssignmentRow> items) {}

    private Optional<AssignmentSnapshot> stored(List<StationParcelReads.Binding> bindings) {
        var catalog = catalog();
        if (catalog.isEmpty()) return Optional.empty();
        // Probe the deployed ABI even for an empty request. Never infer readiness
        // merely from a registered bean or invent an absent Parcel revision.
        jdbc.query("SELECT parcel_id,shipment_id,revision,source_reference,observation,booking_operation_key,assignment_id,assignment_version"
            + " FROM dispatch.delivery_assignment_revision WHERE FALSE", (row, index) -> 0);
        var facts = new ArrayList<AssignmentRow>();
        for (var binding : bindings) {
            // Select the latest Parcel row FIRST. Filtering by a desired source,
            // Shipment or observation could silently resurrect an older NONE.
            var rows = jdbc.query("SELECT shipment_id,revision,source_reference,booking_operation_key,observation,assignment_id,assignment_version"
                + " FROM dispatch.delivery_assignment_revision WHERE parcel_id=? ORDER BY revision DESC LIMIT 1",
                (row, index) -> new AssignmentRow(new StationParcelReads.Binding(binding.parcelId(), row.getObject(1, UUID.class)),
                    row.getLong(2), row.getObject(3, UUID.class), row.getObject(4, UUID.class), row.getString(5),
                    row.getObject(6, UUID.class), row.getObject(7, Long.class), null), binding.parcelId());
            if (rows.size() != 1) return Optional.empty();
            var row = rows.getFirst();
            if (!binding.equals(row.binding()) || !catalog.get().reference().equals(row.sourceReference())
                || row.revision() < 1 || row.bookingKey() == null) return Optional.empty();
            Observation<ActiveAssignment> observation;
            if (row.assignmentId() == null && row.assignmentVersion() == null
                && row.revision() == 1 && "NONE".equals(row.state())) {
                observation = new None<>();
            } else {
                if (row.assignmentId() == null || row.assignmentVersion() == null) return Optional.empty();
                var owners = jdbc.query("""
                    SELECT h.version,h.site_id,h.courier_id,h.state,
                      EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=h.id
                        AND i.assignment_version=h.version AND i.parcel_id=? AND i.shipment_id=?) AS member
                    FROM dispatch.delivery_assignment h WHERE h.id=? AND h.environment=?
                    ORDER BY h.version DESC LIMIT 1
                    """, (owner, index) -> {
                        if (owner.getLong(1) != row.assignmentVersion() || !owner.getBoolean(5)) return Optional.<ActiveAssignment>empty();
                        String expected = "ACTIVE".equals(row.state()) ? "ASSIGNED" : "NONE".equals(row.state()) ? "REVOKED" : "INVALID";
                        if (!expected.equals(owner.getString(4))) return Optional.<ActiveAssignment>empty();
                        return Optional.of(new ActiveAssignment(row.assignmentId(), owner.getObject(3, UUID.class),
                            owner.getObject(2, UUID.class), owner.getLong(1)));
                    }, binding.parcelId(), binding.shipmentId(), row.assignmentId(), environment);
                if (owners.size() != 1 || owners.getFirst().isEmpty()) return Optional.empty();
                observation = "ACTIVE".equals(row.state()) ? new Present<>(owners.getFirst().get()) : new None<>();
            }
            facts.add(new AssignmentRow(binding, row.revision(), row.sourceReference(), row.bookingKey(), row.state(),
                row.assignmentId(), row.assignmentVersion(), observation));
        }
        return Optional.of(new AssignmentSnapshot(catalog.get(), List.copyOf(facts)));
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
        if (!bindings.equals(snapshot.items().stream().map(TerminalDeliveryFacts.Fact::binding).toList())) {
            return new Unavailable(UnavailableReason.UNSUPPORTED_FACT);
        }
        if (assignment.get().items().stream().anyMatch(item -> item.observation() instanceof Present<ActiveAssignment> present
            && !site.equals(present.value().siteId()))) return new Unavailable(UnavailableReason.OUTSIDE_POLICY_SCOPE);
        var facts = new ArrayList<ParcelFact>(bindings.size());
        for (int i = 0; i < bindings.size(); i++) {
            var terminal = snapshot.items().get(i);
            Observation<Delivered> delivery = switch (terminal.state()) {
                case NONE -> new None<>();
                case DELIVERED -> new Present<>(new Delivered(terminal.attemptId(), terminal.eventId(), terminal.occurredAt()));
            };
            facts.add(new ParcelFact(bindings.get(i), assignment.get().items().get(i).observation(), delivery));
        }
        return new Available(new Snapshot(SCHEMA, site, assignment.get().source(),
            new Source(snapshot.source().reference(), snapshot.source().revision()), facts));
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
        Connection connection = holder.getConnection();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || Thread.currentThread() != thread || joined() != holder
                    || holder.getConnection() != connection || !captured.equals(stored(bindings))) throw unavailable();
            }
        });
        booking.requireCurrent(holder);
    }
}

package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.sql.Connection;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit owning revisions. Missing history always remains unavailable. */
public final class JdbcTerminalDeliveryFacts implements TerminalDeliveryFacts {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final BooleanSupplier enabled;

    public JdbcTerminalDeliveryFacts(DataSource source, String environment, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment = environment;
        this.enabled = Objects.requireNonNull(enabled);
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("TERMINAL_DELIVERY_SOURCE_UNAVAILABLE");
    }

    private ConnectionHolder joined() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.isSynchronizationActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)) {
            throw unavailable();
        }
        try {
            Connection connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.isReadOnly()
                || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED) throw unavailable();
        } catch (java.sql.SQLException failure) { throw unavailable(); }
        return holder;
    }

    private void lock(UUID parcel, boolean shared) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock" + (shared ? "_shared" : "")
            + "(pg_catalog.hashtextextended('orders.terminal_delivery_revision/v1:'||?::text,0))",
            (row, index) -> 0, parcel);
    }

    void lockShared(UUID parcel) { lock(parcel, true); }

    private Optional<Source> catalog() {
        if (!enabled.getAsBoolean()) return Optional.empty();
        return jdbc.query("SELECT reference,revision FROM orders.terminal_delivery_source"
            + " WHERE environment=? AND schema_version='TERMINAL_DELIVERY_SOURCE_1'"
            + " AND policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND policy_version='1'",
            (row, index) -> new Source(row.getObject(1, UUID.class), row.getLong(2)), environment).stream().findFirst();
    }

    private Result stored(List<StationParcelReads.Binding> bindings) {
        try {
            Optional<Source> catalog = catalog();
            if (catalog.isEmpty()) return new Unavailable(UnavailableReason.SOURCE_UNAVAILABLE);
            // Validate source ABI/SELECT privilege even when the authorized page is empty.
            jdbc.query("SELECT parcel_id,shipment_id,revision,source_reference,observation,booking_operation_key"
                + " FROM orders.terminal_delivery_revision WHERE FALSE", (row, index) -> 0);
            var facts = new ArrayList<Fact>();
            for (var binding : bindings) {
                var rows = jdbc.query("SELECT observation,revision FROM orders.terminal_delivery_revision"
                    + " WHERE parcel_id=? AND shipment_id=? AND source_reference=? ORDER BY revision DESC LIMIT 1",
                    (row, index) -> Map.entry(row.getString(1), row.getLong(2)), binding.parcelId(), binding.shipmentId(), catalog.get().reference());
                if (rows.size() != 1) return new Unavailable(UnavailableReason.SOURCE_INCOMPLETE);
                var latest=rows.getFirst();
                if("NONE".equals(latest.getKey()) && latest.getValue()==1L) {
                    // V71-only targets do not need completion tables/new columns.
                    facts.add(new Fact(binding, State.NONE, null, null, null));
                } else if("DELIVERED".equals(latest.getKey()) && latest.getValue()==2L) {
                    var delivered=jdbc.query("SELECT attempt_id,event_id,occurred_at FROM orders.terminal_delivery_revision"
                        + " WHERE parcel_id=? AND shipment_id=? AND source_reference=? AND revision=?",
                        (row,index)->new Fact(binding,State.DELIVERED,row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getTimestamp(3).toInstant()),
                        binding.parcelId(),binding.shipmentId(),catalog.get().reference(),latest.getValue());
                    if(delivered.size()!=1)return new Unavailable(UnavailableReason.SOURCE_INCOMPLETE);
                    var fact=delivered.getFirst();
                    var event=new JdbcCompletedDeliveryOccurrences(source,environment,enabled).find(fact.eventId());
                    if(event.isEmpty()||!event.get().binding().equals(binding)||!event.get().attemptId().equals(fact.attemptId())
                        ||!event.get().occurredAt().equals(fact.occurredAt()))return new Unavailable(UnavailableReason.SOURCE_INCOMPLETE);
                    facts.add(fact);
                } else return new Unavailable(UnavailableReason.SOURCE_INCOMPLETE);
            }
            return new Available(new Snapshot(catalog.get(), facts));
        } catch (DataAccessException | com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable failure) {
            return new Unavailable(UnavailableReason.SOURCE_UNAVAILABLE);
        } catch (IllegalArgumentException | NullPointerException invalid) { return new Unavailable(UnavailableReason.SOURCE_INCOMPLETE); }
    }

    @Override
    public <T> T read(StationParcelReads.Access access, List<StationParcelReads.Binding> requested,
                      Function<View, T> projection) {
        Objects.requireNonNull(access);
        Objects.requireNonNull(projection);
        var bindings = List.copyOf(requested);
        if (bindings.size() > 50 || bindings.stream().map(StationParcelReads.Binding::parcelId).distinct().count() != bindings.size()) {
            throw unavailable();
        }
        ConnectionHolder holder = joined();
        Connection connection = holder.getConnection();
        Thread thread = Thread.currentThread();
        Runnable physical = () -> {
            if (Thread.currentThread() != thread || joined() != holder || holder.getConnection() != connection) throw unavailable();
        };
        Runnable admit = () -> {
            physical.run();
            access.requireCurrent(holder);
            bindings.forEach(access::requireHeld);
        };
        admit.run();
        bindings.stream().map(StationParcelReads.Binding::parcelId)
            .sorted(Comparator.comparing(UUID::toString)).forEach(this::lockShared);
        Result captured = stored(bindings);
        Runnable current = () -> {
            physical.run();
            if (!captured.equals(stored(bindings))) throw unavailable();
        };
        boolean[] live = {true};
        View view = new View() {
            public Result result() { requireCurrent(holder); return captured; }
            public void requireCurrent(Object resource) {
                if (!live[0] || resource != holder) throw unavailable();
                admit.run();
                current.run();
            }
        };
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw unavailable();
                // Issuer retains native authority checks. Do not retain its expired public Access.
                current.run();
            }
        });
        try {
            T result = projection.apply(view);
            view.requireCurrent(holder);
            return result;
        } finally { live[0] = false; }
    }

    private List<StationParcelReads.Binding> fresh(UUID shipment, UUID operation) {
        return jdbc.query("SELECT p.id,p.shipment_id FROM orders.pilot_parcel p"
            + " JOIN orders.pilot_shipment s ON s.id=p.shipment_id"
            + " WHERE s.id=? AND s.booking_state='CONFIRMED' AND s.carrier_state='NOT_ACCEPTED'"
            + " AND s.xmin=pg_catalog.pg_current_xact_id()::xid AND p.xmin=pg_catalog.pg_current_xact_id()::xid"
            + " AND (EXISTS(SELECT 1 FROM orders.pilot_booking_receipt r WHERE r.shipment_id=s.id"
            + " AND r.operation_key=? AND r.xmin=pg_catalog.pg_current_xact_id()::xid)"
            + " OR EXISTS(SELECT 1 FROM orders.organization_booking_receipt r WHERE r.target_id=s.id"
            + " AND r.operation_key=? AND r.xmin=pg_catalog.pg_current_xact_id()::xid)) ORDER BY p.id",
            (row, index) -> new StationParcelReads.Binding(row.getObject(1, UUID.class), row.getObject(2, UUID.class)),
            shipment, operation, operation);
    }

    @Override
    public void initializeFresh(UUID shipment, UUID operation, Consumer<BookingView> initialization) {
        if (!enabled.getAsBoolean()) return;
        ConnectionHolder holder = joined();
        Connection connection = holder.getConnection();
        Thread thread = Thread.currentThread();
        Source catalog = catalog().orElseThrow(JdbcTerminalDeliveryFacts::unavailable);
        var bindings = List.copyOf(fresh(shipment, operation));
        if (bindings.isEmpty()) throw unavailable();
        for (var binding : bindings) {
            lock(binding.parcelId(), false);
            jdbc.update("INSERT INTO orders.terminal_delivery_revision"
                + "(parcel_id,shipment_id,revision,source_reference,booking_operation_key,observation) VALUES (?,?,1,?,?,'NONE')",
                binding.parcelId(), shipment, catalog.reference(), operation);
        }
        Runnable current = () -> {
            if (Thread.currentThread() != thread || joined() != holder || holder.getConnection() != connection || !enabled.getAsBoolean()
                || !catalog().equals(Optional.of(catalog)) || !bindings.equals(fresh(shipment, operation))) throw unavailable();
            if (!(stored(bindings) instanceof Available)) throw unavailable();
        };
        boolean[] live = {true};
        var view = new BookingView() {
            public void requireCurrent(Object resource) {
                if (!live[0] || resource != holder) throw unavailable();
                current.run();
            }
            public UUID shipmentId() { requireCurrent(holder); return shipment; }
            public UUID operationKey() { requireCurrent(holder); return operation; }
            public List<StationParcelReads.Binding> bindings() { requireCurrent(holder); return bindings; }
        };
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw unavailable();
                current.run();
            }
        });
        try { initialization.accept(view); view.requireCurrent(holder); }
        finally { live[0] = false; }
    }
}

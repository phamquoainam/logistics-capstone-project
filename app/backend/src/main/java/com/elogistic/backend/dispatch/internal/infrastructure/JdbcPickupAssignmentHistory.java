package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.internal.application.LockedPickupHistory;
import com.elogistic.backend.dispatch.internal.application.LockedPickupHistory.Evidence;
import com.elogistic.backend.orders.api.PickupRequestReads.Current;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.Connection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V89. No implicit policy or registration. Orders supplies its own verified revision-one snapshot. */
public final class JdbcPickupAssignmentHistory implements PickupAssignmentHistory.Factory {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final Supplier<Optional<String>> policy;
    private final boolean recoveryEnabled;

    public JdbcPickupAssignmentHistory(DataSource source, String environment, Supplier<Optional<String>> policy) {
        this(source,environment,policy,false);
    }

    public JdbcPickupAssignmentHistory(DataSource source, String environment, Supplier<Optional<String>> policy, boolean recovery) {
        this.recoveryEnabled = recovery && "TEST".equals(environment);
        if (!"LOCAL".equals(environment) && !"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.policy = Objects.requireNonNull(policy);
    }

    private String version() {
        var value = policy.get();
        if (value == null || value.isEmpty() || value.get().isBlank()) throw unavailable();
        return value.get();
    }

    @Override public PickupAssignmentHistory bind(Current original, PickupAssignmentHistory.Exclusive exclusive) {
        var ledger = open(original, exclusive);
        ledger.lifetime = true;
        var history = new LockedPickupHistory(ledger);
        return new PickupAssignmentHistory() {
            @Override public void initializeFresh(FreshBooking access, Snapshot booked) {
                ledger.mutate(() -> {
                    history.initializeFresh(access, booked);
                    return null;
                });
            }

            @Override public Observation read(Access access, Snapshot locked) {
                return history.read(access, locked);
            }

            @Override public Recovery recovery(Access access, Snapshot current) {
                if (!recoveryEnabled || history.read(access,current).history()!=History.ASSIGNED) return null;
                return JdbcPickupRecovery.status(jdbc,current);
            }

            @Override public java.time.Instant consent(Access access, Snapshot current, Snapshot next, UUID sender, UUID key) {
                return ledger.mutate(() -> {
                    if (recovery(access,current)==null) throw new IllegalStateException("PICKUP_STALE");
                    var result = JdbcPickupRecovery.consent(jdbc,current,next,sender,key);
                    access.requireCurrent(ledger.requireLocked(current.request().id()), current);
                    return result;
                });
            }
        };
    }

    Ledger open(Current original, PickupAssignmentHistory.Exclusive exclusive) {
        if (original == null || original.snapshot().request().version() != 1 || exclusive == null
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        var ledger = new Ledger(original.snapshot(), exclusive, holder);
        var id = original.snapshot().request().id();
        ledger.requireLocked(id);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw unavailable();
                ledger.requireLocked(id);
            }
        });
        return ledger;
    }

    final class Ledger implements LockedPickupHistory.Ledger {
        private final Snapshot initial;
        private final PickupAssignmentHistory.Exclusive exclusive;
        private final ConnectionHolder holder;
        private final Connection connection;
        private final Thread owner = Thread.currentThread();
        private final String expectedPolicy = version();
        private boolean lifetime;

        private Ledger(Snapshot initial, PickupAssignmentHistory.Exclusive exclusive, ConnectionHolder holder) {
            this.initial = initial;
            this.exclusive = exclusive;
            this.holder = holder;
            this.connection = holder.getConnection();
        }

        @Override public Object requireLocked(UUID requestId) {
            if (Thread.currentThread() != owner || !initial.request().id().equals(requestId)
                    || !TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || TransactionSynchronizationManager.getResource(source) != holder
                    || holder.isRollbackOnly() || holder.getConnection() != connection
                    || exclusive.requireLocked(requestId) != holder || !expectedPolicy.equals(version()))
                throw unavailable();
            return holder;
        }

        /** Only a command on this physical transaction may mark it for rollback. In particular,
         * a stale handle invoked from another transaction cannot poison that transaction. */
        <T> T mutate(Supplier<T> command) {
            requireLocked(initial.request().id());
            try {
                T result = command.get();
                requireLocked(initial.request().id());
                return result;
            } catch (RuntimeException | Error failure) {
                holder.setRollbackOnly();
                throw failure;
            }
        }

        @Override public void insertInitial(Snapshot booked) {
            if (!initial.equals(booked)) throw unavailable();
            var requestId = booked.request().id();
            requireLocked(requestId);
            UUID entry = UUID.randomUUID();
            int inserted = jdbc.update("""
                    INSERT INTO dispatch.pickup_assignment
                      (entry_id, kind, request_id, request_revision, shipment_id, station_id, station_version)
                    VALUES (?, 'BOOK', ?, 1, ?, ?, ?)
                    """, entry, requestId, booked.booking().shipmentId(), booked.station().id(), booked.station().version());
            if (inserted != 1) throw unavailable();
            insertItems(entry, booked);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    var evidence = completeHistory(requestId);
                    if (readOnly || evidence == null || evidence.assignments() != 0
                            || !booked.equals(evidence.initial())) throw unavailable();
                }
            });
        }

        void insertItems(UUID entry, Snapshot booked) {
            var requestId = booked.request().id();
            requireLocked(requestId);
            for (var parcel : booked.parcels()) {
                if (jdbc.update("""
                        INSERT INTO dispatch.pickup_assignment_item(entry_id,parcel_id,shipment_id) VALUES (?,?,?)
                        """, entry, parcel.parcelId(), parcel.shipmentId()) != 1) throw unavailable();
            }
            requireLocked(requestId);
        }

        @Override public Evidence completeHistory(UUID requestId) {
            requireLocked(requestId);
            var evidence = inspect(jdbc, initial, lifetime);
            requireLocked(requestId);
            return evidence;
        }
    }

    /** Only inside an Orders shared request view or the exclusive command ledger. */
    static Evidence inspect(JdbcTemplate jdbc, Snapshot initial) {
        return inspect(jdbc, initial, false);
    }

    private static Evidence inspect(JdbcTemplate jdbc, Snapshot initial, boolean lifetime) {
        // Sender changes require lifetime history. A closed assignment may leave the operational pool only.
        var rows = jdbc.query("""
                    SELECT a.entry_id,a.kind,a.request_revision,a.station_id,a.station_version,
                           a.shipment_id,i.parcel_id
                      FROM dispatch.pickup_assignment a LEFT JOIN dispatch.pickup_assignment_item i
                        ON i.entry_id=a.entry_id AND i.shipment_id=a.shipment_id
                     WHERE a.request_id=? AND a.kind IN ('BOOK','ASSIGN')
                       AND (? OR a.kind='BOOK' OR NOT EXISTS (SELECT FROM dispatch.pickup_assignment closed
                             WHERE closed.request_id=a.request_id AND closed.request_revision=a.request_revision
                               AND (closed.kind='CLOSE' OR closed.kind='REVOKE' AND closed.recorded_at>=a.recorded_at)))
                     ORDER BY a.entry_id,i.parcel_id
                    """, (r,n) -> new Item(r.getObject(1, UUID.class), r.getString(2), r.getLong(3),
                            r.getObject(4, UUID.class), r.getLong(5), r.getObject(6, UUID.class),
                            r.getObject(7, UUID.class)), initial.request().id(), lifetime);
        return verify(initial, rows);
    }

    private record Item(UUID entry, String kind, long revision, UUID site, long siteVersion,
                        UUID shipment, UUID parcel) {}

    private static Evidence verify(Snapshot original, List<Item> items) {
        boolean booked = false;
        long assignments = 0;
        for (int pos = 0; pos < items.size();) {
            var first = items.get(pos);
            if (!original.station().id().equals(first.site())
                    || !original.booking().shipmentId().equals(first.shipment())) return null;
            if ("BOOK".equals(first.kind())) {
                if (booked || first.revision() != 1 || first.siteVersion() != original.station().version()) return null;
                booked = true;
            } else if ("ASSIGN".equals(first.kind())) {
                assignments++;
            } else return null;
            var remaining = new HashSet<>(original.parcels());
            do {
                var item = items.get(pos++);
                if (item.parcel() == null || !remaining.remove(new Binding(item.parcel(), item.shipment()))) return null;
            } while (pos < items.size() && first.entry().equals(items.get(pos).entry()));
            if (!remaining.isEmpty()) return null;
        }
        return booked ? new Evidence(original, assignments) : null;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_HISTORY_UNAVAILABLE");
    }
}

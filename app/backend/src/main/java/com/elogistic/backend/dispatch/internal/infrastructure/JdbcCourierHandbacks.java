package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierHandbacks;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.internal.application.CourierHandback;
import com.elogistic.backend.dispatch.internal.application.CourierHandback.Command;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments.HandbackAssignments;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit TEST composition. Candidate references stay in the Orders projection.
 * V95.11 is a read guard, never an authorization to create a confirmation. */
public final class JdbcCourierHandbacks implements CourierHandbacks {
    @FunctionalInterface
    public interface Access {
        void requireCurrent(Object resource, UUID site, UUID owner);
    }

    /** Bind Orders.withCandidates and invoke the projection synchronously once per page. */
    @FunctionalInterface
    public interface Candidates {
        boolean scan(Access access, UUID site, UUID owner, Optional<Revision> after, int limit,
                  BiFunction<List<Revision>, Optional<Revision>, Boolean> projection);
    }

    /** Bind JdbcCourierHandbackEvidence::pending. A source failure must propagate. */
    @FunctionalInterface
    public interface Pending {
        boolean pending(CourierAccess actor, UUID site, Revision request);
    }

    private final DataSource data;
    private final BooleanSupplier enabled;
    private final HandbackRequestReads orders;
    private final FailedDeliveryReads failures;
    private final Candidates candidates;
    private final Pending pending;
    private final JdbcCourierHandbackConfirmation.Booking booking;
    private final JdbcDeliveryAssignments assignments;
    private final JdbcCourierHandbackConfirmation writer;
    private final JdbcCourierHandbackLookup history;

    public <T extends HandbackRequestReads & HandbackRequestReads.History &
            HandbackRequestReads.CourierRecovery & FailedDeliveryReads>
    JdbcCourierHandbacks(DataSource data, String environment, BooleanSupplier enabled, T orders,
                          JdbcCourierHandbackConfirmation.Booking booking, Candidates candidates, Pending pending) {
        if (!"TEST".equals(environment)) throw new ScopeChanged();
        this.data = Objects.requireNonNull(data);
        this.enabled = Objects.requireNonNull(enabled);
        this.orders = Objects.requireNonNull(orders);
        this.failures = orders;
        this.booking = Objects.requireNonNull(booking);
        this.candidates = Objects.requireNonNull(candidates);
        this.pending = Objects.requireNonNull(pending);
        assignments = new JdbcDeliveryAssignments(data, environment, enabled);
        writer = new JdbcCourierHandbackConfirmation(data, environment, enabled, orders, booking);
        history = new JdbcCourierHandbackLookup(data, environment, enabled, orders);
    }

    @Override public Page pending(CourierAccess actor, UUID site, UUID after) {
        return assignments.withHandbackAssignments(actor, site, enabled, proof -> {
            var resource = TransactionSynchronizationManager.getResource(data);
            proof.requireCurrent(resource);
            var owner = actor.accountId();
            Access access = (actual, station, courier) -> {
                if (actual != resource || !site.equals(station) || !owner.equals(courier)
                        || !owner.equals(actor.accountId())) throw new ScopeChanged();
                actor.requireCurrent(actual);
                proof.requireCurrent(actual);
            };
            return visible(candidates, access, site, owner, after, ref -> {
                access.requireCurrent(resource, site, owner);
                if (!pending.pending(actor, site, ref)) return Optional.empty();
                return Optional.of(selection(resolve(actor, site, proof, ref, true)));
            });
        });
    }

    // Seek past already confirmed rows internally. Only an extra authorized, pending
    // designation permits a continuation cursor, always the last row actually shown.
    static Page visible(Candidates source, Access access, UUID site, UUID owner, UUID after,
                        Function<Revision, Optional<Selection>> resolve) {
        var items = new ArrayList<Selection>();
        var cursor = Optional.ofNullable(after).map(id -> new Revision(id, 1));
        do {
            class Window {
                final Thread thread = Thread.currentThread();
                boolean open = true, entered, more;
                Optional<Revision> next;
                Boolean read(List<Revision> refs, Optional<Revision> end, Optional<Revision> start) {
                    if (!open || entered || Thread.currentThread() != thread || refs.size() > PAGE_SIZE + 1
                            || end.isPresent() && (refs.isEmpty() || !end.get().equals(refs.getLast())))
                        throw new ScopeChanged();
                    entered = true;
                    var prior = start.map(Revision::id).orElse(null);
                    for (var ref : refs) {
                        if (ref.version() != 1 || prior != null && ref.id().toString().compareTo(prior.toString()) <= 0)
                            throw new ScopeChanged();
                        prior = ref.id();
                        var result = resolve.apply(ref);
                        if (result.isEmpty()) continue;
                        var row = result.get();
                        if (!row.stationId().equals(site) || !row.requestId().equals(ref.id())) throw new ScopeChanged();
                        if (items.size() == PAGE_SIZE) {
                            more = true;
                            break;
                        }
                        items.add(row);
                    }
                    next = end;
                    return more;
                }
            }
            var window = new Window();
            var start = cursor;
            try {
                boolean reported = source.scan(access, site, owner, start, PAGE_SIZE + 1,
                        (refs, end) -> window.read(refs, end, start));
                if (reported != window.more) throw new ScopeChanged();
            } finally { window.open = false; }
            if (window.next == null) throw new ScopeChanged();
            if (window.more) return new Page(items, items.getLast().requestId());
            cursor = window.next;
        } while (cursor.isPresent());
        return new Page(items, null);
    }

    @Override public Receipt confirm(CourierAccess actor, Selection original, UUID key) {
        return assignments.withHandbackAssignments(actor, original.stationId(), enabled, proof -> {
            var designated = resolve(actor, original.stationId(), proof, revision(original), false);
            requireExact(original, designated);
            // The writer rechecks full lineage, authorization, Booking and custody for
            // a new command. A recorded key follows its own immutable recovery path.
            return receipt(original, writer.confirm(actor, new Command(key, designated, true)));
        });
    }

    @Override public Receipt recover(CourierAccess actor, Selection original, UUID key) {
        // Independent of pending status and current physical possession after Station receipt.
        return receipt(original, history.recover(actor, original.stationId(), revision(original), key,
                current -> requireExact(original, current)));
    }

    private Designation resolve(CourierAccess actor, UUID site, HandbackAssignments proof,
                                Revision ref, boolean display) {
        var resource = TransactionSynchronizationManager.getResource(data);
        var owner = actor.accountId();
        var access = new HandbackRequestReads.Access() {
            public void requireCurrent(Object actual, Revision expected) {
                if (actual != resource || !ref.equals(expected) || !owner.equals(actor.accountId()))
                    throw new ScopeChanged();
                actor.requireCurrent(actual);
                proof.requireCurrent(actual);
            }
            public void requireDesignation(Object actual, Designation designation) {
                requireCurrent(actual, designation.request());
                if (!site.equals(designation.station().id()) || !owner.equals(designation.courierId()))
                    throw new ScopeChanged();
            }
        };
        return orders.read(access, ref, view -> {
            if (!(view.result() instanceof HandbackRequestReads.Current current))
                throw new DeliveryAssignments.Failure(DeliveryAssignments.Code.PRECONDITION_STALE);
            var designation = current.designation();
            access.requireDesignation(resource, designation);
            if (display) for (var item : designation.items()) {
                var expired = current.expired().isEmpty() ? null :
                        CourierHandback.requireExpiredFailure(
                                resource, view, current, failures, () -> access.requireDesignation(resource, designation));
                if (expired == null && !view.requireUndelivered(resource, item).current()
                        .equals(current.evidence().get(item.release().binding()))) throw new ScopeChanged();
                class Holding implements Runnable {
                    boolean checked, open = true;
                    public void run() {
                        access.requireCurrent(resource, ref);
                        if (!open || checked) throw new ScopeChanged();
                        open = false;
                        if (expired != null) {
                            var station = proof.requireExpiredStation(resource, expired.original(), expired.approval(), item.history());
                            if (!designation.station().equals(station.station()) || !item.release().equals(station.effective()))
                                throw new ScopeChanged();
                        } else if (!designation.station().equals(proof.requireAssignedStation(resource,
                                item.release(), item.attempt(), item.history()))) throw new ScopeChanged();
                        checked = true;
                    }
                }
                var holding = new Holding();
                try { booking.requireNonCod(actor, resource, item.release(), () -> access.requireCurrent(resource, ref), holding); }
                finally { holding.open = false; }
                if (!holding.checked) throw new ScopeChanged();
            }
            view.requireCurrent(resource);
            return designation;
        });
    }

    static Selection selection(Designation designation) {
        var parcels = designation.items().stream().map(item -> {
            var release = item.release();
            return new Parcel(release.binding().parcelId(), release.assignment().id(), release.assignment().version());
        }).toList();
        return new Selection(designation.station().id(), designation.station().version(),
                designation.request().id(), designation.request().version(), parcels);
    }

    private static Revision revision(Selection original) {
        return new Revision(original.requestId(), original.requestVersion());
    }

    static void requireExact(Selection input, Designation current) {
        if (!input.equals(selection(current)))
            throw new DeliveryAssignments.Failure(DeliveryAssignments.Code.PRECONDITION_STALE);
    }

    private static Receipt receipt(Selection original, Committed record) {
        if (record == null || !record.verifiedNonCod() || record.confirmed() == null) throw new ScopeChanged();
        requireExact(original, record.original());
        return new Receipt(original, record.confirmed().id(), record.confirmed().confirmedAt());
    }
}

package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CounterIntakeReview;
import com.elogistic.backend.finance.api.CounterFreightPayments;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.CounterBookingReads.Station;
import com.elogistic.backend.orders.api.CounterBookings;
import com.elogistic.backend.orders.api.CounterStationInputs;
import com.elogistic.backend.orders.api.CounterStationInputs.Fingerprint;
import com.elogistic.backend.orders.api.CounterStationInputs.Selection;
import com.elogistic.backend.pricing.api.CounterQuotes;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated TEST only. Selection comes from the verified Station workflow, never a web request. */
public final class IsolatedCounterBookingIssuer {
    private final JdbcTemplate jdbc;
    private final OperationalStaffAdmission identity;
    private final CounterStationInputs inputs;
    private final CounterQuotes quotes;
    private final CounterBookings orders;
    private final BooleanSupplier enabled;

    public IsolatedCounterBookingIssuer(DataSource source, OperationalStaffAdmission identity, CounterStationInputs inputs,
                                        CounterQuotes quotes, CounterBookings orders, BooleanSupplier enabled) {
        this.jdbc = new JdbcTemplate(source);
        this.identity = identity;
        this.inputs = inputs;
        this.quotes = quotes;
        this.orders = orders;
        this.enabled = enabled;
    }

    public CounterQuotes.Receipt quote(String access, UUID request, Selection selected, UUID key, boolean recovery) {
        return execute(access, request, selected, lock -> {
            CounterQuotes.Access admission = resource -> inputs.forPricing(selected, lock.apply(resource));
            return recovery ? quotes.recover(admission, key) : quotes.issue(admission, key);
        });
    }

    public CounterBookings.Receipt book(String access, UUID request, CounterBookings.Command command, boolean recovery) {
        return execute(access, request, command.selection(), lock -> {
            CounterBookings.Access admission = (resource, issued) -> {
                if (!command.equals(issued)) throw denied();
                return lock.apply(resource);
            };
            return recovery ? orders.recover(admission, command) : orders.book(admission, command, request);
        });
    }

    private <T> T execute(String access, UUID request, Selection selected,
                          Function<Function<Object, Fingerprint>, T> work) {
        if (!enabled.getAsBoolean() || TransactionSynchronizationManager.isActualTransactionActive())
            throw denied();
        return identity.execute(access, request, ctx -> {
            var lock = guard(ctx, selected);
            return work.apply(resource -> lock.apply(resource).input());
        });
    }

    /** One TEST issuer per cash operation. Re-lock the signed revision even on receipt lookup. */
    public IsolatedCounterFreightIssuer freight(Selection selected, IsolatedCounterFreightIssuer.Duty duty,
                                                CounterFreightPayments.Command original) {
        return new IsolatedCounterFreightIssuer(jdbc.getDataSource(), identity, duty, (ctx, resource) -> {
            var locked = guard(ctx, selected).apply(resource);
            inputs.verify(selected, locked.input());
            var scope = selected.scope();
            var payment = new CounterIntakeReview.Selection(scope.transaction(), scope.counter(),
                    scope.operator(), original.originalKey());
            // V98 only stores revisions with both checks and returns the original verification time.
            return new CounterIntakeReview.Verification(payment, true, true, locked.verifiedAt());
        }, original);
    }

    private record Locked(Fingerprint input, Instant verifiedAt) {}

    private Function<Object, Locked> guard(Context ctx, Selection selected) {
        if (!(TransactionSynchronizationManager.getResource(jdbc.getDataSource()) instanceof ConnectionHolder holder)
                || !selected.scope().operator().equals(ctx.actor().accountId())
                || !(selected.scope().counter() instanceof Station))
            throw denied();
        identity.requireCurrent(ctx, holder);
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        // Identity retains its own session check after the request context leaves the callback.
        var check = new TransactionSynchronization() {
            Locked current() {
                if (!enabled.getAsBoolean() || thread != Thread.currentThread()
                        || !TransactionSynchronizationManager.isActualTransactionActive()
                        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                        || TransactionSynchronizationManager.getResource(jdbc.getDataSource()) != holder
                        || holder.isRollbackOnly() || holder.getConnection() != connection) throw denied();
                return lockCurrent(ctx, selected);
            }

            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw denied();
                inputs.verify(selected, current().input());
            }
        };
        TransactionSynchronizationManager.registerSynchronization(check);
        return resource -> {
            if (resource != holder) throw denied();
            identity.requireCurrent(ctx, holder);
            return check.current();
        };
    }

    private Locked lockCurrent(Context ctx, Selection selected) {
        var scope = selected.scope();
        var tx = scope.transaction();
        var site = scope.counter().station();
        jdbc.queryForMap("""
                SELECT set_config('argopost.counter_ops_session',?,true) AS session_binding,
                       set_config('argopost.counter_ops_auth',?,true) AS version_binding
                """, ctx.sessionId().toString(), Long.toString(ctx.actor().securityVersion()));
        return jdbc.queryForObject("SELECT * FROM dispatch.lock_counter_revision(?,?,?,?,?)",
                (rs,n) -> new Locked(new Fingerprint(rs.getString("input_fingerprint_key_id"),
                        rs.getBytes("input_fingerprint")), rs.getTimestamp("verified_at").toInstant()),
                tx.id(), tx.version(), site.id(), site.version(), ctx.actor().accountId());
    }

    private static IllegalStateException denied() {
        return new IllegalStateException("COUNTER_STATION_REQUIRED");
    }
}

package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.StationIntake;
import com.elogistic.backend.dispatch.internal.infrastructure.IsolatedCounterIntake;
import com.elogistic.backend.orders.api.CounterStationIntake;
import java.util.List;
import com.elogistic.backend.dispatch.api.CounterIntakeReview;
import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.orders.api.CounterBookingReads.Booking;
import com.elogistic.backend.orders.api.CounterBookingReads.Scope;
import com.elogistic.backend.orders.api.CounterStationLabels;
import com.elogistic.backend.pricing.api.CounterQuoteReads;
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

    /** Only a server-selected, covered Station revision may be acknowledged at the counter. */
    public long revise(String access, UUID request, Selection selected, UUID siteVersionId,
                       boolean checkedInPerson, boolean consent, UUID key) {
        return revise(access,request,selected,siteVersionId,checkedInPerson,consent,key,false);
    }

    public long revise(String access, UUID request, Selection selected, UUID siteVersionId,
                       boolean checkedInPerson, boolean consent, UUID key, boolean recovery) {
        if (!checkedInPerson || !consent || siteVersionId == null || key == null
                || !enabled.getAsBoolean() || TransactionSynchronizationManager.isActualTransactionActive())
            throw denied();
        return identity.execute(access, request, ctx -> {
            var lock = guard(ctx, selected);
            var scope = selected.scope();
            var tx = scope.transaction();
            var site = scope.counter().station();
            // V98 holds the transaction lock through commit. With the exact version already
            // present, expected = version - 1 cannot insert. Only the original key and
            // digest can replay. A missing revision fails here before the command call.
            if (recovery) inputs.verify(selected, lock.apply(TransactionSynchronizationManager.getResource(jdbc.getDataSource())).input());
            var mac = inputs.fingerprint(selected);
            // The MAC binds the complete selection, including both versions. The two
            // attestations can only be true. Bind the original key and physical site row too.
            var command = java.nio.ByteBuffer.allocate(64).put(mac.digest())
                    .putLong(siteVersionId.getMostSignificantBits()).putLong(siteVersionId.getLeastSignificantBits())
                    .putLong(key.getMostSignificantBits()).putLong(key.getLeastSignificantBits());
            byte[] digest;
            try {
                digest = java.security.MessageDigest.getInstance("SHA-256").digest(command.array());
            } catch (java.security.NoSuchAlgorithmException unavailable) {
                throw denied();
            }
            var version = jdbc.queryForObject("SELECT dispatch.record_counter_revision(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    Long.class, ctx.actor().accountId(), ctx.sessionId(), ctx.actor().securityVersion(),
                    tx.id(), tx.version() - 1, site.id(), site.version(), siteVersionId, checkedInPerson, consent,
                    mac.keyId(), mac.digest(), key, digest);
            if (version == null || version != tx.version()) throw denied();
            inputs.verify(selected, lock.apply(TransactionSynchronizationManager.getResource(jdbc.getDataSource())).input());
            return version;
        });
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

    /** Separate, finite test assignment. Neither a cash receipt nor a station grant enables printing alone. */
    public static final class PrintDuty {
        private final Scope scope;
        private final Instant from, until;
        private boolean withdrawn;

        public PrintDuty(Scope scope, Instant from, Instant until) {
            if (scope == null || !(scope.counter() instanceof Station) || from == null || until == null
                    || !from.isBefore(until) || from.equals(Instant.MIN) || until.equals(Instant.MAX)) throw denied();
            this.scope = scope;
            this.from = from;
            this.until = until;
        }

        public synchronized void withdraw() { withdrawn = true; }

        private void require(Scope issued, Instant now) {
            if (!Thread.holdsLock(this)) throw denied();
            if (withdrawn || !scope.equals(issued) || now.isBefore(from) || !now.isBefore(until))
                throw new SecurityException("COUNTER_PRINT_AUTHORITY_REQUIRED");
        }
    }

    private Instant observed() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (rs,n) -> rs.getTimestamp(1).toInstant());
    }

    /** No HTTP or cache. The PDF is released only after Identity.execute returns from commit. */
    public byte[] labels(String access, UUID request, Selection selected, UUID paymentKey, PrintDuty duty,
                         CounterBookingReads bookings, CounterQuoteReads pricing, CounterFeeReceipts receipts,
                         CounterStationLabels printer) {
        if (duty == null) throw new SecurityException("COUNTER_PRINT_AUTHORITY_REQUIRED");
        var documents = new CounterIntakeDocuments(bookings, pricing, receipts);
        var scope = selected.scope();
        synchronized (duty) {
            return execute(access, request, selected, lock -> {
                var holder = TransactionSynchronizationManager.getResource(jdbc.getDataSource());
                duty.require(scope, observed());
                var output = new TransactionSynchronization() {
                    byte[] pdf;
                    @Override public void beforeCommit(boolean readOnly) {
                        if (readOnly || pdf == null || pdf.length == 0) throw denied();
                        duty.require(scope, observed());
                    }
                    @Override public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED && pdf != null) java.util.Arrays.fill(pdf, (byte)0);
                    }
                };
                TransactionSynchronizationManager.registerSynchronization(output);
                CounterIntakeDocuments.Admission admission = (resource, issued, key) -> {
                    if (holder != resource || !scope.equals(issued) || !paymentKey.equals(key)) throw denied();
                    inputs.verify(selected, lock.apply(resource));
                    duty.require(scope, observed());
                };
                return documents.read(holder, admission, scope, paymentKey, observed(), verified -> {
                    var checks = new CounterStationLabels.Access() {
                        @Override public void requireBooking(Object resource, Scope issued) {
                            admission.requireCurrent(resource, issued, paymentKey);
                        }
                        @Override public void requireLabel(Object resource, Booking booking) {
                            requireBooking(resource, booking.scope());
                            if (!verified.booking().equals(booking)) throw denied();
                            var tx = scope.transaction();
                            var receipt = receipts.byOriginalKey((physical,id,version,key) -> {
                                if (!tx.id().equals(id) || version != tx.version()) throw denied();
                                admission.requireCurrent(physical, scope, key);
                            }, tx.id(), tx.version(), paymentKey);
                            if (!verified.receipt().equals(receipt)) throw denied();
                        }
                    };
                    output.pdf = printer.render(checks, verified.booking());
                    return output.pdf;
                });
            });
        }
    }

    /** Only a server-selected revision and original payment key are retained across Station calls. */
    public final class Receiving {
        private final Selection selected;
        private final UUID paymentKey;
        private final CounterIntakeDocuments documents;
        private final IsolatedCounterIntake intake;

        public Receiving(Selection selected, UUID paymentKey, CounterBookingReads bookings, CounterQuoteReads pricing,
                         CounterFeeReceipts receipts, IsolatedCounterIntake intake) {
            this.selected = selected;
            this.paymentKey = paymentKey;
            this.documents = new CounterIntakeDocuments(bookings, pricing, receipts);
            this.intake = intake;
        }

        public StationIntake.Scan scan(String token, UUID request, String barcode, UUID key) {
            return scan(token,request,barcode,key,false);
        }

        public StationIntake.Scan scan(String token, UUID request, String barcode, UUID key, boolean recovery) {
            return run(token,request,(ctx,guard,booking) ->
                    intake.scan(ctx,guard,booking,selected.route().dropOffCode(),barcode,key,recovery));
        }

        public StationIntake.Acceptance accept(String token, UUID request, List<UUID> scans, String inspection, UUID key) {
            return run(token,request,(ctx,guard,booking) ->
                    intake.accept(ctx,guard,booking,selected.route().dropOffCode(),scans,inspection,key));
        }

        public StationIntake.Receipt recover(String token, UUID request, List<UUID> scans, UUID key) {
            return run(token,request,(ctx,guard,booking) ->
                    intake.recover(ctx,booking,selected.route().dropOffCode(),key,List.copyOf(scans)));
        }

        private interface Work<T> {
            T apply(Context ctx, CounterStationIntake.Access guard, Booking booking);
        }

        private <T> T run(String token, UUID request, Work<T> work) {
            if (!enabled.getAsBoolean() || TransactionSynchronizationManager.isActualTransactionActive())
                throw denied();
            return identity.execute(token,request,ctx -> {
                var scope = selected.scope();
                var holder = TransactionSynchronizationManager.getResource(jdbc.getDataSource());
                intake.lockStation(ctx,scope.counter().station().id());
                var lock = guard(ctx,selected);
                CounterIntakeDocuments.Admission admission = (resource,issued,key) -> {
                    if (holder != resource || !scope.equals(issued) || !paymentKey.equals(key)) throw denied();
                    inputs.verify(selected,lock.apply(resource).input());
                };
                return documents.read(holder,admission,scope,paymentKey,observed(),verified -> {
                    var checks = new CounterStationIntake.Access() {
                        @Override public void requireBooking(Object resource, Scope issued) {
                            admission.requireCurrent(resource,issued,paymentKey);
                        }
                        @Override public void requireIntake(Object resource, Booking booking) {
                            requireBooking(resource,booking.scope());
                            if (!verified.booking().equals(booking)) throw denied();
                        }
                    };
                    return work.apply(ctx,checks,verified.booking());
                });
            });
        }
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

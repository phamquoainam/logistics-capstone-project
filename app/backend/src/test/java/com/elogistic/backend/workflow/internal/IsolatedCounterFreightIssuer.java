package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CounterIntakeReview.Verification;
import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.finance.api.CounterFreightPayments;
import com.elogistic.backend.finance.api.CounterFreightPayments.Command;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.orders.api.CounterBookingReads.*;
import com.elogistic.backend.pricing.api.CounterQuoteReads;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Single synthetic J3 transaction. TEST only, never registered as a bean.
 * One fixture per original operation, shared by all attempts including recovery.
 * The assignment and counter revision are immutable. Withdrawal invalidates both.
 * Finance owns durable idempotency, balances and serialization across revisions.
 */
public final class IsolatedCounterFreightIssuer {
    public enum Role { CLERK, CASHIER }
    public record Duty(UUID actor, Role role, Revision station, Revision transaction,
                       boolean siteRead, boolean freightPaymentRecord, Instant from, Instant until) {
        @Override public String toString() { return "CounterDuty[redacted]"; }
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final OperationalStaffAdmission identity;
    private final Duty duty;
    @FunctionalInterface
    interface Proof {
        Verification lock(Context context, ConnectionHolder resource);
    }
    private final Proof verification;
    private final Command original;
    private final ReentrantLock lock = new ReentrantLock();
    private boolean withdrawn;
    private boolean attempted;

    public IsolatedCounterFreightIssuer(DataSource source, OperationalStaffAdmission identity,
                                         Duty duty, Verification proof, Command original) {
        this(source, identity, duty, (context, resource) -> proof, original);
        Objects.requireNonNull(proof);
    }

    IsolatedCounterFreightIssuer(DataSource source, OperationalStaffAdmission identity,
                                 Duty duty, Proof verification, Command original) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.identity = Objects.requireNonNull(identity);
        this.duty = Objects.requireNonNull(duty);
        this.verification = Objects.requireNonNull(verification);
        this.original = Objects.requireNonNull(original);
    }

    public void withdraw() {
        lock.lock();
        try { withdrawn = true; }
        finally { lock.unlock(); }
    }

    /** Call inside Identity.execute. Only expose the result after that transaction commits. */
    public CommittedCash collect(Context context, Command supplied, CounterBookingReads orders,
                                 CounterQuoteReads pricing, CounterFeeReceipts receipts, CounterFreightPayments writer) {
        return run(context, supplied, new CounterIntakeDocuments(orders, pricing, receipts),
                Objects.requireNonNull(writer));
    }

    public CommittedCash recover(Context context, Command supplied, CounterBookingReads orders,
                                 CounterQuoteReads pricing, CounterFeeReceipts receipts) {
        return run(context, supplied, new CounterIntakeDocuments(orders, pricing, receipts), null);
    }

    private CommittedCash run(Context context, Command supplied, CounterIntakeDocuments documents,
                              CounterFreightPayments writer) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder resource)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || lock.isHeldByCurrentThread() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            identity.requireCurrent(context, resource);
            var actor = context.actor().accountId();
            var proof = verification.lock(context, resource);
            var selection = proof.selection();
            if (selection == null || !(selection.counter() instanceof Station station)
                    || !station.station().equals(duty.station()) || !Objects.equals(selection.transaction(), duty.transaction()) || duty.transaction() == null
                    || !original.originalKey().equals(selection.paymentKey()) || !actor.equals(duty.actor())
                    || duty.role() == null || !duty.siteRead() || !duty.freightPaymentRecord()
                    || !proof.contactCheckedInPerson() || !proof.consentRecorded() || proof.verifiedAt() == null)
                throw denied();
            jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(730021,1)", (row, i) -> 0);
            check(resource);
            if (!original.equals(supplied)) throw new IllegalStateException("COUNTER_PAYMENT_CONFLICT");
            if (writer != null && attempted) throw new IllegalStateException("COUNTER_RECEIPT_REQUIRED");

            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw denied();
                    // Identity retains its own private session check after its public context closes.
                    check(resource);
                }
                @Override public void afterCompletion(int status) { lock.unlock(); }
            });
            registered = true;
            var scope = selection.scope();
            var admission = new CounterIntakeDocuments.PaymentAdmission() {
                @Override public UUID actor() { return actor; }
                @Override public Verification verified() { return proof; }
                @Override public Instant now() { return check(resource); }
                @Override public void requireCurrent(Object physical, Scope selected, UUID key) {
                    if (physical != resource || !scope.equals(selected) || !original.originalKey().equals(key))
                        throw denied();
                    identity.requireCurrent(context, resource);
                    // Finance marks rollback before throwing. Recheck authority even on that path,
                    // so revocation still wins without masking a missing or conflicting receipt.
                    verifyDuty(resource);
                }
            };
            CommittedCash receipt;
            if (writer == null) {
                attempted = true; // Recovery cannot re-arm a payment, even if Finance has no receipt.
                receipt = documents.read(resource, admission, scope, original.originalKey(), check(resource),
                        CounterIntakeDocuments.Documents::receipt);
            } else {
                receipt = documents.collect(resource, admission, scope, original, (access, command) -> {
                    check(resource);
                    attempted = true;
                    return writer.record(access, command);
                });
            }
            check(resource);
            return receipt;
        } catch (RuntimeException | Error failure) {
            resource.setRollbackOnly();
            throw failure;
        } finally {
            if (!registered) lock.unlock();
        }
    }

    private Instant check(ConnectionHolder resource) {
        if (resource.isRollbackOnly()) throw denied();
        return verifyDuty(resource);
    }

    private Instant verifyDuty(ConnectionHolder resource) {
        if (!lock.isHeldByCurrentThread() || withdrawn
                || TransactionSynchronizationManager.getResource(source) != resource
                || !TransactionSynchronizationManager.isActualTransactionActive()) throw denied();
        var observed = jdbc.query("""
                WITH t AS MATERIALIZED (SELECT clock_timestamp() AS observed)
                SELECT t.observed FROM t CROSS JOIN dispatch.carrier_site s
                JOIN dispatch.carrier_site_version v ON v.site_id=s.id
                WHERE current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
                  AND current_user ~ '^runtime_[a-f0-9]{32}$'
                  AND identity.local_staff_environment_matches('TEST')
                  AND s.id=? AND s.type='STATION' AND v.environment='TEST' AND v.version=?
                  AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                                 WHERE x.site_id=s.id AND x.effective_from<=t.observed)
                  AND v.state='ACTIVE' AND 'SITE_READ'=ANY(v.capabilities)
                  AND (v.effective_to IS NULL OR v.effective_to>t.observed)
                  AND EXISTS (SELECT FROM dispatch.operational_site_assignment a
                              WHERE a.site_id=s.id AND a.account_id=? AND a.state='ACTIVE'
                                AND a.permission='FREIGHT_PAYMENT_RECORD'
                                AND isfinite(a.effective_from) AND isfinite(a.effective_to)
                                AND a.effective_from<=t.observed AND t.observed<a.effective_to
                                AND a.effective_to<=a.effective_from+interval '5 minutes')
                """, (row, i) -> row.getObject(1, OffsetDateTime.class).toInstant(),
                duty.station().id(), duty.station().version(), duty.actor());
        if (observed.size() != 1 || duty.from() == null || duty.until() == null
                || Instant.MIN.equals(duty.from()) || Instant.MAX.equals(duty.until())
                || observed.getFirst().isBefore(duty.from()) || !observed.getFirst().isBefore(duty.until()))
            throw denied();
        return observed.getFirst();
    }

    private static SecurityException denied() { return new SecurityException("COUNTER_DUTY_REQUIRED"); }
}

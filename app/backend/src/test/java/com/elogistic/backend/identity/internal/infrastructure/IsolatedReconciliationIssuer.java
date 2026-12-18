package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Action;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Assignment;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One fixture-owned TEST cohort. No bean, Station grant, real provisioning or payout authority. */
public final class IsolatedReconciliationIssuer {
    public enum Permission { COD_RECONCILIATION_READ, COD_RECONCILIATION_CLOSE }

    public record Duty(UUID id, long version, UUID realm, UUID organization, UUID actor,
                       Instant from, Instant until, Set<Permission> permissions, boolean revoked) {
        public Duty {
            if (!valid(id) || version < 1 || !valid(realm) || !valid(organization) || !valid(actor)
                    || from == null || until == null || !from.isBefore(until)
                    || Instant.MIN.equals(from) || Instant.MAX.equals(until) || permissions == null) throw denied();
            permissions = Set.copyOf(permissions);
        }
        @Override public String toString() { return "ReconciliationDuty[redacted]"; }
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final UUID realm;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<UUID,UUID> people;
    private final Set<UUID> withdrawn = new HashSet<>();
    private Duty duty;
    // tryLock also succeeds on the transaction thread. A later synchronization on that
    // thread must not replace a checked duty or person after the final admission check.
    private int committing;

    /** Only the TEST owner constructs this from independently bound accounts, never request data. */
    public IsolatedReconciliationIssuer(DataSource source, Map<UUID,UUID> accountPeople) {
        this.source = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
        realm = jdbc.queryForObject("""
                SELECT identity.workforce_realm('TEST')
                WHERE current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
                  AND current_user ~ '^runtime_[a-f0-9]{32}$'
                  AND identity.local_staff_environment_matches('TEST')
                """, UUID.class);
        people = Map.copyOf(accountPeople);
        if (!valid(realm) || people.isEmpty() || people.entrySet().stream()
                .anyMatch(e -> !valid(e.getKey()) || !valid(e.getValue()))) throw denied();
    }

    public void append(Duty next) {
        if (next == null || !lock.tryLock()) throw denied();
        try {
            if (committing != 0 || !realm.equals(next.realm()) || !known(next.actor())) throw denied();
            if (duty == null) {
                if (next.version() != 1 || next.revoked()) throw denied();
            } else if (duty.revoked() || !duty.id().equals(next.id()) || !duty.actor().equals(next.actor())
                    || !duty.organization().equals(next.organization()) || next.version() != duty.version() + 1
                    || next.until().isAfter(duty.until()) || next.from().isBefore(duty.from())) throw denied();
            duty = next;
        } finally { lock.unlock(); }
    }

    public void withdrawPerson(UUID account) {
        if (!lock.tryLock()) throw denied();
        try {
            if (committing != 0 || !known(account)) throw denied();
            withdrawn.add(account);
        } finally { lock.unlock(); }
    }

    /** Called inside the signed FINANCE admission. The workflow chooses the action, never the body. */
    public <T> T issue(CashierAdmission.Session session, Action action, UUID organization,
                       Function<CodReconciliationAccess,T> work) {
        if (session == null || action == null || !valid(organization)
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            session.requireCurrent(holder);
            if (committing != 0) throw denied();
            var actor = session.accountId();
            var snapshot = duty;
            if (snapshot == null || !actor.equals(snapshot.actor()) || !organization.equals(snapshot.organization()))
                throw denied();
            var assignment = new Assignment(actor, snapshot.id(), snapshot.version(), organization, action);
            var owner = Thread.currentThread();
            final class Proof implements CodReconciliationAccess, TransactionSynchronization {
                boolean live = true;
                boolean checked;
                boolean sealed;
                boolean failed;
                List<UUID> participants;

                private void verify() {
                    if (failed || owner != Thread.currentThread() || !lock.isHeldByCurrentThread()
                            || TransactionSynchronizationManager.getResource(source) != holder || holder.isRollbackOnly()
                            || snapshot != duty || snapshot.revoked() || !known(actor)
                            || !snapshot.permissions().contains(Permission.COD_RECONCILIATION_READ)
                            || action == Action.CLOSE && !snapshot.permissions().contains(Permission.COD_RECONCILIATION_CLOSE))
                        throw denied();
                    var now = jdbc.queryForObject("""
                            SELECT clock_timestamp() WHERE identity.workforce_realm('TEST')=?
                              AND identity.local_staff_environment_matches('TEST')
                            """, Timestamp.class, realm);
                    if (now == null || now.toInstant().isBefore(snapshot.from())
                            || !now.toInstant().isBefore(snapshot.until())) throw denied();
                    if (participants != null) {
                        for (var account : participants)
                            if (!known(account) || people.get(actor).equals(people.get(account))) throw denied();
                    }
                }
                public Assignment requireCurrent(Object resource, UUID org) {
                    if (!live || owner != Thread.currentThread()) throw denied();
                    try {
                        if (resource != holder || !organization.equals(org)) throw denied();
                        session.requireCurrent(holder);
                        verify();
                        checked = true;
                        return assignment;
                    } catch (RuntimeException | Error failure) {
                        failed = true;
                        throw failure;
                    }
                }
                public void requireDistinct(Object resource, UUID org, List<UUID> actors) {
                    requireCurrent(resource, org);
                    try {
                        if (action != Action.CLOSE || actors == null || actors.isEmpty()
                                || actors.stream().anyMatch(a -> !valid(a))) throw denied();
                        var ids = List.copyOf(actors);
                        if (new HashSet<>(ids).size() != ids.size()
                                || participants != null && !participants.equals(ids)) throw denied();
                        participants = ids;
                        verify();
                    } catch (RuntimeException | Error failure) {
                        failed = true;
                        throw failure;
                    }
                }
                private void completed() {
                    if (!checked || action == Action.CLOSE && participants == null) throw denied();
                    verify();
                }
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw denied();
                    completed(); // Admission retains its own session guard after callback exit.
                    if (sealed) throw denied();
                    sealed = true;
                    committing++;
                }
                @Override public void afterCompletion(int status) {
                    if (sealed) committing--;
                    lock.unlock();
                }
            }
            var proof = new Proof();
            proof.verify();
            TransactionSynchronizationManager.registerSynchronization(proof);
            registered = true;
            try {
                T result = work.apply(proof);
                proof.completed();
                session.requireCurrent(holder);
                return result;
            } finally { proof.live = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

    private boolean known(UUID id) { return valid(id) && people.containsKey(id) && !withdrawn.contains(id); }
    private static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0,0)); }
    private static SecurityException denied() { return new SecurityException("RECONCILIATION_SCOPE_REQUIRED"); }
}

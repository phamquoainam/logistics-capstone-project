package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.finance.CashierShiftPeople;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Shared LOCAL/TEST person-binding checks. Explicit trusted composition only; no runtime grants. */
public class LocalTestCashierShiftPeople implements CashierShiftPeople.Directory {
    public enum Role { R19, R23 }
    public record Membership(UUID id, long revision, UUID account, UUID station, Role role,
                             Instant from, Instant until, boolean revoked) {
        public Membership {
            if (!valid(id) || !valid(account) || !valid(station) || role == null || revision < 1
                    || from == null || until == null || !from.isBefore(until)
                    || from.equals(Instant.MIN) || until.equals(Instant.MAX)) throw denied();
        }
    }
    protected record Binding(UUID person, Membership member, long security) {}
    protected final Map<UUID, UUID> people = new HashMap<>();
    private final Map<UUID, List<Membership>> history = new HashMap<>();
    protected final Set<UUID> submitters = new HashSet<>();
    private final Set<UUID> withdrawn = new HashSet<>();

    /** Fixture-owned subject binding only. It grants no role and cannot be rebound. */
    public void bindSubmitter(UUID person, UUID courier) {
        if (!valid(person) || !valid(courier) || !lock.tryLock()) throw denied();
        try {
            if (withdrawn.contains(courier) || !person.equals(people.getOrDefault(courier, person))) throw denied();
            people.putIfAbsent(courier, person);
            submitters.add(courier);
        } finally { lock.unlock(); }
    }

    public void withdrawSubmitter(UUID courier) {
        if (!lock.tryLock()) throw denied();
        try {
            if (!submitters.remove(courier)) throw denied();
            withdrawn.add(courier);
        } finally { lock.unlock(); }
    }
    protected final ReentrantLock lock = new ReentrantLock();
    protected final DataSource source;
    private final JdbcTemplate jdbc;

    public LocalTestCashierShiftPeople(DataSource source) {
        this.source = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
                AND current_user ~ '^runtime_[a-f0-9]{32}$'
                AND identity.local_staff_environment_matches('TEST')
                """, Boolean.class))) throw denied();
    }

    /** Only the owning fixture supplies opaque references. A rejected append has no side effects. */
    public void append(UUID person, Membership next) {
        if (!valid(person) || next == null || !lock.tryLock()) throw denied();
        try {
            var prior = history.getOrDefault(next.id(), List.of());
            if (next.revision() != prior.size() + 1L
                    || !person.equals(people.getOrDefault(next.account(), person))) throw denied();
            if (!prior.isEmpty()) {
                var last = prior.getLast();
                if (last.revoked() || !last.account().equals(next.account())
                        || !last.station().equals(next.station()) || last.role() != next.role()) throw denied();
            } else if (next.revoked()) throw denied();
            people.putIfAbsent(next.account(), person);
            history.computeIfAbsent(next.id(), ignored -> new ArrayList<>()).add(next);
        } finally { lock.unlock(); }
    }

    @Override public <T> T manager(UUID manager, UUID station, UUID cashier, Function<Proof,T> work) {
        if (!valid(manager) || manager.equals(cashier)) throw denied();
        return bind(manager, station, cashier, work);
    }

    @Override public <T> T cashier(UUID cashier, UUID station, Function<Proof,T> work) {
        return bind(null, station, cashier, work);
    }

    private <T> T bind(UUID manager, UUID station, UUID cashier, Function<Proof,T> work) {
        if (!valid(station) || !valid(cashier) || !(TransactionSynchronizationManager.getResource(source)
                instanceof ConnectionHolder holder) || !TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !TransactionSynchronizationManager.isSynchronizationActive() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            var target = current(cashier, station, Role.R23);
            var actor = manager == null ? null : current(manager, station, Role.R19);
            if (actor != null && actor.person().equals(target.person())) throw denied();
            final class Guard implements Proof, TransactionSynchronization {
                boolean live = true;
                List<UUID> checked;
                UUID submitter;
                private void verifySubmitter(UUID courier) {
                    if (actor != null || !valid(courier) || courier.equals(cashier)
                            || !submitters.contains(courier) || !valid(people.get(courier))
                            || target.person().equals(people.get(courier))) throw denied();
                }
                @Override public void requireDistinctSubmitter(UUID courier) {
                    resource();
                    if (submitter != null && !submitter.equals(courier)) throw denied();
                    verifySubmitter(courier);
                    submitter = courier;
                }
                private void verify() {
                    if (submitter != null) verifySubmitter(submitter);
                    if (!lock.isHeldByCurrentThread() || holder.isRollbackOnly()
                            || TransactionSynchronizationManager.getResource(source) != holder
                            || !target.equals(current(cashier, station, Role.R23))
                            || actor != null && !actor.equals(current(manager, station, Role.R19))) throw denied();
                }
                public Object resource() {
                    if (!live) throw denied();
                    verify();
                    return holder;
                }
                public void requireDistinct(List<UUID> actors) {
                    resource();
                    var snapshot = List.copyOf(actors);
                    if (checked != null && !checked.equals(snapshot)) throw denied();
                    for (var account : snapshot) {
                        var prior = people.get(account);
                        if (prior == null || prior.equals(target.person()) ||
                                history.values().stream().noneMatch(rows -> {
                                    var row = rows.getFirst();
                                    return row.account().equals(account) && row.station().equals(station)
                                            && row.role() == Role.R19;
                                })) throw denied();
                    }
                    checked = snapshot;
                }
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || checked == null) throw denied();
                    verify();
                }
                @Override public void afterCompletion(int status) { lock.unlock(); }
            }
            var guard = new Guard();
            TransactionSynchronizationManager.registerSynchronization(guard);
            registered = true;
            try { return work.apply(guard); }
            finally { guard.live = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

    @Override public <T> T withManager(Object resource, UUID manager, UUID station,
                                        Function<java.util.function.Consumer<Object>, T> work) {
        if (!valid(manager) || !valid(station) || !(resource instanceof ConnectionHolder holder)
                || TransactionSynchronizationManager.getResource(source) != holder
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            var expected = current(manager, station, Role.R19);
            class Guard implements java.util.function.Consumer<Object>, TransactionSynchronization {
                boolean live = true;
                void verify() {
                    if (!lock.isHeldByCurrentThread() || holder.isRollbackOnly()
                            || TransactionSynchronizationManager.getResource(source) != holder
                            || !expected.equals(current(manager, station, Role.R19))) throw denied();
                }
                public void accept(Object actual) {
                    if (!live || holder != actual) throw denied();
                    verify();
                }
                public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw denied();
                    verify();
                }
                public void afterCompletion(int status) { lock.unlock(); }
            }
            var guard = new Guard();
            TransactionSynchronizationManager.registerSynchronization(guard);
            registered = true;
            try { return work.apply(guard); }
            finally { guard.live = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

    @Override public List<Candidate> candidates(Object resource, UUID manager, UUID station,
                                                java.util.function.Predicate<UUID> eligible) {
        if (!valid(manager) || !valid(station) || !(resource instanceof ConnectionHolder holder)
                || TransactionSynchronizationManager.getResource(source) != holder
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            var actor = current(manager, station, Role.R19);
            var bindings = new LinkedHashMap<UUID, Binding>();
            var rows = new ArrayList<Candidate>();
            var accounts = history.values().stream().map(List::getLast)
                    .filter(m -> m.role() == Role.R23 && m.station().equals(station) && !m.revoked())
                    .map(Membership::account).distinct().sorted().toList();
            for (var account : accounts) {
                if (manager.equals(account) || actor.person().equals(people.get(account))) continue;
                var target = eligibleBinding(account, station, Role.R23);
                if (target.isEmpty() || !eligible.test(account)) continue;
                bindings.put(account, target.get());
                rows.add(new Candidate(account, jdbc.queryForObject(
                        "SELECT display_name FROM identity.user_account WHERE id=?", String.class, account)));
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || !lock.isHeldByCurrentThread() || holder.isRollbackOnly()
                            || TransactionSynchronizationManager.getResource(source) != holder
                            || !actor.equals(current(manager, station, Role.R19))) throw denied();
                    bindings.forEach((id, expected) -> {
                        if (!expected.equals(current(id, station, Role.R23))) throw denied();
                    });
                }
                @Override public void afterCompletion(int status) { lock.unlock(); }
            });
            registered = true;
            return List.copyOf(rows);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

    protected final Binding current(UUID account, UUID station, Role role) {
        return eligibleBinding(account, station, role).orElseThrow(LocalTestCashierShiftPeople::denied);
    }

    protected void sourceCurrent() { /* Fixture adapters have no external source. */ }

    private Optional<Binding> eligibleBinding(UUID account, UUID station, Role role) {
        sourceCurrent();
        var instant = jdbc.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class).toInstant();
        Membership active = null;
        for (var rows : history.values()) {
            var member = rows.getLast();
            if (!member.account().equals(account) || !member.station().equals(station) || member.revoked()
                    || instant.isBefore(member.from()) || !instant.isBefore(member.until())) continue;
            if (active != null || member.role() != role) throw denied();
            active = member;
        }
        if (active == null) return Optional.empty();
        if (!valid(people.get(account))) throw denied();
        var versions = jdbc.query("""
                SELECT a.auth_version FROM identity.user_account a WHERE a.id=?
                AND CASE WHEN ? THEN identity.operations_staff_eligible(a.id)
                         ELSE identity.finance_staff_eligible(a.id) END
                FOR SHARE OF a NOWAIT
                """, (row, n) -> row.getLong(1), account, role == Role.R19);
        if (versions.isEmpty()) return Optional.empty();
        if (versions.size() != 1 || versions.getFirst() < 1) throw denied();
        return Optional.of(new Binding(people.get(account), active, versions.getFirst()));
    }

    protected static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0,0)); }
    protected static SecurityException denied() { return new SecurityException("SHIFT_MEMBERSHIP_REQUIRED"); }
}

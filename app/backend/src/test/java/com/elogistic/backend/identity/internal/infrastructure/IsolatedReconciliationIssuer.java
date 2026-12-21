package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.FreightAdjustmentAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.Session;
import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Action;
import com.elogistic.backend.finance.api.CodReconciliationAccess.Assignment;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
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
                    requireActive(actor, snapshot.from(), snapshot.until(), participants);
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

    /** One independent, owner-provided TEST assignment per operation, never derived from READ or CLOSE.
     * The roster is the complete set of other accounts on the locked Finance case, not request input. */
    public record CaseDuty(UUID realm, CodCaseAccess.Assignment assignment, Instant from, Instant until,
                           Set<UUID> counterparties) {
        public CaseDuty {
            if (!valid(realm) || assignment == null || from == null || until == null || !from.isBefore(until)
                    || Instant.MIN.equals(from) || Instant.MAX.equals(until)
                    || counterparties == null || counterparties.isEmpty()
                    || counterparties.stream().anyMatch(id -> !valid(id))) throw denied();
            counterparties = Set.copyOf(counterparties);
        }
        @Override public String toString() { return "CaseDuty[redacted]"; }
    }

    private CaseDuty caseDuty;
    private boolean caseRevoked;

    public void assignCase(CaseDuty selected) {
        if (selected == null || !lock.tryLock()) throw denied();
        try {
            if (committing != 0 || caseDuty != null || !realm.equals(selected.realm())
                    || !known(selected.assignment().actorId())) throw denied();
            caseDuty = selected;
        } finally { lock.unlock(); }
    }

    public void revokeCase(UUID id, long version) {
        if (!lock.tryLock()) throw denied();
        try {
            if (committing != 0 || caseDuty == null || caseRevoked
                    || !caseDuty.assignment().assignmentId().equals(id)
                    || caseDuty.assignment().version() != version) throw denied();
            caseRevoked = true;
        } finally { lock.unlock(); }
    }

    /** The existing signed channel owns the session and its commit checks. No new HTTP or DB grants. */
    public <T> T issueCase(Session session, Binding operation, Function<CodCaseAccess,T> work) throws Exception {
        if (session == null || session.source() != source || operation == null || work == null) throw denied();
        var scope = operation.scopeId();
        return switch (operation.action()) {
            case COD_CONTROL_RECORD, COD_DISCREPANCY_RESOLVE ->
                session.reconcile(this, Action.READ, scope, read ->
                    caseProof(operation, holder -> read.requireCurrent(holder, scope).actorId(), work));
            case COD_CORRECTION_COURIER, COD_CORRECTION_CASHIER -> {
                if (!scope.equals(session.station())) throw denied();
                var read = operation.action() == CodCaseAccess.Action.COD_CORRECTION_COURIER
                        ? RemittanceAccess.Action.COURIER_HISTORY : RemittanceAccess.Action.CASHIER_HISTORY;
                yield session.execute(read, (actor, access) -> caseProof(operation, holder -> {
                    read.requireScope(holder, access, actor, scope);
                    return actor;
                }, work));
            }
        };
    }

    /** The live FINANCE request already owns the transaction. Only the control routes enter here. */
    public <T> T issueCase(CashierAdmission.Session session, Binding operation, Function<CodCaseAccess,T> work) {
        if (operation == null || operation.action() != CodCaseAccess.Action.COD_CONTROL_RECORD || work == null)
            throw denied();
        var scope = operation.scopeId();
        return issue(session, Action.READ, scope, read ->
                caseProof(operation, holder -> read.requireCurrent(holder, scope).actorId(), work));
    }

    /** TEST adapter for a preassigned preview. Admit the original signed request once.
     * Finance must still match the collection and the OPEN case under lock inside work. */
    public <T> T issueCourierPreview(RemittanceWorkflow workflow, StaffRequestContext.Request request,
                                     Binding operation, Function<CodCaseAccess,T> work) {
        if (workflow == null || request == null || operation == null || work == null
                || operation.action() != CodCaseAccess.Action.COD_CORRECTION_COURIER
                || operation.operation() != CodCaseAccess.Operation.PREVIEW
                || TransactionSynchronizationManager.isActualTransactionActive()) throw denied();
        var read = RemittanceAccess.Action.COURIER_HISTORY;
        return workflow.courier(request.encodedAccess(), request.requestId(), operation.scopeId(), read,
                (actor, access) -> caseProof(operation, holder -> {
                    read.requireScope(holder, access, actor, operation.scopeId());
                    return actor;
                }, work));
    }

    private <T> T caseProof(Binding operation, Function<ConnectionHolder,UUID> admit,
                            Function<CodCaseAccess,T> work) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            var selected = caseDuty;
            if (committing != 0 || selected == null || !selected.assignment().binding().equals(operation)) throw denied();
            var actor = selected.assignment().actorId();
            var connection = holder.getConnection();
            var owner = Thread.currentThread();
            final class Proof implements CodCaseAccess, TransactionSynchronization {
                boolean live = true;
                boolean distinct;
                boolean sealed;
                boolean failed;

                private void verify() {
                    if (failed || Thread.currentThread() != owner || !lock.isHeldByCurrentThread()
                            || TransactionSynchronizationManager.getResource(source) != holder || holder.isRollbackOnly()
                            || holder.getConnection() != connection || selected != caseDuty || caseRevoked) throw denied();
                    requireActive(actor, selected.from(), selected.until(), selected.counterparties());
                }
                public CodCaseAccess.Assignment requireCurrent(Object resource, Binding requested) {
                    if (!live || owner != Thread.currentThread()) throw denied();
                    try {
                        if (resource != holder || !operation.equals(requested) || !actor.equals(admit.apply(holder)))
                            throw denied();
                        verify();
                        return selected.assignment();
                    } catch (RuntimeException | Error failure) {
                        failed = true;
                        throw failure;
                    }
                }
                public void requireDistinct(Object resource, Binding requested, List<UUID> accounts) {
                    requireCurrent(resource, requested);
                    if (accounts == null || accounts.size() != selected.counterparties().size()
                            || !selected.counterparties().equals(new HashSet<>(accounts))) {
                        failed = true;
                        throw denied();
                    }
                    distinct = true;
                }
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || !distinct || sealed) throw denied();
                    verify();
                    sealed = true;
                    committing++;
                }
                @Override public void afterCompletion(int status) {
                    if (sealed) committing--;
                    lock.unlock();
                }
            }
            var proof = new Proof();
            proof.requireCurrent(holder, operation);
            TransactionSynchronizationManager.registerSynchronization(proof);
            registered = true;
            try {
                var result = work.apply(proof);
                if (!proof.distinct) throw denied();
                proof.requireCurrent(holder, operation);
                return result;
            } finally { proof.live = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

    public enum SettlementPermission {
        COD_SETTLEMENT_READ, COD_SETTLEMENT_PREPARE, COD_SETTLEMENT_APPROVE, COD_PAYOUT_EXECUTE
    }

    public record SettlementDuty(UUID realm, CodSettlementAccess.Assignment assignment, Instant from,
                                 Instant until, Set<SettlementPermission> permissions) {
        public SettlementDuty {
            if (!valid(realm) || assignment == null || from == null || until == null || !from.isBefore(until)
                    || Instant.MIN.equals(from) || Instant.MAX.equals(until) || permissions == null) throw denied();
            permissions = Set.copyOf(permissions);
        }
        @Override public String toString() { return "SettlementDuty[redacted]"; }
    }

    /** Server-side snapshot of the six locked Finance roles, before account deduplication. */
    public record PayoutRoster(UUID organization, UUID controlReviewer, UUID balanceReviewer,
                               UUID collector, UUID submitter, UUID cashier, UUID closer, UUID deductionApprover,
                               UUID payer, UUID assignmentId, long version) {
        public PayoutRoster {
            if (!valid(organization) || !valid(controlReviewer) || !valid(balanceReviewer)
                    || !valid(collector) || !valid(submitter) || !valid(cashier) || !valid(closer)
                    || !valid(deductionApprover) || !valid(payer) || !valid(assignmentId) || version < 1) throw denied();
        }
        @Override public String toString() { return "PayoutRoster[redacted]"; }
    }

    private record PayoutPlan(PayoutRoster roster, Instant from, Instant until, Set<SettlementPermission> permissions) {}
    private PayoutPlan plan;

    /** Pin the finite TEST duty without inventing an Operation or reserving a command key. */
    public void planPayout(UUID environmentRealm, PayoutRoster roster, Instant from, Instant until,
                           Set<SettlementPermission> permissions) {
        if (roster == null || !realm.equals(environmentRealm) || from == null || until == null
                || !from.isBefore(until) || Instant.MIN.equals(from) || Instant.MAX.equals(until)
                || permissions == null || !permissions.containsAll(Set.of(SettlementPermission.COD_SETTLEMENT_READ,
                        SettlementPermission.COD_PAYOUT_EXECUTE)) || !lock.tryLock()) throw denied();
        try {
            if (committing != 0 || settlement != null || plan != null || commandPlan != null || !known(roster.payer())) throw denied();
            plan = new PayoutPlan(roster, from, until, Set.copyOf(permissions));
        } finally { lock.unlock(); }
    }

    private void checkRoster(PayoutRoster r) {
        if (settlementRevoked || plan == null || !plan.roster().equals(r) || !known(r.balanceReviewer())
                || !known(r.controlReviewer()) || !people.get(r.controlReviewer()).equals(people.get(r.balanceReviewer())))
            throw denied();
        requireActive(r.controlReviewer(), plan.from(), plan.until(), List.of(r.collector(), r.submitter(),
                r.cashier(), r.closer(), r.deductionApprover(), r.payer()));
    }

    /** Called by the locked Finance source. No identity mapping leaves this issuer. */
    public void requirePayoutReview(Object resource, PayoutRoster current,
                                    Optional<CodSettlementAccess.Assignment> payer) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) throw denied();
        if (!lock.tryLock()) { holder.setRollbackOnly(); throw denied(); }
        boolean registered = false;
        try {
            var owner = Thread.currentThread();
            var connection = holder.getConnection();
            final class Review implements TransactionSynchronization {
                boolean sealed;
                void verify() {
                    if (resource != holder || owner != Thread.currentThread() || !lock.isHeldByCurrentThread()
                            || TransactionSynchronizationManager.getResource(source) != holder || holder.isRollbackOnly()
                            || holder.getConnection() != connection || payer == null
                            || payer.isPresent() && (settlement == null || !settlement.assignment().equals(payer.get())))
                        throw denied();
                    checkRoster(current);
                }
                @Override public void beforeCommit(boolean readOnly) {
                    if (sealed) throw denied();
                    verify();
                    sealed = true;
                    committing++;
                }
                @Override public void afterCompletion(int status) {
                    if (sealed) committing--;
                    lock.unlock();
                }
            }
            var review = new Review();
            review.verify();
            TransactionSynchronizationManager.registerSynchronization(review);
            registered = true;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

    private void bindPayout(CashierAdmission.Session session, CodSettlementAccess.Operation operation,
                            ConnectionHolder holder) {
        var r = plan.roster();
        if (committing != 0 || operation.action() != CodSettlementAccess.Action.PAYOUT
                || !r.organization().equals(operation.organization()) || !r.payer().equals(session.accountId()))
            throw denied();
        session.requireCurrent(holder);
        checkRoster(r);
        // Keep the first authenticated key even on an uncertain outcome. Never bind a replacement.
        settlement = new SettlementDuty(realm, new CodSettlementAccess.Assignment(r.payer(), r.assignmentId(),
                r.version(), operation), plan.from(), plan.until(), plan.permissions());
    }

    private record CommandPlan(UUID organization, UUID actor, UUID id, long version, CodSettlementAccess.Action action,
                               Instant from, Instant until, Set<SettlementPermission> permissions) {
        @Override public String toString() { return "CommandPlan[redacted]"; }
    }
    private CommandPlan commandPlan;

    /** TEST owner fixes all authority before the browser generates the original command key. */
    public void planSettlement(UUID environmentRealm, UUID organization, UUID actorId, UUID assignmentId,
                               long version, CodSettlementAccess.Action action, Instant from, Instant until,
                               Set<SettlementPermission> permissions) {
        if (!realm.equals(environmentRealm) || !valid(organization) || !valid(assignmentId) || version < 1
                || from == null || until == null || !from.isBefore(until) || Instant.MIN.equals(from)
                || Instant.MAX.equals(until) || permissions == null
                || (action != CodSettlementAccess.Action.PREPARE && action != CodSettlementAccess.Action.APPROVE))
            throw denied();
        var required = action == CodSettlementAccess.Action.PREPARE
                ? SettlementPermission.COD_SETTLEMENT_PREPARE : SettlementPermission.COD_SETTLEMENT_APPROVE;
        var rights = Set.copyOf(permissions);
        if (!rights.contains(SettlementPermission.COD_SETTLEMENT_READ) || !rights.contains(required)
                || !lock.tryLock()) throw denied();
        try {
            if (committing != 0 || settlement != null || plan != null || commandPlan != null || !known(actorId))
                throw denied();
            commandPlan = new CommandPlan(organization, actorId, assignmentId, version, action, from, until, rights);
        } finally { lock.unlock(); }
    }

    private void bindCommand(CashierAdmission.Session session, CodSettlementAccess.Operation operation,
                             ConnectionHolder holder) {
        var duty = commandPlan;
        if (committing != 0 || settlementRevoked || holder.isRollbackOnly() || duty.action() != operation.action()
                || !duty.organization().equals(operation.organization()) || !duty.actor().equals(session.accountId()))
            throw denied();
        session.requireCurrent(holder);
        requireActive(duty.actor(), duty.from(), duty.until(), null);
        // Retain the original key through rollback or uncertain outcome. Replays use the normal proof below.
        if (settlement != null || settlementRevoked || holder.isRollbackOnly()) throw denied();
        settlement = new SettlementDuty(realm, new CodSettlementAccess.Assignment(duty.actor(), duty.id(),
                duty.version(), operation), duty.from(), duty.until(), duty.permissions());
    }

    private SettlementDuty settlement;
    private boolean settlementRevoked;

    public void assignSettlement(SettlementDuty selected) {
        if (selected == null || !lock.tryLock()) throw denied();
        try {
            if (committing != 0 || plan != null || commandPlan != null || settlement != null || !realm.equals(selected.realm())
                    || !known(selected.assignment().actorId())) throw denied();
            settlement = selected;
        } finally { lock.unlock(); }
    }

    public void revokeSettlement(UUID id, long version) {
        if (!lock.tryLock()) throw denied();
        try {
            if (committing != 0 || settlementRevoked) throw denied();
            if (plan != null) {
                if (!plan.roster().assignmentId().equals(id) || plan.roster().version() != version) throw denied();
            } else if (commandPlan != null) {
                if (!commandPlan.id().equals(id) || commandPlan.version() != version) throw denied();
            } else if (settlement == null || !settlement.assignment().assignmentId().equals(id)
                    || settlement.assignment().version() != version) throw denied();
            settlementRevoked = true;
        } finally { lock.unlock(); }
    }

    /** Internal TEST only. The locked Finance approval supplies the original account for PAYOUT. */
    public <T> T issueSettlement(CashierAdmission.Session session, CodSettlementAccess.Operation operation,
                                 Function<CodSettlementAccess,T> work) {
        if (session == null || operation == null || work == null
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            if (plan != null && settlement == null) bindPayout(session, operation, holder);
            if (commandPlan != null && settlement == null) bindCommand(session, operation, holder);
            var selected = settlement;
            if (committing != 0 || selected == null || !selected.assignment().operation().equals(operation)
                    || !session.accountId().equals(selected.assignment().actorId())) throw denied();
            var owner = Thread.currentThread();
            var connection = holder.getConnection();
            var required = switch (operation.action()) {
                case READ -> SettlementPermission.COD_SETTLEMENT_READ;
                case PREPARE -> SettlementPermission.COD_SETTLEMENT_PREPARE;
                case APPROVE -> SettlementPermission.COD_SETTLEMENT_APPROVE;
                case PAYOUT -> SettlementPermission.COD_PAYOUT_EXECUTE;
            };
            final class Proof implements CodSettlementAccess, TransactionSynchronization {
                boolean live = true;
                boolean checked, failed, sealed;
                UUID approver;

                private void verify() {
                    if (failed || owner != Thread.currentThread() || !lock.isHeldByCurrentThread()
                            || TransactionSynchronizationManager.getResource(source) != holder || holder.isRollbackOnly()
                            || holder.getConnection() != connection || selected != settlement || settlementRevoked
                            || !selected.permissions().contains(SettlementPermission.COD_SETTLEMENT_READ)
                            || !selected.permissions().contains(required)) throw denied();
                    if (plan != null) checkRoster(plan.roster());
                    requireActive(selected.assignment().actorId(), selected.from(), selected.until(),
                            approver == null ? null : List.of(approver));
                }
                public Assignment requireCurrent(Object resource, Operation requested) {
                    if (!live || owner != Thread.currentThread()) throw denied();
                    try {
                        if (resource != holder || !operation.equals(requested)) throw denied();
                        session.requireCurrent(holder);
                        verify();
                        checked = true;
                        return selected.assignment();
                    } catch (RuntimeException | Error failure) {
                        failed = true;
                        throw failure;
                    }
                }
                public void requireDistinct(Object resource, Operation requested, UUID approvalAccountId) {
                    if (!live || owner != Thread.currentThread()) throw denied();
                    if (operation.action() != CodSettlementAccess.Action.PAYOUT || !valid(approvalAccountId)
                            || approver != null && !approver.equals(approvalAccountId)) {
                        failed = true;
                        throw denied();
                    }
                    approver = approvalAccountId;
                    requireCurrent(resource, requested);
                }
                void complete() {
                    if (!checked || operation.action() == CodSettlementAccess.Action.PAYOUT && approver == null) throw denied();
                    verify();
                }
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || sealed) throw denied();
                    complete();
                    sealed = true;
                    committing++;
                }
                @Override public void afterCompletion(int status) {
                    if (sealed) committing--;
                    lock.unlock();
                }
            }
            var proof = new Proof();
            session.requireCurrent(holder);
            proof.verify();
            TransactionSynchronizationManager.registerSynchronization(proof);
            registered = true;
            try {
                var result = work.apply(proof);
                proof.complete();
                session.requireCurrent(holder);
                return result;
            } finally { proof.live = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

    /** One independent TEST assignment per original freight document. Never infer it from COD or Station roles. */
    public enum FreightPermission { FREIGHT_ADJUSTMENT_READ, FREIGHT_ADJUSTMENT_APPROVE }
    public record FreightDuty(UUID realm, FreightAdjustmentAccess.Assignment assignment, Instant from, Instant until,
                              Set<FreightPermission> permissions) {
        public FreightDuty {
            if (!valid(realm) || assignment == null || from == null || until == null || !from.isBefore(until)
                    || Instant.MIN.equals(from) || Instant.MAX.equals(until) || permissions == null) throw denied();
            permissions = Set.copyOf(permissions);
        }
        @Override public String toString() { return "FreightDuty[redacted]"; }
    }

    private FreightDuty freight;
    private boolean freightRevoked;

    public void assignFreight(FreightDuty selected) {
        if (!lock.tryLock()) throw denied();
        try {
            if (committing != 0 || freight != null || selected == null || !realm.equals(selected.realm())
                    || !known(selected.assignment().actorId())) throw denied();
            freight = selected;
        } finally { lock.unlock(); }
    }

    public void revokeFreight(UUID id, long version) {
        if (!lock.tryLock()) throw denied();
        try {
            if (committing != 0 || freight == null || freightRevoked
                    || !freight.assignment().assignmentId().equals(id) || freight.assignment().version() != version)
                throw denied();
            freightRevoked = true;
        } finally { lock.unlock(); }
    }

    /** Use only the assignment fixed before the request. Never infer the organization or shipment from HTTP. */
    public <T> T issueFreight(CashierAdmission.Session session, UUID obligation, FreightAdjustmentAccess.Action action,
            UUID key, java.util.function.BiFunction<FreightAdjustmentAccess, FreightAdjustmentAccess.Binding, T> work) {
        if (work == null || !lock.tryLock()) throw denied();
        try {
            if (freight == null || freightRevoked) throw denied();
            var binding = freight.assignment().binding();
            if (!binding.obligation().equals(obligation) || binding.action() != action || key == null
                    || !key.equals(binding.originalKey())) throw denied();
            return issueFreight(session, binding, proof -> work.apply(proof, binding));
        } finally { lock.unlock(); }
    }

    /** A Cashier session alone cannot read the original Business freight. */
    public <T> T issueFreight(CashierAdmission.Session session, FreightAdjustmentAccess.Binding binding,
                              Function<FreightAdjustmentAccess,T> work) {
        if (session == null || binding == null || binding.action() == FreightAdjustmentAccess.Action.PREVIEW)
            throw denied();
        return freightProof(session.accountId(), session::requireCurrent, binding, work);
    }

    public <T> T previewFreight(JdbcFinanceChargesAdmission charges, FinanceChargesAdmission.Context context,
                                FreightAdjustmentAccess.Binding binding, Function<FreightAdjustmentAccess,T> work) {
        if (charges == null || context == null || binding == null
                || binding.action() != FreightAdjustmentAccess.Action.PREVIEW) throw denied();
        var exact = FinanceChargesAdmission.Scope.businessObligation(binding.obligation());
        return freightProof(context.accountId(), holder -> {
            charges.requireCurrent(context,holder);
            if (!realm.equals(context.realmId()) || !"TEST".equals(context.environment())) throw denied();
            context.require(exact,FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ);
        }, binding, work);
    }

    private <T> T freightProof(UUID actor, java.util.function.Consumer<Object> current,
                               FreightAdjustmentAccess.Binding binding, Function<FreightAdjustmentAccess,T> work) {
        if (actor == null || binding == null || work == null
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            var selected = freight;
            if (committing != 0 || selected == null || !binding.equals(selected.assignment().binding())
                    || !actor.equals(selected.assignment().actorId())) throw denied();
            var owner = Thread.currentThread();
            var connection = holder.getConnection();
            final class Proof implements FreightAdjustmentAccess, TransactionSynchronization {
                boolean live = true;
                boolean checked, failed, sealed;
                void verify() {
                    if (failed || owner != Thread.currentThread() || !lock.isHeldByCurrentThread()
                            || TransactionSynchronizationManager.getResource(source) != holder || holder.isRollbackOnly()
                            || holder.getConnection() != connection || selected != freight || freightRevoked
                            || !selected.permissions().contains(FreightPermission.FREIGHT_ADJUSTMENT_READ)
                            || binding.action() == Action.APPROVE
                                && !selected.permissions().contains(FreightPermission.FREIGHT_ADJUSTMENT_APPROVE))
                        throw denied();
                    try {
                        if (connection.getAutoCommit() || connection.isReadOnly()
                                || connection.getTransactionIsolation() != java.sql.Connection.TRANSACTION_READ_COMMITTED)
                            throw denied();
                    } catch (java.sql.SQLException unavailable) { throw denied(); }
                    requireActive(selected.assignment().actorId(), selected.from(), selected.until(), null);
                }
                @Override public Assignment requireCurrent(Object resource, Binding requested) {
                    if (!live || owner != Thread.currentThread()) throw denied();
                    try {
                        if (resource != holder || !binding.equals(requested)) throw denied();
                        current.accept(holder);
                        verify();
                        checked = true;
                        return selected.assignment();
                    } catch (RuntimeException | Error failure) {
                        failed = true;
                        throw failure;
                    }
                }
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || sealed || !checked) throw denied();
                    verify();
                    sealed = true;
                    committing++;
                }
                @Override public void afterCompletion(int status) {
                    if (sealed) committing--;
                    lock.unlock();
                }
            }
            var proof = new Proof();
            current.accept(holder);
            proof.verify();
            TransactionSynchronizationManager.registerSynchronization(proof);
            registered = true;
            try {
                var result = work.apply(proof);
                if (!proof.checked) throw denied();
                proof.verify();
                current.accept(holder);
                return result;
            } finally { proof.live = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

    private void requireActive(UUID actor, Instant from, Instant until, Collection<UUID> participants) {
        var now = jdbc.queryForObject("""
                SELECT clock_timestamp() WHERE identity.workforce_realm('TEST')=?
                  AND identity.local_staff_environment_matches('TEST')
                """, Timestamp.class, realm);
        if (!known(actor) || now == null || now.toInstant().isBefore(from) || !now.toInstant().isBefore(until))
            throw denied();
        if (participants != null)
            for (var account : participants)
                if (!known(account) || people.get(actor).equals(people.get(account))) throw denied();
    }


    private boolean known(UUID id) { return valid(id) && people.containsKey(id) && !withdrawn.contains(id); }
    private static boolean valid(UUID id) { return id != null && !id.equals(new UUID(0,0)); }
    private static SecurityException denied() { return new SecurityException("RECONCILIATION_SCOPE_REQUIRED"); }
}

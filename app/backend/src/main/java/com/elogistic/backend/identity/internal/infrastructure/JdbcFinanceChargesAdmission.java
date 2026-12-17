package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.internal.application.IdentityAccessRules;
import com.elogistic.backend.identity.internal.application.port.CustomerAccessVerifier;
import com.elogistic.backend.identity.internal.application.port.CustomerRequestAdmission;
import com.elogistic.backend.identity.internal.domain.IdentityAccount;
import com.elogistic.backend.identity.internal.domain.IdentitySession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Identity owns the commit; Finance joins the actual callback resource and owns every disclosed fact. */
public final class JdbcFinanceChargesAdmission implements FinanceChargesAdmission {
    private final DataSource source;
    private final JdbcIdentitySessionStore store;
    private final JdbcTemplate jdbc;
    private final CustomerAccessVerifier verifier;
    private final CustomerRequestAdmission requests;
    private final Clock clock;
    private final String environment;
    private final ThreadLocal<State> current = new ThreadLocal<>();

    private record Row(UUID id, Scope scope, Permission permission, long version, Instant from, Instant until) {}

    private enum Use { CHARGES, TRANSPORT, CASHIER }

    private final class State implements Context {
        final Use use;
        final UUID request, realm;
        final CustomerAccessVerifier.Claim claim;
        final IdentityAccount account;
        final IdentitySession session;
        final Object resource;
        final List<Row> rows;
        final Set<ScopedPermission> permissions;
        final String version;

        State(UUID request, UUID realm, CustomerAccessVerifier.Claim claim, IdentityAccount account,
                IdentitySession session, List<Row> rows, Use use) {
            this.use = use;
            this.request = request; this.realm = realm; this.claim = claim;
            this.account = account; this.session = session; this.rows = List.copyOf(rows);
            resource = TransactionSynchronizationManager.getResource(source);
            var values = new HashSet<ScopedPermission>();
            for (Row row : rows) values.add(new ScopedPermission(row.scope(), row.permission(), row.version()));
            permissions = Set.copyOf(values);
            // Diagnostic toString methods redact identifiers, so hash canonical values explicitly.
            var binding = new StringBuilder("FINANCE_CHARGES_V1|").append(account.id()).append('|')
                .append(realm).append('|').append(environment).append('|').append(claim.authVersion());
            for (Row row : rows) binding.append('|').append(row.id()).append('|').append(row.scope().kind())
                .append('|').append(row.scope().id()).append('|').append(row.scope().organizationId())
                .append('|').append(row.permission()).append('|').append(row.version())
                .append('|').append(row.from()).append('|').append(row.until());
            try {
                version = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(binding.toString().getBytes(StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException("FINANCE_DIGEST_UNAVAILABLE");
            }
        }
        private void admitted() { JdbcFinanceChargesAdmission.this.requireCurrent(this); }
        public UUID accountId() { admitted(); return account.id(); }
        public UUID sessionId() { admitted(); return session.id(); }
        public UUID realmId() { admitted(); return realm; }
        public String environment() { admitted(); return environment; }
        public String permissionVersion() { admitted(); return version; }
        public Set<ScopedPermission> permissions() { admitted(); return permissions; }
        public void requireCurrent() { admitted(); }
        public void require(Scope scope, Permission permission) {
            admitted();
            if (scope == null || permission == null || permissions.stream()
                    .noneMatch(value -> value.scope().equals(scope) && value.permission() == permission))
                throw failure(Code.RESOURCE_NOT_FOUND);
        }
        public void require(Resource target, Permission permission) {
            admitted();
            if (target == null || permission == null || permissions.stream()
                    .noneMatch(value -> value.permission() == permission && matches(value.scope(), target)))
                throw failure(Code.RESOURCE_NOT_FOUND);
        }
    }

    public JdbcFinanceChargesAdmission(DataSource source, CustomerAccessVerifier verifier,
            CustomerRequestAdmission requests, Clock clock, String environment) {
        this.source = Objects.requireNonNull(source); this.verifier = Objects.requireNonNull(verifier);
        this.requests = Objects.requireNonNull(requests); this.clock = Objects.requireNonNull(clock);
        if (!Set.of("LOCAL", "TEST").contains(environment)) throw new IllegalArgumentException("FINANCE_ENVIRONMENT_REQUIRED");
        this.environment = environment;
        store = new JdbcIdentitySessionStore(source, IdentitySessionStorage.FINANCE);
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(3);
    }

    @Override public <T> T execute(String encodedAccess, UUID request, Function<Context, T> work) {
        return execute(encodedAccess, request, work, Use.CHARGES);
    }

    /** Transport authentication never substitutes for the Finance owner's row-level check. */
    public UUID authenticate(String encodedAccess, UUID request) {
        return execute(encodedAccess, request, Context::accountId, Use.TRANSPORT);
    }

    /** Explicit TEST composition only. The admission must verify Finance Origin and session-bound CSRF. */
    public static CashierAdmission cashier(DataSource source, CustomerAccessVerifier verifier,
            CustomerRequestAdmission cashierRequests, Clock clock) {
        var issuer = new JdbcFinanceChargesAdmission(source, verifier, cashierRequests, clock, "TEST");
        return new CashierAdmission() {
            @Override public <T> T execute(String encoded, UUID request, Function<Session, T> work) {
                Objects.requireNonNull(work);
                return issuer.execute(encoded, request, context -> {
                    var state = issuer.current.get();
                    return work.apply(new Session() {
                        public UUID accountId() { return context.accountId(); }
                        public UUID sessionId() { return context.sessionId(); }
                        public UUID requestId() { context.requireCurrent(); return request; }
                        public long securityVersion() {
                            context.requireCurrent();
                            return state.claim.authVersion();
                        }
                        public void requireCurrent(Object resource) { issuer.requireCurrent(context, resource); }
                    });
                }, Use.CASHIER);
            }
        };
    }

    private <T> T execute(String encodedAccess, UUID request, Function<Context, T> work, Use use) {
        if (request == null || request.equals(new UUID(0, 0)) || work == null || current.get() != null
                || TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.getResourceMap().isEmpty()) throw failure(Code.SESSION_INVALID);
        try {
            var claim = verifier.verify(encodedAccess);
            if (claim == null || claim.accountId() == null || claim.sessionId() == null) throw failure(Code.SESSION_INVALID);
            requests.authorize(request, claim.sessionId());
            return store.transaction(tx -> {
                var accounts = tx.accounts(); accounts.lockAdministration();
                var account = accounts.lockAccount(claim.accountId()).orElseThrow(() -> failure(Code.SESSION_INVALID));
                if (!tx.eligibleRealm(account.id())) throw failure(Code.SESSION_INVALID);
                var session = accounts.lockSession(claim.sessionId()).orElseThrow(() -> failure(Code.SESSION_INVALID));
                IdentityAccessRules.admit(claim, account, session, clock.instant());
                UUID realm = jdbc.queryForObject("SELECT identity.workforce_realm(?)", UUID.class, environment);
                if (realm == null) throw failure(Code.SESSION_INVALID);
                var rows = use == Use.CASHIER ? List.<Row>of() : rows(account.id(), realm);
                if (use != Use.CASHIER && rows.isEmpty()) throw failure(Code.AUTHORITY_REQUIRED);
                var state = new State(request, realm, claim, account, session, rows, use); current.set(state);
                try {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) { verify(state); }
                    });
                    requireCurrent(state); T value = work.apply(state); requireCurrent(state);
                    if (use == Use.CHARGES) jdbc.query("SELECT identity.audit_finance_charge_admission(?,?,?,?)", row -> {},
                        request, account.id(), session.id(), state.version);
                    return value;
                } finally { current.remove(); }
            });
        } catch (IdentityCommandFailure invalid) { throw failure(Code.SESSION_INVALID); }
        catch (DataAccessException unavailable) { throw failure(Code.SERVICE_UNAVAILABLE); }
    }

    @Override public void requireCurrent(Context context) {
        State state = current.get();
        if (state == null || state != context) throw failure(Code.SESSION_INVALID);
        try { verify(state); }
        catch (IdentityCommandFailure invalid) { throw failure(Code.SESSION_INVALID); }
        catch (DataAccessException unavailable) { throw failure(Code.SERVICE_UNAVAILABLE); }
    }

    private void verify(State state) {
        if (state.resource == null || !TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.getResource(source) != state.resource) throw failure(Code.SESSION_INVALID);
        IdentityAccessRules.admit(state.claim, state.account, state.session, clock.instant());
        requests.authorize(state.request, state.session.id());
        var stamp = Timestamp.from(clock.instant());
        Boolean admitted = jdbc.queryForObject("""
            SELECT identity.local_staff_environment_matches(?) AND identity.local_admin_environment_matches(?)
             AND identity.finance_staff_eligible(?) AND identity.workforce_realm(?)=? AND EXISTS(
              SELECT 1 FROM identity.auth_session s JOIN identity.user_account a ON a.id=s.account_id
              WHERE s.id=? AND s.account_id=? AND s.audience='FINANCE' AND s.revoked_at IS NULL
               AND s.auth_version=a.auth_version AND a.auth_version=?
               AND s.absolute_expires_at>? AND s.idle_expires_at>? AND s.created_at<=? AND s.last_activity_at<=?)
            """, Boolean.class, environment, environment, state.account.id(), environment, state.realm,
                state.session.id(), state.account.id(), state.claim.authVersion(), stamp, stamp, stamp, stamp);
        if (!Boolean.TRUE.equals(admitted) || state.use != Use.CASHIER && !state.rows.equals(rows(state.account.id(), state.realm)))
            throw failure(Code.SESSION_INVALID);
    }

    @Override public void requireCurrent(Context context, Object physicalTransactionResource) {
        requireCurrent(context);
        if (physicalTransactionResource == null || physicalTransactionResource != current.get().resource)
            throw failure(Code.SESSION_INVALID);
    }

    private List<Row> rows(UUID account, UUID realm) {
        var stamp = Timestamp.from(clock.instant());
        var rows = jdbc.query("""
            SELECT id,scope_kind,scope_id,organization_id,permission,version,effective_from,effective_to
            FROM identity.finance_charge_capability WHERE account_id=? AND realm_id=? AND state='ACTIVE'
             AND effective_from<=? AND created_at<=? AND effective_to>?
            ORDER BY id LIMIT 129
            """, (row, index) -> new Row(row.getObject(1, UUID.class),
                new Scope(Kind.valueOf(row.getString(2)), row.getObject(3, UUID.class), row.getObject(4, UUID.class)),
                Permission.valueOf(row.getString(5)), row.getLong(6),
                row.getTimestamp(7).toInstant(), row.getTimestamp(8).toInstant()), account, realm, stamp, stamp, stamp);
        if (rows.size() > 128) throw failure(Code.SERVICE_UNAVAILABLE);
        return rows;
    }

    private static boolean matches(Scope scope, Resource target) {
        return switch (scope.kind()) {
            case ORGANIZATION -> target.ownerType() == OwnerType.BUSINESS && scope.id().equals(target.organizationId());
            case FACILITY -> target.ownerType() == OwnerType.BUSINESS && scope.organizationId().equals(target.organizationId())
                && target.facilityId() != null && scope.id().equals(target.facilityId());
            case PERSONAL_OBLIGATION -> target.ownerType() == OwnerType.PERSONAL && scope.id().equals(target.obligationId());
            case BUSINESS_OBLIGATION -> target.ownerType() == OwnerType.BUSINESS && scope.id().equals(target.obligationId());
        };
    }

    private static Failure failure(Code code) { return new Failure(code); }
}

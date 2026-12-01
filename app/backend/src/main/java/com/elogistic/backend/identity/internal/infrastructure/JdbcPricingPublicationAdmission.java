package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission;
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

/** Current Pricing authority; owning resources join the same physical callback transaction. */
public final class JdbcPricingPublicationAdmission implements PricingPublicationAdmission {
    private final DataSource source;
    private final JdbcIdentitySessionStore store;
    private final JdbcTemplate jdbc;
    private final CustomerAccessVerifier verifier;
    private final CustomerRequestAdmission requests;
    private final Clock clock;
    private final String environment;
    private final ThreadLocal<State> current = new ThreadLocal<>();

    private record Row(UUID id, Scope scope, Permission permission, long version, Instant from, Instant until) {}

    private final class State implements Context {
        final UUID request;
        final CustomerAccessVerifier.Claim claim;
        final IdentityAccount account;
        final IdentitySession session;
        final Object resource;
        final List<Row> rows;
        final Set<ScopedPermission> permissions;
        final String version;
        boolean meaningful;

        State(UUID request, CustomerAccessVerifier.Claim claim, IdentityAccount account, IdentitySession session, List<Row> rows) {
            this.request = request; this.claim = claim; this.account = account; this.session = session;
            resource = TransactionSynchronizationManager.getResource(source); this.rows = List.copyOf(rows);
            var values = new HashSet<ScopedPermission>();
            for (Row row : rows) values.add(new ScopedPermission(row.scope(), row.permission(), row.version()));
            permissions = Set.copyOf(values);
            try {
                version = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((claim.authVersion() + ":" + rows).getBytes(StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException("PRICING_DIGEST_UNAVAILABLE"); }
        }
        private void admitted() { JdbcPricingPublicationAdmission.this.requireCurrent(this); }
        public UUID accountId() { admitted(); return account.id(); }
        public UUID sessionId() { admitted(); return session.id(); }
        public String environment() { admitted(); return environment; }
        public String permissionVersion() { admitted(); return version; }
        public Set<ScopedPermission> permissions() { admitted(); return permissions; }
        public void requireCurrent() { admitted(); }
        public void meaningfulAction() { admitted(); meaningful = true; }
        public void require(Scope scope, Permission permission) {
            admitted();
            if (scope == null || permission == null) throw new IllegalArgumentException("PRICING_SCOPE_INVALID");
            if (permissions.stream().noneMatch(value -> value.scope().equals(scope))) throw failure(Code.RESOURCE_NOT_FOUND);
            if (permissions.stream().noneMatch(value -> value.scope().equals(scope) && value.permission() == permission))
                throw failure(Code.AUTHORITY_REQUIRED);
        }
    }

    public JdbcPricingPublicationAdmission(DataSource source, CustomerAccessVerifier verifier,
            CustomerRequestAdmission requests, Clock clock, String environment) {
        this.source = Objects.requireNonNull(source); this.verifier = Objects.requireNonNull(verifier);
        this.requests = Objects.requireNonNull(requests); this.clock = Objects.requireNonNull(clock);
        if (!Set.of("LOCAL", "TEST").contains(environment)) throw new IllegalArgumentException("PRICING_ENVIRONMENT_REQUIRED");
        this.environment = environment; store = new JdbcIdentitySessionStore(source, IdentitySessionStorage.PRICING);
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(3);
    }

    @Override public <T> T execute(String encodedAccess, UUID request, Function<Context, T> work) {
        return execute(encodedAccess, request, work, true);
    }

    /** Authentication-only lookup exposes no scoped data and does not duplicate the command's read audit. */
    public UUID authenticate(String encodedAccess, UUID request) {
        return execute(encodedAccess, request, Context::accountId, false);
    }

    private <T> T execute(String encodedAccess, UUID request, Function<Context, T> work, boolean audit) {
        if (request == null || work == null || current.get() != null) throw failure(Code.SESSION_INVALID);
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
                var state = new State(request, claim, account, session, rows(account.id())); current.set(state);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { verify(state); }
                });
                try {
                    requireCurrent(state); T value = work.apply(state); requireCurrent(state);
                    if (state.meaningful) tx.recordActivity(session, session.activity(account, IdentitySession.Activity.USER_ACTION, clock.instant()));
                    if (audit) jdbc.query("SELECT identity.audit_pricing_admission(?,?,?,?)", row -> {}, request, account.id(), session.id(), state.version);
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
        Boolean admitted = jdbc.queryForObject("""
            SELECT identity.local_staff_environment_matches(?) AND identity.local_admin_environment_matches(?)
             AND identity.pricing_staff_eligible(?) AND EXISTS(
              SELECT 1 FROM identity.auth_session s JOIN identity.user_account a ON a.id=s.account_id
              WHERE s.id=? AND s.account_id=? AND s.audience='PRICING' AND s.revoked_at IS NULL
               AND s.auth_version=a.auth_version AND a.auth_version=?
               AND s.absolute_expires_at>? AND s.idle_expires_at>? AND s.created_at<=? AND s.last_activity_at<=?)
            """, Boolean.class, environment, environment, state.account.id(), state.session.id(), state.account.id(), state.claim.authVersion(),
                Timestamp.from(clock.instant()), Timestamp.from(clock.instant()), Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
        if (!Boolean.TRUE.equals(admitted) || !state.rows.equals(rows(state.account.id()))) throw failure(Code.SESSION_INVALID);
    }

    @Override public void requireCurrent(Context context, Object physicalTransactionResource) {
        requireCurrent(context);
        if (physicalTransactionResource == null || physicalTransactionResource != current.get().resource) throw failure(Code.SESSION_INVALID);
    }

    private List<Row> rows(UUID account) {
        var stamp = Timestamp.from(clock.instant());
        var rows = jdbc.query("""
            SELECT id,service_code,dataset_version,origin_code,destination_code,permission,version,effective_from,effective_to
            FROM identity.pricing_capability WHERE account_id=? AND state='ACTIVE'
             AND effective_from<=? AND created_at<=? AND effective_to>?
             AND merchant.pricing_publication_scope_bound(service_code,dataset_version,origin_code,destination_code)
            ORDER BY id LIMIT 129
            """, (row, index) -> new Row(row.getObject(1, UUID.class), new Scope(row.getString(2), row.getString(3), row.getString(4), row.getString(5)),
                Permission.valueOf(row.getString(6)), row.getLong(7), row.getTimestamp(8).toInstant(), row.getTimestamp(9).toInstant()), account, stamp, stamp, stamp);
        if (rows.size() > 128) throw failure(Code.SERVICE_UNAVAILABLE);
        return rows;
    }

    private static Failure failure(Code code) { return new Failure(code); }
}

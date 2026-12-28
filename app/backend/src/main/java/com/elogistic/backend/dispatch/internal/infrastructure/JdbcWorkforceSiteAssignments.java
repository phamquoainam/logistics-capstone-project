package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupStationReceiving;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;
import static com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Code.*;

/** Dispatch canonical facts, narrow owner functions and the caller's exact physical transaction. */
@Component @Profile("customer")
public final class JdbcWorkforceSiteAssignments implements WorkforceSiteAssignments {
    private final DataSource source;private final JdbcTemplate jdbc;
    private final boolean pickupReceiving;
    private final boolean pickupCollection;
    private final boolean codCollection;
    private final Set<String> isolatedPermissions;
    private static final Set<String> LEGACY_SITE_PERMISSIONS = Set.of("SITE_READ","STATION_INTAKE","STATION_INVENTORY_READ","STATION_SORT_WRITE","STATION_MANIFEST_READ","STATION_MANIFEST_WRITE","STATION_MANIFEST_SEAL","TRANSFER_READ","TRANSFER_PREPARE","LINEHAUL_TRIP_READ","TRANSFER_HANDOVER","LINEHAUL_HANDOVER","LINEHAUL_TRANSPORT","RECEIVING_READ","RECEIVING_CONFIRM","DELIVERY_ELIGIBILITY_READ","DELIVERY_ASSIGNMENT_READ","DELIVERY_ASSIGNMENT_WRITE","DELIVERY_RELEASE","DELIVERY_LOAD_CONFIRM","DELIVERY_CONFIRM","LINEHAUL_INCIDENT_REPORT","TRANSFER_INCIDENT_READ","TRANSFER_INCIDENT_HANDLE","TRANSFER_REROUTE");

    @org.springframework.beans.factory.annotation.Autowired
    public JdbcWorkforceSiteAssignments(DataSource source, Environment environment,
                                         ObjectProvider<PickupStationReceiving> receiving) {
        this(source, "true".equals(environment.getProperty("identity.workforce-management.enabled"))
                && "true".equals(environment.getProperty("identity.workforce-management.pickup-receiving-enabled"))
                && receiving.getIfUnique() != null, collectionRuntimeEnabled(environment, "pickup"),
                collectionRuntimeEnabled(environment, "cod"), runtimePermissions(environment));
    }

    /** Match Identity's existing opt-ins on the isolated persistent TEST composition.
     * This admits only the existing finite permission catalog; it never creates a grant. */
    static boolean collectionRuntimeEnabled(Environment env, String kind) {
        String flag = switch (kind) {
            case "pickup" -> "shipping.pilot.pickup-assignment-enabled";
            case "cod" -> "shipping.pilot.business-cod-enabled";
            default -> throw new IllegalArgumentException("UNSUPPORTED_WORKFORCE_FEATURE");
        };
        String raw = env.getProperty(flag, "false");
        if ("false".equals(raw)) return false;
        var profiles = Set.of(env.getActiveProfiles());
        if (!"true".equals(raw) || !profiles.containsAll(Set.of("customer", "identity", "postgres", "test"))
                || profiles.stream().anyMatch(p -> Set.of("production", "prod", "demo", "migration").contains(p.toLowerCase(Locale.ROOT)))
                || !"SANDBOX".equals(env.getProperty("customer.rollout"))
                || !"true".equals(env.getProperty("identity.workforce-management.enabled"))
                || !"true".equals(env.getProperty("identity.courier-native.enabled"))
                || !"true".equals(env.getProperty("identity.operations.enabled"))
                || !List.of("shipping.pilot.environment", "identity.courier-native.environment", "identity.operations.environment",
                    "identity.admin-dashboard.environment").stream().allMatch(k -> "TEST".equals(env.getProperty(k))))
            throw new IllegalStateException("WORKFORCE_COLLECTION_TEST_ONLY");
        return true;
    }

    /** Reuse the accepted persistent TEST roster; never activate Finance from unrelated feature flags. */
    static Set<String> cashierRuntimePermissions(Environment environment) {
        String enabled = environment.getProperty("identity.cashier-roster.enabled", "false");
        if ("false".equals(enabled)) return Set.of();
        var profiles = Set.of(environment.getActiveProfiles());
        if (!"true".equals(enabled) || !profiles.containsAll(Set.of("customer", "identity", "postgres", "test"))
                || profiles.stream().anyMatch(p -> Set.of("production", "prod", "demo", "migration")
                    .contains(p.toLowerCase(Locale.ROOT)))
                || !"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(environment.getProperty("customer.rollout"))
                || !"TEST".equals(environment.getProperty("identity.finance-charges.environment"))
                || !"true".equals(environment.getProperty("identity.finance-charges.enabled"))
                || !"true".equals(environment.getProperty("identity.workforce-management.enabled")))
            throw new IllegalStateException("CASHIER_ROSTER_TEST_ONLY");
        return Set.of("COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT", "COD_CASHIER_READ",
                "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE", "COD_CASHIER_ASSIGN");
    }
    static Set<String> runtimePermissions(Environment environment) {
        var permissions=new HashSet<>(cashierRuntimePermissions(environment));
        String raw=environment.getProperty("identity.workforce-management.exceptions-enabled","false");
        String returns=environment.getProperty("shipping.pilot.return-handover-enabled","false");
        if(!Set.of("true","false").contains(returns))throw new IllegalStateException("WORKFORCE_RETURN_TEST_ONLY");
        if("false".equals(raw)) {
            if("true".equals(returns))throw new IllegalStateException("WORKFORCE_RETURN_TEST_ONLY");
            return permissions;
        }
        if(!"true".equals(raw)||permissions.isEmpty())throw new IllegalStateException("WORKFORCE_EXCEPTIONS_TEST_ONLY");
        permissions.addAll(Set.of("DELIVERY_FAILURE_CONFIRM","DELIVERY_HANDBACK_CONFIRM",
                "STATION_HANDBACK_READ","STATION_HANDBACK_CONFIRM"));
        if("true".equals(returns)) {
            if(!"true".equals(environment.getProperty("shipping.pilot.courier-failure-enabled"))
                    ||!"true".equals(environment.getProperty("identity.operations.enabled"))
                    ||!"TEST".equals(environment.getProperty("identity.operations.environment"))
                    ||!"TEST".equals(environment.getProperty("identity.admin-dashboard.environment")))
                throw new IllegalStateException("WORKFORCE_RETURN_TEST_ONLY");
            permissions.add("RETURN_HANDOVER_CONFIRM");
        }
        return Set.copyOf(permissions);
    }
    public JdbcWorkforceSiteAssignments(DataSource source) { this(source, false); }
    public JdbcWorkforceSiteAssignments(DataSource source, boolean pickupReceiving) {
        this(source, pickupReceiving, false);
    }
    public JdbcWorkforceSiteAssignments(DataSource source, boolean pickupReceiving, boolean pickupCollection) {
        this(source, pickupReceiving, pickupCollection, false);
    }
    public JdbcWorkforceSiteAssignments(DataSource source, boolean pickupReceiving, boolean pickupCollection,
                                        boolean codCollection) {
        this(source, pickupReceiving, pickupCollection, codCollection, Set.of());
    }

    /** No Spring flag or profile enables BC-074 grants. */
    public static JdbcWorkforceSiteAssignments forDeliveryFailure(DataSource source) {
        return new JdbcWorkforceSiteAssignments(source, false, false, false, Set.of("DELIVERY_FAILURE_CONFIRM"));
    }

    public static JdbcWorkforceSiteAssignments forHandback(DataSource source) {
        return new JdbcWorkforceSiteAssignments(source, false, false, false,
                Set.of("DELIVERY_HANDBACK_CONFIRM", "STATION_HANDBACK_READ", "STATION_HANDBACK_CONFIRM"));
    }

    /** Isolated issuer; persistent TEST uses the separately guarded runtime catalog. */
    public static JdbcWorkforceSiteAssignments forReturnHandover(DataSource source) {
        return new JdbcWorkforceSiteAssignments(source,false,false,false,Set.of("RETURN_HANDOVER_CONFIRM"));
    }

    /** Explicit isolated wiring. No collection, failure or handback permissions. */
    public static JdbcWorkforceSiteAssignments forRemittance(DataSource source) {
        return remittance(source, false);
    }

    /** Explicit TEST composition only. No Spring wiring or additional Finance grant. */
    public static JdbcWorkforceSiteAssignments forCashierShift(DataSource source) {
        return remittance(source, true);
    }

    private static JdbcWorkforceSiteAssignments remittance(DataSource source, boolean shift) {
        var permissions = new java.util.HashSet<>(Set.of("COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT",
                "COD_CASHIER_READ", "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE"));
        if (shift) permissions.add("COD_CASHIER_ASSIGN");
        return new JdbcWorkforceSiteAssignments(source, false, false, false, permissions);
    }

    private JdbcWorkforceSiteAssignments(DataSource source, boolean pickupReceiving, boolean pickupCollection,
            boolean codCollection, Set<String> isolatedPermissions) {
        this.isolatedPermissions = Set.copyOf(isolatedPermissions);
        this.codCollection = codCollection;
        this.pickupCollection = pickupCollection;
        this.source = Objects.requireNonNull(source);
        this.pickupReceiving = pickupReceiving;
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(3);
    }

    private boolean sitePermission(Access access, String permission) {
        if (WorkforceSiteAssignments.remittancePermission(permission))
            return isolatedPermissions.contains(permission) && "TEST".equals(access.environment())
                    && (permission.startsWith("COD_CASHIER_") ? "FINANCE" : "COURIER").equals(access.purpose());
        if ("FINANCE".equals(access.purpose())) return false;
        if (LEGACY_SITE_PERMISSIONS.contains(permission)) return true;
        boolean allowed = switch (permission) {
            case "PICKUP_RECEIVING_READ", "PICKUP_RECEIVING_CONFIRM" ->
                    pickupReceiving && "OPERATIONS".equals(access.purpose());
            case "PICKUP_ASSIGNMENT_READ", "PICKUP_ASSIGNMENT_WRITE" ->
                    pickupCollection && "OPERATIONS".equals(access.purpose());
            case "PICKUP_TASK_READ", "PICKUP_CONFIRM" -> pickupCollection && "COURIER".equals(access.purpose());
            case "COD_CASHIER_ASSIGN" -> isolatedPermissions.contains(permission)
                    && "TEST".equals(access.environment()) && "OPERATIONS".equals(access.purpose());
            case "DELIVERY_FAILURE_CONFIRM" -> isolatedPermissions.contains(permission) && "COURIER".equals(access.purpose());
            case "DELIVERY_HANDBACK_CONFIRM", "STATION_HANDBACK_READ", "STATION_HANDBACK_CONFIRM" ->
                    isolatedPermissions.contains(permission) && "TEST".equals(access.environment())
                    && ("DELIVERY_HANDBACK_CONFIRM".equals(permission) ? "COURIER" : "OPERATIONS").equals(access.purpose());
            case "RETURN_HANDOVER_CONFIRM" -> isolatedPermissions.contains(permission)
                    && "TEST".equals(access.environment()) && "OPERATIONS".equals(access.purpose());
            default -> codCollection && WorkforceSiteAssignments.codPermission(permission)
                    && "COURIER".equals(access.purpose());
        };
        if (!allowed) return false;
        String environment = access.environment();
        return "LOCAL".equals(environment) || "TEST".equals(environment);
    }
    private Object current(Access access){Object resource=TransactionSynchronizationManager.getResource(source);if(resource==null||!TransactionSynchronizationManager.isActualTransactionActive())throw new Failure(SERVICE_UNAVAILABLE);access.requireCurrent(resource);return resource;}
    @Override public List<String> supportedPermissions(Access access, List<String> candidates) {
        current(access);
        return candidates.stream().filter(code -> sitePermission(access, code)).toList();
    }
    public List<Grant> list(Access access){
        Object resource=current(access);UUID target=access.accountId();jdbc.query("SELECT pg_advisory_xact_lock_shared(730021,1)",r->{});var rows=rows(target);current(access);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public void beforeCommit(boolean readOnly){if(TransactionSynchronizationManager.getResource(source)!=resource||!rows.equals(rows(target)))throw new Failure(AUTHORITY_REQUIRED);}});return rows;
    }
    private void validateGrant(Access access, GrantInput input) {
        if (input == null || input.siteId() == null || input.permission() == null
                || !sitePermission(access, input.permission()) || input.effectiveFrom() == null
                || input.effectiveTo() == null || !input.effectiveTo().isAfter(input.effectiveFrom())
                || (WorkforceSiteAssignments.receivingStationRequired(input.permission()) || "RETURN_HANDOVER_CONFIRM".equals(input.permission()))
                && (java.time.Instant.MIN.equals(input.effectiveFrom()) || java.time.Instant.MAX.equals(input.effectiveTo())))
            throw new Failure(VALIDATION_FAILED);
    }
    public Grant grant(Access access,GrantInput input){
        current(access);
        validateGrant(access,input);
        try{jdbc.queryForObject("SELECT dispatch.grant_workforce_site(?,?,?,?,?,?,?,?,?)",Object.class,access.actorId(),access.realmId(),access.operationId(),access.accountId(),access.assignmentId(),input.siteId(),input.permission(),Timestamp.from(input.effectiveFrom()),Timestamp.from(input.effectiveTo()));
            Object resource = current(access);
            if (WorkforceSiteAssignments.receivingStationRequired(input.permission())) watchReceivingStation(access, input, resource);
            return get(access);
        }
        catch(DataAccessException failure){throw translate(failure);}
    }
    @Override public void verifyCodReplay(Access access, GrantInput input) {
        if (input == null || !WorkforceSiteAssignments.codPermission(input.permission()))
            throw new Failure(VALIDATION_FAILED);
        verifyStationReplay(access, input);
    }
    @Override public void verifyStationReplay(Access access, GrantInput input) {
        Object resource = current(access);
        validateGrant(access, input);
        if (!WorkforceSiteAssignments.receivingStationRequired(input.permission())) throw new Failure(VALIDATION_FAILED);
        try {
            // Identity matched the original key, intent and payload. Replay never reissues a grant.
            jdbc.execute("SELECT pg_advisory_xact_lock_shared(730021,1)");
            watchReceivingStation(access, input, resource);
        } catch (DataAccessException failure) { throw translate(failure); }
    }

    private void watchReceivingStation(Access access, GrantInput input, Object resource) {
        // Access expires as soon as the SYSTEM callback returns. Only retain the bound facts for commit.
        var assignment = access.assignmentId();
        var account = access.accountId();
        var environment = access.environment();
        long revision = receivingStationRevision(assignment, account, environment, input);
        current(access);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (TransactionSynchronizationManager.getResource(source) != resource
                        || revision != receivingStationRevision(assignment, account, environment, input))
                    throw new Failure(AUTHORITY_REQUIRED);
            }
        });
    }

    private long receivingStationRevision(UUID assignment, UUID account, String environment, GrantInput input) {
        var versions = jdbc.query("""
                WITH observed AS (SELECT clock_timestamp() AS stamp)
                SELECT v.version FROM dispatch.operational_site_assignment a
                JOIN dispatch.carrier_site s ON s.id=a.site_id
                JOIN dispatch.carrier_site_version v ON v.site_id=s.id CROSS JOIN observed
                WHERE a.id=? AND a.account_id=? AND a.site_id=? AND a.permission=?
                  AND (a.permission IN ('COD_COLLECTION_READ','COD_COLLECTION_CONFIRM')
                       OR (a.state='ACTIVE' AND a.version=1 AND a.effective_to>stamp))
                  AND isfinite(a.effective_from) AND isfinite(a.effective_to)
                  AND a.effective_from=? AND a.effective_to=?
                  AND s.type='STATION' AND v.environment=? AND v.state='ACTIVE'
                  AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
                  AND (v.effective_to IS NULL OR v.effective_to>stamp)
                  AND v.version=(SELECT max(n.version) FROM dispatch.carrier_site_version n
                                  WHERE n.site_id=s.id AND n.effective_from<=stamp)
                """, (rs,n) -> rs.getLong(1), assignment, account, input.siteId(),
                input.permission(), Timestamp.from(input.effectiveFrom()), Timestamp.from(input.effectiveTo()),
                environment);
        if (versions.size() != 1) throw new Failure(AUTHORITY_REQUIRED);
        return versions.getFirst();
    }
    public Grant revoke(Access access,long expected){
        current(access);if(expected<1)throw new Failure(VALIDATION_FAILED);
        try{jdbc.queryForObject("SELECT dispatch.revoke_workforce_site(?,?,?,?,?,?)",Object.class,access.actorId(),access.realmId(),access.operationId(),access.accountId(),access.assignmentId(),expected);current(access);return get(access);}
        catch(DataAccessException failure){throw translate(failure);}
    }
    private Grant get(Access access){return rows(access.accountId()).stream().filter(r->r.id().equals(access.assignmentId())).findFirst().orElseThrow(()->new Failure(SERVICE_UNAVAILABLE));}
    private List<Grant> rows(UUID account){return List.copyOf(jdbc.query("SELECT id,account_id,site_id,permission,state,effective_from,effective_to,version FROM dispatch.operational_site_assignment WHERE account_id=? ORDER BY site_id,permission,id",(r,n)->new Grant(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getString(4),r.getString(5),r.getTimestamp(6).toInstant(),r.getTimestamp(7).toInstant(),r.getLong(8)),account));}
    private static Failure translate(DataAccessException failure){String message=Objects.toString(failure.getMostSpecificCause().getMessage(),"");var code=message.contains("AUTHORITY_REQUIRED")?AUTHORITY_REQUIRED:message.contains("RESOURCE_NOT_FOUND")?RESOURCE_NOT_FOUND:message.contains("PRECONDITION_STALE")?PRECONDITION_STALE:message.contains("STATE_CONFLICT")||message.contains("SITE_ASSIGNMENT_INVALID")||message.contains("duplicate key")?STATE_CONFLICT:SERVICE_UNAVAILABLE;return new Failure(code);}
}

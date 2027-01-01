package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CustomerReturnRequests.Access;
import com.elogistic.backend.orders.api.PreIntakeCancellations;
import com.elogistic.backend.orders.api.CustomerCancellations;
import com.elogistic.backend.orders.api.CustomerReturnRequests.Requester;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.util.*;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit TEST cancellation composition. Existing physical/financial owners remain authoritative. */
public final class JdbcPreIntakeCancellations implements PreIntakeCancellations, CustomerCancellations {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;
    private final String databaseBinding;

    public JdbcPreIntakeCancellations(DataSource source, String environment, BooleanSupplier enabled) {
        this(source,environment,enabled,null);
    }

    public JdbcPreIntakeCancellations(DataSource source, String environment, BooleanSupplier enabled,
                                      String databaseBinding) {
        if (!"TEST".equals(environment) || (databaseBinding!=null
                && !databaseBinding.matches("argopost_admin_uat_[a-f0-9]{12}"))) throw unavailable();
        this.databaseBinding=databaseBinding;
        this.source=Objects.requireNonNull(source);
        this.enabled=Objects.requireNonNull(enabled);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    /** Called by the authorized Intake owner before any physical write. Never authorizes Intake. */
    @Override public void requireNotCancelled(Object resource, UUID shipment, List<UUID> parcels) {
        requireTransaction(resource);
        lockAndCheck(shipment,CustomerCancellations.ordered(parcels));
        if (cancelled(shipment)) throw new IllegalStateException("SHIPMENT_CANCELLED");
        requireTransaction(resource);
    }

    private boolean lockAndCheck(UUID shipment, List<UUID> parcels) {
        jdbc.execute("SELECT pg_advisory_xact_lock(730021,1)");
        // Only V123 also admits covered COD Drop-off. Pickup owns its separate cancellation receipt.
        // Prove that exclusion without blocking their ordinary Intake or status read.
        var rows=jdbc.query("""
                SELECT p.id, (s.xmin::text::bigint>coalesce(scope.boundary,g.xmin::text::bigint)
                    AND s.xmin<>pg_current_xact_id()::xid
                    AND (to_jsonb(q)->>'cod_selection' IS NULL OR scope.boundary IS NOT NULL)
                    AND to_jsonb(q)->>'pickup_selection' IS NULL
                    AND nullif(btrim(q.drop_off_code),'') IS NOT NULL) AS eligible
                FROM orders.pilot_shipment s
                JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
                JOIN orders.pilot_parcel p ON p.shipment_id=s.id
                JOIN pg_proc g ON g.oid='orders.guard_shipment_action()'::regprocedure
                CROSS JOIN LATERAL (SELECT substring(obj_description(g.oid,'pg_proc')
                     FROM '^V123 PRE_INTAKE_CANCEL_TEST ([0-9]{1,10})$')::bigint AS boundary) scope
                WHERE s.id=? AND s.booking_state='CONFIRMED' AND s.xmin<>pg_current_xact_id()::xid
                  AND (current_database() ~ '^task_c_[a-f0-9]{32}$' OR current_database()=?)
                  AND pg_current_xact_id()::text::bigint<4294967296 AND g.xmin::text::bigint>2
                  AND (obj_description(g.oid,'pg_proc')='V95.21 PRE_INTAKE_CANCEL_TEST'
                       OR (scope.boundary>2 AND scope.boundary<g.xmin::text::bigint))
                  AND NOT g.prosecdef AND NOT has_function_privilege(g.oid,'EXECUTE')
                  AND (SELECT count(*) FROM pg_trigger t WHERE t.tgfoid=g.oid AND t.tgenabled='O'
                        AND t.tgname IN ('action_request','action_item','action_complete',
                                         'immutable_action','immutable_action_item'))=5
                  AND NOT EXISTS (SELECT FROM orders.pilot_parcel x WHERE x.shipment_id=s.id AND NOT EXISTS (
                    SELECT FROM orders.delivery_restriction_revision r
                    WHERE r.shipment_id=x.shipment_id AND r.parcel_id=x.id AND r.revision=1
                      AND r.source_kind='BOOKING_BASELINE' AND r.policy_version='1'
                      AND r.policy_reference=CASE
                        WHEN to_jsonb(q)->>'cod_selection' IS NULL AND s.quote_snapshot->'codSelection' IS NULL
                          THEN 'M3-OPS09A-LOCAL-20261204'
                        WHEN s.owner_type='BUSINESS' AND s.quote_snapshot->'codSelection'=to_jsonb(q)->'cod_selection'
                          AND s.quote_snapshot->'codSelection'->>'policyVersion'='BUSINESS_COD_CASH_V1'
                          THEN 'BUSINESS_COD_CASH_V1'
                        WHEN scope.boundary IS NOT NULL AND s.owner_type='PERSONAL'
                          AND s.quote_snapshot->'codSelection'=to_jsonb(q)->'cod_selection'
                          AND s.quote_snapshot->'codSelection'->>'policyVersion'='PERSONAL_COD_CASH_V1'
                          THEN 'PERSONAL_COD_CASH_V1'
                      END))
                ORDER BY p.id
                """,(rs,n)->Map.entry(rs.getObject(1,UUID.class),rs.getBoolean(2)),shipment,databaseBinding);
        if (!parcels.equals(rows.stream().map(Map.Entry::getKey).toList())) throw unavailable();
        return rows.stream().allMatch(Map.Entry::getValue);
    }

    private boolean cancelled(UUID shipment) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM orders.shipment_action_revision
                    WHERE shipment_id=? AND kind='CANCEL' AND decision='CANCELLED')
                """,Boolean.class,shipment));
    }

    @Override public Optional<Status> status(StatusAccess access, UUID shipment) {
        var resource=TransactionSynchronizationManager.getResource(source);
        requireTransaction(resource);
        var principal=Objects.requireNonNull(access.requireCurrent(resource,shipment,null));
        var facilities=jdbc.query("""
                SELECT facility_id FROM orders.pilot_shipment
                WHERE id=? AND ((? AND owner_type='PERSONAL' AND owner_id=?)
                  OR (owner_type='BUSINESS' AND organization_id=?))
                """,(rs,n)->rs.getObject(1,UUID.class),shipment,principal.organization()==null,
                principal.account(),principal.organization());
        if(facilities.size()!=1)throw new NotVisible();
        var who=Objects.requireNonNull(access.requireCurrent(resource,shipment,facilities.getFirst()));
        if(!principal.account().equals(who.account()) || !Objects.equals(principal.organization(),who.organization()))throw unavailable();
        if(who.organization()!=null){
            jdbc.execute("SELECT pg_advisory_xact_lock(730023,1)");
            jdbc.execute("SELECT pg_advisory_xact_lock(730022,1)");
            jdbc.execute("SELECT pg_advisory_xact_lock(730035,1)");
        }
        var parcels=CustomerCancellations.ordered(jdbc.queryForList(
                "SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",UUID.class,shipment));
        lockAndCheck(shipment,parcels);
        var rows=jdbc.query("""
                SELECT revision_id,recorded_at,xmin<>pg_current_xact_id()::xid AS committed,audit_id
                FROM orders.shipment_action_revision
                WHERE shipment_id=? AND kind='CANCEL' AND decision='CANCELLED'
                """,(rs,n)->{
                    if(!rs.getBoolean(3) || rs.getObject(4)==null)throw unavailable();
                    return new Status("CANCELLED",rs.getObject(1,UUID.class),rs.getTimestamp(2).toInstant());
                },shipment);
        if(rows.size()>1)throw unavailable();
        if(!rows.isEmpty() && !parcels.equals(jdbc.queryForList("""
                SELECT parcel_id FROM orders.shipment_action_item
                WHERE revision_id=? AND shipment_id=? ORDER BY parcel_id
                """,UUID.class,rows.getFirst().id(),shipment)))throw unavailable();
        if(!who.equals(access.requireCurrent(resource,shipment,facilities.getFirst())))throw unavailable();
        requireTransaction(resource);
        return rows.stream().findFirst();
    }

    /** A missing committed receipt never issues a new cancellation. */
    public Optional<Receipt> receipt(Access access, Command command) {
        return Optional.ofNullable(resolve(access,command,false));
    }

    public Receipt cancel(Access access, Command command) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            return resolve(access,command,true);
        } catch (RuntimeException | Error failure) {
            // The final action check can reject after both the revision and its items were staged.
            // A caller mapping that exception must never commit those rows.
            holder.setRollbackOnly();
            if (failure instanceof org.springframework.dao.DataAccessException db
                    && db.getMostSpecificCause() instanceof java.sql.SQLException sql
                    && "23514".equals(sql.getSQLState()) && sql.getMessage()!=null
                    && sql.getMessage().contains("CANCEL_NOT_ELIGIBLE")) throw new Ineligible(db);
            throw failure;
        }
    }

    private Receipt resolve(Access access, Command command, boolean create) {
        var resource=TransactionSynchronizationManager.getResource(source);
        requireTransaction(resource);
        var who=Objects.requireNonNull(access.requireCurrent(resource,command.shipment()));
        // Match the Merchant/claim writer order before acquiring the physical Intake lock.
        if (who.organization()!=null) {
            jdbc.execute("SELECT pg_advisory_xact_lock(730023,1)");
            jdbc.execute("SELECT pg_advisory_xact_lock(730022,1)");
            jdbc.execute("SELECT pg_advisory_xact_lock(730035,1)");
        }
        // Check the immutable Booking scope before comparing any caller-supplied parcel set.
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM orders.pilot_shipment s WHERE s.id=?
                    AND ((? AND s.owner_type='PERSONAL' AND s.owner_id=?)
                    OR (s.owner_type='BUSINESS' AND s.organization_id=? AND s.facility_id=?)))
                """,Boolean.class,command.shipment(),who.organization()==null,who.account(),
                who.organization(),who.facility()))) throw new NotVisible();
        boolean eligible=lockAndCheck(command.shipment(),command.parcels());
        var digest=digest(who,command);
        var prior=jdbc.query("""
                SELECT revision_id,recorded_at,kind,decision,shipment_id,content_digest,
                       xmin<>pg_current_xact_id()::xid
                FROM orders.shipment_action_revision WHERE actor_id=? AND original_key=?
                """,rs->{
            if (!rs.next()) return null;
            if (!"CANCEL".equals(rs.getString(3)) || !"CANCELLED".equals(rs.getString(4))
                    || !command.shipment().equals(rs.getObject(5,UUID.class))
                    || !MessageDigest.isEqual(digest,rs.getBytes(6)) || !rs.getBoolean(7))
                throw new IllegalStateException("CANCEL_KEY_CONFLICT");
            return new Receipt(rs.getObject(1,UUID.class),rs.getTimestamp(2).toInstant());
        },who.account(),command.originalKey());
        if (!who.equals(access.requireCurrent(resource,command.shipment()))) throw unavailable();
        requireTransaction(resource);
        if (prior!=null) {
            if (!command.parcels().equals(jdbc.queryForList("""
                    SELECT parcel_id FROM orders.shipment_action_item
                    WHERE revision_id=? AND shipment_id=? ORDER BY parcel_id
                    """,UUID.class,prior.id(),command.shipment()))) throw unavailable();
            return prior;
        }
        if (!create) return null;
        if (!eligible) throw new Ineligible(new IllegalStateException("CANCEL_COHORT_EXCLUDED"));
        if (cancelled(command.shipment())) throw new IllegalStateException("SHIPMENT_CANCELLED");
        jdbc.queryForObject("SELECT set_config('argopost.cancel_session',?,true)",String.class,who.session().toString());
        var receipt=jdbc.queryForObject("""
                INSERT INTO orders.shipment_action_revision(action_id,revision,kind,shipment_id,current_booking_ref,
                    source_ref,source_version,reason_code,decision,requester_id,actor_id,original_key,content_digest,audit_id)
                SELECT ?,1,'CANCEL',s.id,coalesce(p.operation_key,b.operation_key),
                    coalesce(s.draft_id,s.organization_preparation_id),s.draft_version,
                    'CUSTOMER_REQUEST','CANCELLED',?,?,?,?,?
                FROM orders.pilot_shipment s
                LEFT JOIN orders.pilot_booking_receipt p ON p.shipment_id=s.id AND p.quote_id=s.quote_id
                LEFT JOIN orders.organization_booking_receipt b ON b.target_id=s.id AND b.quote_id=s.quote_id
                    AND b.organization_id=s.organization_id AND b.facility_id=s.facility_id
                WHERE s.id=? AND ((? AND s.owner_type='PERSONAL' AND s.owner_id=?)
                    OR (s.owner_type='BUSINESS' AND s.organization_id=? AND s.facility_id=?))
                RETURNING revision_id,recorded_at
                """,(rs,n)->new Receipt(rs.getObject(1,UUID.class),rs.getTimestamp(2).toInstant()),
                UUID.randomUUID(),who.account(),who.account(),command.originalKey(),digest,UUID.randomUUID(),
                command.shipment(),who.organization()==null,who.account(),who.organization(),who.facility());
        for (UUID parcel:command.parcels()) {
            if (jdbc.update("""
                    INSERT INTO orders.shipment_action_item(revision_id,shipment_id,parcel_id,restriction_revision)
                    VALUES (?,?,?,1)
                    """,receipt.id(),command.shipment(),parcel)!=1) throw unavailable();
        }
        if (!who.equals(access.requireCurrent(resource,command.shipment()))) throw unavailable();
        // CustomerAdmission closes its public callback before physical commit.
        // The deferred SQL guard checks the locked session and scope independently.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                requireTransaction(resource);
                if (readOnly || !cancelled(command.shipment())) throw unavailable();
            }
        });
        return receipt;
    }

    private void requireTransaction(Object resource) {
        if (!(resource instanceof ConnectionHolder holder) || !enabled.getAsBoolean()
                || resource!=TransactionSynchronizationManager.getResource(source) || holder.isRollbackOnly()
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
        try {
            var c=holder.getConnection();
            if (c.getAutoCommit() || c.isReadOnly() || c.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (java.sql.SQLException e) { throw unavailable(); }
    }

    private static byte[] digest(Requester who, Command command) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(("CANCEL/1/"+who.account()+"/"
                    +who.organization()+"/"+who.facility()+"/"+command.shipment()+"/"+command.parcels())
                    .getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) { throw unavailable(); }
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("CANCEL_SOURCE_UNAVAILABLE"); }
}

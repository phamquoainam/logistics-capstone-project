package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Source-bound metadata component. Reuses the existing workspace engine; no copied
 * RBAC policy, native identity impersonation, new issuer or database privilege. */
public final class JdbcShipmentNoticeRecipients implements ShipmentNoticeRecipients {
    private final DataSource source;private final JdbcTemplate jdbc;private final BusinessWorkspaces workspaces;
    private final boolean enabled;private final String environment;
    public JdbcShipmentNoticeRecipients(DataSource source,BusinessWorkspaces workspaces,boolean enabled,String environment){
        this.source=Objects.requireNonNull(source);this.jdbc=new JdbcTemplate(source);this.workspaces=Objects.requireNonNull(workspaces);this.enabled=enabled;this.environment=Objects.requireNonNull(environment);
    }
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    private ConnectionHolder physical(Access access, UUID org) {
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!enabled||access==null||!id(org)||!TransactionSynchronizationManager.isActualTransactionActive()||!(resource instanceof ConnectionHolder holder))throw new Unavailable();
        try{if(holder.getConnection().getAutoCommit()||holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new Unavailable();}
        catch(SQLException unavailable){throw new Unavailable();}
        return holder;
    }
    private ConnectionHolder currentResource(Access access, UUID org) {
        var holder = physical(access, org);
        access.requireCurrent(holder, org);
        return holder;
    }
    @Override public Optional<UUID> initialOwnerReference(Access access,UUID org){
        Object resource=currentResource(access,org);
        try{
            // Discovery preserves the immutable initial-Owner reference even
            // after suspension/revocation, so an already queued notice can be
            // blocked for that same subject. This grants no current membership:
            // current() still uses genuine BusinessWorkspaces authorization.
            var found=jdbc.query("SELECT m.account_id FROM merchant.organization o JOIN merchant.membership m ON m.id=o.initial_owner_membership_id AND m.organization_id=o.id WHERE o.id=? AND o.environment=? AND m.role='OWNER'",(r,n)->r.getObject(1,UUID.class),org,environment);
            if(found.size()>1||found.stream().anyMatch(value->!id(value)))throw new Unavailable();
            if(currentResource(access,org)!=resource)throw new Unavailable();return found.stream().findFirst();
        }catch(DataAccessException unavailable){throw new Unavailable();}
    }
    @Override public boolean current(Access access, UUID org, UUID recipient, UUID facility) {
        var resource = currentResource(access, org);
        var connection = resource.getConnection();
        var thread = Thread.currentThread();
        if (!id(recipient) || facility != null && !id(facility)) throw new Unavailable();
        if (!access.eligibleAccount(recipient)) {
            if (currentResource(access, org) != resource) throw new Unavailable();
            return false;
        }
        var owner = initialOwnerReference(access, org);
        if (owner.isEmpty() || !owner.get().equals(recipient)) return false;

        // Discovery just revalidated the full source. Bound this derived access
        // to one synchronous, locked workspace read. Internal scope checks must
        // not recursively rediscover the Shipment via Identity. No eligibility
        // result is cached; consult the real Identity view for the exact owner.
        class WorkspaceRead implements BusinessWorkspaces.Access {
            private boolean live = true;

            @Override public void requireCurrent() {
                if (!live || Thread.currentThread() != thread || physical(access, org) != resource
                        || resource.getConnection() != connection) throw new Unavailable();
            }
            @Override public UUID accountId() { requireCurrent(); return recipient; }
            @Override public boolean eligibleAccount(UUID value) {
                requireCurrent();
                if (!recipient.equals(value)) throw new Unavailable();
                return access.eligibleAccount(value);
            }
        }
        var read = new WorkspaceRead();
        boolean allowed;
        try {
            read.requireCurrent();
            allowed = workspaces.inOrganization(read, org, scope -> {
                // The workspace lock may have waited. Recheck the owning
                // proof after admission, before using any permission.
                read.requireCurrent();
                access.requireCurrent(resource, org);
                scope.requireInitialOwner();
                scope.requireActiveFacility(facility);
                boolean permitted = scope.permits("shipment.draft.read", facility);
                scope.requireCurrent();
                return permitted;
            });
        } catch (BusinessWorkspaces.Failure failure) {
            if (!"BUSINESS_CONTEXT_UNAVAILABLE".equals(failure.getMessage())) throw new Unavailable();
            allowed = false;
        } catch (DataAccessException failure) {
            throw new Unavailable();
        } finally {
            read.live = false;
        }
        // Recheck even on denial so an outage cannot become a permanent block.
        if (Thread.currentThread() != thread || currentResource(access, org) != resource
                || resource.getConnection() != connection) throw new Unavailable();
        return allowed;
    }
}

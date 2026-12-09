package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.domain.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V3/V4 runtime DML, same DataSource/administration-lock protocol as Grant/Provision/Activation. */
public final class JdbcIdentitySessionStore implements IdentitySessionStore {
    private final JdbcIdentityGrantStore store;
    private final JdbcTemplate jdbc;
    private final IdentitySessionStorage storage;
    private final AdminSessionPolicy adminPolicy;
    public JdbcIdentitySessionStore(DataSource runtime) {this(runtime,IdentitySessionStorage.SYSTEM);}
    public JdbcIdentitySessionStore(DataSource runtime,IdentitySessionStorage storage) {
        this(runtime,storage,AdminSessionPolicy.disabled(runtime));
    }
    public JdbcIdentitySessionStore(DataSource runtime,AdminSessionPolicy adminPolicy){this(runtime,IdentitySessionStorage.SYSTEM,adminPolicy);}
    public JdbcIdentitySessionStore(DataSource runtime,IdentitySessionStorage storage,AdminSessionPolicy adminPolicy) {
        this.storage=Objects.requireNonNull(storage);this.adminPolicy=Objects.requireNonNull(adminPolicy);store=new JdbcIdentityGrantStore(runtime,storage);jdbc=new JdbcTemplate(runtime);
    }
    // One canonical Customer eligibility predicate for native admission and
    // exact-reference worker reads. It grants no Shipment/Merchant authority.
    private static final String CUSTOMER_ELIGIBLE = "c.status='ACTIVE' AND c.exact_email=a.email COLLATE \"C\" AND a.email_verified AND a.status='ACTIVE'";
    static boolean customerEligible(JdbcTemplate jdbc,UUID account) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM identity.customer_identifier c JOIN identity.user_account a ON a.id=c.account_id WHERE a.id=? AND "+CUSTOMER_ELIGIBLE+")",Boolean.class,account));
    }
    record CustomerState(UUID id,long version,boolean eligible) {}
    static List<CustomerState> lockedCustomerStates(JdbcTemplate jdbc,List<UUID> sorted) {
        String slots=String.join(",",Collections.nCopies(sorted.size(),"?"));
        return jdbc.query("SELECT a.id,a.auth_version,EXISTS(SELECT 1 FROM identity.customer_identifier c WHERE c.account_id=a.id AND "+CUSTOMER_ELIGIBLE+") AS eligible FROM identity.user_account a WHERE a.id IN ("+slots+") ORDER BY a.id::text FOR UPDATE OF a",
            (r,n)->new CustomerState(r.getObject(1,UUID.class),r.getLong(2),r.getBoolean(3)),sorted.toArray());
    }
    private static Timestamp stamp(Instant t) {return Timestamp.from(t);}
    private static void one(int count) {if(count!=1)throw new IllegalStateException("SESSION_WRITE_REJECTED");}
    @Override public <T>T transaction(Function<Transaction,T> work) {
        // Session must own the physical commit before returning a result or replay denial.
        // Synchronization or pre-bound resources also make ownership ambiguous: fail closed.
        // Do not suspend, commit or roll back any caller-owned transaction/resource.
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.getResourceMap().isEmpty()) {
            throw new IllegalStateException("SESSION_TRANSACTION_OWNERSHIP_REQUIRED");
        }
        return store.transaction(a->work.apply(new Transaction() {
            public IdentityGrantStore.Transaction accounts() {return a;}
            public Optional<UUID> findUsername(String username) {
                if(storage==IdentitySessionStorage.FINANCE)return jdbc.query("SELECT s.account_id FROM identity.local_staff_principal s WHERE s.exact_email=? AND identity.finance_staff_eligible(s.account_id)",(r,n)->r.getObject(1,UUID.class),username).stream().findFirst();
                if(storage==IdentitySessionStorage.COURIER)return jdbc.query("SELECT s.account_id FROM identity.local_staff_principal s WHERE s.exact_email=? AND identity.courier_staff_eligible(s.account_id)",(r,n)->r.getObject(1,UUID.class),username).stream().findFirst();
                if(storage==IdentitySessionStorage.PRICING)return jdbc.query("SELECT s.account_id FROM identity.local_staff_principal s WHERE s.exact_email=? AND identity.pricing_staff_eligible(s.account_id)",(r,n)->r.getObject(1,UUID.class),username).stream().findFirst();
                if(storage==IdentitySessionStorage.OPS)return jdbc.query("SELECT s.account_id FROM identity.local_staff_principal s WHERE s.exact_email=? AND identity.operations_staff_eligible(s.account_id)",(r,n)->r.getObject(1,UUID.class),username).stream().findFirst();
                if(storage==IdentitySessionStorage.STAFF)return jdbc.query("SELECT s.account_id FROM identity.local_staff_principal s WHERE s.exact_email=? AND identity.support_staff_eligible(s.account_id)",(r,n)->r.getObject(1,UUID.class),username).stream().findFirst();
                if(storage==IdentitySessionStorage.CUSTOMER)return jdbc.query("SELECT c.account_id FROM identity.customer_identifier c JOIN identity.user_account a ON a.id=c.account_id WHERE c.exact_email=? AND c.status='ACTIVE' AND c.exact_email=a.email COLLATE \"C\" AND a.email_verified AND a.status='ACTIVE'",(r,n)->r.getObject(1,UUID.class),username).stream().findFirst();
                return jdbc.query("SELECT id FROM identity.user_account WHERE username=?",(r,n)->r.getObject(1,UUID.class),username).stream().findFirst();}
            public String passwordVerifier(UUID account) {return jdbc.queryForObject("SELECT password_hash FROM identity.user_account WHERE id=?",String.class,account);}
            public boolean eligibleRealm(UUID account) {
                if(storage==IdentitySessionStorage.FINANCE)return Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.finance_staff_eligible(?)",Boolean.class,account));
                if(storage==IdentitySessionStorage.COURIER)return Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.courier_staff_eligible(?)",Boolean.class,account));
                if(storage==IdentitySessionStorage.PRICING)return Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.pricing_staff_eligible(?)",Boolean.class,account));
                if(storage==IdentitySessionStorage.OPS)return Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.operations_staff_eligible(?)",Boolean.class,account));
                if(storage==IdentitySessionStorage.STAFF)return Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.support_staff_eligible(?)",Boolean.class,account));
                if(storage==IdentitySessionStorage.CUSTOMER)return customerEligible(jdbc,account);
                // Bounded approved Identity Management pair only; external owner authority is not invented.
                return Boolean.TRUE.equals(jdbc.queryForObject("SELECT count(*)=1 AND COALESCE(bool_and(g.role_code='IDENTITY_MANAGEMENT' AND g.scope_type='IDENTITY' AND r.status='ACTIVE'),FALSE) FROM identity.account_grant g LEFT JOIN identity.realm r ON r.id=g.identity_realm_id WHERE g.account_id=?",Boolean.class,account))||adminPolicy.current(account).isPresent();
            }
            public Optional<Refresh> findRefresh(byte[] digest) {
                return jdbc.query("SELECT r.id,r.session_id,r.expires_at,r.consumed_at,r.revoked_at FROM "+storage.refresh+" r JOIN "+storage.session+" s ON s.id=r.session_id WHERE r.token_hash=? AND "+storage.audiencePredicate("s")+" FOR UPDATE OF r",(r,n)->{
                    var consumed=r.getTimestamp(4);var revoked=r.getTimestamp(5);
                    return new Refresh(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getTimestamp(3).toInstant(),consumed==null?null:consumed.toInstant(),revoked==null?null:revoked.toInstant());
                },digest).stream().findFirst();
            }
            public Optional<RefreshFamily> family(IdentitySession session) {
                var rows=jdbc.query("SELECT r.id,r.consumed_at,r.revoked_at,r.expires_at FROM "+storage.refresh+" r JOIN "+storage.session+" s ON s.id=r.session_id WHERE r.session_id=? AND "+storage.audiencePredicate("s"),(r,n)->new Refresh(r.getObject(1,UUID.class),session.id(),r.getTimestamp(4).toInstant(),r.getTimestamp(2)==null?null:r.getTimestamp(2).toInstant(),r.getTimestamp(3)==null?null:r.getTimestamp(3).toInstant()),session.id());
                var live=rows.stream().filter(r->r.consumedAt()==null && r.revokedAt()==null).toList();
                if(live.size()!=1 || live.get(0).expiresAt().isAfter(session.absoluteExpiresAt()))return Optional.empty();
                Set<UUID> consumed=new HashSet<>();rows.stream().filter(r->r.consumedAt()!=null).forEach(r->consumed.add(r.id()));
                return Optional.of(new RefreshFamily(session.id(),live.get(0).id(),live.get(0).expiresAt(),consumed,RefreshFamily.State.ACTIVE));
            }
            public void insertSession(IdentitySession s) {
                String column=storage==IdentitySessionStorage.CUSTOMER?"":",audience";
                String value=storage==IdentitySessionStorage.CUSTOMER?"":",'"+storage.name()+"'";
                one(jdbc.update("INSERT INTO "+storage.session+"(id,account_id,auth_version,created_at,absolute_expires_at,last_activity_at,idle_expires_at"+column+") VALUES (?,?,?,?,?,?,?"+value+")",s.id(),s.accountId(),s.authVersion(),stamp(s.createdAt()),stamp(s.absoluteExpiresAt()),stamp(s.lastActivityAt()),stamp(s.idleExpiresAt())));
            }
            public void insertRefresh(UUID id,UUID predecessor,IdentitySession s,byte[] hash,Instant now) {
                one(jdbc.update("INSERT INTO "+storage.refresh+"(id,session_id,token_hash,predecessor_id,issued_at,expires_at) SELECT ?,s.id,?,?,?,? FROM "+storage.session+" s WHERE s.id=? AND "+storage.audiencePredicate("s"),id,hash,predecessor,stamp(now),stamp(s.absoluteExpiresAt()),s.id()));
            }
            public void consumeRefresh(UUID id,Instant now) {one(jdbc.update("UPDATE "+storage.refresh+" SET consumed_at=? WHERE id=? AND consumed_at IS NULL AND revoked_at IS NULL AND expires_at>? AND session_id IN (SELECT id FROM "+storage.session+" WHERE "+storage.audiencePredicate("")+")",stamp(now),id,stamp(now)));}
            public boolean revokeFamily(UUID id,Instant now) {
                int session=jdbc.update("UPDATE "+storage.session+" SET revoked_at=? WHERE id=? AND revoked_at IS NULL AND "+storage.audiencePredicate(""),stamp(now),id);
                int tokens=jdbc.update("UPDATE "+storage.refresh+" SET revoked_at=? WHERE session_id=? AND revoked_at IS NULL AND session_id IN (SELECT id FROM "+storage.session+" WHERE "+storage.audiencePredicate("")+")",stamp(now),id);
                return session>0 || tokens>0;
            }
            public void recordActivity(IdentitySession before,IdentitySession after) {
                one(jdbc.update("UPDATE "+storage.session+" SET last_activity_at=?,idle_expires_at=? WHERE id=? AND account_id=? AND auth_version=? AND revoked_at IS NULL AND last_activity_at=? AND idle_expires_at=? AND absolute_expires_at=? AND "+storage.audiencePredicate(""),
                    stamp(after.lastActivityAt()),stamp(after.idleExpiresAt()),before.id(),before.accountId(),before.authVersion(),stamp(before.lastActivityAt()),stamp(before.idleExpiresAt()),stamp(before.absoluteExpiresAt())));
            }
            public void audit(UUID account,UUID request,String event,Instant now) {
                if(!Set.of("IDENTITY_LOGIN","IDENTITY_REFRESH","IDENTITY_REFRESH_REPLAY","IDENTITY_LOGOUT").contains(event))throw new IllegalArgumentException("SESSION_EVENT_INVALID");
                boolean customer=storage==IdentitySessionStorage.CUSTOMER;
                boolean staff=storage==IdentitySessionStorage.STAFF||storage==IdentitySessionStorage.OPS||storage==IdentitySessionStorage.PRICING||storage==IdentitySessionStorage.COURIER||storage==IdentitySessionStorage.FINANCE;
                String recorded=staff?"STAFF_"+event.substring("IDENTITY_".length()):customer?"CUSTOMER_"+event.substring("IDENTITY_".length()):event;
                one(jdbc.update("INSERT INTO identity.audit_entry(id,actor_id,target_id,event_type,source,reason,request_id,occurred_at) VALUES (?,?,?,?,?,?,?,?)",UUID.randomUUID(),account,account,recorded,staff?"IDENTITY_STAFF":customer?"IDENTITY_CUSTOMER":"IDENTITY_APPLICATION",staff?"Staff session transition":customer?"Customer session transition":"Identity session transition",request.toString(),stamp(now)));
            }
        }));
    }
}

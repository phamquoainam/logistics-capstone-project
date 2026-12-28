package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments;
import com.elogistic.backend.identity.api.IdentitySessionCommands;
import com.elogistic.backend.identity.api.WorkforceCommands;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One E fixture. Same Final Station, staff and driver that just completed receiving. */
final class NativeCodFinalLease implements AutoCloseable {
    record Binding(UUID account,UUID site,String permission) {}
    interface Authority {
        Grant grant(Binding binding,Instant end);
        Grant revoke(Grant grant);
    }

    private final Authority authority;
    private final List<Grant> issued=new ArrayList<>(5);
    private boolean consumed;
    private boolean remittance;
    private boolean releaseOnly;
    private boolean revoked;
    private boolean completed;
    private boolean handedOff;
    private Instant deliveryEnd;
    NativeCodFinalLease(Authority authority){this.authority=authority;}

    static NativeCodFinalLease forFixture(AdminOnboardingPostgresFixture fixture,DataSource source,
                                           CurrentLegCommandPostgresCases.Scope scope) {
        return create(fixture,source,scope,false);
    }

    static NativeCodFinalLease forCashier(AdminOnboardingPostgresFixture fixture,DataSource source,
                                         CurrentLegCommandPostgresCases.Scope scope) {
        return create(fixture,source,scope,true);
    }

    private static NativeCodFinalLease create(AdminOnboardingPostgresFixture fixture,DataSource source,
                                             CurrentLegCommandPostgresCases.Scope scope,boolean cashier) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || !Boolean.TRUE.equals(new JdbcTemplate(source).queryForObject("""
                    SELECT current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
                      AND current_user ~ '^runtime_[a-f0-9]{32}$'
                      AND identity.local_staff_environment_matches('TEST')
                    """,Boolean.class))) throw denied();
        var admin=scope.administration();
        var workforce=cashier ? JdbcWorkforceCommands.forCashierShift(source,admin,fixture.protection())
                : new JdbcWorkforceCommands(source,admin,fixture.protection(),()->false,false,false,true);
        var sites=cashier ? JdbcWorkforceSiteAssignments.forCashierShift(source)
                : new JdbcWorkforceSiteAssignments(source,false,false,true);
        var lease=new NativeCodFinalLease(new Authority() {
            public Grant grant(Binding b,Instant until) {
                return LinehaulPlanningCommandPostgresCases.grant(source,scope.request(),b.account(),b.site(),
                        b.permission(),until,admin,workforce,sites);
            }
            public Grant revoke(Grant g) {
                Grant revoked=admin.execute(scope.request(),g.accountId(),c->{
                    var input=new WorkforceCommands.ScopeMutation(g.accountId(),g.version(),"REVOKE_SITE",
                            null,g.id(),null,null,null,cashier?"Close isolated E remittance":"Close isolated E final delivery");
                    var plan=workforce.prepareScope(c,UUID.randomUUID(),input);
                    return sites.revoke(StationSortingCommandPostgresCases.grantAccess(c,plan),g.version());
                });
                if(!Integer.valueOf(1).equals(new JdbcTemplate(source).queryForObject("""
                    SELECT count(*) FROM dispatch.operational_site_assignment
                    WHERE id=? AND account_id=? AND site_id=? AND permission=? AND state='REVOKED'
                    """,Integer.class,g.id(),g.accountId(),g.siteId(),g.permission())))throw denied();
                return revoked;
            }
        });
        lease.remittance=cashier;
        return lease;
    }

    void open(UUID staff,UUID driver,UUID site,Instant originalDeadline) {
        open(staff,driver,site,originalDeadline,false);
    }
    void openReleaseOnly(UUID staff,UUID driver,UUID site,Instant originalDeadline) {
        open(staff,driver,site,originalDeadline,true);
    }
    private void open(UUID staff,UUID driver,UUID site,Instant originalDeadline,boolean releaseOnly) {
        if(consumed || remittance) throw denied();
        this.releaseOnly=releaseOnly;
        consumed=true;
        var until=originalDeadline.truncatedTo(ChronoUnit.MICROS);
        if(staff==null || driver==null || site==null || staff.equals(driver)
                || List.of(staff,driver,site).contains(new UUID(0,0))
                || !Instant.now().isBefore(until) || until.isAfter(Instant.now().plusSeconds(900))) throw denied();
        var approved=List.of(new Binding(staff,site,"DELIVERY_RELEASE"),
                new Binding(driver,site,"DELIVERY_LOAD_CONFIRM"),new Binding(driver,site,"DELIVERY_CONFIRM"),
                new Binding(driver,site,"COD_COLLECTION_READ"),new Binding(driver,site,"COD_COLLECTION_CONFIRM"));
        issue(releaseOnly?approved.subList(0,2):approved,until);
        deliveryEnd=until;
    }

    Instant deliveryEnd() { return deliveryEnd; }

    // Every committed site grant rotates the target's auth version and revokes its sessions.
    // A new login must reflect the complete grant set for the same receiving actor.
    void requireRotated(UUID actor,UUID oldSession,long oldVersion,IdentitySessionCommands.AccessGrant current) {
        var now=Instant.now();
        long changes=issued.stream().filter(g->g.accountId().equals(actor)).count();
        if(!completed || remittance || revoked || issued.size()!=(releaseOnly?2:5) || changes==0
                || !actor.equals(current.accountId()) || current.sessionId()==null || oldSession==null
                || oldSession.equals(current.sessionId()) || current.authVersion()!=Math.addExact(oldVersion,changes)
                || !now.isBefore(current.expiresAt())
                || issued.stream().anyMatch(g->!now.isBefore(g.effectiveTo())
                        || current.issuedAt().isBefore(g.effectiveFrom()))) throw denied();
    }

    boolean closedAndVerified(){ return revoked; }

    synchronized void requireDeliveryHandoff() {
        if(!revoked || remittance || releaseOnly || handedOff)throw denied();
        handedOff=true;
    }

    void openCashier(NativeCodRemittance.Proof proof) {
        if(consumed || !remittance || proof==null || proof.end().isAfter(Instant.now().plusSeconds(900)))throw denied();
        consumed=true;
        issue(proof.consume(),proof.end());
    }

    private void issue(List<Binding> plan, Instant until) {
        for(var b:plan) {
            if(!Instant.now().isBefore(until)) throw denied();
            var g=authority.grant(b,until);
            if(g==null || g.id()==null || !b.equals(new Binding(g.accountId(),g.siteId(),g.permission()))
                    || issued.stream().anyMatch(prev->g.id().equals(prev.id()))) throw denied();
            issued.add(g);
            if(!"ACTIVE".equals(g.state()) || g.version()!=1 || !until.equals(g.effectiveTo())
                    || g.effectiveFrom()==null || g.effectiveFrom().isAfter(Instant.now())
                    || !Instant.now().isBefore(until)) throw denied();
        }
        completed=true;
    }

    @Override public void close() {
        consumed=true;
        IllegalStateException failure=null;
        for(var g:issued.reversed()){
            try {
                var r=authority.revoke(g);
                if(r==null || !g.id().equals(r.id()) || !g.accountId().equals(r.accountId())
                        || !g.siteId().equals(r.siteId()) || !g.permission().equals(r.permission())
                        || !"REVOKED".equals(r.state()) || r.version()!=g.version()+1) throw denied();
            } catch(RuntimeException | AssertionError e){
                if(failure==null) failure=new IllegalStateException("E_REVOKE_VERIFICATION_REQUIRED");
                failure.addSuppressed(e);
            }
        }
        if(completed && failure==null && issued.size()==(remittance?6:releaseOnly?2:5))revoked=true;
        issued.clear();
        if(failure!=null)throw failure;
    }
    private static IllegalStateException denied(){return new IllegalStateException("E_FINAL_AUTHORITY_REQUIRED");}
}

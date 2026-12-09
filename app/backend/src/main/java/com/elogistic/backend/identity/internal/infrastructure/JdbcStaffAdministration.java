package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.internal.application.IdentityAccessRules;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.domain.*;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.*;
import static com.elogistic.backend.identity.api.StaffAdministration.Code.*;

/** Existing verified SYSTEM request and transaction engine; no new issuer or operator credential. */
public final class JdbcStaffAdministration implements StaffAdministration {
    private final DataSource source;private final JdbcIdentityGrantStore transactions;private final JdbcTemplate jdbc;
    private final CurrentSessionAdmission requests;private final Clock clock;private final String environment;
    private final java.util.function.Supplier<UUID> requestIds;
    private final ThreadLocal<State> current=new ThreadLocal<>();
    private final class State implements Context {
        final UUID request,target,realm;final CurrentSessionAdmission.Context claim;
        final IdentityAccount account;final IdentitySession session;final Object resource;
        State(UUID request,UUID target,UUID realm,CurrentSessionAdmission.Context claim,IdentityAccount account,IdentitySession session){this.request=request;this.target=target;this.realm=realm;this.claim=claim;this.account=account;this.session=session;resource=TransactionSynchronizationManager.getResource(source);}
        public UUID actorId(){requireCurrent();return account.id();}public UUID sessionId(){requireCurrent();return session.id();}
        public UUID realmId(){requireCurrent();return realm;}public UUID requestId(){requireCurrent();return request;}
        public UUID targetId(){requireCurrent();return target;}public long securityVersion(){requireCurrent();return claim.authVersion();}
        public String environment(){requireCurrent();return environment;}
        public void requireCurrent(){JdbcStaffAdministration.this.requireCurrent(this,resource);}
    }
    public JdbcStaffAdministration(DataSource source,CurrentSessionAdmission requests,Clock clock,String environment){
        this(source,requests,clock,environment,()->{throw failure(SESSION_INVALID);});
    }
    public JdbcStaffAdministration(DataSource source,CurrentSessionAdmission requests,Clock clock,String environment,java.util.function.Supplier<UUID> requestIds){
        this.source=Objects.requireNonNull(source);this.requests=Objects.requireNonNull(requests);this.clock=Objects.requireNonNull(clock);
        this.requestIds=Objects.requireNonNull(requestIds);
        if(!Set.of("LOCAL","TEST").contains(environment))throw new IllegalArgumentException("WORKFORCE_LOCAL_TEST_REQUIRED");this.environment=environment;
        transactions=new JdbcIdentityGrantStore(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
    }
    public <T>T execute(UUID target,Function<Context,T> work){return execute(requestIds.get(),target,work);}
    public <T>T execute(UUID request,UUID target,Function<Context,T> work){
        if(request==null||work==null||current.get()!=null)throw failure(SESSION_INVALID);
        if(TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isSynchronizationActive()||!TransactionSynchronizationManager.getResourceMap().isEmpty())throw failure(SERVICE_UNAVAILABLE);
        var claim=requests.admit(CurrentSessionAdmission.Operation.CURRENT_SESSION,request);
        if(claim==null||claim.accountId()==null||claim.sessionId()==null)throw failure(SESSION_INVALID);
        if(claim.issuedAt()==null||claim.expiresAt()==null||clock.instant().isBefore(claim.issuedAt())||!clock.instant().isBefore(claim.expiresAt()))throw failure(SESSION_INVALID);
        return transactions.transaction(tx->{
            tx.lockAdministration();
            UUID realm=jdbc.queryForObject("SELECT identity.workforce_realm(?)",UUID.class,environment);
            if(realm==null)throw failure(SERVICE_UNAVAILABLE);
            // Check current authority before touching a target, then take sorted account locks.
            bound(claim,realm);
            var ids=new TreeSet<UUID>(Comparator.comparing(UUID::toString));ids.add(claim.accountId());if(target!=null)ids.add(target);
            for(UUID id:ids)jdbc.query("SELECT id FROM identity.user_account WHERE id=? FOR UPDATE",r->{},id);
            var account=tx.lockAccount(claim.accountId()).orElseThrow(()->failure(SESSION_INVALID));
            var session=tx.lockSession(claim.sessionId()).orElseThrow(()->failure(SESSION_INVALID));
            var state=new State(request,target,realm,claim,account,session);current.set(state);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public void beforeCommit(boolean readOnly){verify(state);}});
            try{verify(state);T result=work.apply(state);verify(state);return result;}finally{current.remove();}
        });
    }
    public void requireCurrent(Context context,Object resource){var state=current.get();if(state==null||state!=context||resource==null||resource!=state.resource)throw failure(SESSION_INVALID);verify(state);}
    private void bound(CurrentSessionAdmission.Context claim,UUID realm){
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.workforce_actor_bound(?,?,?,?,?)",Boolean.class,claim.accountId(),claim.sessionId(),claim.authVersion(),realm,environment)))throw failure(AUTHORITY_REQUIRED);
    }
    private void verify(State state){
        if(state.resource==null||!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.getResource(source)!=state.resource)throw failure(SESSION_INVALID);
        var admitted=requests.admit(CurrentSessionAdmission.Operation.CURRENT_SESSION,state.request);if(!state.claim.equals(admitted))throw failure(SESSION_INVALID);
        var c=state.claim;try{IdentityAccessRules.admit(new CustomerAccessVerifier.Claim(c.sessionId(),c.accountId(),c.authVersion(),c.issuedAt(),c.expiresAt()),state.account,state.session,clock.instant());}
        catch(com.elogistic.backend.identity.api.IdentityCommandFailure invalid){throw failure(SESSION_INVALID);}
        bound(c,state.realm);
    }
    private static Failure failure(Code code){return new Failure(code);}
}

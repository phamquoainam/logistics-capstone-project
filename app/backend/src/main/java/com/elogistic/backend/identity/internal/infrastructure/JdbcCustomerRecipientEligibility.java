package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import java.sql.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.*;

/** Existing Identity reads/locks on the caller's real transaction. No human
 * context, session, role, purpose, account discovery or new database privilege. */
public final class JdbcCustomerRecipientEligibility implements CustomerRecipientEligibility {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private record Physical(Object resource,Connection connection) {}
    public JdbcCustomerRecipientEligibility(DataSource source){
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
    }
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    private Physical physical(){
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isSynchronizationActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw new Unavailable();
        try{
            var connection=holder.getConnection();
            if(connection.getAutoCommit()||connection.isReadOnly()||connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new Unavailable();
            return new Physical(resource,connection);
        }catch(SQLException failure){throw new Unavailable();}
    }
    private void same(Physical original){
        var current=physical();
        if(current.resource()!=original.resource()||current.connection()!=original.connection())throw new Unavailable();
    }
    private List<Subject> snapshot(List<UUID> sorted){
        var states=new HashMap<UUID,Subject>();
        for(var state:JdbcIdentitySessionStore.lockedCustomerStates(jdbc,sorted))
            states.put(state.id(),new Subject(state.id(),state.eligible(),state.version()));
        return sorted.stream().map(account->states.getOrDefault(account,new Subject(account,false,0))).toList();
    }
    private static void references(References proof,Object resource,List<UUID> ids){
        proof.requireCurrent(resource);
        for(var account:ids){proof.requireReferenced(account);proof.requireCurrent(resource);}
    }
    @Override public <T>T read(References proof,List<UUID> accountIds,Function<View,T> work){
        if(proof==null||accountIds==null||work==null||accountIds.isEmpty()||accountIds.size()>100
            ||accountIds.stream().anyMatch(v->!id(v))||new HashSet<>(accountIds).size()!=accountIds.size())
            throw new IllegalArgumentException("CUSTOMER_RECIPIENT_REFERENCE_INVALID");
        var ids=List.copyOf(accountIds);var physical=physical();
        var sorted=ids.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        try{
            // Same population -> sorted-account order as existing Identity commands.
            // Source/initial-Owner discovery must be read-only; lock Identity before
            // downstream Merchant membership/read verification.
            JdbcIdentityGrantStore.lockPopulation(jdbc);
            same(physical);references(proof,physical.resource(),ids);
            var original=snapshot(sorted);same(physical);references(proof,physical.resource(),ids);
            var byId=new HashMap<UUID,Subject>();for(var subject:original)byId.put(subject.accountId(),subject);
            var ordered=ids.stream().map(byId::get).toList();boolean[] live={true};Thread thread=Thread.currentThread();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){
                    // Public source callbacks have ended. Recheck Identity's own
                    // held account/version/eligibility facts without impersonation.
                    same(physical);if(!original.equals(snapshot(sorted)))throw new Unavailable();
                }
            });
            var view=new View(){
                public List<Subject> subjects(){requireCurrent(physical.resource());return ordered;}
                public void requireCurrent(Object supplied){
                    if(!live[0]||Thread.currentThread()!=thread||supplied!=physical.resource())throw new Unavailable();
                    same(physical);references(proof,physical.resource(),ids);
                    if(!original.equals(snapshot(sorted)))throw new Unavailable();
                }
            };
            try{T result=work.apply(view);view.requireCurrent(physical.resource());return result;}
            finally{live[0]=false;}
        }catch(DataAccessException failure){throw new Unavailable();}
    }
}

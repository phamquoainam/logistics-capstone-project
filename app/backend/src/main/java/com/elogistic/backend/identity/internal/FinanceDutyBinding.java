package com.elogistic.backend.identity.internal;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Recheck the operator roster on the signed session's connection using real time through commit. */
@org.springframework.stereotype.Component
@org.springframework.context.annotation.Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.unified-cod-enabled", havingValue="true")
public final class FinanceDutyBinding {
    private final DataSource source;
    private final JdbcTemplate jdbc;

    public FinanceDutyBinding(DataSource db) {
        source=db;
        jdbc=new JdbcTemplate(db);
    }

    public Object resource() { return TransactionSynchronizationManager.getResource(source); }

    public void retain(Object resource,String database,UUID realm,UUID actor,Consumer<Instant> check) {
        retain(resource,database,realm,actor,false,check);
    }

    /** Only within the native callback, alongside its own session and Station guards. */
    public void retainCourier(Object resource,String database,UUID realm,UUID actor,Consumer<Instant> check) {
        retain(resource,database,realm,actor,true,check);
    }

    private void retain(Object resource,String database,UUID realm,UUID actor,boolean courier,Consumer<Instant> check) {
        if (!(resource instanceof ConnectionHolder holder) || resource()!=holder
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) throw new SecurityException();
        var owner=Thread.currentThread();
        var connection=holder.getConnection();
        Runnable recheck=()->{
            if (Thread.currentThread()!=owner || resource()!=holder || holder.getConnection()!=connection
                    || holder.isRollbackOnly()) throw new SecurityException();
            String eligibility=courier ? "identity.courier_staff_eligible(?)" : "identity.finance_staff_eligible(?)";
            var now=jdbc.queryForObject("""
                    SELECT clock_timestamp() WHERE current_database()=? AND identity.workforce_realm('TEST')=?
                      AND current_user ~ '^runtime_[a-f0-9]{32}$' AND identity.local_staff_environment_matches('TEST')
                      AND %s
                    """.formatted(eligibility),java.sql.Timestamp.class,database,realm,actor);
            if (now==null) throw new SecurityException();
            check.accept(now.toInstant());
        };
        recheck.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw new SecurityException();
                recheck.run();
            }
        });
    }
}

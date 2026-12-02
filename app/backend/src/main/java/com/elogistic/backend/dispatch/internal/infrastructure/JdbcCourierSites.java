package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;

/** Dispatch-owned scoped projection joins the exact Identity callback connection. */
@Component @Profile("customer")
public final class JdbcCourierSites implements CourierSites{
    private final DataSource source;private final JdbcTemplate jdbc;private final Clock clock;
    public JdbcCourierSites(DataSource source,@Qualifier("identityHttpClock")Clock clock){this.source=source;this.clock=clock;jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);}
    public List<Site> current(Access access){
        Object resource=TransactionSynchronizationManager.getResource(source);access.requireCurrent(resource);UUID account=access.accountId();
        // Match the existing registry writer lock after Identity population/account/session locks.
        jdbc.query("SELECT pg_advisory_xact_lock_shared(730021,1)",r->{});
        var rows=rows(account);access.requireCurrent(resource);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public void beforeCommit(boolean readOnly){
            // Identity's own synchronization verifies the captured issued context. Its thread-local
            // callback lifetime has ended here, so only verify this bound resource/scope snapshot.
            if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.getResource(source)!=resource||!rows.equals(rows(account)))throw new ScopeChanged();
        }});
        return rows;
    }
    private List<Site> rows(UUID account){
        var now=Timestamp.from(clock.instant());return List.copyOf(jdbc.query("""
            SELECT DISTINCT s.id,s.code,v.name,s.type,v.version
            FROM dispatch.operational_site_assignment a JOIN dispatch.carrier_site s ON s.id=a.site_id
            JOIN dispatch.carrier_site_version v ON v.site_id=s.id
            WHERE a.account_id=? AND a.permission='SITE_READ' AND a.state='ACTIVE'
             AND a.effective_from<=? AND a.effective_to>? AND v.state='ACTIVE' AND 'SITE_READ'=ANY(v.capabilities)
             AND v.effective_from<=? AND (v.effective_to IS NULL OR v.effective_to>?)
             AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=?)
            ORDER BY s.code
            """,(r,n)->new Site(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getString(4),r.getLong(5)),account,now,now,now,now,now));
    }
}

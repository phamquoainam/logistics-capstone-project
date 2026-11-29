package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentitySecurityEventQueries.Event;
import com.elogistic.backend.identity.internal.application.port.SecurityEventProjection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Existing V3 SELECT/INSERT only; original reason/contact/session fields never leave the database. */
public final class JdbcSecurityEventProjection implements SecurityEventProjection {
    private final JdbcTemplate jdbc;private final String environment;
    public JdbcSecurityEventProjection(DataSource source,String environment){if(!Set.of("LOCAL","TEST").contains(environment))throw new IllegalArgumentException();this.environment=environment;jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);}
    @Override public void requireAvailable(){if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_admin_environment_matches(?)",Boolean.class,environment)))throw new IllegalStateException("SECURITY_EVENTS_UNAVAILABLE");}
    @Override public List<Event> events(UUID actor,Instant from,Instant to,String type,Instant beforeTime,UUID beforeId,int limit){
        if(limit<1||limit>51)throw new IllegalArgumentException();
        String sql="SELECT id,event_type,occurred_at FROM identity.audit_entry WHERE actor_id=? AND target_id=? AND source='IDENTITY_APPLICATION' AND event_type IN ('IDENTITY_LOGIN','IDENTITY_REFRESH','IDENTITY_REFRESH_REPLAY','IDENTITY_LOGOUT') AND occurred_at>=? AND occurred_at<?";
        var args=new ArrayList<Object>(List.of(actor,actor,Timestamp.from(from),Timestamp.from(to)));
        if(type!=null){sql+=" AND event_type=?";args.add(type);}
        if(beforeTime!=null){sql+=" AND (occurred_at,id)<(?,?)";args.add(Timestamp.from(beforeTime));args.add(beforeId);}
        sql+=" ORDER BY occurred_at DESC,id DESC LIMIT ?";args.add(limit);
        return jdbc.query(sql,(r,n)->new Event(r.getObject("id",UUID.class),r.getString("event_type"),r.getTimestamp("occurred_at").toInstant()),args.toArray());
    }
    @Override public void audit(UUID actor,UUID request,Instant now){jdbc.update("INSERT INTO identity.audit_entry(id,actor_id,target_id,event_type,source,reason,request_id,occurred_at) VALUES (?,?,?,'SECURITY_SELF_EVENTS_READ','IDENTITY_APPLICATION','Own SYSTEM session event history read',?,?)",UUID.randomUUID(),actor,actor,request.toString(),Timestamp.from(now));}
}

package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentityIamOperationsQueries.*;
import com.elogistic.backend.identity.internal.application.port.IamOperationsProjection;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** D7 source projection: SELECT only reviewed columns; no payload, proof, contact or audit reason. */
public final class JdbcIamOperationsProjection implements IamOperationsProjection {
    private final JdbcTemplate jdbc;private final String environment;
    public JdbcIamOperationsProjection(DataSource source,String environment){if(!Set.of("LOCAL","TEST").contains(environment))throw new IllegalArgumentException();this.environment=environment;jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);}
    @Override public void requireAvailable(){if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_admin_environment_matches(?)",Boolean.class,environment)))throw new IllegalStateException("IAM_OPERATIONS_UNAVAILABLE");}
    private static final String ORDINARY="r.id=? AND r.code='SYSTEM' AND r.status='ACTIVE' AND r.activated_at IS NOT NULL AND a.id<>r.bootstrap_account_id AND NOT identity.local_admin_registered(a.id) AND NOT EXISTS(SELECT 1 FROM identity.local_staff_principal s WHERE s.account_id=a.id) AND NOT EXISTS(SELECT 1 FROM identity.customer_identifier c WHERE c.account_id=a.id) AND EXISTS(SELECT 1 FROM identity.account_grant g WHERE g.account_id=a.id AND g.role_code='IDENTITY_MANAGEMENT' AND g.scope_type='IDENTITY' AND g.scope_id=r.id) AND NOT EXISTS(SELECT 1 FROM identity.account_grant g WHERE g.account_id=a.id AND(g.role_code<>'IDENTITY_MANAGEMENT' OR g.scope_type<>'IDENTITY' OR g.scope_id<>r.id))";
    @Override public boolean ordinaryTarget(UUID target,UUID realm){return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM identity.user_account a CROSS JOIN identity.realm r WHERE a.id=? AND "+ORDINARY+")",Boolean.class,target,realm));}
    private static Instant instant(ResultSet r,String column)throws SQLException{Timestamp value=r.getTimestamp(column);return value==null?null:value.toInstant();}
    @Override public Optional<Invitation> latestInvitation(UUID target,UUID realm){
        return jdbc.query("SELECT o.created_at,o.expires_at,o.status,o.attempts,o.next_attempt_at,o.last_outcome,o.finished_at FROM identity.invitation_outbox o JOIN identity.user_account a ON a.id=o.account_id JOIN identity.realm r ON r.id=o.realm_id WHERE o.account_id=? AND o.purpose='INVITATION' AND o.format_version=1 AND "+ORDINARY+" ORDER BY o.created_at DESC,o.id DESC LIMIT 1",(r,n)->new Invitation(instant(r,"created_at"),instant(r,"expires_at"),r.getString("status"),r.getInt("attempts"),instant(r,"next_attempt_at"),r.getString("last_outcome"),instant(r,"finished_at")),target,realm).stream().findFirst();
    }
    @Override public List<Event> events(UUID actor,UUID target,Instant from,Instant to,String type,Instant beforeAt,UUID beforeId,int limit){
        if(limit<1||limit>51)throw new IllegalArgumentException();
        String sql="SELECT id,event_type,occurred_at FROM identity.audit_entry WHERE actor_id=? AND target_id=? AND source='IDENTITY_APPLICATION' AND event_type IN ('IDENTITY_ACCOUNT_PROVISIONED','IDENTITY_INVITATION_RESENT','IDENTITY_ACCOUNT_DISABLED','IDENTITY_ACCOUNT_REACTIVATED') AND occurred_at>=? AND occurred_at<?";
        var args=new ArrayList<Object>(List.of(actor,target,Timestamp.from(from),Timestamp.from(to)));
        if(type!=null){sql+=" AND event_type=?";args.add(type);}if(beforeAt!=null){sql+=" AND (occurred_at,id)<(?,?)";args.add(Timestamp.from(beforeAt));args.add(beforeId);}sql+=" ORDER BY occurred_at DESC,id DESC LIMIT ?";args.add(limit);
        return jdbc.query(sql,(r,n)->new Event(r.getObject("id",UUID.class),r.getString("event_type"),instant(r,"occurred_at")),args.toArray());
    }
    @Override public void audit(UUID actor,UUID target,UUID request,String event,Instant now){
        String reason=switch(event){case "IAM_INVITATION_DELIVERY_READ"->"Scoped ordinary IAM invitation delivery read";case "IAM_OWN_ADMIN_EVENTS_READ"->"Own IAM administration events read";default->throw new IllegalArgumentException();};
        jdbc.update("INSERT INTO identity.audit_entry(id,actor_id,target_id,event_type,source,reason,request_id,occurred_at) VALUES (?,?,?,?,'IDENTITY_APPLICATION',?,?,?)",UUID.randomUUID(),actor,target,event,reason,request.toString(),Timestamp.from(now));
    }
}

package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentityStaffDirectoryQueries.Entry;
import com.elogistic.backend.identity.internal.application.port.StaffDirectoryProjection;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** V36 runtime SELECT and V3 audit INSERT only. No operator, migration or business-grant access. */
public final class JdbcStaffDirectoryProjection implements StaffDirectoryProjection {
    private final JdbcTemplate jdbc;
    private final String environment;
    private static final String SELECT="SELECT a.id,a.username,a.display_name,CASE WHEN strpos(a.email,'@')>1 THEN left(a.email,1)||'•••'||substring(a.email FROM strpos(a.email,'@')) ELSE 'Đã ẩn' END AS email_masked,a.status,a.email_verified,p.state,p.version AS principal_version,a.version AS account_version FROM identity.local_staff_principal p JOIN identity.user_account a ON a.id=p.account_id AND a.email=p.exact_email WHERE p.purpose='SUPPORT' AND p.environment=?";
    public JdbcStaffDirectoryProjection(DataSource source,String environment){
        if(!Set.of("LOCAL","TEST").contains(environment))throw new IllegalArgumentException("STAFF_DIRECTORY_ENVIRONMENT_INVALID");
        this.environment=environment;jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
    }
    @Override public void requireAvailable(){
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_admin_environment_matches(?) AND identity.local_staff_environment_matches(?)",Boolean.class,environment,environment)))throw new IllegalStateException("STAFF_DIRECTORY_UNAVAILABLE");
    }
    private static Entry row(ResultSet r,int index)throws SQLException{
        long account=r.getLong("account_version"),principal=r.getLong("principal_version");
        if(account<1||principal<1||account>9007199254740991L||principal>9007199254740991L)throw new IllegalStateException("STAFF_DIRECTORY_RESPONSE_INVALID");
        return new Entry(r.getObject("id",UUID.class),r.getString("username"),r.getString("display_name"),r.getString("email_masked"),r.getString("status"),r.getBoolean("email_verified"),r.getString("state"),account,principal);
    }
    @Override public Optional<Entry> detail(UUID account){return jdbc.query(SELECT+" AND a.id=?",JdbcStaffDirectoryProjection::row,environment,account).stream().findFirst();}
    @Override public void audit(UUID actor,UUID target,UUID request,boolean detail,Instant now){
        if(!detail)throw new IllegalStateException("STAFF_DIRECTORY_LIST_PAUSED");
        jdbc.update("INSERT INTO identity.audit_entry(id,actor_id,target_id,event_type,source,reason,request_id,occurred_at) VALUES (?,?,?,?,'IDENTITY_APPLICATION','Authorized masked Staff directory read',?,?)",UUID.randomUUID(),actor,target,detail?"STAFF_IDENTITY_READ":"STAFF_DIRECTORY_READ",request.toString(),Timestamp.from(now));
    }
}

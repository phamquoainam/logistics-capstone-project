package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.identity.api.StaffAdministration.Code.*;

/** Masking, cursor isolation and read audit are enforced by owner functions in this physical transaction. */
public final class JdbcWorkforceQueries implements WorkforceQueries {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final DataSource source;private final StaffAdministration administration;private final JdbcTemplate jdbc;
    public JdbcWorkforceQueries(DataSource source,StaffAdministration administration){this.source=Objects.requireNonNull(source);this.administration=Objects.requireNonNull(administration);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);}
    public Page list(StaffAdministration.Context context,Query query){
        current(context);if(query==null)throw new StaffAdministration.Failure(VALIDATION_FAILED);
        UUID after=query.after()==null?null:id(query.after());int limit=query.limit()==null?20:query.limit();
        return read(context,null,query.purpose(),query.state(),after,limit,Page.class);
    }
    public StaffRecord detail(StaffAdministration.Context context,UUID target){current(context);if(target==null)throw new StaffAdministration.Failure(VALIDATION_FAILED);return read(context,target,null,null,null,20,StaffRecord.class);}
    public WorkforceCommands.Receipt receipt(StaffAdministration.Context context,UUID key){
        current(context);if(key==null)throw new StaffAdministration.Failure(VALIDATION_FAILED);
        try{String value=jdbc.queryForObject("SELECT identity.read_workforce_receipt(?,?,?,?,?,?)::text",String.class,context.actorId(),context.sessionId(),context.securityVersion(),context.realmId(),context.environment(),key);current(context);return JSON.readValue(value,WorkforceCommands.Receipt.class);}
        catch(DataAccessException failure){throw translate(failure);}
    }
    private <T>T read(StaffAdministration.Context c,UUID target,WorkforceCommands.Purpose purpose,String state,UUID after,int limit,Class<T> type){
        try{String value=jdbc.queryForObject("SELECT identity.read_workforce(?,?,?,?,?,?,?,?,?,?,?)::text",String.class,c.actorId(),c.sessionId(),c.securityVersion(),c.realmId(),c.environment(),c.requestId(),target,purpose==null?null:purpose.name(),state,after,limit);current(c);return JSON.readValue(value,type);}
        catch(DataAccessException failure){throw translate(failure);}
    }
    private void current(StaffAdministration.Context context){administration.requireCurrent(context,TransactionSynchronizationManager.getResource(source));}
    private static UUID id(String value){try{var id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw new IllegalArgumentException();return id;}catch(IllegalArgumentException invalid){throw new StaffAdministration.Failure(VALIDATION_FAILED);}}
    private static StaffAdministration.Failure translate(DataAccessException failure){String message=Objects.toString(failure.getMostSpecificCause().getMessage(),"");return new StaffAdministration.Failure(message.contains("RESOURCE_NOT_FOUND")?RESOURCE_NOT_FOUND:message.contains("VALIDATION_FAILED")?VALIDATION_FAILED:message.contains("AUTHORITY_REQUIRED")?AUTHORITY_REQUIRED:SERVICE_UNAVAILABLE);}
}

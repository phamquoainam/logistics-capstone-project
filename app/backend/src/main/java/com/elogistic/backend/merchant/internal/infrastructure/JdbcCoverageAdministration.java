package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.identity.api.admin.*;
import java.sql.SQLException;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.merchant.api.CoverageAdministration.Code.*;

/** Merchant owns configuration, audit and receipts; runtime receives only narrow EXECUTE. */
@Component @Profile("customer & identity")
public final class JdbcCoverageAdministration implements CoverageAdministration {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final DataSource source;private final JdbcTemplate jdbc;private final AdminCommandAdmission admission;private final boolean enabled;
    public JdbcCoverageAdministration(DataSource source,AdminCommandAdmission admission,@Value("${merchant.network-coverage-write.enabled:false}")boolean enabled){this.source=source;this.jdbc=new JdbcTemplate(source);this.admission=admission;this.enabled=enabled;}
    private void current(AdminCommandContext actor){admission.requireNetworkCurrent(actor,TransactionSynchronizationManager.getResource(source));}
    public Receipt create(AdminCommandContext actor,UUID key,Configuration input,String reason){
        current(actor);if(!enabled)throw fail(SERVICE_UNAVAILABLE);if(input==null)throw fail(VALIDATION_FAILED);
        var value=new LinkedHashMap<String,Object>();value.put("datasetVersion",input.datasetVersion());value.put("serviceCode",input.serviceCode());value.put("fromAreaCode",input.fromAreaCode());value.put("toAreaCode",input.toAreaCode());value.put("originSiteId",input.originSiteId());value.put("destinationSiteId",input.destinationSiteId());value.put("linkId",input.linkId());value.put("effectiveFrom",input.effectiveFrom()==null?null:input.effectiveFrom().toString());value.put("effectiveTo",input.effectiveTo()==null?null:input.effectiveTo().toString());
        return command(actor,key,null,0,value,reason);
    }
    public Receipt publish(AdminCommandContext actor,UUID key,UUID coverage,long expected,String reason){current(actor);if(!enabled)throw fail(SERVICE_UNAVAILABLE);if(coverage==null||coverage.equals(new UUID(0,0))||expected<1)throw fail(VALIDATION_FAILED);return command(actor,key,coverage,expected,null,reason);}
    private Receipt command(AdminCommandContext actor,UUID key,UUID target,long expected,Map<String,Object> input,String reason){
        current(actor);validKey(key);if(reason==null)throw fail(VALIDATION_FAILED);
        try{String json=input==null?null:JSON.writeValueAsString(input);if(json!=null&&json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>32768)throw fail(VALIDATION_FAILED);String raw=jdbc.queryForObject("SELECT merchant.manage_network_coverage(?,?,?,?,?,?,?,?,?::jsonb,?)",String.class,actor.accountId(),actor.sessionId(),actor.authVersion(),actor.realmId(),actor.environment(),key,target,expected,json,reason);current(actor);return result(raw,key,target);}catch(DataAccessException rejected){throw classify(rejected);}
    }
    public Optional<Receipt> findReceipt(AdminCommandContext actor,UUID key){current(actor);validKey(key);if(!enabled)return Optional.empty();try{String raw=jdbc.queryForObject("SELECT merchant.read_network_coverage_command(?,?,?,?,?,?)",String.class,actor.accountId(),actor.sessionId(),actor.authVersion(),actor.realmId(),actor.environment(),key);current(actor);return raw==null?Optional.empty():Optional.of(result(raw,key,null));}catch(DataAccessException rejected){throw classify(rejected);}}
    private static void validKey(UUID key){if(key==null||key.equals(new UUID(0,0)))throw fail(VALIDATION_FAILED);}
    private static Receipt result(String raw,UUID key,UUID target){try{var value=JSON.readTree(raw);if(!value.isObject()||!value.propertyNames().equals(Set.of("operationId","targetId","operation","committedVersion","outcome","replayed")))throw fail(SERVICE_UNAVAILABLE);var result=new Receipt(UUID.fromString(value.get("operationId").asString()),UUID.fromString(value.get("targetId").asString()),value.get("operation").asString(),value.get("committedVersion").asLong(),value.get("outcome").asString(),value.get("replayed").asBoolean());if(!result.operationId().equals(key)||target!=null&&!result.targetId().equals(target)||!Set.of("COVERAGE_CREATE","COVERAGE_PUBLISH").contains(result.operation())||result.committedVersion()<1||!"COMMITTED".equals(result.outcome()))throw fail(SERVICE_UNAVAILABLE);return result;}catch(RuntimeException malformed){throw fail(SERVICE_UNAVAILABLE);}}
    private static Failure classify(DataAccessException failure){for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql){String first=Objects.toString(sql.getMessage(),"").split("\\R",2)[0];for(Code code:Code.values())if(first.equals("ERROR: "+code.name()))return fail(code);if("42501".equals(sql.getSQLState()))return fail(AUTHORITY_REQUIRED);if(Set.of("23514","22P02","22007","22008","22023","22003").contains(Objects.toString(sql.getSQLState(),"")))return fail(VALIDATION_FAILED);if(Set.of("23505","23503").contains(Objects.toString(sql.getSQLState(),"")))return fail(STATE_CONFLICT);}return fail(SERVICE_UNAVAILABLE);}
    private static Failure fail(Code code){return new Failure(code);}
}

package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CarrierNetworkCommands;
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
import static com.elogistic.backend.dispatch.api.CarrierNetworkCommands.Code.*;

/** Runtime has EXECUTE only; owning SQL validates current authority and preserves old offline paths. */
@Component @Profile("customer & identity")
public final class JdbcCarrierNetworkCommands implements CarrierNetworkCommands {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final DataSource source;private final JdbcTemplate jdbc;private final AdminCommandAdmission admission;private final boolean enabled;
    public JdbcCarrierNetworkCommands(DataSource source,AdminCommandAdmission admission,@Value("${dispatch.network-write.enabled:false}")boolean enabled){this.source=source;this.jdbc=new JdbcTemplate(source);this.admission=admission;this.enabled=enabled;}
    private void current(AdminCommandContext actor){if(!enabled)throw fail(SERVICE_UNAVAILABLE);admission.requireNetworkCurrent(actor,TransactionSynchronizationManager.getResource(source));}
    public Receipt createSite(AdminCommandContext actor,UUID key,SiteInput input,String reason){current(actor);if(input==null)throw fail(VALIDATION_FAILED);var config=site(input.configuration());config.put("code",input.code());config.put("type",input.type());return command(actor,key,null,0,config,reason,true);}
    public Receipt reviseSite(AdminCommandContext actor,UUID key,UUID site,long expected,SiteConfiguration input,String reason){current(actor);if(site==null||expected<1)throw fail(VALIDATION_FAILED);return command(actor,key,site,expected,site(input),reason,true);}
    public Receipt createLink(AdminCommandContext actor,UUID key,LinkInput input,String reason){current(actor);return command(actor,key,null,0,link(input),reason,false);}
    public Receipt reviseLink(AdminCommandContext actor,UUID key,UUID link,long expected,LinkInput input,String reason){current(actor);if(link==null||expected<1)throw fail(VALIDATION_FAILED);return command(actor,key,link,expected,link(input),reason,false);}
    private Receipt command(AdminCommandContext actor,UUID key,UUID target,long expected,Map<String,Object> config,String reason,boolean site){
        current(actor);if(key==null||key.equals(new UUID(0,0))||reason==null)throw fail(VALIDATION_FAILED);
        try{
            String json=JSON.writeValueAsString(config);if(json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>32768)throw fail(VALIDATION_FAILED);
            String result=jdbc.queryForObject("SELECT dispatch."+(site?"manage_network_site":"manage_network_link")+"(?,?,?,?,?,?,?,?,?::jsonb,?)",String.class,actor.accountId(),actor.sessionId(),actor.authVersion(),actor.realmId(),actor.environment(),key,target,expected,json,reason);
            current(actor);return result(result,key,target);
        }catch(DataAccessException rejected){throw classify(rejected);}
    }
    public Receipt receipt(AdminCommandContext actor,UUID key){current(actor);if(key==null||key.equals(new UUID(0,0)))throw fail(VALIDATION_FAILED);try{String result=jdbc.queryForObject("SELECT dispatch.read_network_command(?,?,?,?,?,?)",String.class,actor.accountId(),actor.sessionId(),actor.authVersion(),actor.realmId(),actor.environment(),key);current(actor);if(result==null)throw fail(RESOURCE_NOT_FOUND);return result(result,key,null);}catch(DataAccessException rejected){throw classify(rejected);}}
    private static Map<String,Object> site(SiteConfiguration input){
        if(input!=null&&((input.latitude()==null)!=(input.longitude()==null)
            ||input.latitude()!=null&&(input.latitude().abs().compareTo(java.math.BigDecimal.valueOf(90))>0
                ||input.longitude().abs().compareTo(java.math.BigDecimal.valueOf(180))>0)))throw fail(VALIDATION_FAILED);
        if(input==null)throw fail(VALIDATION_FAILED);var value=new LinkedHashMap<String,Object>();value.put("name",input.name());value.put("locationText",input.locationText());value.put("areaCode",input.areaCode());value.put("latitude",input.latitude());value.put("longitude",input.longitude());value.put("timezone",input.timezone());value.put("operatingHours",input.operatingHours());value.put("capabilities",input.capabilities());value.put("state",input.state());value.put("effectiveFrom",input.effectiveFrom()==null?null:input.effectiveFrom().toString());value.put("effectiveTo",input.effectiveTo()==null?null:input.effectiveTo().toString());return value;
    }
    private static Map<String,Object> link(LinkInput input){if(input==null)throw fail(VALIDATION_FAILED);var value=new LinkedHashMap<String,Object>();value.put("fromSiteId",input.fromSiteId());value.put("toSiteId",input.toSiteId());value.put("serviceCode",input.serviceCode());value.put("datasetVersion",input.datasetVersion());value.put("areaCode",input.areaCode());value.put("dropOffCode",input.dropOffCode());value.put("effectiveFrom",input.effectiveFrom()==null?null:input.effectiveFrom().toString());value.put("effectiveTo",input.effectiveTo()==null?null:input.effectiveTo().toString());return value;}
    private static Receipt result(String raw,UUID key,UUID target){try{var json=JSON.readTree(raw);if(!json.isObject()||!json.propertyNames().equals(Set.of("operationId","targetId","operation","committedVersion","outcome","replayed")))throw fail(SERVICE_UNAVAILABLE);var value=new Receipt(UUID.fromString(json.get("operationId").asString()),UUID.fromString(json.get("targetId").asString()),json.get("operation").asString(),json.get("committedVersion").asLong(),json.get("outcome").asString(),json.get("replayed").asBoolean());if(!key.equals(value.operationId())||target!=null&&!target.equals(value.targetId())||value.committedVersion()<1||!"COMMITTED".equals(value.outcome())||!Set.of("SITE_CREATE","SITE_VERSION","LINK_CREATE","LINK_VERSION").contains(value.operation()))throw fail(SERVICE_UNAVAILABLE);return value;}catch(RuntimeException invalid){throw fail(SERVICE_UNAVAILABLE);}}
    private static Failure classify(DataAccessException failure){for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql){String text=Objects.toString(sql.getMessage(),"").split("\\R",2)[0];for(Code code:Code.values())if(text.equals("ERROR: "+code.name()))return fail(code);if("42501".equals(sql.getSQLState()))return fail(AUTHORITY_REQUIRED);if(Set.of("23514","22P02","22007","22008","22023","22003").contains(Objects.toString(sql.getSQLState(),"")))return fail(VALIDATION_FAILED);if(Set.of("23505","23503").contains(Objects.toString(sql.getSQLState(),"")))return fail(STATE_CONFLICT);}return fail(SERVICE_UNAVAILABLE);}
    private static Failure fail(Code code){return new Failure(code);}
}

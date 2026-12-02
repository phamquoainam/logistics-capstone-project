package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.identity.api.admin.AdminCommandContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** ADR-0026 registry configuration only; never an assignment, trip, custody or price producer. */
public interface CarrierNetworkCommands {
    record SiteConfiguration(String name,String locationText,String areaCode,BigDecimal latitude,BigDecimal longitude,
        String timezone,Map<String,List<String>> operatingHours,List<String> capabilities,String state,Instant effectiveFrom,Instant effectiveTo){
        public SiteConfiguration {if(operatingHours!=null){var copy=new HashMap<String,List<String>>();operatingHours.forEach((key,value)->copy.put(key,List.copyOf(value)));operatingHours=Map.copyOf(copy);}if(capabilities!=null)capabilities=List.copyOf(capabilities);}
    }
    record SiteInput(String code,String type,SiteConfiguration configuration){}
    record LinkInput(UUID fromSiteId,UUID toSiteId,String serviceCode,String datasetVersion,String areaCode,String dropOffCode,Instant effectiveFrom,Instant effectiveTo){}
    record Receipt(UUID operationId,UUID targetId,String operation,long committedVersion,String outcome,boolean replayed){}
    Receipt createSite(AdminCommandContext actor,UUID key,SiteInput input,String reason);
    Receipt reviseSite(AdminCommandContext actor,UUID key,UUID site,long expectedVersion,SiteConfiguration input,String reason);
    Receipt createLink(AdminCommandContext actor,UUID key,LinkInput input,String reason);
    Receipt reviseLink(AdminCommandContext actor,UUID key,UUID link,long expectedVersion,LinkInput input,String reason);
    Receipt receipt(AdminCommandContext actor,UUID key);
    enum Code {AUTHORITY_REQUIRED,VALIDATION_FAILED,RESOURCE_NOT_FOUND,PRECONDITION_STALE,STATE_CONFLICT,IDEMPOTENCY_CONFLICT,RESOURCE_IN_USE,SERVICE_UNAVAILABLE}
    final class Failure extends RuntimeException {private final Code code;public Failure(Code code){super(code.name());this.code=code;}public Code code(){return code;}}
}

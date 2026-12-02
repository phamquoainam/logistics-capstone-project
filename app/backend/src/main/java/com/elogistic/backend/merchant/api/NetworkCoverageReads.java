package com.elogistic.backend.merchant.api;

import com.elogistic.backend.identity.api.admin.AdminReadContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Merchant owns coverage publication; public projections contain no Staff/grant or command evidence. */
public interface NetworkCoverageReads {
    record Revision(UUID id,long version,String state,CoverageAdministration.Configuration configuration,String provenance){}
    record Page(List<Revision> items,UUID nextCursor){public Page{items=List.copyOf(items);}}
    record Availability(boolean available,String reasonCode,String datasetVersion,String serviceCode,UUID originSiteId,UUID destinationSiteId,UUID linkId,Long linkVersion){}
    record Station(UUID id,String code,String name,String type,String locationText,String areaCode,BigDecimal latitude,BigDecimal longitude,String timezone,Map<String,List<String>> operatingHours,Instant effectiveFrom,Instant effectiveTo,String provenance){public Station{var copy=new HashMap<String,List<String>>();operatingHours.forEach((day,hours)->copy.put(day,List.copyOf(hours)));operatingHours=Map.copyOf(copy);}}
    record Stations(List<Station> items,UUID nextCursor){public Stations{items=List.copyOf(items);}}
    Page list(AdminReadContext actor,UUID after,int limit);
    Revision get(AdminReadContext actor,UUID id);
    Availability availability(String fromAreaCode,String toAreaCode,String serviceCode);
    Stations stations(String areaCode,String serviceCode,UUID after,int limit);
}

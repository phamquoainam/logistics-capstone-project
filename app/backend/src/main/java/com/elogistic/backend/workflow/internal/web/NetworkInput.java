package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CarrierNetworkCommands;
import com.elogistic.backend.merchant.api.CoverageAdministration;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Closed parsing only; callers enter current owning admission first. */
final class NetworkInput {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private static final Set<String> CONFIG=Set.of("name","locationText","areaCode","latitude","longitude","timezone","operatingHours","capabilities","state","effectiveFrom","effectiveTo","reason");
    static final class Problem extends RuntimeException {final int status;final String code;Problem(int status,String code){super(code);this.status=status;this.code=code;}}
    static Problem invalid(){return new Problem(400,"VALIDATION_FAILED");}
    static UUID id(String raw){try{UUID id=UUID.fromString(raw);if(!id.toString().equals(raw)||id.equals(new UUID(0,0)))throw invalid();return id;}catch(IllegalArgumentException|NullPointerException bad){throw invalid();}}
    static String header(HttpServletRequest request,String name){var values=Collections.list(request.getHeaders(name));if(values.size()!=1)throw invalid();return values.getFirst();}
    static UUID key(HttpServletRequest request){return id(header(request,"Idempotency-Key"));}
    static long version(HttpServletRequest request){if(Collections.list(request.getHeaders("If-Match")).isEmpty())throw new Problem(428,"PRECONDITION_REQUIRED");String tag=header(request,"If-Match");if(!tag.matches("\"v[1-9][0-9]{0,18}\""))throw invalid();try{return Long.parseLong(tag.substring(2,tag.length()-1));}catch(NumberFormatException bad){throw invalid();}}
    static void noQuery(HttpServletRequest request){if(request.getQueryString()!=null)throw invalid();}
    static void noBody(HttpServletRequest request){try{if(request.getInputStream().read()!=-1)throw invalid();}catch(java.io.IOException unavailable){throw new Problem(503,"SERVICE_UNAVAILABLE");}}
    static JsonNode body(HttpServletRequest request,Set<String> fields){
        noQuery(request);if(!header(request,"Content-Type").split(";",2)[0].equalsIgnoreCase("application/json"))throw invalid();byte[] bytes=null;
        try{bytes=request.getInputStream().readNBytes(32769);if(bytes.length>32768)throw invalid();JsonNode value=JSON.readTree(bytes);if(value==null||!value.isObject()||!fields.containsAll(value.propertyNames()))throw invalid();return value;}
        catch(java.io.IOException unavailable){throw new Problem(503,"SERVICE_UNAVAILABLE");}catch(Problem known){throw known;}catch(RuntimeException bad){throw invalid();}finally{if(bytes!=null)Arrays.fill(bytes,(byte)0);}
    }
    static JsonNode siteBody(HttpServletRequest request,boolean create){var fields=new HashSet<>(CONFIG);if(create){fields.add("code");fields.add("type");}return body(request,fields);}
    static JsonNode linkBody(HttpServletRequest request){return body(request,Set.of("fromSiteId","toSiteId","serviceCode","datasetVersion","areaCode","dropOffCode","effectiveFrom","effectiveTo","reason"));}
    static String string(JsonNode value,String key,int max){var node=value.get(key);if(node==null||!node.isString())throw invalid();String text=node.asString();if(text.isEmpty()||text.codePointCount(0,text.length())>max||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(text))throw invalid();return text;}
    static Instant time(JsonNode value,String key,boolean optional){var node=value.get(key);if(optional&&(node==null||node.isNull()))return null;String text=string(value,key,40);try{if(!text.endsWith("Z"))throw invalid();return Instant.parse(text);}catch(RuntimeException bad){throw invalid();}}
    private static BigDecimal coordinate(JsonNode value,String key,int bound){var node=value.get(key);if(node==null||node.isNull())return null;if(!node.isNumber())throw invalid();try{var number=new BigDecimal(node.toString());if(number.compareTo(BigDecimal.valueOf(-bound))<0||number.compareTo(BigDecimal.valueOf(bound))>0)throw invalid();return number;}catch(RuntimeException bad){throw invalid();}}
    static CarrierNetworkCommands.SiteConfiguration configuration(JsonNode value){
        String zone=string(value,"timezone",64);if(!ZoneId.getAvailableZoneIds().contains(zone))throw invalid();
        var hours=value.get("operatingHours");if(hours==null||!hours.isObject())throw invalid();var schedule=new LinkedHashMap<String,List<String>>();
        for(var field:hours.properties()){if(!Set.of("MON","TUE","WED","THU","FRI","SAT","SUN").contains(field.getKey())||!field.getValue().isArray()||field.getValue().size()>2)throw invalid();var intervals=new ArrayList<String>();for(var entry:field.getValue()){if(!entry.isString()||!entry.asString().matches("([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-3]):[0-5][0-9]"))throw invalid();intervals.add(entry.asString());}schedule.put(field.getKey(),intervals);}
        var caps=value.get("capabilities");if(caps==null||!caps.isArray()||caps.size()>3)throw invalid();var capabilities=new ArrayList<String>();for(var entry:caps){if(!entry.isString()||!Set.of("SITE_READ","STATION_INTAKE","LINEHAUL_RECEIVING").contains(entry.asString())||capabilities.contains(entry.asString()))throw invalid();capabilities.add(entry.asString());}
        BigDecimal latitude=coordinate(value,"latitude",90),longitude=coordinate(value,"longitude",180);if((latitude==null)!=(longitude==null))throw invalid();String state=string(value,"state",8);if(!Set.of("ACTIVE","INACTIVE").contains(state))throw invalid();
        return new CarrierNetworkCommands.SiteConfiguration(string(value,"name",120),string(value,"locationText",500),string(value,"areaCode",32),latitude,longitude,zone,schedule,capabilities,state,time(value,"effectiveFrom",false),time(value,"effectiveTo",true));
    }
    static CarrierNetworkCommands.LinkInput link(JsonNode value){return new CarrierNetworkCommands.LinkInput(id(string(value,"fromSiteId",36)),id(string(value,"toSiteId",36)),string(value,"serviceCode",32),string(value,"datasetVersion",64),string(value,"areaCode",32),string(value,"dropOffCode",32),time(value,"effectiveFrom",false),time(value,"effectiveTo",true));}
    static String reason(JsonNode body){return string(body,"reason",500);}
    static JsonNode coverageBody(HttpServletRequest request){return body(request,Set.of("datasetVersion","serviceCode","fromAreaCode","toAreaCode","originSiteId","destinationSiteId","linkId","effectiveFrom","effectiveTo","reason"));}
    static CoverageAdministration.Configuration coverage(JsonNode value){return new CoverageAdministration.Configuration(string(value,"datasetVersion",64),string(value,"serviceCode",32),string(value,"fromAreaCode",32),string(value,"toAreaCode",32),id(string(value,"originSiteId",36)),id(string(value,"destinationSiteId",36)),id(string(value,"linkId",36)),time(value,"effectiveFrom",false),time(value,"effectiveTo",true));}
    record HistoryPage(Long before,int limit){}
    record CursorPage(UUID after,int limit){}
    static Map<String,String> query(HttpServletRequest request,Set<String> fields){noBody(request);var values=new HashMap<String,String>();for(var entry:request.getParameterMap().entrySet()){if(!fields.contains(entry.getKey())||entry.getValue().length!=1)throw invalid();values.put(entry.getKey(),entry.getValue()[0]);}return values;}
    static CursorPage cursor(Map<String,String> query){try{String size=query.get("limit");if(size!=null&&!size.matches("[1-9][0-9]?"))throw invalid();int limit=size==null?20:Integer.parseInt(size);if(limit>50)throw invalid();return new CursorPage(query.containsKey("after")?id(query.get("after")):null,limit);}catch(NumberFormatException bad){throw invalid();}}
    static String code(Map<String,String> query,String key,boolean required){String value=query.get(key);if(value==null&&!required)return null;if(value==null||!value.matches(key.equals("serviceCode")?"[A-Z0-9][A-Z0-9_-]{0,31}":"[A-Z0-9][A-Z0-9-]{0,31}"))throw invalid();return value;}
    static HistoryPage historyPage(HttpServletRequest request){
        noBody(request);for(var entry:request.getParameterMap().entrySet())if(!Set.of("before","limit").contains(entry.getKey())||entry.getValue().length!=1)throw invalid();
        String raw=request.getParameter("before"),size=request.getParameter("limit");try{if(raw!=null&&!raw.matches("[1-9][0-9]{0,18}")||size!=null&&!size.matches("[1-9][0-9]?"))throw invalid();Long before=raw==null?null:Long.parseLong(raw);int limit=size==null?20:Integer.parseInt(size);if(limit>50)throw invalid();return new HistoryPage(before,limit);}catch(NumberFormatException bad){throw invalid();}
    }
    private NetworkInput(){}
}

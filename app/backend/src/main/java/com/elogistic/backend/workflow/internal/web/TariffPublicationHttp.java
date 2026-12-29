package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission;
import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.TariffPublications.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

/** Transport uses the existing PRICING filter/session; all owning commands re-admit in the same DB transaction. */
@RestController @Profile("customer")
public final class TariffPublicationHttp {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final TariffPublicationCommands commands;
    private final String origin;
    public TariffPublicationHttp(TariffPublicationCommands commands,@Value("${customer.security.origin}")String origin){this.commands=commands;this.origin=origin;}
    private static final class Failure extends RuntimeException {final int status;final String code;Failure(int status,String code){super(code);this.status=status;this.code=code;}}
    private static Failure invalid(){return new Failure(400,"VALIDATION_FAILED");}
    private void boundary(HttpServletRequest request,Set<String> query){
        var origins=Collections.list(request.getHeaders("Origin"));
        if(!request.isSecure()||origins.size()>1||(!origins.isEmpty()&&!origin.equals(origins.getFirst()))
            ||(!request.getMethod().equals("GET")&&origins.isEmpty()))throw new Failure(403,"ORIGIN_REJECTED");
        if(!query.containsAll(request.getParameterMap().keySet())||request.getParameterMap().values().stream().anyMatch(a->a.length!=1))throw invalid();
    }
    private TariffPublicationCommands service(HttpServletRequest request){
        String code=request.getParameter("serviceCode");
        if (code==null) return commands;
        try { return commands.forService(RoadService.valueOf(code)); }
        catch (IllegalArgumentException malformed) { throw invalid(); }
    }
    private <T>ResponseEntity<T> result(Supplier<T> action){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer").body(action.get());}
    private static UUID uuid(String value){try{var id=UUID.fromString(value);if(!id.toString().equals(value))throw invalid();return id;}catch(IllegalArgumentException|NullPointerException malformed){throw invalid();}}
    private static String header(HttpServletRequest request,String name){var values=Collections.list(request.getHeaders(name));if(values.isEmpty())throw new Failure(428,"PRECONDITION_REQUIRED");if(values.size()!=1)throw invalid();return values.getFirst();}
    private static UUID key(HttpServletRequest r){return uuid(header(r,"Idempotency-Key"));}
    private static long version(HttpServletRequest r){String v=header(r,"If-Match");if(!v.matches("\"v[1-9][0-9]{0,17}\""))throw invalid();return Long.parseLong(v.substring(2,v.length()-1));}
    private static JsonNode body(HttpServletRequest r,Set<String> fields)throws IOException{
        if(r.getContentType()==null||!r.getContentType().split(";",2)[0].equalsIgnoreCase("application/json"))throw invalid();
        byte[] bytes=r.getInputStream().readNBytes(8193);
        try{if(bytes.length>8192)throw invalid();var value=JSON.readTree(bytes);if(value==null||!value.isObject()||!value.propertyNames().equals(fields))throw invalid();return value;}
        catch(tools.jackson.core.JacksonException malformed){throw invalid();}finally{Arrays.fill(bytes,(byte)0);}
    }
    private static long amount(JsonNode object,String name){var value=object.get(name);if(value==null||!value.isIntegralNumber()||!value.canConvertToLong())throw invalid();return value.asLong();}
    private static Change change(JsonNode body){
        var rates=body.get("rates");
        if(!body.get("effectiveFrom").isString()||!rates.isObject()) throw invalid();
        var fields=new HashSet<>(Set.of("intraFirstVnd","intraStepVnd","interFirstVnd","interStepVnd"));
        PilotQuotes.LocalRate local=null;
        if(rates.has("local")){
            fields.add("local");
            var pair=rates.get("local");
            if(!pair.isObject()||!pair.propertyNames().equals(Set.of("firstVnd","stepVnd")))throw invalid();
            long first=amount(pair,"firstVnd"),step=amount(pair,"stepVnd");
            if(first<=0||step<=0)throw invalid();
            local=new PilotQuotes.LocalRate(first,step);
        }
        if(!rates.propertyNames().equals(fields))throw invalid();
        try{String raw=body.get("effectiveFrom").asString();var at=Instant.parse(raw);if(!raw.endsWith("Z")||!at.equals(at.truncatedTo(java.time.temporal.ChronoUnit.MICROS)))throw invalid();
            return new Change(at,new Rates(amount(rates,"intraFirstVnd"),amount(rates,"intraStepVnd"),amount(rates,"interFirstVnd"),amount(rates,"interStepVnd"),local));
        }catch(java.time.DateTimeException malformed){throw invalid();}
    }
    @GetMapping("/api/v1/pricing-operations/tariffs") ResponseEntity<TariffPublicationCommands.Page> list(HttpServletRequest r){
        boundary(r,Set.of("page","serviceCode"));String raw=r.getParameter("page");if(raw!=null&&!raw.matches("0|[1-9][0-9]{0,3}"))throw invalid();int page=raw==null?0:Integer.parseInt(raw);return result(()->service(r).list(page));
    }
    @GetMapping("/api/v1/pricing-operations/tariffs/{id}") ResponseEntity<Draft> get(@PathVariable String id,HttpServletRequest r){boundary(r,Set.of("serviceCode"));return result(()->service(r).get(uuid(id)));}
    @PostMapping("/api/v1/pricing-operations/tariffs") ResponseEntity<Draft> create(HttpServletRequest r)throws IOException{
        boundary(r,Set.of("serviceCode"));var change=change(body(r,Set.of("effectiveFrom","rates")));var key=key(r);return result(()->service(r).create(change,key));
    }
    @PatchMapping("/api/v1/pricing-operations/tariffs/{id}") ResponseEntity<Draft> update(@PathVariable String id,HttpServletRequest r)throws IOException{
        boundary(r,Set.of("serviceCode"));var change=change(body(r,Set.of("effectiveFrom","rates")));var key=key(r);long version=version(r);return result(()->service(r).update(uuid(id),version,change,key));
    }
    @PostMapping("/api/v1/pricing-operations/tariffs/{id}/publication") ResponseEntity<Draft> publish(@PathVariable String id,HttpServletRequest r)throws IOException{
        boundary(r,Set.of("serviceCode"));body(r,Set.of());var key=key(r);long version=version(r);return result(()->service(r).publish(uuid(id),version,key));
    }
    @PostMapping("/api/v1/pricing-operations/tariffs/{id}/preview") ResponseEntity<Preview> preview(@PathVariable String id,HttpServletRequest r)throws IOException{
        boundary(r,Set.of("serviceCode"));var value=body(r,Set.of("route","parcels"));var route=value.get("route");var parcels=value.get("parcels");
        if(!route.isObject()||!route.propertyNames().equals(Set.of("serviceCode","datasetVersion","originCode","destinationCode"))
            ||!parcels.isArray()||parcels.isEmpty()||parcels.size()>100)throw invalid();
        for(var field:route.properties())if(!field.getValue().isString())throw invalid();
        var scope=new Scope(route.get("serviceCode").asString(),route.get("datasetVersion").asString(),route.get("originCode").asString(),route.get("destinationCode").asString());
        List<PilotQuotes.Parcel> facts=new ArrayList<>();for(var p:parcels){if(!p.isObject()||!p.propertyNames().equals(Set.of("weightGrams","lengthMm","widthMm","heightMm")))throw invalid();facts.add(new PilotQuotes.Parcel(amount(p,"weightGrams"),amount(p,"lengthMm"),amount(p,"widthMm"),amount(p,"heightMm")));}
        return result(()->service(r).preview(uuid(id),scope,List.copyOf(facts)));
    }
    @GetMapping("/api/v1/pricing-operations/tariff-receipts/{key}") ResponseEntity<Receipt> receipt(@PathVariable String key,HttpServletRequest r){
        boundary(r,Set.of("operation","serviceCode"));Operation op;try{op=Operation.valueOf(r.getParameter("operation"));}catch(IllegalArgumentException|NullPointerException invalid){throw invalid();}return result(()->service(r).receipt(uuid(key),op));
    }
    private ResponseEntity<Map<String,String>> error(int status,String code){return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff").body(Map.of("code",code,"message","Request rejected."));}
    @ExceptionHandler(Failure.class)ResponseEntity<Map<String,String>> rejected(Failure f){return error(f.status,f.code);}
    @ExceptionHandler(TariffPublicationFailure.class)ResponseEntity<Map<String,String>> pricing(TariffPublicationFailure f){int status=switch(f.code()){case VALIDATION_FAILED->400;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;case PILOT_DISABLED,DEPENDENCY_UNAVAILABLE->503;default->409;};return error(status,f.code().name());}
    @ExceptionHandler(PricingPublicationAdmission.Failure.class)ResponseEntity<Map<String,String>> identity(PricingPublicationAdmission.Failure f){int status=switch(f.code()){case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case SERVICE_UNAVAILABLE->503;};return error(status,f.code().name());}
    @ExceptionHandler({IllegalStateException.class,org.springframework.dao.DataAccessException.class})ResponseEntity<Map<String,String>> unavailable(RuntimeException ignored){return error(503,"SERVICE_UNAVAILABLE");}
}

package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.orders.api.PublicShipmentTracking;
import com.elogistic.backend.workflow.internal.application.port.PublicShippingReads;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;

/** POST keeps the public lookup credential out of access-log URLs. No cookies/auth. */
@RestController @Profile("customer")
public final class PublicShipmentTrackingHttp {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final PublicShipmentTracking tracking;
    private final PublicShippingReads read;
    private final String origin;
    public PublicShipmentTrackingHttp(PublicShipmentTracking tracking,@Qualifier("publicTrackingReads")PublicShippingReads read,@Value("${identity.security.origin}")String origin){
        this.tracking=tracking;this.read=read;this.origin=origin;
    }
    @PostMapping("/api/v1/public/tracking/lookup")
    public ResponseEntity<PublicShipmentTracking.View> lookup(HttpServletRequest request)throws IOException{
        var origins=Collections.list(request.getHeaders("Origin"));
        if(!request.isSecure() || origins.size()!=1 || !origin.equals(origins.getFirst()))throw new Problem(403,"ORIGIN_REJECTED");
        if(request.getQueryString()!=null || request.getParameterMap().size()>0 || request.getContentType()==null
            || !request.getContentType().split(";",2)[0].equalsIgnoreCase("application/json"))throw new Problem(400,"VALIDATION_FAILED");
        byte[] bytes=request.getInputStream().readNBytes(257);
        try{
            if(bytes.length>256)throw new Problem(400,"VALIDATION_FAILED");
            String reference;
            try{
                var body=JSON.readTree(bytes);
                if(body==null || !body.isObject() || !body.propertyNames().equals(Set.of("reference"))
                    || !body.get("reference").isString())throw new Problem(400,"VALIDATION_FAILED");
                reference=body.get("reference").asString();
            }catch(Problem invalid){throw invalid;}catch(RuntimeException invalid){throw new Problem(400,"VALIDATION_FAILED");}
            return ResponseEntity.ok().headers(headers()).body(read.read(()->tracking.lookup(reference)));
        }finally{Arrays.fill(bytes,(byte)0);}
    }
    static HttpHeaders headers(){
        var result=new HttpHeaders();result.setCacheControl("no-store");
        result.set("X-Content-Type-Options","nosniff");result.set("Referrer-Policy","no-referrer");return result;
    }
    static final class Problem extends RuntimeException {
        final int status;final String code;Problem(int status,String code){super(code);this.status=status;this.code=code;}
    }
    @ExceptionHandler(Problem.class) ResponseEntity<Map<String,String>> invalid(Problem failure){return error(failure.status,failure.code);}
    @ExceptionHandler(PublicShipmentTracking.Failure.class) ResponseEntity<Map<String,String>> rejected(PublicShipmentTracking.Failure failure){
        return error(failure.code==PublicShipmentTracking.Code.LOOKUP_NOT_FOUND?404:503,failure.code.name());
    }
    @ExceptionHandler({IllegalStateException.class,org.springframework.dao.DataAccessException.class})
    ResponseEntity<Map<String,String>> unavailable(RuntimeException ignored){return error(503,"PUBLIC_TRACKING_UNAVAILABLE");}
    private static ResponseEntity<Map<String,String>> error(int status,String code){return ResponseEntity.status(status).headers(headers()).body(Map.of("code",code));}
}

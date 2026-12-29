package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @Profile("customer")
public final class CourierSitesHttp{
    private final CourierAdmission admission;private final StaffRequestContext requests;private final CourierSites sites;
    public CourierSitesHttp(CourierAdmission admission,@Qualifier("courierRequests")StaffRequestContext requests,CourierSites sites){this.admission=admission;this.requests=requests;this.sites=sites;}
    @GetMapping("/api/v1/courier/sites") public Map<String,Object> current(HttpServletRequest http){
        var request=requests.current();return admission.execute(request.encodedAccess(),request.requestId(),context->{
            try{if(!http.getMethod().equals("GET")||http.getQueryString()!=null||http.getInputStream().read()!=-1)throw new IllegalArgumentException("VALIDATION_FAILED");}
            catch(java.io.IOException unavailable){throw new IllegalStateException("SERVICE_UNAVAILABLE");}
            var current=sites.current(new CourierSites.Access(){
                public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
                public void requireCurrent(Object resource){admission.requireCurrent(context,resource);}
            });
            if ("application/vnd.argopost.courier-sites.v2+json".equals(http.getHeader("Accept")))
                return Map.of("items",current);
            return Map.of("items",current.stream().map(site -> Map.of("id",site.id(),"code",site.code(),
                "name",site.name(),"type",site.type(),"version",site.version())).toList());
        });
    }
    @ExceptionHandler(Exception.class) public ResponseEntity<Map<String,String>> denied(Exception failure){
        int status;String code;
        if(failure instanceof IdentityCommandFailure){status=401;code="SESSION_INVALID";}
        else if(failure instanceof IllegalArgumentException){status=400;code="VALIDATION_FAILED";}
        else if(failure instanceof CourierSites.ScopeChanged){status=403;code="AUTHORITY_REQUIRED";}
        else{status=503;code="SERVICE_UNAVAILABLE";}
        return ResponseEntity.status(status).header("Cache-Control","no-store").body(Map.of("code",code));
    }
}

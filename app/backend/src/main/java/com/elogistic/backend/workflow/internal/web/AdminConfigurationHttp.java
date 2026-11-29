package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.platform.api.AdminConfigurationFacts;
import jakarta.servlet.http.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Composition through public owners in the existing current-authority read-only transaction. */
@RestController @Profile("identity")
public final class AdminConfigurationHttp {
    public static final String PATH="/api/v1/admin/platform/configuration";
    private final AdminAdmission admission;private final AdminConfigurationFacts facts;private final Clock clock;
    public AdminConfigurationHttp(AdminAdmission admission,AdminConfigurationFacts facts,@Qualifier("identityHttpClock")Clock clock){this.admission=admission;this.facts=facts;this.clock=clock;}
    private record Scope(AdminReadContext actor) implements AdminConfigurationFacts.Access {
        public void requireConfigurationRead(){actor.require(AdminReadContext.ENTRY);actor.require(AdminReadContext.TECHNICAL);}
        public String environment(){actor.requireCurrent();return actor.environment();}
    }
    public record Coverage(String configurationVersions,String changeApprovals,String scheduledRollouts,String runtimeHealth){}
    public record Result(String scope,String environment,String rollout,Instant capturedAt,Instant observedAt,String access,List<AdminConfigurationFacts.Flag> flags,Coverage coverage){}
    @ModelAttribute public void headers(HttpServletResponse response){
        response.setHeader("Cache-Control","no-store");response.setHeader("Referrer-Policy","no-referrer");response.setHeader("X-Content-Type-Options","nosniff");
        if(response.getHeader("X-Request-Id")==null)response.setHeader("X-Request-Id",UUID.randomUUID().toString());
    }
    @GetMapping(PATH) public Result read(HttpServletRequest request){
        return admission.execute(actor->{
            var scope=new Scope(actor);scope.requireConfigurationRead();
            try{if(request.getQueryString()!=null||request.getContentLengthLong()>0||request.getHeader("Transfer-Encoding")!=null||request.getInputStream().read()!=-1)throw new AdminFailure("VALIDATION_FAILED");}
            catch(java.io.IOException unavailable){throw new AdminFailure("SERVICE_UNAVAILABLE");}
            var snapshot=facts.read(scope);Instant observed=clock.instant().truncatedTo(ChronoUnit.MICROS);
            if(!actor.environment().equals(snapshot.environment())||observed.isBefore(snapshot.capturedAt())||snapshot.flags().size()!=8)throw new AdminFailure("SERVICE_UNAVAILABLE");
            for(int i=0;i<8;i++){var flag=snapshot.flags().get(i);String key=AdminConfigurationFacts.KEYS.get(i);if(!key.equals(flag.key())||!key.substring(0,key.indexOf('.')).equals(flag.owner())||!"BOOLEAN".equals(flag.schema())||!"NON_SECRET_OPERATIONAL_METADATA".equals(flag.sensitivity()))throw new AdminFailure("SERVICE_UNAVAILABLE");}
            scope.requireConfigurationRead();
            return new Result("CURRENT_DEPLOYMENT_STARTUP",snapshot.environment(),"SANDBOX",snapshot.capturedAt(),observed,"READ_ONLY_RESTART_REQUIRED",snapshot.flags(),new Coverage("SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","NOT_INFERRED"));
        });
    }
    @ExceptionHandler(Exception.class) public ResponseEntity<Map<String,String>> rejected(Exception failure,HttpServletResponse response){
        String code=failure instanceof AdminFailure known?known.code():"SERVICE_UNAVAILABLE";
        int status=switch(code){case "VALIDATION_FAILED"->400;case "SESSION_INVALID"->401;case "ACCESS_DENIED"->403;default->503;};
        if(status==503)code="SERVICE_UNAVAILABLE";
        return ResponseEntity.status(status).header("Cache-Control","no-store").body(Map.of("code",code,"message","Request rejected.","requestId",response.getHeader("X-Request-Id")));
    }
}

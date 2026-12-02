package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CarrierNetworkCommands;
import com.elogistic.backend.identity.api.admin.*;
import jakarta.servlet.http.*;
import java.util.*;
import java.util.function.Function;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Current SYSTEM Network conjunction before path/header/body, replay or disclosure. */
@RestController @Profile("customer & identity")
public final class CarrierNetworkWriteHttp {
    private final AdminCommandAdmission authority;private final CarrierNetworkCommands registry;
    public CarrierNetworkWriteHttp(AdminCommandAdmission authority,CarrierNetworkCommands registry){this.authority=authority;this.registry=registry;}
    private <T>T run(HttpServletResponse response,Function<AdminCommandContext,T> work){return authority.executeNetwork(NetworkInput.id(response.getHeader("X-Request-Id")),work);}
    @PostMapping("/api/v1/admin/carrier-sites") public ResponseEntity<CarrierNetworkCommands.Receipt> createSite(HttpServletRequest request,HttpServletResponse response){return run(response,actor->{var input=NetworkInput.siteBody(request,true);var value=new CarrierNetworkCommands.SiteInput(NetworkInput.string(input,"code",32),NetworkInput.string(input,"type",7),NetworkInput.configuration(input));return created(registry.createSite(actor,NetworkInput.key(request),value,NetworkInput.reason(input)),"carrier-sites");});}
    @PostMapping("/api/v1/admin/carrier-sites/{id}/versions") public ResponseEntity<CarrierNetworkCommands.Receipt> reviseSite(@PathVariable String id,HttpServletRequest request,HttpServletResponse response){return run(response,actor->{var target=NetworkInput.id(id);long version=NetworkInput.version(request);var input=NetworkInput.siteBody(request,false);return created(registry.reviseSite(actor,NetworkInput.key(request),target,version,NetworkInput.configuration(input),NetworkInput.reason(input)),"carrier-sites");});}
    @PostMapping("/api/v1/admin/carrier-links") public ResponseEntity<CarrierNetworkCommands.Receipt> createLink(HttpServletRequest request,HttpServletResponse response){return run(response,actor->{var input=NetworkInput.linkBody(request);return created(registry.createLink(actor,NetworkInput.key(request),NetworkInput.link(input),NetworkInput.reason(input)),"carrier-links");});}
    @PostMapping("/api/v1/admin/carrier-links/{id}/versions") public ResponseEntity<CarrierNetworkCommands.Receipt> reviseLink(@PathVariable String id,HttpServletRequest request,HttpServletResponse response){return run(response,actor->{var target=NetworkInput.id(id);long version=NetworkInput.version(request);var input=NetworkInput.linkBody(request);return created(registry.reviseLink(actor,NetworkInput.key(request),target,version,NetworkInput.link(input),NetworkInput.reason(input)),"carrier-links");});}
    @GetMapping("/api/v1/admin/carrier-commands/{key}") public CarrierNetworkCommands.Receipt receipt(@PathVariable String key,HttpServletRequest request,HttpServletResponse response){return run(response,actor->{NetworkInput.noQuery(request);NetworkInput.noBody(request);return registry.receipt(actor,NetworkInput.id(key));});}
    private static ResponseEntity<CarrierNetworkCommands.Receipt> created(CarrierNetworkCommands.Receipt value,String resource){return ResponseEntity.status(201).header("Cache-Control","no-store").header("ETag","\"v"+value.committedVersion()+"\"").header("Location","/api/v1/admin/"+resource+"/"+value.targetId()).body(value);}
    @ExceptionHandler(Exception.class) public ResponseEntity<Map<String,String>> rejected(Exception error,HttpServletResponse response){
        int status=503;String code="SERVICE_UNAVAILABLE";
        if(error instanceof NetworkInput.Problem failure){status=failure.status;code=failure.code;}
        else if(error instanceof AdminFailure failure){code=failure.code();status=switch(code){case "SESSION_INVALID"->401;case "ACCESS_DENIED"->403;case "VALIDATION_FAILED"->400;default->503;};}
        else if(error instanceof CarrierNetworkCommands.Failure failure){code=failure.code().name();status=switch(failure.code()){case AUTHORITY_REQUIRED->403;case VALIDATION_FAILED->400;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT,RESOURCE_IN_USE->409;default->503;};}
        return ResponseEntity.status(status).header("Cache-Control","no-store").body(Map.of("code",code,"message","Request rejected.","requestId",Objects.toString(response.getHeader("X-Request-Id"),"")));
    }
}

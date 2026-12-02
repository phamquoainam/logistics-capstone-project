package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.merchant.api.CoverageAdministration;
import jakarta.servlet.http.*;
import java.util.*;
import java.util.function.Function;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Workflow composes issued Network authority with the Merchant-owned producer. */
@RestController @Profile("customer & identity")
public final class NetworkCoverageWriteHttp {
    private final AdminCommandAdmission authority;private final CoverageAdministration coverage;
    public NetworkCoverageWriteHttp(AdminCommandAdmission authority,CoverageAdministration coverage){this.authority=authority;this.coverage=coverage;}
    private <T>T run(HttpServletResponse response,Function<AdminCommandContext,T> operation){return authority.executeNetwork(NetworkInput.id(response.getHeader("X-Request-Id")),operation);}
    @PostMapping("/api/v1/admin/network-coverage") public ResponseEntity<CoverageAdministration.Receipt> create(HttpServletRequest request,HttpServletResponse response){return run(response,actor->{var body=NetworkInput.coverageBody(request);return receipt(coverage.create(actor,NetworkInput.key(request),NetworkInput.coverage(body),NetworkInput.reason(body)),201);});}
    @PostMapping("/api/v1/admin/network-coverage/{id}/publish") public ResponseEntity<CoverageAdministration.Receipt> publish(@PathVariable String id,HttpServletRequest request,HttpServletResponse response){return run(response,actor->{UUID target=NetworkInput.id(id);long version=NetworkInput.version(request);var body=NetworkInput.body(request,Set.of("reason"));return receipt(coverage.publish(actor,NetworkInput.key(request),target,version,NetworkInput.reason(body)),200);});}
    private static ResponseEntity<CoverageAdministration.Receipt> receipt(CoverageAdministration.Receipt value,int status){return ResponseEntity.status(status).header("Cache-Control","no-store").header("ETag","\"v"+value.committedVersion()+"\"").header("Location","/api/v1/admin/network-coverage/"+value.targetId()).body(value);}
    @ExceptionHandler(Exception.class) public ResponseEntity<Map<String,String>> rejected(Exception error,HttpServletResponse response){return NetworkErrors.response(error,response);}
}

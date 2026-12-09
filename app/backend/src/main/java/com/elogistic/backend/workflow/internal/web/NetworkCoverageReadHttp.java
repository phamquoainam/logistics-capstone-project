package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.merchant.api.NetworkCoverageReads;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @Profile("customer & identity")
public final class NetworkCoverageReadHttp {
    private final AdminAdmission admission;private final NetworkCoverageReads coverage;
    public NetworkCoverageReadHttp(AdminAdmission admission,NetworkCoverageReads coverage){this.admission=admission;this.coverage=coverage;}
    private void current(AdminReadContext actor){admission.requireCurrent(actor);actor.require(AdminReadContext.ENTRY);actor.require(AdminReadContext.NETWORK);}
    @GetMapping("/api/v1/admin/network-coverage") public NetworkCoverageReads.Page list(HttpServletRequest request){return admission.execute(actor->{current(actor);var page=NetworkInput.cursor(NetworkInput.query(request,Set.of("after","limit")));return coverage.list(actor,page.after(),page.limit());});}
    @GetMapping("/api/v1/admin/network-coverage/{id}") public ResponseEntity<NetworkCoverageReads.Revision> get(@PathVariable String id,HttpServletRequest request){return admission.execute(actor->{current(actor);NetworkInput.noQuery(request);NetworkInput.noBody(request);var value=coverage.get(actor,NetworkInput.id(id));return ResponseEntity.ok().header("Cache-Control","no-store").eTag("\"v"+value.version()+"\"").body(value);});}
    @ExceptionHandler(Exception.class) public ResponseEntity<Map<String,String>> rejected(Exception error,HttpServletResponse response){return NetworkErrors.response(error,response);}
}

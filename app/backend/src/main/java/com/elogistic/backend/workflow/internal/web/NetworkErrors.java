package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.AdminFailure;
import com.elogistic.backend.dispatch.api.CarrierNetworkCommands;
import com.elogistic.backend.merchant.api.CoverageAdministration;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import org.springframework.http.ResponseEntity;

/** Only finite owner codes leave the boundary; transaction/provider diagnostics stay private. */
final class NetworkErrors {
    static ResponseEntity<Map<String,String>> response(Exception error,HttpServletResponse response){
        int status=503;String code="SERVICE_UNAVAILABLE";
        if(error instanceof NetworkInput.Problem failure){status=failure.status;code=failure.code;}
        else if(error instanceof AdminFailure failure){code=failure.code();status=switch(code){case "SESSION_INVALID"->401;case "ACCESS_DENIED"->403;case "VALIDATION_FAILED"->400;default->503;};}
        else if(error instanceof CarrierNetworkCommands.Failure||error instanceof CoverageAdministration.Failure){
            code=error instanceof CarrierNetworkCommands.Failure failure?failure.code().name():((CoverageAdministration.Failure)error).code().name();
            status=switch(code){case "AUTHORITY_REQUIRED"->403;case "VALIDATION_FAILED"->400;case "RESOURCE_NOT_FOUND"->404;case "PRECONDITION_STALE"->412;case "STATE_CONFLICT","IDEMPOTENCY_CONFLICT","RESOURCE_IN_USE"->409;default->503;};
        }
        return ResponseEntity.status(status).header("Cache-Control","no-store").body(Map.of("code",code,"message","Request rejected.","requestId",Objects.toString(response.getHeader("X-Request-Id"),"")));
    }
    private NetworkErrors(){}
}

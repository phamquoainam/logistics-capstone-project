package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.AdminFailure;
import com.elogistic.backend.merchant.api.GovernanceFailure;
import com.elogistic.backend.notifications.api.AdminWorkNotificationReads;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @Profile("identity")
public final class AdminWorkNotificationsHttp {
    public static final String PATH="/api/v1/admin/notifications";
    private final AdminWorkNotificationReads notifications;
    public AdminWorkNotificationsHttp(AdminWorkNotificationReads notifications){this.notifications=notifications;}
    @ModelAttribute public void headers(HttpServletResponse response){response.setHeader("Cache-Control","no-store");response.setHeader("Referrer-Policy","no-referrer");response.setHeader("X-Content-Type-Options","nosniff");try{UUID.fromString(response.getHeader("X-Request-Id"));}catch(Exception invalid){response.setHeader("X-Request-Id",UUID.randomUUID().toString());}}
    @GetMapping(PATH) public AdminWorkNotificationReads.Result read(HttpServletRequest request,HttpServletResponse response){
        notifications.requireAuthority();
        try{if(request.getContentLengthLong()>0||request.getHeader("Transfer-Encoding")!=null||request.getInputStream().read()!=-1||request.getParameterMap().entrySet().stream().anyMatch(e->!Set.of("from","to","page").contains(e.getKey())||e.getValue().length!=1))throw new AdminFailure("VALIDATION_FAILED");}catch(java.io.IOException unavailable){throw new AdminFailure("SERVICE_UNAVAILABLE");}
        return notifications.read(UUID.fromString(response.getHeader("X-Request-Id")),new AdminWorkNotificationReads.Input(request.getParameter("from"),request.getParameter("to"),request.getParameter("page")));
    }
    @ExceptionHandler(Exception.class) public ResponseEntity<Map<String,String>> rejected(Exception failure,HttpServletResponse response){
        String code=failure instanceof AdminFailure known?known.code():failure instanceof GovernanceFailure known?known.code().name():"SERVICE_UNAVAILABLE";
        int status=switch(code){case "VALIDATION_FAILED"->400;case "SESSION_INVALID"->401;case "ACCESS_DENIED"->403;case "SNAPSHOT_EXPIRED"->409;default->503;};if(status==503)code="SERVICE_UNAVAILABLE";
        return ResponseEntity.status(status).header("Cache-Control","no-store").body(Map.of("code",code,"message","Request rejected.","requestId",response.getHeader("X-Request-Id")));
    }
}

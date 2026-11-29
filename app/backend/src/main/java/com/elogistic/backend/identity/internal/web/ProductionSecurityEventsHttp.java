package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;

/** Single D5 self-only GET, called after persisted SYSTEM authentication by the existing guard. */
public final class ProductionSecurityEventsHttp {
    private static final String PATH="/api/v1/admin/security-events";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final IdentitySecurityEventQueries queries;private final IdentityAdministrationCommands authority;
    public ProductionSecurityEventsHttp(IdentitySecurityEventQueries queries,IdentityAdministrationCommands authority){this.queries=Objects.requireNonNull(queries);this.authority=Objects.requireNonNull(authority);}
    public boolean matches(HttpServletRequest request){return "GET".equals(request.getMethod())&&request.getRequestURI().substring(request.getContextPath().length()).equals(PATH);}
    public void handle(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException{
        response.setHeader("Cache-Control","no-store");response.setHeader("X-Request-Id",requestId.toString());
        try{
            authority.listIdentityRoles(requestId);
            var parameters=request.getParameterMap();
            if(request.getInputStream().read()!=-1||parameters.keySet().stream().anyMatch(k->!Set.of("from","to","type","before","limit").contains(k))||parameters.values().stream().anyMatch(values->values.length!=1))throw new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);
            String raw=request.getParameter("limit");Integer limit=null;
            if(raw!=null){if(!raw.matches("[1-9][0-9]?"))throw new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);limit=Integer.valueOf(raw);if(limit>50)throw new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);}
            var result=queries.listOwnEvents(new IdentitySecurityEventQueries.Query(requestId,request.getParameter("from"),request.getParameter("to"),request.getParameter("type"),request.getParameter("before"),limit));
            String body=JSON.writeValueAsString(result);response.setStatus(200);response.setContentType("application/json;charset=UTF-8");response.getWriter().write(body);
        }catch(IdentityCommandFailure failure){int status=switch(failure.code()){case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case VALIDATION_FAILED->400;default->503;};ProductionReadGuard.deny(response,status,status==503?"SERVICE_UNAVAILABLE":failure.code().name());}
        catch(RuntimeException unavailable){ProductionReadGuard.deny(response,503,"SERVICE_UNAVAILABLE");}
    }
}

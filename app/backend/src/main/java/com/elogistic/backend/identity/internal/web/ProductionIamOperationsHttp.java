package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/** Exact two D7 reads after persisted SYSTEM authentication; no source chosen by request actor/Realm. */
public final class ProductionIamOperationsHttp {
    private static final Pattern PATH=Pattern.compile("/api/v1/admin/users/([^/]+)/(invitation-delivery|my-administration-events)");
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final IdentityIamOperationsQueries queries;private final IdentityAdministrationCommands authority;
    public ProductionIamOperationsHttp(IdentityIamOperationsQueries queries,IdentityAdministrationCommands authority){this.queries=Objects.requireNonNull(queries);this.authority=Objects.requireNonNull(authority);}
    public boolean matches(HttpServletRequest request){return "GET".equals(request.getMethod())&&PATH.matcher(request.getRequestURI().substring(request.getContextPath().length())).matches();}
    private static IdentityCommandFailure invalid(){return new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);}
    public void handle(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException{
        response.setHeader("Cache-Control","no-store");response.setHeader("X-Request-Id",requestId.toString());
        try{
            authority.listIdentityRoles(requestId);
            var path=PATH.matcher(request.getRequestURI().substring(request.getContextPath().length()));if(!path.matches())throw invalid();
            UUID target;try{target=UUID.fromString(path.group(1));if(!target.toString().equals(path.group(1))||target.equals(new UUID(0,0)))throw invalid();}catch(IllegalArgumentException failure){throw invalid();}
            // Current target authority before revealing query/body diagnostics or consulting source.
            queries.requireTarget(target,requestId);
            boolean delivery=path.group(2).equals("invitation-delivery");var parameters=request.getParameterMap();
            if(request.getInputStream().read()!=-1||parameters.keySet().stream().anyMatch(k->delivery||!Set.of("from","to","type","before","limit").contains(k))||parameters.values().stream().anyMatch(v->v.length!=1))throw invalid();
            Object result;
            if(delivery)result=queries.invitationDelivery(target,requestId);
            else{
                String raw=request.getParameter("limit");Integer limit=null;if(raw!=null){if(!raw.matches("[1-9][0-9]?"))throw invalid();limit=Integer.valueOf(raw);if(limit>50)throw invalid();}
                result=queries.ownAdministrationEvents(new IdentityIamOperationsQueries.Query(requestId,target,request.getParameter("from"),request.getParameter("to"),request.getParameter("type"),request.getParameter("before"),limit));
            }
            String body=JSON.writeValueAsString(result);response.setStatus(200);response.setContentType("application/json;charset=UTF-8");response.getWriter().write(body);
        }catch(IdentityCommandFailure failure){int status=switch(failure.code()){case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case ACCOUNT_NOT_ACCESSIBLE->404;case VALIDATION_FAILED->400;default->503;};ProductionReadGuard.deny(response,status,status==503?"SERVICE_UNAVAILABLE":failure.code().name());}
        catch(RuntimeException unavailable){ProductionReadGuard.deny(response,503,"SERVICE_UNAVAILABLE");}
    }
}

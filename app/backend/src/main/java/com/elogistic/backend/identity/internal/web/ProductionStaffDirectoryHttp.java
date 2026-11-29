package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;

/** D4 GET surface, behind the existing persisted SYSTEM authentication and request scope. */
public final class ProductionStaffDirectoryHttp {
    private static final String BASE="/api/v1/admin/staff";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final IdentityStaffDirectoryQueries queries;
    private final IdentityAdministrationCommands authority;
    public ProductionStaffDirectoryHttp(IdentityStaffDirectoryQueries queries,IdentityAdministrationCommands authority){this.queries=Objects.requireNonNull(queries);this.authority=Objects.requireNonNull(authority);}
    public boolean matches(HttpServletRequest request){String path=request.getRequestURI().substring(request.getContextPath().length());return "GET".equals(request.getMethod())&&(path.equals(BASE)||path.startsWith(BASE+"/"));}
    private static UUID id(String value){
        if(value==null||!value.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")||value.equals("00000000-0000-0000-0000-000000000000"))throw new IllegalArgumentException();
        return UUID.fromString(value);
    }
    public void handle(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException{
        response.setHeader("Cache-Control","no-store");response.setHeader("X-Request-Id",requestId.toString());
        try{
            authority.listIdentityRoles(requestId);
            Object value;
            try{
                if(request.getInputStream().read()!=-1)throw new IllegalArgumentException();
                String path=request.getRequestURI().substring(request.getContextPath().length());var parameters=request.getParameterMap();
                if(path.equals(BASE)){
                    if(parameters.keySet().stream().anyMatch(k->!Set.of("after","limit").contains(k))||parameters.values().stream().anyMatch(v->v.length!=1))throw new IllegalArgumentException();
                    String raw=request.getParameter("limit");Integer limit=null;
                    if(raw!=null){if(!raw.matches("[1-9][0-9]?"))throw new IllegalArgumentException();limit=Integer.valueOf(raw);if(limit>50)throw new IllegalArgumentException();}
                    UUID after=parameters.containsKey("after")?id(request.getParameter("after")):null;
                    value=queries.listStaff(new IdentityStaffDirectoryQueries.Query(requestId,after,limit));
                }else{
                    if(!parameters.isEmpty())throw new IllegalArgumentException();
                    value=queries.getStaff(id(path.substring(BASE.length()+1)),requestId);
                }
            }catch(IllegalArgumentException invalid){ProductionReadGuard.deny(response,400,"VALIDATION_FAILED");return;}
            String body=JSON.writeValueAsString(value);response.setStatus(200);response.setContentType("application/json;charset=UTF-8");response.getWriter().write(body);
        }catch(IdentityCommandFailure denied){
            int status=switch(denied.code()){case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case ACCOUNT_NOT_ACCESSIBLE->404;case VALIDATION_FAILED->400;default->503;};
            ProductionReadGuard.deny(response,status,status==503?"SERVICE_UNAVAILABLE":denied.code().name());
        }catch(RuntimeException unavailable){ProductionReadGuard.deny(response,503,"SERVICE_UNAVAILABLE");}
    }
}

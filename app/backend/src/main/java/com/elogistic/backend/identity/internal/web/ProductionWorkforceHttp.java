package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.port.IdentityRateLimiter;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.identity.api.StaffAdministration.Code.*;

/** New M0 routes behind the existing SYSTEM browser guard; frozen Staff/IAM routes keep their contract. */
public final class ProductionWorkforceHttp {
    private static final String BASE="/api/v1/admin/workforce",RECEIPTS=BASE+"-commands/";
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final StaffAdministration authority;private final WorkforceCommands commands;private final WorkforceQueries queries;private final IdentityRateLimiter limiter;
    private final ProductionFinanceCapabilitiesHttp finance;
    private ProductionWorkforceHttp(){authority=null;commands=null;queries=null;limiter=null;finance=null;}
    public static ProductionWorkforceHttp disabled(){return new ProductionWorkforceHttp();}
    public ProductionWorkforceHttp(StaffAdministration authority,WorkforceCommands commands,WorkforceQueries queries,IdentityRateLimiter limiter){this(authority,commands,queries,limiter,null);}
    public ProductionWorkforceHttp(StaffAdministration authority,WorkforceCommands commands,WorkforceQueries queries,IdentityRateLimiter limiter,ProductionFinanceCapabilitiesHttp finance){this.authority=Objects.requireNonNull(authority);this.commands=Objects.requireNonNull(commands);this.queries=Objects.requireNonNull(queries);this.limiter=Objects.requireNonNull(limiter);this.finance=finance;}
    private static String path(HttpServletRequest request){return request.getRequestURI().substring(request.getContextPath().length());}
    public boolean matches(HttpServletRequest request){String p=path(request);return !p.matches(BASE+"/[^/]+/sites(?:/.*)?")&&(p.equals(BASE)||p.startsWith(BASE+"/")||p.startsWith(RECEIPTS));}
    public boolean mutation(HttpServletRequest request){String p=path(request);return finance!=null&&finance.mutation(request)||"POST".equals(request.getMethod())&&(p.equals(BASE+"/invitations")||p.matches(BASE+"/[a-f0-9-]{36}/invitation/(resend|cancel)")||p.matches(BASE+"/[a-f0-9-]{36}/sites(?:/[a-f0-9-]{36}/revoke)?"))||"PUT".equals(request.getMethod())&&p.matches(BASE+"/[a-f0-9-]{36}/state");}
    private record Response(int status,Object body,Long version,String location){}
    public void handle(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException{
        try{
            if(authority==null)throw new StaffAdministration.Failure(SERVICE_UNAVAILABLE);
            if(finance!=null&&finance.matches(request)){finance.handle(request,response,requestId);return;}
            Response result=authority.execute(requestId,targetHint(request),context->{
                String p=path(request);boolean read="GET".equals(request.getMethod());
                if(read){
                    if(bodyPresent(request))throw invalid();
                    if(p.equals(BASE)){
                        var parameters=request.getParameterMap();if(parameters.keySet().stream().anyMatch(k->!Set.of("purpose","state","after","limit").contains(k))||parameters.values().stream().anyMatch(v->v.length!=1))throw invalid();
                        WorkforceCommands.Purpose purpose=null;if(request.getParameter("purpose")!=null)try{purpose=WorkforceCommands.Purpose.valueOf(request.getParameter("purpose"));}catch(IllegalArgumentException e){throw invalid();}
                        Integer limit=null;String raw=request.getParameter("limit");if(raw!=null){if(!raw.matches("[1-9][0-9]?"))throw invalid();limit=Integer.valueOf(raw);if(limit>50)throw invalid();}
                        return new Response(200,queries.list(context,new WorkforceQueries.Query(purpose,request.getParameter("state"),request.getParameter("after"),limit)),null,null);
                    }
                    if(request.getQueryString()!=null)throw invalid();
                    if(p.startsWith(RECEIPTS))return new Response(200,queries.receipt(context,id(p.substring(RECEIPTS.length()))),null,null);
                    if(p.startsWith(BASE+"/")){var record=queries.detail(context,id(p.substring(BASE.length()+1)));return new Response(200,record,record.version(),null);}
                }
                if("POST".equals(request.getMethod())&&p.equals(BASE+"/invitations")){
                    if(request.getQueryString()!=null||request.getHeader("If-Match")!=null)throw invalid();
                    UUID key=id(header(request,"Idempotency-Key"));byte[] body=body(request);
                    try{
                        var input=JSON.readTree(body);if(input==null||!input.isObject()||!input.propertyNames().equals(Set.of("displayName","email","purpose","reason")))throw invalid();
                        WorkforceCommands.Purpose purpose;try{purpose=WorkforceCommands.Purpose.valueOf(string(input,"purpose",16));}catch(IllegalArgumentException e){throw invalid();}
                        var invitation=new WorkforceCommands.Invitation(string(input,"displayName",120),string(input,"email",254),purpose,string(input,"reason",500));
                        limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_ACCOUNT,"WORKFORCE:INVITE:"+invitation.email()),new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_IP,"WORKFORCE:INVITE:"+ProductionAuthenticationHttp.clientAddress(request))));
                        var receipt=commands.invite(context,key,invitation);return new Response(201,receipt,receipt.committedVersion(),BASE+"/"+receipt.targetId());
                    }catch(StaffAdministration.Failure|IdentityRateLimiter.Exhausted|IdentityRateLimiter.Unavailable e){throw e;}
                    catch(RuntimeException malformed){throw invalid();}
                    finally{Arrays.fill(body,(byte)0);}
                }
                if("PUT".equals(request.getMethod())&&p.matches(BASE+"/[a-f0-9-]{36}/state")){
                    if(request.getQueryString()!=null)throw invalid();UUID target=id(p.substring(BASE.length()+1,BASE.length()+37));UUID key=id(header(request,"Idempotency-Key"));long version=version(request);byte[] body=body(request);
                    try{var input=JSON.readTree(body);if(input==null||!input.isObject()||!input.propertyNames().equals(Set.of("state","reason")))throw invalid();var receipt=commands.state(context,key,new WorkforceCommands.StateChange(target,version,string(input,"state",16),string(input,"reason",500)));return new Response(200,receipt,receipt.committedVersion(),null);}
                    catch(StaffAdministration.Failure e){throw e;}catch(RuntimeException malformed){throw invalid();}finally{Arrays.fill(body,(byte)0);}
                }
                if("POST".equals(request.getMethod())&&p.matches(BASE+"/[a-f0-9-]{36}/invitation/(resend|cancel)")){
                    if(request.getQueryString()!=null)throw invalid();UUID target=id(p.substring(BASE.length()+1,BASE.length()+37));UUID key=id(header(request,"Idempotency-Key"));long version=version(request);byte[] body=body(request);
                    try{
                        var input=JSON.readTree(body);if(input==null||!input.isObject()||!input.propertyNames().equals(Set.of("reason")))throw invalid();String action=p.endsWith("/resend")?"RESEND":"CANCEL";
                        if(action.equals("RESEND"))limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_ACCOUNT,"WORKFORCE:RESEND:"+target),new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_IP,"WORKFORCE:RESEND:"+ProductionAuthenticationHttp.clientAddress(request))));
                        var receipt=commands.disposition(context,key,new WorkforceCommands.InvitationDisposition(target,version,action,string(input,"reason",500)));return new Response(200,receipt,receipt.committedVersion(),null);
                    }catch(StaffAdministration.Failure|IdentityRateLimiter.Exhausted|IdentityRateLimiter.Unavailable e){throw e;}catch(RuntimeException malformed){throw invalid();}finally{Arrays.fill(body,(byte)0);}
                }
                throw new StaffAdministration.Failure(RESOURCE_NOT_FOUND);
            });
            // Nothing is emitted before the transaction's final current-authority check and physical commit.
            String body=JSON.writeValueAsString(result.body());response.setStatus(result.status());response.setContentType("application/json;charset=UTF-8");if(result.version()!=null)response.setHeader("ETag","\"v"+result.version()+"\"");if(result.location()!=null)response.setHeader("Location",result.location());response.getWriter().write(body);
        }catch(StaffAdministration.Failure failure){int status=switch(failure.code()){case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case VALIDATION_FAILED->400;case INVALID_ACCOUNT_STATE,IDENTITY_CONFLICT,IDEMPOTENCY_CONFLICT->409;case PRECONDITION_REQUIRED->428;case PRECONDITION_STALE->412;case RATE_LIMITED->429;default->503;};if(status==429)response.setHeader("Retry-After","3600");ProductionReadGuard.deny(response,status,failure.code().name());}
        catch(IdentityRateLimiter.Exhausted exhausted){response.setHeader("Retry-After",Integer.toString(exhausted.retryAfter));ProductionReadGuard.deny(response,429,"RATE_LIMITED");}
        catch(RuntimeException unavailable){ProductionReadGuard.deny(response,503,"SERVICE_UNAVAILABLE");}
    }
    private static boolean bodyPresent(HttpServletRequest request){try{return request.getInputStream().read()!=-1;}catch(IOException invalid){throw invalid();}}
    private static String header(HttpServletRequest request,String name){var values=Collections.list(request.getHeaders(name));if(values.size()!=1)throw invalid();return values.getFirst();}
    private static byte[] body(HttpServletRequest request){
        String type=header(request,"Content-Type");if(!type.split(";",2)[0].equalsIgnoreCase("application/json"))throw invalid();
        try{byte[] bytes=request.getInputStream().readNBytes(16385);if(bytes.length>16384){Arrays.fill(bytes,(byte)0);throw invalid();}return bytes;}catch(IOException failure){throw invalid();}
    }
    private static String string(JsonNode input,String field,int max){var value=input.get(field);if(value==null||!value.isString())throw invalid();String s=value.asString();if(s.isEmpty()||s.length()>max||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(s))throw invalid();return s;}
    private static UUID id(String value){try{var id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw invalid();return id;}catch(IllegalArgumentException e){throw invalid();}}
    private static UUID targetHint(HttpServletRequest request){String p=path(request);if(!p.startsWith(BASE+"/"))return null;String first=p.substring(BASE.length()+1).split("/",2)[0];try{return id(first);}catch(StaffAdministration.Failure ignored){return null;}}
    private static long version(HttpServletRequest request){var values=Collections.list(request.getHeaders("If-Match"));if(values.isEmpty())throw new StaffAdministration.Failure(PRECONDITION_REQUIRED);if(values.size()!=1||!values.getFirst().matches("\"v[1-9][0-9]{0,18}\""))throw invalid();try{return Long.parseLong(values.getFirst().substring(2,values.getFirst().length()-1));}catch(NumberFormatException invalid){throw invalid();}}
    private static StaffAdministration.Failure invalid(){return new StaffAdministration.Failure(VALIDATION_FAILED);}
}

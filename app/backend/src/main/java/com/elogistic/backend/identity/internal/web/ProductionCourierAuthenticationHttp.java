package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.domain.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Native JSON transport only. All password/session/proof state changes use existing engines. */
public final class ProductionCourierAuthenticationHttp {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private static final String PREFIX="/api/v1/courier-auth/";
    private final IdentitySessionCommands sessions;
    private final StaffInvitationActivation activation;
    private final CourierRecoveryCommands recovery;
    private final IdentityRateLimiter limiter;
    private final ProductionAccessTokens tokens;
    private final Clock clock;
    public ProductionCourierAuthenticationHttp(IdentitySessionCommands sessions,StaffInvitationActivation activation,CourierRecoveryCommands recovery,IdentityRateLimiter limiter,ProductionAccessTokens tokens,Clock clock){this.sessions=Objects.requireNonNull(sessions);this.activation=Objects.requireNonNull(activation);this.recovery=Objects.requireNonNull(recovery);this.limiter=Objects.requireNonNull(limiter);this.tokens=Objects.requireNonNull(tokens);this.clock=Objects.requireNonNull(clock);}
    public boolean matches(HttpServletRequest request){return request.getMethod().equals("POST")&&Set.of(PREFIX+"activation",PREFIX+"login",PREFIX+"refresh",PREFIX+"logout",PREFIX+"recovery",PREFIX+"recovery/confirm").contains(path(request));}
    public void handle(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException{
        String operation=path(request).substring(PREFIX.length());
        if(!request.getParameterMap().isEmpty())throw validation();
        switch(operation){
            case "recovery"->{
                var input=body(request,Set.of("email"));String email=input.get("email").asString();
                limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_ACCOUNT,"COURIER:RECOVERY:"+email),new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_IP,"COURIER:RECOVERY:"+ProductionAuthenticationHttp.clientAddress(request))));
                recovery.request(email,requestId);response.setStatus(202);
            }
            case "recovery/confirm"->{
                var input=body(request,Set.of("token","password"));
                try(var envelope=CourierProofEnvelope.parse(input.get("token").asString())){
                    limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.INVITATION_TOKEN,"COURIER:RECOVERY:"+envelope.proofId()),new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_IP,"COURIER:RECOVERY_CONFIRM:"+ProductionAuthenticationHttp.clientAddress(request))));
                    byte[] raw=envelope.verifier();try{recovery.confirm(envelope.proofId(),raw,input.get("password").asString(),requestId);}finally{Arrays.fill(raw,(byte)0);}response.setStatus(204);
                }catch(IllegalArgumentException malformed){throw validation();}
            }
            case "activation"->{
                var input=body(request,Set.of("token","password"));
                try(var envelope=CourierProofEnvelope.parse(input.get("token").asString())){
                    limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.INVITATION_TOKEN,"COURIER:"+envelope.proofId()),new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_IP,"COURIER:ACTIVATE:"+ProductionAuthenticationHttp.clientAddress(request))));
                    byte[] raw=envelope.verifier();try{activation.accept(envelope.proofId(),raw,input.get("password").asString(),envelope.proofId(),requestId);}finally{Arrays.fill(raw,(byte)0);}
                    response.setStatus(204);
                }catch(IllegalArgumentException malformed){throw validation();}
            }
            case "login"->{
                var input=body(request,Set.of("email","password"));String email=input.get("email").asString(),password=input.get("password").asString();
                try{new CustomerEmail(email);PasswordPolicy.validateLogin(password);}catch(DomainViolation malformed){throw validation();}
                var reservation=limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.LOGIN_ACCOUNT,"COURIER:"+email),new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.LOGIN_IP,"COURIER:"+ProductionAuthenticationHttp.clientAddress(request))));
                IdentitySessionCommands.Result result;
                try{result=sessions.loginIdentity(new IdentitySessionCommands.Login(email,password,requestId));}
                catch(IdentityCommandFailure failure){if(failure.code()==IdentityCommandFailure.Code.INVALID_CREDENTIALS)reservation.finishLogin(false);throw failure;}
                try(result){reservation.finishLogin(true);success(response,result);}
            }
            case "refresh","logout"->{
                var input=body(request,Set.of("refreshToken"));byte[] raw=refresh(input.get("refreshToken").asString());
                try(var command=new IdentitySessionCommands.Token(raw,requestId)){
                    if(operation.equals("logout")){sessions.logoutIdentity(command);response.setStatus(204);}
                    else try(var result=sessions.refreshIdentity(command)){success(response,result);}
                }finally{Arrays.fill(raw,(byte)0);}
            }
            default->throw validation();
        }
    }
    private void success(HttpServletResponse response,IdentitySessionCommands.Result result)throws IOException{
        String encoded=tokens.issue(result.access());if(!clock.instant().isBefore(result.absoluteExpiresAt()))throw new IdentityRateLimiter.Unavailable();
        byte[] refresh=result.refreshToken();
        try{json(response,Map.of("accountId",result.access().accountId(),"accessToken",encoded,"refreshToken",new String(refresh,StandardCharsets.US_ASCII),"expiresAt",result.access().expiresAt().toString(),"absoluteExpiresAt",result.absoluteExpiresAt().toString()));}
        finally{Arrays.fill(refresh,(byte)0);}
    }
    private static byte[] refresh(String value){
        if(value==null||!value.matches("[A-Za-z0-9_-]{43}"))throw validation();byte[] decoded=null;
        try{decoded=Base64.getUrlDecoder().decode(value);if(decoded.length!=32||!value.equals(Base64.getUrlEncoder().withoutPadding().encodeToString(decoded)))throw validation();return value.getBytes(StandardCharsets.US_ASCII);}
        catch(IllegalArgumentException malformed){throw validation();}finally{if(decoded!=null)Arrays.fill(decoded,(byte)0);}
    }
    private static JsonNode body(HttpServletRequest request,Set<String> fields)throws IOException{
        if(request.getContentType()==null||!request.getContentType().split(";",2)[0].equalsIgnoreCase("application/json"))throw validation();
        byte[] bytes=request.getInputStream().readNBytes(8193);
        try{if(bytes.length>8192)throw validation();var input=JSON.readTree(bytes);if(input==null||!input.isObject()||!input.propertyNames().equals(fields)||fields.stream().anyMatch(field->!input.get(field).isString()))throw validation();return input;}
        catch(IdentityCommandFailure failure){throw failure;}catch(RuntimeException malformed){throw validation();}finally{Arrays.fill(bytes,(byte)0);}
    }
    static String path(HttpServletRequest request){return request.getRequestURI().substring(request.getContextPath().length());}
    static void json(HttpServletResponse response,Object value)throws IOException{String body=JSON.writeValueAsString(value);response.setStatus(200);response.setContentType("application/json;charset=UTF-8");response.getWriter().write(body);}
    static void deny(HttpServletResponse response,int status,String code)throws IOException{if(!response.isCommitted()){response.setStatus(status);response.setContentType("application/json;charset=UTF-8");response.getWriter().write(JSON.writeValueAsString(Map.of("code",code)));}}
    private static IdentityCommandFailure validation(){return new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);}
}

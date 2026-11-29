package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.port.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** ADR-0019 opt-in Local/Test adapter. Guard admits Bearer commands; activation uses preauth CSRF. */
public final class ProductionIamInvitationHttp {
    private static final String USERS="/api/v1/admin/users",ACCEPT="/api/v1/auth/invitations/accept";
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final IdentityProvisionCommands provision;
    private final IdentityAdministrationCommands administration;
    private final IdentityInvitationCommands activation;
    private final ProductionAccessAdmission admission;
    private final IdentityBrowserState browser;
    private final IdentityRateLimiter limiter;
    private final String origin;
    private final BooleanSupplier available;
    private final boolean installed;
    private ProductionIamInvitationHttp(){provision=null;administration=null;activation=null;admission=null;browser=null;limiter=null;origin=null;available=()->false;installed=false;}
    public static ProductionIamInvitationHttp disabled(){return new ProductionIamInvitationHttp();}
    public ProductionIamInvitationHttp(IdentityProvisionCommands provision,IdentityAdministrationCommands administration,
            IdentityInvitationCommands activation,ProductionAccessAdmission admission,IdentityBrowserState browser,
            IdentityRateLimiter limiter,String origin,BooleanSupplier available){
        this.provision=Objects.requireNonNull(provision);this.administration=Objects.requireNonNull(administration);this.activation=Objects.requireNonNull(activation);
        this.admission=Objects.requireNonNull(admission);this.browser=Objects.requireNonNull(browser);this.limiter=Objects.requireNonNull(limiter);
        this.origin=ProductionCustomerRequestAdmission.requireOrigin(origin);this.available=Objects.requireNonNull(available);
        installed=true;
    }
    private static String path(HttpServletRequest request){return request.getRequestURI().substring(request.getContextPath().length());}
    public boolean activation(HttpServletRequest request){return installed&&ACCEPT.equals(path(request));}
    public boolean administration(HttpServletRequest request){return installed&&"POST".equals(request.getMethod())&&(USERS.equals(path(request))||path(request).matches(USERS+"/[a-f0-9-]{36}/invitation"));}
    public void handleActivation(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException{
        byte[] body=null,token=null;
        try{
            requireAvailable();origin(request,true);
            if(!"POST".equals(request.getMethod())||request.getQueryString()!=null||request.getHeader("Authorization")!=null)throw validation();
            if(request.getCookies()!=null)for(var cookie:request.getCookies())if(cookie.getName().startsWith("__Host-argopost.staff.")||cookie.getName().startsWith("__Host-elogistics.customer."))throw new HttpFailure(403,"CSRF_REJECTED");
            browser.verify(ProductionAuthenticationHttp.cookie(request,"__Host-elogistics.csrf"),ProductionAuthenticationHttp.single(request,"X-CSRF-Token"),null,true);
            UUID key=uuid(header(request,"Idempotency-Key",true));body=body(request);var input=input(body,Set.of("token","password"));
            try(var envelope=IamInvitationEnvelope.parse(string(input,"token",512))){
                token=envelope.verifier();
                limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.INVITATION_TOKEN,"IAM:"+envelope.proofId())));
                try(var command=new IdentityInvitationCommands.Command(envelope.proofId(),token,string(input,"password",1024),key,requestId)){activation.acceptIdentityInvitation(command);}
            }
            response.setStatus(204);
        }catch(Exception failure){reject(response,failure,true);}
        finally{if(body!=null)Arrays.fill(body,(byte)0);if(token!=null)Arrays.fill(token,(byte)0);}
    }
    /** Called ONLY inside ProductionReadGuard's verified current request scope. */
    public void handleAdministration(HttpServletRequest request,HttpServletResponse response,UUID requestId)throws IOException{
        byte[] body=null;
        try{
            requireAvailable();origin(request,false);if(request.getQueryString()!=null)throw validation();
            var actor=admission.admit(CurrentSessionAdmission.Operation.CURRENT_SESSION,requestId);
            boolean create=USERS.equals(path(request));UUID target=create?null:uuid(path(request).substring(USERS.length()+1,USERS.length()+37));
            // Complete current-target authority precedes version/DTO disclosure.
            if(create)administration.listIdentityScopes(requestId);else administration.getIdentityAccount(target,requestId);
            long version=create?0:version(header(request,"If-Match",false));
            UUID key=uuid(header(request,"Idempotency-Key",true));body=body(request);
            if(create){
                var input=input(body,Set.of("username","displayName","email","grants"));var rows=input.get("grants");
                if(!rows.isArray()||rows.isEmpty()||rows.size()>100)throw validation();var grants=new ArrayList<IdentityGrantCommands.GrantData>();
                for(var row:rows){if(!row.isObject()||!row.propertyNames().equals(Set.of("role","scopeType","scopeId")))throw validation();grants.add(new IdentityGrantCommands.GrantData(string(row,"role",80),string(row,"scopeType",32),uuid(string(row,"scopeId",36))));}
                if(new HashSet<>(grants).size()!=grants.size())throw validation();
                var result=provision.provisionIdentityAccount(new IdentityProvisionCommands.Command(actor.sessionId(),string(input,"username",80),string(input,"displayName",160),string(input,"email",254),grants,key,requestId));
                response.setHeader("Location",USERS+"/"+result.account().id());response.setHeader("ETag","\"v"+result.account().version()+"\"");json(response,201,result.account());
            }else{
                var input=input(body,Set.of("reason"));String reason=string(input,"reason",300);
                limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_ACCOUNT,"IAM:"+target),new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.RESEND_IP,"IAM:"+ProductionAuthenticationHttp.clientAddress(request))));
                administration.resendIdentityInvitation(new IdentityAdministrationCommands.Command(requestId,target,version,key,reason));
                json(response,202,Map.of("message","If eligible, instructions will be sent."));
            }
            // Provision/resend/replay are not a new meaningful-activity policy.
        }catch(Exception failure){
            if(!USERS.equals(path(request))&&failure instanceof IdentityCommandFailure denied&&Set.of(IdentityCommandFailure.Code.AUTHORITY_REQUIRED,IdentityCommandFailure.Code.SELF_MANAGEMENT_FORBIDDEN).contains(denied.code()))failure=new IdentityCommandFailure(IdentityCommandFailure.Code.ACCOUNT_NOT_ACCESSIBLE);
            reject(response,failure,false);
        }
        finally{if(body!=null)Arrays.fill(body,(byte)0);}
    }
    private void requireAvailable(){if(!available.getAsBoolean())throw new IllegalStateException("IAM_ONBOARDING_UNAVAILABLE");}
    private void origin(HttpServletRequest request,boolean preauth){var values=Collections.list(request.getHeaders("Origin"));if(!request.isSecure()||values.size()!=1||!origin.equals(values.getFirst()))throw new HttpFailure(preauth?403:401,preauth?"ORIGIN_REJECTED":"SESSION_INVALID");}
    private static String header(HttpServletRequest request,String name,boolean required){var values=Collections.list(request.getHeaders(name));if(values.isEmpty()&&!required)return null;if(values.size()!=1)throw validation();return values.getFirst();}
    private static byte[] body(HttpServletRequest request)throws IOException{
        if(Collections.list(request.getHeaders("Content-Type")).size()!=1||request.getContentType()==null||!request.getContentType().split(";",2)[0].equalsIgnoreCase("application/json"))throw validation();
        byte[] value=request.getInputStream().readNBytes(16385);if(value.length>16384){Arrays.fill(value,(byte)0);throw validation();}return value;
    }
    private static JsonNode input(byte[] body,Set<String> fields){try{var input=JSON.readTree(body);if(input==null||!input.isObject()||!input.propertyNames().equals(fields))throw validation();return input;}catch(RuntimeException malformed){throw validation();}}
    private static String string(JsonNode input,String field,int max){var node=input.get(field);if(node==null||!node.isString())throw validation();String value=node.asString();if(value.isEmpty()||value.codePointCount(0,value.length())>max||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value))throw validation();return value;}
    private static UUID uuid(String text){try{UUID id=UUID.fromString(text);if(!id.toString().equals(text)||id.equals(new UUID(0,0)))throw validation();return id;}catch(IllegalArgumentException malformed){throw validation();}}
    private static long version(String value){if(value==null)throw new HttpFailure(428,"PRECONDITION_REQUIRED");try{if(!value.matches("\"v[1-9][0-9]{0,18}\""))throw validation();return Long.parseLong(value.substring(2,value.length()-1));}catch(RuntimeException malformed){throw new HttpFailure(400,"PRECONDITION_MALFORMED");}}
    private static HttpFailure validation(){return new HttpFailure(400,"VALIDATION_FAILED");}
    private static final class HttpFailure extends RuntimeException{final int status;final String code;HttpFailure(int status,String code){super(code);this.status=status;this.code=code;}}
    private static void json(HttpServletResponse response,int status,Object value)throws IOException{String text=JSON.writeValueAsString(value);response.setStatus(status);response.setContentType("application/json;charset=UTF-8");response.getWriter().write(text);}
    private static void reject(HttpServletResponse response,Exception failure,boolean accepting)throws IOException{
        if(response.isCommitted())return;
        if(failure instanceof HttpFailure rejected){ProductionReadGuard.deny(response,rejected.status,rejected.code);return;}
        if(failure instanceof IdentityRateLimiter.Exhausted exhausted){response.setHeader("Retry-After",Integer.toString(exhausted.retryAfter));ProductionReadGuard.deny(response,429,"RATE_LIMITED");return;}
        if(failure instanceof IdentityCommandFailure rejected){
            String code=rejected.code().name();int status;
            if(accepting){status=switch(rejected.code()){case CSRF_REJECTED->403;case IDEMPOTENCY_CONFLICT->409;default->400;};if(status==400&&!code.equals("VALIDATION_FAILED"))code="TOKEN_INVALID_OR_EXPIRED";}
            else status=switch(rejected.code()){case SESSION_INVALID->401;case ACCOUNT_NOT_ACCESSIBLE->404;case AUTHORITY_REQUIRED,SELF_MANAGEMENT_FORBIDDEN->403;case PRECONDITION_STALE->412;case IDEMPOTENCY_CONFLICT,USERNAME_CONFLICT,LAST_ADMIN_PROTECTED,INVALID_ACCOUNT_STATE->409;default->400;};
            ProductionReadGuard.deny(response,status,code);return;
        }
        if(failure instanceof IllegalArgumentException){ProductionReadGuard.deny(response,400,"VALIDATION_FAILED");return;}
        // Infrastructure failure is uncertain, never evidence of invalid credentials or a committed mutation.
        ProductionReadGuard.deny(response,503,"SERVICE_UNAVAILABLE");
    }
}

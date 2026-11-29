package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.port.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IamInvitationHttpTests {
    private static final UUID ACTOR=UUID.fromString("10000000-0000-4000-8000-000000000001"),SESSION=UUID.fromString("10000000-0000-4000-8000-000000000002"),TARGET=UUID.fromString("10000000-0000-4000-8000-000000000003"),REALM=UUID.fromString("20000000-0000-4000-8000-000000000001"),PROOF=UUID.fromString("30000000-0000-4000-8000-000000000001");
    private static final String ORIGIN="https://identity.example.invalid",ACCEPT="/api/v1/auth/invitations/accept",USERS="/api/v1/admin/users",INVITATION=USERS+"/"+TARGET+"/invitation";
    private static final Instant NOW=Instant.parse("2026-11-25T00:00:00Z");
    private IdentityProvisionCommands provision;private IdentityAdministrationCommands administration;private IdentityInvitationCommands activation;
    private IdentityBrowserState browser;private IdentityRateLimiter limiter;private ProductionAccessAdmission admission;private ProductionIamInvitationHttp http;
    @BeforeEach void fixture(){
        provision=mock(IdentityProvisionCommands.class);administration=mock(IdentityAdministrationCommands.class);activation=mock(IdentityInvitationCommands.class);browser=mock(IdentityBrowserState.class);limiter=mock(IdentityRateLimiter.class);
        admission=new ProductionAccessAdmission((s,a,v)->NOW);http=new ProductionIamInvitationHttp(provision,administration,activation,admission,browser,limiter,ORIGIN,()->true);
    }
    private IdentityGrantCommands.Account account(){return new IdentityGrantCommands.Account(TARGET,"synthetic.iam","Synthetic IAM","iam@example.invalid","PENDING_ACTIVATION",List.of(new IdentityGrantCommands.GrantData("IDENTITY_MANAGEMENT","IDENTITY",REALM)),1,false);}
    private MockHttpServletRequest request(String path,String body){var q=new MockHttpServletRequest("POST",path);q.setSecure(true);q.setRemoteAddr("127.0.0.1");q.addHeader("Origin",ORIGIN);q.setContentType("application/json");q.addHeader("Idempotency-Key",UUID.randomUUID().toString());q.addHeader("X-CSRF-Token","synthetic-csrf-challenge");q.setContent(body.getBytes(StandardCharsets.UTF_8));return q;}
    private MockHttpServletResponse admin(MockHttpServletRequest q)throws Exception{
        var r=new MockHttpServletResponse();UUID id=UUID.randomUUID();r.setHeader("X-Request-Id",id.toString());
        try(var scope=admission.enter(id,new CurrentSessionAdmission.Context(SESSION,ACTOR,1,NOW,NOW.plusSeconds(900)))){http.handleAdministration(q,r,id);}return r;
    }
    private MockHttpServletResponse accept(MockHttpServletRequest q)throws Exception{var r=new MockHttpServletResponse();http.handleActivation(q,r,UUID.randomUUID());return r;}
    private String create(){return "{\"username\":\"synthetic.iam\",\"displayName\":\"Synthetic IAM\",\"email\":\"iam@example.invalid\",\"grants\":[{\"role\":\"IDENTITY_MANAGEMENT\",\"scopeType\":\"IDENTITY\",\"scopeId\":\""+REALM+"\"}]}";}
    private String proof(){return IamInvitationEnvelope.format(PROOF,Base64.getUrlEncoder().withoutPadding().encode(new byte[32]));}
    private String acceptance(){return "{\"token\":\""+proof()+"\",\"password\":\"Synthetic-only-password-2026\"}";}
    @Test void provisionUsesCurrentSessionAndAccepted201ResourceHeaders()throws Exception{
        when(provision.provisionIdentityAccount(any())).thenReturn(new IdentityGrantCommands.Result(account(),1,false));var q=request(USERS,create());var r=admin(q);
        assertEquals(201,r.getStatus());assertEquals("\"v1\"",r.getHeader("ETag"));assertEquals(USERS+"/"+TARGET,r.getHeader("Location"));assertTrue(r.getContentAsString().contains("PENDING_ACTIVATION"));
        var c=ArgumentCaptor.forClass(IdentityProvisionCommands.Command.class);verify(provision).provisionIdentityAccount(c.capture());assertEquals(SESSION,c.getValue().sessionId());assertEquals("synthetic.iam",c.getValue().username());assertEquals(UUID.fromString(q.getHeader("Idempotency-Key")),c.getValue().operationKey());verify(administration).listIdentityScopes(any());verifyNoInteractions(activation,browser,limiter);
    }
    @Test void authorityDenialPrecedesProvisionBodyValidation()throws Exception{
        when(administration.listIdentityScopes(any())).thenThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.AUTHORITY_REQUIRED));
        assertEquals(403,admin(request(USERS,"not-json")).getStatus());verifyNoInteractions(provision,activation);
    }
    @Test void unknownFieldsDuplicateJsonAndCallerSuppliedIdentityAreRejected()throws Exception{
        for(String body:List.of(create().replace("\"username\":","\"actorId\":\""+ACTOR+"\",\"username\":"),create().replace("\"username\":","\"username\":\"duplicate\",\"username\":"),create().replace("\"grants\":[","\"grants\":null,\"unexpected\":["))){assertEquals(400,admin(request(USERS,body)).getStatus());}
        verifyNoInteractions(provision);
    }
    @Test void unauthorizedTargetHidesPreconditionsAndDoesNotReserveQuota()throws Exception{
        when(administration.getIdentityAccount(eq(TARGET),any())).thenThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.ACCOUNT_NOT_ACCESSIBLE));
        assertEquals(404,admin(request(INVITATION,"{}")).getStatus());verifyNoInteractions(limiter);verify(administration,never()).resendIdentityInvitation(any());
        when(administration.getIdentityAccount(eq(TARGET),any())).thenThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.AUTHORITY_REQUIRED));assertEquals(404,admin(request(INVITATION,"{}")).getStatus());
    }
    @Test void resendRequiresStrongVersionAndOriginalOperationKey()throws Exception{
        assertEquals(428,admin(request(INVITATION,"{\"reason\":\"Synthetic resend\"}")).getStatus());var malformed=request(INVITATION,"{\"reason\":\"Synthetic resend\"}");malformed.addHeader("If-Match","W/\"v1\"");assertEquals(400,admin(malformed).getStatus());
        var q=request(INVITATION,"{\"reason\":\"Synthetic resend\"}");q.addHeader("If-Match","\"v1\"");var r=admin(q);assertEquals(202,r.getStatus());assertEquals("{\"message\":\"If eligible, instructions will be sent.\"}",r.getContentAsString());
        var c=ArgumentCaptor.forClass(IdentityAdministrationCommands.Command.class);verify(administration).resendIdentityInvitation(c.capture());assertEquals(1,c.getValue().expectedVersion());assertEquals(TARGET,c.getValue().targetId());assertEquals(UUID.fromString(q.getHeader("Idempotency-Key")),c.getValue().operationKey());
        verify(limiter).reserve(argThat(subjects->subjects.size()==2&&subjects.get(0).policy()==IdentityRateLimiter.Policy.RESEND_ACCOUNT&&subjects.get(1).policy()==IdentityRateLimiter.Policy.RESEND_IP));
    }
    @Test void activationUsesEnvelopeLocatorSecretAndPreauthWithoutSessionIssuance()throws Exception{
        final UUID[] proof={null};doAnswer(call->{var command=call.getArgument(0,IdentityInvitationCommands.Command.class);proof[0]=command.proofId();assertEquals(43,command.token().length);assertEquals("Synthetic-only-password-2026",command.password());return null;}).when(activation).acceptIdentityInvitation(any());
        var r=accept(request(ACCEPT,acceptance()));assertEquals(204,r.getStatus());assertEquals("",r.getContentAsString());assertTrue(r.getHeaders("Set-Cookie").isEmpty());assertEquals(PROOF,proof[0]);verify(browser).verify(isNull(),eq("synthetic-csrf-challenge"),isNull(),eq(true));verify(limiter).reserve(argThat(subjects->subjects.size()==1&&subjects.getFirst().policy()==IdentityRateLimiter.Policy.INVITATION_TOKEN));verifyNoInteractions(provision,administration);
    }
    @Test void legacyAndMalformedTokensNeverReachApplicationOrLimiter()throws Exception{
        for(String body:List.of(acceptance().replace(proof(),"A".repeat(43)),acceptance().replace("v1.","v2."),acceptance().replace("\"password\":","\"proofId\":\""+PROOF+"\",\"password\":"),acceptance().replace("\"token\":","\"token\":\"duplicate\",\"token\":"))){assertEquals(400,accept(request(ACCEPT,body)).getStatus());}verifyNoInteractions(activation,limiter);
    }
    @Test void crossPurposeCookiesAndOriginCannotActivate()throws Exception{
        for(String name:List.of("__Host-argopost.staff.refresh","__Host-elogistics.customer.refresh")){var q=request(ACCEPT,acceptance());q.setCookies(new jakarta.servlet.http.Cookie(name,"synthetic"));assertEquals(403,accept(q).getStatus());}
        var insecure=request(ACCEPT,acceptance());insecure.setSecure(false);assertEquals(403,accept(insecure).getStatus());var foreign=request(ACCEPT,acceptance());foreign.removeHeader("Origin");foreign.addHeader("Origin","https://foreign.invalid");assertEquals(403,accept(foreign).getStatus());verifyNoInteractions(activation,limiter);
    }
    @Test void csrfFailureIsRejectedBeforeSecretConsumption()throws Exception{
        var missing=request(ACCEPT,acceptance());missing.removeHeader("X-CSRF-Token");assertEquals(403,accept(missing).getStatus());
        var duplicate=request(ACCEPT,acceptance());duplicate.addHeader("X-CSRF-Token","second-synthetic-challenge");assertEquals(403,accept(duplicate).getStatus());
        doThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.CSRF_REJECTED)).when(browser).verify(any(),any(),any(),anyBoolean());
        assertEquals(403,accept(request(ACCEPT,acceptance())).getStatus());verifyNoInteractions(activation,limiter);
    }
    @Test void quotaAndStorageFailureNeverClaimActivationOrLeakDiagnostics()throws Exception{
        when(limiter.reserve(any())).thenThrow(new IdentityRateLimiter.Exhausted(45));var r=accept(request(ACCEPT,acceptance()));assertEquals(429,r.getStatus());assertEquals("45",r.getHeader("Retry-After"));verifyNoInteractions(activation);
        reset(limiter);doThrow(new IllegalStateException("synthetic-private-diagnostic")).when(activation).acceptIdentityInvitation(any());r=accept(request(ACCEPT,acceptance()));assertEquals(503,r.getStatus());assertFalse(r.getContentAsString().contains("synthetic-private"));assertFalse(r.getContentAsString().contains(proof()));
        when(provision.provisionIdentityAccount(any())).thenThrow(new org.springframework.dao.CannotAcquireLockException("synthetic-private-diagnostic"));r=admin(request(USERS,create()));assertEquals(503,r.getStatus());assertTrue(r.getContentAsString().contains("SERVICE_UNAVAILABLE"));assertNull(r.getHeader("Location"));
        doThrow(new org.springframework.dao.CannotAcquireLockException("synthetic-private-diagnostic")).when(administration).resendIdentityInvitation(any());var resend=request(INVITATION,"{\"reason\":\"Synthetic resend\"}");resend.addHeader("If-Match","\"v1\"");r=admin(resend);assertEquals(503,r.getStatus());assertFalse(r.getContentAsString().contains("synthetic-private"));
    }
    @Test void unavailableDefaultOffSurfaceDoesNotPerformAnyCommand()throws Exception{
        var r=new MockHttpServletResponse();ProductionIamInvitationHttp.disabled().handleActivation(request(ACCEPT,acceptance()),r,UUID.randomUUID());assertEquals(503,r.getStatus());verifyNoInteractions(provision,administration,activation,browser,limiter);
    }
    @Test void validBearerGuardOwnsAdministrationAdmissionAndRequestPrivacyHeaders()throws Exception{
        var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var keys=generator.generateKeyPair();var tokens=new ProductionAccessTokens("https://issuer.example.invalid","synthetic-iam","test",(java.security.interfaces.RSAPrivateKey)keys.getPrivate(),Map.of("test",(java.security.interfaces.RSAPublicKey)keys.getPublic()),Clock.fixed(NOW,ZoneOffset.UTC));
        var sessions=mock(IdentityCurrentSessionCommands.class);var guard=new ProductionReadGuard(tokens,admission,sessions,ORIGIN).iamInvitations(http);var q=request(USERS,create());var r=new MockHttpServletResponse();guard.doFilter(q,r,(request,response)->fail("IAM route must end in guarded adapter"));assertEquals(401,r.getStatus());verifyNoInteractions(provision);
        when(provision.provisionIdentityAccount(any())).thenReturn(new IdentityGrantCommands.Result(account(),1,false));q=request(USERS,create());q.addHeader("Authorization","Bearer "+tokens.issue(new IdentitySessionCommands.AccessGrant(SESSION,ACTOR,1,NOW,NOW.plusSeconds(900))));r=new MockHttpServletResponse();guard.doFilter(q,r,(request,response)->fail("guarded IAM route"));assertEquals(201,r.getStatus());assertEquals("no-store",r.getHeader("Cache-Control"));assertEquals("no-referrer",r.getHeader("Referrer-Policy"));assertNotNull(r.getHeader("X-Request-Id"));verify(sessions).getIdentityMe(any());verify(sessions,never()).recordMeaningfulActivity(any());
    }
}

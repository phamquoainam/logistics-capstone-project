package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.AdminFailure;
import com.elogistic.backend.notifications.api.AdminWorkNotificationReads.*;
import com.elogistic.backend.notifications.internal.application.CurrentAdminWorkNotifications;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;
import static org.junit.jupiter.api.Assertions.*;

class AdminWorkNotificationsHttpTests {
    private static final Instant NOW=Instant.parse("2026-11-27T08:00:00Z");private int reads;private String denial;
    private final Source source=new Source(){public void requireAuthority(){if(denial!=null)throw new AdminFailure(denial);}public SourcePage read(UUID request,Window window){reads++;return new SourcePage(NOW,List.of(),window.page(),false);}};
    private MockMvc mvc(){return standaloneSetup(new AdminWorkNotificationsHttp(new CurrentAdminWorkNotifications(source,Clock.fixed(NOW,ZoneOffset.UTC)))).build();}
    private String path(){return AdminWorkNotificationsHttp.PATH+"?from=2026-11-26T00:00:00Z&to="+NOW;}
    @Test void closedWireAndRequestIdHeaders()throws Exception{var response=mvc().perform(get(path())).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(header().string("Referrer-Policy","no-referrer")).andExpect(header().string("X-Content-Type-Options","nosniff")).andExpect(jsonPath("$.scope").value("CURRENT_ASSIGNEE")).andExpect(jsonPath("$.coverage.readTracking").value("SOURCE_NOT_IMPLEMENTED")).andReturn().getResponse();assertDoesNotThrow(()->UUID.fromString(response.getHeader("X-Request-Id")));assertEquals(1,reads);}
    @Test void unknownDuplicateQueryAndBodiesRejectBeforeSource()throws Exception{for(String extra:List.of("&recipientId=private","&page=0&page=1","&from=private","&size=20","&category=SECURITY"))mvc().perform(get(path()+extra)).andExpect(status().isBadRequest());mvc().perform(get(path()).content("{}")).andExpect(status().isBadRequest());assertEquals(0,reads);}
    @Test void authorityPrecedesQueryAndBodyValidation()throws Exception{
        denial="ACCESS_DENIED";mvc().perform(get(path()+"&private=1").content("{}" )).andExpect(status().isForbidden());assertEquals(0,reads);
        var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var key=generator.generateKeyPair();var clock=Clock.fixed(NOW,ZoneOffset.UTC);
        var signer=(java.security.interfaces.RSAPrivateKey)key.getPrivate();var publicKey=(java.security.interfaces.RSAPublicKey)key.getPublic();
        var system=new com.elogistic.backend.identity.internal.web.ProductionAccessTokens("https://identity.example.invalid","system-browser","synthetic",signer,Map.of("synthetic",publicKey),clock);
        var current=org.mockito.Mockito.mock(com.elogistic.backend.identity.api.IdentityCurrentSessionCommands.class);
        var requests=new com.elogistic.backend.identity.internal.web.ProductionAccessAdmission((session,account,version)->NOW);
        var guard=new com.elogistic.backend.identity.internal.web.ProductionReadGuard(system,requests,current,"https://admin.example.invalid");
        var protectedMvc=standaloneSetup(new AdminWorkNotificationsHttp(new CurrentAdminWorkNotifications(source,clock))).addFilters(guard).build();
        for(String audience:List.of("customer-browser","staff-browser")){
            var other=new com.elogistic.backend.identity.internal.web.ProductionAccessTokens("https://identity.example.invalid",audience,"synthetic",signer,Map.of("synthetic",publicKey),clock);
            String token=other.issue(new com.elogistic.backend.identity.api.IdentitySessionCommands.AccessGrant(UUID.randomUUID(),UUID.randomUUID(),1,NOW,NOW.plusSeconds(900)));
            protectedMvc.perform(get(path()+"&recipientId=private").secure(true).header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_INVALID")).andExpect(jsonPath("$.items").doesNotExist());
        }
        org.mockito.Mockito.verifyNoInteractions(current);assertEquals(0,reads);
    }
    @Test void boundedErrorsNeverLeakRowsOrDetails()throws Exception{for(var pair:Map.of("SESSION_INVALID",401,"ACCESS_DENIED",403,"SNAPSHOT_EXPIRED",409,"SERVICE_UNAVAILABLE",503).entrySet()){denial=pair.getKey();var response=mvc().perform(get(path())).andExpect(status().is(pair.getValue())).andExpect(jsonPath("$.code").value(pair.getKey())).andExpect(jsonPath("$.message").value("Request rejected.")).andExpect(jsonPath("$.items").doesNotExist()).andReturn().getResponse();assertTrue(response.getContentAsString().contains(response.getHeader("X-Request-Id")));}assertEquals(0,reads);}
    @Test void routeHasNoWriteHandler()throws Exception{mvc().perform(post(path()).content("{}")).andExpect(status().isMethodNotAllowed());assertEquals(0,reads);}
}

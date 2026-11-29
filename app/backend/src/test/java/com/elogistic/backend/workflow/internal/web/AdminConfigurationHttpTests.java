package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.platform.api.AdminConfigurationFacts;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;
import static org.junit.jupiter.api.Assertions.*;

class AdminConfigurationHttpTests {
    private static final Instant NOW=Instant.parse("2026-11-27T00:00:01Z");
    private final int[] reads={0};private String denial;private boolean finalDenied;
    private final AdminReadContext actor=new AdminReadContext(){
        public UUID accountId(){return UUID.randomUUID();}public UUID realmId(){return UUID.randomUUID();}public String displayName(){return "Synthetic";}public String environment(){return "TEST";}public String permissionVersion(){return "bounded";}public Set<String> permissions(){return Set.of(ENTRY,TECHNICAL);}public void requireCurrent(){if(denial!=null)throw new AdminFailure(denial);}
    };
    private final AdminAdmission admission=new AdminAdmission(){public <T>T execute(Function<AdminReadContext,T> work){actor.requireCurrent();var result=work.apply(actor);if(finalDenied)throw new AdminFailure("SESSION_INVALID");actor.requireCurrent();return result;}};
    private AdminConfigurationFacts.Snapshot snapshot(){return new AdminConfigurationFacts.Snapshot("TEST",NOW.minusSeconds(1),AdminConfigurationFacts.KEYS.stream().map(key->new AdminConfigurationFacts.Flag(key,key.split("\\.")[0],"BOOLEAN","NON_SECRET_OPERATIONAL_METADATA",false)).toList());}
    private MockMvc mvc(AdminConfigurationFacts facts){return standaloneSetup(new AdminConfigurationHttp(admission,facts,Clock.fixed(NOW,ZoneOffset.UTC))).build();}
    private AdminConfigurationFacts available(){return access->{access.requireConfigurationRead();reads[0]++;return snapshot();};}
    @Test void closedResponseAndSafeHeadersMatchReviewedWire()throws Exception{
        var result=mvc(available()).perform(get(AdminConfigurationHttp.PATH)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(header().string("Referrer-Policy","no-referrer")).andExpect(header().string("X-Content-Type-Options","nosniff")).andExpect(jsonPath("$.flags.length()").value(8)).andExpect(jsonPath("$.access").value("READ_ONLY_RESTART_REQUIRED")).andExpect(jsonPath("$.coverage.runtimeHealth").value("NOT_INFERRED")).andExpect(jsonPath("$.flags[7].owner").value("merchant")).andReturn();
        assertDoesNotThrow(()->UUID.fromString(result.getResponse().getHeader("X-Request-Id")));assertEquals(1,reads[0]);
    }
    @Test void queryAndBodyRejectedBeforeSourceAfterAuthority()throws Exception{
        var mvc=mvc(available());
        for(String query:List.of("?key=private","?key=a&key=b","?environment=PRODUCTION"))mvc.perform(get(AdminConfigurationHttp.PATH+query)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get(AdminConfigurationHttp.PATH).content("{}")).andExpect(status().isBadRequest());assertEquals(0,reads[0]);
        denial="ACCESS_DENIED";mvc.perform(get(AdminConfigurationHttp.PATH+"?key=private")).andExpect(status().isForbidden());assertEquals(0,reads[0]);
    }
    @Test void invalidSessionAndFinalRevocationNeverPublishSnapshot()throws Exception{
        var mvc=mvc(available());denial="SESSION_INVALID";mvc.perform(get(AdminConfigurationHttp.PATH)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.flags").doesNotExist());assertEquals(0,reads[0]);
        denial=null;finalDenied=true;mvc.perform(get(AdminConfigurationHttp.PATH)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.flags").doesNotExist());assertEquals(1,reads[0]);
    }
    @Test void unavailableInvalidMetadataAndFutureSnapshotAre503NotEmpty()throws Exception{
        for(AdminConfigurationFacts source:List.<AdminConfigurationFacts>of(access->{throw new AdminConfigurationFacts.Unavailable();},access->new AdminConfigurationFacts.Snapshot("LOCAL",NOW,snapshot().flags()),access->new AdminConfigurationFacts.Snapshot("TEST",NOW.plusNanos(1000),snapshot().flags()),access->new AdminConfigurationFacts.Snapshot("TEST",NOW,List.of()),access->{throw new IllegalStateException("PRIVATE_SOURCE_DETAIL");})){
            var result=mvc(source).perform(get(AdminConfigurationHttp.PATH)).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE")).andExpect(jsonPath("$.message").value("Request rejected.")).andExpect(jsonPath("$.flags").doesNotExist()).andReturn();assertFalse(result.getResponse().getContentAsString().contains("PRIVATE_SOURCE_DETAIL"));
            assertTrue(result.getResponse().getContentAsString().contains(result.getResponse().getHeader("X-Request-Id")));
        }
    }
    @Test void noWriteHandlerExists()throws Exception{mvc(available()).perform(post(AdminConfigurationHttp.PATH).content("{}")).andExpect(result->assertNotEquals(200,result.getResponse().getStatus()));assertEquals(0,reads[0]);}
    @Test void customerAudienceCannotEnterConfigurationAdmission()throws Exception{
        var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var key=generator.generateKeyPair();var clock=Clock.fixed(NOW,ZoneOffset.UTC);
        var signer=(java.security.interfaces.RSAPrivateKey)key.getPrivate();var publicKey=(java.security.interfaces.RSAPublicKey)key.getPublic();
        var system=new com.elogistic.backend.identity.internal.web.ProductionAccessTokens("https://identity.example.invalid","system-browser","synthetic",signer,Map.of("synthetic",publicKey),clock);
        var customer=new com.elogistic.backend.identity.internal.web.ProductionAccessTokens("https://customer.example.invalid","customer-browser","synthetic",signer,Map.of("synthetic",publicKey),clock);
        var current=org.mockito.Mockito.mock(com.elogistic.backend.identity.api.IdentityCurrentSessionCommands.class);
        var requests=new com.elogistic.backend.identity.internal.web.ProductionAccessAdmission((session,account,version)->NOW);
        var guard=new com.elogistic.backend.identity.internal.web.ProductionReadGuard(system,requests,current,"https://admin.example.invalid");
        var protectedMvc=standaloneSetup(new AdminConfigurationHttp(admission,available(),clock)).addFilters(guard).build();
        String token=customer.issue(new com.elogistic.backend.identity.api.IdentitySessionCommands.AccessGrant(UUID.randomUUID(),UUID.randomUUID(),1,NOW,NOW.plusSeconds(900)));
        protectedMvc.perform(get(AdminConfigurationHttp.PATH).secure(true).header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_INVALID")).andExpect(jsonPath("$.flags").doesNotExist());
        org.mockito.Mockito.verifyNoInteractions(current);assertEquals(0,reads[0]);
    }
}

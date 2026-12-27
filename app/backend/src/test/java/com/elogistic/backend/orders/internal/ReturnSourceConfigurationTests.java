package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.internal.infrastructure.JdbcBusinessReturnEligibility;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReturnSourceConfigurationTests {
    @TempDir Path directory;
    private MockEnvironment isolated() {
        var env=new MockEnvironment().withProperty("shipping.pilot.environment","TEST")
                .withProperty("identity.operations.environment","TEST").withProperty("identity.operations.enabled","true")
                .withProperty("customer.rollout","SANDBOX").withProperty("shipping.pilot.return-handover-enabled","true")
                .withProperty("shipping.pilot.return-source-exclusive-v38","true");
        env.setActiveProfiles("customer","identity","postgres","test");return env;
    }
    @Test void owningCoverageAndIsolatedEnvironmentRemainRequired() {
        var env=isolated();assertTrue(ReturnSourceConfiguration.current(env));
        for(String key:List.of("shipping.pilot.environment","identity.operations.environment","identity.operations.enabled",
                "customer.rollout","shipping.pilot.return-handover-enabled","shipping.pilot.return-source-exclusive-v38")) {
            String original=env.getProperty(key);env.setProperty(key,"false");
            assertFalse(ReturnSourceConfiguration.current(env));env.setProperty(key,original);
        }
        for(String profile:List.of("production","PROD","demo","migration")) {
            env.setActiveProfiles("customer","identity","postgres","test",profile);
            assertFalse(ReturnSourceConfiguration.current(env));
        }
    }
    @Test void fileMustMatchPinnedDigestAndExactCheckpointSchema() throws Exception {
        var checkpoint=new JdbcBusinessReturnEligibility.Checkpoint("task_c_"+UUID.randomUUID().toString().replace("-",""),
                123,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
        var file=directory.resolve("coverage.json");
        String original=JsonMapper.builder().build().writeValueAsString(checkpoint);
        Files.writeString(file,original);String digest=sha(file);
        assertEquals(checkpoint,ReturnSourceConfiguration.checkpoint(file,digest));
        Files.writeString(file,original+" ");
        assertThrows(IllegalStateException.class,()->ReturnSourceConfiguration.checkpoint(file,digest));
        for(String invalid:List.of("{}",original+"{}",original.replaceFirst("\\{","{\"unknown\":true,"),
                original.replaceFirst("\\{","{\"firstTransaction\":123,"),
                original.replace("\"firstTransaction\":123","\"firstTransaction\":1.5")," ".repeat(4097))) {
            Files.writeString(file,invalid);String changed=sha(file);
            assertEquals("RETURN_SOURCE_CONFIGURATION_INVALID",assertThrows(IllegalStateException.class,
                    ()->ReturnSourceConfiguration.checkpoint(file,changed)).getMessage());
        }
        assertThrows(IllegalStateException.class,()->ReturnSourceConfiguration.checkpoint(directory,digest));
        assertThrows(IllegalStateException.class,()->ReturnSourceConfiguration.checkpoint(directory.resolve("missing.json"),digest));
    }
    @Test void personalReviewRequiresIndependentClearanceAndExactParcelPair() throws Exception {
        var env=isolated().withProperty("shipping.pilot.return-source-personal-review","true");
        assertFalse(ReturnSourceConfiguration.current(env));
        env.setProperty("shipping.pilot.return-source-exclusive-v38","false");
        assertTrue(ReturnSourceConfiguration.current(env));
        var file=directory.resolve("review.json");
        var owner=UUID.randomUUID();
        var reviewer=UUID.randomUUID();
        var items=List.of(UUID.randomUUID(),UUID.randomUUID());
        var original=JsonMapper.builder().build().writeValueAsString(Map.of("database","argopost_admin_uat_"+"a".repeat(12),
                "firstTransaction",123,"owner",owner,"reviewer",reviewer,"shipment",UUID.randomUUID(),
                "booking",UUID.randomUUID(),"parcels",items,"disputes","CLEAR","evidenceSha256","b".repeat(64)));
        Files.writeString(file,original);
        String digest=sha(file);
        assertEquals(Set.copyOf(items),ReturnSourceConfiguration.personalReview(file,digest).parcels());
        for(var changed:List.of(original.replace("CLEAR","OPEN"),original.replace(reviewer.toString(),owner.toString()),
                original.replace(items.getFirst().toString(),items.getLast().toString()),original.replace("argopost_admin_uat_","legacy_"))) {
            Files.writeString(file,changed);
            assertThrows(IllegalStateException.class,()->ReturnSourceConfiguration.personalReview(file,digest));
            assertThrows(IllegalStateException.class,()->ReturnSourceConfiguration.personalReview(file,sha(file)));
        }
    }
    @Test void configurationIsDefaultOffAndNeverCreatesFallbackCoverage() {
        var source=mock(DataSource.class);
        try(var app=new AnnotationConfigApplicationContext()) {
            var env=isolated();env.setProperty("shipping.pilot.return-handover-enabled","false");app.setEnvironment(env);
            app.register(ReturnSourceConfiguration.class);app.registerBean(DataSource.class,()->source);app.refresh();
            assertTrue(app.getBeansOfType(JdbcBusinessReturnEligibility.class).isEmpty());
        }
        verifyNoInteractions(source);
    }
    private static String sha(Path file)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
}

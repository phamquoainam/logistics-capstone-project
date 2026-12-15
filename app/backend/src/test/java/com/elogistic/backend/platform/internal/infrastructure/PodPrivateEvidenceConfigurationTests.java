package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.*;
import java.io.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class PodPrivateEvidenceConfigurationTests {
    @TempDir Path directory;
    private MockEnvironment accepted(){var env=new MockEnvironment();env.setActiveProfiles("customer","identity","postgres");return env
        .withProperty("customer.rollout","SANDBOX").withProperty("shipping.pilot.environment","TEST")
        .withProperty("shipping.pilot.courier-pod-evidence-enabled","true")
        .withProperty("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206")
        .withProperty("shipping.pilot.courier-pod-evidence-policy-version","1")
        .withProperty("shipping.pilot.courier-pod-private-root",directory.resolve("pod").toString())
        .withProperty("shipping.pilot.courier-pod-excluded-roots",directory.resolve("static").toString())
        .withProperty("public.media.local-root",directory.resolve("public").toString())
        .withProperty("support.claim-evidence.private-root",directory.resolve("claims").toString());}
    @Test void disabledDefaultsNeverCreateFilesOrEnableExistingFeatureAuthority(){
        var config=new PodPrivateEvidenceConfiguration();var env=new MockEnvironment();var store=config.store(env);
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.put(InputStream.nullInputStream()));
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->config.retention(store,env).purge(null));
        assertThrows(PrivateEvidenceScreening.Unavailable.class,()->config.scanner(env).inspect(new byte[0],"image/png"));
        assertFalse(Files.exists(directory.resolve("pod")));
    }
    @Test void independentPolicyAndDisjointNamespaceGatesAreRequiredBeforeActivation(){
        var config=new PodPrivateEvidenceConfiguration();
        for(var env:new MockEnvironment[]{accepted().withProperty("shipping.pilot.environment","PRODUCTION"),accepted().withProperty("customer.rollout","PRODUCTION"),accepted().withProperty("shipping.pilot.courier-pod-evidence-policy-reference","other"),accepted().withProperty("shipping.pilot.courier-pod-evidence-policy-version","2")})assertThrows(IllegalStateException.class,()->config.store(env));
        var production=accepted();production.setActiveProfiles("customer","identity","postgres","production");assertThrows(IllegalStateException.class,()->config.store(production));
        assertThrows(IllegalStateException.class,()->config.store(accepted().withProperty("shipping.pilot.courier-pod-private-root",directory.resolve("claims").toString())));
        assertThrows(IllegalStateException.class,()->config.store(accepted().withProperty("shipping.pilot.courier-pod-private-root",directory.resolve("public/photos").toString())));
        var env=accepted();var store=config.store(env);var blob=store.put(new ByteArrayInputStream(new byte[]{1,2,3}));try(var content=store.read(blob)){assertArrayEquals(new byte[]{1,2,3},content.bytes());}
        assertNotNull(config.retention(store,env));assertInstanceOf(ClamAvEvidenceScreening.class,config.scanner(env));
        env.withProperty("shipping.pilot.courier-pod-evidence-enabled","false");assertFalse(config.policy(env).getAsBoolean());assertThrows(PrivateEvidenceStore.Unavailable.class,()->config.retention(store,env).purge(null));
        assertFalse(env.getProperty("support.claim-evidence.enabled",Boolean.class,false));assertFalse(env.getProperty("merchant.application-workflow.enabled",Boolean.class,false));
    }
}

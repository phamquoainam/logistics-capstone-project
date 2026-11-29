package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.AdminConfigurationFacts;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class StartupConfigurationFactsTests {
    private static final Instant NOW=Instant.parse("2026-11-27T00:00:00.123456789Z");
    private MockEnvironment environment(){var e=new MockEnvironment();e.setActiveProfiles("identity","postgres");return e.withProperty(StartupConfigurationFacts.ENABLED,"true").withProperty("customer.rollout","SANDBOX").withProperty("server.ssl.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("identity.admin-dashboard.environment","TEST");}
    private AdminConfigurationFacts.Access access(String environment){return new AdminConfigurationFacts.Access(){public void requireConfigurationRead(){}public String environment(){return environment;}};}
    @Test void defaultsOffAndNotReadyNeverReturnFalseSuccess(){
        var off=new StartupConfigurationFacts(new MockEnvironment(),Clock.fixed(NOW,ZoneOffset.UTC));off.capture();assertThrows(AdminConfigurationFacts.Unavailable.class,()->off.read(access("TEST")));
        var pending=new StartupConfigurationFacts(environment(),Clock.fixed(NOW,ZoneOffset.UTC));assertThrows(AdminConfigurationFacts.Unavailable.class,()->pending.read(access("TEST")));
    }
    @Test void snapshotIsAllowlistedImmutableAndCapturedOnce(){
        var e=environment().withProperty("identity.iam-onboarding.enabled","true").withProperty("aws.secretAccessKey","PRIVATE_SENTINEL").withProperty("smtp.password","PRIVATE_SENTINEL");
        var source=new StartupConfigurationFacts(e,Clock.fixed(NOW,ZoneOffset.UTC));source.capture();var first=source.read(access("TEST"));
        assertEquals(NOW.truncatedTo(java.time.temporal.ChronoUnit.MICROS),first.capturedAt());assertEquals(AdminConfigurationFacts.KEYS,first.flags().stream().map(AdminConfigurationFacts.Flag::key).toList());
        assertTrue(first.flags().get(2).configuredEnabled());assertFalse(first.flags().get(7).configuredEnabled());
        for(var flag:first.flags()){assertEquals(flag.key().split("\\.")[0],flag.owner());assertEquals("BOOLEAN",flag.schema());assertEquals("NON_SECRET_OPERATIONAL_METADATA",flag.sensitivity());}
        e.setProperty("identity.iam-onboarding.enabled","false");source.capture();assertSame(first,source.read(access("TEST")));
        assertThrows(UnsupportedOperationException.class,()->first.flags().clear());assertFalse(first.toString().contains("PRIVATE_SENTINEL"));
    }
    @Test void malformedOptionalFlagMakesWholeSourceUnavailableWithoutRewritingOwner(){
        for(String invalid:List.of("TRUE","1","yes"," false ","")){
            var e=environment().withProperty("merchant.admin-governance.enabled",invalid);var source=new StartupConfigurationFacts(e,Clock.fixed(NOW,ZoneOffset.UTC));source.capture();
            assertThrows(AdminConfigurationFacts.Unavailable.class,()->source.read(access("TEST")));assertEquals(invalid,e.getProperty("merchant.admin-governance.enabled"));
        }
    }
    @Test void isolationAndCanonicalOptInAreMandatory(){
        assertThrows(IllegalStateException.class,()->new StartupConfigurationFacts(new MockEnvironment().withProperty(StartupConfigurationFacts.ENABLED,"TRUE"),Clock.systemUTC()));
        for(String profile:List.of("production","PROD","demo","migration")){var e=environment();e.setActiveProfiles("identity","postgres",profile);assertThrows(IllegalStateException.class,()->new StartupConfigurationFacts(e,Clock.systemUTC()));}
        for(var invalid:Map.of("customer.rollout","PILOT","server.ssl.enabled","false","server.forward-headers-strategy","FRAMEWORK","identity.admin-dashboard.environment","PRODUCTION","identity.admin-dashboard.enabled","false").entrySet()){
            var e=environment().withProperty(invalid.getKey(),invalid.getValue());assertThrows(IllegalStateException.class,()->new StartupConfigurationFacts(e,Clock.systemUTC()));
        }
        var missing=environment();missing.setActiveProfiles("identity");assertThrows(IllegalStateException.class,()->new StartupConfigurationFacts(missing,Clock.systemUTC()));
    }
    @Test void sourceChecksCurrentAuthorityBeforeExistenceAndAfterRead(){
        var source=new StartupConfigurationFacts(environment(),Clock.systemUTC());
        var denied=new AdminConfigurationFacts.Access(){public void requireConfigurationRead(){throw new IllegalStateException("DENIED");}public String environment(){fail("Authority must run first");return "TEST";}};
        assertEquals("DENIED",assertThrows(IllegalStateException.class,()->source.read(denied)).getMessage());source.capture();
        int[] calls={0};var revoked=new AdminConfigurationFacts.Access(){public void requireConfigurationRead(){if(++calls[0]==2)throw new IllegalStateException("REVOKED");}public String environment(){return "TEST";}};
        assertEquals("REVOKED",assertThrows(IllegalStateException.class,()->source.read(revoked)).getMessage());
    }
    @Test void environmentMismatchIsUnavailable(){var source=new StartupConfigurationFacts(environment(),Clock.systemUTC());source.capture();assertThrows(AdminConfigurationFacts.Unavailable.class,()->source.read(access("LOCAL")));}
}

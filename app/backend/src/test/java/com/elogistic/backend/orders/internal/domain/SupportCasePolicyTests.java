package com.elogistic.backend.orders.internal.domain;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.time.Instant;
import static com.elogistic.backend.orders.internal.domain.SupportCasePolicy.SlaStatus.*;
import static org.junit.jupiter.api.Assertions.*;

class SupportCasePolicyTests {
    @Test void normalizationPreservesVietnameseAndPersonalCompatibility(){
        assertEquals("\u1ebf",SupportCasePolicy.text(" e\u0302\u0301 ",160,true));
        assertEquals("e\u0302\u0301",SupportCasePolicy.text(" e\u0302\u0301 ",160,false));
        assertEquals("a\nb\tc",SupportCasePolicy.text("a\r\nb\tc",4000,true));
        assertThrows(IllegalArgumentException.class,()->SupportCasePolicy.text("a\nb",160,true));
        assertThrows(IllegalArgumentException.class,()->SupportCasePolicy.text("a\u0000b",4000,true));
        assertThrows(IllegalArgumentException.class,()->SupportCasePolicy.text("x".repeat(4001),4000,true));
    }
    @Test void merchantNeverAcquiresCarrierLifecycleAuthority(){
        assertTrue(SupportCasePolicy.customerReply("NEEDS_INFORMATION"));
        assertFalse(SupportCasePolicy.customerReply("RESOLVED"));
        assertNull(SupportCasePolicy.transition("RESOLVED",false,"REOPEN"));
        assertEquals("IN_PROGRESS",SupportCasePolicy.transition("RESOLVED",true,"REOPEN"));
        assertNull(SupportCasePolicy.transition("CLOSED",true,"REOPEN"));
        for(String forbidden:new String[]{"PAID","DELIVERED","COMPENSATE","CARRIER_ACCEPTED"})assertNull(SupportCasePolicy.transition("IN_PROGRESS",false,forbidden));
    }
    @Test void personalCategoriesDoNotExpandWithOrganizationContract(){
        assertFalse(SupportCasePolicy.PERSONAL_CATEGORIES.contains("DAMAGE_REPORT"));
        assertTrue(SupportCasePolicy.ORGANIZATION_CATEGORIES.contains("DAMAGE_REPORT"));
        assertEquals(4,SupportCasePolicy.PERSONAL_CATEGORIES.size());
    }
    @Test void organizationSupportCannotBeEnabledByDefaultOrInProduction(){
        var env=new org.springframework.mock.env.MockEnvironment();
        assertFalse(com.elogistic.backend.orders.internal.OrganizationSupportConfiguration.enabled(env));
        env.withProperty("support.tickets.organization-enabled","true").withProperty("support.tickets.enabled","true").withProperty("support.tickets.environment","TEST").withProperty("customer.rollout","SANDBOX");
        assertTrue(com.elogistic.backend.orders.internal.OrganizationSupportConfiguration.enabled(env));
        for(String profile:new String[]{"prod","production"}){env.setActiveProfiles(profile);assertFalse(com.elogistic.backend.orders.internal.OrganizationSupportConfiguration.enabled(env));}
        env.setActiveProfiles("customer");env.withProperty("support.tickets.environment","PRODUCTION");assertFalse(com.elogistic.backend.orders.internal.OrganizationSupportConfiguration.enabled(env));
        env.withProperty("support.tickets.environment","TEST").withProperty("customer.rollout","LIVE");assertFalse(com.elogistic.backend.orders.internal.OrganizationSupportConfiguration.enabled(env));
    }

    private static SupportCasePolicy.SlaPolicy localSla(){return new SupportCasePolicy.SlaPolicy("SUPPORT-SLA-LOCAL-V1","1.0.0",Duration.ofHours(24),Duration.ofHours(72));}
    @Test void slaUsesConfiguredContinuousUtcTargets(){
        Instant friday=Instant.parse("2026-12-11T23:30:00Z");var targets=SupportCasePolicy.startSla(localSla(),friday);
        assertEquals(Instant.parse("2026-12-12T23:30:00Z"),targets.responseDueAt());
        assertEquals(Instant.parse("2026-12-14T23:30:00Z"),targets.resolutionDueAt());
        var different=new SupportCasePolicy.SlaPolicy("OTHER_SUPPORTED_POLICY","2.0.0",Duration.ofMinutes(30),Duration.ofHours(4));
        assertEquals(friday.plusSeconds(1800),SupportCasePolicy.startSla(different,friday).responseDueAt());
        assertEquals(friday.plusSeconds(14400),SupportCasePolicy.startSla(different,friday).resolutionDueAt());
    }
    @Test void slaResponseDeadlineIsInclusiveAndLateCompletionStaysBreached(){
        var targets=SupportCasePolicy.startSla(localSla(),Instant.parse("2026-12-09T00:00:00Z"));Instant due=targets.responseDueAt();
        assertEquals(WAITING,SupportCasePolicy.responseSla(targets,null,due.minusNanos(1)));
        assertEquals(WAITING,SupportCasePolicy.responseSla(targets,null,due));
        assertEquals(BREACHED,SupportCasePolicy.responseSla(targets,null,due.plusNanos(1)));
        assertEquals(MET,SupportCasePolicy.responseSla(targets,due,due.plus(Duration.ofDays(10))));
        assertEquals(BREACHED,SupportCasePolicy.responseSla(targets,due.plusNanos(1),due.plus(Duration.ofDays(10))));
    }
    @Test void slaResolutionUsesItsOwnGenuineCompletionTime(){
        var targets=SupportCasePolicy.startSla(localSla(),Instant.parse("2026-12-09T00:00:00Z"));Instant due=targets.resolutionDueAt();
        assertEquals(WAITING,SupportCasePolicy.resolutionSla(targets,null,due));
        assertEquals(BREACHED,SupportCasePolicy.resolutionSla(targets,null,due.plusNanos(1)));
        assertEquals(MET,SupportCasePolicy.resolutionSla(targets,due.minusNanos(1),due.plusSeconds(86400)));
        assertEquals(BREACHED,SupportCasePolicy.resolutionSla(targets,due.plusNanos(1),due.plusSeconds(86400)));
    }
    @Test void slaHistoricalUnpublishedCasesNeverBecomeOnTimeByDefault(){
        Instant now=Instant.parse("2026-12-09T00:00:00Z");
        assertEquals(UNPUBLISHED,SupportCasePolicy.responseSla(null,null,now));
        assertEquals(UNPUBLISHED,SupportCasePolicy.responseSla(null,now.minusSeconds(1),now));
        assertEquals(UNPUBLISHED,SupportCasePolicy.resolutionSla(null,null,now));
        assertEquals(UNPUBLISHED,SupportCasePolicy.resolutionSla(null,now.minusSeconds(1),now));
    }
    @Test void slaFirstResponseRequiresHumanPublicApprovedMessage(){
        for(String operation:new String[]{"START","REQUEST_INFORMATION","RESOLVE"}){
            assertTrue(SupportCasePolicy.firstResponseEvent(operation,true,true));
            assertFalse(SupportCasePolicy.firstResponseEvent(operation,false,true));
            assertFalse(SupportCasePolicy.firstResponseEvent(operation,true,false));
        }
        for(String operation:new String[]{"ASSIGN","INTERNAL_NOTE","CUSTOMER_REPLY","REOPEN","HTTP_SUCCESS","DELIVERED","RESOLVED"})
            assertFalse(SupportCasePolicy.firstResponseEvent(operation,true,true));
        assertFalse(SupportCasePolicy.firstResponseEvent(null,true,true));
    }
    @Test void slaReopenPreservesOriginalResponsePolicyAndPriorCycle(){
        Instant created=Instant.parse("2026-12-09T00:00:00Z");var original=SupportCasePolicy.startSla(localSla(),created);
        Instant reopened=created.plus(Duration.ofDays(5));var next=SupportCasePolicy.reopenSla(original,reopened);
        assertEquals(original.policy(),next.policy());assertEquals(original.createdAt(),next.createdAt());
        assertEquals(original.responseDueAt(),next.responseDueAt());assertEquals(reopened.plus(Duration.ofHours(72)),next.resolutionDueAt());
        assertEquals(created,original.resolutionCycleStartedAt());assertEquals(created.plus(Duration.ofHours(72)),original.resolutionDueAt());
        assertEquals(next,SupportCasePolicy.reopenSla(next,reopened));
    }
    @Test void slaPolicyPublicationCannotRecomputeExistingSnapshot(){
        Instant created=Instant.parse("2026-12-09T00:00:00Z");var existing=SupportCasePolicy.startSla(localSla(),created);
        var replacement=new SupportCasePolicy.SlaPolicy("SUPPORT-SLA-LOCAL-V1","2.0.0",Duration.ofHours(1),Duration.ofHours(2));
        var fresh=SupportCasePolicy.startSla(replacement,created);
        assertEquals(created.plus(Duration.ofHours(24)),existing.responseDueAt());assertEquals(created.plus(Duration.ofHours(72)),existing.resolutionDueAt());
        assertEquals(created.plus(Duration.ofHours(1)),fresh.responseDueAt());assertEquals("1.0.0",SupportCasePolicy.reopenSla(existing,created.plusSeconds(1)).policy().version());
    }
    @Test void slaRejectsMissingInvalidPolicyAndNoncausalClockFacts(){
        Instant created=Instant.parse("2026-12-09T00:00:00Z");var targets=SupportCasePolicy.startSla(localSla(),created);
        assertThrows(IllegalArgumentException.class,()->new SupportCasePolicy.SlaPolicy(" ","1",Duration.ofHours(1),Duration.ofHours(2)));
        assertThrows(IllegalArgumentException.class,()->new SupportCasePolicy.SlaPolicy("SLA","1",Duration.ZERO,Duration.ofHours(2)));
        assertThrows(IllegalArgumentException.class,()->new SupportCasePolicy.SlaPolicy("SLA","1",Duration.ofHours(-1),Duration.ofHours(2)));
        assertThrows(IllegalArgumentException.class,()->new SupportCasePolicy.SlaPolicy("SLA","1",Duration.ofHours(3),Duration.ofHours(2)));
        assertThrows(NullPointerException.class,()->SupportCasePolicy.startSla(null,created));
        assertThrows(IllegalArgumentException.class,()->SupportCasePolicy.reopenSla(targets,created.minusNanos(1)));
        assertThrows(IllegalArgumentException.class,()->SupportCasePolicy.responseSla(targets,created.minusNanos(1),created));
        assertThrows(IllegalArgumentException.class,()->SupportCasePolicy.responseSla(targets,created.plusSeconds(1),created));
        assertThrows(IllegalArgumentException.class,()->SupportCasePolicy.resolutionSla(targets,null,created.minusNanos(1)));
        assertThrows(java.time.DateTimeException.class,()->SupportCasePolicy.startSla(localSla(),Instant.MAX));
    }
}

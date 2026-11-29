package com.elogistic.backend.notifications.internal.application;

import com.elogistic.backend.identity.api.admin.AdminFailure;
import com.elogistic.backend.notifications.api.AdminWorkNotificationReads.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CurrentAdminWorkNotificationsTests {
    private static final Instant NOW=Instant.parse("2026-11-27T08:00:00Z"),AT=NOW.minusSeconds(1);private int calls;private String denial;private SourcePage value=new SourcePage(NOW,List.of(fact()),0,false);
    private static Fact fact(){return new Fact(UUID.fromString("f0000000-0000-4000-8000-000000000001"),UUID.randomUUID(),1,2,AT);}
    private final Source source=new Source(){public void requireAuthority(){if(denial!=null)throw new AdminFailure(denial);}public SourcePage read(UUID request,Window window){calls++;return value;}};
    private CurrentAdminWorkNotifications service(){return new CurrentAdminWorkNotifications(source,Clock.fixed(NOW,ZoneOffset.UTC));}
    private Input input(){return new Input(NOW.minusSeconds(3600).toString(),NOW.toString(),null);}
    private void rejected(String code,Input input){assertEquals(code,assertThrows(AdminFailure.class,()->service().read(UUID.randomUUID(),input)).code());}
    @Test void projectsRealEventWithClosedCoverageAndCanonicalLink(){var result=service().read(UUID.randomUUID(),input());assertEquals("CURRENT_ASSIGNEE",result.scope());assertEquals(value.items().getFirst().id(),result.items().getFirst().id());assertEquals("/admin/merchants/applications?applicationId="+value.items().getFirst().applicationId(),result.items().getFirst().targetPath());assertEquals("SOURCE_NOT_IMPLEMENTED",result.coverage().historicalInbox());assertEquals(20,result.size());}
    @Test void admissionPrecedesMalformedInput(){denial="ACCESS_DENIED";rejected("ACCESS_DENIED",null);assertEquals(0,calls);denial="SESSION_INVALID";rejected("SESSION_INVALID",input());}
    @Test void strictWindowAndCanonicalPageRejectBeforeSource(){for(Input input:List.of(new Input(null,NOW.toString(),null),new Input("2026-11-01T00:00:00+00:00",NOW.toString(),null),new Input(NOW.toString(),NOW.toString(),null),new Input(NOW.minusSeconds(32*86400).toString(),NOW.toString(),null),new Input(AT.toString(),NOW.plusSeconds(1).toString(),null),new Input(AT.toString(),NOW.toString(),"01"),new Input(AT.toString(),NOW.toString(),"101"),new Input(AT.toString(),NOW.toString(),"-1"),new Input("2026-11-26T00:00:00.1234567Z",NOW.toString(),null)))rejected("VALIDATION_FAILED",input);assertEquals(0,calls);}
    @Test void emptyAuthorizedProjectionHasNoUnreadOrHistoricalClaim(){value=new SourcePage(NOW,List.of(),0,false);var result=service().read(UUID.randomUUID(),input());assertTrue(result.items().isEmpty());assertFalse(result.hasNext());assertEquals("CURRENT_ASSIGNMENTS_ONLY",result.coverage().merchantReviewAssignments());}
    @Test void invalidSourceOrderingIdentityBoundsOrDuplicatesFailClosed(){var fact=fact();for(SourcePage invalid:List.of(new SourcePage(NOW,List.of(fact,fact),0,false),new SourcePage(NOW,List.of(fact),1,false),new SourcePage(NOW,List.of(fact),0,true),new SourcePage(NOW.plusSeconds(1),List.of(fact),0,false),new SourcePage(NOW,List.of(new Fact(fact.id(),fact.applicationId(),0,1,AT)),0,false),new SourcePage(NOW,List.of(new Fact(fact.id(),fact.applicationId(),1,1,NOW)),0,false),new SourcePage(NOW,List.of(fact,new Fact(UUID.randomUUID(),UUID.randomUUID(),1,1,NOW.minusNanos(1000))),0,false))){value=invalid;rejected("SERVICE_UNAVAILABLE",input());}}
    @Test void postgresUnsignedUuidTiesRemainDescending(){var app=UUID.randomUUID();var high=new Fact(UUID.fromString("f0000000-0000-4000-8000-000000000001"),app,1,1,AT);var low=new Fact(UUID.fromString("10000000-0000-4000-8000-000000000001"),UUID.randomUUID(),1,1,AT);value=new SourcePage(NOW,List.of(high,low),0,false);assertEquals(2,service().read(UUID.randomUUID(),input()).items().size());value=new SourcePage(NOW,List.of(low,high),0,false);rejected("SERVICE_UNAVAILABLE",input());}
}

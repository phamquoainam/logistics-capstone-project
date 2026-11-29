package com.elogistic.backend.identity.internal.application;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.IdentityIamOperationsQueries.*;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.domain.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IamOperationsTests {
    private final UUID actorId=UUID.randomUUID(),targetId=UUID.randomUUID(),realm=UUID.randomUUID(),session=UUID.randomUUID(),request=UUID.randomUUID();
    private static final Instant NOW=Instant.parse("2026-11-27T03:00:00Z");
    private IdentityAccount actor;private IamOperationsProjection projection;private IdentityIamOperationsQueries queries;private Clock clock;
    @BeforeEach void fixture(){
        var grants=Set.of(new Grant(RoleCode.IDENTITY_MANAGEMENT,new ResourceScope(ResourceScope.Type.IDENTITY,realm)));
        actor=new IdentityAccount(actorId,new Username("synthetic.d7.actor"),IdentityAccount.Status.ACTIVE,IdentityAccount.Activation.VERIFIED,new AccountVersion(1,1),grants);
        var target=new IdentityAccount(targetId,new Username("synthetic.d7.target"),IdentityAccount.Status.PENDING_ACTIVATION,IdentityAccount.Activation.UNVERIFIED,new AccountVersion(1,1),grants);
        var store=mock(IdentityAdministrationStore.class);var tx=mock(IdentityAdministrationStore.Transaction.class);var accounts=mock(IdentityGrantStore.Transaction.class);var admission=mock(CurrentSessionAdmission.class);var authority=mock(GrantAuthority.class);clock=mock(Clock.class);when(clock.instant()).thenReturn(NOW);
        when(store.transaction(any())).thenAnswer(call->{Function<IdentityAdministrationStore.Transaction,Object> work=call.getArgument(0);return work.apply(tx);});when(tx.accounts()).thenReturn(accounts);
        when(admission.admit(CurrentSessionAdmission.Operation.CURRENT_SESSION,request)).thenReturn(new CurrentSessionAdmission.Context(session,actorId,1,NOW,NOW.plusSeconds(900)));
        when(accounts.sessionAccount(session)).thenReturn(Optional.of(actorId));when(accounts.lockAccount(actorId)).thenAnswer(call->Optional.of(actor));when(accounts.lockAccount(targetId)).thenReturn(Optional.of(target));when(accounts.lockSession(session)).thenReturn(Optional.of(IdentitySession.open(session,actor,NOW)));when(tx.activeRealm()).thenReturn(Optional.of(new IdentityAdministrationStore.Realm(realm,"SYSTEM")));
        when(authority.resolve(any(),any(),any())).thenAnswer(call->{IdentityAccount a=call.getArgument(0),t=call.getArgument(1);return new ManagementAuthority(a.id(),a.version().authVersion(),t.id(),t.version().version(),grants,grants);});
        projection=mock(IamOperationsProjection.class);when(projection.ordinaryTarget(targetId,realm)).thenReturn(true);when(projection.latestInvitation(targetId,realm)).thenReturn(Optional.empty());when(projection.events(any(),any(),any(),any(),any(),any(),any(),anyInt())).thenReturn(List.of());
        queries=new IdentityAdministration(store,admission,authority,null,clock,Duration.ofHours(24)).iamOperations(projection);
    }
    private Query query(String before,int limit){return new Query(request,targetId,NOW.minusSeconds(3600).toString(),NOW.toString(),null,before,limit);}
    @Test void authorizedNullAndEmptyEachAppendExactlyOneAccountTargetReadAudit(){
        assertNull(queries.invitationDelivery(targetId,request).invitation());assertTrue(queries.ownAdministrationEvents(query(null,25)).items().isEmpty());
        verify(projection).audit(actorId,targetId,request,"IAM_INVITATION_DELIVERY_READ",NOW);verify(projection).audit(actorId,targetId,request,"IAM_OWN_ADMIN_EVENTS_READ",NOW);
    }
    @Test void missingAuthoritySelfAndExcludedTargetNeverReadMetadataOrEvents(){
        assertEquals(IdentityCommandFailure.Code.ACCOUNT_NOT_ACCESSIBLE,assertThrows(IdentityCommandFailure.class,()->queries.invitationDelivery(actorId,request)).code());verifyNoInteractions(projection);
        when(projection.ordinaryTarget(targetId,realm)).thenReturn(false);assertEquals(IdentityCommandFailure.Code.ACCOUNT_NOT_ACCESSIBLE,assertThrows(IdentityCommandFailure.class,()->queries.invitationDelivery(targetId,request)).code());verify(projection,never()).latestInvitation(any(),any());
        actor=new IdentityAccount(actorId,actor.username(),actor.status(),actor.activation(),actor.version(),Set.of());assertEquals(IdentityCommandFailure.Code.AUTHORITY_REQUIRED,assertThrows(IdentityCommandFailure.class,()->queries.ownAdministrationEvents(new Query(request,targetId,"bad","bad",null,null,1))).code());verify(projection,never()).events(any(),any(),any(),any(),any(),any(),any(),anyInt());
    }
    @Test void malformedTimesFiltersAndCursorNeverQueryEvents(){
        for(var q:List.of(new Query(request,targetId,"bad",NOW.toString(),null,null,1),new Query(request,targetId,NOW.minusSeconds(32*86400L).toString(),NOW.toString(),null,null,1),new Query(request,targetId,NOW.minusSeconds(1).toString(),NOW.plusSeconds(1).toString(),null,null,1),new Query(request,targetId,query(null,1).from(),NOW.toString(),"IDENTITY_LOGIN",null,1),query("invalid",1),query(null,0),query(null,51)))assertEquals(IdentityCommandFailure.Code.VALIDATION_FAILED,assertThrows(IdentityCommandFailure.class,()->queries.ownAdministrationEvents(q)).code());
        verify(projection,never()).events(any(),any(),any(),any(),any(),any(),any(),anyInt());
    }
    @Test void keysetPreservesUnsignedUuidOrderingAndBindsEveryDimension(){
        var high=new Event(UUID.fromString("f0000000-0000-4000-8000-000000000001"),"IDENTITY_ACCOUNT_PROVISIONED",NOW.minusSeconds(2));var low=new Event(UUID.fromString("10000000-0000-4000-8000-000000000001"),high.type(),high.occurredAt());
        when(projection.events(actorId,targetId,NOW.minusSeconds(3600),NOW,null,null,null,2)).thenReturn(List.of(high,low));var page=queries.ownAdministrationEvents(query(null,1));assertEquals(List.of(high),page.items());
        when(projection.events(actorId,targetId,NOW.minusSeconds(3600),NOW,null,high.occurredAt(),high.id(),2)).thenReturn(List.of(low));assertEquals(List.of(low),queries.ownAdministrationEvents(query(page.nextCursor(),1)).items());
        String decoded=new String(Base64.getUrlDecoder().decode(page.nextCursor()),java.nio.charset.StandardCharsets.UTF_8);
        for(String bound:List.of(actorId.toString(),realm.toString(),targetId.toString(),query(null,1).from(),query(null,1).to())){String changed=Base64.getUrlEncoder().withoutPadding().encodeToString(decoded.replace(bound,bound+"x").getBytes(java.nio.charset.StandardCharsets.UTF_8));assertThrows(IdentityCommandFailure.class,()->queries.ownAdministrationEvents(query(changed,1)));}
        assertThrows(IdentityCommandFailure.class,()->queries.ownAdministrationEvents(new Query(request,targetId,query(null,1).from(),NOW.toString(),"IDENTITY_ACCOUNT_DISABLED",page.nextCursor(),1)));
    }
    @Test void malformedStoredDeliveryAndForeignUnsortedEventsFailBeforeReadAudit(){
        var good=new Invitation(NOW.minusSeconds(10),NOW.plusSeconds(86390),"PENDING",0,NOW.minusSeconds(10),null,null);
        for(var bad:List.of(new Invitation(good.createdAt(),good.expiresAt(),"SENT",1,good.nextAttemptAt(),"SENT",null),new Invitation(good.createdAt(),good.expiresAt(),"LEASED",0,good.nextAttemptAt(),null,null),new Invitation(NOW.plusSeconds(1),NOW.plusSeconds(86401),"PENDING",0,NOW.plusSeconds(1),null,null))){when(projection.latestInvitation(targetId,realm)).thenReturn(Optional.of(bad));assertThrows(IllegalStateException.class,()->queries.invitationDelivery(targetId,request));}
        for(var rows:List.of(List.of(new Event(UUID.randomUUID(),"STAFF_LOGIN",NOW.minusSeconds(1))),List.of(new Event(UUID.randomUUID(),"IDENTITY_ACCOUNT_PROVISIONED",NOW)))){when(projection.events(any(),any(),any(),any(),any(),any(),any(),anyInt())).thenReturn(rows);assertThrows(IllegalStateException.class,()->queries.ownAdministrationEvents(query(null,25)));}
        verify(projection,never()).audit(any(),any(),any(),anyString(),any());
    }
    @Test void auditFaultBindingLossAndFinalExpiryCannotPublishResult(){
        doThrow(new IllegalStateException("synthetic audit fault")).when(projection).audit(any(),any(),any(),anyString(),any());assertThrows(IllegalStateException.class,()->queries.invitationDelivery(targetId,request));
        reset(projection);when(projection.ordinaryTarget(targetId,realm)).thenReturn(true);when(projection.latestInvitation(targetId,realm)).thenReturn(Optional.empty());doNothing().doThrow(new IllegalStateException("synthetic binding loss")).when(projection).requireAvailable();assertThrows(IllegalStateException.class,()->queries.invitationDelivery(targetId,request));
        reset(projection);when(projection.ordinaryTarget(targetId,realm)).thenReturn(true);when(projection.latestInvitation(targetId,realm)).thenReturn(Optional.empty());doAnswer(call->{when(clock.instant()).thenReturn(NOW.plusSeconds(901));return null;}).when(projection).audit(any(),any(),any(),anyString(),any());assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->queries.invitationDelivery(targetId,request)).code());
    }
}

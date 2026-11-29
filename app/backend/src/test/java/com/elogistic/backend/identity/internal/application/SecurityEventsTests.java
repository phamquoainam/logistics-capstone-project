package com.elogistic.backend.identity.internal.application;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.domain.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SecurityEventsTests {
    private static final Instant NOW=Instant.parse("2026-11-26T12:00:00Z");
    private final UUID actorId=UUID.randomUUID(),realm=UUID.randomUUID(),sessionId=UUID.randomUUID(),request=UUID.randomUUID();
    private SecurityEventProjection projection;private IdentitySecurityEventQueries queries;private Clock clock;private IdentityAccount actor;
    @BeforeEach void fixture(){
        actor=new IdentityAccount(actorId,new Username("synthetic.events"),IdentityAccount.Status.ACTIVE,IdentityAccount.Activation.VERIFIED,new AccountVersion(1,1),Set.of(new Grant(RoleCode.IDENTITY_MANAGEMENT,new ResourceScope(ResourceScope.Type.IDENTITY,realm))));
        var store=mock(IdentityAdministrationStore.class);var tx=mock(IdentityAdministrationStore.Transaction.class);var accounts=mock(IdentityGrantStore.Transaction.class);projection=mock(SecurityEventProjection.class);clock=mock(Clock.class);when(clock.instant()).thenReturn(NOW);
        var admission=mock(CurrentSessionAdmission.class);when(admission.admit(CurrentSessionAdmission.Operation.CURRENT_SESSION,request)).thenReturn(new CurrentSessionAdmission.Context(sessionId,actorId,1,NOW,NOW.plusSeconds(900)));
        when(store.transaction(any())).thenAnswer(call->{Function<IdentityAdministrationStore.Transaction,Object> work=call.getArgument(0);return work.apply(tx);});when(tx.accounts()).thenReturn(accounts);
        when(accounts.sessionAccount(sessionId)).thenReturn(Optional.of(actorId));when(accounts.lockAccount(actorId)).thenAnswer(call->Optional.of(actor));when(accounts.lockSession(sessionId)).thenReturn(Optional.of(IdentitySession.open(sessionId,actor,NOW)));
        when(tx.activeRealm()).thenReturn(Optional.of(new IdentityAdministrationStore.Realm(realm,"SYSTEM")));
        queries=new IdentityAdministration(store,admission,mock(GrantAuthority.class),null,clock,Duration.ofHours(24)).securityEvents(projection);
    }
    private IdentitySecurityEventQueries.Query query(String cursor,Integer limit){return new IdentitySecurityEventQueries.Query(request,NOW.minusSeconds(86400).toString(),NOW.toString(),null,cursor,limit);}
    private IdentitySecurityEventQueries.Event event(String id,int seconds){return new IdentitySecurityEventQueries.Event(UUID.fromString(id),"IDENTITY_LOGIN",NOW.minusSeconds(seconds));}
    @Test void cursorBindsSubjectRealmWindowTypeAndUnsignedUuidTieOrdering(){
        var high=event("f0000000-0000-4000-8000-000000000001",5);var low=event("10000000-0000-4000-8000-000000000001",5);
        when(projection.events(actorId,NOW.minusSeconds(86400),NOW,null,null,null,2)).thenReturn(List.of(high,low));
        var page=queries.listOwnEvents(query(null,1));assertEquals(List.of(high),page.items());assertNotNull(page.nextCursor());assertEquals("CURRENT_ACCOUNT",page.scope());
        when(projection.events(actorId,NOW.minusSeconds(86400),NOW,null,high.occurredAt(),high.id(),2)).thenReturn(List.of(low));
        assertEquals(List.of(low),queries.listOwnEvents(query(page.nextCursor(),1)).items());
        verify(projection,times(2)).audit(actorId,request,NOW);
        for(String cursor:List.of(page.nextCursor()+"=",Base64.getUrlEncoder().withoutPadding().encodeToString(new String(Base64.getUrlDecoder().decode(page.nextCursor()),java.nio.charset.StandardCharsets.UTF_8).replace(actorId.toString(),UUID.randomUUID().toString()).getBytes(java.nio.charset.StandardCharsets.UTF_8))))assertEquals(IdentityCommandFailure.Code.VALIDATION_FAILED,assertThrows(IdentityCommandFailure.class,()->queries.listOwnEvents(query(cursor,1))).code());
        var changed=new IdentitySecurityEventQueries.Query(request,query(null,1).from(),query(null,1).to(),"IDENTITY_LOGOUT",page.nextCursor(),1);assertThrows(IdentityCommandFailure.class,()->queries.listOwnEvents(changed));
    }
    @Test void currentAuthorityPrecedesProjectionAndInputValidation(){
        actor=new IdentityAccount(actorId,actor.username(),actor.status(),actor.activation(),actor.version(),Set.of());
        assertEquals(IdentityCommandFailure.Code.AUTHORITY_REQUIRED,assertThrows(IdentityCommandFailure.class,()->queries.listOwnEvents(new IdentitySecurityEventQueries.Query(request,"bad","bad",null,null,1))).code());verifyNoInteractions(projection);
    }
    @Test void invalidCanonicalTimeRangeLimitsAndTypesNeverReadTheSource(){
        for(var q:List.of(new IdentitySecurityEventQueries.Query(request,"2026-11-25T12:00:00.000Z",NOW.toString(),null,null,1),new IdentitySecurityEventQueries.Query(request,NOW.minusSeconds(32*86400).toString(),NOW.toString(),null,null,1),new IdentitySecurityEventQueries.Query(request,NOW.minusSeconds(1).toString(),NOW.plusSeconds(1).toString(),null,null,1),new IdentitySecurityEventQueries.Query(request,query(null,1).from(),NOW.toString(),"STAFF_LOGIN",null,1),query(null,0),query(null,51)))assertThrows(IdentityCommandFailure.class,()->queries.listOwnEvents(q));verifyNoInteractions(projection);
    }
    @Test void outOfWindowUnknownTypeDuplicateAndNonDescendingRowsFailClosed(){
        var first=event("10000000-0000-4000-8000-000000000001",2);var later=event("10000000-0000-4000-8000-000000000002",1);
        for(var rows:List.of(List.of(first,first),List.of(first,later),List.of(new IdentitySecurityEventQueries.Event(first.id(),"STAFF_LOGIN",first.occurredAt())),List.of(new IdentitySecurityEventQueries.Event(first.id(),first.type(),NOW)))){
            when(projection.events(actorId,NOW.minusSeconds(86400),NOW,null,null,null,26)).thenReturn(rows);assertThrows(IllegalStateException.class,()->queries.listOwnEvents(query(null,25)));
        }
        verify(projection,never()).audit(any(),any(),any());
    }
    @Test void auditFailureAndBindingLossCannotReturnAResult(){
        when(projection.events(any(),any(),any(),any(),any(),any(),anyInt())).thenReturn(List.of());doThrow(new IllegalStateException("Synthetic audit outage")).when(projection).audit(any(),any(),any());assertThrows(IllegalStateException.class,()->queries.listOwnEvents(query(null,25)));
        reset(projection);doNothing().doThrow(new IllegalStateException("Synthetic binding loss")).when(projection).requireAvailable();when(projection.events(any(),any(),any(),any(),any(),any(),anyInt())).thenReturn(List.of());assertThrows(IllegalStateException.class,()->queries.listOwnEvents(query(null,25)));verify(projection,never()).audit(any(),any(),any());
    }
    @Test void finalSessionExpiryRejectsTheReadAfterAudit(){
        when(projection.events(any(),any(),any(),any(),any(),any(),anyInt())).thenReturn(List.of());doAnswer(call->{when(clock.instant()).thenReturn(NOW.plusSeconds(901));return null;}).when(projection).audit(any(),any(),any());
        assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->queries.listOwnEvents(query(null,25))).code());
    }
}

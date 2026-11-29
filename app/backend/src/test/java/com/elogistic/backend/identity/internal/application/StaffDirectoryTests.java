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

class StaffDirectoryTests {
    private static final Instant NOW=Instant.parse("2026-11-26T00:00:00Z");
    private final UUID actorId=UUID.randomUUID(),realm=UUID.randomUUID(),sessionId=UUID.randomUUID(),request=UUID.randomUUID();
    private IdentityAdministrationStore store;private IdentityAdministrationStore.Transaction tx;private IdentityGrantStore.Transaction accounts;
    private StaffDirectoryProjection projection;private IdentityStaffDirectoryQueries queries;private Clock clock;private IdentityAccount actor;
    @BeforeEach void fixture(){
        var pair=new Grant(RoleCode.IDENTITY_MANAGEMENT,new ResourceScope(ResourceScope.Type.IDENTITY,realm));
        actor=new IdentityAccount(actorId,new Username("synthetic.reader"),IdentityAccount.Status.ACTIVE,IdentityAccount.Activation.VERIFIED,new AccountVersion(1,1),Set.of(pair));
        store=mock(IdentityAdministrationStore.class);tx=mock(IdentityAdministrationStore.Transaction.class);accounts=mock(IdentityGrantStore.Transaction.class);projection=mock(StaffDirectoryProjection.class);clock=mock(Clock.class);when(clock.instant()).thenReturn(NOW);
        var admission=mock(CurrentSessionAdmission.class);when(admission.admit(CurrentSessionAdmission.Operation.CURRENT_SESSION,request)).thenReturn(new CurrentSessionAdmission.Context(sessionId,actorId,1,NOW,NOW.plusSeconds(900)));
        when(store.transaction(any())).thenAnswer(call->{Function<IdentityAdministrationStore.Transaction,Object> work=call.getArgument(0);return work.apply(tx);});when(tx.accounts()).thenReturn(accounts);
        when(accounts.sessionAccount(sessionId)).thenReturn(Optional.of(actorId));when(accounts.lockAccount(actorId)).thenAnswer(call->Optional.of(actor));when(accounts.lockSession(sessionId)).thenReturn(Optional.of(IdentitySession.open(sessionId,actor,NOW)));
        when(tx.activeRealm()).thenReturn(Optional.of(new IdentityAdministrationStore.Realm(realm,"SYSTEM")));
        queries=new IdentityAdministration(store,admission,mock(GrantAuthority.class),null,clock,Duration.ofHours(24)).staffDirectory(projection);
    }
    private IdentityStaffDirectoryQueries.Entry entry(){return new IdentityStaffDirectoryQueries.Entry(UUID.randomUUID(),"synthetic.staff","Synthetic Staff","s•••@example.invalid","ACTIVE",true,"ACTIVE",2,2);}
    @Test void ownerPausedListNeverReadsOrAuditsTheProjection(){
        assertThrows(IllegalStateException.class,()->queries.listStaff(new IdentityStaffDirectoryQueries.Query(request,null,25)));
        verifyNoInteractions(projection);verify(tx,never()).updateState(any(),any(),any());verify(tx,never()).receipt(any(),any(),any(),any(),anyInt(),any());
    }
    @Test void detailUsesExactTargetAndNeverUsesIamTargetMutationAuthority(){
        var item=entry();when(projection.detail(item.id())).thenReturn(Optional.of(item));assertEquals(item,queries.getStaff(item.id(),request).item());
        verify(projection).audit(actorId,item.id(),request,true,NOW);verify(accounts,never()).lockAccount(item.id());
        when(projection.detail(item.id())).thenReturn(Optional.empty());assertEquals(IdentityCommandFailure.Code.ACCOUNT_NOT_ACCESSIBLE,assertThrows(IdentityCommandFailure.class,()->queries.getStaff(item.id(),request)).code());
    }
    @Test void missingIamOrRealmDeniesBeforeReadingStaff(){
        actor=new IdentityAccount(actorId,actor.username(),actor.status(),actor.activation(),actor.version(),Set.of());
        assertEquals(IdentityCommandFailure.Code.AUTHORITY_REQUIRED,assertThrows(IdentityCommandFailure.class,()->queries.listStaff(new IdentityStaffDirectoryQueries.Query(request,null,25))).code());verifyNoInteractions(projection);
    }
    @Test void bindingLossAndAuditFailureDoNotReturnAStaffResponse(){
        var item=entry();when(projection.detail(item.id())).thenReturn(Optional.of(item));doNothing().doThrow(new IllegalStateException("Synthetic binding loss")).when(projection).requireAvailable();
        assertThrows(IllegalStateException.class,()->queries.getStaff(item.id(),request));verify(projection,never()).audit(any(),any(),any(),anyBoolean(),any());
        reset(projection);when(projection.detail(item.id())).thenReturn(Optional.of(item));doThrow(new IllegalStateException("Synthetic audit failure")).when(projection).audit(any(),any(),any(),anyBoolean(),any());
        assertThrows(IllegalStateException.class,()->queries.getStaff(item.id(),request));
    }
    @Test void expiryAfterProjectionRejectsAndInputBoundsDoNotReadTheSource(){
        var item=entry();when(projection.detail(item.id())).thenAnswer(call->{when(clock.instant()).thenReturn(NOW.plusSeconds(901));return Optional.of(item);});
        assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->queries.getStaff(item.id(),request)).code());
        when(clock.instant()).thenReturn(NOW);reset(projection);
        for(int limit:List.of(0,51))assertEquals(IdentityCommandFailure.Code.VALIDATION_FAILED,assertThrows(IdentityCommandFailure.class,()->queries.listStaff(new IdentityStaffDirectoryQueries.Query(request,null,limit))).code());verifyNoInteractions(projection);
    }
}

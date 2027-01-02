package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.HandbackRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierHandbackDesignationTests {
    private final DataSource source=mock(DataSource.class);
    private final Object tx=new Object();
    private final CourierAccess actor=mock(CourierAccess.class);
    private final UUID account=UUID.randomUUID(),station=UUID.randomUUID(),key=UUID.randomUUID();
    private final Release release=new Release(new Binding(UUID.randomUUID(),UUID.randomUUID()),
            new Revision(UUID.randomUUID(),1),account,UUID.randomUUID(),4);
    private final FailedDeliveryCommands.Expected expected=new FailedDeliveryCommands.Expected(release,
            new Revision(UUID.randomUUID(),1),new Revision(UUID.randomUUID(),2));
    private final Designation saved=new Designation(new Revision(UUID.randomUUID(),1),new Revision(station,2),
            release.binding().shipmentId(),account,List.of(new Item(release,expected.attempt(),new Revision(expected.history().id(),3))));
    private final FailedDeliveryCommands orders=mock(FailedDeliveryCommands.class);
    private final Requests originals=mock(Requests.class);
    private final HandbackStations.Assignments scope=mock(HandbackStations.Assignments.class);
    private final DeliveryFailureAccess.Selections selections=mock(DeliveryFailureAccess.Selections.class);
    private final CourierFailureAdmission.BookingCheck booking=mock(CourierFailureAdmission.BookingCheck.class);
    private FailedDeliveryReads.Access escaped;
    private final HandbackStations.Admission admission=new HandbackStations.Admission() {
        public <T> T withCurrent(CourierAccess courier,UUID site,Function<HandbackStations.Assignments,T> work) {
            assertSame(actor,courier);assertEquals(station,site);return work.apply(scope);
        }
    };
    private final HandbackStations network=new HandbackStations() {
        public <T> T with(Assignments proof,Function<HandbackDesignationEvidence,T> work) {
            return work.apply(new HandbackDesignationEvidence() {
                public void requireCurrent(Object resource){proof.requireCurrent(resource);}
                public Revision requireAssignedStation(Object resource,Release load,Revision attempt,Revision history) {
                    return proof.requireAssignedStation(resource,load,attempt,history);
                }
                public void requireReceivingStation(Object resource,Revision site) {
                    requireCurrent(resource);assertEquals(saved.station(),site);
                }
            });
        }
    };
    private CourierHandbackDesignation service(){return new CourierHandbackDesignation(source,selections,admission,network,originals,orders,booking);}

    @BeforeEach void prepare() {
        TransactionSynchronizationManager.bindResource(source,tx);when(actor.accountId()).thenReturn(account);
        when(scope.requireAssignedStation(tx,release,expected.attempt(),expected.history())).thenReturn(saved.station());
        when(booking.nonCod(any(),eq(release.binding()),any(),any())).thenAnswer(call->{
            call.<Runnable>getArgument(3).run();return true;
        });
        doAnswer(call->call.<Function<DeliveryFailureAccess.Selection,Object>>getArgument(4)
                .apply(new DeliveryFailureAccess.Selection(release,Optional.empty())))
                .when(selections).withCurrent(eq(actor),eq(station),eq(release.binding()),eq(release.assignment()),any());
        when(originals.receipt(any(),eq(release),eq(key))).thenAnswer(call->{
            escaped=call.getArgument(0);escaped.requireCurrent(tx,release);return Optional.empty();
        });
    }
    @AfterEach void cleanup(){TransactionSynchronizationManager.unbindResource(source);}
    private CourierHandbackDesignation.Result execute(boolean lookup) {
        return service().execute(actor,station,release.binding(),release.assignment(),key,lookup);
    }

    @Test void freshRequestUsesOnlyServerResolvedExpectedAndExistingAssignmentNetworkChecks() {
        when(originals.input(any(),eq(release),eq(key))).thenReturn(expected);
        when(orders.request(any(),eq(key),eq(List.of(expected)))).thenAnswer(call->{
            var proof=call.<HandbackDesignationEvidence>getArgument(0);
            assertEquals(saved.station(),proof.requireAssignedStation(tx,release,expected.attempt(),expected.history()));
            proof.requireReceivingStation(tx,saved.station());return saved;
        });
        var result=execute(false);assertTrue(result.created());assertEquals(Optional.of(saved),result.designation());
        assertThrows(CourierSites.ScopeChanged.class,()->escaped.requireCurrent(tx,release));
        verify(scope).requireAssignedStation(tx,release,expected.attempt(),expected.history());
        verify(orders).request(any(),eq(key),eq(List.of(expected)));
    }
    @Test void unresolvedLookupNeverCreatesOrResolvesNewCommandInput() {
        var result=execute(true);assertFalse(result.created());assertTrue(result.designation().isEmpty());
        verify(originals,never()).input(any(),any(),any());verifyNoInteractions(orders);
    }
    @Test void existingOriginalReturnsWithoutRepeatingDesignation() {
        doReturn(Optional.of(saved)).when(originals).receipt(any(),eq(release),eq(key));
        when(scope.requireAssignedStation(tx,release,expected.attempt(),saved.items().getFirst().history()))
                .thenReturn(saved.station());
        var result=execute(false);assertFalse(result.created());assertEquals(Optional.of(saved),result.designation());
        verify(originals,never()).input(any(),any(),any());verifyNoInteractions(orders);
    }
    @Test void bookingProofAndCurrentHandbackAuthorityRemainMandatoryOnReceiptLookup() {
        doReturn(false).when(booking).nonCod(any(),any(),any(),any());
        assertThrows(CourierSites.ScopeChanged.class,()->execute(true));verifyNoInteractions(originals,orders);
        doAnswer(call->{call.<Runnable>getArgument(3).run();return true;}).when(booking).nonCod(any(),any(),any(),any());
        doThrow(new CourierSites.ScopeChanged()).when(scope).requireCurrent(tx);
        assertThrows(CourierSites.ScopeChanged.class,()->execute(true));verifyNoInteractions(originals,orders);
    }
    @Test void codAnchorRequiresEveryHeldParcelOnCreationAndReceiptWithoutAnotherDecision() {
        var sibling=new Release(new Binding(UUID.randomUUID(),release.binding().shipmentId()),release.assignment(),
                account,release.movementId(),6);
        var second=new FailedDeliveryCommands.Expected(sibling,new Revision(UUID.randomUUID(),1),
                new Revision(UUID.randomUUID(),2));
        var input=List.of(expected,second).stream().sorted(Comparator.comparing(line->line.release().binding().parcelId())).toList();
        var result=new Designation(saved.request(),saved.station(),saved.shipmentId(),account,
                input.stream().map(line->new Item(line.release(),line.attempt(),new Revision(line.history().id(),3))).toList());
        when(booking.codGroup(any(),any(),any())).thenAnswer(call->{
            call.<Runnable>getArgument(2).run();
            return Optional.of(List.of(release.binding(),sibling.binding()));
        });
        doAnswer(call->call.<Function<DeliveryFailureAccess.Selection,Object>>getArgument(4)
                .apply(new DeliveryFailureAccess.Selection(sibling,Optional.empty())))
                .when(selections).withCurrent(eq(actor),eq(station),eq(sibling.binding()),eq(release.assignment()),any());
        when(scope.requireAssignedStation(tx,sibling,second.attempt(),second.history())).thenReturn(saved.station());
        for(var item:result.items())
            when(scope.requireAssignedStation(tx,item.release(),item.attempt(),item.history())).thenReturn(saved.station());
        for(var line:input)when(originals.input(any(),eq(line.release()),eq(key))).thenReturn(line);
        when(orders.request(any(),eq(key),eq(input))).thenAnswer(call->{
            var proof=call.<HandbackDesignationEvidence>getArgument(0);
            for(var line:input)proof.requireAssignedStation(tx,line.release(),line.attempt(),line.history());
            proof.requireReceivingStation(tx,saved.station());
            return result;
        });
        assertEquals(new CourierHandbackDesignation.Result(Optional.of(result),true),execute(false));
        doReturn(Optional.of(saved),Optional.of(result),Optional.of(result))
                .when(originals).receipt(any(),eq(release),eq(key));
        assertThrows(CourierSites.ScopeChanged.class,()->execute(true));
        assertEquals(new CourierHandbackDesignation.Result(Optional.of(result),false),execute(true));
        doThrow(new CourierSites.ScopeChanged()).when(scope).requireAssignedStation(eq(tx),eq(sibling),any(),any());
        assertThrows(CourierSites.ScopeChanged.class,()->execute(true));
        verify(orders,times(1)).request(any(),any(),any());
        verify(booking,never()).nonCod(any(),any(),any(),any());
    }

    @Test void anotherReleaseMovementCannotJoinTheHandbackEvenUnderTheSameCourier() {
        var sibling=new Release(new Binding(UUID.randomUUID(),release.binding().shipmentId()),release.assignment(),
                account,UUID.randomUUID(),6);
        when(booking.codGroup(any(),any(),any())).thenAnswer(call->{
            call.<Runnable>getArgument(2).run();
            return Optional.of(List.of(release.binding(),sibling.binding()));
        });
        doAnswer(call->call.<Function<DeliveryFailureAccess.Selection,Object>>getArgument(4)
                .apply(new DeliveryFailureAccess.Selection(sibling,Optional.empty())))
                .when(selections).withCurrent(eq(actor),eq(station),eq(sibling.binding()),eq(release.assignment()),any());
        assertThrows(CourierSites.ScopeChanged.class,()->execute(false));
        verifyNoInteractions(originals,orders);
    }
    @Test void changedServerReleaseOrTransactionCannotIssueARequest() {
        when(originals.input(any(),eq(release),eq(key))).thenReturn(new FailedDeliveryCommands.Expected(
                new Release(new Binding(UUID.randomUUID(),release.binding().shipmentId()),release.assignment(),account,
                        release.movementId(),release.custodyVersion()),expected.attempt(),expected.history()));
        assertThrows(CourierSites.ScopeChanged.class,()->execute(false));verifyNoInteractions(orders);
        TransactionSynchronizationManager.unbindResource(source);
        TransactionSynchronizationManager.bindResource(source,new Object());
        assertThrows(CourierSites.ScopeChanged.class,()->escaped.requireCurrent(tx,release));
    }
}

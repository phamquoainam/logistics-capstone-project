package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.dispatch.api.ReturnHandovers;
import com.elogistic.backend.orders.api.ReturnHandoverReads;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerReturnWorkflowTests {
    private interface OwningOrders extends CustomerReturnRequests,CustomerReturnRequests.History,CustomerReturnRequests.Preview {}
    private final DataSource source=mock(DataSource.class);
    private final Object resource=new Object();
    private final CustomerAdmission admission=mock(CustomerAdmission.class);
    private final BusinessWorkspaces merchants=mock(BusinessWorkspaces.class);
    private final BusinessWorkspaces.Scope scope=mock(BusinessWorkspaces.Scope.class);
    private final OwningOrders orders=mock(OwningOrders.class);
    private final CustomerReturnWorkflow workflow=new CustomerReturnWorkflow(source,admission,merchants,orders);
    private final UUID org=UUID.randomUUID(), facility=UUID.randomUUID(), actor=UUID.randomUUID();
    private final CustomerRequestContext.Request session=new CustomerRequestContext.Request(UUID.randomUUID(),"test");
    private final CustomerAdmission.Subject subject=new CustomerAdmission.Subject(actor,"","",1,true);
    private final CustomerAdmission.Context context=new CustomerAdmission.Context(session.requestId(),UUID.randomUUID(),
            subject,Map.of(actor,subject));
    private final CustomerReturnRequests.Command command=new CustomerReturnRequests.Command(UUID.randomUUID(),
            List.of(UUID.randomUUID(),UUID.randomUUID()),UUID.randomUUID());
    private final CustomerReturnRequests.Receipt receipt=new CustomerReturnRequests.Receipt(
            new Revision(UUID.randomUUID(),1),UUID.randomUUID(),Instant.EPOCH);

    @BeforeEach void setUp() {
        TransactionSynchronizationManager.bindResource(source,resource);
        doAnswer(invocation->invocation.<Function<CustomerAdmission.Context,Object>>getArgument(3).apply(context))
                .when(admission).execute(eq("test"),eq(session.requestId()),anySet(),any());
        when(merchants.references(any(),eq(org))).thenReturn(Set.of(actor));
        doAnswer(invocation->{
            BusinessWorkspaces.Access account=invocation.getArgument(0);
            assertEquals(actor,account.accountId());
            assertTrue(account.eligibleAccount(actor));
            assertFalse(account.eligibleAccount(UUID.randomUUID()));
            return invocation.<Function<BusinessWorkspaces.Scope,Object>>getArgument(2).apply(scope);
        }).when(merchants).inOrganization(any(),eq(org),any());
        when(scope.context()).thenReturn(new BusinessWorkspaces.Context(org,"",UUID.randomUUID(),"",List.of(),1));
    }

    @AfterEach void release() { TransactionSynchronizationManager.unbindResource(source); }

    @Test void historyUsesCurrentPersonalOwnerAndNeverWritesOrRecordsActivity() {
        var saved=new CustomerReturnRequests.Submitted(receipt,command.parcels());
        when(orders.latest(any(),eq(command.shipment()))).thenAnswer(invocation->{
            var proof=invocation.<CustomerReturnRequests.Access>getArgument(0);
            assertEquals(new CustomerReturnRequests.Requester(actor,context.sessionId(),null,null),
                    proof.requireCurrent(resource,command.shipment()));
            return Optional.of(saved);
        });
        assertEquals(Optional.of(saved),workflow.history(session,null,null,command.shipment()));
        verify(orders,never()).request(any(),any());verify(admission,never()).meaningfulAction(any());
        verifyNoInteractions(merchants);
    }

    @Test void previewRequiresCurrentScopeAndCannotCreateARequestOrRecordActivity() {
        var selection=new CustomerReturnRequests.Selection(command.shipment(),command.parcels());
        when(orders.preview(any(),eq(selection))).thenAnswer(invocation->{
            var proof=invocation.<CustomerReturnRequests.Access>getArgument(0);
            assertEquals(actor,proof.requireCurrent(resource,command.shipment()).account());
            assertThrows(SecurityException.class,()->proof.requireCurrent(new Object(),command.shipment()));
            return selection;
        });
        assertEquals(selection,workflow.preview(session,null,null,selection));
        assertThrows(SecurityException.class,()->workflow.preview(session,org,facility,selection));
        when(scope.permits("shipment.actions.manage",facility)).thenReturn(true);
        assertEquals(selection,workflow.preview(session,org,facility,selection));
        verify(orders,never()).request(any(),any());verify(admission,never()).meaningfulAction(any());
    }

    @Test void businessRequestUsesIdentityScopeAndRecordsActivityOnlyOnFreshWrite() {
        when(scope.permits("shipment.actions.manage",facility)).thenReturn(true);
        when(orders.request(any(),eq(command))).thenAnswer(invocation->{
            CustomerReturnRequests.Access proof=invocation.getArgument(0);
            assertEquals(new CustomerReturnRequests.Requester(actor,context.sessionId(),org,facility),
                    proof.requireCurrent(resource,command.shipment()));
            assertThrows(SecurityException.class,()->proof.requireCurrent(new Object(),command.shipment()));
            assertThrows(SecurityException.class,()->proof.requireCurrent(resource,UUID.randomUUID()));
            return receipt;
        });
        assertEquals(receipt,workflow.request(session,org,facility,command));
        when(orders.receipt(any(),eq(command))).thenReturn(Optional.of(receipt));
        assertEquals(receipt,workflow.request(session,org,facility,command));
        assertEquals(Optional.of(receipt),workflow.receipt(session,org,facility,command));
        verify(admission).meaningfulAction(context);
        verify(orders).request(any(),eq(command));
        verify(scope,atLeastOnce()).requireActiveFacility(facility);
        verify(admission,times(3)).execute(eq("test"),eq(session.requestId()),eq(Set.of(actor)),any());
    }

    @Test void partialScopeWrongFacilityAndMissingPermissionCannotReadOrCreate() {
        assertThrows(SecurityException.class,()->workflow.request(session,org,null,command));
        assertThrows(SecurityException.class,()->workflow.receipt(session,null,facility,command));
        assertThrows(SecurityException.class,()->workflow.request(session,org,facility,command));
        when(scope.permits("shipment.actions.manage",facility)).thenReturn(true);
        assertThrows(SecurityException.class,()->workflow.receipt(session,org,UUID.randomUUID(),command));
        verifyNoInteractions(orders);
    }

    @Test void revokedDuringRecoveryDeniesEvenAnExistingReceipt() {
        when(scope.permits("shipment.actions.manage",facility)).thenReturn(true,false);
        when(orders.receipt(any(),eq(command))).thenReturn(Optional.of(receipt));
        assertThrows(SecurityException.class,()->workflow.request(session,org,facility,command));
        verify(orders,never()).request(any(),any());
        verify(admission,never()).meaningfulAction(any());
    }

    @Test void personalReceiptNeverBorrowsMerchantAuthorityOrCreatesOnMiss() {
        when(orders.receipt(any(),eq(command))).thenAnswer(invocation->{
            CustomerReturnRequests.Access proof=invocation.getArgument(0);
            assertEquals(new CustomerReturnRequests.Requester(actor,context.sessionId(),null,null),
                    proof.requireCurrent(resource,command.shipment()));
            return Optional.empty();
        });
        assertTrue(workflow.receipt(session,null,null,command).isEmpty());
        verifyNoInteractions(merchants);
        verify(orders,never()).request(any(),any());
        verify(admission,never()).meaningfulAction(any());
    }
    private final ReturnHandovers physicalReturns=mock(ReturnHandovers.class);
    private final ReturnHandoverReads.Approval currentReturn=mock(ReturnHandoverReads.Approval.class);
    private final OperationalStaffAdmission operations=mock(OperationalStaffAdmission.class);
    private final ReturnHandoverWorkflow physical=new ReturnHandoverWorkflow(source,admission,operations,currentReturn,physicalReturns);
    private final ReturnHandovers.Selection returnSelection=new ReturnHandovers.Selection(UUID.randomUUID(),2,
            command.shipment(),UUID.randomUUID(),1,command.parcels());
    private final ReturnHandovers.Command recipientCommand=new ReturnHandovers.Command(UUID.randomUUID(),returnSelection,
            "a".repeat(64),true,null);
    private final UUID confirmation=UUID.randomUUID();
    private final ReturnHandovers.Receipt recipientReceipt=new ReturnHandovers.Receipt(returnSelection,confirmation,
            Instant.EPOCH,null,null,ReturnHandovers.Stage.RECIPIENT_CONFIRMED);
    private final StaffRequestContext.Request stationRequest=new StaffRequestContext.Request(UUID.randomUUID(),"ops-test");
    private final OperationalStaffAdmission.Context stationActor=new OperationalStaffAdmission.Context(stationRequest.requestId(),
            UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"",3));
    private ReturnHandovers.Command stationCommand() {
        return new ReturnHandovers.Command(UUID.randomUUID(),returnSelection,"a".repeat(64),true,confirmation);
    }
    private void stationAdmission() {
        doAnswer(i->i.<Function<OperationalStaffAdmission.Context,Object>>getArgument(2).apply(stationActor))
                .when(operations).execute(eq("ops-test"),eq(stationRequest.requestId()),any());
    }
    @Test void recipientConfirmationUsesCurrentCustomerAndRecoversBeforeWriting() {
        var approved=approvedSelection();
        when(currentReturn.approved(resource,approved.authorization(),returnSelection.shipment())).thenReturn(approved);
        var ready=new ReturnHandovers.Current(returnSelection,"a".repeat(64),null,null,ReturnHandovers.Stage.AVAILABLE,true,false);
        when(physicalReturns.current(any(),eq(returnSelection))).thenAnswer(i->{
            ReturnHandovers.Access access=i.getArgument(0);access.requireCurrentReturn(resource,returnSelection);return ready;
        });
        assertEquals(ready,physical.recipientCurrent(session,returnSelection.action(),returnSelection.shipment()));
        clearInvocations(currentReturn);
        var escaped=new java.util.concurrent.atomic.AtomicReference<ReturnHandovers.Access>();
        when(physicalReturns.recipientReceipt(any(),eq(recipientCommand))).thenAnswer(i->{
            ReturnHandovers.Access access=i.getArgument(0);escaped.set(access);
            assertEquals(new ReturnHandovers.Subject(actor,context.sessionId(),1),access.requireCurrent(resource,returnSelection));
            assertThrows(IllegalStateException.class,()->access.requireCurrent(new Object(),returnSelection));
            return Optional.empty();
        }).thenReturn(Optional.of(recipientReceipt));
        when(physicalReturns.confirmRecipient(any(),eq(recipientCommand))).thenAnswer(i->{
            ReturnHandovers.Access access=i.getArgument(0);access.requireCurrentReturn(resource,returnSelection);return recipientReceipt;
        });
        assertEquals(recipientReceipt,physical.confirmRecipient(session,recipientCommand));
        assertThrows(IllegalStateException.class,()->escaped.get().requireCurrent(resource,returnSelection));
        assertEquals(recipientReceipt,physical.confirmRecipient(session,recipientCommand));
        verify(physicalReturns).confirmRecipient(any(),eq(recipientCommand));
        verify(currentReturn).requireApproved(resource,new Revision(returnSelection.action(),2),returnSelection.shipment(),returnSelection.parcels());
        verifyNoInteractions(operations);
        var foreign=new ReturnHandoverReads.Decision(new Revision(UUID.randomUUID(),2),approved.booking(),approved.parcels());
        when(currentReturn.approved(resource,approved.authorization(),returnSelection.shipment())).thenReturn(foreign);
        assertThrows(IllegalStateException.class,()->physical.recipientCurrent(session,returnSelection.action(),returnSelection.shipment()));
    }
    private ReturnHandoverReads.Decision approvedSelection() {
        var origin=new ReturnHandoverReads.DropOff(new Revision(returnSelection.station(),returnSelection.stationVersion()));
        var booking=new ReturnHandoverReads.Booking(new Revision(UUID.randomUUID(),1),UUID.randomUUID(),returnSelection.shipment(),
                new ReturnHandoverReads.Business(org,facility),origin);
        return new ReturnHandoverReads.Decision(new Revision(returnSelection.action(),2),booking,
                returnSelection.parcels().stream().map(p->new com.elogistic.backend.orders.api.StationParcelReads.Binding(p,returnSelection.shipment())).toList());
    }
    @Test void stationCompletionUsesIndependentOpsAndOriginalConfirmationBinding() {
        stationAdmission();var command=stationCommand();
        var approved=approvedSelection();
        when(currentReturn.approved(resource,approved.authorization(),returnSelection.shipment())).thenReturn(approved);
        assertThrows(IllegalStateException.class,()->physical.stationCurrent(stationRequest,UUID.randomUUID(),returnSelection.action(),returnSelection.shipment()));
        verify(physicalReturns,never()).current(any(),any());
        var saved=new ReturnHandovers.Receipt(returnSelection,confirmation,Instant.EPOCH,UUID.randomUUID(),
                Instant.EPOCH.plusSeconds(1),ReturnHandovers.Stage.RETURNED);
        when(physicalReturns.handoverReceipt(any(),eq(command))).thenReturn(Optional.empty(),Optional.of(saved));
        when(physicalReturns.completeHandover(any(),eq(command))).thenAnswer(i->{
            ReturnHandovers.Access access=i.getArgument(0);
            var subject=access.requireCurrent(resource,returnSelection);
            assertEquals(stationActor.actor().accountId(),subject.account());assertNotEquals(actor,subject.account());
            access.requireCurrentReturn(resource,returnSelection);return saved;
        });
        assertEquals(saved,physical.completeHandover(stationRequest,command));
        assertEquals(saved,physical.completeHandover(stationRequest,command));
        verify(physicalReturns).completeHandover(any(),eq(command));
        assertThrows(IllegalStateException.class,()->physical.completeHandover(stationRequest,recipientCommand));
        assertThrows(IllegalStateException.class,()->physical.confirmRecipient(session,command));
        verify(admission,never()).execute(anyString(),any(),anySet(),any());
    }
    @Test void physicalReceiptLookupNeverWritesOnMissAndRevocationStillDenies() {
        stationAdmission();var command=stationCommand();
        when(physicalReturns.recipientReceipt(any(),eq(recipientCommand))).thenReturn(Optional.empty());
        when(physicalReturns.handoverReceipt(any(),eq(command))).thenReturn(Optional.empty());
        assertTrue(physical.recipientReceipt(session,recipientCommand).isEmpty());
        assertTrue(physical.handoverReceipt(stationRequest,command).isEmpty());
        verify(physicalReturns,never()).confirmRecipient(any(),any());
        verify(physicalReturns,never()).completeHandover(any(),any());
        verifyNoInteractions(currentReturn);
        when(physicalReturns.recipientReceipt(any(),eq(recipientCommand))).thenAnswer(i->{
            doThrow(new SecurityException("REVOKED")).when(admission).requireCurrent(context);
            return Optional.of(recipientReceipt);
        });
        assertThrows(SecurityException.class,()->physical.recipientReceipt(session,recipientCommand));
    }
    @Test void physicalReturnBindingIsDefaultOffAndCannotReplaceOwningApproval() {
        for(int mode=0;mode<3;mode++) {
            try(var app=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
                var env=new org.springframework.mock.env.MockEnvironment()
                        .withProperty("identity.operations.enabled","true")
                        .withProperty("identity.operations.environment","TEST")
                        .withProperty("shipping.pilot.environment","TEST")
                        .withProperty("customer.rollout","SANDBOX");
                env.setActiveProfiles("customer","identity","postgres","test");
                if(mode>0)env.setProperty("shipping.pilot.return-handover-enabled","true");
                app.setEnvironment(env);
                app.register(ReturnHandoverWorkflowConfiguration.class,
                        com.elogistic.backend.dispatch.internal.ReturnHandoverConfiguration.class);
                app.registerBean(DataSource.class,()->source);
                app.registerBean(CustomerAdmission.class,()->admission);
                app.registerBean(OperationalStaffAdmission.class,()->operations);
                if(mode==2)app.registerBean(ReturnHandoverReads.Approval.class,()->currentReturn);
                if(mode==1)assertThrows(org.springframework.beans.factory.UnsatisfiedDependencyException.class,app::refresh);
                else {
                    app.refresh();
                    assertEquals(mode==2?1:0,app.getBeansOfType(ReturnHandoverWorkflow.class).size());
                    assertEquals(mode==2?1:0,app.getBeansOfType(ReturnHandovers.class).size());
                }
            }
        }
        verifyNoInteractions(source,physicalReturns,currentReturn);
    }
}

package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.FinanceChargeReads;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.BookingChargeFacts;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Scoped bridge doubles do not replace genuine Identity producer acceptance. */
class FinanceChargeQueriesTests {
    private final FinanceChargesAdmission admission=mock(FinanceChargesAdmission.class);
    private final FinanceChargesAdmission.Context context=mock(FinanceChargesAdmission.Context.class);
    private final FinanceChargeReads charges=mock(FinanceChargeReads.class);
    private final BookingChargeFacts bookings=mock(BookingChargeFacts.class);
    private final UUID request=UUID.randomUUID(), id=UUID.randomUUID(), shipment=UUID.randomUUID(), quote=UUID.randomUUID(), org=UUID.randomUUID();
    private FinanceChargeQueries service() {
        when(admission.execute(eq("owner-encoded-access"),eq(request),any())).thenAnswer(call->{
            Function<FinanceChargesAdmission.Context,Object> work=call.getArgument(2);return work.apply(context);
        });
        return new FinanceChargeQueries(admission,()->new StaffRequestContext.Request(request,"owner-encoded-access"),charges,bookings);
    }
    @Test void mapsOnlyGenuineCallbackScopesAndExactPhysicalResource() {
        var scope=new FinanceChargesAdmission.Scope(FinanceChargesAdmission.Kind.BUSINESS_OBLIGATION,id);
        when(context.permissions()).thenReturn(Set.of(new FinanceChargesAdmission.ScopedPermission(scope,FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ,1)));
        UUID actor=UUID.randomUUID(),session=UUID.randomUUID(),realm=UUID.randomUUID();
        when(context.accountId()).thenReturn(actor);when(context.sessionId()).thenReturn(session);when(context.realmId()).thenReturn(realm);
        when(context.environment()).thenReturn("TEST");when(context.permissionVersion()).thenReturn("current-version");
        Object physical=new Object();
        var actualCharge=new FinanceChargeReads.Charge(id,"BUSINESS",org,null,shipment,quote,59000,"VND","UNPAID","SENDER","CASH_ON_HANDOVER","BR13-BUSINESS-LOCAL-01",Instant.now());
        var filter=new FinanceChargeReads.Filter(null,null,null,null,null,20);
        when(charges.list(any(),eq(filter),isNull())).thenAnswer(call->{
            FinanceChargeReads.Access access=call.getArgument(0);
            assertEquals(Set.of(new FinanceChargeReads.Scope(FinanceChargeReads.Kind.BUSINESS_OBLIGATION,id)),access.scopes());
            assertEquals(actor+":"+session+":"+realm+":TEST:current-version",access.cursorBinding());
            access.requireCurrent(physical);access.require(actualCharge);
            return new FinanceChargeReads.Page(List.of(),null);
        });
        assertTrue(service().list(filter,null).items().isEmpty());
        verify(admission).requireCurrent(context,physical);verify(context).require(new FinanceChargesAdmission.Resource(FinanceChargesAdmission.OwnerType.BUSINESS,id,shipment,org,null),FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ);
        verifyNoInteractions(bookings);
    }
    @Test void detailUsesStoredFinanceBindingAndReadmitsAfterOrdersCollaboration() {
        var charge=new FinanceChargeReads.Charge(id,"BUSINESS",org,null,shipment,quote,59000,"VND","UNPAID","SENDER","CASH_ON_HANDOVER","BR13-BUSINESS-LOCAL-01",Instant.now());
        when(charges.get(any(),eq(id))).thenReturn(charge);
        var snapshot=new BookingChargeFacts.Snapshot("AP-TEST",quote,"HISTORICAL",UUID.randomUUID(),1L,List.of(new BookingChargeFacts.Line(1,1,1,59000)),59000,"SIMULATION_NOT_TAX_INVOICE");
        Object physical=new Object();
        when(bookings.get(any(),any())).thenAnswer(call->{
            BookingChargeFacts.Access access=call.getArgument(0);BookingChargeFacts.Binding binding=call.getArgument(1);
            assertEquals(new BookingChargeFacts.Binding(shipment,"BUSINESS",org,null,quote,59000),binding);
            access.requireCurrent(physical);return snapshot;
        });
        assertEquals(new FinanceChargeQueries.Detail(charge,snapshot),service().get(id));
        var ordered=inOrder(charges,bookings);ordered.verify(charges).get(any(),eq(id));ordered.verify(bookings).get(any(),any());ordered.verify(charges).get(any(),eq(id));
        verify(admission).requireCurrent(context,physical);
    }
    @Test void balanceUsesCurrentOrderEvidenceAndRequiresReadmissionBeforeDisclosure() {
        var charge=new FinanceChargeReads.Charge(id,"BUSINESS",org,null,shipment,quote,59000,"VND","UNPAID","SENDER","CASH_ON_HANDOVER","BR13-BUSINESS-LOCAL-01",Instant.now());
        when(charges.get(any(),eq(id))).thenReturn(charge);
        when(bookings.cancelledBeforeService(any(),eq(new BookingChargeFacts.Binding(shipment,"BUSINESS",org,null,quote,59000)))).thenReturn(true);
        var released=new FinanceChargeReads.Balance(0,0,0,59000,0);
        when(charges.balance(any(),eq(id),eq(true))).thenReturn(Optional.of(released));
        assertEquals(released,service().current(id).balance());
        when(charges.get(any(),eq(id))).thenReturn(charge).thenThrow(new FinanceChargeReads.Failure(FinanceChargeReads.Code.AUTHORITY_REQUIRED));
        assertThrows(FinanceChargeReads.Failure.class,()->service().current(id));
    }
    @Test void deniedFinanceOrMissingRequestCannotReachOrdersSnapshot() {
        when(charges.get(any(),eq(id))).thenThrow(new FinanceChargeReads.Failure(FinanceChargeReads.Code.RESOURCE_NOT_FOUND));
        assertThrows(FinanceChargeReads.Failure.class,()->service().get(id));verifyNoInteractions(bookings);
        var missing=new FinanceChargeQueries(admission,()->null,charges,bookings);
        assertThrows(FinanceChargesAdmission.Failure.class,()->missing.get(id));
    }
}

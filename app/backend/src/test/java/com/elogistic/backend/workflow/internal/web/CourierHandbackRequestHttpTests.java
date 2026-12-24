package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.HandbackRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.CourierHandbackDesignation;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierHandbackRequestHttpTests {
    private final UUID account=UUID.randomUUID(),site=UUID.randomUUID(),shipment=UUID.randomUUID(),parcel=UUID.randomUUID(),key=UUID.randomUUID();
    private final Revision assignment=new Revision(UUID.randomUUID(),2);
    private final CourierAdmission.Context context=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),
            new CourierAdmission.Subject(account,"Test",1));
    private final CourierHandbackDesignation commands=mock(CourierHandbackDesignation.class);
    private boolean live,rollback;
    private int actions;
    private final CourierAdmission courier=new CourierAdmission() {
        public <T> T execute(String token,UUID request,Function<Context,T> work) {
            assertEquals("native",token);assertEquals(context.requestId(),request);live=true;
            try {var result=work.apply(context);if(rollback)throw new TransactionSystemException("private");return result;}
            finally{live=false;}
        }
        public void requireCurrent(Context actual){assertTrue(live);assertSame(context,actual);}
        public void requireCurrent(Context actual,Object resource){requireCurrent(actual);}
        public void meaningfulAction(Context actual){requireCurrent(actual);actions++;}
    };
    private final CourierHandbackRequestHttp http=new CourierHandbackRequestHttp(courier,
            ()->new StaffRequestContext.Request(context.requestId(),"native"),commands);
    private MockHttpServletRequest input(String body) {
        var request=new MockHttpServletRequest();request.setSecure(true);request.setContentType("application/json");
        request.addHeader("Idempotency-Key",key);request.addHeader("If-Match","\"2\"");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));return request;
    }
    private String body(){return "{\"siteId\":\""+site+"\",\"shipmentId\":\""+shipment+"\"}";}
    private CourierHandbackDesignation.Result result(boolean created) {
        var release=new Release(new Binding(parcel,shipment),assignment,account,UUID.randomUUID(),4);
        return new CourierHandbackDesignation.Result(Optional.of(new Designation(new Revision(UUID.randomUUID(),1),
                new Revision(site,3),shipment,account,List.of(new Item(release,new Revision(UUID.randomUUID(),1),
                        new Revision(UUID.randomUUID(),3))))),created);
    }
    @Test void responseUsesExistingSelectionDisclosureAfterCommitAndRecordsOnlyFreshActivity() {
        var saved=result(true);
        when(commands.execute(any(),eq(site),eq(new Binding(parcel,shipment)),eq(assignment),eq(key),eq(false)))
                .thenAnswer(call->{assertEquals(account,call.<com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess>getArgument(0).accountId());return saved;});
        var response=http.request(assignment.id().toString(),parcel.toString(),input(body()));
        assertFalse(live);assertEquals(1,actions);assertEquals("no-store",response.getHeaders().getCacheControl());
        var json=tools.jackson.databind.json.JsonMapper.builder().build().valueToTree(response.getBody());
        assertEquals(Set.of("stationId","stationVersion","requestId","requestVersion","parcels"),json.propertyNames());
        assertEquals(1,json.get("parcels").size());assertFalse(json.toString().contains(key.toString()));
    }
    @Test void unresolvedRecoveryCannotCreateOrRecordActivity() {
        when(commands.execute(any(),eq(site),any(),eq(assignment),eq(key),eq(true)))
                .thenReturn(new CourierHandbackDesignation.Result(Optional.empty(),false));
        var response=http.receipt(assignment.id().toString(),parcel.toString(),input(body()));
        assertEquals(204,response.getStatusCode().value());assertEquals(0,actions);
        verify(commands,never()).execute(any(),any(),any(),any(),any(),eq(false));
    }
    @Test void ambiguousPayloadHeadersQueryAndNonHttpsNeverReachWorkflow() {
        var bad=new ArrayList<MockHttpServletRequest>();
        bad.add(input(body().replace("}",",\"historyId\":\""+key+"\"}")));
        bad.add(input(body().replace("}",",\"siteId\":\""+site+"\"}")));
        bad.add(input(body()+"{}"));bad.add(input(body()));bad.getLast().setSecure(false);
        bad.add(input(body()));bad.getLast().addHeader("Idempotency-Key",key);
        bad.add(input(body()));bad.getLast().addParameter("destinationId",site.toString());
        bad.add(input(body()));bad.getLast().removeHeader("If-Match");
        for(var request:bad)assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                http.request(assignment.id().toString(),parcel.toString(),request));
        verifyNoInteractions(commands);
    }
    @Test void changedScopeCommitFailureOrMutationOnRecoveryCannotDiscloseAReceipt() {
        when(commands.execute(any(),any(),any(),any(),any(),eq(false))).thenReturn(result(true));rollback=true;
        assertEquals(503,assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                http.request(assignment.id().toString(),parcel.toString(),input(body()))).status);
        rollback=false;
        when(commands.execute(any(),any(),any(),any(),any(),eq(true))).thenReturn(result(true));
        assertEquals(503,assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                http.receipt(assignment.id().toString(),parcel.toString(),input(body()))).status);
        doThrow(new com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged()).when(commands)
                .execute(any(),any(),any(),any(),any(),eq(true));
        assertEquals(403,assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                http.receipt(assignment.id().toString(),parcel.toString(),input(body()))).status);
    }
    @Test void ambientTransactionCannotReturnAProvisionalResult() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {assertEquals(503,assertThrows(CustomerProfileHttp.HttpProblem.class,()->
                http.request(assignment.id().toString(),parcel.toString(),input(body()))).status);}
        finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
        verifyNoInteractions(commands);
    }
}

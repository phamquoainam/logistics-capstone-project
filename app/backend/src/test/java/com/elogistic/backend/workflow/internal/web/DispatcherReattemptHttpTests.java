package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.DispatcherFirstFailure;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DispatcherReattemptHttpTests {
    private final UUID site=randomUUID(), key=randomUUID(), next=randomUUID(), receipt=randomUUID();
    private final Revision original=new Revision(randomUUID(),3);
    private final Binding parcel=new Binding(randomUUID(),randomUUID());
    private final String body="{\"parcelId\":\""+parcel.parcelId()+"\",\"shipmentId\":\""+parcel.shipmentId()+"\"}";
    private final DispatcherFirstFailure service=mock(DispatcherFirstFailure.class);
    private final OperationalStaffAdmission.Context context=new OperationalStaffAdmission.Context(
            randomUUID(),randomUUID(),new OperationalStaffAdmission.Subject(randomUUID(),"Test",3));
    private int actions;
    private boolean denied, rollback;
    private final OperationalStaffAdmission admission=new OperationalStaffAdmission(){
        public <T>T execute(String token,UUID id,Function<Context,T> work){
            assertEquals("ops",token);
            assertEquals(context.requestId(),id);
            if(denied) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            T result=work.apply(context);
            if(rollback) throw new TransactionSystemException("closed");
            return result;
        }
        public void meaningfulAction(Context actor){assertSame(context,actor);actions++;}
    };
    private final DispatcherReattemptHttp http=new DispatcherReattemptHttp(admission,
            ()->new StaffRequestContext.Request(context.requestId(),"ops"),service);
    private MockHttpServletRequest request(String json){
        var r=new MockHttpServletRequest();
        r.setContent(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        r.addHeader("If-Match","\"3\"");
        r.addHeader("Idempotency-Key",key.toString());
        return r;
    }
    private Result result(boolean replay){
        var a=new Assignment(next,site,randomUUID(),1,State.ASSIGNED,List.of(new Item(parcel,6)),Instant.EPOCH,Instant.EPOCH);
        return new Result(a,new Receipt(receipt,next,key,Operation.CREATE,1,Instant.EPOCH,replay));
    }
    private void submit(MockHttpServletRequest r){http.submit(site.toString(),original.id().toString(),r);}
    private void lookup(){http.receipt(site.toString(),original.id().toString(),request(body));}
    private void status(int code,Runnable action){
        assertEquals(code,assertThrows(CustomerProfileHttp.HttpProblem.class,action::run).status);
    }
    @Test void webRoutesKeepTheOriginalKeyAndSeparateReceiptFromWrite() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(http).build();
        var path = "/api/v1/ops/sites/" + site + "/delivery-assignments/" + original.id() + "/reattempt";
        when(service.submit(context,site,parcel,original,key)).thenReturn(result(false));
        when(service.recover(context,site,parcel,original,key)).thenReturn(result(true));
        var mapper = JsonMapper.builder().build();
        var expected = mapper.valueToTree(new DispatcherReattemptHttp.Receipt(next,1,receipt,Instant.EPOCH.toString()));
        for (var uri : List.of(path, path + "/receipt")) {
            var response = mvc.perform(post(uri).contentType("application/json").content(body)
                    .header("Idempotency-Key",key.toString()).header("If-Match","\"3\""))
                    .andReturn().getResponse();
            assertEquals(200,response.getStatus());
            assertEquals("no-store",response.getHeader("Cache-Control"));
            assertEquals(mapper.readTree(mapper.writeValueAsBytes(expected)),mapper.readTree(response.getContentAsByteArray()));
        }
        verify(service).submit(context,site,parcel,original,key);
        verify(service).recover(context,site,parcel,original,key);
        verifyNoMoreInteractions(service);
        assertEquals(1,actions);
    }
    @Test void submitReturnsOnlyCommittedProjection(){
        when(service.submit(context,site,parcel,original,key)).thenReturn(result(false));
        var response=http.submit(site.toString(),original.id().toString(),request(body));
        assertEquals(200,response.getStatusCode().value());
        assertEquals("no-store",response.getHeaders().getFirst("Cache-Control"));
        assertEquals(new DispatcherReattemptHttp.Receipt(next,1,receipt,Instant.EPOCH.toString()),response.getBody());
        assertEquals(Set.of("assignmentId","assignmentVersion","receiptId","committedAt"),
                JsonMapper.builder().build().valueToTree(response.getBody()).propertyNames());
        assertEquals(1,actions);
    }
    @Test void receiptNeverFallsBackToSubmission(){
        when(service.recover(context,site,parcel,original,key)).thenReturn(result(true),result(false))
                .thenThrow(new Failure(Code.RESOURCE_NOT_FOUND));
        assertEquals(receipt,http.receipt(site.toString(),original.id().toString(),request(body)).getBody().receiptId());
        status(503,this::lookup);
        status(404,this::lookup);
        verify(service,times(3)).recover(context,site,parcel,original,key);
        verifyNoMoreInteractions(service);
        assertEquals(0,actions);
    }
    @Test void closedInputRejectsAuthorityHintsAndDuplicateHeaders(){
        for(String invalid:List.of(body+" {}",body.replace("{","{\"courierId\":null,"),
                body.replace("{","{\"parcelId\":null,"),body.replace(parcel.shipmentId().toString(),"foreign"),
                "{}"," ".repeat(65537))) status(400,()->submit(request(invalid)));
        for(String name:List.of("If-Match","Idempotency-Key")){
            var missing=request(body);missing.removeHeader(name);
            status(name.equals("If-Match")?428:400,()->submit(missing));
            var repeated=request(body);repeated.addHeader(name,repeated.getHeader(name));
            status(400,()->submit(repeated));
        }
        var query=request(body);query.addParameter("actorId","x");status(400,()->submit(query));
        verifyNoInteractions(service);
    }
    @Test void noResponseFromNestedOrFailedCommit(){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try{status(503,this::lookup);}finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
        verifyNoInteractions(service);
        rollback=true;
        when(service.submit(context,site,parcel,original,key)).thenReturn(result(false));
        status(503,()->submit(request(body)));
    }
    @Test void revokedStaleAndConflictAreDistinct(){
        denied=true;status(401,this::lookup);verifyNoInteractions(service);denied=false;
        when(service.submit(context,site,parcel,original,key)).thenThrow(new CourierSites.ScopeChanged())
            .thenThrow(new Failure(Code.PRECONDITION_STALE)).thenThrow(new Failure(Code.IDEMPOTENCY_CONFLICT));
        for(int code:List.of(403,412,409))status(code,()->submit(request(body)));
        assertEquals(0,actions);
    }
}

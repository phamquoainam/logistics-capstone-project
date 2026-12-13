package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.workflow.internal.DeliveryAssignmentCommands;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Strict wire/native-delegation fixtures. Real mutation/currentness belongs to PG acceptance. */
class DeliveryAssignmentWritesHttpTests {
    private final UUID site=UUID.randomUUID(),id=UUID.randomUUID(),courier=UUID.randomUUID(),key=UUID.randomUUID(),parcel=UUID.randomUUID(),shipment=UUID.randomUUID();
    private final OperationalStaffAdmission.Context context=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic Ops",7));
    private final DeliveryAssignmentCommands commands=mock(DeliveryAssignmentCommands.class);
    private boolean active,denied;
    private final OperationalStaffAdmission admission=new OperationalStaffAdmission(){
        public <T>T execute(String token,UUID request,Function<Context,T> work){
            if(denied)throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            assertEquals("ops-test",token);assertEquals(context.requestId(),request);active=true;
            try{return work.apply(context);}finally{active=false;}
        }
        public void requireCurrent(Context c){if(!active||c!=context)throw new IllegalStateException("EXPIRED_NATIVE_CONTEXT");}
        public void requireCurrent(Context c,Object resource){requireCurrent(c);assertNotNull(resource);}
    };
    private DeliveryAssignmentWritesHttp http(){return new DeliveryAssignmentWritesHttp(admission,()->new StaffRequestContext.Request(context.requestId(),"ops-test"),commands);}
    private MockHttpServletRequest request(String body){
        var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.addHeader("Idempotency-Key",key.toString());r.setContent(body.getBytes(StandardCharsets.UTF_8));return r;
    }
    private String create(){return "{\"courierId\":\""+courier+"\",\"items\":[{\"parcelId\":\""+parcel+"\",\"shipmentId\":\""+shipment+"\",\"custodyVersion\":5}]}";}
    private DeliveryAssignments.Result result(){
        var a=new DeliveryAssignments.Assignment(id,site,courier,1,DeliveryAssignments.State.ASSIGNED,List.of(new DeliveryAssignments.Item(new StationParcelReads.Binding(parcel,shipment),5)),Instant.EPOCH,Instant.EPOCH);
        return new DeliveryAssignments.Result(a,new DeliveryAssignments.Receipt(UUID.randomUUID(),id,key,DeliveryAssignments.Operation.CREATE,1,Instant.EPOCH,false));
    }
    private static void status(int code,Runnable run){assertEquals(code,assertThrows(CustomerProfileHttp.HttpProblem.class,run::run).status);}
    @Test void createDelegatesOnlyExactInputInsideTheOriginalNativeContext(){
        var escaped=new ArrayList<DeliveryAssignments.OpsAccess>();
        when(commands.execute(any(),eq(site),eq(key),any())).thenAnswer(call->{
            var access=call.<DeliveryAssignments.OpsAccess>getArgument(0);escaped.add(access);
            assertEquals(context.actor().accountId(),access.accountId());assertEquals(context.sessionId(),access.sessionId());assertEquals(7,access.securityVersion());access.requireCurrent(new Object());
            var input=assertInstanceOf(DeliveryAssignments.Create.class,call.getArgument(3));assertEquals(courier,input.courierId());assertEquals(5,input.items().getFirst().custodyVersion());return result();
        });
        var response=http().create(site.toString(),request(create()));assertEquals(201,response.getStatusCode().value());assertEquals("no-store",response.getHeaders().getFirst("Cache-Control"));assertEquals("\"1\"",response.getHeaders().getETag());
        assertThrows(IllegalStateException.class,()->escaped.getFirst().accountId());
    }
    @Test void forgedUnknownDuplicateTrailingAndOversizedBodiesCannotReachTheWriter(){
        for(String body:List.of(create().replace("\"items\"","\"actorId\""),create().replace("\"courierId\":","\"courierId\":null,\"courierId\":"),create()+" {}","{\"courierId\":null,\"items\":[]}"," ".repeat(65537))){
            status(400,()->http().create(site.toString(),request(body)));
        }
        var query=request(create());query.addParameter("actorId",UUID.randomUUID().toString());status(400,()->http().create(site.toString(),query));verifyNoInteractions(commands);
    }
    @Test void missingKeysAndStaleVersionLocatorsUseClosedHttpPreconditions(){
        var noKey=request(create());noKey.removeHeader("Idempotency-Key");status(400,()->http().create(site.toString(),noKey));
        status(428,()->http().reassign(site.toString(),id.toString(),request("{\"courierId\":\""+courier+"\"}")));
        for(String version:List.of("1","W/\"1\"","\"0\"","\"9007199254740992\"","*")){
            var r=request("{}");r.addHeader("If-Match",version);status(400,()->http().revoke(site.toString(),id.toString(),r));
        }
        var r=request("{\"expectedVersion\":1}");r.addHeader("If-Match","\"1\"");status(400,()->http().revoke(site.toString(),id.toString(),r));verifyNoInteractions(commands);
    }
    @Test void versionedReassignmentAndRevocationNeverAcceptActorOrParcelReplacement(){
        when(commands.execute(any(),eq(site),eq(key),any())).thenReturn(result());
        var r=request("{\"courierId\":\""+courier+"\"}");r.addHeader("If-Match","\"2\"");http().reassign(site.toString(),id.toString(),r);
        verify(commands).execute(any(),eq(site),eq(key),eq(new DeliveryAssignments.Reassign(id,2,courier)));
        var revoke=request("{}");revoke.addHeader("If-Match","\"3\"");http().revoke(site.toString(),id.toString(),revoke);
        verify(commands).execute(any(),eq(site),eq(key),eq(new DeliveryAssignments.Revoke(id,3)));
    }
    @Test void admissionAndFiniteErrorsStayDistinctFromUnavailableSources(){
        denied=true;status(401,()->http().create("invalid-site",request("invalid-body")));verifyNoInteractions(commands);denied=false;
        for(var code:DeliveryAssignments.Code.values()){
            doThrow(new DeliveryAssignments.Failure(code)).when(commands).execute(any(),any(),any(),any());
            int expected=switch(code){case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;case ASSIGNMENT_UNAVAILABLE->503;};
            status(expected,()->http().create(site.toString(),request(create())));
        }
    }
}

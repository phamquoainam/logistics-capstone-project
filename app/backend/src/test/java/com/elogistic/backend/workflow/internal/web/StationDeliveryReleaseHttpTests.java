package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.workflow.internal.StationDeliveryReleaseCommands;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Closed wire/delegation fixtures. Genuine physical/IAM/commit acceptance is separate. */
class StationDeliveryReleaseHttpTests {
    private final UUID site=UUID.randomUUID(),assignment=UUID.randomUUID(),parcel=UUID.randomUUID(),shipment=UUID.randomUUID(),key=UUID.randomUUID();
    private final OperationalStaffAdmission.Context opsContext=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic Ops",3));
    private final CourierAdmission.Context courierContext=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new CourierAdmission.Subject(UUID.randomUUID(),"Synthetic Courier",5));
    private final StationDeliveryRelease release=mock(StationDeliveryRelease.class);
    private final StationDeliveryReleaseCommands commands=mock(StationDeliveryReleaseCommands.class);
    private boolean opsLive,courierLive,denied;
    private final OperationalStaffAdmission ops=new OperationalStaffAdmission(){
        public <T>T execute(String token,UUID request,Function<Context,T> work){if(denied)throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);assertEquals("ops",token);assertEquals(opsContext.requestId(),request);opsLive=true;try{return work.apply(opsContext);}finally{opsLive=false;}}
        public void requireCurrent(Context c){if(!opsLive||c!=opsContext)throw new IllegalStateException("EXPIRED_OPS_CONTEXT");}
        public void requireCurrent(Context c,Object resource){requireCurrent(c);assertNotNull(resource);}
    };
    private final CourierAdmission courier=new CourierAdmission(){
        public <T>T execute(String token,UUID request,Function<Context,T> work){if(denied)throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);assertEquals("courier",token);assertEquals(courierContext.requestId(),request);courierLive=true;try{return work.apply(courierContext);}finally{courierLive=false;}}
        public void requireCurrent(Context c){if(!courierLive||c!=courierContext)throw new IllegalStateException("EXPIRED_COURIER_CONTEXT");}
        public void requireCurrent(Context c,Object resource){requireCurrent(c);assertNotNull(resource);}
    };
    private StationDeliveryReleaseHttp http(){return new StationDeliveryReleaseHttp(ops,courier,()->new StaffRequestContext.Request(opsContext.requestId(),"ops"),()->new StaffRequestContext.Request(courierContext.requestId(),"courier"),release,commands);}
    private StationDeliveryRelease.Workspace workspace(StationDeliveryRelease.Side side){
        var load=new StationDeliveryRelease.Load(new StationDeliveryRelease.Reference(assignment,1),site,courierContext.actor().accountId(),List.of(new DeliveryAssignments.Item(new StationParcelReads.Binding(parcel,shipment),5)));
        return new StationDeliveryRelease.Workspace(load,side,new StationDeliveryRelease.Progress(List.of(parcel)),side==StationDeliveryRelease.Side.COURIER,false,null,false);
    }
    private StationDeliveryRelease.Result result(StationDeliveryRelease.Side side,StationDeliveryRelease.Operation operation){return new StationDeliveryRelease.Result(workspace(side),new StationDeliveryRelease.Receipt(key,assignment,operation,1,false));}
    private MockHttpServletRequest post(String body){var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.addHeader("Idempotency-Key",key.toString());r.addHeader("If-Match","\"1\"");r.setContent(body.getBytes(StandardCharsets.UTF_8));return r;}
    private String scan(){return "{\"parcelId\":\""+parcel+"\",\"shipmentId\":\""+shipment+"\",\"barcode\":\"AP-P-"+parcel.toString().replace("-","")+"\"}";}
    private static void status(int expected,Runnable call){assertEquals(expected,assertThrows(CustomerProfileHttp.HttpProblem.class,call::run).status);}
    @Test void opsScanDelegatesExactBindingWithinOriginalNativeContextAndExpiresAccess(){
        var escaped=new ArrayList<StationDeliveryRelease.OpsAccess>();
        when(commands.ops(any(),eq(site),eq(key),any())).thenAnswer(call->{
            var access=call.<StationDeliveryRelease.OpsAccess>getArgument(0);escaped.add(access);assertEquals(opsContext.actor().accountId(),access.accountId());assertEquals(opsContext.sessionId(),access.sessionId());access.requireCurrent(new Object());
            var command=call.<StationDeliveryRelease.Command>getArgument(3);assertEquals(new StationDeliveryRelease.Reference(assignment,1),command.reference());assertEquals(new StationParcelReads.Binding(parcel,shipment),command.scan().binding());return result(StationDeliveryRelease.Side.OPS,StationDeliveryRelease.Operation.SCAN);
        });
        var response=http().opsScan(site.toString(),assignment.toString(),post(scan()));assertEquals(200,response.getStatusCode().value());assertEquals("no-store",response.getHeaders().getFirst("Cache-Control"));assertEquals("\"1\"",response.getHeaders().getETag());assertThrows(IllegalStateException.class,()->escaped.getFirst().accountId());
    }
    @Test void courierConfirmationUsesOwnAudienceAndCannotRepresentCompletedCustody(){
        var escaped=new ArrayList<StationDeliveryRelease.CourierAccess>();
        when(commands.courier(any(),eq(key),any())).thenAnswer(call->{var access=call.<StationDeliveryRelease.CourierAccess>getArgument(0);escaped.add(access);assertEquals(courierContext.actor().accountId(),access.accountId());assertEquals(courierContext.sessionId(),access.sessionId());access.requireCurrent(new Object());var command=call.<StationDeliveryRelease.Command>getArgument(2);assertTrue(command.loadChecked());assertNull(command.scan());return result(StationDeliveryRelease.Side.COURIER,StationDeliveryRelease.Operation.CONFIRM);});
        var response=http().courierConfirm(assignment.toString(),post("{\"loadChecked\":true}"));assertTrue(response.getBody().workspace().courierConfirmed());assertFalse(response.getBody().workspace().opsConfirmed());assertNull(response.getBody().workspace().completed());assertThrows(IllegalStateException.class,()->escaped.getFirst().accountId());verifyNoInteractions(release);
    }
    @Test void malformedForgedDuplicateTrailingAndOversizedBodiesNeverReachCommands(){
        for(String input:List.of(scan().replace("\"shipmentId\"","\"actorId\""),scan().replace("\"parcelId\":","\"parcelId\":null,\"parcelId\":"),scan()+" {}"," ".repeat(65537),"{\"loadChecked\":null}"))status(400,()->http().opsScan(site.toString(),assignment.toString(),post(input)));
        for(String input:List.of("{\"loadChecked\":false}","{\"loadChecked\":\"true\"}","{\"loadChecked\":true,\"siteId\":\""+site+"\"}"))status(400,()->http().courierConfirm(assignment.toString(),post(input)));
        var query=post(scan());query.addParameter("sessionId",UUID.randomUUID().toString());status(400,()->http().opsScan(site.toString(),assignment.toString(),query));verifyNoInteractions(commands,release);
    }
    @Test void originalKeyAndStrongNumericIfMatchAreRequiredAndUnambiguous(){
        var noKey=post(scan());noKey.removeHeader("Idempotency-Key");status(400,()->http().courierScan(assignment.toString(),noKey));
        var noVersion=post(scan());noVersion.removeHeader("If-Match");status(428,()->http().courierScan(assignment.toString(),noVersion));
        for(String value:List.of("1","W/\"1\"","\"0\"","\"9007199254740992\"","*")){var r=post(scan());r.removeHeader("If-Match");r.addHeader("If-Match",value);status(400,()->http().courierScan(assignment.toString(),r));}
        var duplicate=post(scan());duplicate.addHeader("Idempotency-Key",UUID.randomUUID().toString());status(400,()->http().opsScan(site.toString(),assignment.toString(),duplicate));verifyNoInteractions(commands,release);
    }
    @Test void readPathsUseSeparateOriginalAudiencesAndRejectBodiesOrQueryAuthority(){
        when(release.opsDetail(any(),eq(site),eq(assignment),any())).thenAnswer(call->{var access=call.<StationDeliveryRelease.OpsAccess>getArgument(0);assertEquals(opsContext.actor().accountId(),access.accountId());var view=mock(StationDeliveryRelease.View.class);when(view.workspace()).thenReturn(workspace(StationDeliveryRelease.Side.OPS));return call.<Function<StationDeliveryRelease.View,StationDeliveryRelease.Workspace>>getArgument(3).apply(view);});
        when(release.courierDetail(any(),eq(assignment),any())).thenAnswer(call->{var access=call.<StationDeliveryRelease.CourierAccess>getArgument(0);assertEquals(courierContext.actor().accountId(),access.accountId());var view=mock(StationDeliveryRelease.View.class);when(view.workspace()).thenReturn(workspace(StationDeliveryRelease.Side.COURIER));return call.<Function<StationDeliveryRelease.View,StationDeliveryRelease.Workspace>>getArgument(2).apply(view);});
        assertEquals(StationDeliveryRelease.Side.OPS,http().opsDetail(site.toString(),assignment.toString(),new MockHttpServletRequest()).getBody().side());assertEquals(StationDeliveryRelease.Side.COURIER,http().courierDetail(assignment.toString(),new MockHttpServletRequest()).getBody().side());
        var body=new MockHttpServletRequest();body.setContent("{}".getBytes(StandardCharsets.UTF_8));status(400,()->http().courierDetail(assignment.toString(),body));var query=new MockHttpServletRequest();query.addParameter("siteId",site.toString());status(400,()->http().courierDetail(assignment.toString(),query));verifyNoInteractions(commands);
    }
    @Test void deniedAdmissionPrecedesParsingAndUnavailableNeverBecomesSuccessfulEmpty(){
        denied=true;status(401,()->http().opsConfirm("invalid","invalid",post("invalid")));status(401,()->http().courierDetail("invalid",new MockHttpServletRequest()));verifyNoInteractions(commands,release);denied=false;
        for(var code:StationDeliveryRelease.Code.values()){
            doThrow(new StationDeliveryRelease.Failure(code)).when(commands).ops(any(),any(),any(),any());
            int expected=switch(code){case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;case RELEASE_UNAVAILABLE->503;};
            status(expected,()->http().opsConfirm(site.toString(),assignment.toString(),post("{\"loadChecked\":true}")));
        }
    }
}

package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.platform.api.*;
import com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands;
import com.elogistic.backend.workflow.internal.CourierPodInspection;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Wire/phase fixtures, not genuine Identity, database or ClamAV acceptance. */
class CourierDeliveryCompletionHttpTests {
    private final UUID assignment=UUID.randomUUID(),parcel=UUID.randomUUID(),shipment=UUID.randomUUID(),pod=UUID.randomUUID(),key=UUID.randomUUID(),operation=UUID.randomUUID();
    private final Object resource=new Object();
    private final CourierAdmission.Context context=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new CourierAdmission.Subject(UUID.randomUUID(),"Synthetic Courier",5));
    private final CourierDeliveryCompletionCommands commands=mock(CourierDeliveryCompletionCommands.class);
    private final CourierPodInspection inspection=mock(CourierPodInspection.class);
    private int admissions,denyAt,meaningful;private boolean live;
    private final CourierAdmission courier=new CourierAdmission(){
        public <T>T execute(String token,UUID request,Function<Context,T> work){
            assertEquals("native",token);assertEquals(context.requestId(),request);assertFalse(live);admissions++;
            if(admissions==denyAt)throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            live=true;try{return work.apply(context);}finally{live=false;}
        }
        public void requireCurrent(Context c){if(!live||c!=context)throw new IllegalStateException("EXPIRED_NATIVE");}
        public void requireCurrent(Context c,Object actual){requireCurrent(c);assertSame(resource,actual);}
        public void meaningfulAction(Context c){requireCurrent(c);meaningful++;}
    };
    private CourierDeliveryCompletionHttp http(){return new CourierDeliveryCompletionHttp(courier,()->new StaffRequestContext.Request(context.requestId(),"native"),commands,inspection,new MockEnvironment().withProperty("shipping.pilot.environment","TEST"));}
    private CourierDeliveryCompletions.Reference reference(){return new CourierDeliveryCompletions.Reference(assignment,3);}
    private StationParcelReads.Binding binding(){return new StationParcelReads.Binding(parcel,shipment);}
    private CourierDeliveryCompletions.NativeDetail detail(){return new CourierDeliveryCompletions.NativeDetail(assignment,3,parcel,shipment,1,TerminalDeliveryFacts.State.NONE,null,null);}
    private CourierDeliveryCompletions.Receipt receipt(UUID target,long version){return new CourierDeliveryCompletions.Receipt(operation,target,version,false,Instant.parse("2026-12-06T12:00:00Z"));}
    private MockHttpServletRequest request(String body){var r=new MockHttpServletRequest();r.setContentType("application/json");r.addHeader("Idempotency-Key",key.toString());r.addHeader("If-Match","\"1\"");r.setContent(body.getBytes(StandardCharsets.UTF_8));return r;}
    private MockHttpServletRequest upload(){var r=request("synthetic bytes");r.setContentType("image/png");return r;}
    private String reserve(){return "{\"shipmentId\":\""+shipment+"\",\"assignmentVersion\":3,\"mime\":\"image/png\",\"bytes\":8,\"sha256\":\""+"a".repeat(64)+"\"}";}
    private String complete(){return "{\"shipmentId\":\""+shipment+"\",\"assignmentVersion\":3,\"podId\":\""+pod+"\",\"delivered\":true}";}
    private static void status(int expected,Runnable work){assertEquals(expected,assertThrows(CustomerProfileHttp.HttpProblem.class,work::run).status);}
    private void access(CourierDeliveryCompletionCommands.Access a){assertTrue(live);assertEquals(context.actor().accountId(),a.accountId());assertEquals(context.sessionId(),a.sessionId());assertEquals(5,a.securityVersion());assertEquals(context.requestId(),a.requestId());assertEquals("TEST",a.environment());a.requireCurrent(resource);}
    @Test void destinationIsExplicitBoundNoStoreAndRejectsMixedOrRepeatedSelectors() {
        var destination = new CourierDeliveryCompletionCommands.Destination(detail(),
            new CourierDeliveryCompletions.DeliveryAddress("Test line", "Test locality", "Test area"));
        when(commands.destination(any(), eq(reference()), eq(binding()))).thenAnswer(c -> {
            access(c.getArgument(0));
            return destination;
        });
        var r = new MockHttpServletRequest();
        r.addParameter("shipmentId", shipment.toString());
        r.addParameter("assignmentVersion", "3");
        r.addParameter("view", "destination");
        var result = http().detail(assignment.toString(), parcel.toString(), r);
        assertEquals(destination, result.getBody());
        assertEquals("no-store", result.getHeaders().getFirst("Cache-Control"));
        assertEquals(0, meaningful);
        r.addParameter("view", "destination");
        status(400, () -> http().detail(assignment.toString(), parcel.toString(), r));
        r.setParameter("view", "profile");
        status(400, () -> http().detail(assignment.toString(), parcel.toString(), r));
        r.setParameter("view", "destination");
        r.addParameter("siteId", UUID.randomUUID().toString());
        status(400, () -> http().detail(assignment.toString(), parcel.toString(), r));
        verify(commands, times(1)).destination(any(), any(), any());
        verifyNoMoreInteractions(commands);
    }
    @Test void getUsesExactTwoQueriesCurrentNativeBindingAndClosedPublicDetail(){
        var escaped=new ArrayList<CourierDeliveryCompletionCommands.Access>();
        when(commands.detail(any(),eq(reference()),eq(binding()))).thenAnswer(c->{var a=c.<CourierDeliveryCompletionCommands.Access>getArgument(0);access(a);escaped.add(a);return detail();});
        var r=new MockHttpServletRequest();r.addParameter("shipmentId",shipment.toString());r.addParameter("assignmentVersion","3");
        var result=http().detail(assignment.toString(),parcel.toString(),r);assertEquals(detail(),result.getBody());assertEquals("no-store",result.getHeaders().getFirst("Cache-Control"));assertEquals("\"1\"",result.getHeaders().getETag());assertEquals(0,meaningful);assertThrows(IllegalStateException.class,()->escaped.getFirst().accountId());
        for(String extra:List.of("actorId","siteId","podId")){var bad=new MockHttpServletRequest();bad.addParameter("shipmentId",shipment.toString());bad.addParameter("assignmentVersion","3");bad.addParameter(extra,pod.toString());status(400,()->http().detail(assignment.toString(),parcel.toString(),bad));}
        r.addParameter("shipmentId",shipment.toString());status(400,()->http().detail(assignment.toString(),parcel.toString(),r));
    }
    @Test void reserveAndDeliveredUseExactOriginalKeyVersionAndServerReceipts(){
        when(commands.reserve(any(),eq(reference()),eq(binding()),eq(1L),eq(key),any())).thenAnswer(c->{access(c.getArgument(0));assertEquals(new CourierDeliveryCompletions.Content("image/png",8,"a".repeat(64)),c.getArgument(5));return new CourierDeliveryCompletions.NativeReservation(pod,Instant.parse("2026-12-06T12:05:00Z"),receipt(pod,1));});
        var reserved=http().reserve(assignment.toString(),parcel.toString(),request(reserve()));assertEquals(pod,reserved.getBody().podId());assertNotEquals(key,reserved.getBody().receipt().operationId());
        var delivered=new CourierDeliveryCompletions.NativeDetail(assignment,3,parcel,shipment,2,TerminalDeliveryFacts.State.DELIVERED,pod,Instant.parse("2026-12-06T12:01:00Z"));
        when(commands.complete(any(),eq(reference()),eq(binding()),eq(1L),eq(key),eq(pod),eq(true))).thenAnswer(c->{access(c.getArgument(0));return new CourierDeliveryCompletions.NativeCompletion(delivered,receipt(parcel,2));});
        var result=http().complete(assignment.toString(),parcel.toString(),request(complete()));assertEquals("\"2\"",result.getHeaders().getETag());assertEquals(delivered,result.getBody().detail());assertEquals(2,meaningful);verifyNoInteractions(inspection);
    }
    @Test void uploadClosesDiscoveryAndPermitTransactionsBeforeInspectionAndReauthorizesAcceptance(){
        var original=new CourierDeliveryCompletions.ReservationBinding(reference(),binding(),pod,1);var permit=mock(CourierDeliveryCompletions.UploadPermit.class);var inspected=mock(CourierDeliveryCompletions.InspectedPod.class);
        when(commands.reservationBinding(any(),eq(assignment),eq(parcel),eq(pod))).thenAnswer(c->{access(c.getArgument(0));assertEquals(1,admissions);return original;});
        when(commands.uploadPermit(any(),same(original),eq(1L))).thenAnswer(c->{access(c.getArgument(0));assertEquals(2,admissions);return permit;});
        when(permit.expectedContent()).thenAnswer(c->{assertFalse(live);return new CourierDeliveryCompletions.Content("image/png",8,"a".repeat(64));});
        when(inspection.inspect(same(permit),any())).thenAnswer(c->{assertFalse(live);assertEquals(2,admissions);assertEquals("synthetic bytes",new String(c.<java.io.InputStream>getArgument(1).readAllBytes(),StandardCharsets.UTF_8));return inspected;});
        when(commands.accept(any(),same(original),eq(1L),eq(key),same(permit),same(inspected))).thenAnswer(c->{access(c.getArgument(0));assertEquals(3,admissions);return new CourierDeliveryCompletions.NativeAcceptedPod(pod,1,receipt(pod,1).recordedAt(),receipt(pod,1));});
        var result=http().upload(assignment.toString(),parcel.toString(),pod.toString(),upload());assertEquals(pod,result.getBody().podId());assertEquals(1,meaningful);assertEquals("\"1\"",result.getHeaders().getETag());assertFalse(live);
    }
    @Test void revocationBetweenEachUploadPhasePreventsIoOrAcceptance(){
        var original=new CourierDeliveryCompletions.ReservationBinding(reference(),binding(),pod,1);var permit=mock(CourierDeliveryCompletions.UploadPermit.class);var inspected=mock(CourierDeliveryCompletions.InspectedPod.class);
        when(commands.reservationBinding(any(),any(),any(),any())).thenReturn(original);when(commands.uploadPermit(any(),any(),anyLong())).thenReturn(permit);when(permit.expectedContent()).thenReturn(new CourierDeliveryCompletions.Content("image/png",8,"a".repeat(64)));when(inspection.inspect(any(),any())).thenReturn(inspected);
        denyAt=2;status(401,()->http().upload(assignment.toString(),parcel.toString(),pod.toString(),upload()));verify(inspection,never()).inspect(any(),any());
        admissions=0;denyAt=3;status(401,()->http().upload(assignment.toString(),parcel.toString(),pod.toString(),upload()));verify(commands,never()).accept(any(),any(),anyLong(),any(),any(),any());assertEquals(0,meaningful);
    }
    @Test void malformedDuplicateTrailingForgedOrOversizedJsonNeverReachesWriter(){
        for(String bad:List.of(reserve().replace("\"bytes\":8","\"bytes\":8.0"),reserve().replace("\"bytes\":8","\"bytes\":5242881"),reserve().replace("\"assignmentVersion\":3","\"assignmentVersion\":9007199254740992"),reserve().replace("\"mime\":","\"mime\":null,\"mime\":"),reserve()+" {}",reserve().replace("\"shipmentId\"","\"actorId\"")," ".repeat(65537)))status(400,()->http().reserve(assignment.toString(),parcel.toString(),request(bad)));
        for(String bad:List.of(complete().replace("true","false"),complete().replace("true","\"true\""),complete().replace("\"podId\"","\"serverObjectId\"")))status(400,()->http().complete(assignment.toString(),parcel.toString(),request(bad)));
        verifyNoInteractions(commands,inspection);
    }
    @Test void ambiguousHeadersQueriesAndInvalidPreconditionsAreRejectedWithinAdmission(){
        var noKey=request(reserve());noKey.removeHeader("Idempotency-Key");status(400,()->http().reserve(assignment.toString(),parcel.toString(),noKey));
        var noVersion=request(reserve());noVersion.removeHeader("If-Match");status(428,()->http().reserve(assignment.toString(),parcel.toString(),noVersion));
        for(String version:List.of("1","W/\"1\"","\"0\"","*","\"9007199254740992\"")){var r=request(reserve());r.removeHeader("If-Match");r.addHeader("If-Match",version);status(400,()->http().reserve(assignment.toString(),parcel.toString(),r));}
        var duplicate=request(reserve());duplicate.addHeader("Idempotency-Key",UUID.randomUUID().toString());status(400,()->http().reserve(assignment.toString(),parcel.toString(),duplicate));
        var query=upload();query.addParameter("shipmentId",shipment.toString());status(400,()->http().upload(assignment.toString(),parcel.toString(),pod.toString(),query));verifyNoInteractions(commands,inspection);
    }
    @Test void deniedAdmissionPrecedesParsingAndEveryOwningFailureRemainsFinite(){
        denyAt=1;status(401,()->http().reserve("bad","bad",request("bad")));verifyNoInteractions(commands,inspection);denyAt=0;
        for(var code:CourierDeliveryCompletions.Code.values()){
            doThrow(new CourierDeliveryCompletions.Failure(code)).when(commands).reserve(any(),any(),any(),anyLong(),any(),any());
            int expected=switch(code){case SOURCE_UNAVAILABLE->503;case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;};status(expected,()->http().reserve(assignment.toString(),parcel.toString(),request(reserve())));
        }
    }
    @Test void platformRejectionOrUnavailabilityCannotAcceptPhotoOrCreateDelivery(){
        var original=new CourierDeliveryCompletions.ReservationBinding(reference(),binding(),pod,1);var permit=mock(CourierDeliveryCompletions.UploadPermit.class);
        when(commands.reservationBinding(any(),any(),any(),any())).thenReturn(original);when(commands.uploadPermit(any(),any(),anyLong())).thenReturn(permit);when(permit.expectedContent()).thenReturn(new CourierDeliveryCompletions.Content("image/png",8,"a".repeat(64)));
        doThrow(new PrivateEvidenceScreening.Rejected()).when(inspection).inspect(any(),any());status(422,()->http().upload(assignment.toString(),parcel.toString(),pod.toString(),upload()));
        doThrow(new PrivateEvidenceStore.Unavailable()).when(inspection).inspect(any(),any());status(503,()->http().upload(assignment.toString(),parcel.toString(),pod.toString(),upload()));verify(commands,never()).accept(any(),any(),anyLong(),any(),any(),any());verify(commands,never()).complete(any(),any(),any(),anyLong(),any(),any(),anyBoolean());assertEquals(0,meaningful);
    }
}

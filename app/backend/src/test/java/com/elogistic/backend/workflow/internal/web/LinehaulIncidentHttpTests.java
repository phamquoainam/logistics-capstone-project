package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulIncidentWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Wire/admission fixtures, not genuine Driver/SQL/HTTPS or app acceptance. */
class LinehaulIncidentHttpTests {
    private final UUID site=UUID.randomUUID(),trip=UUID.randomUUID(),key=UUID.randomUUID(),assignment=UUID.randomUUID(),report=UUID.randomUUID();
    private final LinehaulIncidentWorkflow flow=mock(LinehaulIncidentWorkflow.class);
    private final OperationalStaffAdmission.Context oc=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic Ops",3));
    private final CourierAdmission.Context cc=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new CourierAdmission.Subject(UUID.randomUUID(),"Synthetic Driver",4));
    private final OperationalStaffAdmission ops=new OperationalStaffAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("ops-test",token);assertEquals(oc.requestId(),request);return work.apply(oc);}};
    private final CourierAdmission courier=new CourierAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("courier-test",token);assertEquals(cc.requestId(),request);return work.apply(cc);}};
    private LinehaulIncidentHttp http(){return new LinehaulIncidentHttp(ops,()->new StaffRequestContext.Request(oc.requestId(),"ops-test"),courier,()->new StaffRequestContext.Request(cc.requestId(),"courier-test"),flow);}
    private MockHttpServletRequest request(String json){var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.setContent(json.getBytes(StandardCharsets.UTF_8));r.addHeader("Idempotency-Key",key.toString());r.addHeader("If-Match","\"i2\"");return r;}
    private String body(){return "{\"assignmentId\":\""+assignment+"\",\"assignmentVersion\":1,\"type\":\"INCIDENT\",\"reason\":\"Explicit Driver declaration\"}";}
    private LinehaulIncidentReports.Result result(boolean replayed){
        var evidence=new LinehaulIncidentReports.Evidence(UUID.randomUUID(),1,UUID.randomUUID(),"ASSIGNED",null,null,null);
        var value=new LinehaulIncidentReports.Report("LINEHAUL_INCIDENT_REPORT_1",report,trip,2,assignment,1,1,LinehaulIncidentReports.Type.INCIDENT,"Explicit Driver declaration",LinehaulIncidentReports.DeclarationKind.DRIVER_REPORTED,cc.actor().accountId(),Instant.now(),evidence,LinehaulIncidentReports.HandlingPolicyStatus.NOT_CONFIGURED);
        return new LinehaulIncidentReports.Result(value,new LinehaulPlanning.Receipt(UUID.randomUUID(),report,"LINEHAUL_INCIDENT_REPORT",1,"COMMITTED",replayed));
    }
    @Test void newReportRequiresOriginalKeyCurrentVersionAndExactlyFourBodyFields(){
        var missing=request(body());missing.removeHeader("If-Match");status(428,()->http().report(trip.toString(),missing));
        var noKey=request(body());noKey.removeHeader("Idempotency-Key");status(400,()->http().report(trip.toString(),noKey));
        for(String field:List.of("actorId","reportedAt","evidence","photoUri","tripId","expectedVersion","handlingPolicyStatus"))status(400,()->http().report(trip.toString(),request(body().replace("}",",\""+field+"\":null}"))));
        for(String json:List.of(body().replace("\"INCIDENT\"","\"DELIVERED\""),body().replace("\"assignmentVersion\":1","\"assignmentVersion\":0"),body().replace("\"assignmentVersion\":1","\"assignmentVersion\":1.5"),body().replace("\"type\":\"INCIDENT\"","\"type\":\"INCIDENT\",\"type\":\"INCIDENT\""),body()+" {}"))status(400,()->http().report(trip.toString(),request(json)));
        var duplicate=request(body());duplicate.addHeader("Idempotency-Key",UUID.randomUUID().toString());status(400,()->http().report(trip.toString(),duplicate));verifyNoInteractions(flow);
    }
    @Test void nativeCommandAndRecoveryBindDriverAssignmentVersionAndOriginalKey(){
        var command=new LinehaulIncidentReports.Command(trip,2,assignment,1,LinehaulIncidentReports.Type.INCIDENT,"Explicit Driver declaration");
        when(flow.report(cc,key,command)).thenReturn(result(false));var fresh=assertDoesNotThrow(()->http().report(trip.toString(),request(body())));assertEquals(201,fresh.getStatusCode().value());assertNotEquals(key,fresh.getBody().receipt().operationId());
        when(flow.report(cc,key,command)).thenReturn(result(true));assertEquals(200,assertDoesNotThrow(()->http().report(trip.toString(),request(body()))).getStatusCode().value());
        when(flow.recover(cc,key)).thenReturn(result(true));assertTrue(http().recover(key.toString(),new MockHttpServletRequest()).receipt().replayed());
        verify(flow,times(2)).report(cc,key,command);verify(flow).recover(cc,key);
    }
    @Test void historyAndInboxRejectUnboundedOrAuthorityFiltersAndBindSeparateOpsContext(){
        for(String field:List.of("actorId","driverId","environment","state","scope")){var r=new MockHttpServletRequest();r.addParameter(field,"x");status(400,()->http().courierHistory(trip.toString(),r));status(400,()->http().opsHistory(site.toString(),r));}
        for(String value:List.of("0","-1","01","9007199254740992","1.5")){var r=new MockHttpServletRequest();r.addParameter("afterSequence",value);status(400,()->http().courierHistory(trip.toString(),r));}
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("limit","1","2");status(400,()->http().opsHistory(site.toString(),duplicate));
        when(flow.courierHistory(cc,trip,null,25)).thenReturn(new LinehaulIncidentReports.History("LINEHAUL_INCIDENT_HISTORY_1",trip,List.of(),0,null));assertEquals(0,http().courierHistory(trip.toString(),new MockHttpServletRequest()).total());
        when(flow.opsHistory(oc,site,null,null,25)).thenReturn(new LinehaulIncidentReports.Inbox("LINEHAUL_INCIDENT_INBOX_1",site,List.of(),0,null));assertEquals(site,http().opsHistory(site.toString(),new MockHttpServletRequest()).siteId());
        var value=result(false).report();when(flow.opsDetail(oc,site,report)).thenReturn(value);assertEquals(report,http().opsDetail(site.toString(),report.toString(),new MockHttpServletRequest()).reportId());
        verify(flow).courierHistory(cc,trip,null,25);verify(flow).opsHistory(oc,site,null,null,25);verify(flow).opsDetail(oc,site,report);
    }
    @Test void unavailableAndScopeDenialNeverBecomeAnEmptyVerifiedHistory(){
        for(var entry:Map.of(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,503,LinehaulPlanning.Code.AUTHORITY_REQUIRED,403,LinehaulPlanning.Code.RESOURCE_NOT_FOUND,404,LinehaulPlanning.Code.PRECONDITION_STALE,412).entrySet()){
            when(flow.courierHistory(cc,trip,null,25)).thenThrow(new LinehaulPlanning.Failure(entry.getKey()));status(entry.getValue(),()->http().courierHistory(trip.toString(),new MockHttpServletRequest()));reset(flow);
        }
    }
    @Test void reportContextHasAnExplicitClosedViewAndNeverConvertsDenialToEmpty(){
        for(String invalid:List.of("", "TRANSPORT_1", "INCIDENT_CONTEXT_2")){
            var r=new MockHttpServletRequest();r.addParameter("view",invalid);status(400,()->http().courierContexts(r));
        }
        status(400,()->http().courierContexts(new MockHttpServletRequest()));
        for(String field:List.of("actorId","driverId","tripId","environment","scope")){
            var r=new MockHttpServletRequest();r.addParameter("view","INCIDENT_CONTEXT_1");r.addParameter(field,"x");status(400,()->http().courierContexts(r));
        }
        var duplicated=new MockHttpServletRequest();duplicated.addParameter("view","INCIDENT_CONTEXT_1","INCIDENT_CONTEXT_1");status(400,()->http().courierContexts(duplicated));
        var r=new MockHttpServletRequest();r.addParameter("view","INCIDENT_CONTEXT_1");r.addParameter("limit","1");
        var empty=new LinehaulIncidentReports.ContextPage("LINEHAUL_INCIDENT_CONTEXT_PAGE_1","AVAILABLE",List.of(),null);
        when(flow.courierContexts(cc,null,1)).thenReturn(empty);assertEquals(empty,http().courierContexts(r));
        for(var entry:Map.of(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,503,LinehaulPlanning.Code.AUTHORITY_REQUIRED,403).entrySet()){
            when(flow.courierContexts(cc,null,1)).thenThrow(new LinehaulPlanning.Failure(entry.getKey()));status(entry.getValue(),()->http().courierContexts(r));reset(flow);
        }
    }
    private static void status(int expected,org.junit.jupiter.api.function.Executable action){var error=assertThrows(CustomerProfileHttp.HttpProblem.class,action);assertEquals(expected,error.status);}
}

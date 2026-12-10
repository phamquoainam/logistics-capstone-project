package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulIncidentHandlingWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Closed HTTP/admission fixtures; actual domain/authority semantics are tested on PG18. */
class LinehaulIncidentHandlingHttpTests {
    private final UUID site=UUID.randomUUID(),trip=UUID.randomUUID(),key=UUID.randomUUID(),assignment=UUID.randomUUID(),report=UUID.randomUUID(),caseId=UUID.randomUUID();
    private final LinehaulIncidentHandlingWorkflow flow=mock(LinehaulIncidentHandlingWorkflow.class);
    private final OperationalStaffAdmission.Context oc=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic Ops",3));
    private final CourierAdmission.Context cc=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new CourierAdmission.Subject(UUID.randomUUID(),"Synthetic Driver",4));
    private final OperationalStaffAdmission ops=new OperationalStaffAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("ops-test",token);assertEquals(oc.requestId(),request);return work.apply(oc);}};
    private final CourierAdmission courier=new CourierAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("courier-test",token);assertEquals(cc.requestId(),request);return work.apply(cc);}};
    private LinehaulIncidentHandlingHttp http(){return new LinehaulIncidentHandlingHttp(ops,()->new StaffRequestContext.Request(oc.requestId(),"ops-test"),courier,()->new StaffRequestContext.Request(cc.requestId(),"courier-test"),flow);}
    private MockHttpServletRequest request(String json,boolean v2){var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.setContent(json.getBytes(StandardCharsets.UTF_8));r.addHeader("Idempotency-Key",key.toString());r.addHeader("If-Match","\"i2\"");if(v2)r.addParameter("view","INCIDENT_HANDLING_2");return r;}
    private String body(){return "{\"assignmentId\":\""+assignment+"\",\"assignmentVersion\":1,\"type\":\"INCIDENT\",\"reason\":\"Explicit Driver declaration\"}";}
    private LinehaulIncidentHandling.Result result(boolean replayed){
        Instant now=Instant.parse("2026-12-09T00:00:00Z");var evidence=new LinehaulIncidentReports.Evidence(UUID.randomUUID(),1,UUID.randomUUID(),"ASSIGNED",null,null,null);
        var at=new LinehaulIncidentHandling.AtReport(caseId,1,LinehaulIncidentHandling.Profile.CUR06_LOCAL_V1,now.plusSeconds(900),now.plusSeconds(7200),site);
        var value=new LinehaulIncidentHandling.Report("LINEHAUL_INCIDENT_REPORT_2",report,trip,2,assignment,1,1,LinehaulIncidentReports.Type.INCIDENT,"Explicit Driver declaration",LinehaulIncidentReports.DeclarationKind.DRIVER_REPORTED,cc.actor().accountId(),now,evidence,LinehaulIncidentHandling.PolicyStatus.CONFIGURED,at);
        return new LinehaulIncidentHandling.Result(value,new LinehaulPlanning.Receipt(UUID.randomUUID(),report,"LINEHAUL_INCIDENT_REPORT",1,"COMMITTED",replayed));
    }
    @Test void explicitV2KeepsExactlyFourDriverFieldsAndOriginalOperation(){
        status(400,()->http().report(trip.toString(),request(body(),false)));
        for(String field:List.of("policyVersion","reportedAt","handlingAtReport","actorId","requestId","protocol"))status(400,()->http().report(trip.toString(),request(body().replace("}",",\""+field+"\":null}"),true)));
        var duplicate=request(body(),true);duplicate.addParameter("view","INCIDENT_HANDLING_2");status(400,()->http().report(trip.toString(),duplicate));verifyNoInteractions(flow);
        var command=new LinehaulIncidentReports.Command(trip,2,assignment,1,LinehaulIncidentReports.Type.INCIDENT,"Explicit Driver declaration");
        when(flow.report(cc,key,command)).thenReturn(result(false));assertEquals(201,assertDoesNotThrow(()->http().report(trip.toString(),request(body(),true))).getStatusCode().value());
        when(flow.report(cc,key,command)).thenReturn(result(true));assertEquals(200,assertDoesNotThrow(()->http().report(trip.toString(),request(body(),true))).getStatusCode().value());
        verify(flow,times(2)).report(cc,key,command);
    }
    @Test void handlingMutationCannotAcceptActorPolicyDeadlineOrUnboundedState(){
        String valid="{\"action\":\"ACKNOWLEDGE\",\"reason\":\"Actual acknowledgement\"}";
        for(String field:List.of("actorId","siteId","queueSiteId","policyVersion","deadline","expectedVersion","requestId"))status(400,()->http().command(site.toString(),report.toString(),request(valid.replace("}",",\""+field+"\":null}"),false)));
        status(400,()->http().command(site.toString(),report.toString(),request(valid.replace("ACKNOWLEDGE","REPORTED"),false)));
        var missing=request(valid,false);missing.removeHeader("If-Match");status(428,()->http().command(site.toString(),report.toString(),missing));
        var nil=request(valid,false);nil.removeHeader("Idempotency-Key");status(400,()->http().command(site.toString(),report.toString(),nil));
        var overflow=request(valid,false);overflow.removeHeader("If-Match");overflow.addHeader("If-Match","\"i9007199254740991\"");status(400,()->http().command(site.toString(),report.toString(),overflow));verifyNoInteractions(flow);
    }
    @Test void ownStatusIsExplicitAndCannotSelectForeignActorOrOpsNotes(){
        status(400,()->http().ownStatus(trip.toString(),report.toString(),new MockHttpServletRequest()));
        for(String field:List.of("actorId","siteId","includeNotes","environment")){var r=new MockHttpServletRequest();r.addParameter("view","INCIDENT_HANDLING_2");r.addParameter(field,"x");status(400,()->http().ownStatus(trip.toString(),report.toString(),r));}
        for(String value:List.of("0","-1","01","9007199254740992","1.5")){var r=new MockHttpServletRequest();r.addParameter("afterVersion",value);status(400,()->http().history(site.toString(),report.toString(),r));}verifyNoInteractions(flow);
    }
    @Test void sourceOrAuthorityFailureCannotBecomeEmptyInboxOrAnAcknowledgement(){
        for(var e:Map.of(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,503,LinehaulPlanning.Code.AUTHORITY_REQUIRED,403,LinehaulPlanning.Code.RESOURCE_NOT_FOUND,404,LinehaulPlanning.Code.PRECONDITION_STALE,412).entrySet()){
            when(flow.inbox(oc,site,null,25)).thenThrow(new LinehaulPlanning.Failure(e.getKey()));status(e.getValue(),()->http().inbox(site.toString(),new MockHttpServletRequest()));reset(flow);
        }
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("limit","1","2");status(400,()->http().inbox(site.toString(),duplicate));
    }
    @Test void springViewSelectorCoexistsWithStrictLegacyMapping()throws Exception{
        var oldFlow=mock(com.elogistic.backend.workflow.internal.LinehaulIncidentWorkflow.class);
        var old=new LinehaulIncidentHttp(ops,()->new StaffRequestContext.Request(oc.requestId(),"ops-test"),courier,()->new StaffRequestContext.Request(cc.requestId(),"courier-test"),oldFlow);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(old,http()).build();
        when(oldFlow.courierHistory(cc,trip,null,25)).thenReturn(new LinehaulIncidentReports.History("LINEHAUL_INCIDENT_HISTORY_1",trip,List.of(),0,null));
        when(flow.courierHistory(cc,trip,null,25)).thenReturn(new LinehaulIncidentHandling.History("LINEHAUL_INCIDENT_HISTORY_2",trip,List.of(),0,null));
        String path="/api/v1/courier/trips/"+trip+"/incidents";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.handler().handlerType(LinehaulIncidentHttp.class));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).param("view","INCIDENT_HANDLING_2"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.handler().handlerType(LinehaulIncidentHandlingHttp.class));
        verify(oldFlow).courierHistory(cc,trip,null,25);verify(flow).courierHistory(cc,trip,null,25);
    }
    private static void status(int expected,org.junit.jupiter.api.function.Executable action){var error=assertThrows(CustomerProfileHttp.HttpProblem.class,action);assertEquals(expected,error.status);}
}

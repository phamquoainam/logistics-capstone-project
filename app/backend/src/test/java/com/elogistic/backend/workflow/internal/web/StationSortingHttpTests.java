package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.StationSorting;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.StationSortingWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** HTTP contract only; issued physical authority is covered by PG/native runtime. */
class StationSortingHttpTests {
    private final UUID site=UUID.randomUUID(),parcel=UUID.randomUUID(),destination=UUID.randomUUID(),link=UUID.randomUUID(),key=UUID.randomUUID();
    private final StationSortingWorkflow workflow=mock(StationSortingWorkflow.class);
    private final OperationalStaffAdmission.Context context=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic OPS",5));
    private final OperationalStaffAdmission admission=new OperationalStaffAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("scoped-http-test",token);assertEquals(context.requestId(),request);return work.apply(context);}};
    private final StaffRequestContext requests=mock(StaffRequestContext.class);
    private StationSortingHttp http;
    @BeforeEach void setup(){when(requests.current()).thenReturn(new StaffRequestContext.Request(context.requestId(),"scoped-http-test"));http=new StationSortingHttp(admission,requests,workflow);}
    private String body(){return "{\"parcelId\":\""+parcel+"\",\"handlingVersion\":1,\"route\":{\"destinationSiteId\":\""+destination+"\",\"destinationSiteVersion\":1,\"originSiteVersion\":1,\"linkId\":\""+link+"\",\"linkVersion\":1},\"reason\":null}";}
    private MockHttpServletRequest command(String body){var request=new MockHttpServletRequest();request.setContentType("application/json");request.setContent(body.getBytes(StandardCharsets.UTF_8));request.addHeader("Idempotency-Key",key.toString());request.addHeader("If-Match","\"i0\"");return request;}
    @Test void closedQueriesRejectUnsupportedDuplicateAndInvalidPagination(){
        for(String field:List.of("actorId","sortState","manifestId","route")){var request=new MockHttpServletRequest();request.addParameter(field,"x");assertStatus(400,()->http.list(site.toString(),request));}
        for(String limit:List.of("0","51","01","-1","1.5","99999999999999999999")){var request=new MockHttpServletRequest();request.addParameter("limit",limit);assertStatus(400,()->http.list(site.toString(),request));}
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("limit","1","2");assertStatus(400,()->http.list(site.toString(),duplicate));
        var barcode=new MockHttpServletRequest();barcode.addParameter("barcode","foreign-value");assertStatus(400,()->http.list(site.toString(),barcode));verifyNoInteractions(workflow);
        for(String view:List.of("","LEG_1","leg_2","CURRENT")){var r=new MockHttpServletRequest();r.addParameter("view",view);assertStatus(400,()->http.detailLeg(site.toString(),parcel.toString(),r));}
        var views=new MockHttpServletRequest();views.addParameter("view","LEG_2","LEG_2");assertStatus(400,()->http.listLeg(site.toString(),views));verifyNoInteractions(workflow);
    }
    @Test void getBodiesAndForeignDetailQueriesAreRejected(){
        var body=new MockHttpServletRequest();body.setContent(new byte[]{1});assertStatus(400,()->http.list(site.toString(),body));
        var transfer=new MockHttpServletRequest();transfer.addHeader("Transfer-Encoding","chunked");assertStatus(400,()->http.detail(site.toString(),parcel.toString(),transfer));
        var query=new MockHttpServletRequest();query.addParameter("actorId",context.actor().accountId().toString());assertStatus(400,()->http.recover(site.toString(),key.toString(),query));verifyNoInteractions(workflow);
    }
    @Test void originalKeyAndConditionalVersionAreRequiredAndCanonical(){
        var missing=command(body());missing.removeHeader("If-Match");assertStatus(428,()->http.confirm(site.toString(),missing));
        for(String value:List.of("*","i0","\"i01\"","\"i-1\"","\"i9223372036854775808\"")){var request=command(body());request.removeHeader("If-Match");request.addHeader("If-Match",value);assertStatus(400,()->http.confirm(site.toString(),request));}
        var duplicate=command(body());duplicate.addHeader("Idempotency-Key",UUID.randomUUID().toString());assertStatus(400,()->http.confirm(site.toString(),duplicate));
        var zero=command(body());zero.removeHeader("Idempotency-Key");zero.addHeader("Idempotency-Key",new UUID(0,0).toString());assertStatus(400,()->http.confirm(site.toString(),zero));verifyNoInteractions(workflow);
    }
    @Test void closedBoundedJsonRejectsFactsTamperingAndDuplicateFields(){
        for(String json:List.of(body().replace("\"handlingVersion\":1","\"handlingVersion\":1,\"actorId\":\""+context.actor().accountId()+"\""),body().replace("\"handlingVersion\":1","\"handlingVersion\":1,\"handlingVersion\":1"),body().replace("\"handlingVersion\":1","\"handlingVersion\":1.5"),body().replace("\"linkVersion\":1","\"linkVersion\":1,\"serviceCode\":\"ROAD_STANDARD\""),body()+" {}"," ".repeat(16385))){var request=command(json);assertStatus(400,()->http.confirm(site.toString(),request));}
        var encoded=command(body());encoded.addHeader("Content-Encoding","gzip");assertStatus(400,()->http.confirm(site.toString(),encoded));verifyNoInteractions(workflow);
    }
    @Test void exactNativeContextKeyAndExpectedVersionReachWorkflowAndReplayReturns200(){
        var expected=new StationSorting.Command(parcel,1,new StationSorting.RouteReference(destination,link,1,1,1),0,null);
        var decision=new StationSorting.Decision(UUID.randomUUID(),parcel,UUID.randomUUID(),site,1,1,"BOOKED-DATASET","STATION-A",null,context.actor().accountId(),Instant.now(),null,"LOCAL_TEST");
        var receipt=new StationSorting.Receipt(key,decision.id(),1,"COMMITTED",false);var result=new StationSorting.Result(decision,receipt);
        when(workflow.confirm(context,site,key,expected)).thenReturn(result);
        var response=assertDoesNotThrow(()->http.confirm(site.toString(),command(body())));assertEquals(201,response.getStatusCode().value());assertEquals("\"i1\"",response.getHeaders().getETag());assertSame(result,response.getBody());
        when(workflow.confirm(context,site,key,expected)).thenReturn(new StationSorting.Result(decision,new StationSorting.Receipt(key,decision.id(),1,"COMMITTED",true)));
        assertEquals(200,assertDoesNotThrow(()->http.confirm(site.toString(),command(body()))).getStatusCode().value());verify(workflow,times(2)).confirm(context,site,key,expected);
        var leg=command(body());leg.addParameter("view","LEG_2");when(workflow.confirmLeg(context,site,key,expected)).thenReturn(result);
        assertSame(result,assertDoesNotThrow(()->http.confirm(site.toString(),leg)).getBody());verify(workflow).confirmLeg(context,site,key,expected);
        var tampered=command(body());tampered.addParameter("view","LEG_2");tampered.addParameter("actorId",context.actor().accountId().toString());assertStatus(400,()->http.confirm(site.toString(),tampered));
        var empty=new StationSortingWorkflow.LegPage(site,List.of(),0,null);var read=new MockHttpServletRequest();read.addParameter("view","LEG_2");when(workflow.listLeg(context,site,null,null,25)).thenReturn(empty);
        assertSame(empty,http.listLeg(site.toString(),read));verify(workflow).listLeg(context,site,null,null,25);
        doThrow(new StationSorting.Failure(StationSorting.Code.SORTING_UNAVAILABLE)).when(workflow).detailLeg(context,site,parcel);assertStatus(503,()->http.detailLeg(site.toString(),parcel.toString(),read));
    }
    @Test void recoveryAndHistoryKeepExactScopeAndClosedCursor(){
        when(workflow.recover(context,site,key)).thenThrow(new StationSorting.Failure(StationSorting.Code.RESOURCE_NOT_FOUND));assertStatus(404,()->http.recover(site.toString(),key.toString(),new MockHttpServletRequest()));verify(workflow).recover(context,site,key);
        var request=new MockHttpServletRequest();request.addParameter("beforeVersion","3");request.addParameter("limit","2");var history=new StationSorting.History(List.of(),null);when(workflow.history(context,site,parcel,3L,2)).thenReturn(history);
        assertSame(history,http.history(site.toString(),parcel.toString(),request));
        var invalid=new MockHttpServletRequest();invalid.addParameter("beforeVersion","0");assertStatus(400,()->http.history(site.toString(),parcel.toString(),invalid));
    }
    @Test void ownerFailuresKeepConflictScopeAndUnavailableDistinct(){
        var statuses=Map.of(StationSorting.Code.AUTHORITY_REQUIRED,403,StationSorting.Code.SESSION_INVALID,401,StationSorting.Code.RESOURCE_NOT_FOUND,404,StationSorting.Code.PRECONDITION_STALE,412,StationSorting.Code.ROUTE_STALE,412,StationSorting.Code.IDEMPOTENCY_CONFLICT,409,StationSorting.Code.STATE_CONFLICT,409,StationSorting.Code.ROUTE_UNAVAILABLE,503,StationSorting.Code.SORTING_UNAVAILABLE,503);
        for(var entry:statuses.entrySet()){doThrow(new StationSorting.Failure(entry.getKey())).when(workflow).detail(context,site,parcel);assertStatus(entry.getValue(),()->http.detail(site.toString(),parcel.toString(),new MockHttpServletRequest()));}
        doThrow(new org.springframework.dao.DataIntegrityViolationException("scoped commit",new java.sql.SQLException("ERROR: AUTHORITY_REQUIRED\nprivate context", "42501"))).when(workflow).detail(context,site,parcel);
        assertStatus(403,()->http.detail(site.toString(),parcel.toString(),new MockHttpServletRequest()));
        doThrow(new org.springframework.dao.DataIntegrityViolationException("private context AUTHORITY_REQUIRED",new java.sql.SQLException("ERROR: unrecognized private detail AUTHORITY_REQUIRED", "23514"))).when(workflow).detail(context,site,parcel);
        assertStatus(503,()->http.detail(site.toString(),parcel.toString(),new MockHttpServletRequest()));
    }
    @FunctionalInterface private interface Work{void run()throws Exception;}
    private static void assertStatus(int status,Work work){assertEquals(status,assertThrows(CustomerProfileHttp.HttpProblem.class,work::run).status);}
}

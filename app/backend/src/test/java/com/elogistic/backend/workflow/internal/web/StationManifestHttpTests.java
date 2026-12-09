package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.StationManifestWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Closed HTTP unit contract; real issued grants and SQL effects are tested in PG. */
class StationManifestHttpTests {
    private final UUID site=UUID.randomUUID(),id=UUID.randomUUID(),destination=UUID.randomUUID(),link=UUID.randomUUID(),key=UUID.randomUUID();
    private final UUID parcel=UUID.fromString("10000000-0000-4000-8000-000000000001"),second=UUID.fromString("10000000-0000-4000-8000-000000000002"),decision=UUID.randomUUID(),secondDecision=UUID.randomUUID(),shipment=UUID.randomUUID();
    private final StationManifestWorkflow workflow=mock(StationManifestWorkflow.class);
    private final OperationalStaffAdmission.Context context=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic OPS",5));
    private final OperationalStaffAdmission admission=new OperationalStaffAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> action){assertEquals("scoped-http-test",token);assertEquals(context.requestId(),request);return action.apply(context);}};
    private final StaffRequestContext requests=mock(StaffRequestContext.class);private StationManifestHttp http;
    @BeforeEach void setup(){when(requests.current()).thenReturn(new StaffRequestContext.Request(context.requestId(),"scoped-http-test"));http=new StationManifestHttp(admission,requests,workflow);}
    private StationSorting.RouteReference reference(){return new StationSorting.RouteReference(destination,link,1,1,1);}
    private String route(){return "{\"destinationSiteId\":\""+destination+"\",\"destinationSiteVersion\":1,\"originSiteVersion\":1,\"linkId\":\""+link+"\",\"linkVersion\":1}";}
    private String selection(UUID parcel){return "{\"parcelId\":\""+parcel+"\",\"decisionId\":\""+(parcel.equals(second)?secondDecision:decision)+"\",\"decisionVersion\":2,\"handlingVersion\":1}";}
    private String body(String items){return "{\"route\":"+route()+",\"items\":["+items+"]}";}
    private MockHttpServletRequest command(String json,long version){var request=new MockHttpServletRequest();request.setContentType("application/json");request.setContent(json.getBytes(StandardCharsets.UTF_8));request.addHeader("Idempotency-Key",key.toString());request.addHeader("If-Match","\"i"+version+"\"");return request;}
    private StationManifest.Result result(long version,String operation,boolean replayed){
        var route=new StationNetworkRoutes.Route(site,1,destination,"HUB-A2",1,link,1,"CURRENT-NETWORK-1","ROAD_STANDARD","SIM-A1","SIM-A2",Instant.now().minusSeconds(30),null);
        var stamp=Instant.now();var seal=operation.equals("SEAL")?new StationManifest.Seal(UUID.randomUUID(),key,context.actor().accountId(),stamp,version):null;
        var first=new StationManifest.Item(parcel,shipment,decision,2,1);var items=operation.equals("CREATE")?List.of(first,new StationManifest.Item(second,shipment,secondDecision,2,1)):List.of(first);
        var snapshot=new StationManifest.Snapshot(id,"AP-M-"+id.toString().replace("-",""),site,version,operation.equals("SEAL")?"SEALED":"DRAFT",route,items,context.actor().accountId(),stamp,context.actor().accountId(),stamp,seal,"LOCAL_TEST");
        return new StationManifest.Result(snapshot,new StationManifest.Receipt(key,id,"MANIFEST_"+operation,version,"COMMITTED",replayed));
    }
    @Test void closedFiltersPaginationAndReadBodiesRejectBeforeOwner(){
        for(String field:List.of("actorId","permission","accountId","status")){var request=new MockHttpServletRequest();request.addParameter(field,"x");assertStatus(400,()->http.list(site.toString(),request));}
        for(String limit:List.of("0","51","01","-1","99999999999999999999")){var request=new MockHttpServletRequest();request.addParameter("limit",limit);assertStatus(400,()->http.routes(site.toString(),request));}
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("state","DRAFT","SEALED");assertStatus(400,()->http.list(site.toString(),duplicate));
        var badState=new MockHttpServletRequest();badState.addParameter("state","IN_TRANSIT");assertStatus(400,()->http.list(site.toString(),badState));
        var readBody=new MockHttpServletRequest();readBody.setContent(new byte[]{1});assertStatus(400,()->http.detail(site.toString(),id.toString(),readBody));verifyNoInteractions(workflow);
    }
    @Test void exactNativeScopeAndClosedRouteQueryReachReadWorkflow(){
        var page=new StationManifest.Page(site,List.of(),0,null,false,true);when(workflow.list(context,site,null,null,null,null,null,25)).thenReturn(page);assertSame(page,http.list(site.toString(),new MockHttpServletRequest()));
        var request=new MockHttpServletRequest();request.addParameter("destinationSiteId",destination.toString());request.addParameter("linkId",link.toString());request.addParameter("destinationSiteVersion","1");request.addParameter("originSiteVersion","1");request.addParameter("linkVersion","1");request.addParameter("manifestId",id.toString());
        var eligible=new StationManifestWorkflow.Eligible(List.of(),0,null);when(workflow.eligible(context,site,reference(),id,null,null,25)).thenReturn(eligible);assertSame(eligible,http.eligible(site.toString(),request));
        request.addParameter("view","LEG_2");when(workflow.eligibleLeg(context,site,reference(),id,null,null,25)).thenReturn(eligible);assertSame(eligible,http.eligible(site.toString(),request));verify(workflow).eligibleLeg(context,site,reference(),id,null,null,25);
        var legRoutes=new MockHttpServletRequest();legRoutes.addParameter("view","LEG_2");var routes=new StationManifest.Routes(List.of(),null);when(workflow.routesLeg(context,site,null,25)).thenReturn(routes);assertSame(routes,http.routes(site.toString(),legRoutes));
        legRoutes.addParameter("view","LEG_2");assertStatus(400,()->http.routes(site.toString(),legRoutes));
        request.addParameter("coverageId",UUID.randomUUID().toString());assertStatus(400,()->http.eligible(site.toString(),request));
    }
    @Test void originalKeyAndExactConditionalHeaderAreMandatory(){
        var missing=command(body(""),0);missing.removeHeader("If-Match");assertStatus(428,()->http.create(site.toString(),missing));
        var duplicate=command(body(""),0);duplicate.addHeader("Idempotency-Key",UUID.randomUUID().toString());assertStatus(400,()->http.create(site.toString(),duplicate));
        for(String version:List.of("*","\"i01\"","\"i-1\"","\"i9223372036854775808\"")){var request=command(body(""),0);request.removeHeader("If-Match");request.addHeader("If-Match",version);assertStatus(400,()->http.create(site.toString(),request));}
        assertStatus(400,()->http.create(site.toString(),command(body(""),1)));assertStatus(400,()->http.replace(site.toString(),id.toString(),command(body(""),0)));verifyNoInteractions(workflow);
    }
    @Test void exactSetJsonRejectsClientFactsDuplicateItemsAndOversizedBodies(){
        for(String json:List.of(body(selection(parcel)+","+selection(parcel)),body(selection(parcel)).replace("\"handlingVersion\":1","\"handlingVersion\":2"),body(selection(parcel)).replace("\"decisionVersion\":2","\"decisionVersion\":2,\"shipmentId\":\""+id+"\""),body("").replace("\"items\":[]","\"items\":[],\"coverage\":{}"),body("").replace("\"linkVersion\":1","\"linkVersion\":1,\"linkVersion\":1"),body("")+" {}"," ".repeat(65537))){assertStatus(400,()->http.create(site.toString(),command(json,0)));}verifyNoInteractions(workflow);
    }
    @Test void createCanonicallyOrdersReferencesAndReplaysSameKeyWith200(){
        var expected=new StationManifest.Command(null,0,reference(),List.of(new StationManifest.Selection(parcel,decision,2,1),new StationManifest.Selection(second,secondDecision,2,1)));
        var result=result(1,"CREATE",false);when(workflow.command(context,site,key,"CREATE",expected)).thenReturn(result);
        var response=assertDoesNotThrow(()->http.create(site.toString(),command(body(selection(second)+","+selection(parcel)),0)));assertEquals(201,response.getStatusCode().value());assertEquals("\"i1\"",response.getHeaders().getETag());assertSame(result,response.getBody());
        when(workflow.command(context,site,key,"CREATE",expected)).thenReturn(result(1,"CREATE",true));assertEquals(200,assertDoesNotThrow(()->http.create(site.toString(),command(body(selection(parcel)+","+selection(second)),0))).getStatusCode().value());
        var leg=command(body(selection(parcel)+","+selection(second)),0);leg.addParameter("view","LEG_2");when(workflow.commandLeg(context,site,key,"CREATE",expected)).thenReturn(result);assertSame(result,assertDoesNotThrow(()->http.create(site.toString(),leg)).getBody());verify(workflow).commandLeg(context,site,key,"CREATE",expected);
        var extra=command(body(""),0);extra.addParameter("view","LEG_2");extra.addParameter("coverageId",id.toString());assertStatus(400,()->http.create(site.toString(),extra));
    }
    @Test void sealBindsPathVersionExactSetAndKeepsOwnerRejections(){
        var expected=new StationManifest.Command(id,2,reference(),List.of(new StationManifest.Selection(parcel,decision,2,1)));when(workflow.command(context,site,key,"SEAL",expected)).thenReturn(result(3,"SEAL",false));
        var response=assertDoesNotThrow(()->http.seal(site.toString(),id.toString(),command(body(selection(parcel)),2)));assertEquals(201,response.getStatusCode().value());assertEquals("\"i3\"",response.getHeaders().getETag());
        doThrow(new StationManifest.Failure(StationManifest.Code.STATE_CONFLICT)).when(workflow).command(context,site,key,"SEAL",expected);assertStatus(409,()->http.seal(site.toString(),id.toString(),command(body(selection(parcel)),2)));
        var stale=new StationManifest.Command(id,1,reference(),List.of());doThrow(new StationManifest.Failure(StationManifest.Code.PRECONDITION_STALE)).when(workflow).command(context,site,key,"REPLACE",stale);assertStatus(412,()->http.replace(site.toString(),id.toString(),command(body(""),1)));
    }
    @Test void recoveryScopeAndDeferredFailureCodesNeverBecomeEmptySuccess(){
        when(workflow.recover(context,site,key)).thenThrow(new StationManifest.Failure(StationManifest.Code.RESOURCE_NOT_FOUND));assertStatus(404,()->http.recover(site.toString(),key.toString(),new MockHttpServletRequest()));verify(workflow).recover(context,site,key);
        for(var code:List.of(StationManifest.Code.AUTHORITY_REQUIRED,StationManifest.Code.MANIFEST_UNAVAILABLE,StationManifest.Code.ROUTE_STALE)){doThrow(new StationManifest.Failure(code)).when(workflow).detail(context,site,id);assertStatus(code==StationManifest.Code.AUTHORITY_REQUIRED?403:code==StationManifest.Code.ROUTE_STALE?412:503,()->http.detail(site.toString(),id.toString(),new MockHttpServletRequest()));}
        doThrow(new org.springframework.dao.DataIntegrityViolationException("scoped",new java.sql.SQLException("ERROR: AUTHORITY_REQUIRED\nprivate SQL context","42501"))).when(workflow).detail(context,site,id);assertStatus(403,()->http.detail(site.toString(),id.toString(),new MockHttpServletRequest()));
        doThrow(new org.springframework.dao.DataIntegrityViolationException("scoped",new java.sql.SQLException("ERROR: private AUTHORITY_REQUIRED detail","23514"))).when(workflow).detail(context,site,id);assertStatus(503,()->http.detail(site.toString(),id.toString(),new MockHttpServletRequest()));
    }
    @FunctionalInterface private interface Work{void run()throws Exception;}
    private static void assertStatus(int status,Work work){assertEquals(status,assertThrows(CustomerProfileHttp.HttpProblem.class,work::run).status);}
}

package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.StationInventory;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.StationInventoryQueries;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StationInventoryHttpTests {
    private final UUID site=UUID.randomUUID(),parcel=UUID.randomUUID();
    private final StationInventoryQueries queries=mock(StationInventoryQueries.class);
    private final OperationalStaffAdmission.Context context=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic OPS",1));
    private final OperationalStaffAdmission admission=new OperationalStaffAdmission(){public <T>T execute(String token,UUID id,Function<Context,T> work){assertEquals(context.requestId(),id);return work.apply(context);}};
    private final StaffRequestContext requests=mock(StaffRequestContext.class);
    private StationInventoryHttp http;
    @BeforeEach void setup(){
        // Use the actual request context record shape without inventing browser authority.
        when(requests.current()).thenReturn(new StaffRequestContext.Request(context.requestId(),"synthetic-test-access"));
        http=new StationInventoryHttp(admission,requests,queries);
    }
    @Test void unknownDuplicateAndUnsupportedQueriesNeverReachOwner(){
        for(String key:List.of("preparationState","sortState","manifestId","actorId")){
            var request=new MockHttpServletRequest();request.addParameter(key,"x");assertStatus(400,()->http.list(site.toString(),request));
        }
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("limit","1","2");assertStatus(400,()->http.list(site.toString(),duplicate));verifyNoInteractions(queries);
    }
    @Test void closedPaginationAndBarcodeValidation(){
        for(String limit:List.of("0","101","-1","1.5","01","999999999999")){
            var request=new MockHttpServletRequest();request.addParameter("limit",limit);assertStatus(400,()->http.list(site.toString(),request));
        }
        var request=new MockHttpServletRequest();request.addParameter("barcode","malformed");assertStatus(400,()->http.list(site.toString(),request));
        var invalid=new MockHttpServletRequest();invalid.addParameter("after","00000000-0000-0000-0000-000000000000");assertStatus(400,()->http.list(site.toString(),invalid));verifyNoInteractions(queries);
    }
    @Test void bodyAndDetailQueryRejected(){
        var body=new MockHttpServletRequest();body.setContent(new byte[]{1});assertStatus(400,()->http.list(site.toString(),body));
        var detail=new MockHttpServletRequest();detail.addParameter("limit","1");assertStatus(400,()->http.detail(site.toString(),parcel.toString(),detail));verifyNoInteractions(queries);
    }
    @Test void ownerReceivesExactValidatedQueryAndDefault(){
        var expected=new StationInventoryQueries.Page(site,List.of(),0,null);when(queries.list(context,site,null,null,25)).thenReturn(expected);
        assertSame(expected,http.list(site.toString(),new MockHttpServletRequest()));verify(queries).list(context,site,null,null,25);
    }
    @Test void unavailableOwnerIsNeverEmptySuccessAndForeignDetailIsNotDisclosed(){
        when(queries.list(context,site,null,null,25)).thenThrow(new StationInventory.Failure(StationInventory.Code.INVENTORY_UNAVAILABLE));assertStatus(503,()->http.list(site.toString(),new MockHttpServletRequest()));
        when(queries.detail(context,site,parcel)).thenThrow(new StationInventory.Failure(StationInventory.Code.RESOURCE_NOT_FOUND));assertStatus(404,()->http.detail(site.toString(),parcel.toString(),new MockHttpServletRequest()));
    }
    private static void assertStatus(int status,Runnable work){assertEquals(status,assertThrows(CustomerProfileHttp.HttpProblem.class,work::run).status);}
}

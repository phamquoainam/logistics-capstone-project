package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StaffDirectoryHttpTests {
    private IdentityStaffDirectoryQueries queries;private IdentityAdministrationCommands authority;private ProductionStaffDirectoryHttp http;private UUID request;
    @BeforeEach void fixture(){queries=mock(IdentityStaffDirectoryQueries.class);authority=mock(IdentityAdministrationCommands.class);http=new ProductionStaffDirectoryHttp(queries,authority);request=UUID.randomUUID();}
    private MockHttpServletResponse call(MockHttpServletRequest q)throws Exception{var r=new MockHttpServletResponse();http.handle(q,r,request);return r;}
    private MockHttpServletRequest list(){return new MockHttpServletRequest("GET","/api/v1/admin/staff");}
    @Test void closedQueryValidationFollowsCurrentAuthorityAndPreventsExecution()throws Exception{
        for(String key:List.of("actor","environment","access_token")){var q=list();q.addParameter(key,"private");assertEquals(400,call(q).getStatus());}
        var duplicate=list();duplicate.addParameter("limit","1","2");assertEquals(400,call(duplicate).getStatus());
        var body=list();body.setContent("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));assertEquals(400,call(body).getStatus());
        for(String cursor:List.of("00000000-0000-0000-0000-000000000000","not-a-uuid",UUID.randomUUID().toString().toUpperCase(Locale.ROOT))){var q=list();q.addParameter("after",cursor);assertEquals(400,call(q).getStatus());}
        when(authority.listIdentityRoles(request)).thenThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.AUTHORITY_REQUIRED));assertEquals(403,call(duplicate).getStatus());verifyNoInteractions(queries);
    }
    @Test void currentQueriesProduceExactMaskedJsonAndPrivacyHeaders()throws Exception{
        when(queries.listStaff(any())).thenThrow(new IllegalStateException("STAFF_DIRECTORY_LIST_PAUSED"));
        var q=list();q.addParameter("limit","25");var r=call(q);assertEquals(503,r.getStatus());assertEquals("no-store",r.getHeader("Cache-Control"));assertEquals(request.toString(),r.getHeader("X-Request-Id"));assertFalse(r.getContentAsString().contains("items"));
        verify(queries).listStaff(new IdentityStaffDirectoryQueries.Query(request,null,25));
        UUID target=UUID.randomUUID();var item=new IdentityStaffDirectoryQueries.Entry(target,"staff.synthetic","Synthetic Staff","s•••@example.invalid","ACTIVE",true,"ACTIVE",2,2);
        when(queries.getStaff(target,request)).thenReturn(new IdentityStaffDirectoryQueries.Detail(item,IdentityStaffDirectoryQueries.Sources.unavailable()));
        r=call(new MockHttpServletRequest("GET","/api/v1/admin/staff/"+target));assertEquals(200,r.getStatus());assertTrue(r.getContentAsString().contains("SOURCE_NOT_IMPLEMENTED"));assertFalse(r.getContentAsString().contains("staff@example.invalid"));
    }
    @Test void unknownOrForeignDetailIsGenericAndUnavailableDoesNotBecomeEmptySuccess()throws Exception{
        UUID target=UUID.randomUUID();when(queries.getStaff(target,request)).thenThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.ACCOUNT_NOT_ACCESSIBLE));
        var response=call(new MockHttpServletRequest("GET","/api/v1/admin/staff/"+target));assertEquals(404,response.getStatus());assertFalse(response.getContentAsString().contains(target.toString()));
        when(queries.listStaff(any())).thenThrow(new IllegalStateException("Synthetic private database diagnostic"));response=call(list());assertEquals(503,response.getStatus());assertFalse(response.getContentAsString().contains("diagnostic"));assertFalse(response.getContentAsString().contains("items"));
    }
}

package com.elogistic.backend.identity.internal.web;
import com.elogistic.backend.identity.api.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IamOperationsHttpTests {
    private IdentityIamOperationsQueries queries;private IdentityAdministrationCommands authority;private ProductionIamOperationsHttp http;private final UUID target=UUID.randomUUID(),request=UUID.randomUUID();
    @BeforeEach void fixture(){queries=mock(IdentityIamOperationsQueries.class);authority=mock(IdentityAdministrationCommands.class);http=new ProductionIamOperationsHttp(queries,authority);}
    private MockHttpServletRequest request(String suffix){return new MockHttpServletRequest("GET","/api/v1/admin/users/"+target+suffix);}
    private MockHttpServletResponse run(MockHttpServletRequest q)throws Exception{var r=new MockHttpServletResponse();http.handle(q,r,request);return r;}
    @Test void admissionAndTargetAuthorityPrecedeClosedQueryAndBodyValidation()throws Exception{
        var query=request("/invitation-delivery");query.addParameter("actorId","private");assertEquals(400,run(query).getStatus());var body=request("/invitation-delivery");body.setContent("{}".getBytes());assertEquals(400,run(body).getStatus());
        var duplicate=request("/my-administration-events");duplicate.addParameter("limit","1","2");assertEquals(400,run(duplicate).getStatus());verify(queries,never()).invitationDelivery(any(),any());verify(queries,never()).ownAdministrationEvents(any());
        clearInvocations(queries);when(authority.listIdentityRoles(request)).thenThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.AUTHORITY_REQUIRED));assertEquals(403,run(query).getStatus());verifyNoInteractions(queries);
    }
    @Test void exactDeliveryAndEventDtosHavePrivateHeadersAndCanonicalTimes()throws Exception{
        when(queries.invitationDelivery(target,request)).thenReturn(new IdentityIamOperationsQueries.Delivery(target,Instant.parse("2026-11-27T00:00:00.123456Z"),"LATEST_ORDINARY_IAM_INVITATION",null));
        var result=run(request("/invitation-delivery"));assertEquals(200,result.getStatus());assertEquals("no-store",result.getHeader("Cache-Control"));assertEquals(request.toString(),result.getHeader("X-Request-Id"));assertTrue(result.getContentAsString().contains("2026-11-27T00:00:00.123456Z"));assertTrue(result.getContentAsString().contains("\"invitation\":null"));
        when(queries.ownAdministrationEvents(any())).thenReturn(new IdentityIamOperationsQueries.Page(target,"CURRENT_ACTOR_TARGET_ACCOUNT",List.of(),null));var q=request("/my-administration-events");q.addParameter("from","2026-11-26T00:00:00Z");q.addParameter("to","2026-11-27T00:00:00Z");q.addParameter("limit","25");assertEquals(200,run(q).getStatus());verify(queries).ownAdministrationEvents(new IdentityIamOperationsQueries.Query(request,target,"2026-11-26T00:00:00Z","2026-11-27T00:00:00Z",null,null,25));
    }
    @Test void sourceAndAuthorizationErrorsStaySafeAndDoNotBecomeSuccessfulEmpty()throws Exception{
        when(queries.invitationDelivery(any(),any())).thenThrow(new IllegalStateException("synthetic-private-diagnostic"));var failed=run(request("/invitation-delivery"));assertEquals(503,failed.getStatus());assertFalse(failed.getContentAsString().contains("diagnostic"));assertFalse(failed.getContentAsString().contains("invitation"));
        for(var code:List.of(IdentityCommandFailure.Code.ACCOUNT_NOT_ACCESSIBLE,IdentityCommandFailure.Code.SESSION_INVALID)){doThrow(new IdentityCommandFailure(code)).when(queries).invitationDelivery(any(),any());assertEquals(code==IdentityCommandFailure.Code.ACCOUNT_NOT_ACCESSIBLE?404:401,run(request("/invitation-delivery")).getStatus());}
    }
}

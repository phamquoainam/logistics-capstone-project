package com.elogistic.backend.identity.internal.web;
import com.elogistic.backend.identity.api.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class SecurityEventsHttpTests {
    private IdentitySecurityEventQueries queries;private IdentityAdministrationCommands authority;private ProductionSecurityEventsHttp http;private final UUID key=UUID.randomUUID();
    @BeforeEach void fixture(){queries=mock(IdentitySecurityEventQueries.class);authority=mock(IdentityAdministrationCommands.class);http=new ProductionSecurityEventsHttp(queries,authority);}
    private MockHttpServletRequest request(){return new MockHttpServletRequest("GET","/api/v1/admin/security-events");}
    private MockHttpServletResponse run(MockHttpServletRequest q)throws Exception{var r=new MockHttpServletResponse();http.handle(q,r,key);return r;}
    @Test void authorityPrecedesUnknownDuplicateQueryAndBodyValidation()throws Exception{
        var unknown=request();unknown.addParameter("actorId","private");assertEquals(400,run(unknown).getStatus());var duplicate=request();duplicate.addParameter("from","one","two");assertEquals(400,run(duplicate).getStatus());var body=request();body.setContent("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));assertEquals(400,run(body).getStatus());verifyNoInteractions(queries);
        when(authority.listIdentityRoles(key)).thenThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.AUTHORITY_REQUIRED));assertEquals(403,run(unknown).getStatus());verifyNoInteractions(queries);
    }
    @Test void closedResponseAndPrivacyHeadersRetainCoverageWithoutHealthClaims()throws Exception{
        var event=new IdentitySecurityEventQueries.Event(UUID.randomUUID(),"IDENTITY_LOGIN",java.time.Instant.parse("2026-11-25T12:00:00.123456Z"));
        when(queries.listOwnEvents(any())).thenReturn(new IdentitySecurityEventQueries.Page(List.of(event),null,"CURRENT_ACCOUNT",IdentitySecurityEventQueries.Coverage.current()));var q=request();q.addParameter("from","2026-11-25T00:00:00Z");q.addParameter("to","2026-11-26T00:00:00Z");var response=run(q);assertEquals(200,response.getStatus());assertEquals("no-store",response.getHeader("Cache-Control"));assertEquals(key.toString(),response.getHeader("X-Request-Id"));assertTrue(response.getContentAsString().contains("SOURCE_NOT_IMPLEMENTED"));assertTrue(response.getContentAsString().contains("\"occurredAt\":\"2026-11-25T12:00:00.123456Z\""));verify(queries).listOwnEvents(new IdentitySecurityEventQueries.Query(key,"2026-11-25T00:00:00Z","2026-11-26T00:00:00Z",null,null,null));
    }
    @Test void failureCodesStaySafeAndNeverBecomeEmptySuccess()throws Exception{
        when(queries.listOwnEvents(any())).thenThrow(new IllegalStateException("Synthetic private diagnostic"));var response=run(request());assertEquals(503,response.getStatus());assertFalse(response.getContentAsString().contains("diagnostic"));assertFalse(response.getContentAsString().contains("items"));
        doThrow(new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID)).when(queries).listOwnEvents(any());assertEquals(401,run(request()).getStatus());
    }
}

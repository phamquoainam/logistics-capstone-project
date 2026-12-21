package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignmentCandidates;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.DeliveryAssignmentLoadReads;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Admission and wire fixtures; real candidate truth/currentness is tested on PG. */
class DeliveryAssignmentCandidatesHttpTests {
    private final UUID site=UUID.randomUUID(),after=UUID.randomUUID();
    private final OperationalStaffAdmission.Context context=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic Ops",7));
    private final DeliveryAssignments assignments=mock(DeliveryAssignments.class);
    private final DeliveryAssignmentCandidates candidates=mock(DeliveryAssignmentCandidates.class);
    private boolean live,denied;
    private final OperationalStaffAdmission admission=new OperationalStaffAdmission(){
        public <T>T execute(String token,UUID request,Function<Context,T> work){
            if(denied)throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            assertEquals("ops-test",token);assertEquals(context.requestId(),request);live=true;
            try{return work.apply(context);}finally{live=false;}
        }
        public void requireCurrent(Context c){if(!live||c!=context)throw new IllegalStateException("EXPIRED_NATIVE_CONTEXT");}
        public void requireCurrent(Context c,Object resource){requireCurrent(c);assertNotNull(resource);}
    };
    private DeliveryAssignmentReadsHttp http(){
        return new DeliveryAssignmentReadsHttp(admission,mock(CourierAdmission.class),()->new StaffRequestContext.Request(context.requestId(),"ops-test"),mock(StaffRequestContext.class),assignments,mock(DeliveryAssignmentLoadReads.class),candidates);
    }
    private MockHttpServletRequest request(){var r=new MockHttpServletRequest();r.setMethod("GET");return r;}
    private static void status(int expected,Runnable run){assertEquals(expected,assertThrows(CustomerProfileHttp.HttpProblem.class,run::run).status);}

    @Test void candidateReadUsesOnlyOriginalOpsIdentityAndExactSitePaging(){
        var escaped=new ArrayList<DeliveryAssignments.OpsAccess>();
        var page=new DeliveryAssignmentCandidates.Page(List.of(new DeliveryAssignmentCandidates.Candidate(UUID.randomUUID(),"Synthetic Courier")),null);
        when(candidates.list(any(),eq(site),eq(after),eq(1))).thenAnswer(call->{
            var access=call.<DeliveryAssignments.OpsAccess>getArgument(0);escaped.add(access);
            assertEquals(context.actor().accountId(),access.accountId());assertEquals(context.sessionId(),access.sessionId());assertEquals(7,access.securityVersion());access.requireCurrent(new Object());
            return page;
        });
        var request=request();request.addParameter("after",after.toString());request.addParameter("limit","1");
        var response=http().candidates(site.toString(),request);assertNotNull(response.getBody());assertEquals(page.items().getFirst().accountId(),response.getBody().items().getFirst().id());assertEquals(page.items().getFirst().displayName(),response.getBody().items().getFirst().displayName());assertEquals("no-store",response.getHeaders().getFirst("Cache-Control"));
        assertThrows(IllegalStateException.class,()->escaped.getFirst().accountId());
    }
    @Test void closedCandidateRequestsAndUnavailableNeverBecomeAnEmptyDirectory(){
        denied=true;status(401,()->http().candidates("invalid",request()));denied=false;
        for(String limit:List.of("0","51","01","-1")){
            var request=request();request.addParameter("limit",limit);status(400,()->http().candidates(site.toString(),request));
        }
        var query=request();query.addParameter("actorId",UUID.randomUUID().toString());status(400,()->http().candidates(site.toString(),query));
        var duplicate=request();duplicate.addParameter("limit","1","2");status(400,()->http().candidates(site.toString(),duplicate));
        var body=request();body.setContent("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));status(400,()->http().candidates(site.toString(),body));
        verifyNoInteractions(assignments,candidates);
        doThrow(new DeliveryAssignments.Failure(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE)).when(candidates).list(any(),any(),any(),anyInt());
        status(503,()->http().candidates(site.toString(),request()));
    }
}

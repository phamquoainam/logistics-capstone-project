package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.identity.internal.application.port.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;

/** Fixed native transport. It supplies request admission to the existing session engine. */
public final class ProductionCourierRequestAdmission implements SessionAdmission,CustomerRequestAdmission,StaffRequestContext {
    private record State(UUID request,HttpServletRequest http,String access,UUID session){}
    private final ThreadLocal<State> current=new ThreadLocal<>();
    private final IdentityRateLimiter limiter;
    public ProductionCourierRequestAdmission(IdentityRateLimiter limiter){this.limiter=Objects.requireNonNull(limiter);}
    AutoCloseable enter(UUID request,HttpServletRequest http,String access,UUID session){
        if(current.get()!=null||request==null||http==null||(access==null)!=(session==null))throw invalid();
        current.set(new State(request,http,access,session));return current::remove;
    }
    private State state(UUID request){var s=current.get();if(s==null||!s.request().equals(request)||!transport(s.http(),s.access()==null))throw invalid();return s;}
    static boolean transport(HttpServletRequest http,boolean authentication){
        return http.isSecure()&&http.getHeader("Cookie")==null&&http.getHeader("Origin")==null
            &&(!authentication||http.getHeader("Authorization")==null)&&http.getParameter("access_token")==null;
    }
    @Override public void authorize(Operation operation,UUID request,UUID session,boolean present){
        var s=state(request);if(s.access()!=null||operation==null||present!=(session!=null)||!s.http().getMethod().equals("POST"))throw invalid();
        String path=s.http().getRequestURI().substring(s.http().getContextPath().length());
        String expected=switch(operation){case LOGIN->"login";case REFRESH->"refresh";case LOGOUT->"logout";};
        if(!path.equals("/api/v1/courier-auth/"+expected))throw invalid();
        if(operation==Operation.REFRESH)limiter.reserve(List.of(new IdentityRateLimiter.Subject(IdentityRateLimiter.Policy.REFRESH_SESSION,"COURIER:"+session)));
    }
    @Override public void authorize(UUID request,UUID session){
        var s=state(request);if(s.access()==null||session==null||!session.equals(s.session()))throw invalid();
        var headers=Collections.list(s.http().getHeaders("Authorization"));
        if(headers.size()!=1||!headers.getFirst().regionMatches(true,0,"Bearer ",0,7)||!headers.getFirst().substring(7).equals(s.access()))throw invalid();
    }
    public Request current(){var s=current.get();if(s==null||s.access()==null)throw invalid();return new Request(s.request(),s.access());}
    private static IdentityCommandFailure invalid(){return new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);}
}

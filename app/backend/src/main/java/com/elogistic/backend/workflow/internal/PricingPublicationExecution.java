package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.merchant.api.customer.PilotCoverage;
import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.TariffPublications.*;
import java.util.*;
import java.util.function.Function;

/** Callback-scoped bridge: no cached permit, alternate issuer or cross-purpose session. */
public final class PricingPublicationExecution implements TariffPublicationExecution {
    private final PricingPublicationAdmission admission;
    private final StaffRequestContext requests;
    private final PilotCoverage coverage;
    private final ThreadLocal<Frame> current = new ThreadLocal<>();
    private record Frame(PricingPublicationAdmission.Context context, StaffRequestContext.Request request) {}
    public PricingPublicationExecution(PricingPublicationAdmission admission, StaffRequestContext requests, PilotCoverage coverage) {
        this.admission=Objects.requireNonNull(admission); this.requests=Objects.requireNonNull(requests); this.coverage=Objects.requireNonNull(coverage);
    }
    public <T>T execute(Permission permission, Function<Access,T> work) {
        if (permission == null || work == null || current.get() != null) throw denied();
        var request = requests.current();
        if (request == null) throw denied();
        return admission.execute(request.encodedAccess(), request.requestId(), context -> {
            var frame = new Frame(context,request); current.set(frame);
            try {
                Access access = new Access() {
                    private void verify() { if(current.get()!=frame)throw denied(); admission.requireCurrent(context); }
                    public UUID accountId(){verify();return context.accountId();}
                    public String environment(){verify();return context.environment();}
                    public void requireCurrent(){verify();}
                    public void meaningfulAction(){verify();context.meaningfulAction();}
                    public void require(Scope scope,Permission requested){
                        verify();if(requested!=permission)throw denied();
                        context.require(new PricingPublicationAdmission.Scope(scope.serviceCode(),scope.datasetVersion(),scope.originCode(),scope.destinationCode()),PricingPublicationAdmission.Permission.valueOf(requested.name()));
                    }
                };
                var value = work.apply(access); admission.requireCurrent(context); return value;
            } finally {current.remove();}
        });
    }
    public Facts requirePhysical(Object resource) {
        var frame=current.get();if(frame==null)throw denied();
        admission.requireCurrent(frame.context(),resource);
        return new Facts(frame.context().accountId(),frame.context().sessionId(),frame.request().requestId(),frame.context().permissionVersion());
    }
    public List<Route> routes(Object resource, RoadService service) {
        requirePhysical(resource);
        var catalog=coverage.publicationCatalog(service.name());
        var result=catalog.routes().stream().map(r->new Route(new Scope(service.name(),r.datasetVersion(),r.originCode(),r.destinationCode()),r.classification())).toList();
        requirePhysical(resource);return result;
    }
    private static PricingPublicationAdmission.Failure denied(){return new PricingPublicationAdmission.Failure(PricingPublicationAdmission.Code.SESSION_INVALID);}
}

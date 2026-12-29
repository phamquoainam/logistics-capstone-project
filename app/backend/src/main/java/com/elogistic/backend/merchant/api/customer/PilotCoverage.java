package com.elogistic.backend.merchant.api.customer;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import java.time.Instant;
import java.util.*;
public interface PilotCoverage {
    record Area(String code,String region,String label,String dropOffCode){}
    record Route(String datasetVersion,String originCode,String destinationCode,String classification,String dropOffCode){}
    record Catalog(String datasetVersion,String namespace,String provenance,Instant effectiveFrom,List<Area> areas,List<Route> routes){public Catalog{areas=List.copyOf(areas);routes=List.copyOf(routes);}}
    Catalog catalog(CustomerAdmission.Context context);
    default boolean published(CustomerAdmission.Context context,String service,String from,String to) { return false; }
    /** Public simulation resource predicate for a joined publication transaction.
     * Existence is never authority: the caller still needs genuine current scoped IAM admission. */
    default Catalog publicationCatalog(){ return publicationCatalog("ROAD_STANDARD"); }
    default Catalog publicationCatalog(String service){throw new IllegalStateException("PUBLICATION_COVERAGE_UNAVAILABLE");}
    default boolean publicationScopeExists(String serviceCode,String datasetVersion,String originCode,String destinationCode){throw new IllegalStateException("PUBLICATION_COVERAGE_UNAVAILABLE");}
    /** Owner-approved redacted LOCAL/TEST simulation data only; no private Operations reads. */
    default Catalog publicCatalog(){throw new IllegalStateException("PUBLIC_PILOT_COVERAGE_UNAVAILABLE");}
    default Catalog publicCatalog(String service){
        if (!"ROAD_STANDARD".equals(service)) throw new IllegalStateException("PUBLIC_PILOT_COVERAGE_UNAVAILABLE");
        return publicCatalog();
    }
    default Catalog catalog(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context context){throw new IllegalStateException("OPS_CONTEXT_REQUIRED");}
    Route eligible(CustomerAdmission.Context context,String origin,String destination);
    default <T>T withIntakeOrganizationLock(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context actor,java.util.function.Supplier<T> work){throw new IllegalStateException("BUSINESS_INTAKE_UNAVAILABLE");}
    default void requireIntakeOrganization(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context actor,UUID organizationId,UUID facilityId){throw new IllegalStateException("BUSINESS_INTAKE_UNAVAILABLE");}
}

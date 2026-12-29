package com.elogistic.backend.dispatch.api;
import java.util.*;
/** Current explicitly assigned sites only. Authentication never implies custody or a site grant. */
public interface CourierSites{
    /** Workflow maps an actual current Identity callback; no actor/scope from HTTP input. */
    interface Access{UUID accountId();void requireCurrent(Object physicalTransactionResource);}
    /** Only the caller's active Courier grants. Resource and command checks remain mandatory. */
    record Site(UUID id,String code,String name,String type,long version,List<String> permissions){
        public Site { permissions = List.copyOf(permissions); }
    }
    /** Closed, cumulative grants for a native COD transaction. No amount, POD or customer data. */
    enum CodOperation { READ, CONFIRM }

    interface CodStation {
        /** Bound to this callback on the original thread, connection and resource. */
        void requireCurrent(Object resource, String environment, UUID courier, UUID station, CodOperation operation);
    }

    interface CodStations {
        /** Require finite SITE_READ + DELIVERY_ASSIGNMENT_READ + DELIVERY_CONFIRM + COD_COLLECTION_READ.
         * CONFIRM (including original receipt lookup) also requires COD_COLLECTION_CONFIRM.
         * Resolve the account from admission. Check the active receiving Station and grant versions
         * before and after work, retaining private checks through commit. Never escape the proof. */
        <T> T withStation(LinehaulPlanning.CourierAccess admission, UUID station, CodOperation operation,
                          java.util.function.Function<CodStation, T> work);
    }

    List<Site> current(Access access);
    final class ScopeChanged extends RuntimeException{public ScopeChanged(){super("AUTHORITY_REQUIRED");}}
}

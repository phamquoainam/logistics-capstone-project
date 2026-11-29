package com.elogistic.backend.identity.api;

import java.time.Instant;
import java.util.*;

/** D5 own SYSTEM session history only; never cross-account audit or incident management. */
public interface IdentitySecurityEventQueries {
    Page listOwnEvents(Query query);
    record Query(UUID requestId,String from,String to,String type,String before,Integer limit) {}
    record Event(UUID id,String type,Instant occurredAt) {}
    record Coverage(String sessionEvents,String failedAuthentication,String privilegeChanges,String unusualExports,String incidents) {
        public static Coverage current(){return new Coverage("AVAILABLE","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED");}
    }
    record Page(List<Event> items,String nextCursor,String scope,Coverage coverage) {
        public Page{items=List.copyOf(items);}
        @Override public String toString(){return "OwnSecurityEventPage[redacted]";}
    }
}

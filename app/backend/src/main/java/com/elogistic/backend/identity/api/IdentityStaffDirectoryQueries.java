package com.elogistic.backend.identity.api;

import java.util.*;

/** D4: masked, read-only SUPPORT identity projection. Never employment or business authority. */
public interface IdentityStaffDirectoryQueries {
    Page listStaff(Query query);
    Detail getStaff(UUID accountId,UUID requestId);
    record Query(UUID requestId,UUID after,Integer limit) {}
    record Entry(UUID id,String username,String displayName,String emailMasked,String accountStatus,
                 boolean emailVerified,String principalState,long accountVersion,long principalVersion) {
        @Override public String toString(){return "StaffDirectoryEntry[redacted]";}
    }
    record Sources(String employment,String unitAssignments,String accountSecurity) {
        public static Sources unavailable(){return new Sources("SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED");}
    }
    record Page(List<Entry> items,UUID nextCursor,Sources sources) {
        public Page{items=List.copyOf(items);}
        @Override public String toString(){return "StaffDirectoryPage[redacted]";}
    }
    record Detail(Entry item,Sources sources) {
        @Override public String toString(){return "StaffDirectoryDetail[redacted]";}
    }
}

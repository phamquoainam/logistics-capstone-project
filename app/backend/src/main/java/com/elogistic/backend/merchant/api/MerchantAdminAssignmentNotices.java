package com.elogistic.backend.merchant.api;

import java.time.Instant;
import java.util.*;

/** Current assignment facts only. Not a historical inbox or actionable task list. */
public interface MerchantAdminAssignmentNotices {
    void requireAuthority();
    Page read(UUID requestId,Query query);
    record Query(Instant from,Instant to,int page){}
    record Fact(UUID id,UUID applicationId,long revision,long assignmentVersion,Instant occurredAt){}
    record Page(Instant observedAt,List<Fact> items,int page,boolean hasNext){public Page{items=List.copyOf(items);}}
}

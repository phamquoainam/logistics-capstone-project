package com.elogistic.backend.identity.api;

import java.util.List;
import java.util.UUID;

/** Masked current workforce, with owner-issued snapshot cursors and scoped read audit. */
public interface WorkforceQueries {
    record StaffRecord(UUID accountId,String displayName,String maskedEmail,WorkforceCommands.Purpose purpose,String accountStatus,long version) {}
    record Page(List<StaffRecord> items,String nextCursor) {public Page{items=List.copyOf(items);}}
    record Query(WorkforceCommands.Purpose purpose,String state,String after,Integer limit) {}
    Page list(StaffAdministration.Context context,Query query);
    StaffRecord detail(StaffAdministration.Context context,UUID accountId);
    WorkforceCommands.Receipt receipt(StaffAdministration.Context context,UUID operationId);
}

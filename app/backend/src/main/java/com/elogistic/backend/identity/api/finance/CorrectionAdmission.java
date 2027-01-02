package com.elogistic.backend.identity.api.finance;

import com.elogistic.backend.identity.api.staff.StaffRequestContext.Request;
import java.util.List;
import java.util.UUID;

/** Live TEST session and person checks. The correction still needs the Station and the exact Finance duty. */
public interface CorrectionAdmission {
    CashierAdmission cashier(Request request, UUID station, CashierAdmission.Operation operation, UUID key);
    void retainDistinct(Object resource, UUID actor, boolean courier, List<UUID> participants);
}

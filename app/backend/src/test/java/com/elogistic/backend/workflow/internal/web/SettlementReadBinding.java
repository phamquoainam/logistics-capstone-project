package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.util.UUID;
import java.util.function.Function;

/** TEST host only. Bind the original Identity read callback without erasing a command's action or key. */
@FunctionalInterface
public interface SettlementReadBinding extends SettlementPreviewHttp.ReadAdmission {
    <T> T readOrganization(StaffRequestContext.Request request, UUID organization,
                           Function<CodSettlementAccess, T> work);

    @Override
    default <T> T read(StaffRequestContext.Request request, CodSettlementAccess.Operation operation,
                       Function<CodSettlementAccess, T> work) {
        if (request == null || operation == null || operation.action() != CodSettlementAccess.Action.READ
                || operation.key() != null || work == null) throw new SecurityException();
        return readOrganization(request, operation.organization(), work);
    }
}

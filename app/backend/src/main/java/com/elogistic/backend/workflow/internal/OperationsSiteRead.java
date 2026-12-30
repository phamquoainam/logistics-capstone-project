package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.OperationalStationIntake;
import com.elogistic.backend.dispatch.api.OperationalStationIntake.SiteAccess;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.time.Clock;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.environment", havingValue = "TEST")
public final class OperationsSiteRead {
    private final OperationalStaffAdmission admission;
    private final OperationalStationIntake intake;
    private final Clock clock;

    public OperationsSiteRead(OperationalStaffAdmission admission, OperationalStationIntake intake,
                              @Qualifier("identityHttpClock") Clock clock) {
        this.admission = admission;
        this.intake = intake;
        this.clock = clock;
    }

    public <T> T execute(StaffRequestContext.Request request, UUID site,
                         BiFunction<OperationalStaffAdmission.Context, SiteAccess, T> work) {
        return admission.execute(request.encodedAccess(), request.requestId(), context -> {
            var access = current(context, site);
            var result = work.apply(context, access);
            if (!access.equals(current(context, site))) throw new SecurityException();
            // The directory holds the registry lock. The issued Identity context expires before commit.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { checkTime(access); }
            });
            return result;
        });
    }

    private SiteAccess current(OperationalStaffAdmission.Context context, UUID site) {
        var access = intake.siteAccess(context).stream().filter(row -> site.equals(row.site().id()))
                .findFirst().orElseThrow(SecurityException::new);
        if (!"ACTIVE".equals(access.site().state()) || !access.site().capabilities().contains("SITE_READ")
                || !access.permissions().contains("SITE_READ")) throw new SecurityException();
        checkTime(access);
        return access;
    }

    private void checkTime(SiteAccess access) {
        var now = clock.instant();
        if (now.isBefore(access.site().effectiveFrom()) || !now.isBefore(access.permissionsUntil())
                || access.site().effectiveTo() != null && !now.isBefore(access.site().effectiveTo()))
            throw new SecurityException();
    }
}

package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodCorrections;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.CorrectionAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext.Request;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name={"shipping.pilot.unified-cod-enabled","finance.reconciliation.corrections.enabled"}, havingValue="true")
final class UnifiedCorrectionAdmission implements CodCorrectionHttp.Admission {
    private final CodCorrections.Duties duties;
    private final CorrectionAdmission identities;
    private final RemittanceWorkflow remittances;
    private final CourierAdmission couriers;
    private final RemittanceStations stations;

    UnifiedCorrectionAdmission(CodCorrections.Duties duties, CorrectionAdmission identities,
            RemittanceWorkflow remittances, CourierAdmission couriers, RemittanceStations stations) {
        this.duties=duties;
        this.identities=identities;
        this.remittances=remittances;
        this.couriers=couriers;
        this.stations=stations;
    }

    public Binding assignedPreview(Request request, UUID station, UUID collection) {
        return new Binding(Action.COD_CORRECTION_COURIER, Operation.PREVIEW, station,
                duties.candidate(station,collection),1,null);
    }

    public <T> T issue(Request request, Binding binding, Function<CodCaseAccess,T> work) {
        boolean courier=binding.action()==Action.COD_CORRECTION_COURIER;
        if (!courier && binding.action()!=Action.COD_CORRECTION_CASHIER) throw new SecurityException();
        var read=courier ? RemittanceAccess.Action.COURIER_HISTORY : RemittanceAccess.Action.CASHIER_HISTORY;
        UUID station=binding.scopeId();
        RemittanceWorkflow.Work<T> scoped=(actor,access)->work.apply(new CodCaseAccess() {
            public Assignment requireCurrent(Object resource, Binding actual) {
                if (!binding.equals(actual)) throw new SecurityException();
                read.requireScope(resource,access,actor,station);
                return duties.requireCurrent(resource,actor,binding);
            }
            public void requireDistinct(Object resource, Binding actual, List<UUID> participants) {
                requireCurrent(resource,actual);
                identities.retainDistinct(resource,actor,courier,participants);
            }
        });
        if (courier) return remittances.courier(request.encodedAccess(),request.requestId(),station,read,scoped);
        var session=identities.cashier(request,station,CashierAdmission.Operation.valueOf(binding.operation().name()),
                binding.originalKey());
        return new RemittanceWorkflow(couriers,session,stations)
                .cashier(request.encodedAccess(),request.requestId(),station,read,scoped);
    }
}

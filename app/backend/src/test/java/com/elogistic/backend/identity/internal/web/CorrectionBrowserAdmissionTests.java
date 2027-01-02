package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.internal.application.port.IdentityBrowserState;
import com.elogistic.backend.identity.internal.web.ProductionStaffRequestAdmission.FinanceAction;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class CorrectionBrowserAdmissionTests {
    @Test void onlyExplicitCorrectionRoutesBindAndStayBoundToTheSameOperation() throws Exception {
        var requests=ProductionStaffRequestAdmission.finance(mock(IdentityBrowserState.class),"https://127.0.0.1");
        var site=UUID.randomUUID();
        for (String operation:List.of("preview","confirm","receipt")) {
            var action=FinanceAction.valueOf("CORRECTION_"+operation.toUpperCase(java.util.Locale.ROOT));
            String path="/api/v1/finance-operations/sites/"+site+"/remittances/corrections/"+operation;
            var request=new MockHttpServletRequest("POST",path);
            request.setContentType("application/json");
            var key=operation.equals("preview") ? null : UUID.randomUUID();
            if (key!=null) request.addHeader("Idempotency-Key",key.toString());
            try (var ignored=requests.enter(UUID.randomUUID(),"access",UUID.randomUUID(),request)) {
                var enabled=new AtomicBoolean(true);
                assertFalse(requests.bindFinance(path,Map.of()));
                assertFalse(requests.bindFinance(path+"/",Map.of(action,enabled::get)));
                assertFalse(requests.bindFinance(path.replace("/sites/","/organizations/"),Map.of(action,enabled::get)));
                assertTrue(requests.bindFinance(path,Map.of(action,enabled::get)));
                assertTrue(requests.matchesFinance(site,action,key));
                assertFalse(requests.matchesFinance(UUID.randomUUID(),action,key));
                assertFalse(requests.matchesFinance(site,FinanceAction.RESOLVE,key));
                assertFalse(requests.matchesFinance(site,action,UUID.randomUUID()));
                request.addHeader("Idempotency-Key",UUID.randomUUID().toString());
                assertThrows(IdentityCommandFailure.class,()->requests.matchesFinance(site,action,key));
                enabled.set(false);
                assertThrows(com.elogistic.backend.identity.api.finance.FinanceChargesAdmission.Failure.class,
                        ()->requests.matchesFinance(site,action,key));
            }
        }
    }
}

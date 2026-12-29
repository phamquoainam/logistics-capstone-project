package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.FinanceChargeReads;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.workflow.internal.FinanceChargeQueries;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Transport units use no real session; native filter/Identity/HTTPS acceptance remains mandatory. */
class FinanceChargesHttpTests {
    private final FinanceChargeQueries queries=mock(FinanceChargeQueries.class);
    private final MockMvc http=MockMvcBuilders.standaloneSetup(new FinanceChargesHttp(queries,"https://localhost:19443")).build();
    private final String path="/api/v1/finance-operations/charges";
    @Test void validatesOriginDuplicateSelectorsAndGetBodyBeforeAnyRead() throws Exception {
        http.perform(get(path)).andExpect(status().isForbidden());
        http.perform(get(path).secure(true).header("Origin","https://foreign.invalid")).andExpect(status().isForbidden());
        http.perform(get(path).secure(true).queryParam("size","1","2")).andExpect(status().isBadRequest());
        http.perform(get(path).secure(true).queryParam("role","FINANCE")).andExpect(status().isBadRequest());
        http.perform(get(path).secure(true).content("{}")).andExpect(status().isBadRequest());
        http.perform(get(path).secure(true).queryParam("state","PAID")).andExpect(status().isBadRequest());
        http.perform(get(path).secure(true).queryParam("size","101")).andExpect(status().isBadRequest());
        verifyNoInteractions(queries);
    }
    @Test void explicitBalanceIsASeparateReadAndCannotAcceptClientAmounts() throws Exception {
        UUID id=UUID.randomUUID();
        String detail=path+"/"+id;
        http.perform(get(detail).secure(true).queryParam("balance","current","current")).andExpect(status().isBadRequest());
        http.perform(get(detail).secure(true).queryParam("balance","0")).andExpect(status().isBadRequest());
        http.perform(get(detail).secure(true).queryParam("paidVnd","500")).andExpect(status().isBadRequest());
        verifyNoInteractions(queries);
        when(queries.current(id)).thenThrow(new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED));
        http.perform(get(detail).secure(true).queryParam("balance","current")).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.balance").doesNotExist()).andExpect(header().string("Cache-Control","no-store"));
        verify(queries).current(id);
        verifyNoMoreInteractions(queries);
    }
    @Test void minimalNoStoreResponseUsesOnlyValidatedOwnerQuery() throws Exception {
        when(queries.list(any(),isNull())).thenReturn(new FinanceChargeReads.Page(List.of(),null));
        http.perform(get(path).secure(true).queryParam("size","20").queryParam("ownerType","BUSINESS"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(header().string("Referrer-Policy","no-referrer")).andExpect(header().string("X-Content-Type-Options","nosniff"))
            .andExpect(content().json("{\"items\":[],\"nextCursor\":null}"));
        verify(queries).list(new FinanceChargeReads.Filter(null,"BUSINESS",null,null,null,20),null);
    }
    @Test void authorityAndDependencyErrorsNeverReturnPrivateDetail() throws Exception {
        when(queries.list(any(),isNull())).thenThrow(new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.SESSION_INVALID));
        http.perform(get(path).secure(true)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_INVALID")).andExpect(jsonPath("$.items").doesNotExist());
        doThrow(new FinanceChargeReads.Failure(FinanceChargeReads.Code.CURSOR_STALE)).when(queries).list(any(),isNull());
        http.perform(get(path).secure(true)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CURSOR_STALE"));
        UUID id=UUID.randomUUID();when(queries.get(id)).thenThrow(new IllegalStateException("PRIVATE_INTERNAL_DIAGNOSTIC"));
        http.perform(get(path+"/"+id).secure(true)).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE")).andExpect(jsonPath("$.charge").doesNotExist())
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("PRIVATE_INTERNAL_DIAGNOSTIC"))));
    }
}

package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.finance.CashierAdmission;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IsolatedHolderAdmissionTests {
    @Test void bothRoutesAreBoundToTheCurrentStationAndOriginalKey() {
        var site = UUID.randomUUID();
        var key = UUID.randomUUID();
        var admission = mock(CashierAdmission.class);
        for (var op : RemittanceWorkflow.HolderOperation.values()) {
            var identity = mock(CashierAdmission.Holder.class);
            var expected = new CashierAdmission.HolderRequest(
                    CashierAdmission.HolderOperation.valueOf(op.name()), site, key);
            when(identity.bind(any())).thenThrow(new SecurityException());
            doReturn(admission).when(identity).bind(expected);
            var actual = IsolatedHolderAdmission.from(identity);
            assertSame(admission, actual.bind(op, site, key));
            assertThrows(SecurityException.class, () -> actual.bind(op, UUID.randomUUID(), key));
            assertThrows(SecurityException.class, () -> actual.bind(op, site, UUID.randomUUID()));
            var other = op == RemittanceWorkflow.HolderOperation.DECLARE
                    ? RemittanceWorkflow.HolderOperation.RECEIPT : RemittanceWorkflow.HolderOperation.DECLARE;
            assertThrows(SecurityException.class, () -> actual.bind(other, site, key));
            doThrow(new SecurityException()).when(identity).bind(expected);
            assertThrows(SecurityException.class, () -> actual.bind(op, site, key));
            assertThrows(IllegalArgumentException.class, () -> actual.bind(op, site, new UUID(0,0)));
        }
    }
}

package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

final class LinehaulPlanningWorkflowTests {
    @Test void missingCourierLabelWiringCannotInvokeOperationsOnlyOrdersPort(){
        var ops=mock(OperationalStaffAdmission.class);var courier=mock(CourierAdmission.class);var inventory=mock(StationInventory.class);
        var trips=mock(LinehaulPlanning.class);var parcels=mock(StationParcelReads.class);var coverage=mock(OperationsCoverageReads.class);
        var flow=new LinehaulPlanningWorkflow(ops,courier,inventory,trips,parcels,coverage);
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->flow.courierDetail(mock(CourierAdmission.Context.class),UUID.randomUUID())).code());
        verifyNoInteractions(ops,courier,inventory,trips,parcels,coverage);
    }
}

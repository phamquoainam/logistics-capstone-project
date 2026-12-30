package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.api.DestinationDeliveryEligibility.Status;
import com.elogistic.backend.dispatch.api.OperationalStationIntake.OperationalSite;
import com.elogistic.backend.dispatch.api.OperationalStationIntake.SiteAccess;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperationsDashboardTests {
    private final UUID site = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-01T04:30:00Z");
    private final OperationalStaffAdmission.Context context = new OperationalStaffAdmission.Context(
            UUID.randomUUID(), UUID.randomUUID(), new OperationalStaffAdmission.Subject(UUID.randomUUID(), "Ops", 1));
    private final OperationalStaffAdmission ops = mock(OperationalStaffAdmission.class);
    private final StationInventoryQueries inventory = mock(StationInventoryQueries.class);
    private final DestinationDeliveryEligibility eligibility = mock(DestinationDeliveryEligibility.class);
    private final DeliveryAssignments assignments = mock(DeliveryAssignments.class);
    private final LinehaulIncidentHandlingWorkflow incidents = mock(LinehaulIncidentHandlingWorkflow.class);
    private final StationHandbackInbox handbacks = mock(StationHandbackInbox.class);
    private final PickupPoolReads pickups = mock(PickupPoolReads.class);
    private final OperationsShipmentRegister register = mock(OperationsShipmentRegister.class);
    private final OperationsDashboard dashboard = new OperationsDashboard(ops, inventory, eligibility, assignments,
            incidents, Optional.of(pickups), Optional.of(handbacks), register);

    private SiteAccess access(String... permissions) {
        return new SiteAccess(new OperationalSite(site, "A", "Station A", "STATION", "ACTIVE", 2,
                List.of("SITE_READ", "LINEHAUL_RECEIVING"), now.minusSeconds(1), null),
                List.of(permissions), now.plusSeconds(60));
    }

    @Test void countsAcrossAllPagesAtTheirNativeGrain() {
        var access = access("SITE_READ", "STATION_INVENTORY_READ", "RECEIVING_READ", "DELIVERY_ELIGIBILITY_READ",
                "DELIVERY_ASSIGNMENT_READ", "TRANSFER_INCIDENT_READ", "STATION_HANDBACK_READ",
                "STATION_HANDBACK_CONFIRM", "PICKUP_ASSIGNMENT_READ");
        when(inventory.list(context, site, null, null, 1))
                .thenReturn(new StationInventoryQueries.Page(site, List.of(), 51, UUID.randomUUID()));
        when(register.exceptionCounts(context, access)).thenReturn(Map.of("failed", 1L));
        when(assignments.assignedParcelCount(any(), eq(site))).thenReturn(63L);
        when(pickups.summary(any(), eq(new Ref(site, 2)))).thenReturn(new PickupPoolReads.Summary(32, 5, 2));

        var location = new DestinationDeliveryFacts.Site(site, "A", "STATION", "A1", 2);
        var items = IntStream.range(0, 51).mapToObj(i -> new DestinationDeliveryEligibility.Item(
                new UUID(0, i + 1), new UUID(1, 1 + i / 2), "label", 1, null,
                i == 0 ? Status.INELIGIBLE : Status.ELIGIBLE, List.of())).toList();
        var cursor = items.get(49).parcelId();
        when(eligibility.list(any(), eq(site), isNull(), isNull(), eq(50))).thenReturn(
                new DestinationDeliveryEligibility.Page(DestinationDeliveryEligibility.SCHEMA, location, items.subList(0, 50), 51, cursor));
        when(eligibility.list(any(), eq(site), isNull(), eq(cursor), eq(50))).thenReturn(
                new DestinationDeliveryEligibility.Page(DestinationDeliveryEligibility.SCHEMA, location, items.subList(50, 51), 51, null));

        var batches = IntStream.range(1, 22).mapToObj(i ->
                new StationHandbackInbox.Summary(new UUID(0, i), UUID.randomUUID(), 3, now)).toList();
        var after = new StationHandbackInbox.Cursor(batches.get(19).confirmation(), 2);
        when(handbacks.pending(any(), eq(site), isNull(), eq(20))).thenReturn(
                new StationHandbackInbox.Page(2, batches.subList(0, 20), after));
        when(handbacks.pending(any(), eq(site), eq(after), eq(20))).thenReturn(
                new StationHandbackInbox.Page(2, batches.subList(20, 21), null));

        var queue = IntStream.range(0, 51).mapToObj(i -> new LinehaulIncidentHandling.Entry(
                new LinehaulIncidentHandling.CaseSnapshot("LINEHAUL_INCIDENT_CASE_2", new UUID(0, i + 1),
                        UUID.randomUUID(), 1, LinehaulIncidentHandling.Profile.CUR06_COMPONENT_V1,
                        now, now, site, i == 0 ? LinehaulIncidentHandling.State.RESOLVED : LinehaulIncidentHandling.State.NEW,
                        1, null, null, now, now), i == 50, i == 50)).toList();
        var next = queue.get(49).incidentCase().caseId();
        when(incidents.inbox(context, site, null, 50)).thenReturn(
                new LinehaulIncidentHandling.CaseInbox("LINEHAUL_INCIDENT_CASE_INBOX_2", site, queue.subList(0, 50), 51, next, now));
        when(incidents.inbox(context, site, next, 50)).thenReturn(
                new LinehaulIncidentHandling.CaseInbox("LINEHAUL_INCIDENT_CASE_INBOX_2", site, queue.subList(50, 51), 51, null, now));

        assertEquals(Map.of("inventory", 51L, "eligible", 50L, "assignments", 63L, "incidents", 50L,
                "incidentOverdue", 1L, "handbacks", 21L, "pickup", 32L, "pickupDue", 5L,
                "pickupOverdue", 2L, "failed", 1L), dashboard.metrics(context, access));
    }

    @Test void missingPermissionsAndUnavailableSourcesNeverBecomeZero() {
        var access = access("SITE_READ", "STATION_INVENTORY_READ", "DELIVERY_ASSIGNMENT_READ", "STATION_HANDBACK_READ");
        when(inventory.list(context, site, null, null, 1)).thenReturn(new StationInventoryQueries.Page(site, List.of(), 0, null));
        when(assignments.assignedParcelCount(any(), eq(site)))
                .thenThrow(new DeliveryAssignments.Failure(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE));
        var metrics = dashboard.metrics(context, access);
        assertEquals(Set.of("inventory", "assignments"), metrics.keySet());
        assertEquals(0L, metrics.get("inventory"));
        assertNull(metrics.get("assignments"));
        verifyNoInteractions(eligibility, incidents, handbacks, pickups, register);
    }

    @Test void siteReadRejectsForeignChangedAndExpiredScope() {
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(now);
        var intake = mock(OperationalStationIntake.class);
        var read = new OperationsSiteRead(ops, intake, clock);
        var request = new StaffRequestContext.Request(context.requestId(), "issued");
        when(ops.execute(eq("issued"), eq(context.requestId()), any())).thenAnswer(call ->
                call.<Function<OperationalStaffAdmission.Context,Object>>getArgument(2).apply(context));
        var grant = access("SITE_READ", "STATION_INVENTORY_READ");
        when(intake.siteAccess(context)).thenReturn(List.of(grant));
        assertThrows(SecurityException.class, () -> read.execute(request, UUID.randomUUID(), (c, s) -> fail()));
        assertThrows(SecurityException.class, () -> read.execute(request, site, (c, s) -> {
            when(intake.siteAccess(context)).thenReturn(List.of(access("SITE_READ")));
            return 1;
        }));
        TransactionSynchronizationManager.initSynchronization();
        try {
            read.execute(request, site, (c, s) -> 1);
            when(clock.instant()).thenReturn(now.plusSeconds(60));
            var check = TransactionSynchronizationManager.getSynchronizations().getFirst();
            assertThrows(SecurityException.class, () -> check.beforeCommit(false));
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }
}

package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule.Work;
import com.elogistic.backend.dispatch.internal.domain.PickupTeamRoster;
import com.elogistic.backend.dispatch.internal.domain.PickupTeamRoster.Shift;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupTeamReads.Row;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PickupTeamReadsTests {
    private final UUID lead=UUID.randomUUID(), member=UUID.randomUUID(), second=UUID.randomUUID(), id=UUID.randomUUID();
    private final Instant start=Instant.parse("2026-12-16T01:00:00Z"), end=start.plusSeconds(28800);
    private final Ref station=new Ref(UUID.randomUUID(), 1);
    private final Work work=new Work(new Ref(UUID.randomUUID(), 2), station);
    private final Shift shift=new Shift("S1",station,lead,List.of(member,second),start,end);
    private final Map<UUID,String> names=Map.of(member,"Lan",second,"Mai");
    private final Row row=new Row(member,work,id,UUID.randomUUID(),true);
    private final Slot slot=new Slot(new Ref(UUID.randomUUID(),1), start,start.plusSeconds(3600),ZoneId.of("Asia/Ho_Chi_Minh"));
    private Map<UUID,Map<Work,Slot>> windows(Slot item) {
        return Map.of(member, Map.of(work,item), second, Map.of());
    }

    @Test void rosterRequiresExplicitExactEnvironmentVersionAndFields() {
        var roster = new PickupTeamRoster("TEST",2,List.of(shift));
        var json = PickupReceivingHistory.JSON.writeValueAsString(roster);
        assertEquals(roster, JdbcPickupTeamReads.parse(json,"TEST"));
        assertThrows(IllegalStateException.class, () -> JdbcPickupTeamReads.parse(json,"LOCAL"));
        for (var extra : List.of("\"unknown\":1,", "\"version\":3,", "\"members\":null,")) {
            var failure=assertThrows(IllegalStateException.class, () -> JdbcPickupTeamReads.parse("{"+extra+json.substring(1),"TEST"));
            assertEquals("PICKUP_TEAM_UNAVAILABLE",failure.getMessage());
            assertNull(failure.getCause());
        }
        assertThrows(IllegalArgumentException.class, () -> new PickupTeamRoster("PRODUCTION",2,List.of(shift)));
        assertThrows(IllegalArgumentException.class, () -> new PickupTeamRoster("TEST",0,List.of(shift)));
        assertThrows(IllegalArgumentException.class, () -> new PickupTeamRoster("TEST",1,List.of()));
        assertFalse(roster.toString().contains(lead.toString()));
    }

    @Test void onlyAssignedLeaderAtExactSiteInActiveShiftCanSelect() {
        var roster=new PickupTeamRoster("TEST",1,List.of(shift));
        assertSame(shift,roster.select(lead,station.id(),start));
        assertThrows(ScopeChanged.class, () -> roster.select(member,station.id(),start));
        assertThrows(ScopeChanged.class, () -> roster.select(lead,id,start));
        assertThrows(ScopeChanged.class, () -> roster.select(lead,station.id(),start.minusNanos(1)));
        assertThrows(ScopeChanged.class, () -> roster.select(lead,station.id(),end));
    }

    @Test void rejectOverlappingMembershipLeadershipOrTeamCodeButAllowShiftChange() {
        for (var conflict:List.of(new Shift("S1",station,id,List.of(UUID.randomUUID()),start,end),
                new Shift("S2",station,id,List.of(second),end.minusNanos(1),end.plusSeconds(60)),
                new Shift("S2",station,lead,List.of(UUID.randomUUID()),start,end),
                new Shift("S2",station,member,List.of(id),start,end)))
            assertThrows(IllegalArgumentException.class, () -> new PickupTeamRoster("TEST",1,List.of(conflict,shift)));
        assertThrows(IllegalArgumentException.class, () -> new Shift("S2",station,lead,List.of(member,member),start,end));
        var next = new Shift("S1",station,id,List.of(member),end,end.plusSeconds(3600));
        var roster=new PickupTeamRoster("TEST",2,List.of(next,shift));
        assertSame(next,roster.select(id,station.id(),end));
        assertThrows(ScopeChanged.class, () -> roster.select(lead,station.id(),end));
    }

    @Test void projectsOneTaskPerAssignmentAndRetainsZeroWorkMembers() {
        var result=JdbcPickupTeamReads.project(shift,start,names,windows(slot),
                List.of(row,new Row(member,work,id,UUID.randomUUID(),true)));
        assertEquals(2,result.members().size());
        var tasks=result.members().stream().flatMap(m -> m.tasks().stream()).toList();
        assertEquals(1,tasks.size());
        assertEquals(id,tasks.getFirst().assignmentId());
        assertEquals(2,tasks.getFirst().parcelCount());
        assertFalse(result.members().toString().contains("Lan"));
        for (var outside : List.of(new Slot(slot.ref(),start.minusSeconds(5),end,slot.zone()),
                new Slot(slot.ref(),start,end.plusSeconds(1),slot.zone())))
            assertTrue(JdbcPickupTeamReads.project(shift,start,names,windows(outside),List.of(row))
                    .members().stream().allMatch(m -> m.tasks().isEmpty()));
    }

    @Test void deniesIncompleteIdentityChangedStationForeignOrCorruptLoad() {
        assertThrows(ScopeChanged.class, () -> JdbcPickupTeamReads.project(shift,start,Map.of(member,"Lan"),windows(slot),List.of()));
        assertThrows(ScopeChanged.class, () -> JdbcPickupTeamReads.project(shift,end,names,windows(slot),List.of(row)));
        for (var bad : List.of(row, new Row(id,work,id,UUID.randomUUID(),true),
                new Row(member,work,UUID.randomUUID(),UUID.randomUUID(),true),
                new Row(member,work,id,UUID.randomUUID(),false)))
            assertThrows(IllegalStateException.class, () -> JdbcPickupTeamReads.project(shift,start,names,windows(slot),List.of(row,bad)));
        var changed = new Shift("S1",new Ref(station.id(),2),lead,shift.members(),start,end);
        assertThrows(ScopeChanged.class, () -> JdbcPickupTeamReads.project(changed,start,names,windows(slot),List.of(row)));
        assertThrows(IllegalStateException.class, () -> JdbcPickupTeamReads.project(shift,start,names,
                Map.of(member,Map.of(),second,Map.of()),List.of(row)));
    }
}

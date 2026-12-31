package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.admin.AdminCommandAdmission;
import com.elogistic.backend.merchant.api.CoverageAdministration.Failure;
import com.elogistic.backend.merchant.api.PickupCalendar.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcPickupCalendar;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.merchant.api.CoverageAdministration.Code.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Runs after SIM-A1 coverage is published using its existing SYSTEM session. */
public final class PickupCalendarPostgresCases {
    private PickupCalendarPostgresCases() {}

    private static JdbcPickupCalendar calendar(DataSource source, AdminCommandAdmission authority) {
        var env = new MockEnvironment().withProperty("shipping.pilot.environment","TEST")
                .withProperty("identity.admin-dashboard.environment","TEST")
                .withProperty("customer.rollout","SANDBOX").withProperty("dispatch.network-write.enabled","true")
                .withProperty("merchant.network-coverage-write.enabled","true")
                .withProperty("shipping.pilot.pickup-calendar-enabled","true");
        return new JdbcPickupCalendar(source,null,authority,env);
    }

    private static Day readDay(DataSource source, AdminCommandAdmission authority, UUID request, UUID station, LocalDate day) {
        var json = JsonMapper.builder().build();
        return authority.executeNetwork(request,actor -> json.readValue(new JdbcTemplate(source).queryForObject(
                "SELECT merchant.read_pickup_calendar(?,?,?,?,?,?,?)",String.class,actor.accountId(),actor.sessionId(),
                actor.authVersion(),actor.realmId(),"TEST",station,day),Day.class));
    }

    /** First shared window at a newly created station, through the existing guarded calendar writer. */
    public static void openRoadSlots(DataSource source, AdminCommandAdmission authority, UUID request,
                                     UUID station, LocalDate date, int startHour) {
        var calendar = calendar(source,authority);
        var before = readDay(source,authority,request,station,date);
        assertTrue(before.slots().isEmpty());
        assertFalse(before.closed());
        var zone = ZoneId.of(before.zoneId());
        var start = date.atTime(startHour,0).atZone(zone).toInstant();
        var end = date.atTime(10,0).atZone(zone).toInstant();
        var ids = new java.util.HashMap<String, UUID>();
        for (var service : java.util.List.of("ROAD_STANDARD","ROAD_ECO","ROAD_EXPRESS")) {
            var change = new Window(before.stationVersion(),date,0,"Open scheduled pickup",null,
                    "ARGO-SIM-COVERAGE-1","SIM-A1",service,start,end,10);
            var receipt = authority.executeNetwork(request,actor -> calendar.write(actor,station,randomUUID(),change));
            assertFalse(receipt.replayed());
            assertEquals(1,receipt.committedVersion());
            ids.put(service,receipt.targetId());
        }
        var after = readDay(source,authority,request,station,date);
        assertEquals(before.stationVersion(),after.stationVersion());
        assertEquals(3,after.slots().size());
        for (var slot : after.slots()) {
            assertEquals(ids.remove(slot.serviceCode()),slot.id());
            assertEquals(10,slot.capacity());
            assertEquals(0,slot.booked());
            assertEquals(start,slot.startsAt());
            assertEquals(end,slot.endsAt());
        }
        assertTrue(ids.isEmpty());
    }

    public static void continuousDay(DataSource source, AdminCommandAdmission authority, UUID request, UUID station,
                                     LocalDate date, org.flywaydb.core.Flyway migration) {
        var calendar=calendar(source,authority);
        var before=readDay(source,authority,request,station,date);
        var midnight=date.atStartOfDay(ZoneId.of(before.zoneId())).toInstant();
        BiFunction<Integer,String,Window> window=(hour,service)->new Window(before.stationVersion(),date,0,
                "Isolated continuous operations",null,"ARGO-SIM-COVERAGE-1","SIM-A1",service,
                midnight.plusSeconds(hour*3600L),midnight.plusSeconds((hour+2)*3600L),10);
        BiFunction<UUID,Window,Receipt> publish=(key,w)->authority.executeNetwork(request,
                actor->calendar.write(actor,station,key,w));
        var last=window.apply(22,"ROAD_STANDARD");
        assertEquals(VALIDATION_FAILED,assertThrows(Failure.class,()->publish.apply(randomUUID(),last)).code());
        assertEquals(1,migration.migrate().migrationsExecuted);
        migration.validate();
        assertEquals(0,migration.migrate().migrationsExecuted);
        var spill=window.apply(23,"ROAD_ECO");
        assertEquals(VALIDATION_FAILED,assertThrows(Failure.class,()->publish.apply(randomUUID(),spill)).code());
        var key=randomUUID();
        var other=CompletableFuture.supplyAsync(()->publish.apply(key,last));
        var first=publish.apply(key,last);
        var second=other.join();
        assertEquals(first.targetId(),second.targetId());
        assertNotEquals(first.replayed(),second.replayed());
        for(int hour=0;hour<24;hour+=2) {
            for(String service:java.util.List.of("ROAD_STANDARD","ROAD_ECO","ROAD_EXPRESS")) {
                var slot=window.apply(hour,service);
                if (!slot.equals(last)) assertFalse(publish.apply(randomUUID(),slot).replayed());
            }
        }
        var slots=readDay(source,authority,request,station,date).slots();
        assertEquals(36,slots.size());
        assertEquals(12,slots.stream().map(s->s.startsAt()).distinct().count());
        assertTrue(slots.stream().allMatch(s->s.capacity()==10 && s.booked()==0));
        assertEquals(3,slots.stream().filter(s->s.endsAt().equals(midnight.plusSeconds(86400))).count());
    }

    public static void verify(DataSource source, AdminCommandAdmission authority, UUID request, UUID station) {
        var calendar = calendar(source,authority);
        var jdbc = new JdbcTemplate(source);
        assertFalse(jdbc.queryForObject("""
                SELECT has_table_privilege(current_user,'merchant.pickup_slot_revision','INSERT,UPDATE,DELETE')
                    OR has_table_privilege(current_user,'merchant.pickup_calendar_change','SELECT,INSERT,UPDATE,DELETE')
                """,Boolean.class));
        var zone = ZoneId.of("Asia/Ho_Chi_Minh");
        var day = LocalDate.now(zone).plusDays(12);
        var start = day.atTime(11,0).atZone(zone).toInstant();
        var end = start.plusSeconds(3600);
        Supplier<Day> read = () -> readDay(source,authority,request,station,day);
        BiFunction<UUID,Change,Receipt> write = (key,change) -> authority.executeNetwork(request,
                actor -> calendar.write(actor,station,key,change));
        var site = read.get().stationVersion();
        var key = randomUUID();
        var create = new Window(site,day,0,"Publish future window",null,"ARGO-SIM-COVERAGE-1","SIM-A1",
                "ROAD_STANDARD",start,end,3);
        // The same key must survive a rollback and race to exactly one committed revision.
        class Rollback extends RuntimeException {}
        assertThrows(Rollback.class, () -> authority.executeNetwork(request, actor -> {
            assertFalse(calendar.write(actor,station,key,create).replayed());
            throw new Rollback();
        }));
        var contender = CompletableFuture.supplyAsync(() -> write.apply(key,create));
        var current = write.apply(key,create);
        var other = contender.join();
        assertNotEquals(current.replayed(), other.replayed());
        var first = current.replayed() ? other : current;
        var replay = current.replayed() ? current : other;
        assertEquals(first.targetId(),replay.targetId());
        assertTrue(replay.replayed());
        assertEquals(STATE_CONFLICT,assertThrows(Failure.class,()->write.apply(randomUUID(),create)).code());
        var revised = new Window(site,day,1,"Increase capacity",first.targetId(),create.datasetVersion(),
                create.areaCode(),create.serviceCode(),start,end,4);
        assertEquals(IDEMPOTENCY_CONFLICT,assertThrows(Failure.class,()->write.apply(key,revised)).code());
        assertEquals(2,write.apply(randomUUID(),revised).committedVersion());
        assertEquals(PRECONDITION_STALE,assertThrows(Failure.class,()->write.apply(randomUUID(),revised)).code());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM merchant.pickup_slot_revision WHERE slot_id=?",
                Integer.class,first.targetId()));
        assertEquals(4,read.get().slots().stream().filter(x->x.id().equals(first.targetId())).findFirst().orElseThrow().capacity());
        var close = new Closure(site,day,0,"Scheduled station break",true);
        var holiday = write.apply(randomUUID(),close);
        assertTrue(read.get().closed());
        assertFalse(jdbc.queryForObject("SELECT merchant.pickup_day_open(?,2)",Boolean.class,first.targetId()));
        assertEquals(STATE_CONFLICT,assertThrows(Failure.class,()->write.apply(randomUUID(),create)).code());
        assertEquals(PRECONDITION_STALE,assertThrows(Failure.class,()->write.apply(randomUUID(),close)).code());
        assertEquals(holiday.targetId(),write.apply(randomUUID(),new Closure(site,day,1,"Resume pickup",false)).targetId());
        assertFalse(read.get().closed());
        assertTrue(jdbc.queryForObject("SELECT merchant.pickup_day_open(?,2)",Boolean.class,first.targetId()));
        assertFalse(jdbc.queryForObject("SELECT merchant.pickup_day_open(?,1)",Boolean.class,first.targetId()));
        var outside = new Window(site,day,0,"Reject outside opening hours",null,create.datasetVersion(),
                create.areaCode(),create.serviceCode(),day.atTime(23,59).atZone(zone).toInstant(),
                day.atTime(23,59,30).atZone(zone).toInstant(),3);
        assertEquals(VALIDATION_FAILED,assertThrows(Failure.class,()->write.apply(randomUUID(),outside)).code());
        var past = new Closure(site,day.minusDays(15),0,"Deny retrospective closure",true);
        assertEquals(VALIDATION_FAILED,assertThrows(Failure.class,()->write.apply(randomUUID(),past)).code());
    }
}

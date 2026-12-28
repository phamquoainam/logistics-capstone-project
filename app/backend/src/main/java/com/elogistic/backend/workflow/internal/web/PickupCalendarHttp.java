package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.admin.AdminAdmission;
import com.elogistic.backend.identity.api.admin.AdminCommandAdmission;
import com.elogistic.backend.identity.api.admin.AdminReadContext;
import com.elogistic.backend.merchant.api.PickupCalendar;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.pickup-calendar-enabled", havingValue = "true")
@RequestMapping("/api/v1/admin/carrier-sites/{stationId}/pickup-calendar")
public final class PickupCalendarHttp {
    private static final Set<String> FIELDS = Set.of("operation", "date", "stationVersion", "expectedVersion",
        "reason", "closed", "slotId", "datasetVersion", "areaCode", "serviceCode", "startsAt", "endsAt", "capacity");
    private final AdminAdmission reads;
    private final AdminCommandAdmission commands;
    private final PickupCalendar calendar;

    public PickupCalendarHttp(AdminAdmission reads, AdminCommandAdmission commands, PickupCalendar calendar) {
        this.reads = reads;
        this.commands = commands;
        this.calendar = calendar;
    }

    @GetMapping
    public ResponseEntity<PickupCalendar.Day> read(@PathVariable String stationId, HttpServletRequest request) {
        return reads.execute(actor -> {
            reads.requireCurrent(actor);
            actor.require(AdminReadContext.ENTRY);
            actor.require(AdminReadContext.NETWORK);
            var query = NetworkInput.query(request, Set.of("date"));
            var value = calendar.read(actor, NetworkInput.id(stationId), date(query.get("date")));
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(value);
        });
    }

    @PostMapping
    public ResponseEntity<PickupCalendar.Receipt> write(@PathVariable String stationId,
            HttpServletRequest request, HttpServletResponse response) {
        return commands.executeNetwork(NetworkInput.id(response.getHeader("X-Request-Id")), actor -> {
            var receipt = calendar.write(actor, NetworkInput.id(stationId), NetworkInput.key(request), change(request));
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                .eTag("\"v" + receipt.committedVersion() + "\"").body(receipt);
        });
    }

    private static LocalDate date(String raw) {
        if (raw == null || !raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw NetworkInput.invalid();
        try { return LocalDate.parse(raw); }
        catch (DateTimeException invalid) { throw NetworkInput.invalid(); }
    }

    private static long number(JsonNode body, String field, int minimum) {
        var n = body.get(field);
        if (n == null || !n.isIntegralNumber() || !n.canConvertToLong() || n.asLong() < minimum)
            throw NetworkInput.invalid();
        return n.asLong();
    }

    static PickupCalendar.Change change(HttpServletRequest request) {
        var body = NetworkInput.body(request, FIELDS);
        String operation = NetworkInput.string(body, "operation", 7);
        long station = number(body, "stationVersion", 1);
        long expected = number(body, "expectedVersion", 0);
        var date = date(NetworkInput.string(body, "date", 10));
        String reason = NetworkInput.reason(body);
        if (reason.isBlank() || reason.codePoints().anyMatch(Character::isISOControl)) throw NetworkInput.invalid();
        if ("CLOSURE".equals(operation)) {
            if (body.size() != 6 || !body.has("closed") || !body.get("closed").isBoolean()) throw NetworkInput.invalid();
            return new PickupCalendar.Closure(station, date, expected, reason, body.get("closed").asBoolean());
        }
        if (!"SLOT".equals(operation) || body.size() != 12 || body.has("closed") || !body.has("slotId"))
            throw NetworkInput.invalid();
        var id = body.get("slotId").isNull() ? null : NetworkInput.id(NetworkInput.string(body, "slotId", 36));
        var start = NetworkInput.time(body, "startsAt", false);
        var end = NetworkInput.time(body, "endsAt", false);
        long capacity = number(body, "capacity", 1);
        if (!start.isBefore(end) || (id == null) != (expected == 0) || capacity > Integer.MAX_VALUE)
            throw NetworkInput.invalid();
        return new PickupCalendar.Window(station, date, expected, reason, id,
            NetworkInput.string(body, "datasetVersion", 64), NetworkInput.string(body, "areaCode", 32),
            NetworkInput.string(body, "serviceCode", 32), start, end, (int) capacity);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String,String>> rejected(Exception error, HttpServletResponse response) {
        return NetworkErrors.response(error, response);
    }
}

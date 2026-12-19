package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** Real Station command on an already committed Courier confirmation and clerk scans. */
public final class StationHandbackReceiptPostgresCases {
    private StationHandbackReceiptPostgresCases() {}

    public record Recorded(UUID key, UUID id, UUID movement) {
        @Override public String toString() { return "HandbackReceipt[redacted]"; }
    }

    public static Recorded verify(DataSource source, StationHandbackScanPostgresCases.Transactions calls,
                              Designation original, UUID confirmation, List<UUID> scanned) {
        var mapper = JsonMapper.builder().build();
        var jdbc = new JdbcTemplate(source);
        var site = original.station().id();
        var key = UUID.randomUUID();
        var ids = scanned.stream().map(UUID::toString).sorted().toList();
        assertEquals(2, ids.size());
        class Receipts {
            JsonNode call(UUID operation, List<String> selection, boolean confirmed, boolean write, boolean rollback) {
                var payload = Map.of("confirmation", confirmation, "request", original.request().id(),
                        "requestVersion", original.request().version(), "stationVersion", original.station().version(),
                        "shipment", original.shipmentId(), "scanIds", selection, "confirmed", confirmed);
                var body = mapper.writeValueAsString(payload);
                return calls.execute(c -> {
                    var saved = jdbc.queryForObject("""
                            SELECT dispatch.station_handback_read(?,?,?,'TEST',?,'STATION_RECEIPT',
                                jsonb_build_object('key',?::uuid,'command',?::jsonb))::text
                            """, String.class, c.actor(), c.session(), c.version(), site, operation, body);
                    var read = mapper.readTree(saved);
                    if (!write) return read;
                    var command = jdbc.queryForObject("""
                            SELECT dispatch.station_handback_command(?,?,?,?,'TEST',?,?,'HANDBACK_CONFIRM',?::jsonb)::text
                            """, String.class, c.actor(), c.session(), c.version(), c.correlation(), site, operation, body);
                    var result = mapper.readTree(command);
                    var entry = result.get("entry");
                    assertEquals("RECORDED".equals(read.get("state").asString()), result.get("replayed").asBoolean());
                    if (result.get("replayed").asBoolean()) assertEquals(read.get("result"), entry);
                    else assertEquals(read.get("observedAt"), entry.get("confirmedAt"));
                    var movement = UUID.fromString(entry.get("movement").asString());
                    assertNotEquals(movement, UUID.fromString(entry.get("id").asString()));
                    assertEquals(2, entry.get("items").size());
                    var remaining = new java.util.HashSet<>(ids);
                    for (var item : entry.get("items")) {
                        assertTrue(remaining.remove(item.get("scan").asString()));
                        assertEquals(item.get("before").asLong()+1, item.get("after").asLong());
                    }
                    assertTrue(remaining.isEmpty());
                    assertEquals(2, jdbc.queryForObject("""
                            SELECT count(*) FROM dispatch.pilot_custody h JOIN dispatch.carrier_site s
                              ON h.current_site_code=s.code
                            WHERE s.id=? AND h.shipment_id=? AND h.current_holder_kind='SITE'
                              AND h.current_courier_id IS NULL AND h.current_movement_id=?
                            """, Integer.class, site, original.shipmentId(), movement));
                    if (rollback) throw new IllegalArgumentException("ROLLBACK_STATION");
                    return entry;
                });
            }
        }
        var receipts = new Receipts();
        for (var wrong : List.of(List.of(ids.getFirst()), List.of(ids.getLast(), ids.getLast()),
                List.of(ids.getFirst(), UUID.randomUUID().toString()))) {
            assertThrows(DataAccessException.class, () -> receipts.call(key, wrong, true, true, false));
        }
        assertThrows(DataAccessException.class, () -> receipts.call(key, ids, false, true, false));
        var failure = assertThrows(IllegalArgumentException.class, () -> receipts.call(key, ids, true, true, true));
        assertEquals("ROLLBACK_STATION", failure.getMessage());
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?
                  AND current_holder_kind='COURIER' AND current_courier_id=?
                """, Integer.class, original.shipmentId(), original.courierId()));
        assertEquals("VERIFIED_UNUSED", receipts.call(key, ids, true, false, false).get("state").asString());
        var receipt = receipts.call(key, ids, true, true, false);
        assertEquals(receipt, receipts.call(key, ids, true, false, false).get("result"));
        assertEquals(receipt, receipts.call(key, ids, true, true, false));
        assertThrows(DataAccessException.class, () -> receipts.call(UUID.randomUUID(), ids, true, true, false));
        return new Recorded(key, UUID.fromString(receipt.get("id").asString()),
                UUID.fromString(receipt.get("movement").asString()));
    }
}

package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** Uses a freshly admitted Station clerk after the two-parcel Courier confirmation committed. */
public final class StationHandbackScanPostgresCases {
    private StationHandbackScanPostgresCases() {}

    public record Clerk(UUID actor, UUID session, long version, UUID correlation) {
        @Override public String toString() { return "HandbackClerk[redacted]"; }
    }

    @FunctionalInterface
    public interface Transactions {
        JsonNode execute(Function<Clerk, JsonNode> work);
    }

    private static String digest(String label) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(label.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static List<UUID> verify(DataSource source, Transactions calls, Designation original,
                                    UUID confirmation, List<Label> labels) {
        return verifyRecorded(source, calls, original, confirmation, labels).stream().map(Scan::id).toList();
    }

    public static List<Scan> verifyRecorded(DataSource source, Transactions calls, Designation original,
                                            UUID confirmation, List<Label> labels) {
        var mapper = JsonMapper.builder().build();
        var jdbc = new JdbcTemplate(source);
        var site = original.station().id();
        assertEquals(2, labels.size());
        var first = labels.getFirst();
        var second = labels.getLast();
        assertNotEquals(first.parcelId(), second.parcelId());
        var clerk = new java.util.concurrent.atomic.AtomicReference<UUID>();
        class Scans {
            JsonNode call(UUID key, Label parcel, String barcode, boolean write, boolean rollback) {
                var payload = Map.of("confirmation", confirmation, "request", original.request().id(),
                        "requestVersion", original.request().version(), "stationVersion", original.station().version(),
                        "shipment", parcel.shipmentId(), "parcel", parcel.parcelId(), "labelSha256", digest(barcode));
                var body = mapper.writeValueAsString(payload);
                return calls.execute(c -> {
                    clerk.compareAndSet(null, c.actor());
                    assertEquals(clerk.get(), c.actor());
                    var saved = jdbc.queryForObject("""
                            SELECT dispatch.station_handback_read(?,?,?,'TEST',?,'SCAN_RECEIPT',
                                jsonb_build_object('key',?::uuid,'command',?::jsonb))::text
                            """, String.class, c.actor(), c.session(), c.version(), site, key, body);
                    var read = mapper.readTree(saved);
                    if (!write) return read;
                    var scan = UUID.randomUUID();
                    var command = jdbc.queryForObject("""
                            SELECT dispatch.station_handback_command(?,?,?,?,'TEST',?,?,'HANDBACK_SCAN',
                                ?::jsonb || jsonb_build_object('scan',?::uuid))::text
                            """, String.class, c.actor(), c.session(), c.version(), c.correlation(), site, key, body, scan);
                    var result = mapper.readTree(command);
                    if ("RECORDED".equals(read.get("state").asString())) {
                        assertTrue(result.get("replayed").asBoolean());
                        assertEquals(read.get("result"), result.get("entry"));
                    } else {
                        assertEquals("VERIFIED_UNUSED", read.get("state").asString());
                        assertFalse(result.get("replayed").asBoolean());
                        assertEquals(scan.toString(), result.get("entry").get("id").asString());
                        assertEquals(read.get("observedAt"), result.get("entry").get("scannedAt"));
                    }
                    if (rollback) throw new IllegalArgumentException("ROLLBACK_SCAN");
                    return result.get("entry");
                });
            }
        }
        var scans = new Scans();
        var key = UUID.randomUUID();
        assertThrows(DataAccessException.class, () -> scans.call(key, first, second.barcode(), true, false));
        var failed = assertThrows(IllegalArgumentException.class,
                () -> scans.call(key, first, first.barcode(), true, true));
        assertEquals("ROLLBACK_SCAN", failed.getMessage());
        assertEquals("VERIFIED_UNUSED", scans.call(key, first, first.barcode(), false, false).get("state").asString());
        var one = scans.call(key, first, first.barcode(), true, false);
        assertEquals(one, scans.call(key, first, first.barcode(), true, false));
        assertEquals(one, scans.call(key, first, first.barcode(), false, false).get("result"));
        assertThrows(DataAccessException.class, () -> scans.call(key, second, second.barcode(), true, false));
        assertThrows(DataAccessException.class, () -> scans.call(UUID.randomUUID(), first, first.barcode(), true, false));
        var two = scans.call(UUID.randomUUID(), second, second.barcode(), true, false);
        assertNotEquals(one.get("id"), two.get("id"));
        return List.of(recorded(original, confirmation, first, one, clerk.get()),
                recorded(original, confirmation, second, two, clerk.get()));
    }

    private static Scan recorded(Designation original, UUID confirmation, Label parcel, JsonNode row, UUID actor) {
        return new Scan(UUID.fromString(row.get("id").asString()), confirmation, original.station().id(), actor,
                new Binding(parcel.parcelId(), parcel.shipmentId()),
                java.time.Instant.parse(row.get("scannedAt").asString()), digest(parcel.barcode()));
    }
}

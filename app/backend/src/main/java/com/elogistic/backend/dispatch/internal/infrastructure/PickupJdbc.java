package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

final class PickupJdbc {
    private PickupJdbc() {}
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static void lock(JdbcTemplate jdbc, String key) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))", row -> {}, key);
    }

    static void lockLoad(JdbcTemplate jdbc, Snapshot selected) {
        lockParcels(jdbc, selected.parcels().stream().map(p -> p.parcelId()).toList());
    }

    static void lockParcels(JdbcTemplate jdbc, List<java.util.UUID> parcels) {
        // PostgreSQL and JdbcDeliveryAssignments use unsigned UUID order, unlike UUID.compareTo.
        for (String id : parcels.stream().map(java.util.UUID::toString).sorted().toList())
            lock(jdbc, "dispatch.delivery_assignment_revision/v1:" + id);
    }

    static byte[] digest(List<?> values) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsString(values).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("PICKUP_HASH_UNAVAILABLE", failure);
        }
    }
}

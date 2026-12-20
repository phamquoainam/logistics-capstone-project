package com.elogistic.backend.orders.internal.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

final class JdbcBookingTimestamp {
    private JdbcBookingTimestamp() {}

    static Instant resolve(JdbcTemplate jdbc, Instant requestedAt) {
        // Booking and its receipt cannot be dated after the source records PG writes next.
        // Keep the application timestamp when it is already within the database clock bound.
        Timestamp acceptedAt = jdbc.queryForObject(
            "SELECT LEAST(CAST(? AS timestamptz), pg_catalog.clock_timestamp())",
            Timestamp.class,
            Timestamp.from(requestedAt)
        );
        return Objects.requireNonNull(acceptedAt).toInstant();
    }
}

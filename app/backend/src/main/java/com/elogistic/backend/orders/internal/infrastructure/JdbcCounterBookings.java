package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CounterBookings;
import com.elogistic.backend.orders.api.CounterStationInputs;
import com.elogistic.backend.orders.internal.domain.ShippingPreparation;
import com.elogistic.backend.pricing.api.CounterQuotes;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.orders.internal.infrastructure.JdbcCounterBookingReads.resource;

/** Explicit TEST composition only. The immutable Shipment is the Booking receipt. */
public final class JdbcCounterBookings implements CounterBookings {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final CounterStationInputs verifier;
    private final CounterQuotes pricing;
    private final Freight freight;

    public JdbcCounterBookings(DataSource source, String environment, CounterStationInputs verifier,
                               CounterQuotes pricing, Freight freight) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.verifier = Objects.requireNonNull(verifier);
        this.pricing = Objects.requireNonNull(pricing);
        this.freight = Objects.requireNonNull(freight);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Receipt book(Access access, Command command, UUID requestId) {
        if (requestId == null || requestId.equals(new UUID(0,0))) throw unavailable();
        return process(access, command, requestId);
    }

    @Override public Receipt recover(Access access, Command original) {
        return process(access, original, null);
    }

    private Receipt process(Access access, Command command, UUID request) {
        var holder = resource(source);
        var connection = holder.getConnection();
        var selected = command.selection();
        try {
            var locked = access.lockCurrent(holder,command);
            var input = verifier.forPricing(selected,locked);
            var digest = digest(command, input);
            class Guard {
                private boolean active = true;
                void check(Object physical) {
                    if (!active || physical != holder || resource(source) != holder || holder.getConnection() != connection)
                        throw unavailable();
                    var current = access.lockCurrent(holder,command);
                    if (resource(source) != holder || holder.getConnection() != connection
                            || !locked.keyId().equals(current.keyId())
                            || !MessageDigest.isEqual(locked.digest(),current.digest())) throw unavailable();
                }
            }
            var guard = new Guard();
            try {
                guard.check(holder);
                var existing = jdbc.query("""
                        SELECT id,quote_id,total_vnd,created_at,counter_command_digest,counter_input_fingerprint,
                               counter_operation_key,counter_transaction_id,counter_transaction_version,
                               counter_operator_id,counter_site_id,counter_site_version,
                               xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid AS committed
                          FROM orders.pilot_shipment
                         WHERE owner_type='WALK_IN' AND (counter_transaction_id=?
                            OR (counter_operator_id=? AND counter_operation_key=?))
                        """, (rs,n) -> {
                    if (!command.key().equals(rs.getObject("counter_operation_key",UUID.class))
                            || !command.quote().equals(rs.getObject("quote_id",UUID.class))
                            || !input.transaction().equals(rs.getObject("counter_transaction_id",UUID.class))
                            || input.version()!=rs.getLong("counter_transaction_version")
                            || !input.operator().equals(rs.getObject("counter_operator_id",UUID.class))
                            || !input.station().equals(rs.getObject("counter_site_id",UUID.class))
                            || input.stationVersion()!=rs.getLong("counter_site_version")
                            || !MessageDigest.isEqual(digest,rs.getBytes("counter_command_digest"))
                            || !MessageDigest.isEqual(input.inputMac(),rs.getBytes("counter_input_fingerprint")))
                        throw new IllegalStateException("COUNTER_BOOKING_CONFLICT");
                    if (!rs.getBoolean("committed")) throw unavailable();
                    return new Bound(rs.getObject("id",UUID.class),rs.getLong("total_vnd"),
                            rs.getTimestamp("created_at").toInstant());
                },input.transaction(),input.operator(),command.key());
                Bound bound;
                if (existing.isEmpty()) {
                    if (request == null) throw unavailable();
                    var id = UUID.randomUUID();
                    var consumed = pricing.consume(physical -> {
                        guard.check(physical);
                        return input;
                    }, command.quote(), id);
                    guard.check(holder);
                    bound = insert(command, input, digest, locked.keyId(), id, consumed);
                } else {
                    if (existing.size()!=1) throw unavailable();
                    bound = existing.getFirst();
                }
                var obligation = freight.unpaid(input, bound.id(), command.quote(), bound.total(),
                        bound.at(), request, !existing.isEmpty(), guard::check);
                guard.check(holder);
                if (obligation == null || obligation.equals(new UUID(0,0))) throw unavailable();
                return new Receipt(bound.id(),command.quote(),obligation,bound.total(),bound.at());
            } finally {
                guard.active = false;
            }
        } catch (RuntimeException failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private record Bound(UUID id, long total, Instant at) {}

    private Bound insert(Command command, CounterQuotes.Input input, byte[] digest, String kid, UUID id,
                         CounterQuotes.Consumption consumed) {
        var selected = command.selection();
        var normalized = ShippingPreparation.normalize(selected.snapshot());
        var q = consumed.receipt();
        var at = consumed.consumedAt();
        if (!command.quote().equals(q.id()) || at.isBefore(q.issuedAt()) || !at.isBefore(q.expiresAt())
                || q.totalVnd()<1 || q.lines().size()!=normalized.parcels().size()) throw unavailable();
        var snapshot = JSON.createObjectNode();
        snapshot.put("id",q.id().toString()).put("consumedBy",id.toString()).put("totalVnd",q.totalVnd())
                .put("tariffVersion",q.tariffVersion()).put("taxTreatment","SIMULATION_NOT_TAX_INVOICE")
                .put("createdAt",q.issuedAt().toString()).put("expiresAt",q.expiresAt().toString())
                .put("ordinaryGoodsConfirmed",true).put("nonCod",true).put("service",selected.service())
                .put("counterInputKeyId",kid);
        snapshot.set("route", JSON.valueToTree(input.route()));
        snapshot.set("parcels", JSON.valueToTree(input.parcels()));
        snapshot.set("feeLines", JSON.valueToTree(q.lines()));
        if (jdbc.update("""
                INSERT INTO orders.pilot_shipment(id,owner_type,code,draft_version,booking_state,carrier_state,
                    draft_snapshot,quote_snapshot,quote_id,total_vnd,created_at,counter_transaction_id,
                    counter_transaction_version,counter_site_id,counter_site_version,counter_operator_id,
                    counter_input_fingerprint,counter_operation_key,counter_command_digest)
                VALUES (?,'WALK_IN',?,?,'CONFIRMED','NOT_ACCEPTED',?::jsonb,?::jsonb,?,?,?,?,?,?,?,?,?,?,?)
                """, id,"AP-SIM-"+id.toString().replace("-",""),input.version(),JSON.writeValueAsString(normalized),
                JSON.writeValueAsString(snapshot),q.id(),q.totalVnd(),Timestamp.from(at),input.transaction(),
                input.version(),input.station(),input.stationVersion(),input.operator(),input.inputMac(),
                command.key(),digest) != 1) throw unavailable();
        int number = 0;
        for (var p : normalized.parcels()) {
            if (jdbc.update("""
                    INSERT INTO orders.pilot_parcel(id,shipment_id,parcel_number,description,quantity,weight_grams,
                        length_mm,width_mm,height_mm,declared_value_vnd) VALUES (?,?,?,?,?,?,?,?,?,?)
                    """,UUID.randomUUID(),id,++number,p.description(),p.quantity(),p.weightGrams(),p.lengthMm(),
                    p.widthMm(),p.heightMm(),p.declaredValueVnd()) != 1) throw unavailable();
        }
        return new Bound(id,q.totalVnd(),at);
    }

    private static byte[] digest(Command c, CounterQuotes.Input input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(List.of(
                    "J3_STATION_BOOKING_V1", c.key(), c.quote(), input.inputMac())));
        } catch (java.security.NoSuchAlgorithmException error) {
            throw unavailable();
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COUNTER_BOOKING_UNAVAILABLE");
    }
}

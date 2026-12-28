package com.elogistic.backend.pricing.internal.infrastructure;

import com.elogistic.backend.pricing.api.CounterQuotes;
import com.elogistic.backend.pricing.api.PilotQuoteFailure;
import com.elogistic.backend.pricing.api.PilotQuotes;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy;
import com.elogistic.backend.pricing.internal.domain.RoadTariffCalculation;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.pricing.api.PilotQuoteFailure.Code.*;
import static com.elogistic.backend.pricing.internal.infrastructure.JdbcCounterQuoteReads.resource;

/** Isolated J3 Station. No Spring registration, Customer account or implicit key ring. */
public final class JdbcCounterQuotes implements CounterQuotes {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final JdbcPilotQuoteStore tariff;

    public JdbcCounterQuotes(DataSource source, String environment, Map<String,byte[]> keys, String active) {
        if (!"TEST".equals(environment)) throw new PilotQuoteFailure(PILOT_DISABLED);
        this.source = Objects.requireNonNull(source);
        tariff = new JdbcPilotQuoteStore(source, keys, active);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Receipt issue(Access access, UUID key) {
        return admitted(access, key, input -> {
            var existing = lookup(input, key, false);
            if (existing != null) return existing;
            var issued = jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
            var rules = tariff.rules(issued);
            var route = input.route();
            var lines = RoadTariffCalculation.calculate(rules, route.classification(), input.parcels());
            long total = lines.stream().mapToLong(PilotQuotes.Line::feeVnd).reduce(0, Math::addExact);
            var receipt = new Receipt(UUID.randomUUID(), rules.version(), lines, total,
                    issued, issued.plusSeconds(rules.ttlSeconds()));
            var kid = tariff.activeKey();
            int inserted = jdbc.update("""
                INSERT INTO pricing.pilot_quote(id,owner_type,draft_version,tariff_version,coverage_version,
                    origin_code,destination_code,classification,ordinary_goods_confirmed,drop_off_code,
                    parcel_facts,fee_lines,total_vnd,created_at,expires_at,operation_key,fingerprint_key_id,
                    fingerprint,counter_transaction_id,counter_transaction_version,counter_site_id,
                    counter_site_version,counter_operator_id,counter_input_fingerprint)
                VALUES (?,'WALK_IN',?,?,?,?,?,?,true,?,?::jsonb,?::jsonb,?,?,?,?,?,?,?,?,?,?,?,?)
                """, receipt.id(), input.version(), rules.version(), route.datasetVersion(), route.originCode(),
                    route.destinationCode(), route.classification(), route.dropOffCode(),
                    JSON.writeValueAsString(input.parcels()), JSON.writeValueAsString(lines), total,
                    Timestamp.from(issued), Timestamp.from(receipt.expiresAt()), key, kid, digest(kid, input, key),
                    input.transaction(), input.version(), input.station(), input.stationVersion(),
                    input.operator(), input.inputMac());
            if (inserted != 1) throw new PilotQuoteFailure(PRECONDITION_STALE);
            return receipt;
        });
    }

    @Override public Receipt recover(Access access, UUID key) {
        return admitted(access, key, input -> {
            var receipt = lookup(input, key, false);
            if (receipt == null) throw new PilotQuoteFailure(RESOURCE_NOT_FOUND);
            return receipt;
        });
    }

    @Override public Consumption consume(Access access, UUID quote, UUID shipment) {
        requireId(shipment);
        return admitted(access, quote, input -> {
            var receipt = lookup(input, quote, true);
            if (receipt == null) throw new PilotQuoteFailure(RESOURCE_NOT_FOUND);
            var updates = jdbc.query("""
                UPDATE pricing.pilot_quote SET consumed_by=?,consumed_at=clock_timestamp()
                 WHERE id=? AND owner_type='WALK_IN' AND consumed_by IS NULL
                   AND created_at<=clock_timestamp() AND expires_at>clock_timestamp()
                RETURNING consumed_at
                """, (rs,n) -> rs.getTimestamp(1).toInstant(), shipment, quote);
            if (updates.size() != 1) throw new PilotQuoteFailure(QUOTE_EXPIRED);
            return new Consumption(receipt, updates.getFirst());
        });
    }

    private Receipt lookup(Input input, UUID selector, boolean consume) {
        String sql = """
                SELECT id, tariff_version, fee_lines, total_vnd, created_at, expires_at, operation_key,
                       fingerprint_key_id, fingerprint, counter_input_fingerprint, consumed_by,
                       counter_transaction_id, counter_transaction_version, counter_site_id, counter_site_version,
                       coverage_version, origin_code, destination_code, classification, drop_off_code, parcel_facts
                  FROM pricing.pilot_quote
                 WHERE owner_type='WALK_IN' AND counter_operator_id=? AND ordinary_goods_confirmed IS TRUE
                """ + (consume ? " AND id=? FOR UPDATE" : " AND operation_key=?");
        return jdbc.query(sql, rs -> {
            if (!rs.next()) return null;
            var key = rs.getObject("operation_key", UUID.class);
            var route = new PilotQuotes.Route(rs.getString("coverage_version"), rs.getString("origin_code"),
                    rs.getString("destination_code"), rs.getString("classification"), rs.getString("drop_off_code"));
            if (!input.transaction().equals(rs.getObject("counter_transaction_id", UUID.class))
                    || input.version() != rs.getLong("counter_transaction_version")
                    || !input.station().equals(rs.getObject("counter_site_id", UUID.class))
                    || input.stationVersion() != rs.getLong("counter_site_version")
                    || !input.route().equals(route)
                    || !input.parcels().equals(List.of(JSON.readValue(rs.getString("parcel_facts"), PilotQuotes.Parcel[].class)))
                    || !MessageDigest.isEqual(input.inputMac(), rs.getBytes("counter_input_fingerprint"))
                    || !MessageDigest.isEqual(digest(rs.getString("fingerprint_key_id"), input, key), rs.getBytes("fingerprint")))
                throw new PilotQuoteFailure(consume ? RESOURCE_NOT_FOUND : IDEMPOTENCY_CONFLICT);
            if (consume && rs.getObject("consumed_by") != null) throw new PilotQuoteFailure(QUOTE_CONSUMED);
            var receipt = new Receipt(rs.getObject("id", UUID.class), rs.getString("tariff_version"),
                    List.of(JSON.readValue(rs.getString("fee_lines"), PilotQuotes.Line[].class)),
                    rs.getLong("total_vnd"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant());
            var issued = tariff.issuedRules(receipt.tariffVersion(), receipt.issuedAt()).orElseThrow(
                    () -> new PilotQuoteFailure(PRECONDITION_STALE));
            if (rs.next() || !QuoteSnapshotPolicy.valid(issued, route.classification(), receipt.issuedAt(),
                    receipt.expiresAt(), input.parcels(), receipt.lines(), receipt.totalVnd(), issued.taxTreatment()))
                throw new PilotQuoteFailure(PRECONDITION_STALE);
            return receipt;
        }, input.operator(), selector);
    }

    private byte[] digest(String kid, Input input, UUID key) {
        return tariff.fingerprint(kid, input.transaction(), "J3_STATION_QUOTE_V1\n" +
                JSON.writeValueAsString(List.of(key, input.version(), input.station(), input.stationVersion(),
                        input.operator(), input.route(), input.parcels(), input.inputMac())));
    }

    private <T> T admitted(Access access, UUID selector, Function<Input, T> operation) {
        requireId(selector);
        var holder = resource(source);
        var connection = holder.getConnection();
        try {
            var input = Objects.requireNonNull(access.requireCurrent(holder));
            if (resource(source) != holder || holder.getConnection() != connection)
                throw new PilotQuoteFailure(PRECONDITION_STALE);
            var receipt = operation.apply(input);
            var current = access.requireCurrent(holder);
            var kid = tariff.activeKey();
            if (resource(source) != holder || holder.getConnection() != connection
                    || !MessageDigest.isEqual(digest(kid, input, selector), digest(kid, current, selector)))
                throw new PilotQuoteFailure(PRECONDITION_STALE);
            return receipt;
        } catch (RuntimeException failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private static void requireId(UUID value) {
        if (value == null || value.equals(new UUID(0,0))) throw new PilotQuoteFailure(VALIDATION_FAILED);
    }
}

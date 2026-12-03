package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Unwired owner projection; Pricing metadata uses its public port, never private SQL. */
public final class JdbcStationParcelRoutingReads implements StationParcelRoutingReads {
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final StationParcelReads parcels;
    private final HistoricalTariffServices tariffs;
    private final boolean enabled;

    public JdbcStationParcelRoutingReads(DataSource source, StationParcelReads parcels,
                                         HistoricalTariffServices tariffs, boolean enabled) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.parcels = Objects.requireNonNull(parcels);
        this.tariffs = Objects.requireNonNull(tariffs);
        this.enabled = enabled;
    }

    @Override public Routing get(StationParcelReads.Access access, StationParcelReads.Binding binding) {
        Object physical = TransactionSynchronizationManager.getResource(source);
        if (!enabled || access == null || binding == null
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !(physical instanceof ConnectionHolder)) throw unavailable();
        access.requireCurrent(physical);
        // Reuse original Orders parcel-event binding and complete acceptance checks.
        var before = parcel(access, binding);
        var rows = jdbc.query("SELECT s.quote_id,CAST(s.quote_snapshot AS VARCHAR) FROM orders.pilot_shipment s "
            + "JOIN orders.pilot_parcel p ON p.shipment_id=s.id WHERE p.id=? AND s.id=? AND s.booking_state='CONFIRMED'",
            (r,n) -> snapshot(r.getObject(1, UUID.class), r.getString(2)), binding.parcelId(), binding.shipmentId());
        if (rows.size() != 1) throw unavailable();
        var booked = rows.getFirst();
        // Quote JSON has no service: resolve the exact immutable tariff, never a current price.
        var service = tariffs.get(access::requireCurrent, booked.tariffVersion());
        if (service == null || !booked.tariffVersion().equals(service.tariffVersion())
                || service.serviceCode() == null || !service.serviceCode().matches("[A-Z][A-Z0-9_]{0,31}")) throw unavailable();
        var after = parcel(access, binding);
        if (!before.equals(after)) throw unavailable();
        access.requireCurrent(physical);
        return new Routing(binding.parcelId(), binding.shipmentId(), service.serviceCode(),
            booked.datasetVersion(), booked.originCode(), booked.destinationCode(),
            booked.classification(), booked.dropOffCode(), after.handlingVersion());
    }

    private StationParcelReads.Parcel parcel(StationParcelReads.Access access, StationParcelReads.Binding binding) {
        var rows = parcels.get(access, List.of(binding));
        if (rows == null || rows.size() != 1) throw unavailable();
        var row = rows.getFirst();
        if (row == null || !Objects.equals(binding.parcelId(), row.parcelId())
                || !Objects.equals(binding.shipmentId(), row.shipmentId()) || row.handlingVersion() < 1) throw unavailable();
        return row;
    }

    private record Booked(String tariffVersion, String datasetVersion, String originCode,
                          String destinationCode, String classification, String dropOffCode) {}

    private static Booked snapshot(UUID quote, String raw) {
        try {
            JsonNode root = JSON.readTree(raw);
            if (root == null || !root.isObject() || quote == null || quote.equals(new UUID(0,0))
                    || !quote.toString().equals(text(root,"id",36))) throw unavailable();
            var route = root.get("route");
            if (route == null || !route.isObject() || !route.propertyNames().equals(Set.of(
                    "datasetVersion","originCode","destinationCode","classification","dropOffCode"))) throw unavailable();
            String classification = text(route,"classification",8);
            if (!Set.of("INTRA","INTER").contains(classification)) throw unavailable();
            return new Booked(text(root,"tariffVersion",64), text(route,"datasetVersion",64),
                text(route,"originCode",32), text(route,"destinationCode",32), classification, text(route,"dropOffCode",32));
        } catch (RuntimeException malformed) { throw unavailable(); }
    }

    private static String text(JsonNode node, String field, int maximum) {
        var value = node.get(field);
        if (value == null || !value.isString()) throw unavailable();
        String text = value.asString();
        if (text.length() > maximum || !text.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) throw unavailable();
        return text;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("STATION_PARCEL_ROUTING_UNAVAILABLE");
    }
}

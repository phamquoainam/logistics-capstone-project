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

/** Owning immutable projection; Pricing metadata uses its public port, never private SQL. */
public final class JdbcStationParcelRoutingReads implements StationParcelRoutingReads {
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final StationParcelReads parcels;
    private final HistoricalTariffServices tariffs;
    private final boolean enabled;
    private final boolean tripEnabled;

    public JdbcStationParcelRoutingReads(DataSource source, StationParcelReads parcels,
                                         HistoricalTariffServices tariffs, boolean enabled) {
        this(source, parcels, tariffs, enabled, false);
    }

    /** Independent default-off Trip projection; never relax the legacy Inventory gate. */
    public JdbcStationParcelRoutingReads(DataSource source, StationParcelReads parcels,
                                         HistoricalTariffServices tariffs, boolean enabled, boolean tripEnabled) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.parcels = Objects.requireNonNull(parcels);
        this.tariffs = Objects.requireNonNull(tariffs);
        this.enabled = enabled;
        this.tripEnabled = tripEnabled;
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
            (r,n) -> decode(r.getObject(1, UUID.class), r.getString(2),()->parcels.pickupOrigin(access,binding).stationCode()),
            binding.parcelId(), binding.shipmentId());
        if (rows.size() != 1) throw unavailable();
        var booked = rows.getFirst();
        // Quote JSON has no service: resolve the exact immutable tariff, never a current price.
        var service = tariffs.get(access::requireCurrent, booked.tariffVersion());
        if (service == null || !booked.tariffVersion().equals(service.tariffVersion())
                || booked.pickupService()!=null && !booked.pickupService().equals(service.serviceCode())
                || service.serviceCode() == null || !service.serviceCode().matches("[A-Z][A-Z0-9_]{0,31}")) throw unavailable();
        var after = parcel(access, binding);
        if (!before.equals(after)) throw unavailable();
        access.requireCurrent(physical);
        return new Routing(binding.parcelId(), binding.shipmentId(), service.serviceCode(),
            booked.datasetVersion(), booked.originCode(), booked.destinationCode(),
            booked.classification(), booked.dropOffCode(), after.handlingVersion());
    }

    private Object tripCurrent(TripAccess access) {
        Object physical = TransactionSynchronizationManager.getResource(source);
        if (!tripEnabled || access == null || !TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),
                    java.sql.Connection.TRANSACTION_READ_COMMITTED)
                || !(physical instanceof ConnectionHolder holder)) throw unavailable();
        try {
            if (holder.getConnection().getAutoCommit()
                    || holder.getConnection().getTransactionIsolation() != java.sql.Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (java.sql.SQLException closed) { throw unavailable(); }
        access.requireCurrent(physical);
        if (TransactionSynchronizationManager.getResource(source) != physical) throw unavailable();
        return physical;
    }

    private void tripRecheck(TripAccess access, Object physical, java.sql.Connection connection,
                             List<StationParcelReads.Binding> bindings) {
        if (tripCurrent(access) != physical || ((ConnectionHolder) physical).getConnection() != connection)
            throw unavailable();
        bindings.forEach(access::requireTripBinding);
        if (tripCurrent(access) != physical || ((ConnectionHolder) physical).getConnection() != connection)
            throw unavailable();
    }

    @Override public List<BookedRouting> bookedForTrip(TripAccess access, List<StationParcelReads.Binding> bindings) {
        Object physical = tripCurrent(access);
        var connection = ((ConnectionHolder) physical).getConnection();
        if (bindings == null || bindings.isEmpty() || bindings.size() > 100) throw invalid();
        var refs = new java.util.ArrayList<StationParcelReads.Binding>();
        var unique = new java.util.HashSet<UUID>();
        for (var binding : bindings) {
            if (binding == null || !id(binding.parcelId()) || !id(binding.shipmentId())
                    || !unique.add(binding.parcelId())) throw invalid();
            refs.add(binding);
        }
        tripRecheck(access, physical, connection, refs);
        var before = tripRows(refs);
        var services = new java.util.HashMap<String, HistoricalTariffServices.Service>();
        var byVersion = new java.util.LinkedHashMap<String, List<StationParcelReads.Binding>>();
        for (var booked : before) byVersion.computeIfAbsent(booked.booked().tariffVersion(),
            ignored -> new java.util.ArrayList<>()).add(booked.binding());
        for (var entry : byVersion.entrySet()) {
            tripRecheck(access, physical, connection, entry.getValue());
            String version = entry.getKey();
            var service = tariffs.get(access::requireCurrent, version);
            if (service == null || !version.equals(service.tariffVersion())
                    || service.serviceCode() == null || !service.serviceCode().matches("[A-Z][A-Z0-9_]{0,31}"))
                throw unavailable();
            services.put(version, service);
            tripRecheck(access, physical, connection, entry.getValue());
        }
        if (!before.equals(tripRows(refs))) throw unavailable();
        tripRecheck(access, physical, connection, refs);
        return before.stream().map(row -> new BookedRouting(row.binding().parcelId(), row.binding().shipmentId(),
            services.get(row.booked().tariffVersion()).serviceCode(), row.booked().datasetVersion(),
            row.booked().originCode(), row.booked().destinationCode(), row.booked().classification(),
            row.booked().dropOffCode())).toList();
    }

    private record TripBooked(StationParcelReads.Binding binding, UUID quoteId, Booked booked) {}
    private List<TripBooked> tripRows(List<StationParcelReads.Binding> refs) {
        var args = new java.util.ArrayList<Object>();
        refs.forEach(ref -> { args.add(ref.parcelId()); args.add(ref.shipmentId()); });
        String predicates = String.join(" OR ", java.util.Collections.nCopies(refs.size(), "(p.id=? AND s.id=?)"));
        var rows = jdbc.query("SELECT p.id,s.id,s.quote_id,CAST(s.quote_snapshot AS VARCHAR) "
            + "FROM orders.pilot_shipment s JOIN orders.pilot_parcel p ON p.shipment_id=s.id "
            + "WHERE s.booking_state='CONFIRMED' AND (" + predicates + ")",
            statement -> {
                statement.setQueryTimeout(3);
                for (int i = 0; i < args.size(); i++) statement.setObject(i + 1, args.get(i));
            }, (r,n) -> new TripBooked(new StationParcelReads.Binding(r.getObject(1, UUID.class), r.getObject(2, UUID.class)),
                r.getObject(3, UUID.class), snapshot(r.getObject(3, UUID.class), r.getString(4))));
        var byId = new java.util.HashMap<UUID, TripBooked>();
        for (var row : rows) if (byId.put(row.binding().parcelId(), row) != null) throw unavailable();
        if (byId.size() != refs.size()) throw unavailable();
        var ordered = new java.util.ArrayList<TripBooked>();
        for (var ref : refs) {
            var row = byId.get(ref.parcelId());
            if (row == null || !ref.equals(row.binding())) throw unavailable();
            ordered.add(row);
        }
        return List.copyOf(ordered);
    }

    private static boolean id(UUID id) { return id != null && !id.equals(new UUID(0,0)); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("STATION_PARCEL_BINDING_INVALID"); }

    private StationParcelReads.Parcel parcel(StationParcelReads.Access access, StationParcelReads.Binding binding) {
        var rows = parcels.get(access, List.of(binding));
        if (rows == null || rows.size() != 1) throw unavailable();
        var row = rows.getFirst();
        if (row == null || !Objects.equals(binding.parcelId(), row.parcelId())
                || !Objects.equals(binding.shipmentId(), row.shipmentId()) || row.handlingVersion() < 1) throw unavailable();
        return row;
    }

    record Booked(String tariffVersion, String datasetVersion, String originCode,
                          String destinationCode, String classification, String dropOffCode, String pickupService) {}

    static Booked snapshot(UUID quote, String raw) {
        return decode(quote,raw,null);
    }

    private static Booked decode(UUID quote,String raw,java.util.function.Supplier<String> pickupOrigin) {
        try {
            JsonNode root = JSON.readTree(raw);
            if (root == null || !root.isObject() || quote == null || quote.equals(new UUID(0,0))
                    || !quote.toString().equals(text(root,"id",36))) throw unavailable();
            var route = root.get("route");
            if (route == null || !route.isObject() || !route.propertyNames().equals(Set.of(
                    "datasetVersion","originCode","destinationCode","classification","dropOffCode"))) throw unavailable();
            String classification = text(route,"classification",8);
            if (!Set.of("INTRA","INTER","LOCAL").contains(classification)) throw unavailable();
            var pickup=root.get("pickupSelection");
            if (pickup!=null && (!route.get("dropOffCode").isNull() || pickupOrigin==null
                    || !"TEST".equals(text(pickup,"environment",8))
                    || !text(route,"originCode",32).equals(text(pickup,"areaCode",32)))) throw unavailable();
            return new Booked(text(root,"tariffVersion",64), text(route,"datasetVersion",64),
                text(route,"originCode",32), text(route,"destinationCode",32), classification,
                pickup==null ? text(route,"dropOffCode",32) : pickupOrigin.get(),
                pickup==null ? null : text(pickup,"serviceCode",32));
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

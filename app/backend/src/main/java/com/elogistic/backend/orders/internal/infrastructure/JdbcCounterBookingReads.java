package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.orders.api.CounterStationLabels;
import com.elogistic.backend.orders.api.PilotShipments;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.CounterStationInputs;
import com.elogistic.backend.orders.api.ShippingDrafts;
import com.elogistic.backend.pricing.api.PilotQuotes;
import tools.jackson.databind.json.JsonMapper;
import java.sql.Connection;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** TEST only. The issuer holds the Station and counter locks and rechecks admission through commit.
 * Orders reads only immutable receipt and parcel identities, and verifies the snapshot MAC without disclosing contact data. */
public final class JdbcCounterBookingReads implements CounterBookingReads, CounterStationLabels {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final CounterStationInputs verification;

    public JdbcCounterBookingReads(DataSource source, String environment, CounterStationInputs verification) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.verification = Objects.requireNonNull(verification);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    private record Verified(Booking booking, String code, CounterStationInputs.Selection selected) {
        @Override public String toString() { return "VerifiedCounterBooking[redacted]"; }
    }

    @Override public Booking confirmed(CounterBookingReads.Access access, Scope issued) {
        return load(access,issued).booking();
    }

    @Override public byte[] render(CounterStationLabels.Access access, Booking expected) {
        if (expected==null || access==null) throw unavailable();
        var holder=resource(source);
        var connection=holder.getConnection();
        var verified=load(access,expected.scope());
        var booked=verified.booking();
        if (!booked.equals(expected) || !booked.nonCod() || !booked.ordinaryGoods()
                || !"ROAD_STANDARD".equals(verified.selected().service())
                || !("AP-SIM-"+booked.shipment().toString().replace("-","")).equals(verified.code()))
            throw unavailable();
        access.requireLabel(holder,booked);
        if (resource(source)!=holder || holder.getConnection()!=connection) throw unavailable();
        var input=verified.selected().snapshot();
        var parcels=new java.util.ArrayList<PilotShipments.Parcel>();
        for (var binding:booked.parcels()) {
            int index=parcels.size();
            parcels.add(new PilotShipments.Parcel(binding.parcelId(),index+1,input.parcels().get(index)));
        }
        byte[] bytes=new PilotLabelRenderer().renderStation(verified.code(),input,verified.selected().route(),parcels);
        try {
            access.requireBooking(holder,booked.scope());
            if (resource(source)!=holder || holder.getConnection()!=connection) throw unavailable();
            access.requireLabel(holder,booked);
            if (resource(source)!=holder || holder.getConnection()!=connection) throw unavailable();
            return bytes;
        } catch (RuntimeException | Error failure) {
            java.util.Arrays.fill(bytes,(byte)0);
            throw failure;
        }
    }

    private Verified load(CounterBookingReads.Access access, Scope issued) {
        if (access == null || issued == null || !(issued.counter() instanceof Station station)) throw unavailable();
        var holder = resource(source);
        var connection = holder.getConnection();
        access.requireBooking(holder, issued);
        if (resource(source) != holder || holder.getConnection() != connection) throw unavailable();
        var tx = issued.transaction();
        var site = station.station();
        var result = jdbc.query("""
            SELECT s.id,s.quote_id,s.total_vnd,s.created_at,
                   jsonb_array_length(s.draft_snapshot->'parcels') AS expected,p.id,p.parcel_number,
                   s.counter_input_fingerprint,s.quote_snapshot,s.draft_snapshot,s.code
              FROM orders.pilot_shipment s JOIN orders.pilot_parcel p ON p.shipment_id=s.id
             WHERE s.owner_type='WALK_IN' AND s.booking_state='CONFIRMED'
               AND s.counter_transaction_id=? AND s.counter_transaction_version=?
               AND s.counter_site_id=? AND s.counter_site_version=? AND s.counter_operator_id=?
               AND s.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND p.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
             ORDER BY p.parcel_number
            """, rs -> {
            if (!rs.next()) throw unavailable();
            var shipment = rs.getObject(1, UUID.class);
            var code = rs.getString(11);
            var quote = rs.getObject(2, UUID.class);
            long amount = rs.getLong(3);
            var booked = rs.getTimestamp(4).toInstant();
            int expected = rs.getInt(5);
            var snapshot = JSON.readTree(rs.getString(9));
            if (!snapshot.path("ordinaryGoodsConfirmed").isBoolean() || !snapshot.path("nonCod").isBoolean()
                    || !snapshot.path("service").isString() || !snapshot.path("counterInputKeyId").isString())
                throw unavailable();
            var input = new CounterStationInputs.Selection(issued,
                    JSON.treeToValue(snapshot.path("route"), PilotQuotes.Route.class),
                    snapshot.path("service").asString(), snapshot.path("ordinaryGoodsConfirmed").asBoolean(),
                    snapshot.path("nonCod").asBoolean(), JSON.readValue(rs.getString(10), ShippingDrafts.Input.class));
            verification.verify(input, new CounterStationInputs.Fingerprint(
                    snapshot.path("counterInputKeyId").asString(), rs.getBytes(8)));
            var parcels = new java.util.ArrayList<Binding>();
            do {
                if (!shipment.equals(rs.getObject(1, UUID.class)) || rs.getInt(7) != parcels.size() + 1)
                    throw unavailable();
                parcels.add(new Binding(rs.getObject(6, UUID.class), shipment));
            } while (rs.next());
            if (parcels.size() != expected) throw unavailable();
            return new Verified(new Booking(issued, quote, shipment, amount, input.ordinaryGoods(), input.nonCod(),
                    booked, parcels),code,input);
        }, tx.id(), tx.version(), site.id(), site.version(), issued.operator());
        access.requireBooking(holder, issued);
        if (resource(source) != holder || holder.getConnection() != connection) throw unavailable();
        return result;
    }

    static ConnectionHolder resource(DataSource source) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw unavailable();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (java.sql.SQLException e) {
            throw unavailable();
        }
        return holder;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COUNTER_BOOKING_UNAVAILABLE");
    }
}

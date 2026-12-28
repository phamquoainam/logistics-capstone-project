package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationIntake;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.CounterBookingReads.Booking;
import com.elogistic.backend.orders.api.CounterBookingReads.Station;
import com.elogistic.backend.orders.api.CounterStationIntake;
import com.elogistic.backend.orders.api.PilotHandlingFailure;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** TEST adapter. Dispatch owns the writes. An unknown outcome permits only receipt lookup. */
public final class IsolatedCounterIntake {
    private final JdbcStationIntake intake;
    private final JdbcTemplate db;
    private final CounterStationIntake orders;

    public IsolatedCounterIntake(DataSource source, Clock clock, OperationalStaffAdmission identity,
                                 CounterStationIntake orders) {
        this.intake = new JdbcStationIntake(source,clock,true,"TEST",identity);
        this.db = new JdbcTemplate(source);
        this.orders = orders;
    }

    public void lockStation(Context ctx, UUID station) {
        // Acquire the exclusive network lock before V98's shared revision lock.
        intake.require(ctx,station);
    }

    private UUID station(Context ctx, Booking booking, String code) {
        var scope = booking.scope();
        if (!(scope.counter() instanceof Station point) || !scope.operator().equals(ctx.actor().accountId())
                || !booking.nonCod() || !booking.ordinaryGoods()) throw denied();
        var station = point.station();
        if (intake.sites(ctx).stream().noneMatch(s -> station.id().equals(s.id())
                && station.version() == s.version() && s.code().equals(code))) throw denied();
        return station.id();
    }

    public StationIntake.Scan scan(Context ctx, CounterStationIntake.Access admission, Booking booking,
                                   String code, String barcode, UUID key, boolean recovery) {
        var site = station(ctx,booking,code);
        if (!recovery) return intake.scanWalkIn(ctx,site,booking,orders,admission,barcode,key);
        var parcel = orders.resolve(admission,booking,barcode);
        var saved = intake.receipt(ctx,site,key);
        if (!"SCAN".equals(saved.operation()) || !booking.shipment().equals(saved.shipmentId())
                || !booking.parcels().contains(parcel)) throw denied();
        return intake.scans(ctx,site,booking.shipment()).stream()
                .filter(scan -> saved.targetId().equals(scan.id()) && parcel.parcelId().equals(scan.parcelId())
                        && barcode.equals(scan.barcode()) && code.equals(scan.stationCode()))
                .findFirst().orElseThrow(() -> new PilotHandlingFailure(PilotHandlingFailure.Code.IDEMPOTENCY_CONFLICT));
    }

    public StationIntake.Receipt recover(Context ctx, Booking booking, String code, UUID key, List<UUID> scanIds) {
        var site = station(ctx,booking,code);
        var saved = intake.receipt(ctx,site,key);
        if (!"ACCEPT".equals(saved.operation()) || !booking.shipment().equals(saved.shipmentId())) throw denied();
        requireCustody(ctx,booking,code,saved.targetId(),scanIds);
        return saved;
    }

    public StationIntake.Acceptance accept(Context ctx, CounterStationIntake.Access admission, Booking booking,
                                           String code, List<UUID> scans, String inspection, UUID key) {
        var site = station(ctx,booking,code);
        var selected = List.copyOf(scans);
        var accepted = intake.acceptWalkIn(ctx,site,booking,orders,admission,selected,inspection,key);
        requireCustody(ctx,booking,code,accepted.id(),selected);
        return accepted;
    }

    private void requireCustody(Context ctx, Booking booking, String code, UUID acceptance, List<UUID> scans) {
        var station = booking.scope().counter().station();
        var held = db.query("""
                SELECT c.parcel_id,c.scan_id FROM dispatch.pilot_intake_acceptance a
                JOIN dispatch.pilot_custody c ON c.acceptance_id=a.id AND c.shipment_id=a.shipment_id
                    AND c.station_code=a.station_code AND c.actor_id=a.actor_id AND c.occurred_at=a.occurred_at
                JOIN dispatch.pilot_intake_scan s ON s.id=c.scan_id AND s.parcel_id=c.parcel_id
                    AND s.site_id=a.site_id AND s.site_version_id=a.site_version_id
                    AND s.operational_assignment_id=a.operational_assignment_id AND s.actor_id=a.actor_id
                JOIN dispatch.carrier_site_version v ON v.site_id=a.site_id AND v.id=a.site_version_id
                WHERE a.id=? AND a.shipment_id=? AND a.actor_id=? AND a.station_code=?
                  AND a.site_id=? AND v.version=? AND a.owner_type='WALK_IN' AND a.parcel_count=?
                  AND a.environment='TEST' AND a.inspection='MATCHED' AND a.expected_version=0
                """,(rs,n) -> new Item(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),
                acceptance,booking.shipment(),ctx.actor().accountId(),code,station.id(),station.version(),booking.parcels().size());
        if (held.size()!=booking.parcels().size() || held.size()!=scans.size()
                || !new HashSet<>(scans).equals(new HashSet<>(held.stream().map(Item::scan).toList()))
                || !held.stream().map(Item::parcel).sorted().toList()
                        .equals(booking.parcels().stream().map(p -> p.parcelId()).sorted().toList())) throw denied();
    }

    private record Item(UUID parcel,UUID scan) {}
    private static SecurityException denied() { return new SecurityException("COUNTER_ACCEPTANCE_REQUIRED"); }
}

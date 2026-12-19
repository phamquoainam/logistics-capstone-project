package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationIntake;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.CounterBookingReads.Booking;
import com.elogistic.backend.orders.api.CounterBookingReads.Scope;
import com.elogistic.backend.orders.api.CounterStationIntake;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** TEST wiring only. Reuse the Dispatch ledger without constructing Personal/Business cargo. */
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
        // V45 uses an exclusive network lock. Take it before V98's shared revision lock.
        intake.require(ctx,station);
    }

    private JdbcStationIntake.Load load(Booking booking, String code) {
        var tx = booking.scope().transaction();
        var accepted = db.queryForObject("""
                SELECT EXISTS(SELECT FROM dispatch.pilot_intake_acceptance WHERE shipment_id=?)
                """,Boolean.class,booking.shipment());
        return new JdbcStationIntake.Load(booking.shipment(),booking.bookedAt(),
                booking.parcels().stream().map(Binding::parcelId).toList(), accepted ? 1 : 0, !accepted,
                "WALK_IN",code,"WALK_IN|"+tx.id()+"|"+tx.version()+"|"+booking.quote()+"|");
    }

    public StationIntake.Scan scan(Context ctx, CounterStationIntake.Access admission, Booking booking,
                                   String code, String barcode, UUID key, boolean recovery) {
        var actor = intake.stationAccess(ctx,booking.scope().counter().station().id());
        var parcel = orders.resolve(admission,booking,barcode);
        if (!booking.parcels().contains(parcel)) throw denied();
        return intake.scanResolved(actor,load(booking,code),parcel.parcelId(),barcode,key,recovery);
    }

    /** Read only, including a missing key. Do not enter the acceptance writer on a lost response. */
    public StationIntake.Receipt recover(Context ctx, Booking booking, String code, UUID key, List<UUID> scanIds) {
        var station = booking.scope().counter().station();
        var saved = intake.receipt(ctx,station.id(),key);
        if (!"ACCEPT".equals(saved.operation()) || !booking.shipment().equals(saved.shipmentId())) throw denied();
        var held = db.query("""
                SELECT c.scan_id FROM dispatch.pilot_intake_acceptance a
                JOIN dispatch.pilot_custody c ON c.acceptance_id=a.id AND c.shipment_id=a.shipment_id
                JOIN dispatch.carrier_site_version v ON v.id=a.site_version_id AND v.site_id=a.site_id
                WHERE a.id=? AND a.shipment_id=? AND a.actor_id=? AND a.station_code=?
                  AND a.site_id=? AND v.version=? AND a.owner_type='WALK_IN'
                  AND a.environment='TEST' AND a.inspection='MATCHED' AND a.expected_version=0
                """,(rs,n)->rs.getObject(1,UUID.class),saved.targetId(),booking.shipment(),ctx.actor().accountId(),
                code,station.id(),station.version());
        if (held.size()!=booking.parcels().size() || held.size()!=scanIds.size()
                || !new HashSet<>(held).equals(new HashSet<>(scanIds))) throw denied();
        return saved;
    }

    public StationIntake.Acceptance accept(Context ctx, CounterStationIntake.Access admission, Booking booking,
                                          String code, List<UUID> scans, String inspection, UUID key) {
        var station = booking.scope().counter().station();
        var actor = intake.stationAccess(ctx,station.id());
        var selected = List.copyOf(scans);
        var accepted = intake.acceptResolved(actor,load(booking,code),selected,inspection,key);
        if (!accepted.newlyCommitted()) return accepted;
        orders.append(new CounterStationIntake.Accepted() {
            @Override public void requireBooking(Object resource, Scope issued) {
                admission.requireBooking(resource,issued);
            }
            @Override public void requireIntake(Object resource, Booking issued) {
                admission.requireIntake(resource,issued);
            }
            @Override public CounterStationIntake.Acceptance requireAcceptance(Object resource, Booking issued) {
                requireIntake(resource,issued);
                var held = db.query("""
                        SELECT c.parcel_id,c.scan_id FROM dispatch.pilot_intake_acceptance a
                        JOIN dispatch.pilot_custody c ON c.acceptance_id=a.id AND c.shipment_id=a.shipment_id
                            AND c.station_code=a.station_code AND c.actor_id=a.actor_id AND c.occurred_at=a.occurred_at
                        JOIN dispatch.pilot_intake_scan s ON s.id=c.scan_id AND s.parcel_id=c.parcel_id
                            AND s.site_id=a.site_id AND s.site_version_id=a.site_version_id
                            AND s.operational_assignment_id=a.operational_assignment_id
                        JOIN dispatch.carrier_site_version v ON v.site_id=a.site_id AND v.id=a.site_version_id
                        WHERE a.id=? AND a.shipment_id=? AND a.actor_id=? AND a.request_id=?
                          AND a.site_id=? AND v.version=? AND a.station_code=? AND a.occurred_at=?
                          AND a.environment='TEST' AND a.owner_type='WALK_IN' AND a.expected_version=0
                          AND a.inspection='MATCHED' AND a.parcel_count=?
                        """,(rs,n) -> new Item(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),
                        accepted.id(),booking.shipment(),ctx.actor().accountId(),ctx.requestId(),station.id(),
                        station.version(),code,Timestamp.from(accepted.occurredAt()),booking.parcels().size());
                if (held.size()!=selected.size() || !new HashSet<>(selected).equals(
                        new HashSet<>(held.stream().map(Item::scan).toList()))
                        || !new HashSet<>(booking.parcels()).equals(new HashSet<>(held.stream()
                            .map(i -> new Binding(i.parcel(),booking.shipment())).toList()))) throw denied();
                return new CounterStationIntake.Acceptance(accepted.id(),0,code,accepted.occurredAt());
            }
        },booking);
        return accepted;
    }

    private record Item(UUID parcel,UUID scan) {}
    private static SecurityException denied() { return new SecurityException("COUNTER_ACCEPTANCE_REQUIRED"); }
}

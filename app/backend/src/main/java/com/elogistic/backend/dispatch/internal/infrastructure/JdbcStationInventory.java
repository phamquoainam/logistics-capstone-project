package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationInventory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.dispatch.api.StationInventory.Code.*;

/** Dispatch-owned current projection; original intake anchors remain immutable. */
public final class JdbcStationInventory implements StationInventory {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final boolean enabled;
    private final String environment;
    private final java.util.function.BooleanSupplier pickupReceiving;
    public JdbcStationInventory(DataSource source,Clock clock,boolean enabled,String environment) {
        this(source,clock,enabled,environment,()->false);
    }
    public JdbcStationInventory(DataSource source,Clock clock,boolean enabled,String environment,
                                java.util.function.BooleanSupplier pickupReceiving) {
        this.pickupReceiving=Objects.requireNonNull(pickupReceiving);
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
        this.clock=Objects.requireNonNull(clock);this.environment=environment;
        this.enabled=enabled&&Set.of("LOCAL","TEST").contains(environment);
    }
    private static Failure fail(Code code){return new Failure(code);}
    private static boolean valid(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    @Override public <T>T read(Access access,UUID site,Function<View,T> work) {
        return read(access,site,work,false);
    }
    @Override public <T>T readForDisplay(Access access, UUID site, Function<View,T> work) {
        return read(access,site,work,enabled && pickupReceiving.getAsBoolean());
    }
    private <T>T read(Access access,UUID site,Function<View,T> work,boolean includePickup) {
        if(!enabled)throw fail(INVENTORY_UNAVAILABLE);
        if(access==null||work==null||!valid(site))throw fail(VALIDATION_FAILED);
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder)||!TransactionSynchronizationManager.isActualTransactionActive())throw fail(INVENTORY_UNAVAILABLE);
        access.requireCurrent(resource);UUID account=access.accountId();if(!valid(account))throw fail(AUTHORITY_REQUIRED);
        // Same lock and order as the existing Network/Workforce writers; do not add another lock engine.
        jdbc.execute("SELECT pg_advisory_xact_lock(730021,1)");
        var view=new IssuedView(access,resource,account,site,includePickup);view.verifyAuthority();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){view.verifyAuthority();}
        });
        try {T result=work.apply(view);view.requireCurrent(resource);return result;}
        finally {view.open=false;}
    }
    private final class IssuedView implements View {
        final Access access;final Object resource;final UUID account,site;final Thread thread=Thread.currentThread();
        boolean open=true;String station;Long siteVersion;List<String> authority;
        final boolean includePickup;
        IssuedView(Access access,Object resource,UUID account,UUID site,boolean includePickup){
            this.includePickup=includePickup;
            this.access=access;this.resource=resource;this.account=account;this.site=site;}
        void physical(){
            if(Thread.currentThread()!=thread||!TransactionSynchronizationManager.isActualTransactionActive()
                ||TransactionSynchronizationManager.getResource(source)!=resource)throw fail(INVENTORY_UNAVAILABLE);
        }
        void verifyAuthority(){
            physical();
            if(includePickup && !pickupReceiving.getAsBoolean())throw fail(INVENTORY_UNAVAILABLE);
            var time=java.sql.Timestamp.from(clock.instant());
            var rows=jdbc.query("""
                SELECT s.code,v.version,a.id,a.version AS assignment_version,a.permission
                FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
                JOIN dispatch.operational_site_assignment a ON a.site_id=s.id
                WHERE s.id=? AND v.environment=? AND v.state='ACTIVE'
                  AND ((s.type='STATION' AND 'STATION_INTAKE'=ANY(v.capabilities))
                    OR (s.type IN('STATION','HUB') AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)))
                  AND v.effective_from<=? AND (v.effective_to IS NULL OR v.effective_to>?)
                  AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=?)
                  AND a.account_id=? AND a.permission IN('SITE_READ','STATION_INVENTORY_READ')
                  AND a.state='ACTIVE' AND a.effective_from<=? AND a.effective_to>?
                ORDER BY a.permission
                """,(r,n)->new Object[]{r.getString(1),r.getLong(2),r.getObject(3,UUID.class),r.getLong(4),r.getString(5)},
                site,environment,time,time,time,account,time,time);
            if(rows.size()!=2||!"SITE_READ".equals(rows.get(0)[4])||!"STATION_INVENTORY_READ".equals(rows.get(1)[4]))throw fail(AUTHORITY_REQUIRED);
            String code=(String)rows.getFirst()[0];long version=(Long)rows.getFirst()[1];
            var current=rows.stream().map(r->r[2]+":"+r[3]+":"+r[4]).toList();
            if(authority!=null&&(!authority.equals(current)||!station.equals(code)||siteVersion!=version))throw fail(AUTHORITY_REQUIRED);
            station=code;siteVersion=version;authority=current;
        }
        @Override public void requireCurrent(Object supplied){
            if(!open||supplied!=resource)throw fail(INVENTORY_UNAVAILABLE);
            physical();access.requireCurrent(resource);verifyAuthority();
        }
        @Override public void requireHeld(UUID parcel,UUID shipment){
            requireCurrent(resource);if(!valid(parcel)||!valid(shipment))throw fail(VALIDATION_FAILED);
            var row=find(parcel);if(row.isEmpty()||!row.get().shipmentId().equals(shipment))throw fail(RESOURCE_NOT_FOUND);
        }
        private static final String FROM="""
            FROM dispatch.pilot_custody c
            LEFT JOIN dispatch.pilot_intake_acceptance a ON a.id=c.acceptance_id
            LEFT JOIN dispatch.pilot_intake_scan s ON s.id=c.scan_id
            JOIN dispatch.carrier_site held_site ON held_site.code=c.current_site_code
            WHERE c.current_holder_kind='SITE' AND c.current_site_code=? AND held_site.id=?
            """;
        // V89 enforces mutually exclusive origins. V90 records v2 and its movement
        // atomically at the collecting Station. Never query private proof or scan IDs.
        private String from() {
            return FROM + (includePickup ? """
                AND (a.site_id IS NOT NULL OR (
                    c.acceptance_id IS NULL AND c.scan_id IS NULL AND held_site.type='STATION'
                    AND c.station_code=c.current_site_code AND c.custody_version=2
                    AND c.current_movement_id IS NOT NULL AND c.current_courier_id IS NULL))
                """ : " AND a.site_id IS NOT NULL");
        }
        private Held held(ResultSet r,int n)throws SQLException {
            UUID parcel=r.getObject("parcel_id",UUID.class),shipment=r.getObject("shipment_id",UUID.class);
            if(includePickup && r.getObject("acceptance_id")==null && r.getObject("scan_id")==null){
                if(!station.equals(r.getString("station_code")) || r.getTimestamp("occurred_at")==null)
                    throw fail(INVENTORY_UNAVAILABLE);
                return new Held(parcel,shipment,site,station,null,null,r.getTimestamp("occurred_at").toInstant(),null,true);
            }
            if(!shipment.equals(r.getObject("accepted_shipment",UUID.class))||!shipment.equals(r.getObject("scanned_shipment",UUID.class))
                ||!parcel.equals(r.getObject("scanned_parcel",UUID.class))||!r.getObject("accepted_site",UUID.class).equals(r.getObject("scanned_site",UUID.class))
                ||!r.getString("station_code").equals(r.getString("accepted_station"))||!r.getString("station_code").equals(r.getString("scanned_station"))
                ||!r.getObject("actor_id",UUID.class).equals(r.getObject("accepted_actor",UUID.class))
                ||!r.getObject("actor_id",UUID.class).equals(r.getObject("scanned_actor",UUID.class))
                ||!r.getTimestamp("occurred_at").equals(r.getTimestamp("accepted_at"))
                ||r.getTimestamp("scanned_at").after(r.getTimestamp("occurred_at"))
                ||!environment.equals(r.getString("environment"))||!"SIMULATION".equals(r.getString("provenance")))throw fail(INVENTORY_UNAVAILABLE);
            return new Held(parcel,shipment,site,station,r.getObject("acceptance_id",UUID.class),r.getObject("scan_id",UUID.class),r.getTimestamp("occurred_at").toInstant(),r.getString("provenance"));
        }
        private static final String COLUMNS="""
            SELECT c.parcel_id,c.shipment_id,c.acceptance_id,c.scan_id,c.station_code,c.actor_id,c.occurred_at,
              a.shipment_id AS accepted_shipment,a.station_code AS accepted_station,a.site_id AS accepted_site,
              a.actor_id AS accepted_actor,a.occurred_at AS accepted_at,a.environment,a.provenance,
              s.shipment_id AS scanned_shipment,s.parcel_id AS scanned_parcel,s.site_id AS scanned_site,
              s.station_code AS scanned_station,s.actor_id AS scanned_actor,s.scanned_at
            """;
        @Override public Optional<Held> find(UUID parcel){
            requireCurrent(resource);if(!valid(parcel))throw fail(VALIDATION_FAILED);
            var rows=jdbc.query(COLUMNS+from()+" AND c.parcel_id=?",this::held,station,site,parcel);
            if(rows.size()>1)throw fail(INVENTORY_UNAVAILABLE);requireCurrent(resource);return rows.stream().findFirst();
        }
        @Override public Page list(UUID exact,UUID after,int limit){
            requireCurrent(resource);if(limit<1||limit>100||exact!=null&&!valid(exact)||after!=null&&!valid(after))throw fail(VALIDATION_FAILED);
            List<Object> args=new ArrayList<>(List.of(station,site));String filter="";
            if(exact!=null){filter=" AND c.parcel_id=?";args.add(exact);}
            Long total=jdbc.queryForObject("SELECT count(*) "+from()+filter,Long.class,args.toArray());
            if(after!=null){filter+=" AND c.parcel_id>?";args.add(after);}args.add(limit+1);
            var rows=jdbc.query(COLUMNS+from()+filter+" ORDER BY c.parcel_id LIMIT ?",this::held,args.toArray());
            boolean more=rows.size()>limit;var items=List.copyOf(rows.subList(0,Math.min(rows.size(),limit)));
            requireCurrent(resource);return new Page(items,Objects.requireNonNull(total),more?items.getLast().parcelId():null);
        }
    }
}

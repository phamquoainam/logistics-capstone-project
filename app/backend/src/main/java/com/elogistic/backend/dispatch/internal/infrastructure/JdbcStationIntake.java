package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationIntake;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.BiConsumer;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.orders.api.PilotHandlingFailure.Code.*;

/** Same-transaction Dispatch authority/evidence. Runtime cannot create or change staff assignments. */
public final class JdbcStationIntake implements StationIntake,com.elogistic.backend.dispatch.api.OperationalStationIntake {
    private final DataSource source;private final JdbcTemplate jdbc;private final Clock clock;private final boolean enabled;private final String environment;
    private record Authority(UUID id,long version,UUID siteId,UUID siteVersionId) {}
    private final com.elogistic.backend.identity.api.staff.OperationalStaffAdmission operations;
    private final PilotHandling handling;private final boolean businessEnabled;
    private final boolean roadCalendar;
    private final boolean continuous;
    private final Optional<BiConsumer<UUID,List<UUID>>> cancellationCheck;
    private record Facts(UUID id, Instant createdAt, List<UUID> parcels, long version, String state,
                         List<PilotHandling.ParcelState> labels, String ownerType, String station, String domain) {
        Facts(UUID id, Instant createdAt, List<UUID> parcels, PilotHandling.Handling status,
              String ownerType, String station, String domain) {
            this(id,createdAt,parcels,status.version(),status.state(),status.parcels(),ownerType,station,domain);
        }
    }
    private static Facts facts(PilotHandling.Cargo c){return new Facts(c.shipment().id(),c.shipment().createdAt(),c.shipment().parcels().stream().map(PilotShipments.Parcel::id).toList(),c.handling(),"PERSONAL",c.dropOffCode(),"");}
    private record Saved(String operation,byte[] hash,UUID target,UUID shipment) {}
    public JdbcStationIntake(DataSource source,Clock clock,boolean enabled,String environment){this(source,clock,enabled,environment,null);}
    public JdbcStationIntake(DataSource source,Clock clock,boolean enabled,String environment,com.elogistic.backend.identity.api.staff.OperationalStaffAdmission operations){this(source,clock,enabled,environment,operations,null,false);}
    public JdbcStationIntake(DataSource source,Clock clock,boolean enabled,String environment,
            com.elogistic.backend.identity.api.staff.OperationalStaffAdmission operations,PilotHandling handling,boolean businessEnabled) {
        this(source,clock,enabled,environment,operations,handling,businessEnabled,Optional.empty(),false);
    }
    /** Isolated TEST composition for bookings covered by the Orders cancellation source. */
    public JdbcStationIntake(DataSource source,Clock clock,boolean enabled,String environment,
            com.elogistic.backend.identity.api.staff.OperationalStaffAdmission operations,PilotHandling handling,
            boolean businessEnabled,BiConsumer<UUID,List<UUID>> cancellationCheck) {
        this(source,clock,enabled,environment,operations,handling,businessEnabled,Optional.of(cancellationCheck),false);
        if (!"TEST".equals(environment)) throw new IllegalArgumentException("CANCELLATION_TEST_REQUIRED");
    }
    public JdbcStationIntake(DataSource source,Clock clock,boolean enabled,String environment,
            com.elogistic.backend.identity.api.staff.OperationalStaffAdmission operations,PilotHandling handling,
            boolean businessEnabled,Optional<BiConsumer<UUID,List<UUID>>> cancellationCheck,boolean roadCalendar) {
        this(source,clock,enabled,environment,operations,handling,businessEnabled,cancellationCheck,roadCalendar,false);
    }
    public JdbcStationIntake(DataSource source,Clock clock,boolean enabled,String environment,
            com.elogistic.backend.identity.api.staff.OperationalStaffAdmission operations,PilotHandling handling,
            boolean businessEnabled,Optional<BiConsumer<UUID,List<UUID>>> cancellationCheck,boolean roadCalendar,
            boolean continuous) {
        if (continuous && !roadCalendar) throw new IllegalArgumentException("ROAD_CALENDAR_REQUIRED");
        this.continuous=continuous;
        if ((roadCalendar || cancellationCheck.isPresent()) && !"TEST".equals(environment))
            throw new IllegalArgumentException("INTAKE_TEST_POLICY_REQUIRED");
        this.roadCalendar=roadCalendar;
        this.operations=operations;this.handling=handling;this.source=source;jdbc=new JdbcTemplate(source);
        this.clock=clock;this.enabled=enabled&&Set.of("LOCAL","TEST").contains(environment);
        this.environment=environment;this.businessEnabled=this.enabled&&businessEnabled;this.cancellationCheck=cancellationCheck;
    }

    // authorize already holds the Intake lock. Only new writes need the current
    // Orders decision. A receipt lookup must never turn into another write.
    private void requireOpen(Facts cargo) {
        if (cancellationCheck.isEmpty()) return;
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw fail(INTAKE_POLICY_BLOCKED);
        try {
            cancellationCheck.get().accept(cargo.id(),cargo.parcels());
            if (holder.isRollbackOnly() || TransactionSynchronizationManager.getResource(source)!=holder)
                throw fail(INTAKE_POLICY_BLOCKED);
        } catch (RuntimeException unavailable) {
            holder.setRollbackOnly();
            throw fail(INTAKE_POLICY_BLOCKED);
        }
    }
    private static PilotHandlingFailure fail(PilotHandlingFailure.Code code){return new PilotHandlingFailure(code);}
    static void requireCounterHours(Instant time,boolean roadCalendar,boolean measured) {
        requireCounterHours(time,roadCalendar,measured,false);
    }
    static void requireCounterHours(Instant time,boolean roadCalendar,boolean measured,boolean continuous) {
        if (roadCalendar && continuous || !roadCalendar && !measured) return;
        int hour=time.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).getHour();
        if (hour<8 || hour>=18) throw fail(INTAKE_POLICY_BLOCKED);
    }
    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private void admitted(Access a){a.requireCurrent();if(!enabled)throw fail(INTAKE_POLICY_BLOCKED);if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.hasResource(source))throw new IllegalStateException("STATION_ADMISSION_TRANSACTION_REQUIRED");jdbc.execute("SELECT pg_advisory_xact_lock(730021,1)");}
    private Authority authorize(Access a,String station){
        admitted(a);if(a instanceof OpsAccess op)return operationalAuthority(op,station);if(station==null||!Set.of("SIM-DROP-A1","SIM-DROP-A2","SIM-DROP-B1").contains(station))throw fail(AUTHORITY_REQUIRED);
        var rows=jdbc.query("SELECT a.id,a.version FROM dispatch.pilot_station_assignment a JOIN dispatch.pilot_station s ON s.code=a.station_code WHERE a.account_id=? AND a.station_code=? AND a.permission='STATION_INTAKE' AND a.state='ACTIVE' AND a.effective_from<=? AND (a.effective_to IS NULL OR a.effective_to>?) AND s.active AND s.drop_off_enabled AND NOT s.pickup_enabled AND s.dataset_version='ARGO-SIM-COVERAGE-1' AND s.provenance='SIMULATION'",(r,n)->new Authority(r.getObject(1,UUID.class),r.getLong(2),null,null),a.actorId(),station,Timestamp.from(now()),Timestamp.from(now()));
        if(rows.size()!=1)throw fail(AUTHORITY_REQUIRED);a.requireCurrent();return rows.getFirst();
    }
    @Override public void require(Access a,String station){authorize(a,station);}
    @Override public List<Station> stations(Access a){
        admitted(a);var rows=jdbc.query("SELECT a.station_code,s.dataset_version,a.version,a.permission FROM dispatch.pilot_station_assignment a JOIN dispatch.pilot_station s ON s.code=a.station_code WHERE a.account_id=? AND a.permission='STATION_INTAKE' AND a.state='ACTIVE' AND a.effective_from<=? AND (a.effective_to IS NULL OR a.effective_to>?) AND s.active AND s.drop_off_enabled AND NOT s.pickup_enabled ORDER BY a.station_code",(r,n)->new Station(r.getString(1),r.getString(2),r.getLong(3),r.getString(4),true),a.actorId(),Timestamp.from(now()),Timestamp.from(now()));if(rows.isEmpty())throw fail(AUTHORITY_REQUIRED);a.requireCurrent();return rows;
    }
    private Optional<Saved> saved(Access a,String station,UUID key,String operation,String canonical){
        if(key==null)throw fail(VALIDATION_FAILED);
        var rows=jdbc.query("SELECT operation,fingerprint,target_id,shipment_id FROM dispatch.pilot_intake_receipt WHERE actor_id=? AND station_code=? AND operation_key=?",(r,n)->new Saved(r.getString(1),r.getBytes(2),r.getObject(3,UUID.class),r.getObject(4,UUID.class)),a.actorId(),station,key);
        if(rows.isEmpty())return Optional.empty();var old=rows.getFirst();if(!old.operation().equals(operation)||!MessageDigest.isEqual(old.hash(),hash(canonical)))throw fail(IDEMPOTENCY_CONFLICT);return Optional.of(old);
    }
    private static byte[] hash(String value){try{return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private void receipt(Access a,String station,UUID key,String operation,String canonical,UUID target,UUID shipment,Instant time){one(jdbc.update("INSERT INTO dispatch.pilot_intake_receipt(actor_id,station_code,operation_key,operation,fingerprint,target_id,shipment_id,created_at) VALUES (?,?,?,?,?,?,?,?)",a.actorId(),station,key,operation,hash(canonical),target,shipment,Timestamp.from(time)));}
    private void audit(Access a,String station,String operation,UUID target,UUID shipment,Instant time){one(jdbc.update("INSERT INTO dispatch.pilot_intake_audit(id,actor_id,station_code,operation,target_id,shipment_id,request_id,occurred_at) VALUES (?,?,?,?,?,?,?,?)",UUID.randomUUID(),a.actorId(),station,operation,target,shipment,a.requestId(),Timestamp.from(time)));}
    private static void one(int changed){if(changed!=1)throw new IllegalStateException("STATION_ATOMIC_WRITE_REQUIRED");}
    private Scan scanRow(ResultSet r,int number)throws SQLException{return new Scan(r.getObject("id",UUID.class),r.getObject("shipment_id",UUID.class),r.getObject("parcel_id",UUID.class),"AP-P-"+r.getObject("parcel_id",UUID.class).toString().replace("-",""),r.getString("station_code"),r.getTimestamp("scanned_at").toInstant());}
    private Scan readScan(Access a,String station,UUID id){return jdbc.query("SELECT * FROM dispatch.pilot_intake_scan WHERE actor_id=? AND station_code=? AND id=?",this::scanRow,a.actorId(),station,id).stream().findFirst().orElseThrow(()->fail(RESOURCE_NOT_FOUND));}
    @Override public Scan scan(Access a,String station,PilotHandling.Cargo cargo,String barcode,UUID key){if(cargo==null)throw fail(RESOURCE_NOT_FOUND);return scanFacts(a,station,facts(cargo),barcode,key);}
    private Scan scanFacts(Access a,String station,Facts cargo,String barcode,UUID key){
        var permission=authorize(a,station);if(cargo==null||!station.equals(cargo.station()))throw fail(RESOURCE_NOT_FOUND);
        var parcel=cargo.labels().stream().filter(p->p.barcode().equals(barcode)).findFirst().orElseThrow(()->fail(RESOURCE_NOT_FOUND));
        return scanParcel(a,station,permission,cargo,parcel.parcelId(),barcode,key);
    }
    private Scan scanParcel(Access a,String station,Authority permission,Facts cargo,UUID parcel,String barcode,UUID key){
        String canonical=cargo.domain()+"SCAN|"+cargo.id()+"|"+parcel;
        var replay=saved(a,station,key,"SCAN",canonical);if(replay.isPresent())return readScan(a,station,replay.get().target());
        requireOpen(cargo);
        if(cargo.version()!=0)throw fail(ALREADY_ACCEPTED);
        var existing=jdbc.query("SELECT * FROM dispatch.pilot_intake_scan WHERE actor_id=? AND station_code=? AND parcel_id=?",this::scanRow,a.actorId(),station,parcel);Instant time=now();if(time.isBefore(cargo.createdAt()))throw fail(PARCEL_SET_INCOMPLETE);Scan result;
        if(existing.isEmpty()){
            result=new Scan(UUID.randomUUID(),cargo.id(),parcel,barcode,station,time);
            one(jdbc.update("INSERT INTO dispatch.pilot_intake_scan(id,actor_id,assignment_id,station_code,shipment_id,parcel_id,scanned_at,request_id,environment,provenance,operational_assignment_id,site_version_id,site_id) VALUES (?,?,?,?,?,?,?,?,?,'SIMULATION',?,?,?)",result.id(),a.actorId(),permission.siteId()==null?permission.id():null,station,result.shipmentId(),result.parcelId(),Timestamp.from(time),a.requestId(),environment,permission.siteId()==null?null:permission.id(),permission.siteVersionId(),permission.siteId()));audit(a,station,"SCAN",result.id(),result.shipmentId(),time);a.meaningfulAction();
        }else result=existing.getFirst();
        receipt(a,station,key,"SCAN",canonical,result.id(),result.shipmentId(),time);authorize(a,station);return result;
    }
    @Override public List<Scan> scans(Access a,String station,UUID shipment){authorize(a,station);return jdbc.query("SELECT * FROM dispatch.pilot_intake_scan WHERE actor_id=? AND station_code=? AND shipment_id=? ORDER BY scanned_at,id",this::scanRow,a.actorId(),station,shipment);}
    @Override public Acceptance accept(Access a,String station,PilotHandling.Cargo cargo,List<UUID> scanIds,long expected,String inspection,UUID key){if(cargo==null)throw fail(RESOURCE_NOT_FOUND);return acceptFacts(a,station,facts(cargo),scanIds,expected,inspection,key);}
    private Acceptance acceptFacts(Access a,String station,Facts cargo,List<UUID> scanIds,long expected,String inspection,UUID key){
        return acceptFacts(a,station,cargo,scanIds,expected,inspection,key,Map.of());
    }
    @Override public Acceptance acceptMeasured(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,
            UUID site,PilotHandling.CarrierCargo cargo,List<UUID> scans,long expected,String inspection,UUID key,
            Map<UUID,Measurement> measurements) {
        var actor=operational(c,site);
        if (!"TEST".equals(environment) || measurements==null || measurements.isEmpty()) throw fail(INTAKE_POLICY_BLOCKED);
        return acceptFacts(actor,actor.code,carrierFacts(actor,cargo),scans,expected,inspection,key,Map.copyOf(measurements));
    }
    private Acceptance acceptFacts(Access a,String station,Facts cargo,List<UUID> scanIds,long expected,
                                   String inspection,UUID key,Map<UUID,Measurement> measurements){
        var permission=authorize(a,station);if(cargo==null||!station.equals(cargo.station()))throw fail(RESOURCE_NOT_FOUND);
        if(scanIds==null||scanIds.isEmpty()||scanIds.size()>5||scanIds.stream().anyMatch(Objects::isNull)||new HashSet<>(scanIds).size()!=scanIds.size()||expected<0)throw fail(VALIDATION_FAILED);
        if(!"MATCHED".equals(inspection))throw fail(INSPECTION_MISMATCH);
        String canonical=cargo.domain()+"ACCEPT|"+cargo.id()+"|"+expected+"|MATCHED|"+scanIds.stream().sorted().map(UUID::toString).reduce((x,y)->x+","+y).orElseThrow();
        if (!measurements.isEmpty()) {
            if (!measurements.keySet().equals(Set.copyOf(scanIds))) throw fail(PARCEL_SET_INCOMPLETE);
            for (var id:scanIds.stream().sorted().toList()) {
                var m=measurements.get(id);
                canonical+="|"+id+":"+m.weightGrams()+":"+m.lengthMm()+":"+m.widthMm()+":"+m.heightMm();
            }
        }
        var replay=saved(a,station,key,"ACCEPT",canonical);if(replay.isPresent()){
            var rows=jdbc.query("SELECT id,shipment_id,station_code,occurred_at FROM dispatch.pilot_intake_acceptance WHERE id=? AND actor_id=? AND station_code=?",(r,n)->new Acceptance(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getTimestamp(4).toInstant(),false),replay.get().target(),a.actorId(),station);if(rows.size()!=1)throw new IllegalStateException("STATION_RECEIPT_BINDING_REQUIRED");return rows.getFirst();
        }
        requireOpen(cargo);
        if(cargo.version()!=expected)throw fail(PRECONDITION_STALE);if(expected!=0||!"WAITING_FOR_HANDOVER".equals(cargo.state()))throw fail(ALREADY_ACCEPTED);
        var required=new HashSet<>(cargo.parcels());var observed=new ArrayList<Scan>();
        for(UUID id:scanIds){var scan=readScan(a,station,id);if(!scan.shipmentId().equals(cargo.id())||scan.scannedAt().isBefore(cargo.createdAt())||scan.scannedAt().isAfter(now()))throw fail(PARCEL_SET_INCOMPLETE);observed.add(scan);}
        if(observed.size()!=required.size()||!new HashSet<>(observed.stream().map(Scan::parcelId).toList()).equals(required))throw fail(PARCEL_SET_INCOMPLETE);
        Instant time=now();
        // The counter cutoff applies to new intake only, after original-key receipt recovery.
        requireCounterHours(time,roadCalendar,!measurements.isEmpty(),continuous);
        var result=new Acceptance(UUID.randomUUID(),cargo.id(),station,time,true);
        var policy = switch (cargo.ownerType()) {
            case "PERSONAL" -> "BR13-LOCAL-INTAKE-01";
            case "BUSINESS" -> "BR13-BUSINESS-INTAKE-01";
            case "WALK_IN" -> "BR13-WALK-IN-INTAKE-01";
            default -> throw fail(INTAKE_POLICY_BLOCKED);
        };
        one(jdbc.update("INSERT INTO dispatch.pilot_intake_acceptance(id,shipment_id,actor_id,assignment_id,station_code,parcel_count,occurred_at,request_id,expected_version,inspection,policy_version,environment,provenance,operational_assignment_id,site_version_id,site_id,owner_type) VALUES (?,?,?,?,?,?,?,?,0,'MATCHED',?,?,'SIMULATION',?,?,?,?)",result.id(),result.shipmentId(),a.actorId(),permission.siteId()==null?permission.id():null,station,required.size(),Timestamp.from(time),a.requestId(),policy,environment,permission.siteId()==null?null:permission.id(),permission.siteVersionId(),permission.siteId(),cargo.ownerType()));
        for(var scan:observed)one(jdbc.update("INSERT INTO dispatch.pilot_custody(acceptance_id,parcel_id,scan_id,shipment_id,station_code,actor_id,occurred_at) VALUES (?,?,?,?,?,?,?)",result.id(),scan.parcelId(),scan.id(),result.shipmentId(),station,a.actorId(),Timestamp.from(time)));
        if (!measurements.isEmpty()) for (var scan:observed) {
            var m=measurements.get(scan.id());
            one(jdbc.update("""
                INSERT INTO dispatch.intake_measurement(acceptance_id,shipment_id,parcel_id,actor_id,station_code,
                      scan_id,weight_grams,length_mm,width_mm,height_mm) VALUES (?,?,?,?,?,?,?,?,?,?)
                """,result.id(),cargo.id(),scan.parcelId(),a.actorId(),station,scan.id(),
                m.weightGrams(),m.lengthMm(),m.widthMm(),m.heightMm()));
        }
        audit(a,station,"ACCEPT",result.id(),result.shipmentId(),time);receipt(a,station,key,"ACCEPT",canonical,result.id(),result.shipmentId(),time);authorize(a,station);a.meaningfulAction();return result;
    }
    @Override public Receipt receipt(Access a,String station,UUID key){authorize(a,station);if(key==null)throw fail(VALIDATION_FAILED);var rows=jdbc.query("SELECT operation,target_id,shipment_id FROM dispatch.pilot_intake_receipt WHERE actor_id=? AND station_code=? AND operation_key=?",(r,n)->new Receipt(r.getString(1),r.getObject(2,UUID.class),r.getObject(3,UUID.class),"COMMITTED"),a.actorId(),station,key);if(rows.size()!=1)throw fail(RESOURCE_NOT_FOUND);return rows.getFirst();}

    private final class OpsAccess implements Access,PilotHandling.CarrierAccess {
        final com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context context;final UUID site;final String code;
        OpsAccess(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context context,UUID site,String code){this.context=context;this.site=site;this.code=code;}
        public UUID actorId(){requireCurrent();return context.actor().accountId();}public UUID requestId(){requireCurrent();return context.requestId();}
        public String stationCode(){requireCurrent();return code;}
        public void requireCurrent(){operations.requireCurrent(context);}public void meaningfulAction(){operations.meaningfulAction(context);}
    }
    private OpsAccess operational(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context context,UUID site){
        if(operations==null)throw fail(AUTHORITY_REQUIRED);operations.requireCurrent(context);if(site==null)throw fail(VALIDATION_FAILED);
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.hasResource(source))throw fail(INTAKE_POLICY_BLOCKED);
        String code=jdbc.query("SELECT code FROM dispatch.carrier_site WHERE id=?",(r,n)->r.getString(1),site).stream().findFirst().orElseThrow(()->fail(AUTHORITY_REQUIRED));
        var a=new OpsAccess(context,site,code);authorize(a,code);return a;
    }
    private Authority operationalAuthority(OpsAccess a,String station){
        a.requireCurrent();if(!a.code.equals(station))throw fail(AUTHORITY_REQUIRED);
        var rows=jdbc.query("SELECT a.id,a.version,v.id AS site_version FROM dispatch.operational_site_assignment a JOIN dispatch.carrier_site s ON s.id=a.site_id JOIN dispatch.carrier_site_version v ON v.site_id=s.id WHERE a.account_id=? AND a.site_id=? AND a.permission='STATION_INTAKE' AND a.state='ACTIVE' AND a.effective_from<=? AND a.effective_to>? AND s.type='STATION' AND s.code=? AND v.environment=? AND v.state='ACTIVE' AND 'STATION_INTAKE'=ANY(v.capabilities) AND v.effective_from<=? AND (v.effective_to IS NULL OR v.effective_to>?) AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=?) AND EXISTS(SELECT 1 FROM dispatch.operational_site_assignment ar WHERE ar.account_id=a.account_id AND ar.site_id=a.site_id AND ar.permission='SITE_READ' AND ar.state='ACTIVE' AND ar.effective_from<=? AND ar.effective_to>?) AND EXISTS(SELECT 1 FROM dispatch.carrier_site_link l WHERE l.from_site_id=s.id AND l.drop_off_code=s.code AND l.dataset_version='ARGO-SIM-COVERAGE-1' AND l.service_code='ROAD_STANDARD' AND l.area_code=v.area_code AND l.effective_from<=? AND (l.effective_to IS NULL OR l.effective_to>?) AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=?))",(r,n)->new Authority(r.getObject(1,UUID.class),r.getLong(2),a.site,r.getObject(3,UUID.class)),a.actorId(),a.site,Timestamp.from(now()),Timestamp.from(now()),station,environment,Timestamp.from(now()),Timestamp.from(now()),Timestamp.from(now()),Timestamp.from(now()),Timestamp.from(now()),Timestamp.from(now()),Timestamp.from(now()),Timestamp.from(now()));
        if(rows.size()!=1)throw fail(AUTHORITY_REQUIRED);a.requireCurrent();return rows.getFirst();
    }
    @Override public List<OperationalSite> sites(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c){
        if(operations==null)throw fail(AUTHORITY_REQUIRED);operations.requireCurrent(c);
        if(!enabled||!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.hasResource(source))throw fail(INTAKE_POLICY_BLOCKED);
        jdbc.execute("SELECT pg_advisory_xact_lock(730021,1)");
        var result=jdbc.query("SELECT s.id,s.code,s.type,v.* FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id WHERE v.environment=? AND v.effective_from<=? AND (v.effective_to IS NULL OR v.effective_to>?) AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=?) AND v.state='ACTIVE' AND EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.site_id=s.id AND a.account_id=? AND a.permission='SITE_READ' AND a.state='ACTIVE' AND a.effective_from<=? AND a.effective_to>?) ORDER BY s.code",(r,n)->new OperationalSite(r.getObject(1,UUID.class),r.getString("code"),r.getString("name"),r.getString("type"),r.getString("state"),r.getLong("version"),List.of((String[])r.getArray("capabilities").getArray()),r.getTimestamp("effective_from").toInstant(),r.getTimestamp("effective_to")==null?null:r.getTimestamp("effective_to").toInstant()),environment,Timestamp.from(now()),Timestamp.from(now()),Timestamp.from(now()),c.actor().accountId(),Timestamp.from(now()),Timestamp.from(now()));
        operations.requireCurrent(c);return result;
    }
    @Override public List<SiteAccess> siteAccess(OperationalStaffAdmission.Context context) {
        // Reuse the admitted directory and its network lock. This projection is never authority for a command.
        var directory = sites(context);
        if (directory.isEmpty()) return List.of();
        var visible = new HashMap<UUID,OperationalSite>();
        var instant = now();
        for (var site : directory) {
            if (site.effectiveTo() == null || instant.isBefore(site.effectiveTo())) visible.put(site.id(),site);
        }
        var at = Timestamp.from(instant);
        var rows = jdbc.query("""
                SELECT site_id, array_agg(permission ORDER BY permission), min(effective_to)
                FROM dispatch.operational_site_assignment
                WHERE account_id=? AND state='ACTIVE' AND effective_from<=? AND effective_to>?
                GROUP BY site_id HAVING bool_or(permission='SITE_READ')
                """, (rs,n) -> {
            var site = visible.get(rs.getObject(1,UUID.class));
            return site == null ? null : new SiteAccess(site,List.of((String[])rs.getArray(2).getArray()),
                    rs.getTimestamp(3).toInstant());
        }, context.actor().accountId(), at, at);
        operations.requireCurrent(context);
        return rows.stream().filter(Objects::nonNull).sorted(Comparator.comparing(row -> row.site().code())).toList();
    }
    @Override public void require(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,UUID site){operational(c,site);}
    @Override public Scan scan(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,UUID site,PilotHandling.Cargo cargo,String barcode,UUID key){var a=operational(c,site);return scan(a,a.code,cargo,barcode,key);}
    @Override public List<Scan> scans(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,UUID site,UUID shipment){var a=operational(c,site);return scans(a,a.code,shipment);}
    @Override public Acceptance accept(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,UUID site,PilotHandling.Cargo cargo,List<UUID> ids,long expected,String inspection,UUID key){var a=operational(c,site);return accept(a,a.code,cargo,ids,expected,inspection,key);}
    @Override public Receipt receipt(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,UUID site,UUID key){var a=operational(c,site);return receipt(a,a.code,key);}

    @Override public OwnHistory ownHistory(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,UUID site,PilotHandling.CarrierCargo cargo){
        var a=operational(c,site);var facts=carrierFacts(a,cargo);
        var accepted=jdbc.query("SELECT id,occurred_at FROM dispatch.pilot_intake_acceptance WHERE shipment_id=? AND actor_id=? AND station_code=? AND site_id=?",(r,n)->new Acceptance(r.getObject(1,UUID.class),facts.id(),a.code,r.getTimestamp(2).toInstant(),false),facts.id(),a.actorId(),a.code,site);
        if(accepted.isEmpty()){authorize(a,a.code);return new OwnHistory(facts.id(),a.code,null);}
        if(accepted.size()!=1||!"AT_STATION".equals(facts.state()))throw new IllegalStateException("STATION_HISTORY_BINDING_REQUIRED");
        var acceptance=accepted.getFirst();
        var receipts=jdbc.query("SELECT operation,target_id,shipment_id FROM dispatch.pilot_intake_receipt WHERE actor_id=? AND station_code=? AND operation='ACCEPT' AND shipment_id=? AND target_id=?",(r,n)->new Receipt(r.getString(1),r.getObject(2,UUID.class),r.getObject(3,UUID.class),"COMMITTED"),a.actorId(),a.code,facts.id(),acceptance.id());
        var parcels=jdbc.query("SELECT parcel_id,scan_id,station_code FROM dispatch.pilot_custody WHERE acceptance_id=? AND shipment_id=? AND actor_id=? AND station_code=? AND occurred_at=? ORDER BY parcel_id",(r,n)->new HeldParcel(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3)),acceptance.id(),facts.id(),a.actorId(),a.code,Timestamp.from(acceptance.occurredAt()));
        if(receipts.size()!=1||parcels.isEmpty()||parcels.size()>5||parcels.size()!=facts.parcels().size()||!new HashSet<>(parcels.stream().map(HeldParcel::parcelId).toList()).equals(new HashSet<>(facts.parcels())))throw new IllegalStateException("STATION_HISTORY_BINDING_REQUIRED");
        authorize(a,a.code);return new OwnHistory(facts.id(),a.code,new ReceiptDetail(receipts.getFirst(),a.actorId(),acceptance.occurredAt(),parcels));
    }

    // The admitted J3 workflow verifies the locked revision, original Booking, consumed
    // Quote and committed cash. Only Dispatch owns scans, receipt replay and custody.
    private Facts walkInFacts(OpsAccess actor, CounterBookingReads.Booking booking, CounterStationIntake.Access access) {
        var scope = booking.scope();
        var resource = TransactionSynchronizationManager.getResource(source);
        operations.requireCurrent(actor.context,resource);
        if (!"TEST".equals(environment) || !(scope.counter() instanceof CounterBookingReads.Station station)
                || !actor.site.equals(station.station().id()) || !actor.actorId().equals(scope.operator())
                || !booking.nonCod() || !booking.ordinaryGoods()) throw fail(INTAKE_POLICY_BLOCKED);
        access.requireIntake(resource,booking);
        boolean accepted = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT FROM dispatch.pilot_intake_acceptance WHERE shipment_id=?)",
                Boolean.class,booking.shipment()));
        return new Facts(booking.shipment(),booking.bookedAt(),
                booking.parcels().stream().map(StationParcelReads.Binding::parcelId).toList(),
                accepted ? 1 : 0,accepted ? "AT_STATION" : "WAITING_FOR_HANDOVER",List.of(),
                "WALK_IN",actor.code,"WALK_IN|"+scope.transaction().id()+"|"+scope.transaction().version()+"|");
    }

    public Scan scanWalkIn(OperationalStaffAdmission.Context context, UUID site, CounterBookingReads.Booking booking,
                           CounterStationIntake orders, CounterStationIntake.Access access, String barcode, UUID key) {
        var actor = operational(context,site);
        var current = walkInFacts(actor,booking,access);
        var parcel = orders.resolve(access,booking,barcode);
        if (!booking.parcels().contains(parcel)) throw fail(RESOURCE_NOT_FOUND);
        return scanParcel(actor,actor.code,authorize(actor,actor.code),current,parcel.parcelId(),barcode,key);
    }

    public Acceptance acceptWalkIn(OperationalStaffAdmission.Context context, UUID site, CounterBookingReads.Booking booking,
                                   CounterStationIntake orders, CounterStationIntake.Access access,
                                   List<UUID> ids, String inspection, UUID key) {
        var actor = operational(context,site);
        var current = walkInFacts(actor,booking,access);
        var accepted = acceptFacts(actor,actor.code,current,ids,0,inspection,key);
        if (accepted.newlyCommitted()) orders.append(new CounterStationIntake.Accepted() {
            public void requireBooking(Object physical, CounterBookingReads.Scope selected) {
                operations.requireCurrent(context,physical);
                access.requireBooking(physical,selected);
            }
            public void requireIntake(Object physical, CounterBookingReads.Booking selected) {
                operations.requireCurrent(context,physical);
                if (!booking.equals(selected)) throw fail(INTAKE_POLICY_BLOCKED);
                access.requireIntake(physical,selected);
            }
            public CounterStationIntake.Acceptance requireAcceptance(Object physical, CounterBookingReads.Booking selected) {
                requireIntake(physical,selected);
                return new CounterStationIntake.Acceptance(accepted.id(),0,actor.code,accepted.occurredAt());
            }
        },booking);
        return accepted;
    }

    private Facts carrierFacts(OpsAccess a,PilotHandling.CarrierCargo supplied){
        if(handling==null||supplied==null)throw fail(INTAKE_POLICY_BLOCKED);
        var c=handling.carrierAtStation(a,supplied.shipmentId());
        if(!c.equals(supplied))throw fail(VALIDATION_FAILED);
        if("BUSINESS".equals(c.ownerType())&&!businessEnabled)throw fail(INTAKE_POLICY_BLOCKED);
        String domain="BUSINESS".equals(c.ownerType())?"BUSINESS|"+c.organizationId()+"|"+c.facilityId()+"|"+c.quoteId()+"|"+c.parcels().stream().map(p->p.id().toString()).sorted().collect(java.util.stream.Collectors.joining(","))+"|":"";
        if(!Set.of("PERSONAL","BUSINESS").contains(c.ownerType()))throw fail(INTAKE_POLICY_BLOCKED);
        return new Facts(c.shipmentId(),c.createdAt(),c.parcels().stream().map(PilotShipments.Parcel::id).toList(),c.handling(),c.ownerType(),a.code,domain);
    }
    @Override public Scan scan(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,UUID site,PilotHandling.CarrierCargo cargo,String barcode,UUID key){var a=operational(c,site);return scanFacts(a,a.code,carrierFacts(a,cargo),barcode,key);}
    @Override public Acceptance accept(com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context c,UUID site,PilotHandling.CarrierCargo cargo,List<UUID> ids,long expected,String inspection,UUID key){var a=operational(c,site);return acceptFacts(a,a.code,carrierFacts(a,cargo),ids,expected,inspection,key);}
}

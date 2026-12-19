package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import java.sql.Connection;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** One owning source, no HTTP exposure or Dispatch eligibility decision. */
public final class JdbcDeliveryRestrictionReads implements DeliveryRestrictionReads {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String LOCK="pg_catalog.hashtextextended('orders.delivery_restriction_revision/v1:'||?::text,0)";
    private static final Set<String> PERSONAL_QUOTE=Set.of("id","accountId","draftId","draftVersion","tariffVersion","route","parcels","feeLines","totalVnd","taxTreatment","createdAt","expiresAt","consumedBy");
    private static final Set<String> BUSINESS_QUOTE=Set.of("id","organizationId","facilityId","creatorAccountId","preparationId","preparationVersion","contractId","contractVersion","tariffVersion","route","parcels","feeLines","totalVnd","taxTreatment","createdAt","expiresAt","consumedBy");
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final Supplier<Optional<Policy>> policies;
    public JdbcDeliveryRestrictionReads(DataSource source,boolean enabled,Supplier<Optional<Policy>> policies){
        this(source,enabled,policies,5);
    }
    public JdbcDeliveryRestrictionReads(DataSource source,boolean enabled,Supplier<Optional<Policy>> policies,int queryTimeoutSeconds){
        this.source=Objects.requireNonNull(source);this.jdbc=new JdbcTemplate(source);this.enabled=enabled;this.policies=Objects.requireNonNull(policies);
        if(queryTimeoutSeconds<1||queryTimeoutSeconds>30)throw new IllegalArgumentException("DELIVERY_RESTRICTION_QUERY_BUDGET_INVALID");
        jdbc.setQueryTimeout(queryTimeoutSeconds);
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("DELIVERY_RESTRICTION_SOURCE_UNAVAILABLE");}
    private ConnectionHolder joined(){
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isSynchronizationActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()||!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))throw unavailable();
        try{if(holder.getConnection().getAutoCommit()||holder.getConnection().isReadOnly()
            ||holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw unavailable();}
        catch(java.sql.SQLException failure){throw unavailable();}return holder;
    }
    private Optional<Policy> policy(){
        var value=policies.get();return value==null?Optional.empty():value.filter(p->"1".equals(p.version()));
    }
    private void lock(UUID parcel,boolean shared){
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock"+(shared?"_shared":"")+"("+LOCK+")",(r,n)->0,parcel);
    }
    private static void binding(StationParcelReads.Binding b){
        if(b==null||b.parcelId()==null||b.shipmentId()==null||b.parcelId().equals(new UUID(0,0))||b.shipmentId().equals(new UUID(0,0)))throw unavailable();
    }
    private static Check check(String code,Reason blocking){
        if("CLEAR".equals(code))return new Check(Disposition.CLEAR,Reason.NONE);
        if("NOT_APPLICABLE".equals(code))return new Check(Disposition.NOT_APPLICABLE,Reason.NOT_APPLICABLE_BY_POLICY);
        if(blocking.name().equals(code))return new Check(Disposition.BLOCKING,blocking);
        if(blocking==Reason.EFFECTIVE_CANCELLATION&&Reason.BLOCKING_PENDING_CANCELLATION.name().equals(code))return new Check(Disposition.BLOCKING,Reason.BLOCKING_PENDING_CANCELLATION);
        throw new IllegalArgumentException("DELIVERY_RESTRICTION_DISPOSITION_INVALID");
    }
    static boolean knownBookingFormat(String owner,String raw,UUID shipment,String quoteId,long parcelCount){
        try{
            var quote=JSON.readTree(raw);Set<String> format="PERSONAL".equals(owner)?PERSONAL_QUOTE:"BUSINESS".equals(owner)?BUSINESS_QUOTE:Set.of();
            if(format.isEmpty()||quote==null||!quote.isObject()||!quote.propertyNames().equals(format)
                ||!shipment.toString().equals(quote.path("consumedBy").asString())||!quoteId.equals(quote.path("id").asString())
                ||parcelCount<1||!quote.path("parcels").isArray()||!quote.path("feeLines").isArray()
                ||quote.path("parcels").size()!=parcelCount||quote.path("feeLines").size()!=parcelCount)return false;
            var route=quote.path("route");return route.isObject()&&route.propertyNames().equals(Set.of("datasetVersion","originCode","destinationCode","classification","dropOffCode"))
                &&Set.of("INTRA","INTER").contains(route.path("classification").asString());
        }catch(RuntimeException invalid){return false;}
    }
    private record SourceRow(Snapshot snapshot,boolean inScope){}
    private Availability sourceAvailability(){
        if(!enabled)return new SourceUnavailable(UnavailableReason.SOURCE_UNAVAILABLE);
        var configured=policies.get();
        if(configured==null||configured.isEmpty())return new SourceUnavailable(UnavailableReason.POLICY_UNAVAILABLE);
        Policy active=configured.orElseThrow();
        if(!"1".equals(active.version()))return new SourceUnavailable(UnavailableReason.POLICY_INCOMPATIBLE);
        try{
            // Check the owning source ABI and effective SELECT privilege without
            // reading a Parcel or treating an empty table as complete facts.
            jdbc.query("SELECT parcel_id,shipment_id,revision,source_reference,source_kind,booking_operation_key,policy_reference,policy_version,restriction_disposition,hold_disposition,cancellation_disposition,return_disposition,created_at FROM orders.delivery_restriction_revision WHERE FALSE",(r,n)->0,new Object[0]);
            return new SourceAvailable(SCHEMA,active);
        }catch(DataAccessException failure){return new SourceUnavailable(UnavailableReason.SOURCE_UNAVAILABLE);}
    }
    @Override public <T>T readAvailability(StationParcelReads.Access access,Function<AvailabilityView,T> projection){
        Objects.requireNonNull(access);Objects.requireNonNull(projection);
        ConnectionHolder holder=joined();Connection connection=holder.getConnection();Thread thread=Thread.currentThread();
        access.requireCurrent(holder);Availability captured=sourceAvailability();boolean[] live={true};
        Runnable physical=()->{if(Thread.currentThread()!=thread||joined()!=holder||holder.getConnection()!=connection)throw unavailable();};
        Runnable sourceCurrent=()->{physical.run();if(!captured.equals(sourceAvailability()))throw unavailable();};
        AvailabilityView view=new AvailabilityView(){
            private void current(){if(!live[0])throw unavailable();physical.run();access.requireCurrent(holder);}
            public Availability result(){current();return captured;}
            public void requireCurrent(Object resource){current();if(resource!=holder&&resource!=connection)throw unavailable();sourceCurrent.run();}
        };
        try{
            T value=projection.apply(view);view.requireCurrent(holder);
            if(captured instanceof SourceAvailable)TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){if(readOnly)throw unavailable();sourceCurrent.run();}
            });
            return value;
        }finally{live[0]=false;}
    }
    private Result stored(StationParcelReads.Binding b,Policy active){
        try{
            var rows=jdbc.query("SELECT r.*,s.owner_type,s.quote_id,s.quote_snapshot::text,(SELECT count(*) FROM orders.pilot_parcel all_parcels WHERE all_parcels.shipment_id=s.id) AS parcel_count FROM orders.delivery_restriction_revision r JOIN orders.pilot_parcel p ON p.id=r.parcel_id AND p.shipment_id=r.shipment_id JOIN orders.pilot_shipment s ON s.id=p.shipment_id WHERE r.parcel_id=? AND r.shipment_id=? AND s.booking_state='CONFIRMED' ORDER BY r.revision DESC LIMIT 1",(r,n)->
                new SourceRow(new Snapshot(b,r.getObject("source_reference",UUID.class),r.getLong("revision"),new Policy(r.getString("policy_reference"),r.getString("policy_version")),
                    check(r.getString("restriction_disposition"),Reason.ACTIVE_RESTRICTION),check(r.getString("hold_disposition"),Reason.ACTIVE_HOLD),
                    check(r.getString("cancellation_disposition"),Reason.EFFECTIVE_CANCELLATION),check(r.getString("return_disposition"),Reason.ACTIVE_RETURN)),
                    knownBookingFormat(r.getString("owner_type"),r.getString("quote_snapshot"),b.shipmentId(),r.getObject("quote_id",UUID.class).toString(),r.getLong("parcel_count"))),b.parcelId(),b.shipmentId());
            if(rows.isEmpty())return new Unavailable(UnavailableReason.SOURCE_INCOMPLETE);
            if(!rows.getFirst().inScope())return new Unavailable(UnavailableReason.OUTSIDE_POLICY_SCOPE);
            Snapshot snapshot=rows.getFirst().snapshot();if(!active.equals(snapshot.policy()))return new Unavailable(UnavailableReason.POLICY_INCOMPATIBLE);
            // V1 has no specific dormant-feature N/A catalog. A future policy must
            // explicitly establish applicability before such a record is usable.
            if(List.of(snapshot.restriction(),snapshot.hold(),snapshot.cancellation(),snapshot.returnDisposition()).stream().anyMatch(c->c.disposition()==Disposition.NOT_APPLICABLE))return new Unavailable(UnavailableReason.POLICY_INCOMPATIBLE);
            return new Available(snapshot);
        }catch(DataAccessException failure){return new Unavailable(UnavailableReason.SOURCE_UNAVAILABLE);}
        catch(IllegalArgumentException|NullPointerException failure){return new Unavailable(UnavailableReason.SOURCE_INCOMPLETE);}
    }
    @Override public <T>T read(StationParcelReads.Access access,StationParcelReads.Binding b,Function<View,T> projection){
        Objects.requireNonNull(access);
        return readBound(b,projection,holder->{access.requireCurrent(holder);access.requireHeld(b);});
    }
    @Override public <T>T readForTrip(StationParcelRoutingReads.TripAccess access,StationParcelReads.Binding b,Function<View,T> projection){
        Objects.requireNonNull(access);
        return readBound(b,projection,holder->{access.requireCurrent(holder);access.requireTripBinding(b);});
    }
    private <T>T readBound(StationParcelReads.Binding b,Function<View,T> projection,java.util.function.Consumer<ConnectionHolder> authority){
        binding(b);Objects.requireNonNull(projection);ConnectionHolder holder=joined();Connection connection=holder.getConnection();Thread thread=Thread.currentThread();
        Runnable physical=()->{if(Thread.currentThread()!=thread||joined()!=holder||holder.getConnection()!=connection)throw unavailable();};
        Runnable admitted=()->{physical.run();authority.accept(holder);physical.run();};
        admitted.run();
        Optional<Policy> active=enabled?policy():Optional.empty();
        Result result;
        if(!enabled)result=new Unavailable(UnavailableReason.SOURCE_UNAVAILABLE);
        else if(active.isEmpty())result=new Unavailable(UnavailableReason.POLICY_UNAVAILABLE);
        else{lock(b.parcelId(),true);admitted.run();result=stored(b,active.orElseThrow());}
        Result captured=result;boolean[] live={true};
        Runnable sourceCurrent=()->{physical.run();if(captured instanceof Available&&!Objects.equals(active,policy()))throw unavailable();
            if(captured instanceof Available&&!captured.equals(stored(b,active.orElseThrow())))throw unavailable();};
        View view=new View(){
            private void current(){if(!live[0])throw unavailable();admitted.run();}
            public Result result(){current();return captured;}
            public void requireCurrent(Object resource){current();if(resource!=holder&&resource!=connection)throw unavailable();sourceCurrent.run();}
        };
        try{
            T value=projection.apply(view);view.requireCurrent(holder);
            if(captured instanceof Available)TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){if(readOnly)throw unavailable();sourceCurrent.run();}
            });
            return value;
        }finally{live[0]=false;}
    }
    /** Called only after insertion of the original new Booking receipt, never replay/read. */
    void initializeFresh(UUID shipment,UUID operation){
        if(!enabled)return;ConnectionHolder holder=joined();Policy active=policy().orElseThrow(JdbcDeliveryRestrictionReads::unavailable);
        if(shipment==null||operation==null||operation.equals(new UUID(0,0)))throw unavailable();
        var bookings=jdbc.query("SELECT owner_type,booking_state,carrier_state,quote_id,quote_snapshot::text FROM orders.pilot_shipment WHERE id=?",(r,n)->new String[]{r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5)},shipment);
        if(bookings.size()!=1)throw unavailable();String[] row=bookings.getFirst();
        List<UUID> parcels=jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",(r,n)->r.getObject(1,UUID.class),shipment);
        if (!"CONFIRMED".equals(row[1]) || !"NOT_ACCEPTED".equals(row[2]) || parcels.isEmpty()) throw unavailable();
        if (JSON.readTree(row[4]).path("pickupSelection").isObject()) {
            // Only JdbcFreshPickupBookings may create the V69 baseline, after verifying
            // the current request and original receipt. The receipt cannot commit alone.
            requirePickupCompletion(holder, active, shipment, operation, parcels);
            return;
        }
        if (!knownBookingFormat(row[0], row[4], shipment, row[3], parcels.size())) throw unavailable();
        insertFreshBaselines(holder, active, shipment, operation, parcels);
    }

    private void requirePickupCompletion(ConnectionHolder holder, Policy active, UUID shipment,
                                         UUID operation, List<UUID> expected) {
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || thread != Thread.currentThread() || joined() != holder || holder.isRollbackOnly()
                        || holder.getConnection() != connection || !policy().equals(Optional.of(active))) throw unavailable();
                var completed = jdbc.query("""
                        SELECT d.parcel_id
                          FROM orders.delivery_restriction_revision d
                          JOIN orders.pickup_request_revision r ON r.shipment_id=d.shipment_id
                           AND r.operation_key=d.booking_operation_key AND r.operation='BOOK' AND r.revision=1
                          JOIN orders.terminal_delivery_revision t ON t.shipment_id=d.shipment_id
                           AND t.parcel_id=d.parcel_id AND t.revision=1 AND t.observation='NONE'
                           AND t.booking_operation_key=d.booking_operation_key
                         WHERE d.shipment_id=? AND d.revision=1 AND d.booking_operation_key=?
                           AND d.policy_reference=? AND d.policy_version=? AND d.source_kind='BOOKING_BASELINE'
                           AND d.xmin=pg_current_xact_id()::xid AND r.xmin=pg_current_xact_id()::xid
                           AND t.xmin=pg_current_xact_id()::xid
                         ORDER BY d.parcel_id
                        """, (row,n) -> row.getObject(1,UUID.class), shipment,operation,active.reference(),active.version());
                if (!expected.equals(completed)) throw unavailable();
            }
        });
    }

    /** V88 only. Never expand knownBookingFormat for ordinary eligibility or historical rows. */
    void initializeFreshPickup(ConnectionHolder holder, PickupRequestReads.Current issued, UUID operation) {
        if (!enabled || joined() != holder) throw unavailable();
        var active = policy().orElseThrow(JdbcDeliveryRestrictionReads::unavailable);
        var snapshot = issued.snapshot();
        var shipment = snapshot.booking().shipmentId();
        var rows = jdbc.query("""
                SELECT s.owner_type, s.quote_id, (s.quote_snapshot - 'pickupSelection')::text AS base_quote
                  FROM orders.pilot_shipment s
                  JOIN orders.pickup_request_revision r ON r.shipment_id=s.id AND r.quote_id=s.quote_id
                 WHERE s.id=? AND r.request_id=? AND r.operation_key=? AND r.revision=1 AND r.operation='BOOK'
                   AND r.xmin=pg_current_xact_id()::xid AND s.xmin=pg_current_xact_id()::xid
                   AND s.booking_state='CONFIRMED' AND s.carrier_state='NOT_ACCEPTED'
                   AND s.quote_snapshot #> '{route,dropOffCode}'='null'::jsonb
                   AND jsonb_typeof(s.quote_snapshot->'pickupSelection')='object'
                """, (rs,n) -> knownBookingFormat(rs.getString("owner_type"), rs.getString("base_quote"),
                        shipment, rs.getString("quote_id"), snapshot.parcels().size()),
                shipment, snapshot.request().id(), operation);
        if (!rows.equals(List.of(true))) throw unavailable();
        var parcels = jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",
                (rs,n) -> rs.getObject(1,UUID.class), shipment);
        if (parcels.size() != snapshot.parcels().size() || !new HashSet<>(parcels).equals(
                new HashSet<>(snapshot.parcels().stream().map(StationParcelReads.Binding::parcelId).toList())))
            throw unavailable();
        insertFreshBaselines(holder, active, shipment, operation, parcels);
    }

    private void insertFreshBaselines(ConnectionHolder holder, Policy active, UUID shipment,
                                      UUID operation, List<UUID> parcels) {
        // The new known non-COD Booking format plus active initial-state policy,
        // exact set and SQL-verified fresh receipt establish this baseline.
        // No historical/missing source or arbitrary caller assertion is promoted.
        for(UUID parcel:parcels){
            lock(parcel,false);
            int inserted=jdbc.update("INSERT INTO orders.delivery_restriction_revision(parcel_id,shipment_id,revision,source_reference,source_kind,booking_operation_key,policy_reference,policy_version,restriction_disposition,hold_disposition,cancellation_disposition,return_disposition) VALUES (?,?,1,?,'BOOKING_BASELINE',?,?,?,'CLEAR','CLEAR','CLEAR','CLEAR')",parcel,shipment,UUID.randomUUID(),operation,active.reference(),active.version());
            if(inserted!=1)throw unavailable();
        }
        if(joined()!=holder||!policy().equals(Optional.of(active)))throw unavailable();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){if(readOnly||joined()!=holder||!policy().equals(Optional.of(active)))throw unavailable();}
        });
    }
}

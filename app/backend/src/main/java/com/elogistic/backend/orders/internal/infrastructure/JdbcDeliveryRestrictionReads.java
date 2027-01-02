package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.PendingCodBookings.Booking;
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
public final class JdbcDeliveryRestrictionReads implements DeliveryRestrictionReads, PendingCodBookings, PendingCodBookings.BeforeRelease, PendingCodBookings.Modes {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String LOCK="pg_catalog.hashtextextended('orders.delivery_restriction_revision/v1:'||?::text,0)";
    private static final Set<String> PERSONAL_QUOTE=Set.of("id","accountId","draftId","draftVersion","tariffVersion","route","parcels","feeLines","totalVnd","taxTreatment","createdAt","expiresAt","consumedBy");
    private static final Set<String> BUSINESS_QUOTE=Set.of("id","organizationId","facilityId","creatorAccountId","preparationId","preparationVersion","contractId","contractVersion","tariffVersion","route","parcels","feeLines","totalVnd","taxTreatment","createdAt","expiresAt","consumedBy");
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final Function<CodSelection,Optional<Policy>> codPolicies;
    private final Supplier<Optional<Policy>> policies;
    public JdbcDeliveryRestrictionReads(DataSource source,boolean enabled,Supplier<Optional<Policy>> policies){
        this(source,enabled,policies,5);
    }
    public JdbcDeliveryRestrictionReads(DataSource source,boolean enabled,Supplier<Optional<Policy>> policies,int queryTimeoutSeconds){
        this(source,enabled,policies,queryTimeoutSeconds,selection -> Optional.empty());
    }
    public JdbcDeliveryRestrictionReads(DataSource source,boolean enabled,Supplier<Optional<Policy>> policies,
                                        int queryTimeoutSeconds,Function<CodSelection,Optional<Policy>> codPolicies){
        this.codPolicies=Objects.requireNonNull(codPolicies);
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
                &&Set.of("INTRA","INTER","LOCAL").contains(route.path("classification").asString());
        }catch(RuntimeException invalid){return false;}
    }
    private static CodSelection terms(String owner, tools.jackson.databind.JsonNode raw) {
        if (raw == null) return null;
        CodSelection selection;
        try {
            selection = JSON.treeToValue(raw,CodSelection.class);
        } catch (tools.jackson.core.JacksonException invalid) {
            throw unavailable();
        }
        boolean personal = "PERSONAL".equals(owner);
        if (selection == null || !JSON.readTree(JSON.writeValueAsString(selection)).equals(raw)
                || !(personal ? "PERSONAL_COD_CASH_V1".equals(selection.policyVersion()) && "TEST".equals(selection.environment())
                        : "BUSINESS".equals(owner) && "BUSINESS_COD_CASH_V1".equals(selection.policyVersion()))
                || selection.amountVnd() > (personal ? 5_000_000 : 10_000_000)) throw unavailable();
        return selection;
    }

    // Only for consumers that already have a current assignment. A COD quote must never satisfy
    // the ordinary delivery authorization path just because its non-financial fields match.
    static boolean knownPickupFormat(String owner,String raw,UUID shipment,String quoteId,long count) {
        var quote = (tools.jackson.databind.node.ObjectNode) JSON.readTree(raw);
        var cod = terms(owner,quote.remove("codSelection"));
        if (cod != null && !"TEST".equals(cod.environment())) return false;
        return knownBookingFormat(owner,JSON.writeValueAsString(quote),shipment,quoteId,count);
    }

    private static void checkMethod(tools.jackson.databind.node.ObjectNode quote) {
        var raw = quote.remove("pickupSelection");
        var route = quote.path("route");
        if (raw == null) {
            if (route.path("dropOffCode").asString("").isBlank()) throw unavailable();
        } else {
            var pickup = JSON.treeToValue(raw,com.elogistic.backend.pricing.api.PickupSelection.class);
            if (pickup == null || !JSON.readTree(JSON.writeValueAsString(pickup)).equals(raw)
                    || !route.path("dropOffCode").isNull() || !pickup.areaCode().equals(route.path("originCode").asString()))
                throw unavailable();
        }
    }

    static boolean knownNonCodFormat(String owner,String raw,UUID shipment,String quoteId,long count) {
        var quote = (tools.jackson.databind.node.ObjectNode) JSON.readTree(raw);
        if (quote.has("codSelection")) return false;
        if (quote.has("pickupSelection")) {
            checkMethod(quote);
            return knownBookingFormat(owner,JSON.writeValueAsString(quote),shipment,quoteId,count);
        }
        return knownBookingFormat(owner,raw,shipment,quoteId,count);
    }

    static boolean knownDeliveryFormat(String owner,String raw,UUID shipment,String quoteId,long count) {
        var quote = (tools.jackson.databind.node.ObjectNode) JSON.readTree(raw);
        boolean pickup = quote.has("pickupSelection");
        checkMethod(quote);
        var cod = terms(owner,quote.remove("codSelection"));
        if (pickup && cod != null && !"TEST".equals(cod.environment())) return false;
        return knownBookingFormat(owner,JSON.writeValueAsString(quote),shipment,quoteId,count);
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
                    knownNonCodFormat(r.getString("owner_type"),r.getString("quote_snapshot"),b.shipmentId(),r.getObject("quote_id",UUID.class).toString(),r.getLong("parcel_count"))),b.parcelId(),b.shipmentId());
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
    /** Resolve only immutable internal membership. Do not grant sibling access or
     * classify a missing/invalid row as a non-COD Booking. */
    @Override public Optional<List<StationParcelReads.Binding>> requiredGroup(
            StationParcelReads.Access access, StationParcelReads.Binding anchor) {
        binding(anchor);
        if (!enabled || access == null) throw unavailable();
        var holder = joined();
        var connection = holder.getConnection();
        Runnable current = () -> {
            if (joined() != holder || holder.getConnection() != connection) throw unavailable();
            access.requireCurrent(holder);
            access.requireHeld(anchor);
            if (joined() != holder || holder.getConnection() != connection) throw unavailable();
        };
        current.run();
        var result = bookingGroup(anchor);
        current.run();
        return result;
    }

    Optional<List<StationParcelReads.Binding>> bookingGroup(StationParcelReads.Binding anchor) {
        var rows = jdbc.query("""
            SELECT s.owner_type, s.quote_snapshot::text AS snapshot, s.quote_id,
                   ARRAY(SELECT p.id FROM orders.pilot_parcel p WHERE p.shipment_id=s.id ORDER BY p.id) AS parcels
            FROM orders.pilot_shipment s
            JOIN orders.pilot_parcel a ON a.shipment_id=s.id
            WHERE s.id=? AND a.id=? AND s.booking_state='CONFIRMED'
            """, (rs, n) -> {
                var fields = JSON.readTree(rs.getString("snapshot"));
                if (fields == null || !fields.isObject()) throw unavailable();
                var array = rs.getArray("parcels");
                List<UUID> ids;
                try { ids = List.of((UUID[]) array.getArray()); }
                finally { array.free(); }
                if (!ids.contains(anchor.parcelId())) throw unavailable();
                if (!fields.has("codSelection")) {
                    if (!knownNonCodFormat(rs.getString("owner_type"), rs.getString("snapshot"),
                            anchor.shipmentId(), rs.getObject("quote_id", UUID.class).toString(), ids.size()))
                        throw unavailable();
                    return Optional.<List<StationParcelReads.Binding>>empty();
                }
                // Discovery must not disclose Business terms before COD authorization.
                // retainedBooking validates the entire snapshot under the ordered locks.
                var owner = rs.getString("owner_type");
                var selection = fields.get("codSelection");
                if (!selection.isObject()) throw unavailable();
                if ("PERSONAL".equals(owner)) terms(owner,selection);
                else if (!"BUSINESS".equals(owner)) throw unavailable();
                return Optional.of(ids.stream().map(p -> new StationParcelReads.Binding(p, anchor.shipmentId())).toList());
            }, anchor.shipmentId(), anchor.parcelId());
        if (rows.size() != 1) throw unavailable();
        return rows.getFirst();
    }

    @Override public Booking requireComplete(StationParcelReads.Access access, String environment,
                                              List<StationParcelReads.Binding> selected) {
        if (!enabled || access == null || selected == null || selected.isEmpty()
                || !("LOCAL".equals(environment) || "TEST".equals(environment))) throw unavailable();
        var bindings = List.copyOf(selected);
        bindings.forEach(JdbcDeliveryRestrictionReads::binding);
        UUID shipment = bindings.getFirst().shipmentId();
        if (bindings.stream().anyMatch(b -> !shipment.equals(b.shipmentId()))) throw unavailable();
        var ids = bindings.stream().map(StationParcelReads.Binding::parcelId).sorted().toList();
        if (ids.stream().distinct().count() != ids.size()) throw unavailable();
        var holder = joined();
        var connection = holder.getConnection();
        Runnable authorized = () -> {
            if (joined() != holder || holder.getConnection() != connection) throw unavailable();
            access.requireCurrent(holder);
            bindings.forEach(access::requireHeld);
            if (joined() != holder || holder.getConnection() != connection) throw unavailable();
        };
        authorized.run();
        ids.forEach(id -> lock(id, true));
        authorized.run();
        var booking = retainedBooking(shipment, environment);
        if (!booking.parcels().equals(ids)) throw unavailable();
        authorized.run();
        return booking;
    }

    /** Caller already holds Orders locks before Dispatch. Never reacquire them in the opposite order. */
    @Override public Optional<Booking> findReleased(PendingCodBookings.Access access, String environment,
                                                    UUID shipment, List<UUID> released) {
        if (!enabled || access == null || shipment == null || shipment.equals(new UUID(0, 0))
                || !("LOCAL".equals(environment) || "TEST".equals(environment))) throw unavailable();
        var ids = List.copyOf(released);
        if (ids.isEmpty() || ids.contains(new UUID(0, 0)) || ids.stream().distinct().count() != ids.size())
            throw unavailable();
        var holder = joined();
        var connection = holder.getConnection();
        access.requireReleased(holder, environment, shipment, ids);
        if (joined() != holder || holder.getConnection() != connection) throw unavailable();
        var booked = retainedBooking(shipment, environment);
        if (!new HashSet<>(booked.parcels()).containsAll(ids)) throw unavailable();
        access.requireReleased(holder, environment, shipment, ids);
        if (joined() != holder || holder.getConnection() != connection) throw unavailable();
        return ids.size() == booked.parcels().size() ? Optional.of(booked) : Optional.empty();
    }

    private Booking retainedBooking(UUID shipment, String environment) {
        var holder = joined();
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        Runnable same = () -> {
            if (Thread.currentThread() != thread || joined() != holder || holder.getConnection() != connection)
                throw unavailable();
        };
        var booked = bookedCod(shipment, environment);
        same.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                same.run();
                if (readOnly || !booked.equals(bookedCod(shipment, environment))) throw unavailable();
                same.run();
            }
        });
        return booked;
    }

    private Booking bookedCod(UUID shipment, String environment) {
        var rows = jdbc.query("""
            SELECT s.owner_type, s.owner_id, s.organization_id, s.quote_id, coalesce(b.operation_key,pb.operation_key) AS operation_key, s.quote_snapshot::text AS snapshot,
                   ARRAY(SELECT p.id FROM orders.pilot_parcel p WHERE p.shipment_id=s.id ORDER BY p.id) AS parcels
            FROM orders.pilot_shipment s
            LEFT JOIN orders.pilot_booking_receipt pb ON s.owner_type='PERSONAL' AND pb.shipment_id=s.id
                AND pb.owner_id=s.owner_id AND pb.draft_id=s.draft_id AND pb.draft_version=s.draft_version AND pb.quote_id=s.quote_id
            LEFT JOIN orders.organization_booking_receipt b ON s.owner_type='BUSINESS' AND b.target_id=s.id AND b.quote_id=s.quote_id
                AND b.organization_id=s.organization_id AND b.actor_account_id=s.creator_account_id
                AND b.facility_id IS NOT DISTINCT FROM s.facility_id
                AND b.preparation_id=s.organization_preparation_id AND b.expected_version=s.organization_preparation_version
            WHERE s.id=? AND s.booking_state='CONFIRMED'
              AND ((b.operation_key IS NOT NULL AND s.quote_snapshot->>'organizationId'=s.organization_id::text)
                OR (pb.operation_key IS NOT NULL AND s.quote_snapshot->>'accountId'=s.owner_id::text))
              AND s.quote_snapshot->'codSelection'->>'environment'=?
              AND NOT EXISTS (
                SELECT FROM orders.pilot_parcel p WHERE p.shipment_id=s.id AND NOT EXISTS (
                  SELECT FROM orders.delivery_restriction_revision r
                  WHERE r.parcel_id=p.id AND r.shipment_id=p.shipment_id AND r.revision=1
                    AND r.source_kind='BOOKING_BASELINE' AND r.booking_operation_key=coalesce(b.operation_key,pb.operation_key)
                    AND r.policy_reference=s.quote_snapshot->'codSelection'->>'policyVersion' AND r.policy_version='1'
                    AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
                    AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'
                    AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision later
                                    WHERE later.parcel_id=p.id AND later.revision>r.revision)))
            """, (row, index) -> {
                UUID quote = row.getObject("quote_id", UUID.class);
                var array = row.getArray("parcels");
                List<UUID> parcels;
                try { parcels = List.of((UUID[]) array.getArray()); }
                finally { array.free(); }
                var snapshot = JSON.readTree(row.getString("snapshot"));
                if (!(snapshot instanceof tools.jackson.databind.node.ObjectNode fields)) throw unavailable();
                var stored = fields.remove("codSelection");
                String owner = row.getString("owner_type");
                var selection = terms(owner,stored);
                checkMethod(fields);
                if (selection == null || !environment.equals(selection.environment())
                        || !knownBookingFormat(owner, JSON.writeValueAsString(fields), shipment,
                                quote.toString(), parcels.size())) throw unavailable();
                initialPolicy(selection);
                return new Booking(shipment, row.getObject("organization_id", UUID.class), row.getObject("owner_id",UUID.class), quote,
                        row.getObject("operation_key", UUID.class), selection, parcels);
            }, shipment, environment);
        if (rows.size() != 1) throw unavailable();
        return rows.getFirst();
    }

    /** Called only after insertion of the original new Booking receipt, never replay/read. */
    void initializeFresh(UUID shipment,UUID operation){
        initializeFresh(shipment,operation,null);
    }

    private Policy initialPolicy(CodSelection cod) {
        if(cod==null) return policy().orElseThrow(JdbcDeliveryRestrictionReads::unavailable);
        return codPolicies.apply(cod).filter(p -> "1".equals(p.version()) && p.reference().equals(cod.policyVersion()))
                .orElseThrow(JdbcDeliveryRestrictionReads::unavailable);
    }

    void initializeFresh(UUID shipment,UUID operation,CodSelection cod){
        if(!enabled) {
            if(cod!=null) throw unavailable();
            return;
        }
        ConnectionHolder holder=joined();
        Policy active=initialPolicy(cod);
        if(shipment==null||operation==null||operation.equals(new UUID(0,0)))throw unavailable();
        var bookings=jdbc.query("SELECT owner_type,booking_state,carrier_state,quote_id,quote_snapshot::text FROM orders.pilot_shipment WHERE id=?",(r,n)->new String[]{r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5)},shipment);
        if(bookings.size()!=1)throw unavailable();String[] row=bookings.getFirst();
        List<UUID> parcels=jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",(r,n)->r.getObject(1,UUID.class),shipment);
        if (!"CONFIRMED".equals(row[1]) || !"NOT_ACCEPTED".equals(row[2]) || parcels.isEmpty()) throw unavailable();
        if (JSON.readTree(row[4]).path("pickupSelection").isObject()) {
            if (!Objects.equals(cod,terms(row[0],JSON.readTree(row[4]).get("codSelection")))) throw unavailable();
            // Only JdbcFreshPickupBookings may create the V69 baseline, after verifying
            // the current request and original receipt. The receipt cannot commit alone.
            requirePickupCompletion(holder, active, shipment, operation, parcels, cod);
            return;
        }
        String base=row[4];
        if(cod!=null) {
            if(!(JSON.readTree(base) instanceof tools.jackson.databind.node.ObjectNode snapshot))
                throw unavailable();
            var stored=snapshot.remove("codSelection");
            if(!cod.equals(terms(row[0],stored))
                    || snapshot.path("route").path("dropOffCode").asString("").isBlank()) throw unavailable();
            base=JSON.writeValueAsString(snapshot);
        }
        // Do not admit COD snapshots through the non-COD eligibility reader.
        if(!"CONFIRMED".equals(row[1])||!"NOT_ACCEPTED".equals(row[2])||!knownBookingFormat(row[0],base,shipment,row[3],parcels.size()))throw unavailable();
        insertFreshBaselines(holder, active, shipment, operation, parcels, cod);
    }

    private void requirePickupCompletion(ConnectionHolder holder, Policy active, UUID shipment,
                                         UUID operation, List<UUID> expected, CodSelection cod) {
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || thread != Thread.currentThread() || joined() != holder || holder.isRollbackOnly()
                        || holder.getConnection() != connection || !active.equals(initialPolicy(cod))) throw unavailable();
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
                """, (rs,n) -> {
                    var owner = rs.getString("owner_type");
                    var fields = (tools.jackson.databind.node.ObjectNode) JSON.readTree(rs.getString("base_quote"));
                    var cod = terms(owner,fields.remove("codSelection"));
                    if (!knownBookingFormat(owner,JSON.writeValueAsString(fields),shipment,rs.getString("quote_id"),
                            snapshot.parcels().size())) throw unavailable();
                    return Optional.ofNullable(cod);
                }, shipment, snapshot.request().id(), operation);
        if (rows.size()!=1) throw unavailable();
        var cod = rows.getFirst().orElse(null);
        var parcels = jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",
                (rs,n) -> rs.getObject(1,UUID.class), shipment);
        if (parcels.size() != snapshot.parcels().size() || !new HashSet<>(parcels).equals(
                new HashSet<>(snapshot.parcels().stream().map(StationParcelReads.Binding::parcelId).toList())))
            throw unavailable();
        insertFreshBaselines(holder, initialPolicy(cod), shipment, operation, parcels, cod);
    }

    private void insertFreshBaselines(ConnectionHolder holder, Policy active, UUID shipment,
                                      UUID operation, List<UUID> parcels, CodSelection cod) {
        // The validated fresh Booking plus its own active initial-state policy,
        // exact set and SQL-verified fresh receipt establish this baseline.
        // No historical/missing source or arbitrary caller assertion is promoted.
        for(UUID parcel:parcels){
            lock(parcel,false);
            int inserted=jdbc.update("INSERT INTO orders.delivery_restriction_revision(parcel_id,shipment_id,revision,source_reference,source_kind,booking_operation_key,policy_reference,policy_version,restriction_disposition,hold_disposition,cancellation_disposition,return_disposition) VALUES (?,?,1,?,'BOOKING_BASELINE',?,?,?,'CLEAR','CLEAR','CLEAR','CLEAR')",parcel,shipment,UUID.randomUUID(),operation,active.reference(),active.version());
            if(inserted!=1)throw unavailable();
        }
        if(joined()!=holder||!active.equals(initialPolicy(cod)))throw unavailable();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){if(readOnly||joined()!=holder||!active.equals(initialPolicy(cod)))throw unavailable();}
        });
    }

    @Override public Optional<Booking> failureBooking(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Access actor,
            com.elogistic.backend.orders.api.FailedDeliveryReads.Release release,Runnable verify) {
        if (!enabled || !"TEST".equals(actor.environment())) throw unavailable();
        var resource=joined();
        actor.requireCurrent(resource);
        if (!actor.accountId().equals(release.courierId())) throw unavailable();
        var group=bookingGroup(release.binding());
        if (group.isEmpty()) return Optional.empty();
        var members=group.orElseThrow();
        new FailedDeliveryLedger(jdbc,"TEST").lock(members);
        actor.requireCurrent(resource);
        verify.run();
        var booking=retainedBooking(release.binding().shipmentId(),"TEST");
        if (!booking.parcels().equals(members.stream().map(StationParcelReads.Binding::parcelId).sorted().toList()))
            throw unavailable();
        actor.requireCurrent(resource);
        return Optional.of(booking);
    }

    @Override public Mode verifyMode(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Access admission,
                                     StationParcelReads.Binding anchor, Runnable verifyCodLoad,
                                     Runnable verifyReleasedParcel) {
        binding(anchor);
        if (!enabled || admission == null || !Set.of("LOCAL", "TEST").contains(admission.environment()))
            throw unavailable();
        var holder = joined();
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        Runnable current = () -> {
            if (thread != Thread.currentThread() || joined() != holder || holder.getConnection() != connection)
                throw unavailable();
            admission.requireCurrent(holder);
        };
        current.run();
        // Only route on a validated immutable Booking. The callback acquires the
        // ordered V69/V71 locks before Dispatch, including every member for COD.
        var group = bookingGroup(anchor);
        current.run();
        if (group.isPresent()) {
            verifyCodLoad.run(); // retainedBooking also rechecks the complete set through commit
            current.run();
            if (!group.equals(bookingGroup(anchor))) throw unavailable();
            return Mode.COD;
        }
        verifyReleasedParcel.run();
        current.run();
        // The owning completion still holds the single parcel's prefix locks.
        return readBound(anchor, view -> {
            if (!(view.result() instanceof Available available)) throw unavailable();
            var facts = available.snapshot();
            if (!anchor.equals(facts.binding()) || List.of(facts.restriction(), facts.hold(),
                    facts.cancellation(), facts.returnDisposition()).stream()
                    .anyMatch(check -> check.disposition() != Disposition.CLEAR)) throw unavailable();
            return Mode.NON_COD;
        }, admission::requireCurrent);
    }
}

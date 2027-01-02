package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.orders.api.CourierDeliveryCompletions.Code.*;

/** Owning metadata only. Unregistered: no HTTP, scanner, filesystem or target activation.
 * All business callbacks join the original issued RC resource. Only the separate
 * short I/O permit reauthorization probe may create a transaction outside a callback. */
public final class JdbcCourierDeliveryCompletions implements CourierDeliveryCompletions, com.elogistic.backend.orders.api.ReleasedCodLoads {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final Object DISCOVERY_MARKER=new Object();
    private final DataSource source;private final JdbcTemplate jdbc;private final String environment;
    private final BooleanSupplier ready;private final Clock clock;private final long reservationMillis;
    private final JdbcFailedDelivery failures;
    private final JdbcDeliveryRestrictionReads bookingModes;
    private record Physical(ConnectionHolder holder,Connection connection,Thread thread){}
    private record Native(UUID actor,UUID session,long security,UUID request,String environment){}
    private record NativeState(String full,UUID site,UUID actor,UUID movement,long custody){}
    private record Header(UUID sourceReference,UUID bookingKey,long version,String state,UUID attempt,UUID event,Instant occurred){}
    private record Reserved(UUID id,UUID object,Reference reference,StationParcelReads.Binding binding,Native owner,
                            UUID site,UUID movement,long custody,long originalVersion,Content content,Instant expires,Receipt receipt,String digest){}
    private record Accepted(UUID id,Instant accepted,Instant retained,Receipt receipt,String digest){}
    private record Attempt(UUID id,UUID pod,Receipt receipt,String digest){}
    public JdbcCourierDeliveryCompletions(DataSource source,String environment,BooleanSupplier ready,Clock clock,Duration reservationTtl){
        this(source,environment,ready,clock,reservationTtl,null);
    }
    public JdbcCourierDeliveryCompletions(DataSource source,String environment,BooleanSupplier ready,Clock clock,Duration reservationTtl,
            JdbcFailedDelivery failures){
        this.failures=failures;
        this.bookingModes=failures==null?null:new JdbcDeliveryRestrictionReads(source,true,Optional::empty);
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=Objects.requireNonNull(environment);this.ready=Objects.requireNonNull(ready);this.clock=Objects.requireNonNull(clock);
        if(reservationTtl==null||reservationTtl.toMillis()<1000||reservationTtl.toMillis()>300000)throw new IllegalArgumentException("POD_RESERVATION_TTL_INVALID");
        reservationMillis=reservationTtl.toMillis();
    }
    private static Failure fail(Code code){return new Failure(code);}
    private static void id(UUID value){if(value==null||value.equals(new UUID(0,0)))throw fail(VALIDATION_FAILED);}
    private Physical physical(){
        if(!ready.getAsBoolean()||!Set.of("LOCAL","TEST").contains(environment)
            ||!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isSynchronizationActive()
            ||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))throw fail(SOURCE_UNAVAILABLE);
        try{Connection c=holder.getConnection();if(c.getAutoCommit()||c.isReadOnly()||c.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(SOURCE_UNAVAILABLE);
            return new Physical(holder,c,Thread.currentThread());}catch(SQLException e){throw fail(SOURCE_UNAVAILABLE);}
    }
    private void same(Physical original){var now=physical();if(now.holder()!=original.holder()||now.connection()!=original.connection()||now.thread()!=original.thread())throw fail(AUTHORITY_REQUIRED);}
    private Native nativeAccess(Access access,Physical physical){
        Objects.requireNonNull(access).requireCurrent(physical.holder());
        Native n=new Native(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId(),access.environment());
        id(n.actor());id(n.session());id(n.request());if(!environment.equals(n.environment())||n.security()<1||n.security()>9007199254740991L)throw fail(AUTHORITY_REQUIRED);return n;
    }
    private static Failure translated(DataAccessException error){
        String message=Objects.toString(error.getMostSpecificCause().getMessage(),"");
        for(Code code:Code.values())if(message.contains(code.name()))return fail(code);
        if(message.contains("RESERVATION_STALE"))return fail(PRECONDITION_STALE);
        if(error.getMostSpecificCause() instanceof SQLException sql){if("42501".equals(sql.getSQLState()))return fail(AUTHORITY_REQUIRED);if("23505".equals(sql.getSQLState()))return fail(STATE_CONFLICT);}
        return fail(SOURCE_UNAVAILABLE);
    }
    private static Instant instant(ResultSet r,String name)throws SQLException{return r.getTimestamp(name).toInstant();}
    private static String json(Object value){try{return JSON.writeValueAsString(value);}catch(RuntimeException e){throw fail(VALIDATION_FAILED);}}
    private void prefix(StationParcelReads.Binding binding){
        id(binding.parcelId());id(binding.shipmentId());
        prefix(List.of(binding));
    }
    private void prefix(List<StationParcelReads.Binding> ordered){
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(5279420865908921433)",(r,n)->0);
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(730021,1)",(r,n)->0);
        for(var binding:ordered) jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended('orders.delivery_restriction_revision/v1:'||?::text,0))",(r,n)->0,binding.parcelId());
        for(var binding:ordered) jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('orders.terminal_delivery_revision/v1:'||?::text,0))",(r,n)->0,binding.parcelId());
    }
    private NativeState nativeState(Native actor,Reference ref,StationParcelReads.Binding binding){
        String input=json(Map.of("assignmentId",ref.assignmentId(),"assignmentVersion",ref.assignmentVersion(),"parcelId",binding.parcelId(),"shipmentId",binding.shipmentId()));
        var rows=jdbc.query("""
            WITH proof AS (SELECT dispatch.delivery_release_courier_read(?,?,?,?, 'RELEASED',?::jsonb) AS value)
            SELECT value::text AS source_json,(value#>>'{snapshot,siteId}')::uuid AS site,
             (value#>>'{snapshot,courierId}')::uuid AS actor,(value#>>'{snapshot,movementId}')::uuid AS movement,
             (SELECT (item->>'custodyVersion')::bigint FROM jsonb_array_elements(value#>'{snapshot,items}') item
              WHERE item->'binding'->>'parcelId'=? AND item->'binding'->>'shipmentId'=?) AS custody
            FROM proof
            """,(r,n)->new NativeState(r.getString("source_json"),r.getObject("site",UUID.class),r.getObject("actor",UUID.class),r.getObject("movement",UUID.class),r.getLong("custody")),
            actor.actor(),actor.session(),actor.security(),environment,input,binding.parcelId().toString(),binding.shipmentId().toString());
        if(rows.size()!=1)throw fail(SOURCE_UNAVAILABLE);var value=rows.getFirst();
        if(value.full()==null||!actor.actor().equals(value.actor())||value.site()==null||value.movement()==null||value.custody()<2)throw fail(SOURCE_UNAVAILABLE);return value;
    }
    private Header header(StationParcelReads.Binding b){
        var rows=jdbc.query("""
            SELECT r.*,s.environment FROM orders.terminal_delivery_revision r JOIN orders.terminal_delivery_source s ON s.reference=r.source_reference
            WHERE r.parcel_id=? AND r.shipment_id=? AND s.environment=? AND s.revision=1
             AND s.schema_version='TERMINAL_DELIVERY_SOURCE_1' AND s.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND s.policy_version='1'
            ORDER BY r.revision DESC LIMIT 1
            """,(r,n)->new Header(r.getObject("source_reference",UUID.class),r.getObject("booking_operation_key",UUID.class),r.getLong("revision"),r.getString("observation"),
                r.getObject("attempt_id",UUID.class),r.getObject("event_id",UUID.class),r.getTimestamp("occurred_at")==null?null:instant(r,"occurred_at")),b.parcelId(),b.shipmentId(),environment);
        if(rows.size()!=1)throw fail(SOURCE_UNAVAILABLE);var h=rows.getFirst();
        if(!(h.version()==1&&"NONE".equals(h.state())||h.version()==2&&"DELIVERED".equals(h.state())))throw fail(SOURCE_UNAVAILABLE);return h;
    }
    private DeliveryAddress bookedDestination(StationParcelReads.Binding binding, UUID bookingKey) {
        var addresses = jdbc.query("""
            SELECT s.owner_type, s.quote_snapshot::text AS quote, s.quote_id,
                   (SELECT count(*) FROM orders.pilot_parcel item WHERE item.shipment_id=s.id) AS parcel_count,
                   s.draft_snapshot #>> '{recipient,address,addressLine}' AS line,
                   s.draft_snapshot #>> '{recipient,address,locality}' AS locality,
                   s.draft_snapshot #>> '{recipient,address,administrativeArea}' AS area
              FROM orders.pilot_shipment s
              JOIN orders.pilot_parcel p ON p.shipment_id=s.id
              JOIN orders.delivery_restriction_revision b ON b.shipment_id=s.id AND b.parcel_id=p.id
             WHERE s.id=? AND p.id=? AND s.booking_state='CONFIRMED'
               AND b.revision=1 AND b.source_kind='BOOKING_BASELINE' AND b.booking_operation_key=?
               AND s.draft_snapshot #>> '{recipient,address,country}'='VN'
               AND jsonb_typeof(s.draft_snapshot #> '{recipient,address,addressLine}')='string'
               AND jsonb_typeof(s.draft_snapshot #> '{recipient,address,locality}')='string'
               AND jsonb_typeof(s.draft_snapshot #> '{recipient,address,administrativeArea}')='string'
            """, (row, index) -> {
                if (!JdbcDeliveryRestrictionReads.knownDeliveryFormat(row.getString("owner_type"),
                        row.getString("quote"), binding.shipmentId(), row.getString("quote_id"),
                        row.getLong("parcel_count"))) throw fail(SOURCE_UNAVAILABLE);
                return new DeliveryAddress(row.getString("line"), row.getString("locality"), row.getString("area"));
            }, binding.shipmentId(), binding.parcelId(), bookingKey);
        if (addresses.size() != 1) throw fail(SOURCE_UNAVAILABLE);
        return addresses.getFirst();
    }
    private Receipt receipt(ResultSet r,UUID target,long version,boolean replay)throws SQLException{return new Receipt(r.getObject("operation_id",UUID.class),target,version,replay,instant(r,"created_at"));}
    private Reserved reserved(ResultSet r)throws SQLException{
        UUID pod=r.getObject("id",UUID.class);return new Reserved(pod,r.getObject("server_object_id",UUID.class),new Reference(r.getObject("assignment_id",UUID.class),r.getLong("assignment_version")),
            new StationParcelReads.Binding(r.getObject("parcel_id",UUID.class),r.getObject("shipment_id",UUID.class)),
            new Native(r.getObject("actor_id",UUID.class),r.getObject("session_id",UUID.class),r.getLong("security_version"),r.getObject("request_id",UUID.class),r.getString("environment")),
            r.getObject("site_id",UUID.class),r.getObject("release_movement_id",UUID.class),r.getLong("custody_version"),r.getLong("expected_version"),new Content(r.getString("declared_mime"),r.getLong("declared_bytes"),r.getString("declared_sha256")),instant(r,"expires_at"),receipt(r,pod,1,false),r.getString("input_digest"));
    }
    private Optional<Reserved> reservation(UUID id){return jdbc.query("SELECT * FROM orders.delivery_pod_reservation WHERE id=?",(r,n)->reserved(r),id).stream().findFirst();}
    private Optional<Reserved> reservationKey(Native actor,UUID key){return jdbc.query("SELECT * FROM orders.delivery_pod_reservation WHERE actor_id=? AND environment=? AND original_key=?",(r,n)->reserved(r),actor.actor(),environment,key).stream().findFirst();}
    private Optional<Accepted> acceptedKey(Native actor,UUID key){return jdbc.query("SELECT * FROM orders.delivery_pod_evidence WHERE actor_id=? AND environment=? AND original_key=?",(r,n)->new Accepted(r.getObject("id",UUID.class),instant(r,"accepted_at"),instant(r,"retain_until"),receipt(r,r.getObject("id",UUID.class),1,false),r.getString("input_digest")),actor.actor(),environment,key).stream().findFirst();}
    private Optional<Attempt> attemptKey(Native actor,UUID key){return jdbc.query("SELECT * FROM orders.delivery_attempt WHERE actor_id=? AND environment=? AND original_key=?",(r,n)->new Attempt(r.getObject("id",UUID.class),r.getObject("accepted_pod_id",UUID.class),receipt(r,r.getObject("parcel_id",UUID.class),2,false),r.getString("input_digest")),actor.actor(),environment,key).stream().findFirst();}
    private static Receipt replay(Receipt r){return new Receipt(r.operationId(),r.targetId(),r.committedVersion(),true,r.recordedAt());}
    private String digest(Operation op,Native actor,Reference ref,StationParcelReads.Binding b,long version,Object... tail){
        var input=new ArrayList<Object>(List.of(op.name(),actor.actor(),environment,ref.assignmentId(),ref.assignmentVersion(),b.parcelId(),b.shipmentId(),version));Collections.addAll(input,tail);
        return jdbc.queryForObject("SELECT pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to(?::jsonb::text,'UTF8')),'hex')",String.class,json(input));
    }
    private UUID latestReservation(StationParcelReads.Binding binding){return jdbc.query("SELECT id FROM orders.delivery_pod_reservation WHERE environment=? AND parcel_id=? AND shipment_id=? ORDER BY reservation_revision DESC LIMIT 1",(r,n)->r.getObject(1,UUID.class),environment,binding.parcelId(),binding.shipmentId()).stream().findFirst().orElse(null);}
    private UUID acceptedPod(StationParcelReads.Binding binding){var ids=jdbc.query("SELECT id FROM orders.delivery_pod_evidence WHERE environment=? AND parcel_id=? AND shipment_id=?",(r,n)->r.getObject(1,UUID.class),environment,binding.parcelId(),binding.shipmentId());if(ids.size()>1)throw fail(SOURCE_UNAVAILABLE);return ids.isEmpty()?null:ids.getFirst();}
    private Detail detailValue(Reference ref,StationParcelReads.Binding binding){
        var h=header(binding);UUID pod=acceptedPod(binding);
        if(h.version()==2){var event=new JdbcCompletedDeliveryOccurrences(source,environment,ready).find(h.event()).orElseThrow(()->fail(SOURCE_UNAVAILABLE));
            if(!event.binding().equals(binding)||!event.attemptId().equals(h.attempt())||!event.occurredAt().equals(h.occurred()))throw fail(SOURCE_UNAVAILABLE);}
        return new Detail(ref,binding,h.version(),TerminalDeliveryFacts.State.valueOf(h.state()),pod,h.occurred());
    }
    private String ownState(StationParcelReads.Binding binding){
        return jdbc.queryForObject("""
            SELECT jsonb_build_array(
             (SELECT to_jsonb(r) FROM orders.terminal_delivery_revision r WHERE r.parcel_id=? AND r.shipment_id=? ORDER BY r.revision DESC LIMIT 1),
             (SELECT to_jsonb(r) FROM orders.delivery_pod_reservation r WHERE r.environment=? AND r.parcel_id=? ORDER BY r.reservation_revision DESC LIMIT 1),
             (SELECT to_jsonb(e) FROM orders.delivery_pod_evidence e WHERE e.environment=? AND e.parcel_id=?),
             (SELECT to_jsonb(a) FROM orders.delivery_attempt a WHERE a.environment=? AND a.parcel_id=?),
             (SELECT to_jsonb(r) FROM orders.delivery_restriction_revision r WHERE r.parcel_id=? AND r.shipment_id=? ORDER BY r.revision DESC LIMIT 1))::text
            """,String.class,binding.parcelId(),binding.shipmentId(),environment,binding.parcelId(),environment,binding.parcelId(),environment,binding.parcelId(),binding.parcelId(),binding.shipmentId());
    }
    private void sameReservation(Reserved row,Native actor,Reference ref,StationParcelReads.Binding b){
        if(!row.owner().actor().equals(actor.actor())||!row.owner().environment().equals(environment)||!row.reference().equals(ref)||!row.binding().equals(b))throw fail(RESOURCE_NOT_FOUND);
    }
    private void currentReservation(Reserved row){if(!clock.instant().isBefore(row.expires())||!row.id().equals(latestReservation(row.binding())))throw fail(PRECONDITION_STALE);}
    @Override public ReservationBinding reservationBinding(Access access,UUID assignment,UUID parcel,UUID pod){
        id(assignment);id(parcel);id(pod);Physical resource=physical();Native actor=nativeAccess(access,resource);
        try{
            var row=reservation(pod).filter(r->r.owner().actor().equals(actor.actor())&&r.owner().environment().equals(environment)&&r.reference().assignmentId().equals(assignment)&&r.binding().parcelId().equals(parcel)).orElseThrow(()->fail(RESOURCE_NOT_FOUND));
            nativeState(actor,row.reference(),row.binding());access.requireCurrent(resource.holder());same(resource);
            if(TransactionSynchronizationManager.hasResource(DISCOVERY_MARKER))throw fail(STATE_CONFLICT);
            Object ticket=new Object();TransactionSynchronizationManager.bindResource(DISCOVERY_MARKER,ticket);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCompletion(int status){if(TransactionSynchronizationManager.getResource(DISCOVERY_MARKER)==ticket)TransactionSynchronizationManager.unbindResource(DISCOVERY_MARKER);}});
            return new ReservationBinding(row.reference(),row.binding(),row.id(),row.originalVersion());
        }catch(DataAccessException e){throw translated(e);}
    }
    @Override public <T>T detail(Access access,Reference ref,StationParcelReads.Binding binding,Function<View,T> work){
        return withPending(access,ref,binding,1,p->work.apply(p));
    }
    @Override public <T>T withPending(Access access,Reference ref,StationParcelReads.Binding binding,long version,Function<Pending,T> work){
        Objects.requireNonNull(ref);Objects.requireNonNull(binding);Objects.requireNonNull(work);
        if(version<1||version>9007199254740991L)throw fail(VALIDATION_FAILED);
        if(TransactionSynchronizationManager.hasResource(DISCOVERY_MARKER))throw fail(STATE_CONFLICT);
        Physical resource=physical();Native actor=nativeAccess(access,resource);
        try{
            prefix(binding);NativeState admitted=nativeState(actor,ref,binding);header(binding);acceptedPod(binding);
            boolean[] live={true},mutated={false};String[] expected={ownState(binding)};
            Runnable privateCheck=()->{try{same(resource);if(!admitted.equals(nativeState(actor,ref,binding))||!expected[0].equals(ownState(binding)))throw fail(PRECONDITION_STALE);}catch(DataAccessException e){throw translated(e);}};
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readonly){if(readonly)throw fail(SOURCE_UNAVAILABLE);privateCheck.run();}});
            Pending pending=new Pending(){
                public void requireCurrent(Object actual){if(!live[0]||actual!=resource.holder())throw fail(AUTHORITY_REQUIRED);same(resource);access.requireCurrent(actual);privateCheck.run();}
                private void proof(ReleasedProof released){requireCurrent(resource.holder());Objects.requireNonNull(released).requireCurrent(resource.holder());released.requireExact(ref,binding);
                    if(!actor.actor().equals(released.courierId())||!admitted.site().equals(released.siteId())||!admitted.movement().equals(released.releaseMovementId())||admitted.custody()!=released.currentCustodyVersion())throw fail(AUTHORITY_REQUIRED);}
                private void newWrite(ReleasedProof released){
                    if(mutated[0]||header(binding).version()!=version||version!=1)throw fail(PRECONDITION_STALE);
                    if(failures!=null&&(bookingModes.bookingGroup(binding).isEmpty()||failures.supportsCodFailures())&&!failures.completionOpen(resource.holder(),new FailedDeliveryReads.Release(
                            binding,new FailedDeliveryReads.Revision(ref.assignmentId(),ref.assignmentVersion()),
                            actor.actor(),admitted.movement(),admitted.custody()),released))throw fail(STATE_CONFLICT);
                }
                private void changed(){mutated[0]=true;expected[0]=ownState(binding);privateCheck.run();}
                public Detail detail(){requireCurrent(resource.holder());return detailValue(ref,binding);}
                @Override public Optional<DeliveryAddress> deliveryAddress(ReleasedProof released) {
                    if (released == null) throw fail(AUTHORITY_REQUIRED);
                    proof(released);
                    if (mutated[0]) throw fail(STATE_CONFLICT);
                    var current = header(binding);
                    Optional<DeliveryAddress> result;
                    if ("DELIVERED".equals(current.state())) {
                        detailValue(ref, binding); // verify the retained completion before suppressing the address
                        result = Optional.empty();
                    } else {
                        result = Optional.of(bookedDestination(binding, current.bookingKey()));
                    }
                    proof(released);
                    return result;
                }
                public Reservation reservePod(UUID key,Content content,ReleasedProof released){
                    id(key);Objects.requireNonNull(content);proof(released);String hash=digest(Operation.RESERVE,actor,ref,binding,version,content.mime(),content.bytes(),content.sha256());
                    var prior=reservationKey(actor,key);
                    if(prior.isPresent()){var r=prior.get();if(!hash.equals(r.digest()))throw fail(IDEMPOTENCY_CONFLICT);return new Reservation(r.id(),r.object(),r.content(),r.expires(),replay(r.receipt()));}
                    newWrite(released);String sql="INSERT INTO orders.delivery_pod_reservation(original_key,actor_id,session_id,security_version,request_id,environment,site_id,assignment_id,assignment_version,parcel_id,shipment_id,release_movement_id,custody_version,expected_version,declared_mime,declared_bytes,declared_sha256,expires_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,clock_timestamp()+?*INTERVAL '1 millisecond') RETURNING *";
                    var rows=jdbc.query(sql,(r,n)->reserved(r),key,actor.actor(),actor.session(),actor.security(),actor.request(),environment,admitted.site(),ref.assignmentId(),ref.assignmentVersion(),binding.parcelId(),binding.shipmentId(),admitted.movement(),admitted.custody(),version,content.mime(),content.bytes(),content.sha256(),reservationMillis);
                    if(rows.size()!=1)throw fail(SOURCE_UNAVAILABLE);changed();var r=rows.getFirst();return new Reservation(r.id(),r.object(),r.content(),r.expires(),r.receipt());
                }
                public UploadPermit uploadPermit(UUID id,ReleasedProof released){
                    JdbcCourierDeliveryCompletions.id(id);proof(released);var row=reservation(id).orElseThrow(()->fail(RESOURCE_NOT_FOUND));sameReservation(row,actor,ref,binding);currentReservation(row);if(!row.site().equals(admitted.site())||!row.movement().equals(admitted.movement())||row.custody()!=admitted.custody())throw fail(PRECONDITION_STALE);
                    var permit=new Permit(actor,row,resource,live);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCompletion(int status){permit.committed=status==STATUS_COMMITTED;}});return permit;
                }
                public Receipt acceptCleanPod(UUID key,UploadPermit supplied,InspectedPod inspected,ReleasedProof released){
                    id(key);proof(released);
                    if(!(supplied instanceof Permit permit)||permit.owner()!=JdbcCourierDeliveryCompletions.this||!permit.actor.actor().equals(actor.actor())||!permit.actor.session().equals(actor.session())||permit.actor.security()!=actor.security()||!permit.row.reference().equals(ref)||!permit.row.binding().equals(binding))throw fail(AUTHORITY_REQUIRED);
                    permit.requireCurrent();Objects.requireNonNull(inspected).requireOriginal(supplied);InspectionMetadata metadata=Objects.requireNonNull(inspected.metadata());
                    if(!metadata.serverObjectId().equals(permit.row.object())||!metadata.actualContent().equals(permit.row.content()))throw fail(VALIDATION_FAILED);
                    String hash=digest(Operation.ACCEPT,actor,ref,binding,version,permit.row.id(),metadata.actualContent().mime(),metadata.actualContent().bytes(),metadata.actualContent().sha256());
                    var prior=acceptedKey(actor,key);if(prior.isPresent()){if(!hash.equals(prior.get().digest()))throw fail(IDEMPOTENCY_CONFLICT);return replay(prior.get().receipt());}
                    newWrite(released);currentReservation(permit.row);
                    var rows=jdbc.query("INSERT INTO orders.delivery_pod_evidence(id,reservation_id,server_object_id,original_key,actor_id,session_id,security_version,request_id,environment,site_id,assignment_id,assignment_version,parcel_id,shipment_id,release_movement_id,custody_version,expected_version,actual_mime,actual_bytes,actual_sha256,screening_status,screened_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'CLEAN',?) RETURNING operation_id,created_at",(r,n)->receipt(r,permit.row.id(),1,false),
                        permit.row.id(),permit.row.id(),permit.row.object(),key,actor.actor(),actor.session(),actor.security(),actor.request(),environment,admitted.site(),ref.assignmentId(),ref.assignmentVersion(),binding.parcelId(),binding.shipmentId(),admitted.movement(),admitted.custody(),version,metadata.actualContent().mime(),metadata.actualContent().bytes(),metadata.actualContent().sha256(),Timestamp.from(metadata.screenedAt()));
                    if(rows.size()!=1)throw fail(SOURCE_UNAVAILABLE);changed();return rows.getFirst();
                }
                public Receipt complete(UUID key,UUID pod,boolean delivered,ReleasedProof released){
                    id(key);id(pod);if(!delivered)throw fail(VALIDATION_FAILED);proof(released);String hash=digest(Operation.COMPLETE,actor,ref,binding,version,pod,true);
                    var prior=attemptKey(actor,key);if(prior.isPresent()){if(!hash.equals(prior.get().digest()))throw fail(IDEMPOTENCY_CONFLICT);return replay(prior.get().receipt());}
                    newWrite(released);Header baseline=header(binding);
                    // A caller-selected UUID is not an accepted proof. Reject it
                    // before SQL; immutable DB guards remain the final backstop.
                    if(!pod.equals(acceptedPod(binding)))throw fail(RESOURCE_NOT_FOUND);
                    record Written(UUID id,UUID event,Instant occurred,Receipt receipt){}
                    var rows=jdbc.query("INSERT INTO orders.delivery_attempt(original_key,actor_id,session_id,security_version,request_id,environment,site_id,assignment_id,assignment_version,parcel_id,shipment_id,release_movement_id,custody_version,expected_version,accepted_pod_id,result_version,outcome,delivered_attested,source_schema) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,2,'DELIVERED',TRUE,'DELIVERY_COMPLETED_1') RETURNING id,event_id,occurred_at,operation_id,created_at",(r,n)->new Written(r.getObject("id",UUID.class),r.getObject("event_id",UUID.class),instant(r,"occurred_at"),receipt(r,binding.parcelId(),2,false)),
                        key,actor.actor(),actor.session(),actor.security(),actor.request(),environment,admitted.site(),ref.assignmentId(),ref.assignmentVersion(),binding.parcelId(),binding.shipmentId(),admitted.movement(),admitted.custody(),version,pod);
                    if(rows.size()!=1)throw fail(SOURCE_UNAVAILABLE);var result=rows.getFirst();
                    jdbc.update("INSERT INTO orders.terminal_delivery_revision(parcel_id,shipment_id,revision,source_reference,booking_operation_key,observation,attempt_id,event_id,occurred_at) VALUES(?,?,2,?,?,'DELIVERED',?,?,?)",binding.parcelId(),binding.shipmentId(),baseline.sourceReference(),baseline.bookingKey(),result.id(),result.event(),Timestamp.from(result.occurred()));
                    changed();return result.receipt();
                }
            };
            try{T result=work.apply(pending);pending.requireCurrent(resource.holder());return result;}finally{live[0]=false;}
        }catch(DataAccessException e){throw translated(e);}
    }
    private final class Permit implements UploadPermit {
        private final Native actor;private final Reserved row;private final Physical origin;private final boolean[] originLive;private final Instant deadline;private final Thread thread;
        private boolean committed;
        Permit(Native actor,Reserved row,Physical origin,boolean[] originLive){this.actor=actor;this.row=row;this.origin=origin;this.originLive=originLive;this.thread=Thread.currentThread();Instant shortLease=clock.instant().plusSeconds(30);deadline=shortLease.isBefore(row.expires())?shortLease:row.expires();}
        JdbcCourierDeliveryCompletions owner(){return JdbcCourierDeliveryCompletions.this;}
        public void requireCurrent(){
            if(!committed||originLive[0]||Thread.currentThread()!=thread||!ready.getAsBoolean()||!clock.instant().isBefore(deadline)||TransactionSynchronizationManager.getResource(source)==origin.holder())throw fail(AUTHORITY_REQUIRED);
            Runnable check=()->{physical();var current=reservation(row.id()).orElseThrow(()->fail(RESOURCE_NOT_FOUND));sameReservation(current,actor,row.reference(),row.binding());currentReservation(current);var actual=nativeState(actor,row.reference(),row.binding());if(!current.site().equals(actual.site())||!current.movement().equals(actual.movement())||current.custody()!=actual.custody())throw fail(PRECONDITION_STALE);};
            try{
                if(TransactionSynchronizationManager.isActualTransactionActive())check.run();
                else{var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);tx.executeWithoutResult(s->check.run());}
            }catch(DataAccessException e){throw translated(e);}
        }
        public UUID reservationId(){requireCurrent();return row.id();}
        public UUID serverObjectId(){requireCurrent();return row.object();}
        public Content expectedContent(){requireCurrent();return row.content();}
        public Instant expiresAt(){requireCurrent();return deadline;}
        @Override public String toString(){return "PodUploadPermit[redacted]";}
    }

    /** Acquire all restriction locks, then all terminal locks before visiting a Dispatch
     * assignment. Never expose an unverified candidate set, even to the workflow. */
    @Override public <T> T withLoad(Access admission, Reference assignment, UUID shipment,
                                    BiFunction<Object,List<StationParcelReads.Binding>,T> work,
                                    java.util.function.Supplier<T> recoverOriginal) {
        var resource=physical();
        try {
            id(shipment);
            var actor=nativeAccess(admission,resource);
            var items=codMembers(shipment);
            if (items.isEmpty()) throw fail(AUTHORITY_REQUIRED);
            prefix(items);
            if (!items.equals(codMembers(shipment))) throw fail(PRECONDITION_STALE);
            // A concurrent successful command consumed the live load. Re-read after all
            // terminal locks. Only the original receipt path may handle a completed set.
            long completed=items.stream().filter(item->header(item).version()==2).count();
            if (completed>0) {
                if (completed!=items.size()) throw fail(AUTHORITY_REQUIRED);
                admission.requireCurrent(resource.holder());
                T recovered=recoverOriginal.get();
                same(resource);
                admission.requireCurrent(resource.holder());
                return recovered;
            }
            var issued=items.stream().map(item->nativeState(actor,assignment,item)).toList();
            if (issued.stream().anyMatch(row->!row.site().equals(issued.getFirst().site())
                    || !row.movement().equals(issued.getFirst().movement()))) throw fail(STATE_CONFLICT);
            Runnable verify=()->{
                same(resource);
                if (!items.equals(codMembers(shipment))
                        || !issued.equals(items.stream().map(item->nativeState(actor,assignment,item)).toList()))
                    throw fail(PRECONDITION_STALE);
                same(resource);
            };
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw fail(SOURCE_UNAVAILABLE);
                    verify.run();
                }
            });
            admission.requireCurrent(resource.holder());
            T result=work.apply(resource.holder(),items);
            admission.requireCurrent(resource.holder());
            verify.run();
            return result;
        } catch (DataAccessException failure) {
            resource.holder().setRollbackOnly();
            throw translated(failure);
        } catch (RuntimeException | Error failure) {
            resource.holder().setRollbackOnly();
            throw failure;
        }
    }

    private List<StationParcelReads.Binding> codMembers(UUID shipment) {
        return jdbc.query("""
                SELECT p.id FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id
                WHERE s.id=? AND s.owner_type IN ('PERSONAL','BUSINESS') AND s.booking_state='CONFIRMED'
                  AND s.quote_snapshot->'codSelection'->>'environment'=?
                """,(r,n)->new StationParcelReads.Binding(r.getObject(1,UUID.class),shipment),shipment,environment)
                .stream().sorted(Comparator.comparing(StationParcelReads.Binding::parcelId)).toList();
    }
}

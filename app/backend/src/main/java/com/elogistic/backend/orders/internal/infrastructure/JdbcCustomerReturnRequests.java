package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated T14 request before the independent OPS decision. No automatic approval. */
public final class JdbcCustomerReturnRequests implements CustomerReturnRequests, CustomerReturnRequests.History, CustomerReturnRequests.Preview {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;
    private final DropOffOrigin origins;
    private final HandbackRequestReads handbacks;

    public JdbcCustomerReturnRequests(DataSource source, String environment, BooleanSupplier enabled,
                                      DropOffOrigin origins) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);
        this.enabled=Objects.requireNonNull(enabled);
        this.origins=Objects.requireNonNull(origins);
        handbacks=new JdbcFailedDelivery(source,environment,enabled);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Receipt request(Access access, Command command) {
        return execute(access,command,true).orElseThrow();
    }

    @Override public Optional<Receipt> receipt(Access access, Command command) {
        return execute(access,command,false);
    }

    @Override public Selection preview(Access access,Selection selection) {
        if(!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))throw unavailable();
        var thread=Thread.currentThread();var connection=holder.getConnection();
        try {
            Runnable current=()->verify(thread,holder,connection);
            current.run();
            var who=Objects.requireNonNull(access.requireCurrent(holder,selection.shipment()));
            var booking=booking(who,selection.shipment());
            Runnable authorized=()->{
                current.run();
                if(!who.equals(access.requireCurrent(holder,selection.shipment())))throw unavailable();
            };
            origins.requireOriginal(holder,selection.shipment(),booking.code());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    current.run();if(readOnly||!booking.equals(booking(who,selection.shipment())))throw unavailable();
                }
            });
            return withDesignation(holder,selection,authorized,()->selection);
        }catch(RuntimeException|Error failure){holder.setRollbackOnly();throw failure;}
    }

    @Override public Optional<Submitted> latest(Access access, UUID shipment) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))throw unavailable();
        var thread=Thread.currentThread();var connection=holder.getConnection();
        try {
            verify(thread,holder,connection);
            var who=Objects.requireNonNull(access.requireCurrent(holder,shipment));
            var booking=booking(who,shipment);
            var saved=jdbc.query("""
                    SELECT action_id,revision_id,recorded_at FROM orders.shipment_action_revision
                     WHERE shipment_id=? AND requester_id=? AND kind='RETURN' AND revision=1
                       AND decision='REQUESTED' AND xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                     ORDER BY recorded_at DESC,revision_id DESC LIMIT 1
                    """,rs->{
                if(!rs.next())return Optional.<Submitted>empty();
                var receipt=new Receipt(new Revision(rs.getObject(1,UUID.class),1),rs.getObject(2,UUID.class),rs.getTimestamp(3).toInstant());
                var parcels=jdbc.queryForList("SELECT parcel_id FROM orders.shipment_action_item WHERE revision_id=? AND shipment_id=? ORDER BY parcel_id",
                        UUID.class,receipt.receiptId(),shipment);
                if(parcels.isEmpty())throw unavailable();
                return Optional.of(new Submitted(receipt,parcels));
            },shipment,who.account());
            if(!who.equals(access.requireCurrent(holder,shipment)))throw unavailable();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    verify(thread,holder,connection);
                    if(readOnly||!booking.equals(booking(who,shipment)))throw unavailable();
                }
            });
            return saved;
        }catch(RuntimeException|Error failure){holder.setRollbackOnly();throw failure;}
    }

    private Optional<Receipt> execute(Access access, Command command, boolean create) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            var connection=holder.getConnection();
            var thread=Thread.currentThread();
            Runnable bound=()->verify(thread,holder,connection);
            bound.run();
            var who=Objects.requireNonNull(access.requireCurrent(holder,command.shipment()));
            Runnable current=()->{
                bound.run();
                if (!who.equals(access.requireCurrent(holder,command.shipment()))) throw unavailable();
                bound.run();
            };
            current.run();
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.return_key/v1:'||?::text,0))",
                    (rs,n)->0,who.account()+"/"+command.originalKey());
            var booking=booking(who,command.shipment());
            current.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    bound.run();
                    if (readOnly || !booking.equals(booking(who,command.shipment()))) throw unavailable();
                }
            });
            var digest=digest(who,command,booking);
            var result=lookup(who,command,digest);
            if (create && result.isEmpty()) {
                var origin=origins.requireOriginal(holder,command.shipment(),booking.code());
                current.run();
                result=Optional.of(withDesignation(holder,new Selection(command.shipment(),command.parcels()),current,()->{
                    if (!origin.equals(origins.requireOriginal(holder,command.shipment(),booking.code())))
                        throw unavailable();
                    current.run();
                    return append(who,command,booking,origin.originalStation(),digest);
                }));
            }
            current.run();
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private record Booking(UUID key, Revision preparation, String code) {
        @Override public String toString() { return "Booking[redacted]"; }
    }

    private Booking booking(Requester who, UUID shipment) {
        return jdbc.query("""
                SELECT coalesce(p.operation_key,b.operation_key),coalesce(s.draft_id,s.organization_preparation_id),
                       s.draft_version,q.drop_off_code
                FROM orders.pilot_shipment s JOIN pricing.pilot_quote q
                  ON q.id=s.quote_id AND q.consumed_by=s.id AND q.owner_type=s.owner_type
                LEFT JOIN orders.pilot_booking_receipt p ON s.owner_type='PERSONAL'
                  AND p.shipment_id=s.id AND p.owner_id=s.owner_id AND p.quote_id=q.id
                LEFT JOIN orders.organization_booking_receipt b ON s.owner_type='BUSINESS'
                  AND b.target_id=s.id AND b.organization_id=s.organization_id AND b.facility_id=s.facility_id
                  AND b.quote_id=q.id AND b.preparation_id=s.organization_preparation_id
                WHERE s.id=? AND s.booking_state='CONFIRMED' AND to_jsonb(q)->>'cod_selection' IS NULL
                  AND to_jsonb(q)->>'pickup_selection' IS NULL
                  AND s.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND q.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND ((? AND p.owner_id=? AND p.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid)
                    OR (b.organization_id=? AND b.facility_id=? AND b.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid))
                """,rs->{
            if (!rs.next()) throw unavailable();
            var booking=new Booking(rs.getObject(1,UUID.class),new Revision(rs.getObject(2,UUID.class),rs.getLong(3)),
                    rs.getString(4));
            if (booking.key()==null || booking.code()==null || booking.code().isBlank() || rs.next()) throw unavailable();
            return booking;
        },shipment,who.organization()==null,who.account(),who.organization(),who.facility());
    }

    private <T> T withDesignation(ConnectionHolder holder, Selection command, Runnable current,
                                    java.util.function.Supplier<T> work) {
        record Located(Revision request,UUID parcel) {}
        var located=jdbc.query("""
                SELECT h.id,h.revision,i.parcel_id FROM orders.handback_request h
                JOIN orders.handback_request_item i ON i.request_id=h.id AND i.shipment_id=h.shipment_id
                WHERE h.shipment_id=? AND i.parcel_id=ANY(?::uuid[])
                  AND h.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                ORDER BY h.id,i.parcel_id
                """,(rs,n)->new Located(new Revision(rs.getObject(1,UUID.class),rs.getLong(2)),rs.getObject(3,UUID.class)),
                command.shipment(),"{"+command.parcels().stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(","))+"}");
        if(located.size()!=command.parcels().size()
                || located.stream().map(Located::parcel).distinct().count()!=command.parcels().size())throw unavailable();
        var groups=new java.util.LinkedHashMap<Revision,java.util.List<UUID>>();
        for(var row:located)groups.computeIfAbsent(row.request(),ignored->new java.util.ArrayList<>()).add(row.parcel());
        Revision[] station={null};
        for(var group:groups.entrySet()) {
            var request=group.getKey();var expected=java.util.List.copyOf(group.getValue());
            var scope=new HandbackRequestReads.Access() {
                public void requireCurrent(Object resource, Revision id) {
                    if (resource!=holder || !request.equals(id)) throw unavailable();
                    current.run();
                }
                public void requireDesignation(Object resource, HandbackRequestReads.Designation designation) {
                    requireCurrent(resource,designation.request());
                    if (!designation.shipmentId().equals(command.shipment())
                            || !designation.items().stream().map(i->i.release().binding().parcelId())
                                .sorted(Comparator.comparing(UUID::toString)).toList().equals(expected)
                            || station[0]!=null && !station[0].equals(designation.station()))throw unavailable();
                    station[0]=designation.station();
                }
            };
            // Each owning reader retains private source/POD checks through commit; public views expire here.
            handbacks.read(scope,request,view->{
                if (!(view.result() instanceof HandbackRequestReads.Current state)) throw unavailable();
                scope.requireDesignation(holder,state.designation());
                for (var item:state.designation().items()) view.requireUndelivered(holder,item);
                view.requireCurrent(holder);
                return true;
            });
        }
        current.run();
        return work.get();
    }

    private Optional<Receipt> lookup(Requester who, Command command, byte[] digest) {
        return jdbc.query("""
                SELECT action_id,revision_id,recorded_at,content_digest,revision,kind,decision,shipment_id,requester_id,
                       xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid AS committed
                FROM orders.shipment_action_revision WHERE actor_id=? AND original_key=?
                """,rs->{
            if (!rs.next()) return Optional.empty();
            var id=rs.getObject(2,UUID.class);
            if (!MessageDigest.isEqual(digest,rs.getBytes(4)) || rs.getLong(5)!=1 || !"RETURN".equals(rs.getString(6))
                    || !"REQUESTED".equals(rs.getString(7)) || !command.shipment().equals(rs.getObject(8,UUID.class))
                    || !who.account().equals(rs.getObject(9,UUID.class)) || !rs.getBoolean(10)
                    || !command.parcels().equals(jdbc.queryForList("""
                        SELECT parcel_id FROM orders.shipment_action_item
                        WHERE revision_id=? AND shipment_id=? ORDER BY parcel_id
                        """,UUID.class,id,command.shipment()))) throw new IllegalStateException("RETURN_KEY_CONFLICT");
            var receipt=new Receipt(new Revision(rs.getObject(1,UUID.class),1),id,rs.getTimestamp(3).toInstant());
            if (rs.next()) throw unavailable();
            return Optional.of(receipt);
        },who.account(),command.originalKey());
    }

    private Receipt append(Requester who, Command command, Booking booking, Revision origin, byte[] digest) {
        var request=new Revision(UUID.randomUUID(),1);
        var receipt=jdbc.queryForObject("""
                INSERT INTO orders.shipment_action_revision
                    (action_id,revision,kind,shipment_id,current_booking_ref,source_ref,source_version,
                     reason_code,decision,origin_kind,origin_ref,origin_version,requester_id,actor_id,
                     original_key,content_digest,audit_id)
                VALUES (?,1,'RETURN',?,?,?,?,'FAILED_DELIVERY','REQUESTED','DROP_OFF',?,?,?,?,?,?,?)
                RETURNING revision_id,recorded_at
                """,(rs,n)->new Receipt(request,rs.getObject(1,UUID.class),rs.getTimestamp(2).toInstant()),
                request.id(),command.shipment(),booking.key(),booking.preparation().id(),booking.preparation().version(),
                origin.id(),origin.version(),who.account(),who.account(),command.originalKey(),digest,UUID.randomUUID());
        for (var parcel:command.parcels()) {
            if (jdbc.update("""
                    INSERT INTO orders.shipment_action_item(revision_id,shipment_id,parcel_id,restriction_revision)
                    SELECT ?,r.shipment_id,r.parcel_id,r.revision FROM orders.delivery_restriction_revision r
                    WHERE r.shipment_id=? AND r.parcel_id=? AND r.booking_operation_key=?
                      AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision newer
                                      WHERE newer.parcel_id=r.parcel_id AND newer.revision>r.revision)
                    """,receipt.receiptId(),command.shipment(),parcel,booking.key())!=1) throw unavailable();
        }
        return receipt;
    }

    private static byte[] digest(Requester who, Command command, Booking booking) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(("T14/REQUEST/FAILED_DELIVERY/1/"+who.account()+"/"
                    +command.shipment()+"/"+booking.key()+"/"+command.parcels()).getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException failure) { throw unavailable(); }
    }

    private void verify(Thread thread, ConnectionHolder holder, Connection connection) {
        if (Thread.currentThread()!=thread || !enabled.getAsBoolean()
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || TransactionSynchronizationManager.getResource(source)!=holder || holder.isRollbackOnly()
                || holder.getConnection()!=connection) throw unavailable();
        try {
            if (connection.isReadOnly() || connection.getAutoCommit()
                    || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (java.sql.SQLException failure) { throw unavailable(); }
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("RETURN_REQUEST_UNAVAILABLE"); }
}

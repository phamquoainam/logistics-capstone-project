package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnApprovals;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated TEST composition. Replays only the frozen decision, never a fresh movement. */
public final class JdbcReturnApprovals implements ReturnApprovals, ReturnApprovals.Receipts {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;

    public JdbcReturnApprovals(DataSource source, String environment, BooleanSupplier enabled) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);
        this.enabled=Objects.requireNonNull(enabled);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Receipt approve(Access access, Command command, Evidence evidence) {
        return execute(holder->access.requireDuty(holder,command.request()),command,
                Optional.of(new Approval(access,Objects.requireNonNull(evidence)))).orElseThrow();
    }

    @Override public Optional<Receipt> receipt(ReceiptAccess access, Command command) {
        return execute(holder->access.requireReceiptDuty(holder,command),command,Optional.empty());
    }

    private record Approval(Access access, Evidence evidence) {}

    private Optional<Receipt> execute(Function<ConnectionHolder,Duty> admission, Command command,
                                      Optional<Approval> approval) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            var connection=holder.getConnection();
            var thread=Thread.currentThread();
            var request=command.request();
            verify(thread,holder,connection);
            var duty=Objects.requireNonNull(admission.apply(holder));
            Runnable current=()->{
                verify(thread,holder,connection);
                if (!duty.equals(admission.apply(holder))) throw unavailable();
                verify(thread,holder,connection);
            };
            current.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw unavailable();
                    verify(thread,holder,connection);
                }
            });
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.return_key/v1:'||?::text,0))",
                    (rs,n)->0,duty.actor()+"/"+command.originalKey());
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||?::text,0))",
                    (rs,n)->0,request.id());
            current.run();
            var digest=digest(duty.actor(),request);
            var original=lookup(duty.actor(),command,digest);
            if (original!=null || approval.isEmpty()) {
                current.run();
                return Optional.ofNullable(original);
            }
            var write=approval.orElseThrow();
            final class Write {
                boolean open=true;
                Receipt saved;
                Receipt apply(List<Handback> handbacks) {
                    current.run();
                    if (!open) throw unavailable();
                    open=false;
                    var rows=List.copyOf(handbacks);
                    if (rows.isEmpty()) throw unavailable();
                    write.access().requireEligible(holder,request,rows);
                    current.run();
                    saved=append(command,duty,digest,rows);
                    return saved;
                }
            }
            var writer=new Write();
            try {
                var receipt=write.evidence().withCurrent(writer::apply);
                current.run();
                if (writer.saved==null || !writer.saved.equals(receipt)) throw unavailable();
                return Optional.of(receipt);
            } finally { writer.open=false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private Receipt lookup(UUID actor, Command command, byte[] digest) {
        return jdbc.query("""
                SELECT action_id,revision,revision_id,recorded_at,content_digest,decision,kind,
                       xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid AS committed
                  FROM orders.shipment_action_revision WHERE actor_id=? AND original_key=?
                """,rs->{
            if (!rs.next()) return null;
            if (!rs.getBoolean("committed")) throw unavailable();
            if (!command.request().id().equals(rs.getObject(1,UUID.class)) || rs.getLong(2)!=2
                    || !MessageDigest.isEqual(digest,rs.getBytes(5))
                    || !"APPROVED".equals(rs.getString(6)) || !"RETURN".equals(rs.getString(7)))
                throw new IllegalStateException("RETURN_KEY_CONFLICT");
            return new Receipt(new Revision(command.request().id(),2),rs.getObject(3,UUID.class),
                    rs.getTimestamp(4).toInstant());
        },actor,command.originalKey());
    }

    private Receipt append(Command command, Duty duty, byte[] digest, List<Handback> rows) {
        // Transaction-local references only. V95.19 asks Dispatch to verify the session,
        // case duty and exact physical proof independently at insertion and at completion.
        jdbc.query("SELECT set_config('argopost.return_session',?,true),set_config('argopost.return_auth',?,true)",
                (rs,n)->0,duty.session().toString(),Long.toString(duty.authVersion()));
        var request=command.request();
        var receipt=jdbc.queryForObject("""
                INSERT INTO orders.shipment_action_revision
                    (action_id,revision,kind,shipment_id,current_booking_ref,source_ref,source_version,
                     reason_code,decision,origin_kind,origin_ref,origin_version,requester_id,actor_id,
                     original_key,content_digest,audit_id)
                SELECT action_id,2,kind,shipment_id,current_booking_ref,source_ref,source_version,
                     reason_code,'APPROVED',origin_kind,origin_ref,origin_version,requester_id,?,?,?,?
                  FROM orders.shipment_action_revision WHERE action_id=? AND revision=1
                   AND decision='REQUESTED' AND kind='RETURN' AND requester_id<>?
                RETURNING revision_id,recorded_at
                """,(rs,n)->new Receipt(new Revision(request.id(),2),rs.getObject(1,UUID.class),
                rs.getTimestamp(2).toInstant()),duty.actor(),command.originalKey(),digest,UUID.randomUUID(),
                request.id(),duty.actor());
        for (var item:rows) {
            if (jdbc.update("""
                    INSERT INTO orders.shipment_action_item
                        (revision_id,shipment_id,parcel_id,restriction_revision,previous_decision_ref,handback_receipt_ref)
                    SELECT ?,i.shipment_id,i.parcel_id,i.restriction_revision,r.revision_id,?
                    FROM orders.shipment_action_revision r
                    JOIN orders.shipment_action_item i ON i.revision_id=r.revision_id
                    JOIN orders.handback_request_item b ON b.parcel_id=i.parcel_id AND b.shipment_id=i.shipment_id
                    JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=b.shipment_id
                    WHERE r.action_id=? AND r.revision=1 AND i.shipment_id=? AND i.parcel_id=?
                      AND h.id=? AND h.revision=?
                    """,receipt.receiptId(),item.receiptId(),request.id(),item.parcel().shipmentId(),
                    item.parcel().parcelId(),item.designation().id(),item.designation().version())!=1) throw unavailable();
        }
        return receipt;
    }

    private static byte[] digest(UUID actor, Revision request) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(("T14/APPROVE/1/"+actor+"/"+request.id()
                    +"/"+request.version()).getBytes(StandardCharsets.UTF_8));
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
            if (connection.getAutoCommit() || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (java.sql.SQLException failure) { throw unavailable(); }
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("RETURN_DECISION_UNAVAILABLE"); }
}

package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.SenderPickupRequests;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V88 revision rows double as immutable command receipts. All reads use the admitted connection. */
public final class JdbcSenderPickupRequests implements SenderPickupRequests {
    private final JdbcTemplate jdbc;
    private final JdbcPickupRequestReads reads;

    public JdbcSenderPickupRequests(DataSource source, JdbcPickupRequestReads reads) {
        this.reads = Objects.requireNonNull(reads);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    private record Head(Ref ref, UUID station, boolean cancelled, java.time.Instant at) {}

    private Head head(Sender sender) {
        var rows = jdbc.query("""
                SELECT r.request_id,r.revision,r.station_id,r.operation,r.recorded_at
                  FROM orders.pickup_request_revision r JOIN orders.pilot_shipment s ON s.id=r.shipment_id
                 WHERE r.shipment_id=? AND r.quote_id=? AND r.actor_id=?
                   AND s.owner_type=? AND s.organization_id IS NOT DISTINCT FROM ?
                   AND s.facility_id IS NOT DISTINCT FROM ? AND coalesce(s.owner_id,s.creator_account_id)=r.actor_id
                 ORDER BY r.revision DESC LIMIT 1
                """, (row,n) -> new Head(new Ref(row.getObject(1,UUID.class),row.getLong(2)),
                row.getObject(3,UUID.class),"CANCEL".equals(row.getString(4)),row.getTimestamp(5).toInstant()),
                sender.booking().shipmentId(),sender.booking().quoteId(),sender.actor(),
                sender.organization()==null ? "PERSONAL" : "BUSINESS",sender.organization(),sender.facility());
        if (rows.size()!=1) throw unavailable();
        return rows.getFirst();
    }

    private final class Transaction {
        private final Thread thread = Thread.currentThread();
        private final ConnectionHolder holder = reads.joined();
        private final Connection connection = holder.getConnection();
        private final String policy = reads.activePolicy();
        private final Sender sender;
        private final Head locked;

        Transaction(Sender sender, Access access) {
            this.sender = sender;
            verify();
            access.requireSender(holder,sender);
            var id = head(sender).ref().id();
            access.lock(holder,id);
            verify();
            access.requireLocked(holder,id);
            locked = head(sender); // New READ COMMITTED statement after waiting on the request.
            if (!id.equals(locked.ref().id())) throw unavailable();
            require(access);
        }

        private void verify() {
            if (thread!=Thread.currentThread() || reads.joined()!=holder || holder.getConnection()!=connection
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || !policy.equals(reads.activePolicy())) throw unavailable();
        }

        void require(Access access) {
            verify();
            access.requireSender(holder,sender);
            access.requireLocked(holder,locked.ref().id());
            verify();
        }

        Locked state() {
            var original = reads.load(new Ref(locked.ref().id(),1),locked.station(),policy);
            var latest = locked.ref().version()==1 ? original : reads.load(locked.ref(),locked.station(),policy);
            if (!sender.booking().equals(original.snapshot().booking())
                    || !sender.booking().equals(latest.snapshot().booking())
                    || !original.snapshot().parcels().equals(latest.snapshot().parcels())) throw unavailable();
            return new Locked(original,latest,locked.cancelled(),reads.bookedRoute(original.snapshot(),policy),locked.at());
        }

        void retain(Access access, Head expected) {
            require(access);
            if (!head(sender).equals(expected)) throw unavailable();
            // Identity, Merchant and Dispatch retain their own private checks. Never call an escaped sender callback.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    verify();
                    if (readOnly || !expected.equals(head(sender))) throw unavailable();
                }
            });
        }
    }

    @Override public Locked current(Sender sender, Access access) {
        var tx = new Transaction(sender,access);
        var state = tx.state();
        tx.retain(access,tx.locked);
        return state;
    }

    private static byte[] fingerprint(Sender sender, Command command) {
        String encoded = String.join("|","PICKUP_CHANGE_V1",sender.actor().toString(),
                sender.booking().shipmentId().toString(),sender.booking().quoteId().toString(),
                command.operation().name(),Long.toString(command.expected()),
                command.slot()==null ? "-" : command.slot().id()+"/"+command.slot().version());
        try {
            return MessageDigest.getInstance("SHA-256").digest(encoded.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException failure) { throw unavailable(); }
    }

    private Optional<Receipt> receipt(Sender sender, Command command, UUID request, byte[] hash) {
        var rows = jdbc.query("""
                SELECT request_id,revision,operation,shipment_id,quote_id,fingerprint,recorded_at
                  FROM orders.pickup_request_revision WHERE actor_id=? AND operation_key=?
                """, (r,n) -> {
            if (!request.equals(r.getObject(1,UUID.class)) || command.expected()+1!=r.getLong(2)
                    || !command.operation().name().equals(r.getString(3))
                    || !sender.booking().shipmentId().equals(r.getObject(4,UUID.class))
                    || !sender.booking().quoteId().equals(r.getObject(5,UUID.class))
                    || !MessageDigest.isEqual(hash,r.getBytes(6))) throw new IllegalStateException("PICKUP_KEY_CONFLICT");
            return new Receipt(r.getLong(2),command.operation(),r.getTimestamp(7).toInstant());
        },sender.actor(),command.key());
        return rows.stream().findFirst();
    }

    @Override public Receipt change(Sender sender, Change access, Command command) {
        var tx = new Transaction(sender,access);
        try {
            var state = tx.state();
            var id = tx.locked.ref().id();
            var hash = fingerprint(sender,command);
            var prior = receipt(sender,command,id,hash);
            if (prior.isPresent()) {
                tx.retain(access,tx.locked);
                return prior.get();
            }
            if (state.cancelled() || tx.locked.ref().version()!=command.expected())
                throw new IllegalStateException("PICKUP_STALE");
            var next = access.authorize(tx.holder,state,command);
            tx.require(access);
            var old = state.latest().snapshot();
            if (next==null || !new Ref(id,command.expected()+1).equals(next.request())
                    || !old.booking().equals(next.booking()) || !old.parcels().equals(next.parcels())
                    || !old.station().id().equals(next.station().id())
                    || (command.operation()==Operation.CANCEL
                        ? !next.slot().equals(old.slot()) || !next.station().equals(old.station())
                            || !next.coverage().equals(old.coverage())
                        : !next.slot().ref().equals(command.slot()))) throw unavailable();
            int rows = jdbc.update("""
                    INSERT INTO orders.pickup_request_revision
                        (request_id,revision,operation,shipment_id,quote_id,slot_id,slot_version,
                         coverage_id,coverage_version,station_id,station_version,actor_id,operation_key,fingerprint)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (actor_id,operation_key) DO NOTHING
                    """,id,next.request().version(),command.operation().name(),sender.booking().shipmentId(),
                    sender.booking().quoteId(),next.slot().ref().id(),next.slot().ref().version(),next.coverage().id(),
                    next.coverage().version(),next.station().id(),next.station().version(),sender.actor(),command.key(),hash);
            if (rows!=1) throw new IllegalStateException("PICKUP_KEY_CONFLICT");
            var after = head(sender);
            if (!after.ref().equals(next.request()) || after.cancelled()!=(command.operation()==Operation.CANCEL)
                    || !reads.load(after.ref(),after.station(),tx.policy).snapshot().equals(next)) throw unavailable();
            tx.retain(access,after);
            return receipt(sender,command,id,hash).orElseThrow(JdbcSenderPickupRequests::unavailable);
        } catch (RuntimeException | Error failure) {
            tx.holder.setRollbackOnly();
            throw failure;
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_REQUEST_UNAVAILABLE");
    }
}

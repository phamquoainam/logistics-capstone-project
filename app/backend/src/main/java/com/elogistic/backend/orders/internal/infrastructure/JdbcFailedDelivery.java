package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.internal.domain.FailedDeliveryPolicy;
import com.elogistic.backend.orders.internal.infrastructure.FailedDeliveryLedger.State;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.orders.internal.infrastructure.FailedDeliveryLedger.invalid;

/** V93 explicit SOURCE/TEST composition. No HTTP binding or runtime bean.
 * All authority callbacks are private owning rechecks, never a retained public projection. */
public final class JdbcFailedDelivery implements FailedDeliveryCommands, FailedDeliveryReads, HandbackRequestReads {
    private final DataSource data;
    private final BooleanSupplier policyEnabled;
    private final JdbcTemplate jdbc;
    private final FailedDeliveryLedger ledger;

    public JdbcFailedDelivery(DataSource data,String environment,BooleanSupplier policyEnabled) {
        if (!Set.of("LOCAL","TEST").contains(environment)) throw invalid();
        this.data=Objects.requireNonNull(data);
        this.policyEnabled=Objects.requireNonNull(policyEnabled);
        jdbc=new JdbcTemplate(data);
        jdbc.setQueryTimeout(5);
        ledger=new FailedDeliveryLedger(jdbc,environment);
    }

    private final class Scope {
        private final Thread thread=Thread.currentThread();
        private final ConnectionHolder resource;
        private final Connection connection;
        Scope() {
            if (!(TransactionSynchronizationManager.getResource(data) instanceof ConnectionHolder h)) throw invalid();
            resource=h;
            connection=h.getConnection();
            check();
        }
        void check() {
            if (Thread.currentThread()!=thread || !TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || TransactionSynchronizationManager.getResource(data)!=resource
                    || connection!=resource.getConnection() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || !policyEnabled.getAsBoolean()) throw invalid();
            try {
                if (connection.getAutoCommit() || connection.isReadOnly()
                        || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED) throw invalid();
            } catch (SQLException ex) { throw invalid(); }
        }
        void retain(Runnable verify) {
            check();
            verify.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw invalid();
                    check();
                    verify.run();
                    check();
                }
            });
        }
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();
    }
    private State current(Binding binding) { return ledger.state(binding).orElseThrow(FailedDeliveryLedger::invalid); }

    @Override public void initialize(NewRelease proof) {
        var tx=new Scope();
        proof.requireCurrent(tx.resource);
        var released=List.copyOf(proof.items());
        UUID operation=Objects.requireNonNull(proof.operationId());
        ledger.lock(released.stream().map(Release::binding).toList());
        proof.requireCurrent(tx.resource);
        for (var item:released) ledger.initialize(operation,item);
        proof.requireCurrent(tx.resource);
        // The Dispatch writer retains its own post-movement proof. Do not escape its Pending callback.
        tx.retain(()->{
            for(var item:released) {
                var state=current(item.binding());
                if (!item.equals(state.original()) || state.evidence()!=null) throw invalid();
            }
        });
    }

    @Override public Receipt confirm(Authority proof, FailureInput input) { return attempt(proof,input,false); }
    @Override public Receipt recover(Authority proof, FailureInput input) { return attempt(proof,input,true); }
    private Receipt attempt(Authority proof, FailureInput input, boolean recovery) {
        var tx=new Scope();
        var release=input.release();
        Runnable authorized=()->proof.requireReceipt(tx.resource,release,input.originalKey());
        authorized.run();
        ledger.lock(List.of(release.binding()));
        authorized.run();
        var original=ledger.original(input);
        if (original.isPresent()) {
            tx.retain(authorized);
            return original.get();
        }
        if (recovery) throw invalid();
        proof.requireCurrent(tx.resource,release);
        var state=current(release.binding());
        if (!state.source().history().equals(input.expectedHistory())) throw invalid();
        var previous=state.predecessor(release);
        Runnable check=()->{
            proof.requireCurrent(tx.resource,release);
            proof.requireLineage(tx.resource,state.original(),release,previous);
        };
        check.run();
        ledger.append(input,state);
        var receipt=ledger.original(input).orElseThrow();
        tx.retain(()->{
            check.run();
            var after=current(release.binding());
            if (!after.effective().equals(release) || !receipt.history().equals(after.source().history())
                    || !receipt.attempt().equals(after.evidence().failure().attempt())) throw invalid();
        });
        return receipt;
    }

    @Override public Revision approveReattempt(Dispatcher proof,UUID key,Expected expected) {
        var tx=new Scope();
        var release=expected.release();
        proof.requireCurrent(tx.resource,release);
        ledger.lock(List.of(release.binding()));
        var state=current(release.binding());
        UUID actor=Objects.requireNonNull(proof.actorId());
        Runnable verify=()->{
            proof.requireCurrent(tx.resource,release);
            proof.requireApproval(tx.resource,release,expected.attempt());
            if (!actor.equals(proof.actorId())) throw invalid();
        };
        verify.run();
        var prior=jdbc.query("""
                SELECT id,revision,source_id,attempt_id,attempt_history FROM orders.failed_delivery_disposition
                WHERE actor_id=? AND original_key=? AND kind='REATTEMPT_APPROVED'
                """,(r,n)->{
            if (!state.effective().equals(release) || !expected.history().id().equals(r.getObject("source_id",UUID.class))
                    || expected.history().version()!=r.getLong("attempt_history")
                    || !expected.attempt().equals(new Revision(r.getObject("attempt_id",UUID.class),1)))
                throw new IllegalArgumentException("IDEMPOTENCY_CONFLICT");
            return new Revision(r.getObject("id",UUID.class),r.getLong("revision"));
        },actor,key);
        if (!prior.isEmpty()) {
            tx.retain(verify);
            return prior.getFirst();
        }
        state.require(expected);
        if (state.handback()!=null || FailedDeliveryPolicy.reviewCurrent(state.result(),state.evidence(),
                state.restrictions(),now())!=FailedDeliveryPolicy.Review.REATTEMPT_REVIEW) throw invalid();
        var decision=appendDecision(expected,actor,key,null);
        tx.retain(()->{
            verify.run();
            var after=current(release.binding());
            if (!after.evidence().failure().disposition().equals(
                    new Decision(decision,expected.attempt(),Kind.REATTEMPT_APPROVED))) throw invalid();
        });
        return decision;
    }

    private Revision appendDecision(Expected expected,UUID actor,UUID key,UUID request) {
        return jdbc.queryForObject("""
                INSERT INTO orders.failed_delivery_disposition(source_id,attempt_id,attempt_history,revision,
                    kind,actor_id,original_key,request_id) VALUES(?,?,?,?,?,?,?,?) RETURNING id,revision
                """,(r,n)->new Revision(r.getObject(1,UUID.class),r.getLong(2)),expected.history().id(),
                expected.attempt().id(),expected.history().version(),expected.history().version()+1,
                request==null?"REATTEMPT_APPROVED":"HANDBACK",actor,key,request);
    }

    @Override public HandbackRequestReads.Designation request(HandbackDesignationEvidence proof,UUID key,List<Expected> input) {
        var tx=new Scope();
        proof.requireCurrent(tx.resource);
        var items=List.copyOf(input);
        ledger.lock(items.stream().map(i->i.release().binding()).toList());
        var first=items.getFirst().release();
        var prior=jdbc.query("SELECT id,revision FROM orders.handback_request WHERE courier_id=? AND original_key=?",
                (r,n)->new Revision(r.getObject(1,UUID.class),r.getLong(2)),first.courierId(),key);
        var request=prior.isEmpty()?new Revision(UUID.randomUUID(),1):prior.getFirst();
        var candidates=new HashMap<Binding,FailedDeliveryPolicy.Candidate>();
        for (var expected:items) {
            var binding=expected.release().binding();
            var state=current(binding);
            if (!prior.isEmpty()) {
                if (!request.id().equals(state.handback()) || !state.effective().equals(expected.release())
                        || !state.evidence().failure().attempt().equals(expected.attempt())
                        || !state.source().history().equals(next(expected.history())))
                    throw new IllegalArgumentException("IDEMPOTENCY_CONFLICT");
            } else {
                state.require(expected);
                if (state.handback()!=null) throw invalid();
                candidates.put(binding,new FailedDeliveryPolicy.Candidate(state.evidence().failure(),state.evidence(),
                        state.restrictions()));
            }
        }
        HandbackRequestReads.Designation chosen=null;
        if (prior.isEmpty()) {
            chosen=FailedDeliveryPolicy.designate(tx.resource,request,candidates,proof,now());
            jdbc.update("""
                    INSERT INTO orders.handback_request(id,revision,original_key,shipment_id,courier_id,station_id,
                      station_version,item_count) VALUES(?,?,?,?,?,?,?,?)
                    """,request.id(),request.version(),key,chosen.shipmentId(),chosen.courierId(),
                    chosen.station().id(),chosen.station().version(),items.size());
            for (var item:items) {
                appendDecision(item,first.courierId(),key,request.id());
                jdbc.update("""
                        INSERT INTO orders.handback_request_item(request_id,shipment_id,courier_id,parcel_id,attempt_id,source_id)
                        VALUES(?,?,?,?,?,?)
                        """,request.id(),chosen.shipmentId(),chosen.courierId(),item.release().binding().parcelId(),
                        item.attempt().id(),item.history().id());
            }
        }
        var locked=load(request);
        if (!(locked instanceof Current result) || result.designation().items().size()!=items.size()) throw invalid();
        var designation=result.designation();
        // Network's public proof expires on callback exit. Its issuer privately retains the
        // same assignment and site checks. Use the pre-command history supplied by Dispatch.
        if (chosen==null) {
            proof.requireCurrent(tx.resource);
            for(var item:items) {
                if (!designation.station().equals(proof.requireAssignedStation(tx.resource,item.release(),item.attempt(),item.history())))
                    throw invalid();
            }
            proof.requireReceivingStation(tx.resource,designation.station());
        } else if (!designation.station().equals(chosen.station())) throw invalid();
        proof.requireCurrent(tx.resource);
        tx.retain(()->{
            if (!result.equals(load(request))) throw invalid();
        });
        return designation;
    }

    private static Revision next(Revision ref) { return new Revision(ref.id(),Math.incrementExact(ref.version())); }

    private HandbackRequestReads.Result load(Revision request) {
        record Row(Revision station,UUID courier,Binding binding,int count) {}
        var rows=jdbc.query("""
                SELECT r.station_id,r.station_version,r.courier_id,r.shipment_id,r.item_count,i.parcel_id
                FROM orders.handback_request r JOIN orders.handback_request_item i ON i.request_id=r.id
                WHERE r.id=? AND r.revision=? ORDER BY i.parcel_id
                """,(r,n)->new Row(new Revision(r.getObject(1,UUID.class),r.getLong(2)),r.getObject(3,UUID.class),
                new Binding(r.getObject(6,UUID.class),r.getObject(4,UUID.class)),r.getInt(5)),request.id(),request.version());
        var missing=new HandbackRequestReads.Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE);
        if (rows.isEmpty() || rows.size()!=rows.getFirst().count()) return missing;
        var head=rows.getFirst();
        var items=new ArrayList<HandbackRequestReads.Item>();
        var retained=new HashMap<Binding,AttemptEvidence>();
        for (var row:rows) {
            var state=ledger.state(row.binding()).orElse(null);
            if (state==null || !request.id().equals(state.handback())) return missing;
            items.add(new HandbackRequestReads.Item(state.effective(),state.evidence().failure().attempt(),state.source().history()));
            retained.put(row.binding(),state.evidence());
        }
        var designation=new Designation(request,head.station(),head.binding().shipmentId(),head.courier(),items);
        return FailedDeliveryPolicy.handback(request,head.station(),designation,retained);
    }

    @Override public <T> T read(HandbackRequestReads.Access access,Revision request,
                                Function<HandbackRequestReads.View,T> projection) {
        var tx=new Scope();
        access.requireCurrent(tx.resource,request);
        var bindings=jdbc.query("""
                SELECT i.parcel_id,i.shipment_id FROM orders.handback_request_item i JOIN orders.handback_request r
                  ON r.id=i.request_id WHERE r.id=? AND r.revision=?
                """,(r,n)->new Binding(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),request.id(),request.version());
        if (!bindings.isEmpty()) ledger.lock(bindings);
        access.requireCurrent(tx.resource,request);
        var state=load(request);
        Runnable verify=()->{
            tx.check();
            access.requireCurrent(tx.resource,request);
            if (state instanceof Current result) access.requireDesignation(tx.resource,result.designation());
            if (!state.equals(load(request))) throw invalid();
        };
        tx.retain(verify);
        return HandbackRequestView.project(tx.resource,access,request,state,verify,projection);
    }

    @Override public <T> T read(FailedDeliveryReads.Access access,Release release,
                                Function<FailedDeliveryReads.View,T> projection) {
        var tx=new Scope();
        access.requireCurrent(tx.resource,release);
        ledger.lock(List.of(release.binding()));
        var state=ledger.state(release.binding()).filter(v->v.effective().equals(release));
        Runnable verify=()->{
            tx.check();
            access.requireCurrent(tx.resource,release);
            if (!state.equals(ledger.state(release.binding()).filter(v->v.effective().equals(release)))) throw invalid();
        };
        tx.retain(verify);
        class Projection implements FailedDeliveryReads.View {
            boolean live=true;
            public void requireCurrent(Object resource) {
                if (!live || resource!=tx.resource) throw invalid();
                verify.run();
            }
            public FailedDeliveryReads.Result result() {
                requireCurrent(tx.resource);
                return state.map(State::result).orElseGet(()->new FailedDeliveryReads.Unavailable(
                        DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE));
            }
            public Optional<AttemptEvidence> evidence() {
                requireCurrent(tx.resource);
                return state.map(State::evidence);
            }
        }
        var view=new Projection();
        try {
            T value=projection.apply(view);
            view.requireCurrent(tx.resource);
            return value;
        } finally { view.live=false; }
    }
}

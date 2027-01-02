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
import java.util.function.BiFunction;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.orders.internal.infrastructure.FailedDeliveryLedger.invalid;

/** V93 explicit SOURCE/TEST composition. No HTTP binding or runtime bean.
 * Issuers retain private commit checks. Public admission and designation callbacks never escape. */
public final class JdbcFailedDelivery implements FailedDeliveryCommands, FailedDeliveryReads, HandbackRequestReads,
        HandbackRequestReads.History, HandbackRequestReads.StationHistory, HandbackRequestReads.CourierRecovery,
        HandbackRequestReads.CourierCandidates, HandbackRequestReads.Requests,
        FirstFailureReads, FailureAttemptReads {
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

    // READ COMMITTED also sees our own writes. Recovery must not export them as durable
    // evidence. Keep the marker on the transaction, across instances and only for that row.
    private enum Entry { ATTEMPT, APPROVAL, HANDBACK }
    private record Pending(ConnectionHolder resource, Entry entry, UUID id) implements TransactionSynchronization {}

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
                    || resource.isRollbackOnly() || connection!=resource.getConnection() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || !policyEnabled.getAsBoolean()) throw invalid();
            try {
                if (connection.getAutoCommit() || connection.isReadOnly()
                        || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED) throw invalid();
            } catch (SQLException ex) { throw invalid(); }
        }
        void pending(Entry entry, UUID id) {
            check();
            TransactionSynchronizationManager.registerSynchronization(new Pending(resource,entry,id));
        }
        void requireCommitted(Entry entry, UUID id) {
            check();
            for (var sync:TransactionSynchronizationManager.getSynchronizations()) {
                if (sync instanceof Pending p && p.resource()==resource && p.entry()==entry && p.id().equals(id))
                    throw invalid();
            }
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

    /** A caught proof or persistence failure must still abort the owning transaction. */
    private <T> T write(Function<Scope,T> work) {
        var holder=TransactionSynchronizationManager.getResource(data);
        try {
            return work.apply(new Scope());
        } catch (RuntimeException | Error failure) {
            if (holder instanceof ConnectionHolder bound) bound.setRollbackOnly();
            throw failure;
        }
    }

    @Override public boolean supportsCodFailures() {
        new Scope().check();
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM pg_catalog.pg_constraint
                  WHERE conrelid='orders.failed_delivery_attempt'::regclass
                    AND conname='failure_proposal_window' AND convalidated)
                """,Boolean.class));
    }

    @Override public void initialize(NewRelease proof) {
        write(tx->{ initialize(tx,proof); return null; });
    }

    private void initialize(Scope tx, NewRelease proof) {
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

    @Override public Revision initial(FailedDeliveryReads.Access proof, Release original) {
        var tx=new Scope();
        proof.requireCurrent(tx.resource,original);
        tx.check();
        var root=ledger.initial(original);
        proof.requireCurrent(tx.resource,original);
        // Do not pin the mutable history or retain the public proof. Confirm can advance v1 to v2.
        tx.retain(()->{
            if (!root.equals(ledger.initial(original))) throw invalid();
        });
        return root;
    }

    @Override public Receipt confirm(Authority proof, FailureInput input) {
        return write(tx->attempt(tx,proof,input,false));
    }
    @Override public Receipt recover(Authority proof, FailureInput input) {
        return attempt(new Scope(),proof,input,true);
    }
    private Receipt attempt(Scope tx,Authority proof, FailureInput input, boolean recovery) {
        var release=input.release();
        Runnable authorized=()->proof.requireReceipt(tx.resource,release,input.originalKey());
        authorized.run();
        ledger.lock(List.of(release.binding()));
        authorized.run();
        var original=ledger.original(input);
        if (original.isPresent()) {
            if (recovery) tx.requireCommitted(Entry.ATTEMPT,original.get().id());
            authorized.run();
            tx.retain(()->{
                if (!original.equals(ledger.original(input))) throw invalid();
            });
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
        tx.pending(Entry.ATTEMPT,receipt.id());
        check.run();
        tx.retain(()->{
            var after=current(release.binding());
            if (!after.effective().equals(release) || !receipt.history().equals(after.source().history())
                    || !receipt.attempt().equals(after.evidence().failure().attempt())) throw invalid();
        });
        return receipt;
    }

    @Override public <T> T withCandidate(FirstFailureReads.Access access, UUID station, Binding binding,
                                         Revision assignment, UUID key, Function<Original,T> submit) {
        return write(tx->first(tx,access,station,binding,assignment,key,false,submit));
    }

    @Override public <T> T withRecorded(FirstFailureReads.Access access, UUID station, Binding binding,
                                        Revision assignment, UUID key, Function<Original,T> recover) {
        return write(tx->first(tx,access,station,binding,assignment,key,true,recover));
    }

    private <T> T first(Scope tx, FirstFailureReads.Access access, UUID station, Binding binding,
                        Revision assignment, UUID key, boolean recovery, Function<Original,T> callback) {
        UUID actor=access.actorId();
        var zero=new UUID(0,0);
        if (actor==null || zero.equals(actor) || station==null || zero.equals(station)
                || key==null || zero.equals(key) || assignment==null || binding==null) throw invalid();
        Runnable check=()->{
            tx.check();
            access.requireOriginal(tx.resource,station,binding,assignment,key,recovery);
            tx.check();
            if (!actor.equals(access.actorId())) throw invalid();
        };
        check.run();
        var original=ledger.first(binding,assignment,actor,key,recovery);
        if (recovery) tx.requireCommitted(Entry.APPROVAL,original.expected().attempt().id());
        if (!recovery) {
            // Advisory locks for the decision belong to approveReattempt inside Dispatch.submit.
            // This preliminary read is not a permit and must not invert the command lock order.
            var before=current(binding);
            before.require(original.expected());
            if (before.handback()!=null || FailedDeliveryPolicy.reviewCurrent(before.result(),before.evidence(),
                    before.restrictions(),now())!=FailedDeliveryPolicy.Review.REATTEMPT_REVIEW) throw invalid();
        }
        check.run();
        var result=callback.apply(original);
        check.run();
        tx.retain(()->{
            if (!original.equals(ledger.first(binding,assignment,actor,key,true))) throw invalid();
        });
        return result;
    }

    @Override public Revision approveReattempt(Dispatcher proof,UUID key,Expected expected) {
        return write(tx->approveReattempt(tx,proof,key,expected));
    }

    private Revision approveReattempt(Scope tx,Dispatcher proof,UUID key,Expected expected) {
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
            verify.run();
            tx.retain(()->{
                if (!state.equals(current(release.binding()))) throw invalid();
            });
            return prior.getFirst();
        }
        state.require(expected);
        if (state.handback()!=null || FailedDeliveryPolicy.reviewCurrent(state.result(),state.evidence(),
                state.restrictions(),now())!=FailedDeliveryPolicy.Review.REATTEMPT_REVIEW) throw invalid();
        var decision=appendDecision(expected,actor,key,null);
        tx.pending(Entry.APPROVAL,expected.attempt().id());
        verify.run();
        tx.retain(()->{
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
        return write(tx->request(tx,proof,key,input));
    }

    @Override public Designation requestExpired(HandbackDesignationEvidence proof,UUID key,Expected expected) {
        return write(tx->{
            if(key==null || key.equals(new UUID(0,0)) || expected==null || proof==null)throw invalid();
            var original=expected.release();
            var binding=original.binding();
            proof.requireCurrent(tx.resource);
            ledger.lock(List.of(binding));
            var before=current(binding);
            before.require(expected);
            tx.requireCommitted(Entry.APPROVAL,expected.attempt().id());
            if(!(before.evidence().failure().disposition() instanceof Decision d))throw invalid();
            var initial=ledger.expiredFirst(before,d.reference());
            var site=proof.requireExpiredStation(tx.resource,initial,d.reference(),expected.history());
            var item=new Item(site.effective(),expected.attempt(),expected.history());
            var expired=new ExpiredSuccessor(initial,d.reference(),item);
            proof.requireReceivingStation(tx.resource,site.station());
            proof.requireCurrent(tx.resource);
            var previous=jdbc.query("SELECT id,revision FROM orders.handback_request WHERE courier_id=? AND original_key=?",
                    (r,n)->new Revision(r.getObject(1,UUID.class),r.getLong(2)),original.courierId(),key);
            var request=previous.isEmpty()?new Revision(UUID.randomUUID(),1):previous.getFirst();
            var selected=new Designation(request,site.station(),binding.shipmentId(),original.courierId(),List.of(item));
            var locked=new Current(selected,Map.of(binding,before.evidence()),Optional.of(expired));
            if(previous.isEmpty()){
                jdbc.update("""
                    INSERT INTO orders.handback_request(id,revision,original_key,shipment_id,courier_id,station_id,
                       station_version,item_count) VALUES(?,1,?,?,?,?,?,1)
                    """,request.id(),key,binding.shipmentId(),original.courierId(),site.station().id(),site.station().version());
                jdbc.update("""
                    INSERT INTO orders.handback_request_item(request_id,shipment_id,courier_id,parcel_id,attempt_id,
                        source_id,expired_approval_id,successor_assignment_id) VALUES(?,?,?,?,?,?,?,?)
                    """,request.id(),binding.shipmentId(),original.courierId(),binding.parcelId(),item.attempt().id(),
                        item.history().id(),d.reference().id(),item.release().assignment().id());
                tx.pending(Entry.HANDBACK,request.id());
            } else {
                tx.requireCommitted(Entry.HANDBACK,request.id());
                if(!locked.equals(load(request)))throw new IllegalArgumentException("IDEMPOTENCY_CONFLICT");
            }
            proof.requireCurrent(tx.resource);
            tx.retain(()->{
                if(!before.equals(current(binding)) || !locked.equals(load(request)))throw invalid();
            });
            return selected;
        });
    }

    private Designation request(Scope tx,HandbackDesignationEvidence proof,UUID key,List<Expected> input) {
        proof.requireCurrent(tx.resource);
        var items=List.copyOf(input);
        ledger.lock(items.stream().map(i->i.release().binding()).toList());
        var first=items.getFirst().release();
        var prior=jdbc.query("SELECT id,revision FROM orders.handback_request WHERE courier_id=? AND original_key=?",
                (r,n)->new Revision(r.getObject(1,UUID.class),r.getLong(2)),first.courierId(),key);
        var request=prior.isEmpty()?new Revision(UUID.randomUUID(),1):prior.getFirst();
        var candidates=new HashMap<Binding,FailedDeliveryPolicy.Candidate>();
        var priorStates=new HashMap<Binding,State>();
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
                priorStates.put(binding,state);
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
            tx.pending(Entry.HANDBACK,request.id());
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
            for(var item:designation.items()) {
                if (!designation.station().equals(proof.requireAssignedStation(tx.resource,item.release(),item.attempt(),item.history())))
                    throw invalid();
            }
            proof.requireReceivingStation(tx.resource,designation.station());
        } else {
            if (!designation.station().equals(chosen.station())) throw invalid();
            for (var item:designation.items()) {
                var binding=item.release().binding();
                var before=priorStates.get(binding);
                var after=current(binding);
                if (!before.effective().equals(after.effective()) || !before.restrictions().equals(after.restrictions())
                        || !request.id().equals(after.handback()) || !before.evidence().failure().attempt().equals(item.attempt())
                        || !next(before.source().history()).equals(item.history())) throw invalid();
                // Dispatch read the pre-command history inside requireAssignedStation. Only this
                // exact transition, registered on this transaction, can advance that private check.
                TransactionSynchronizationManager.registerSynchronization(new Designated(tx.resource,before,after));
            }
        }
        proof.requireCurrent(tx.resource);
        tx.retain(()->{
            if (!result.equals(load(request))) throw invalid();
        });
        return designation;
    }

    private record Designated(ConnectionHolder holder,State before,State after) implements TransactionSynchronization {}

    @Override public Expected input(FailedDeliveryReads.Access access,Release release,UUID key) {
        return read(access,release,view->{
            var tx=new Scope();
            var failed=view.evidence().orElseThrow(FailedDeliveryLedger::invalid).failure();
            if(!(failed.disposition() instanceof NoDecision))throw invalid();
            var recorded=requestReceipt(tx,release,key);
            var history=failed.source().history();
            long version=history.version();
            if(recorded.isPresent()) {
                if(version!=3&&version!=5)throw invalid();
                version--;
            }else if(version!=2&&version!=4)throw invalid();
            view.requireCurrent(tx.resource);
            return new Expected(release,failed.attempt(),new Revision(history.id(),version));
        });
    }

    @Override public Optional<Designation> receipt(FailedDeliveryReads.Access access,Release release,UUID key) {
        return read(access,release,view->{
            var tx=new Scope();
            var saved=requestReceipt(tx,release,key);
            saved.ifPresent(group -> group.items().forEach(item -> access.requireCurrent(tx.resource,item.release())));
            view.requireCurrent(tx.resource);
            return saved;
        });
    }

    private Optional<Designation> requestReceipt(Scope tx,Release release,UUID key) {
        if(key==null||key.equals(new UUID(0,0)))throw invalid();
        var refs=jdbc.query("SELECT id,revision FROM orders.handback_request WHERE courier_id=? AND original_key=?",
                (r,n)->new Revision(r.getObject(1,UUID.class),r.getLong(2)),release.courierId(),key);
        if(refs.isEmpty())return Optional.empty();
        if(refs.size()!=1)throw invalid();
        tx.requireCommitted(Entry.HANDBACK,refs.getFirst().id());
        var state=load(refs.getFirst());
        if(!(state instanceof Current current)||current.designation().items().stream()
                .noneMatch(item -> item.release().equals(release)))
            throw new IllegalArgumentException("IDEMPOTENCY_CONFLICT");
        return Optional.of(current.designation());
    }

    private static Revision next(Revision ref) { return new Revision(ref.id(),Math.incrementExact(ref.version())); }

    @Override public <T> T withOriginal(CourierLookupAccess access, Revision request, UUID stationId, UUID courierId,
                                         UUID operationKey, BiFunction<Designation, History, T> recover) {
        return write(tx->{
            var zero=new UUID(0,0);
            if (access==null || request==null || stationId==null || zero.equals(stationId)
                    || courierId==null || zero.equals(courierId) || operationKey==null || zero.equals(operationKey)
                    || recover==null) throw invalid();
            access.requireLookup(tx.resource,request,stationId,courierId,operationKey);
            tx.check();
            tx.requireCommitted(Entry.HANDBACK,request.id());
            // Bootstrap the immutable command only. Lock the ledger in original() after V95
            // acquired Identity and Network and proved that this Courier key was recorded.
            var stored=ledger.originalDesignation(request);
            if (!stored.station().id().equals(stationId) || !stored.courierId().equals(courierId)) throw invalid();
            class Recorded implements History {
                boolean active=true;
                boolean entered;
                boolean verified;
                @Override public Designation original(ReceiptAccess proof, UUID key, Designation expected) {
                    tx.check();
                    if (!active || entered || proof==null || !operationKey.equals(key) || !stored.equals(expected))
                        throw invalid();
                    entered=true;
                    var confirmed=JdbcFailedDelivery.this.original(proof,key,expected);
                    verified=true;
                    return confirmed;
                }
            }
            var history=new Recorded();
            T result;
            try {
                result=recover.apply(stored,history);
            } finally {
                history.active=false;
            }
            tx.check();
            if (!history.verified || result==null) throw invalid();
            access.requireLookup(tx.resource,request,stationId,courierId,operationKey);
            tx.check();
            return result;
        });
    }

    @Override public Designation originalStation(StationReceiptAccess access, UUID clerkKey, StationRecord receipt) {
        return write(tx->{
            if (access==null || clerkKey==null || clerkKey.equals(new UUID(0,0)) || receipt==null) throw invalid();
            access.requireRecorded(tx.resource,clerkKey,receipt);
            tx.check();
            // V95 already moved the holder. Only compare immutable V93 facts, without taking
            // custody locks or substituting the Courier's original operation for the clerk's.
            var stored=ledger.originalDesignation(receipt.request());
            if (!stored.station().equals(receipt.station()) || !stored.shipmentId().equals(receipt.shipmentId())
                    || !stored.items().stream().map(i->i.release().binding().parcelId()).toList()
                            .equals(receipt.parcelIds())) throw invalid();
            tx.retain(()->{
                if (!stored.equals(ledger.originalDesignation(receipt.request()))) throw invalid();
            });
            access.requireRecorded(tx.resource,clerkKey,receipt);
            tx.check();
            return stored;
        });
    }

    @Override public Designation original(ReceiptAccess access, UUID operationKey, Designation expected) {
        var tx=new Scope();
        if (operationKey==null || operationKey.equals(new UUID(0,0)) || expected==null) throw invalid();
        access.requireRecorded(tx.resource,operationKey,expected);
        tx.check();
        ledger.lock(expected.items().stream().map(item->item.release().binding()).toList());
        access.requireRecorded(tx.resource,operationKey,expected);
        tx.check();
        var stored=ledger.originalDesignation(expected.request());
        if (!stored.equals(expected)) throw invalid();
        tx.retain(()->{
            if (!stored.equals(ledger.originalDesignation(stored.request()))) throw invalid();
        });
        access.requireRecorded(tx.resource,operationKey,stored);
        tx.check();
        return stored;
    }

    @Override public <T> T withCandidates(CandidateAccess access, UUID stationId, UUID courierId,
                                           Optional<Revision> after, int limit, Function<CandidatePage,T> projection) {
        var tx=new Scope();
        if (limit<1 || limit>50 || after==null || stationId==null || courierId==null
                || stationId.equals(new UUID(0,0)) || courierId.equals(new UUID(0,0)))
            throw new IllegalArgumentException("INVALID_HANDBACK_PAGE");
        Runnable authorize=()->{
            tx.check();
            access.requireCurrent(tx.resource,stationId,courierId);
            tx.check();
        };
        authorize.run();
        var page=candidates(tx,stationId,courierId,after,limit);
        authorize.run();
        var result=projection.apply(page);
        authorize.run();
        tx.retain(()->{
            if (!page.equals(candidates(tx,stationId,courierId,after,limit))) throw invalid();
        });
        return result;
    }

    private CandidatePage candidates(Scope tx, UUID stationId, UUID courierId, Optional<Revision> after, int limit) {
        // Seek inclusively to verify the boundary row belongs to this exact scope and version.
        var start=after.map(Revision::id).orElse(new UUID(0,0));
        int offset=after.isPresent()?1:0;
        var refs=ledger.candidateRefs(stationId,courierId,start,limit+offset+1);
        for (var ref:refs) tx.requireCommitted(Entry.HANDBACK,ref.id());
        if (after.isPresent() && (refs.isEmpty() || !after.get().equals(refs.getFirst()))) throw invalid();
        var page=refs.subList(offset,Math.min(refs.size(),offset+limit));
        return new CandidatePage(page,refs.size()>offset+limit?Optional.of(page.getLast()):Optional.empty());
    }

    private HandbackRequestReads.Result load(Revision request) {
        record Row(Revision station,UUID courier,Binding binding,int count,UUID approval,UUID successor,
                   UUID attempt,UUID source) {}
        var rows=jdbc.query("""
                SELECT r.station_id,r.station_version,r.courier_id,r.shipment_id,r.item_count,i.parcel_id,
                       (to_jsonb(i)->>'expired_approval_id')::uuid,(to_jsonb(i)->>'successor_assignment_id')::uuid,
                       i.attempt_id,i.source_id
                FROM orders.handback_request r JOIN orders.handback_request_item i ON i.request_id=r.id
                WHERE r.id=? AND r.revision=? ORDER BY i.parcel_id
                """,(r,n)->new Row(new Revision(r.getObject(1,UUID.class),r.getLong(2)),r.getObject(3,UUID.class),
                new Binding(r.getObject(6,UUID.class),r.getObject(4,UUID.class)),r.getInt(5),
                r.getObject(7,UUID.class),r.getObject(8,UUID.class),r.getObject(9,UUID.class),r.getObject(10,UUID.class)),
                request.id(),request.version());
        var missing=new HandbackRequestReads.Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE);
        if (rows.isEmpty() || rows.size()!=rows.getFirst().count()) return missing;
        var head=rows.getFirst();
        var items=new ArrayList<HandbackRequestReads.Item>();
        var retained=new HashMap<Binding,AttemptEvidence>();
        for (var row:rows) {
            var state=ledger.state(row.binding()).orElse(null);
            if(row.approval()!=null || row.successor()!=null) {
                if(state==null || rows.size()!=1 || row.approval()==null || row.successor()==null
                        || !row.source().equals(state.source().history().id()))return missing;
                var approval=new Revision(row.approval(),3);
                var initial=ledger.expiredFirst(state,approval);
                if(!row.attempt().equals(initial.attempt().id()))return missing;
                var effective=new Release(row.binding(),new Revision(row.successor(),1),row.courier(),
                        initial.release().movementId(),initial.release().custodyVersion());
                var next=new Item(effective,initial.attempt(),state.source().history());
                var designation=new Designation(request,row.station(),row.binding().shipmentId(),row.courier(),List.of(next));
                return new Current(designation,Map.of(row.binding(),state.evidence()),
                        Optional.of(new ExpiredSuccessor(initial,approval,next)));
            }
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
            if (!state.equals(load(request))) throw invalid();
        };
        tx.retain(verify);
        return HandbackRequestView.project(tx.resource,access,request,state,verify,item -> {
            tx.check();
            var proof=ledger.undelivered(request,item);
            tx.retain(()->{
                if (!proof.equals(ledger.undelivered(request,item))) throw invalid();
            });
            return proof;
        },projection);
    }

    @Override public <T> T read(FailedDeliveryReads.Access access,Release release,
                                Function<FailedDeliveryReads.View,T> projection) {
        var tx=new Scope();
        access.requireCurrent(tx.resource,release);
        ledger.lock(List.of(release.binding()));
        var state=ledger.state(release.binding()).filter(v->v.effective().equals(release));
        Runnable verify=()->{
            tx.check();
            if (!state.equals(ledger.state(release.binding()).filter(v->v.effective().equals(release)))) throw invalid();
        };
        tx.retain(()->{
            State expected=state.orElse(null);
            if (expected!=null) {
                for (var synchronization:TransactionSynchronizationManager.getSynchronizations()) {
                    if (synchronization instanceof Designated change && change.holder()==tx.resource
                            && change.before().equals(expected)) {
                        expected=change.after();
                        break;
                    }
                }
            }
            if (!Optional.ofNullable(expected).equals(ledger.state(release.binding())
                    .filter(v->v.effective().equals(release)))) throw invalid();
        });
        class Projection implements FailedDeliveryReads.View {
            boolean live=true;
            public void requireCurrent(Object resource) {
                if (!live || resource!=tx.resource) throw invalid();
                tx.check();
                access.requireCurrent(resource,release);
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

    /** Called under the terminal lock by the successful POD path. The original Assignment
     * cannot be reused after failure. A successor requires its own issued lineage proof. */
    boolean completionOpen(Object resource,Release release,CourierDeliveryCompletions.ReleasedProof proof) {
        var tx=new Scope();
        if (tx.resource!=resource) throw invalid();
        var current=ledger.completion(release);
        if (current.isEmpty()) return false;
        var observed=current.get();
        if (observed.decision()!=null) {
            if (!FailedDeliveryPolicy.successorWriteAllowed(observed.firstFailure(),observed.approvedAt(),now()))
                return false;
            tx.requireCommitted(Entry.APPROVAL,observed.attempt());
            proof.requireRecordedSuccessor(resource,observed.original(),release,observed.history(),observed.decision());
        }
        tx.retain(()->{
            if (!current.equals(ledger.completion(release))) throw invalid();
            if (observed.decision()!=null && !FailedDeliveryPolicy.successorWriteAllowed(
                    observed.firstFailure(),observed.approvedAt(),now())) throw invalid();
        });
        return true;
    }
}

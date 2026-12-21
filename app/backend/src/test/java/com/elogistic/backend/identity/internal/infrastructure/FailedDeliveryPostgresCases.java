package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.*;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery;
import com.elogistic.backend.orders.internal.infrastructure.FailedDeliveryCompletionProbe;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Real two-party Release, issuer and released possession. Assignment successor, failure inputs,
 * Dispatcher and receiving capability below are contract fixtures only. No Native or custody UAT. */
final class FailedDeliveryPostgresCases implements ReleasedCompletionCohortConsumer {
    private JdbcFailedDelivery store;
    private TransactionTemplate tx;
    private JdbcTemplate jdbc;
    private DataSource data;
    private final AtomicBoolean enabled=new AtomicBoolean(true);

    Optional<FailedDeliveryCommands> install(AdminOnboardingPostgresFixture fixture,DataSource source) throws Exception {
        FailedDeliveryStoragePostgresCases.upgrade(fixture.database());
        data=source;
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc=new JdbcTemplate(source);
        store=new JdbcFailedDelivery(source,"TEST",enabled::get);
        return Optional.of(store);
    }

    private void current(Object resource) {
        if (resource==null || resource!=TransactionSynchronizationManager.getResource(data)) throw new SecurityException();
    }

    private static FailureInput withHistory(FailureInput original, Revision history) {
        return new FailureInput(original.originalKey(),original.release(),history,original.completionVersion(),
                original.reason(),original.contact(),original.site(),original.courierConfirmed());
    }

    private static FailureInput refusal(Release item, Revision history) {
        return new FailureInput(UUID.randomUUID(),item,history,1,Reason.REFUSED,ContactOutcome.RECIPIENT_REFUSED,
                SiteVerification.NOT_VERIFIED,true);
    }

    private void verifyInitial(Release original, Revision initial) {
        FailureAttemptReads inputs=store;
        var proof=authority(original);
        assertThrows(IllegalStateException.class,()->inputs.initial(proof,original));
        assertEquals(initial,tx.execute(s->inputs.initial(proof,original)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->
                new JdbcFailedDelivery(data,"LOCAL",enabled::get).initial(proof,original)));
        var assignment=original.assignment();
        var wrongVersion=new Release(original.binding(),new Revision(assignment.id(),assignment.version()+1),
                original.courierId(),original.movementId(),original.custodyVersion());
        var wrongHolder=new Release(original.binding(),assignment,original.courierId(),original.movementId(),
                original.custodyVersion()+1);
        var wrongShipment=new Release(new StationParcelReads.Binding(original.binding().parcelId(),UUID.randomUUID()),
                assignment,original.courierId(),original.movementId(),original.custodyVersion());
        for(var wrong:List.of(wrongVersion,wrongHolder,wrongShipment)) {
            assertThrows(IllegalStateException.class,()->tx.execute(s->inputs.initial(authority(wrong),wrong)));
        }
        var checks=new AtomicInteger();
        assertThrows(SecurityException.class,()->tx.execute(s->inputs.initial((resource,item)->{
            proof.requireCurrent(resource,item);
            if(checks.incrementAndGet()==2) throw new SecurityException();
        },original)));
        assertEquals(2,checks.get());
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                assertEquals(initial,inputs.initial(proof,original));
                enabled.set(false);
            }));
        } finally {enabled.set(true);}
    }

    private Revision history(Release release) {
        return tx.execute(status->store.read((resource,r)->current(resource),release,view ->
                assertInstanceOf(NoFailure.class,view.result()).source().history()));
    }

    // A fresh issued scope per transaction. The private guard outlives the public callback.
    private FirstFailureReads.Access firstAccess(UUID actor, UUID station, Release item, boolean history,
                                                 AtomicBoolean revoked) {
        return new FirstFailureReads.Access() {
            public UUID actorId() { return actor; }
            public void requireOriginal(Object resource, UUID site, StationParcelReads.Binding binding,
                                        Revision assignment, UUID key, boolean recovery) {
                current(resource);
                if (revoked.get() || !station.equals(site) || history!=recovery || !item.binding().equals(binding)
                        || !item.assignment().equals(assignment)) throw new SecurityException();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        current(resource);
                        if (revoked.get()) throw new SecurityException();
                    }
                });
            }
        };
    }

    private void verifyCandidates(HandbackRequestReads.Designation designation, HandbackRequestReads.Access exact) {
        HandbackRequestReads.CourierCandidates reader=new JdbcFailedDelivery(data,"TEST",enabled::get);
        var site=designation.station().id();
        var actor=designation.courierId();
        var ref=designation.request();
        var revoked=new AtomicBoolean();
        HandbackRequestReads.CandidateAccess access=(resource,station,courier)->{
            current(resource);
            if (revoked.get() || !site.equals(station) || !actor.equals(courier)) throw new SecurityException();
        };
        var first=Optional.<Revision>empty();
        assertThrows(IllegalStateException.class,()->tx.execute(s->new JdbcFailedDelivery(data,"LOCAL",enabled::get)
                .withCandidates(access,site,actor,first,1,p->fail("foreign environment"))));
        // Workflow owns a private session check which must outlive the public callback.
        assertThrows(SecurityException.class,()->tx.executeWithoutResult(s->{
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (revoked.get()) throw new SecurityException();
                }
            });
            reader.withCandidates(access,site,actor,first,1,p->p.requests());
            revoked.set(true);
        }));
        revoked.set(false);
        assertThrows(IllegalStateException.class,()->reader.withCandidates(access,site,actor,first,1,p->p));
        assertEquals(designation,tx.execute(s->reader.withCandidates(access,site,actor,first,1,page->{
            assertEquals(List.of(ref),page.requests());
            assertTrue(page.nextAfter().isEmpty());
            assertFalse(page.toString().contains(ref.id().toString()));
            assertThrows(UnsupportedOperationException.class,()->page.requests().clear());
            return store.read(exact,page.requests().getFirst(),view->
                    assertInstanceOf(HandbackRequestReads.Current.class,view.result()).designation());
        })));
        assertTrue(tx.execute(s->reader.withCandidates(access,site,actor,Optional.of(ref),1,p->p.requests())).isEmpty());
        for (var bad:List.of(new Revision(ref.id(),ref.version()+1),new Revision(UUID.randomUUID(),1)))
            assertThrows(IllegalStateException.class,()->tx.execute(s->reader.withCandidates(access,site,actor,
                    Optional.of(bad),1,p->fail("unknown cursor"))));
        for (int limit:List.of(0,51))
            assertThrows(IllegalArgumentException.class,()->tx.execute(s->reader.withCandidates(access,site,actor,
                    first,limit,p->fail("invalid page size"))));
        for (boolean wrongSite:List.of(true,false)) {
            var station=wrongSite?UUID.randomUUID():site;
            var courier=wrongSite?actor:UUID.randomUUID();
            assertThrows(SecurityException.class,()->tx.execute(s->reader.withCandidates(access,station,courier,
                    first,1,p->fail("foreign scope"))));
            HandbackRequestReads.CandidateAccess other=(r,st,c)->current(r);
            assertTrue(tx.execute(s->reader.withCandidates(other,station,courier,first,1,p->p.requests())).isEmpty());
            assertThrows(IllegalStateException.class,()->tx.execute(s->reader.withCandidates(other,station,courier,
                    Optional.of(ref),1,p->fail("foreign cursor"))));
        }
        assertThrows(SecurityException.class,()->tx.execute(s->reader.withCandidates(access,site,actor,first,1,p->{
            revoked.set(true);
            return p.requests();
        })));
        assertThrows(SecurityException.class,()->tx.execute(s->reader.withCandidates(access,site,actor,first,1,
                p->fail("revoked before read"))));
        revoked.set(false);
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                reader.withCandidates(access,site,actor,first,1,p->p.requests());
                enabled.set(false);
            }));
            assertThrows(IllegalStateException.class,()->tx.execute(s->reader.withCandidates(access,site,actor,
                    first,1,p->fail("policy unavailable"))));
        } finally { enabled.set(true); }
        assertEquals(1,count("handback_request"));
    }

    private void verifyCourierRestart(HandbackRequestReads.Designation expected) {
        HandbackRequestReads.CourierRecovery reader=new JdbcFailedDelivery(data,"TEST",enabled::get);
        var request=expected.request();
        var site=expected.station().id();
        var courier=expected.courierId();
        var key=UUID.randomUUID();
        var revoked=new AtomicBoolean();
        var guardCalls=new AtomicInteger();
        HandbackRequestReads.CourierLookupAccess lookup=(resource,ref,station,actor,command)->{
            current(resource);
            if (revoked.get() || !request.equals(ref) || !site.equals(station)
                    || !courier.equals(actor) || !key.equals(command)) throw new SecurityException();
            guardCalls.incrementAndGet();
        };
        var recorded=new AtomicBoolean(true);
        HandbackRequestReads.ReceiptAccess proof=(resource,command,original)->{
            current(resource);
            if (!recorded.get() || !key.equals(command) || !expected.equals(original)) throw new SecurityException();
        };
        var escaped=new AtomicReference<HandbackRequestReads.History>();
        tx.executeWithoutResult(s->{
            var recovered=reader.withOriginal(lookup,request,site,courier,key,(original,history)->{
                assertEquals(1,guardCalls.get());
                assertNotSame(expected,original);
                escaped.set(history);
                return history.original(proof,key,original).request();
            });
            assertEquals(2,guardCalls.get());
            assertEquals(request,recovered);
            assertThrows(IllegalStateException.class,()->escaped.get().original(proof,key,expected));
        });
        assertThrows(IllegalStateException.class,()->tx.execute(s->reader.withOriginal(lookup,request,site,courier,
                key,(o,h)->o.request())));
        assertThrows(IllegalStateException.class,()->tx.execute(s->reader.withOriginal(lookup,request,site,courier,
                key,(o,h)->h.original(proof,UUID.randomUUID(),o))));
        recorded.set(false);
        assertThrows(SecurityException.class,()->tx.execute(s->reader.withOriginal(lookup,request,site,courier,
                key,(o,h)->h.original(proof,key,o))));
        recorded.set(true);
        HandbackRequestReads.CourierLookupAccess admitted=(resource,ref,station,actor,command)->current(resource);
        assertThrows(IllegalStateException.class,()->tx.execute(s->reader.withOriginal(admitted,request,site,
                UUID.randomUUID(),key,(o,h)->fail("foreign courier"))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->reader.withOriginal(admitted,request,
                UUID.randomUUID(),courier,key,(o,h)->fail("foreign station"))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->reader.withOriginal(admitted,
                new Revision(request.id(),request.version()+1),site,courier,key,(o,h)->fail("wrong revision"))));
        assertThrows(SecurityException.class,()->tx.execute(s->reader.withOriginal(lookup,request,site,courier,
                UUID.randomUUID(),(o,h)->fail("foreign command"))));
        assertThrows(SecurityException.class,()->tx.execute(s->reader.withOriginal(lookup,request,site,courier,
                key,(o,h)->{
                    var result=h.original(proof,key,o);
                    revoked.set(true);
                    return result.request();
                })));
        assertEquals(1,count("handback_request"));
        assertEquals(2,count("handback_request_item"));
        assertEquals(3,count("failed_delivery_disposition"));
    }

    private void verifyStation(HandbackRequestReads.Designation expected, UUID courierKey) {
        HandbackRequestReads.StationHistory history=new JdbcFailedDelivery(data,"TEST",enabled::get);
        var key=UUID.randomUUID();
        var ref=expected.request();
        var site=expected.station();
        var shipment=expected.shipmentId();
        var ids=expected.items().stream().map(i->i.release().binding().parcelId()).toList();
        var input=new ArrayList<>(ids.reversed());
        var record=new HandbackRequestReads.StationRecord(ref,site,shipment,input);
        input.clear();
        assertEquals(ids,record.parcelIds());
        assertFalse(record.toString().contains(shipment.toString()));
        var called=new AtomicInteger();
        HandbackRequestReads.StationReceiptAccess issued=(resource,operation,receipt)->{
            current(resource);
            if (!key.equals(operation) || !record.equals(receipt)) throw new SecurityException();
            called.incrementAndGet();
        };
        var restored=tx.execute(s->history.originalStation(issued,key,record));
        assertEquals(expected,restored);
        assertNotSame(expected,restored);
        assertEquals(2,called.get());
        assertThrows(IllegalStateException.class,()->history.originalStation(issued,key,record));
        assertThrows(IllegalStateException.class,()->tx.execute(s->history.originalStation(null,key,record)));
        assertThrows(SecurityException.class,()->tx.execute(s->history.originalStation(issued,courierKey,record)));
        var previous=tx.execute(s->TransactionSynchronizationManager.getResource(data));
        assertNotNull(previous);
        assertThrows(SecurityException.class,()->tx.execute(s->history.originalStation((resource,k,r)->{
            if (resource!=previous) throw new SecurityException();
        },key,record)));
        var expired=new AtomicBoolean();
        assertThrows(SecurityException.class,()->tx.execute(s->history.originalStation((resource,k,r)->{
            if (expired.getAndSet(true)) throw new SecurityException();
            issued.requireRecorded(resource,k,r);
        },key,record)));
        var parcel=ids.getFirst();
        assertThrows(IllegalArgumentException.class,()->new HandbackRequestReads.StationRecord(
                ref,site,shipment,List.of(parcel,parcel)));
        assertThrows(IllegalArgumentException.class,()->new HandbackRequestReads.StationRecord(
                ref,site,shipment,List.of()));
        HandbackRequestReads.StationReceiptAccess scoped=(resource,k,r)->current(resource);
        for (var wrong:List.of(
                new HandbackRequestReads.StationRecord(new Revision(ref.id(),ref.version()+1),site,shipment,ids),
                new HandbackRequestReads.StationRecord(new Revision(UUID.randomUUID(),1),site,shipment,ids),
                new HandbackRequestReads.StationRecord(ref,new Revision(site.id(),site.version()+1),shipment,ids),
                new HandbackRequestReads.StationRecord(ref,new Revision(UUID.randomUUID(),1),shipment,ids),
                new HandbackRequestReads.StationRecord(ref,site,UUID.randomUUID(),ids),
                new HandbackRequestReads.StationRecord(ref,site,shipment,List.of(parcel)),
                new HandbackRequestReads.StationRecord(ref,site,shipment,List.of(parcel,UUID.randomUUID())),
                new HandbackRequestReads.StationRecord(ref,site,shipment,List.of(parcel,ids.getLast(),UUID.randomUUID()))))
            assertThrows(IllegalStateException.class,()->tx.execute(s->history.originalStation(scoped,key,wrong)));
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                history.originalStation(issued,key,record);
                enabled.set(false);
            }));
        } finally { enabled.set(true); }
        assertEquals(expected,tx.execute(s->history.originalStation(issued,key,record)));
        assertEquals(1,count("handback_request"));
        assertEquals(2,count("handback_request_item"));
        assertEquals(3,count("failed_delivery_disposition"));
    }

    private Dispatcher authority(Release item) {
        return new Dispatcher() {
            final UUID actor=UUID.randomUUID();
            public UUID actorId() {return actor;}
            public void requireCurrent(Object resource,Release actual) {
                current(resource);
                if (!item.equals(actual)) throw new SecurityException();
            }
            public void requireLineage(Object resource,Release first,Release effective,Revision previous) {
                requireCurrent(resource,effective);
                if (!first.equals(item) || previous!=null) throw new SecurityException();
            }
            public void requireReceipt(Object resource,Release effective,UUID key) {requireCurrent(resource,effective);}
            public void requireApproval(Object resource,Release effective,Revision attempt) {requireCurrent(resource,effective);}
        };
    }

    private HandbackDesignationEvidence stations(List<Expected> exact,Revision assignment,Revision active) {
        return new HandbackDesignationEvidence() {
            private boolean checked;
            public void requireCurrent(Object resource) {current(resource);}
            public Revision requireAssignedStation(Object resource,Release item,Revision attempt,Revision history) {
                current(resource);
                if (checked || exact.stream().noneMatch(x->x.release().equals(item) && x.attempt().equals(attempt)))
                    throw new SecurityException();
                // Same nested Orders read as Triet's HandbackAssignment (7b4df01f).
                return store.read(authority(item),item,view->{
                    view.requireCurrent(resource);
                    var failed=assertInstanceOf(Failed.class,view.result());
                    assertEquals(history,failed.source().history());
                    assertEquals(attempt,failed.attempt());
                    assertInstanceOf(NoDecision.class,failed.disposition());
                    return assignment;
                });
            }
            public void requireReceivingStation(Object resource,Revision station) {
                current(resource);
                if (checked || !active.equals(station)) throw new SecurityException();
                checked=true;
            }
        };
    }

    // Fixture issuer only. Orders may call a public proof only inside its issuing callback.
    private Authority receiptProof(FailureInput input, int revokeAt, AtomicBoolean allowed) {
        return new Authority() {
            int checks;
            public void requireReceipt(Object resource, Release effective, UUID key) {
                current(resource);
                assertEquals(input.release(),effective);
                assertEquals(input.originalKey(),key);
                if (++checks==revokeAt) throw new SecurityException("receipt revoked at "+checks);
                if (checks==1) {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            current(resource);
                            if (!allowed.get()) throw new SecurityException("issuer revoked before commit");
                        }
                    });
                }
            }
            public void requireCurrent(Object resource, Release effective) {
                assertEquals(0,revokeAt,"recovery must check receipt scope independently");
                current(resource);
                assertEquals(input.release(),effective);
            }
            public void requireLineage(Object resource, Release first, Release effective, Revision previous) {
                requireCurrent(resource,effective);
                assertEquals(first,effective);
                assertNull(previous);
            }
        };
    }

    private void rejectRevokedReceipt(FailureInput input) {
        for (boolean recover:List.of(false,true)) {
            for (int at:List.of(1,2,3)) {
                var proof=receiptProof(input,at,new AtomicBoolean(true));
                var denied=assertThrows(SecurityException.class,()->tx.execute(s->
                        recover ? store.recover(proof,input) : store.confirm(proof,input)));
                assertEquals("receipt revoked at "+at,denied.getMessage());
            }
        }
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM orders."+table,Integer.class);
    }

    @Override public void accept(AdminOnboardingPostgresFixture fixture,DataSource source,JdbcCourierAdmission issuer,
            JdbcStationDeliveryRelease released,StationDeliveryRelease.Reference ref,List<StationParcelReads.Label> labels,
            String login,String password) throws Exception {
        assertEquals(2,count("failed_delivery_source"));
        var label=labels.getFirst();
        var binding=new StationParcelReads.Binding(label.parcelId(),label.shipmentId());
        ReleasedDeliveryAssignments.Snapshot held=issuer.execute("assignment-courier",UUID.randomUUID(),c->released.withCurrent(
                DeliveryAssignmentNativePostgresCases.releasedCourier(issuer,c),ref,binding,view->{
            view.requireReleased(binding);
            return view.snapshot();
        }));
        var releases=held.items().stream().map(item->new Release(item.binding(),
                new Revision(ref.assignmentId(),ref.assignmentVersion()),held.courierId(),held.movementId(),
                item.custodyVersion())).toList();
        assertEquals(2,releases.size());
        var station=new Revision(held.siteId(),1);
        var first=releases.getFirst();
        var input=refusal(first,history(first));
        var actor=authority(first);
        verifyInitial(first,input.expectedHistory());
        // Runtime INSERT is deliberately narrow. Independent SQL negatives run in rolled-back transactions.
        for (String invalid:List.of(
                "UPDATE orders.failed_delivery_source SET assignment_version=2",
                "DELETE FROM orders.failed_delivery_attempt",
                "TRUNCATE orders.handback_request_item")) {
            var rejected=assertThrows(org.springframework.dao.DataAccessException.class,
                    ()->tx.executeWithoutResult(status->jdbc.execute(invalid)));
            assertEquals("42501",((java.sql.SQLException)rejected.getMostSpecificCause()).getSQLState());
        }
        assertThrows(IllegalArgumentException.class,()->new FailureInput(UUID.randomUUID(),first,input.expectedHistory(),1,
                Reason.RECIPIENT_ABSENT,ContactOutcome.NO_ANSWER,SiteVerification.CLOSED_DOOR_ONLY,true));
        var unknown=new Release(new StationParcelReads.Binding(UUID.randomUUID(),first.binding().shipmentId()),
                first.assignment(),first.courierId(),first.movementId(),first.custodyVersion());
        assertInstanceOf(Unavailable.class,tx.execute(s->store.read(authority(unknown),unknown,View::result)));
        for (var wrong:List.of(unknown,new Release(first.binding(),new Revision(UUID.randomUUID(),1),
                first.courierId(),first.movementId(),first.custodyVersion()),
                new Release(first.binding(),first.assignment(),UUID.randomUUID(),first.movementId(),first.custodyVersion()),
                new Release(first.binding(),first.assignment(),first.courierId(),UUID.randomUUID(),first.custodyVersion()))) {
            assertThrows(IllegalStateException.class,()->tx.execute(s->store.initial(authority(wrong),wrong)));
            assertThrows(IllegalStateException.class,()->tx.execute(s->store.confirm(authority(wrong),refusal(wrong,input.expectedHistory()))));
        }
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.recover(actor,input)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.confirm(actor,refusal(first,history(releases.getLast())))));
        tx.executeWithoutResult(s->{
            store.confirm(actor,input);
            var reader=new JdbcFailedDelivery(data,"TEST",enabled::get);
            assertThrows(IllegalStateException.class,()->reader.recover(actor,input),"uncommitted attempt lookup");
            s.setRollbackOnly();
        });
        assertEquals(0,count("failed_delivery_attempt"));
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                store.confirm(actor,input);
                enabled.set(false);
            }));
        } finally {enabled.set(true);}
        assertEquals(0,count("failed_delivery_attempt"));
        var permitted=new AtomicBoolean(true);
        var revoked=assertThrows(SecurityException.class,()->tx.executeWithoutResult(s->{
            store.confirm(receiptProof(input,0,permitted),input);
            permitted.set(false);
        }));
        assertEquals("issuer revoked before commit",revoked.getMessage());
        assertEquals(0,count("failed_delivery_attempt"));
        Receipt receipt=issuer.execute("assignment-courier",UUID.randomUUID(),c->{
            var sourceRevision=store.initial((resource,item)->{
                issuer.requireCurrent(c,resource);
                actor.requireCurrent(resource,item);
                assertEquals(c.actor().accountId(),item.courierId());
            },first);
            assertEquals(input.expectedHistory(),sourceRevision);
            return store.confirm(new Authority() {
            boolean verified;
            public void requireCurrent(Object resource,Release actual) {
                issuer.requireCurrent(c,resource);
                actor.requireCurrent(resource,actual);
            }
            public void requireReceipt(Object resource,Release actual,UUID key) {
                requireCurrent(resource,actual);
                assertEquals(c.actor().accountId(),actual.courierId());
            }
            public void requireLineage(Object resource,Release original,Release effective,Revision previous) {
                requireCurrent(resource,effective);
                actor.requireLineage(resource,original,effective,previous);
                if (!verified) {
                    released.withCurrent(DeliveryAssignmentNativePostgresCases.releasedCourier(issuer,c),ref,
                            first.binding(),view->{
                        view.requireCurrent(resource);
                        view.requireReleased(first.binding());
                        assertEquals(held,view.snapshot());
                        return null;
                    });
                    verified=true;
                }
            }
        },withHistory(input,sourceRevision));
        });
        rejectRevokedReceipt(input);
        assertEquals(receipt,tx.execute(s->store.recover(actor,withHistory(input,store.initial(actor,first)))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->
                store.confirm(actor,refusal(first,store.initial(actor,first)))));
        assertEquals(receipt,tx.execute(s->store.recover(actor,input)));
        assertEquals(receipt,tx.execute(s->store.confirm(actor,input)));
        assertEquals(1,count("failed_delivery_attempt"));
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->store.confirm(actor,new FailureInput(
                input.originalKey(),first,input.expectedHistory(),1,Reason.UNREACHABLE,ContactOutcome.NO_ANSWER,
                SiteVerification.NOT_VERIFIED,true))));
        var one=new Expected(first,receipt.attempt(),receipt.history());
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.approveReattempt(actor,UUID.randomUUID(),one)));
        var second=releases.getLast();
        var podGate=new FailedDeliveryCompletionProbe(store,data);
        tx.executeWithoutResult(s->podGate.checkOriginalOrClosed(first,false));
        tx.executeWithoutResult(s->podGate.checkOriginalOrClosed(second,true));
        var other=new FailureInput(UUID.randomUUID(),second,history(second),1,Reason.RECIPIENT_ABSENT,
                ContactOutcome.NO_ANSWER,SiteVerification.VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT,true);
        List<Receipt> duplicate=concurrent(()->tx.execute(s->store.confirm(authority(second),other)),
                ()->tx.execute(s->store.confirm(authority(second),other)));
        assertEquals(duplicate.getFirst(),duplicate.getLast());
        assertEquals(2,count("failed_delivery_attempt"));
        var absent=new Expected(second,duplicate.getFirst().attempt(),duplicate.getFirst().history());
        var dispatcher=authority(second);
        assertThrows(SecurityException.class,()->tx.execute(s->store.initial(actor,second)));
        var approvalKey=UUID.randomUUID();
        var revokedFirst=new AtomicBoolean();
        var site=station.id();
        var applicant=dispatcher.actorId();
        var assigned=second.assignment();
        var parcel=second.binding();
        var firstAccess=firstAccess(applicant,site,second,false,revokedFirst);
        assertThrows(SecurityException.class,()->tx.execute(s->store.withCandidate(firstAccess,UUID.randomUUID(),
                parcel,assigned,approvalKey,o->fail("foreign site"))));
        assertThrows(SecurityException.class,()->tx.execute(s->store.withCandidate(firstAccess,site,
                first.binding(),assigned,approvalKey,o->fail("foreign parcel"))));
        var staleAssignment=new Revision(assigned.id(),assigned.version()+1);
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.withCandidate(
                firstAccess(applicant,site,new Release(parcel,staleAssignment,second.courierId(),
                        second.movementId(),second.custodyVersion()),false,revokedFirst),
                site,parcel,staleAssignment,approvalKey,o->fail("wrong assignment"))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.withCandidate(
                firstAccess(applicant,site,first,false,revokedFirst),site,first.binding(),first.assignment(),
                approvalKey,o->fail("refusal"))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.withRecorded(
                firstAccess(applicant,site,second,true,revokedFirst),site,parcel,assigned,approvalKey,
                o->fail("not yet approved"))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.withCandidate(firstAccess,
                site,parcel,assigned,approvalKey,o->Boolean.TRUE)));
        tx.executeWithoutResult(s->{
            store.withCandidate(firstAccess,site,parcel,assigned,approvalKey,
                    o->store.approveReattempt(dispatcher,approvalKey,o.expected()));
            var lookup=firstAccess(applicant,site,second,true,revokedFirst);
            assertThrows(IllegalStateException.class,()->store.withRecorded(lookup,site,parcel,assigned,
                    approvalKey,o->fail("uncommitted approval exposed to Dispatch")));
            s.setRollbackOnly();
        });
        assertEquals(0,count("failed_delivery_disposition"));
        assertThrows(SecurityException.class,()->tx.executeWithoutResult(s->{
            store.withCandidate(firstAccess,site,parcel,assigned,approvalKey,
                    o->store.approveReattempt(dispatcher,approvalKey,o.expected()));
            revokedFirst.set(true);
        }));
        revokedFirst.set(false);
        assertEquals(0,count("failed_delivery_disposition"));
        var firstOperation=jdbc.queryForObject("""
                SELECT release_operation_id FROM orders.failed_delivery_source WHERE parcel_id=?
                """,UUID.class,parcel.parcelId());
        var race=concurrent(()->tx.execute(s->store.withCandidate(
                firstAccess(applicant,site,second,false,revokedFirst),site,parcel,assigned,approvalKey,o->{
                    assertEquals(absent,o.expected());
                    assertEquals(firstOperation,o.releaseOperationId());
                    assertFalse(o.toString().contains(firstOperation.toString()));
                    return store.approveReattempt(dispatcher,approvalKey,o.expected());
                })),()->{
            try {
                var candidates=List.of(absent);
                tx.execute(s->store.request(stations(candidates,station,station),UUID.randomUUID(),candidates));
                throw new AssertionError("conflicting handback accepted");
            } catch (IllegalStateException rejected) {
                assertTrue(Set.of("HANDBACK_NOT_AUTHORIZED","FAILED_DELIVERY_NOT_CURRENT").contains(rejected.getMessage()));
                return Boolean.FALSE;
            }
        });
        var approval=assertInstanceOf(Revision.class,race.getFirst());
        assertEquals(Boolean.FALSE,race.getLast());
        assertEquals(approval,tx.execute(s->store.approveReattempt(dispatcher,approvalKey,absent)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.withCandidate(firstAccess,site,parcel,
                assigned,approvalKey,o->fail("v3 is not a new candidate"))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.withRecorded(
                firstAccess(applicant,site,second,true,revokedFirst),site,parcel,assigned,UUID.randomUUID(),
                o->fail("unknown key"))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.withRecorded(
                firstAccess(UUID.randomUUID(),site,second,true,revokedFirst),site,parcel,assigned,approvalKey,
                o->fail("other actor"))));
        assertEquals(absent,tx.execute(s->store.withRecorded(firstAccess(applicant,site,second,true,revokedFirst),
                site,parcel,assigned,approvalKey,FirstFailureReads.Original::expected)));
        assertEquals(0,count("handback_request"));
        assertEquals(1,count("failed_delivery_disposition"));
        var afterApproval=new Revision(absent.history().id(),approval.version());
        var expiredInput=new Expected(second,absent.attempt(),afterApproval);
        var early=assertThrows(IllegalStateException.class,()->tx.execute(s->store.requestExpired(
                stations(List.of(expiredInput),station,station),UUID.randomUUID(),expiredInput)));
        assertEquals("FAILED_DELIVERY_NOT_CURRENT",early.getMessage());
        assertEquals(0,count("handback_request"));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.confirm(dispatcher,refusal(second,afterApproval))));
        var successor=new Release(second.binding(),new Revision(UUID.randomUUID(),1),second.courierId(),
                second.movementId(),second.custodyVersion());
        var successorProof=new Authority() {
            public void requireCurrent(Object resource,Release release) {
                current(resource);
                if (!successor.equals(release)) throw new SecurityException();
            }
            public void requireLineage(Object resource,Release initial,Release effective,Revision previous) {
                requireCurrent(resource,effective);
                assertEquals(second,initial);
                assertEquals(approval,previous);
            }
            public void requireReceipt(Object resource,Release effective,UUID key) {requireCurrent(resource,effective);}
        };
        tx.executeWithoutResult(s->podGate.checkOriginalOrClosed(second,false));
        tx.executeWithoutResult(s->podGate.checkOriginalOrClosed(new Release(successor.binding(),
                new Revision(successor.assignment().id(),2),successor.courierId(),successor.movementId(),
                successor.custodyVersion()),false));
        tx.executeWithoutResult(s->podGate.verifyApproval(second,successor,afterApproval,approval));
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                podGate.verifyApproval(second,successor,afterApproval,approval);
                enabled.set(false);
            }));
        } finally { enabled.set(true); }
        var retryInput=refusal(successor,afterApproval);
        assertThrows(SecurityException.class,()->tx.execute(s->store.confirm(authority(successor),retryInput)));
        var retried=tx.execute(s->store.confirm(successorProof,retryInput));
        assertEquals(4,retried.history().version());
        tx.executeWithoutResult(s->podGate.checkOriginalOrClosed(successor,false));
        assertEquals(3,count("failed_delivery_attempt"));
        var two=new Expected(successor,retried.attempt(),retried.history());
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.approveReattempt(
                authority(successor),UUID.randomUUID(),two)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.confirm(successorProof,
                refusal(successor,two.history()))));
        var items=List.of(one,two);
        var key=UUID.randomUUID();
        var wrongStation=new Revision(UUID.randomUUID(),1);
        assertThrows(SecurityException.class,()->tx.execute(s->store.request(stations(items,wrongStation,station),key,items)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.request(stations(items,station,station),key,List.of(one,one))));
        tx.executeWithoutResult(s->{
            var pending=store.request(stations(items,station,station),key,items);
            assertThrows(IllegalStateException.class,()->store.withCandidates((r,st,c)->current(r),site,
                    pending.courierId(),Optional.empty(),1,p->fail("uncommitted candidate")));
            HandbackRequestReads.CourierLookupAccess lookup=(resource,r,st,c,k)->current(resource);
            assertThrows(IllegalStateException.class,()->store.withOriginal(lookup,pending.request(),site,
                    pending.courierId(),UUID.randomUUID(),(d,h)->fail("uncommitted request exposed to Dispatch")));
            s.setRollbackOnly();
        });
        assertEquals(0,count("handback_request"));
        assertEquals(1,count("failed_delivery_disposition"));
        var results=concurrent(()->tx.execute(s->store.request(stations(items,station,station),key,items)),
                ()->tx.execute(s->store.request(stations(items,station,station),key,List.of(two,one))));
        var request=results.getFirst();
        assertEquals(request,results.getLast());
        assertEquals(other.expectedHistory(),tx.execute(s->store.initial(dispatcher,second)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.initial(successorProof,successor)));
        assertEquals(duplicate.getFirst(),tx.execute(s->store.recover(dispatcher,
                withHistory(other,store.initial(dispatcher,second)))));
        var numberOfDecisions=count("failed_delivery_disposition");
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.withCandidate(firstAccess,site,parcel,
                assigned,approvalKey,o->fail("v5 is not a new candidate"))));
        assertEquals(absent,tx.execute(s->store.withRecorded(firstAccess(applicant,site,second,true,revokedFirst),
                site,parcel,assigned,approvalKey,o->{
                    assertEquals(firstOperation,o.releaseOperationId());
                    return o.expected();
                })));
        assertEquals(numberOfDecisions,count("failed_delivery_disposition"));
        // Response lost after commit. Original payload uses v2/v4. Dispatch must observe v3/v5.
        var restored=tx.execute(s->store.request(stations(items,station,station),key,items));
        assertEquals(request,restored);
        assertEquals(Set.of(3L,5L),restored.items().stream().map(i->i.history().version())
                .collect(java.util.stream.Collectors.toSet()));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.request(stations(items,station,station),
                key,List.of(one,one))));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.request(stations(items,station,station),
                key,List.of(one,new Expected(unknown,two.attempt(),two.history())))));
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->store.request(stations(items,station,station),
                key,List.of(one,new Expected(second,two.attempt(),two.history())))));
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->store.request(stations(items,station,station),
                key,List.of(new Expected(first,one.attempt(),new Revision(one.history().id(),3)),two))));
        assertThrows(SecurityException.class,()->tx.execute(s->store.request(stations(List.of(),station,station),key,items)));
        assertEquals(3,count("failed_delivery_disposition"));
        assertEquals(1,count("handback_request"));
        assertEquals(2,count("handback_request_item"));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.request(stations(items,station,station),UUID.randomUUID(),items)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->store.request(stations(items,station,station),key,List.of(one))));
        verifyOriginalDesignation(request);
        verifyStation(request,key);
        verifyCourierRestart(request);
        var escaped=new AtomicReference<HandbackRequestReads.View>();
        var access=new HandbackRequestReads.Access() {
            public void requireCurrent(Object resource,Revision ref) {current(resource);assertEquals(request.request(),ref);}
            public void requireDesignation(Object resource,HandbackRequestReads.Designation actual) {
                current(resource);
                assertEquals(request,actual);
            }
        };
        verifyCandidates(request,access);
        tx.executeWithoutResult(s->store.read(access,request.request(),view->{
            escaped.set(view);
            var result=assertInstanceOf(HandbackRequestReads.Current.class,view.result());
            assertEquals(2,result.evidence().size());
            var resource=TransactionSynchronizationManager.getResource(data);
            for(var member:request.items()) {
                var proof=view.requireUndelivered(resource,member);
                assertEquals(result.evidence().get(member.release().binding()),proof.current());
                if (member.release().equals(first)) {
                    assertTrue(proof.approval().isEmpty());
                    assertThrows(IllegalArgumentException.class,()->new HandbackRequestReads.Undelivered(
                            proof.current(),Optional.of(proof.current())));
                } else {
                    assertEquals(successor,member.release());
                    var initial=proof.approval().orElseThrow();
                    assertEquals(second,initial.failure().release());
                    assertEquals(absent.attempt(),initial.failure().attempt());
                    assertEquals(approval,assertInstanceOf(Decision.class,initial.failure().disposition()).reference());
                    assertEquals(afterApproval,initial.failure().source().history());
                    assertEquals(2,proof.current().failure().confirmedAttempts());
                    assertThrows(IllegalArgumentException.class,()->new HandbackRequestReads.Undelivered(
                            proof.current(),Optional.empty()));
                }
                var stale=new HandbackRequestReads.Item(member.release(),member.attempt(),
                        new Revision(member.history().id(),member.history().version()-1));
                assertThrows(IllegalStateException.class,()->view.requireUndelivered(resource,stale));
                var actual=member.release();
                var wrong=new Release(actual.binding(),actual.assignment(),actual.courierId(),UUID.randomUUID(),
                        actual.custodyVersion());
                assertThrows(IllegalStateException.class,()->view.requireUndelivered(resource,
                        new HandbackRequestReads.Item(wrong,member.attempt(),member.history())));
                assertThrows(IllegalStateException.class,()->view.requireUndelivered(new Object(),member));
            }
            return result;
        }));
        assertThrows(IllegalStateException.class,()->escaped.get().result());
        assertThrows(IllegalStateException.class,()->escaped.get().requireUndelivered(null,request.items().getFirst()));
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                store.read(access,request.request(),view->view.requireUndelivered(
                        TransactionSynchronizationManager.getResource(data),request.items().getFirst()));
                enabled.set(false);
            }));
        } finally {enabled.set(true);}
        CourierCompletionWriterPostgresCases.requireFailedAssignmentCannotReserve(source,issuer,released,ref,first.binding(),store);
        ReturnActionPostgresCases.verifySelection(fixture.database(),source,request);
        var upgrade=org.flywaydb.core.Flyway.configure().configuration(fixture.database().flyway("latest").getConfiguration())
                .locations("classpath:db/migration","classpath:failed-delivery-migration","classpath:return-action-migration",
                        "classpath:return-decision-migration","classpath:expired-successor-migration").load();
        assertEquals(1,upgrade.migrate().migrationsExecuted);
        upgrade.validate();
        assertEquals(2,jdbc.queryForObject("""
                SELECT count(*) FROM orders.handback_request_item WHERE legacy_request_id=request_id
                  AND expired_approval_id IS NULL AND successor_assignment_id IS NULL
                """,Integer.class));
        // The first failure already has a real second attempt and a handback. A new
        // request must fail on the successor proof itself, not just parcel uniqueness.
        var replacement=successor.assignment().id();
        rejectExpiredItem(absent,station,null,replacement,"expired_successor_pair");
        rejectExpiredItem(absent,station,approval.id(),null,"EXPIRED_SUCCESSOR_NOT_VERIFIED");
        rejectExpiredItem(absent,station,approval.id(),replacement,"EXPIRED_SUCCESSOR_NOT_VERIFIED");
        verifyOriginalDesignation(request);
        assertEquals(0,count("delivery_pod_reservation"));
        assertEquals(0,count("delivery_attempt"));
        assertEquals(0,count("delivery_pod_evidence"));
        assertEquals("2",StationReleaseNativePostgresCases.scalar(fixture,
                "SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER' AND current_movement_id='"
                +held.movementId()+"'"));
    }

    private void rejectExpiredItem(Expected first,Revision station,UUID approval,UUID successor,String reason) {
        var request=UUID.randomUUID();
        var release=first.release();
        var binding=release.binding();
        var rejected=assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                ()->tx.executeWithoutResult(status->{
                    assertEquals(1,jdbc.update("""
                            INSERT INTO orders.handback_request(id,revision,original_key,shipment_id,courier_id,
                                station_id,station_version,item_count) VALUES (?,1,?,?,?,?,?,1)
                            """,request,UUID.randomUUID(),binding.shipmentId(),release.courierId(),
                            station.id(),station.version()));
                    jdbc.update("""
                            INSERT INTO orders.handback_request_item(request_id,shipment_id,courier_id,parcel_id,
                                attempt_id,source_id,expired_approval_id,successor_assignment_id)
                            VALUES (?,?,?,?,?,?,?,?)
                            """,request,binding.shipmentId(),release.courierId(),binding.parcelId(),
                            first.attempt().id(),first.history().id(),approval,successor);
                    fail("invalid successor accepted");
                }));
        var cause=assertInstanceOf(java.sql.SQLException.class,rejected.getMostSpecificCause());
        assertEquals("23514",cause.getSQLState());
        assertTrue(cause.getMessage().contains(reason));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.handback_request WHERE id=?",
                Integer.class,request));
    }

    private void verifyOriginalDesignation(HandbackRequestReads.Designation expected) {
        var key=UUID.randomUUID();
        HandbackRequestReads.History history=store;
        HandbackRequestReads.ReceiptAccess issued=(resource,operation,designation)->{
            current(resource);
            if (!key.equals(operation) || !expected.equals(designation)) throw new SecurityException();
        };
        var stored=tx.execute(s->history.original(issued,key,expected));
        assertEquals(expected,stored);
        assertNotSame(expected,stored);
        assertThrows(IllegalStateException.class,()->history.original(issued,key,expected));
        assertThrows(SecurityException.class,()->tx.execute(s->history.original(issued,UUID.randomUUID(),expected)));
        var calls=new AtomicInteger();
        assertThrows(SecurityException.class,()->tx.execute(s->history.original((resource,operation,designation)->{
            issued.requireRecorded(resource,operation,designation);
            if (calls.incrementAndGet()==3) throw new SecurityException();
        },key,expected)));
        // Even a permissive test issuer cannot substitute other V93 facts for this receipt.
        HandbackRequestReads.ReceiptAccess scoped=(resource,operation,designation)->current(resource);
        var ref=expected.request();
        var station=expected.station();
        var shipment=expected.shipmentId();
        var courier=expected.courierId();
        var items=expected.items();
        var changed=new ArrayList<>(items);
        var item=items.getFirst();
        changed.set(0,new HandbackRequestReads.Item(item.release(),item.attempt(),
                new Revision(item.history().id(),item.history().version()-1)));
        for (var wrong:List.of(
                new HandbackRequestReads.Designation(new Revision(ref.id(),2),station,shipment,courier,items),
                new HandbackRequestReads.Designation(new Revision(UUID.randomUUID(),1),station,shipment,courier,items),
                new HandbackRequestReads.Designation(ref,new Revision(station.id(),station.version()+1),shipment,courier,items),
                new HandbackRequestReads.Designation(ref,new Revision(UUID.randomUUID(),1),shipment,courier,items),
                new HandbackRequestReads.Designation(ref,station,shipment,courier,List.of(item)),
                new HandbackRequestReads.Designation(ref,station,shipment,courier,changed)))
            assertThrows(IllegalStateException.class,()->tx.execute(s->history.original(scoped,key,wrong)));
        try {
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
                history.original(issued,key,expected);
                enabled.set(false);
            }));
        } finally { enabled.set(true); }
        assertEquals(expected,tx.execute(s->history.original(issued,key,expected)));
        assertEquals(1,count("handback_request"));
        assertEquals(2,count("handback_request_item"));
        assertEquals(3,count("failed_delivery_disposition"));
    }

    private static <T> List<T> concurrent(Callable<T> first,Callable<T> second) throws Exception {
        try(var workers=Executors.newFixedThreadPool(2)) {
            var gate=new CyclicBarrier(2);
            var a=workers.submit(()->{gate.await(5,TimeUnit.SECONDS);return first.call();});
            var b=workers.submit(()->{gate.await(5,TimeUnit.SECONDS);return second.call();});
            return List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));
        }
    }
}

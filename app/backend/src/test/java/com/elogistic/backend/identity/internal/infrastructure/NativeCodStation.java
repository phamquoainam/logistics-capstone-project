package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage;
import com.elogistic.backend.identity.internal.infrastructure.CurrentLegCommandPostgresCases.ReadyForAssignment;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease.*;
import com.elogistic.backend.dispatch.api.LinehaulReceiving;
import com.elogistic.backend.dispatch.api.LinehaulReceiving.ReceivingReceipt;
import com.elogistic.backend.workflow.internal.LinehaulReceivingWorkflow;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import com.elogistic.backend.orders.internal.infrastructure.PilotLabelRenderer;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated E only. The resolved labels are preconditions for the UI, never write authority. */
final class NativeCodStation {
    record Row(UUID parcelId, UUID shipmentId, String barcode, long custodyVersion) {
        @Override public String toString() { return "Row[redacted]"; }
    }
    record Snapshot(UUID siteId,String siteCode,long stationVersion,UUID shipmentId,List<Row> labels) {
        Snapshot { labels=List.copyOf(labels); }
        @Override public String toString() { return "Snapshot[redacted]"; }
    }

    interface FinalObserver extends CourierNativeHttpsHost.LoadConsumer {
        CourierNativeHttpsHost.LoadReceipts scanVerifiedLoad(CourierNativeHttpsHost host,
                UUID tripId, Load current, List<Label> orderedLabels) throws Exception;

        @Override default CourierNativeHttpsHost.LoadReceipts scanAndConfirmLoad(CourierNativeHttpsHost host) {
            throw new IllegalStateException("E_FINAL_RECEIVING_REQUIRED");
        }
    }

    // The load observer ends at Station release. It cannot enter the collection callback.
    static final class LoadOnly implements CourierNativeHttpsHost.LoadConsumer {
        final NativeCodStation station;
        final UUID courier;
        final Reference reference;
        private final FinalObserver observer;
        private Load verified;
        private final NativeCodCohortProof.CollectionDevice collection;
        private boolean started, advanced, completing;
        private CourierNativeHttpsHost.LoadReceipts observed;
        private ReleasedCompletionCohortConsumer.ReleaseStep pending;

        void release(CourierNativeHttpsHost.LoadReceipts receipts) throws Exception {
            require(observed!=null && observed.equals(receipts) && pending!=null && !completing);
            observed=null;
            completing=true;
            pending.complete(Objects.requireNonNull(receipts));
            requireReleased();
            pending=null;
        }
        private Workspace releasedLoad;

        void released(Workspace recovered, Completed expected) {
            require(started && completing && releasedLoad==null);
            checkWorkspace(recovered,true);
            require(recovered.completed().equals(expected));
            releasedLoad=recovered;
        }
        void requireReleased() { require(started && releasedLoad!=null); }

        void requireOriginal(NativeCodCohortProof.Original obligation) {
            require(station.original.equals(obligation));
        }

        NativeCodCohortProof.CollectionDevice transfer(Workspace fresh,
                                                      boolean packaged, String scanner) {
            requireReleased();
            require(!advanced);
            checkWorkspace(fresh,true);
            require(releasedLoad.load().equals(fresh.load()) && releasedLoad.completed().equals(fresh.completed()));
            NativeCodCohortProof.requireDevice(collection,pending,packaged,scanner);
            advanced=true;
            return collection;
        }

        LoadOnly(NativeCodStation station, UUID courier, Reference reference, CourierNativeHttpsHost.LoadConsumer observer,
                 NativeCodCohortProof.CollectionDevice collection) {
            this.station=Objects.requireNonNull(station);
            this.courier=Objects.requireNonNull(courier);
            this.reference=Objects.requireNonNull(reference);
            require(observer instanceof FinalObserver);
            this.observer=(FinalObserver)observer;
            this.collection=Objects.requireNonNull(collection);
            require(!(collection instanceof CourierNativeHttpsHost.LoadConsumer));
            require(!courier.equals(station.staff) && !(observer instanceof LoadOnly)
                    && !(observer instanceof CourierNativeHttpsHost.RevocationConsumer)
                    && !(observer instanceof NativeCodCohortProof.Device));
        }

        void preflight(DataSource db, Reference ref, List<Label> pair,
                       ReleasedCompletionCohortConsumer.ReleaseStep step, boolean packaged, String scanner) {
            require(verified!=null && pending==null && !started && packaged && scanner!=null && !scanner.isBlank()
                    && step!=null && !(step instanceof NativeDeliveryRevocation)
                    && db==station.source && reference.equals(ref) && station.labels.equals(pair));
            pending=step;
        }
        void checkWorkspace(Workspace workspace, boolean after) {
            checkWorkspace(workspace,reference,station.site,courier,station.labels,after);
            if (!after) require(workspace.scans().parcelIds().isEmpty());
            checkReceivingBindings(workspace.load(),station.receipt,station.labels);
        }
        void checkBeforeDevice(Workspace driver,Workspace ops) {
            require(verified==null && !started);
            checkWorkspace(driver,false);
            require(ops.side()==Side.OPS && ops.load().equals(driver.load()) && ops.scans().parcelIds().isEmpty()
                    && !ops.courierConfirmed() && !ops.opsConfirmed() && ops.completed()==null && !ops.canConfirm());
            verified=driver.load();
        }
        static void checkWorkspace(Workspace w, Reference ref, UUID site, UUID courier,
                                   List<Label> labels, boolean after) {
            require(w.side()==Side.COURIER && ref.equals(w.load().reference())
                    && site.equals(w.load().siteId()) && courier.equals(w.load().courierId())
                    && w.opsConfirmed()==after && w.courierConfirmed()==after
                    && (w.completed()!=null)==after && !w.canConfirm());
            var shipment=NativeCodCohortProof.shipment(labels);
            NativeCodCohortProof.requirePair(labels,w.load().bindings().stream().map(b->b.parcelId()).toList());
            require(w.load().bindings().stream().allMatch(b->shipment.equals(b.shipmentId())));
        }
        @Override public CourierNativeHttpsHost.LoadReceipts scanAndConfirmLoad(CourierNativeHttpsHost host) throws Exception {
            require(pending!=null && !started && reference.equals(host.reference()) && station.labels.equals(host.labels()));
            started=true;
            var receipts=Objects.requireNonNull(observer.scanVerifiedLoad(host,station.trip,verified,station.labels));
            host.requireCurrent();
            observed=receipts;
            return receipts;
        }
        @Override public void accept(CourierNativeHttpsHost host) {
            throw new IllegalStateException("COD_SEPARATE_COLLECTION_REQUIRED");
        }
    }

    // Only this isolated issuer and its three original final receiving proofs can expand the page.
    static final class Batch {
        private final FreshCodReviewCoverage coverage;
        private final List<ReadyForAssignment> ready;
        private final Set<UUID> released=new HashSet<>();
        Batch(FreshCodReviewCoverage coverage,List<ReadyForAssignment> ready) {
            this.coverage=Objects.requireNonNull(coverage);
            this.ready=List.copyOf(ready);
            require(this.ready.size()==3 && this.ready.stream().map(ReadyForAssignment::trip).distinct().count()==3
                    && this.ready.stream().map(ReadyForAssignment::confirmKey).distinct().count()==3);
        }
        void requireReceipt(UUID trip,UUID key) {
            require(ready.stream().anyMatch(r->trip.equals(r.trip()) && key.equals(r.confirmKey())));
        }
        synchronized List<Row> held(NativeCodCohortProof.Original original,UUID trip,UUID courier,boolean release) {
            var originals=coverage.originalBatch();
            require(original.obligation().equals(originals.get(original.shipment()))
                    && !released.contains(original.shipment()) && (release || released.isEmpty()));
            var unseen=new HashSet<>(originals.keySet());
            var parcels=new HashSet<UUID>();
            var rows=new ArrayList<Row>();
            for(var proof:ready) {
                var items=proof.create().items();
                require(courier.equals(proof.create().courierId()) && items.size()==2);
                UUID shipment=items.getFirst().binding().shipmentId();
                require(unseen.remove(shipment) && trip.equals(proof.trip())==shipment.equals(original.shipment()));
                for(var item:items) {
                    UUID id=item.binding().parcelId();
                    require(parcels.add(id) && shipment.equals(item.binding().shipmentId()));
                    if(!released.contains(shipment))
                        rows.add(new Row(id,shipment,PilotLabelRenderer.barcode(id),item.custodyVersion()));
                }
            }
            require(unseen.isEmpty());
            return List.copyOf(rows);
        }
        private synchronized void released(UUID shipment) { released.add(shipment); }
    }

    private final DataSource source;
    private final JdbcOperationalStaffAdmission admission;
    private final DestinationDeliveryFacts physical;
    private final UUID staff, site, trip;
    private final ReceivingReceipt receipt;
    private final List<Label> labels;
    private final NativeCodCohortProof.Original original;
    private final Batch batch;

    NativeCodStation(DataSource source, JdbcOperationalStaffAdmission admission, DestinationDeliveryFacts physical,
                     UUID staff, UUID site, UUID trip, ReceivingReceipt receipt, List<Label> labels,
                     NativeCodCohortProof.Original original) {
        this(source,admission,physical,staff,site,trip,receipt,labels,original,null);
    }
    NativeCodStation(DataSource source, JdbcOperationalStaffAdmission admission, DestinationDeliveryFacts physical,
                     UUID staff, UUID site, UUID trip, ReceivingReceipt receipt, List<Label> labels,
                     NativeCodCohortProof.Original original,Batch batch) {
        this.batch=batch;
        this.source=Objects.requireNonNull(source);
        this.admission=Objects.requireNonNull(admission);
        this.physical=Objects.requireNonNull(physical);
        this.staff=Objects.requireNonNull(staff);
        this.site=Objects.requireNonNull(site);
        this.trip=Objects.requireNonNull(trip);
        this.receipt=Objects.requireNonNull(receipt);
        this.labels=List.copyOf(labels);
        this.original=Objects.requireNonNull(original);
        require(original.shipment().equals(NativeCodCohortProof.shipment(labels)));
    }

    NativeCodStation afterReleaseGrant(JdbcOperationalStaffAdmission current) {
        require(batch!=null);
        return new NativeCodStation(source,current,physical,staff,site,trip,receipt,labels,original,batch);
    }

    Instant bound(Instant until) { return NativeCodCohortProof.deadline(until,original); }

    // Normal final leg only. The original command proves the receipt, not current custody.
    // Both issued reads recheck their own source on this same Ops transaction at commit.
    static ReceivingReceipt recoverFinal(LinehaulReceivingWorkflow flow,JdbcOperationalStaffAdmission ops,
            UUID staff,UUID site,UUID trip,UUID confirmationKey,List<Label> labels) {
        var shipment=NativeCodCohortProof.shipment(labels);
        return ops.execute("scoped-issued-ops",UUID.randomUUID(),ctx->{
            require(staff.equals(ctx.actor().accountId()));
            var recovered=flow.receivingRecover(ctx,site,confirmationKey);
            var proof=recovered.receipt();
            require(proof.replayed() && confirmationKey.equals(proof.operationId()) && trip.equals(proof.targetId())
                    && "RECEIVING_CONFIRM".equals(proof.operation()) && "COMMITTED".equals(proof.outcome()));
            var recorded=recovered.workspace();
            var current=flow.receivingDetail(ctx,site,trip);
            require(site.equals(current.destinationSiteId()) && site.equals(recorded.destinationSiteId())
                    && trip.equals(current.trip().id()) && "RECEIVED".equals(current.trip().state())
                    && current.trip().version()==proof.committedVersion() && current.trip().equals(recorded.trip())
                    && current.arrival().equals(recorded.arrival()) && !current.canConfirm()
                    && current.reconciliation().remainingParcelIds().isEmpty()
                    && current.reconciliation().discrepancies().isEmpty()
                    && current.receivingReceipts().size()==1
                    && current.receivingReceipts().equals(recorded.receivingReceipts()));
            NativeCodCohortProof.requirePair(labels,current.destinationHeldParcelIds());
            NativeCodCohortProof.requirePair(labels,current.trip().items().stream().map(i->i.parcelId()).toList());
            for(var item:current.trip().items()) {
                require(shipment.equals(item.shipmentId()) && labels.stream().anyMatch(label->
                        label.parcelId().equals(item.parcelId()) && label.barcode().equals(item.barcode())));
            }
            var receipt=current.receivingReceipts().getFirst();
            require(receipt.tripVersion()==proof.committedVersion() && receipt.arrivalId().equals(current.arrival().id())
                    && receipt.items().stream().allMatch(i->shipment.equals(i.shipmentId())));
            NativeCodCohortProof.requirePair(labels,receipt.items().stream().map(i->i.parcelId()).toList());
            return receipt;
        });
    }

    // Rebuild only from the original receiving receipt. Never create when recovery misses.
    static DeliveryAssignments.Create originalCreate(ReceivingReceipt receipt,List<Label> labels,UUID courier) {
        NativeCodCohortProof.requirePair(labels,receipt.items().stream().map(i->i.parcelId()).toList());
        var shipment=NativeCodCohortProof.shipment(labels);
        return new DeliveryAssignments.Create(courier,receipt.items().stream().map(i->{
            require(shipment.equals(i.shipmentId()) && i.previousCustodyVersion()>0
                    && i.currentCustodyVersion()-1==i.previousCustodyVersion());
            return new DeliveryAssignments.Item(new Binding(i.parcelId(),shipment),i.currentCustodyVersion());
        }).toList());
    }

    static DeliveryAssignments.Assignment recoverAssignment(DeliveryAssignments.Pending pending,
            LinehaulOnwardFinalPostgresCases.BrowserReceipt web,UUID site,DeliveryAssignments.Create expected) {
        var result=pending.replay().orElseThrow(()->new IllegalStateException("E_ORIGINAL_ASSIGNMENT_REQUIRED"));
        var proof=result.receipt();
        var assignment=result.assignment();
        require(web.movementId()==null && web.assignmentId().equals(proof.assignmentId())
                && web.operationKey().equals(proof.operationKey()) && proof.replayed()
                && proof.operation()==DeliveryAssignments.Operation.CREATE && proof.committedVersion()==1
                && web.assignmentId().equals(assignment.id()) && assignment.version()==1
                && assignment.state()==DeliveryAssignments.State.ASSIGNED && site.equals(assignment.siteId())
                && expected.courierId().equals(assignment.courierId())
                && Set.copyOf(expected.items()).equals(Set.copyOf(assignment.items())));
        return assignment;
    }

    void requirePending(Workspace ops,Workspace driver,Reference ref,UUID station,UUID courier,
                        CourierNativeHttpsHost.LoadReceipts keys, StationReleaseWorkflowPostgresCases.Recover recover) {
        require(site.equals(station) && !staff.equals(courier));
        checkLoad(ops,driver,ref,site,courier,receipt,labels);
        require(ops.load().equals(StationReleaseWorkflowPostgresCases.recoverDeviceLoad(labels,ref,keys,recover)));
    }

    static void checkLoad(Workspace ops,Workspace driver,Reference ref,UUID station,UUID courier,
                          ReceivingReceipt receipt,List<Label> labels) {
        var load=ops.load();
        require(ops.side()==Side.OPS && driver.side()==Side.COURIER && load.equals(driver.load())
                && station.equals(load.siteId()) && courier.equals(load.courierId()) && ref.equals(load.reference())
                && ops.courierConfirmed() && driver.courierConfirmed() && !ops.opsConfirmed() && !driver.opsConfirmed()
                && ops.completed()==null && driver.completed()==null && !ops.canConfirm() && !driver.canConfirm()
                && ops.scans().parcelIds().isEmpty());
        checkReceivingBindings(load,receipt,labels);
    }

    private static void checkReceivingBindings(Load load,ReceivingReceipt receipt,List<Label> labels) {
        NativeCodCohortProof.requirePair(labels,load.bindings().stream().map(b->b.parcelId()).toList());
        NativeCodCohortProof.requirePair(labels,receipt.items().stream().map(x->x.parcelId()).toList());
        var shipment=NativeCodCohortProof.shipment(labels);
        for (var item:load.items()) {
            require(shipment.equals(item.binding().shipmentId()) && receipt.items().stream().anyMatch(row->
                row.parcelId().equals(item.binding().parcelId()) && shipment.equals(row.shipmentId())
                && row.currentCustodyVersion()==item.custodyVersion()));
        }
    }

    void verifyRelease(AdminOnboardingPostgresFixture fixture,Load originalLoad,UUID movement,
                       Workspace recovered,Workspace ops,Workspace driver) throws Exception {
        require(recovered.side()==Side.OPS && ops.side()==Side.OPS && driver.side()==Side.COURIER
                && !receipt.movementId().equals(movement) && ops.completed()!=null
                && movement.equals(ops.completed().movementId()));
        for (var w:List.of(recovered,ops,driver))
            require(originalLoad.equals(w.load()) && ops.completed().equals(w.completed())
                    && w.courierConfirmed() && w.opsConfirmed() && !w.canConfirm());
        NativeCodCohortProof.requirePair(labels,recovered.scans().parcelIds());
        NativeCodCohortProof.requireReleased(driver,originalLoad.reference(),labels,original);
        // Isolated fixture observer only. No mutation, no new privilege for the application.
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()) {
            c.setReadOnly(true);
            c.setAutoCommit(false);
            s.execute("SET LOCAL ROLE "+fixture.database().owner());
            try(var q=c.prepareStatement("""
                    SELECT i.parcel_id,i.shipment_id,i.previous_version,i.current_version,
                           h.current_holder_kind,h.current_courier_id,h.current_site_code,h.current_movement_id,h.custody_version
                    FROM dispatch.custody_movement_item i
                    LEFT JOIN dispatch.pilot_custody h ON h.parcel_id=i.parcel_id AND h.shipment_id=i.shipment_id
                    WHERE i.movement_id=?
                    """)) {
                q.setObject(1,movement);
                var pending=new HashSet<>(originalLoad.items());
                try(var r=q.executeQuery()) {
                    while(r.next()) {
                        var parcel=r.getObject(1,UUID.class);
                        var shipment=r.getObject(2,UUID.class);
                        long previous=r.getLong(3);
                        require(pending.removeIf(i->i.binding().parcelId().equals(parcel)
                                && i.binding().shipmentId().equals(shipment) && i.custodyVersion()==previous));
                        require(r.getLong(4)==Math.addExact(previous,1) && "COURIER".equals(r.getString(5))
                                && originalLoad.courierId().equals(r.getObject(6,UUID.class)) && r.getString(7)==null
                                && movement.equals(r.getObject(8,UUID.class)) && r.getLong(9)==r.getLong(4));
                    }
                }
                require(pending.isEmpty());
            } finally { c.rollback(); }
        }
        if(batch!=null)batch.released(original.shipment());
    }
    void configure(Map<String,Object> settings) {
        NativeCodCohortProof.configureStation(source,labels,original,settings);
    }
    void supply(UUID requestedSite,String expectedCode,Map<String,Object> input) {
        require(site.equals(requestedSite) && !TransactionSynchronizationManager.isActualTransactionActive());
        require(original.equals(NativeCodCohortProof.readOriginal(source,original.shipment())));
        var snapshot=admission.execute("scoped-issued-ops",UUID.randomUUID(),ctx -> {
            require(staff.equals(ctx.actor().accountId()));
            return physical.list(DestinationDeliveryPhysicalPostgresCases.access(admission,ctx),site,null,null,25,view -> {
                boolean release=Boolean.TRUE.equals(input.get("codRelease"));
                var held=batch==null?null:batch.held(original,trip,(UUID)input.get("courier"),release);
                var result=match(view.page(),site,expectedCode,trip,receipt,labels,held);
                for (var row:held==null?result.labels():held) view.requireHeld(row.parcelId(),row.shipmentId());
                if(held!=null && !release)input.put("batchHeld",held);
                return result;
            });
        });
        require(!TransactionSynchronizationManager.isActualTransactionActive());
        require(!staff.equals(input.get("courier")));
        input.put("opsAccountId",staff);
        input.put("stationVersion",snapshot.stationVersion());
        input.put("shipmentId",snapshot.shipmentId());
        input.put("labels",snapshot.labels());
    }

    static Snapshot match(DestinationDeliveryFacts.Page page, UUID site, String code, UUID trip,
                          ReceivingReceipt receipt, List<Label> labels) {
        return match(page,site,code,trip,receipt,labels,null);
    }
    static Snapshot match(DestinationDeliveryFacts.Page page, UUID site, String code, UUID trip,
                          ReceivingReceipt receipt, List<Label> labels,List<Row> expected) {
        var shipment=NativeCodCohortProof.shipment(labels);
        int count=expected==null?2:expected.size();
        require(DestinationDeliveryFacts.SCHEMA.equals(page.schemaVersion()) && page.matchesWindow(null,null,25)
                && page.total()==count && page.items().size()==count && page.nextAfter()==null && site.equals(page.site().id())
                && code.equals(page.site().code()) && "STATION".equals(page.site().type()) && page.site().version()>0);
        if(expected!=null) {
            var actual=page.items().stream().map(i->new Row(i.parcelId(),i.shipmentId(),
                    PilotLabelRenderer.barcode(i.parcelId()),i.custodyVersion())).toList();
            require(Set.copyOf(expected).size()==count && Set.copyOf(expected).equals(Set.copyOf(actual)));
        }
        NativeCodCohortProof.requirePair(labels,page.items().stream().filter(i->shipment.equals(i.shipmentId()))
                .map(DestinationDeliveryFacts.Held::parcelId).toList());
        NativeCodCohortProof.requirePair(labels,receipt.items().stream().map(i->i.parcelId()).toList());
        List<Row> rows=new ArrayList<>();
        for (var label:labels) {
            var held=page.items().stream().filter(i->i.parcelId().equals(label.parcelId())).findFirst().orElseThrow();
            var accepted=receipt.items().stream().filter(i->i.parcelId().equals(label.parcelId())).findFirst().orElseThrow();
            var r=held.receiving();
            require(r!=null && r.route()!=null && held.discrepancies().isEmpty() && held.completedLegs()>0
                    && held.physicalRevision()!=null && held.physicalRevision().matches("[0-9a-f]{64}")
                    && accepted.previousCustodyVersion()>0 && receipt.tripVersion()>0
                    && held.custodyVersion()%2==1 && held.completedLegs()==(held.custodyVersion()-1)/2
                    && shipment.equals(held.shipmentId()) && shipment.equals(accepted.shipmentId())
                    && accepted.currentCustodyVersion()==held.custodyVersion()
                    && accepted.previousCustodyVersion()==held.custodyVersion()-1
                    && PilotLabelRenderer.barcode(held.parcelId()).equals(label.barcode())
                    && receipt.id().equals(r.receiptId()) && receipt.movementId().equals(r.movementId())
                    && r.movementId().equals(held.currentMovementId()) && trip.equals(r.tripId())
                    && receipt.arrivalId().equals(r.arrivalId()) && receipt.tripVersion()==r.tripVersion()
                    && receipt.confirmedAt().equals(r.confirmedAt()) && site.equals(r.route().destinationSiteId())
                    && code.equals(r.route().destinationCode()) && page.site().version()==r.route().destinationSiteVersion());
            rows.add(new Row(label.parcelId(),shipment,label.barcode(),held.custodyVersion()));
        }
        return new Snapshot(site,code,page.site().version(),shipment,rows);
    }
    private static void require(boolean value) {
        if (!value) throw new IllegalStateException("E_CURRENT_RECEIVING_PAIR_REQUIRED");
    }
}

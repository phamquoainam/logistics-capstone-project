package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** Actual Station-to-current-Courier release. Assignment or one confirmation
 * alone never changes custody. This capability does not authorize Delivery/POD. */
public interface StationDeliveryRelease {
    interface OpsAccess extends DeliveryAssignments.OpsAccess {}
    interface CourierAccess extends DeliveryAssignments.CourierAccess {}
    enum Side { OPS, COURIER }
    enum Operation { SCAN, CONFIRM }
    enum Code { VALIDATION_FAILED, SESSION_INVALID, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND,
        PRECONDITION_STALE, STATE_CONFLICT, IDEMPOTENCY_CONFLICT, RELEASE_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(code.name()); this.code=Objects.requireNonNull(code); }
        public Code code() { return code; }
    }
    record Reference(UUID assignmentId,long assignmentVersion) {
        public Reference { id(assignmentId);version(assignmentVersion); }
    }
    record Load(Reference reference,UUID siteId,UUID courierId,List<DeliveryAssignments.Item> items) {
        public Load {
            Objects.requireNonNull(reference);id(siteId);id(courierId);items=List.copyOf(items);
            if(items.isEmpty())throw invalid();
            var seen=new HashSet<UUID>();
            for(var item:items)if(!seen.add(item.binding().parcelId()))throw invalid();
        }
        public List<StationParcelReads.Binding> bindings() { return items.stream().map(DeliveryAssignments.Item::binding).toList(); }
    }
    record Scan(StationParcelReads.Binding binding,String barcode) {
        public Scan {
            Objects.requireNonNull(binding);id(binding.parcelId());id(binding.shipmentId());
            if(barcode==null || !barcode.matches("AP-P-[0-9a-f]{32}"))throw invalid();
        }
    }
    /** User manual attestation, never an invented sensor observation. */
    record Command(Reference reference,Operation operation,Scan scan,Boolean loadChecked) {
        public Command {
            Objects.requireNonNull(reference);Objects.requireNonNull(operation);
            if(operation==Operation.SCAN ? scan==null || loadChecked!=null : scan!=null || !Boolean.TRUE.equals(loadChecked))throw invalid();
        }
    }
    record Progress(List<UUID> parcelIds) {
        public Progress {
            parcelIds=List.copyOf(parcelIds);var seen=new HashSet<UUID>();
            for(var parcel:parcelIds) { id(parcel);if(!seen.add(parcel))throw invalid(); }
        }
    }
    record Completed(UUID movementId,Instant confirmedAt) {
        public Completed { id(movementId);Objects.requireNonNull(confirmedAt); }
    }
    record Workspace(Load load,Side side,Progress scans,boolean courierConfirmed,boolean opsConfirmed,
                     Completed completed,boolean canConfirm) {
        public Workspace {
            Objects.requireNonNull(load);Objects.requireNonNull(side);Objects.requireNonNull(scans);
            var members=new HashSet<>(load.bindings().stream().map(StationParcelReads.Binding::parcelId).toList());
            if(!members.containsAll(scans.parcelIds()) || opsConfirmed && !courierConfirmed
                || (completed!=null)!=opsConfirmed || completed!=null && canConfirm
                || canConfirm && (scans.parcelIds().size()!=members.size() || side==Side.OPS && !courierConfirmed))throw invalid();
        }
    }
    record Receipt(UUID operationId,UUID assignmentId,Operation operation,long assignmentVersion,boolean replayed) {
        public Receipt { id(operationId);id(assignmentId);Objects.requireNonNull(operation);version(assignmentVersion); }
    }
    record Result(Workspace workspace,Receipt receipt) {
        public Result {
            Objects.requireNonNull(workspace);Objects.requireNonNull(receipt);
            var ref=workspace.load().reference();
            if(!ref.assignmentId().equals(receipt.assignmentId()) || ref.assignmentVersion()!=receipt.assignmentVersion())throw invalid();
        }
    }
    /** Read proof expires at callback exit; completed receipt never proves current possession. */
    interface View {
        Workspace workspace();
        void requireCurrent(Object originalPhysicalTransactionResource);
    }
    /** Write-owned resource proof. Private commit checks retain expected NEW custody,
     * rather than retaining an old current-held View across the intentional move. */
    interface Pending extends StationParcelReads.Access {
        Optional<Result> replay();
        Load load();
        void stabilize();
        /** Metadata issued by this pending writer before mutation; not a retained
         * current-held read capability. Owning checks validate expected new state. */
        DestinationDeliveryFacts.Page physicalPage(StationParcelReads.Binding binding);
        Result commit(Validation validation);
    }
    /** Issued by the workflow after owning original Orders/terminal/assignment checks. */
    interface Validation {
        void requireCurrent(Object originalPhysicalTransactionResource);
        void requireItem(DeliveryAssignments.Item item);
    }
    <T>T opsDetail(OpsAccess access,UUID siteId,UUID assignmentId,Function<View,T> work);
    <T>T courierDetail(CourierAccess access,UUID assignmentId,Function<View,T> work);
    <T>T opsCommand(OpsAccess access,UUID siteId,UUID originalKey,Command command,Function<Pending,T> work);
    <T>T courierCommand(CourierAccess access,UUID originalKey,Command command,Function<Pending,T> work);
    <T>T opsRecover(OpsAccess access,UUID siteId,UUID originalKey,Command command,Function<View,T> work);
    <T>T courierRecover(CourierAccess access,UUID originalKey,Command command,Function<View,T> work);

    private static void id(UUID value) { if(value==null || value.equals(new UUID(0,0)))throw invalid(); }
    private static void version(long value) { if(value<1 || value>9007199254740991L)throw invalid(); }
    private static Failure invalid() { return new Failure(Code.VALIDATION_FAILED); }
}

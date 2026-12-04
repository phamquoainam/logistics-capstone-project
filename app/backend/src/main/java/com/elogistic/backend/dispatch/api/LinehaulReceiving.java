package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** Exact destination Ops receiving. Only confirmed valid scanned items change
 * current holder; missing/damaged/extra observations are never accepted by guess. */
public interface LinehaulReceiving {
    /** Native Ops identity only. The destination does not hold incoming Parcels
     * yet; Dispatch issues expected/current-held proofs in the live View. */
    interface Access extends LinehaulHandover.OpsAccess {}
    enum Operation { SCAN, RECONCILE, CONFIRM }
    enum ScanKind { SEAL, PARCEL }
    enum Classification { MATCHED, SEAL_MISMATCH, EXTRA, ALREADY_RECEIVED }
    enum DiscrepancyKind { MISSING, EXTRA, SEAL_MISMATCH, DAMAGED }
    record Scan(ScanKind kind,String value) {}
    /** Internal only; HTTP derives version from If-Match, actor/site from admission. */
    record Command(UUID tripId,long expectedVersion,Scan scan,List<UUID> scanIds,List<UUID> damagedParcelIds) {
        public Command { if(scanIds!=null)scanIds=List.copyOf(scanIds);if(damagedParcelIds!=null)damagedParcelIds=List.copyOf(damagedParcelIds); }
    }
    record ObservedScan(UUID id,ScanKind kind,String value,Classification classification,UUID parcelId,Instant observedAt) {}
    record Discrepancy(UUID id,DiscrepancyKind kind,UUID parcelId,String extraLocator,String state,Instant recordedAt) {}
    record AcceptedItem(UUID parcelId,UUID shipmentId,UUID scanId,long previousCustodyVersion,long currentCustodyVersion) {}
    record ReceivingReceipt(UUID id,UUID movementId,UUID arrivalId,long tripVersion,
                            List<AcceptedItem> items,Instant confirmedAt) {
        public ReceivingReceipt { items=List.copyOf(items); }
    }
    record Reconciliation(boolean sealVerified,List<UUID> remainingParcelIds,
                          List<UUID> validScannedParcelIds,List<UUID> missingParcelIds,
                          List<UUID> damagedParcelIds,List<String> extraLocators,List<Discrepancy> discrepancies) {
        public Reconciliation { remainingParcelIds=List.copyOf(remainingParcelIds);validScannedParcelIds=List.copyOf(validScannedParcelIds);
            missingParcelIds=List.copyOf(missingParcelIds);damagedParcelIds=List.copyOf(damagedParcelIds);
            extraLocators=List.copyOf(extraLocators);discrepancies=List.copyOf(discrepancies); }
    }
    record Workspace(String schemaVersion,UUID destinationSiteId,LinehaulPlanning.Trip trip,
                     LinehaulTransport.Event arrival,List<ObservedScan> scans,Reconciliation reconciliation,
                     List<ReceivingReceipt> receivingReceipts,List<UUID> destinationHeldParcelIds,boolean canConfirm) {
        public Workspace { scans=List.copyOf(scans);receivingReceipts=List.copyOf(receivingReceipts);destinationHeldParcelIds=List.copyOf(destinationHeldParcelIds); }
    }
    record Page(UUID siteId,List<LinehaulPlanning.Summary> items,long total,UUID nextAfter) {
        public Page { items=List.copyOf(items); }
    }
    record Result(Workspace workspace,LinehaulPlanning.Receipt receipt) {}
    interface View {
        Workspace workspace();
        LinehaulPlanning.Receipt receipt();
        void requireCurrent(Object physicalTransactionResource);
        /** Current exact-destination Receiving authority and immutable Trip set. */
        void requireExpected(UUID parcelId,UUID shipmentId);
        /** Current actual received destination holder, never an arrival/old receipt. */
        void requireHeld(UUID parcelId,UUID shipmentId);
        /** This caller's own original-key receipt, not present destination custody. */
        void requireRecorded(UUID parcelId,UUID shipmentId);
    }
    Page list(Access access,UUID siteId,UUID after,int limit);
    <T>T detail(Access access,UUID siteId,UUID tripId,Function<View,T> work);
    <T>T command(Access access,UUID siteId,UUID originalKey,Operation operation,Command command,Function<View,T> work);
    <T>T recover(Access access,UUID siteId,UUID originalKey,Function<View,T> work);
}

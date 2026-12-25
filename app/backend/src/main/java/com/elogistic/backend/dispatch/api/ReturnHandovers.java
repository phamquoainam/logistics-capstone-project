package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.*;

/** Two-party physical Return, distinct from Courier handback and successful Delivery/POD.
 * The owning workflow supplies current Identity and authoritative Orders coverage; clients
 * never choose an actor, issue a mandate or infer eligibility from an empty source. */
public interface ReturnHandovers {
    record Subject(UUID account, UUID session, long securityVersion) {
        public Subject { id(account); id(session); version(securityVersion); }
        @Override public String toString() { return "ReturnSubject[redacted]"; }
    }
    record Selection(UUID action, long actionVersion, UUID shipment, UUID station,
                     long stationVersion, List<UUID> parcels) {
        public Selection {
            id(action); id(shipment); id(station); version(actionVersion); version(stationVersion);
            if (parcels==null) throw new IllegalArgumentException("RETURN_EXACT_SET_REQUIRED");
            parcels=List.copyOf(parcels);
            if (parcels.isEmpty() || new HashSet<>(parcels).size()!=parcels.size())
                throw new IllegalArgumentException("RETURN_EXACT_SET_REQUIRED");
            parcels.forEach(ReturnHandovers::id);
            parcels=parcels.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        }
        @Override public String toString() { return "ReturnSelection[redacted]"; }
    }
    record Command(UUID originalKey, Selection selected, String sourceDigest,
                   boolean acknowledged, UUID confirmation) {
        public Command {
            id(originalKey); Objects.requireNonNull(selected);
            if (sourceDigest==null || !sourceDigest.matches("[a-f0-9]{64}") || !acknowledged)
                throw new IllegalArgumentException("RETURN_EXPLICIT_CONFIRMATION_REQUIRED");
            if (confirmation!=null) id(confirmation);
        }
        @Override public String toString() { return "ReturnCommand[redacted]"; }
    }
    enum Stage { AVAILABLE, RECIPIENT_CONFIRMED, RETURNED }
    record Current(Selection selected, String sourceDigest, UUID confirmation, UUID receipt,
                   Stage stage, boolean canConfirmRecipient, boolean canCompleteHandover) {}
    record Receipt(Selection selected, UUID confirmation, Instant confirmedAt,
                   UUID receipt, Instant handedOverAt, Stage stage) {}
    interface Access {
        /** Same transaction; current Customer/Operations session and exact resource scope.
         * This also authorizes historical own-receipt recovery after completion. */
        Subject requireCurrent(Object resource, Selection selected);
        /** Current Orders decision, original requester, full authoritative cohort coverage,
         * holds/disputes and exact selected resources. The owning provider retains private
         * checks until commit; this public callback can expire when its admission returns. */
        void requireCurrentReturn(Object resource, Selection selected);
    }
    Current current(Access access, Selection selected);
    Receipt confirmRecipient(Access access, Command command);
    Receipt completeHandover(Access access, Command command);
    Optional<Receipt> recipientReceipt(Access access, Command command);
    Optional<Receipt> handoverReceipt(Access access, Command command);

    private static void id(UUID id) {
        if (id==null || id.equals(new UUID(0,0))) throw new IllegalArgumentException("RETURN_ID_REQUIRED");
    }
    private static void version(long version) {
        if (version<1 || version>9007199254740991L) throw new IllegalArgumentException("RETURN_VERSION_REQUIRED");
    }
}

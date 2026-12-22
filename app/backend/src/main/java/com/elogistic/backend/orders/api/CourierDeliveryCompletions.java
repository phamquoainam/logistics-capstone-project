package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Owning non-COD completion boundary. Values are not authority; only the original
 * issued native/released callback may authorize persistence. No HTTP or bean is
 * registered by this contract, and no storage or screening occurs in a DB callback. */
public interface CourierDeliveryCompletions {
    String SCHEMA = "COURIER_DELIVERY_COMPLETIONS_1";
    long MAX_BYTES = 5L * 1024 * 1024;
    record Reference(UUID assignmentId, long assignmentVersion) {
        public Reference { id(assignmentId); positive(assignmentVersion); }
    }
    record Content(String mime, long bytes, String sha256) {
        public Content {
            if (!("image/jpeg".equals(mime) || "image/png".equals(mime)) || bytes < 1 || bytes > MAX_BYTES
                || sha256 == null || !sha256.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("POD_CONTENT_INVALID");
        }
        @Override public String toString() { return "PodContent[redacted]"; }
    }
    /** Native admission must retain its own private currentness checks through commit. */
    interface Access {
        void requireCurrent(Object physicalTransactionResource);
        UUID accountId(); UUID sessionId(); long securityVersion(); UUID requestId(); String environment();
    }
    /** Implemented by the owning Dispatch issuer, never a deserialized receipt/Workspace.
     * It must prove actual released custody under the current completion permission. */
    interface ReleasedProof {
        void requireCurrent(Object physicalTransactionResource);
        void requireExact(Reference reference, StationParcelReads.Binding binding);
        UUID courierId(); UUID siteId(); UUID releaseMovementId(); long currentCustodyVersion();

        /** Only a live Dispatch issuer may link this one-item successor to the committed approval.
         * It must retain its own assignment, possession and lineage checks through commit. */
        default void requireRecordedSuccessor(Object resource, FailedDeliveryReads.Release original,
                FailedDeliveryReads.Release effective, FailedDeliveryReads.Revision history,
                FailedDeliveryReads.Revision decision) {
            throw new Failure(Code.STATE_CONFLICT);
        }
    }
    enum Operation { RESERVE, ACCEPT, COMPLETE }
    /** operationId is a DISTINCT server-generated persisted operation UUID, not
     * the original Idempotency-Key. Replay retains ID, target, version and time.
     * RESERVE/ACCEPT target the same stable podId at version1; COMPLETE targets
     * the Parcel at version2. The original key remains bound in the owning row. */
    record Receipt(UUID operationId, UUID targetId, long committedVersion, boolean replayed, Instant recordedAt) {
        public Receipt { id(operationId); id(targetId); positive(committedVersion); if (recordedAt == null) throw new IllegalArgumentException("RECEIPT_TIME_REQUIRED"); }
        public Receipt requireBinding(Operation operation, UUID originalKey, UUID podId, UUID parcelId) {
            id(originalKey);
            if (operation == null) throw new IllegalArgumentException("RECEIPT_BINDING_INVALID");
            UUID target = operation == Operation.COMPLETE ? parcelId : podId; id(target);
            long version = operation == Operation.COMPLETE ? 2 : 1;
            if (operationId.equals(originalKey) || !targetId.equals(target) || committedVersion != version)
                throw new IllegalArgumentException("RECEIPT_BINDING_INVALID");
            return this;
        }
    }
    /** Internal original-reservation metadata, NOT released or upload authority.
     * originalCompletionVersion comes from the persisted reservation/key binding,
     * not a new request parameter or a current-version shortcut. */
    record ReservationBinding(Reference reference, StationParcelReads.Binding binding,
                              UUID podId, long originalCompletionVersion) {
        public ReservationBinding { id(podId); positive(originalCompletionVersion);
            if (reference == null || binding == null) throw new IllegalArgumentException("POD_BINDING_REQUIRED");
            id(binding.parcelId()); id(binding.shipmentId()); }
    }
    /** GET-only destination. Keep out of NativeDetail, receipts, journals and retained events. */
    record DeliveryAddress(String addressLine, String locality, String administrativeArea) {
        public DeliveryAddress {
            check(addressLine, 500);
            check(locality, 160);
            check(administrativeArea, 160);
        }
        private static void check(String value, int limit) {
            if (value == null || value.isBlank() || !value.equals(value.strip())
                || value.codePointCount(0, value.length()) > limit || value.codePoints().anyMatch(Character::isISOControl))
                throw new Failure(Code.SOURCE_UNAVAILABLE);
        }
        @Override public String toString() { return "DeliveryAddress[redacted]"; }
    }
    record Detail(Reference reference, StationParcelReads.Binding binding, long completionVersion,
                  TerminalDeliveryFacts.State state, UUID acceptedPodId, Instant deliveredAt) {
        public Detail { if(reference==null||binding==null||state==null)throw new IllegalArgumentException("COMPLETION_BINDING_REQUIRED");positive(completionVersion);id(binding.parcelId());id(binding.shipmentId());if(acceptedPodId!=null)id(acceptedPodId);
            if(state==TerminalDeliveryFacts.State.NONE&&deliveredAt!=null
                ||state==TerminalDeliveryFacts.State.DELIVERED&&(acceptedPodId==null||deliveredAt==null))throw new IllegalArgumentException("COMPLETION_STATE_INVALID"); }
    }
    record Reservation(UUID id, UUID serverObjectId, Content content, Instant expiresAt, Receipt receipt) {
        public Reservation { CourierDeliveryCompletions.id(id); CourierDeliveryCompletions.id(serverObjectId);
            if(content==null||expiresAt==null||receipt==null)throw new IllegalArgumentException("POD_RESERVATION_INVALID"); }
        @Override public String toString() { return "PodReservation[redacted]"; }
    }
    /** Opaque reservation/subject-bound short lease, usable for outside-TX I/O only
     * after separate current native admission. It is not an escaped DB View;
     * final metadata/complete operations always reauthorize in a fresh callback.
     * Metadata alone cannot construct a valid permit. */
    interface UploadPermit {
        UUID reservationId(); Content expectedContent(); Instant expiresAt();
        /** Guarded internal server capability. Implementation invokes its current
         * lease/binding check before returning it. Never expose in Native DTOs. */
        UUID serverObjectId();
        void requireCurrent();
    }
    /** Server Platform result after real bounded MIME/hash/AV/private-storage I/O.
     * The implementation must validate original permit identity; a record/claimed
     * CLEAN flag or client object UUID can never establish this provenance. */
    record InspectionMetadata(UUID serverObjectId, Content actualContent, Instant screenedAt) {
        public InspectionMetadata { id(serverObjectId); if(actualContent==null||screenedAt==null)throw new IllegalArgumentException("POD_INSPECTION_REQUIRED"); }
        @Override public String toString(){return "PodInspectionMetadata[redacted]";}
    }
    /** Opaque Platform-issued result after genuine inspection. Metadata alone
     * cannot authorize acceptance. Orders must require the ORIGINAL permit and
     * validate matching object/content and server time under fresh native proof. */
    interface InspectedPod {
        void requireOriginal(UploadPermit originalPermit);
        InspectionMetadata metadata();
    }
    /** Native response allowlist. Internal reservation/object/proof data must not
     * be serialized as a response. The workflow maps only already-authorized facts. */
    record NativeDetail(UUID assignmentId, long assignmentVersion, UUID parcelId, UUID shipmentId,
                        long completionVersion, TerminalDeliveryFacts.State state,
                        UUID acceptedPodId, Instant deliveredAt) {
        public static NativeDetail from(Detail detail) {
            return new NativeDetail(detail.reference().assignmentId(), detail.reference().assignmentVersion(),
                detail.binding().parcelId(), detail.binding().shipmentId(), detail.completionVersion(),
                detail.state(), detail.acceptedPodId(), detail.deliveredAt());
        }
    }
    record NativeReservation(UUID podId, Instant expiresAt, Receipt receipt) {
        public static NativeReservation from(Reservation reservation) {
            return new NativeReservation(reservation.id(), reservation.expiresAt(), reservation.receipt());
        }
    }
    record NativeAcceptedPod(UUID podId, long completionVersion, Instant acceptedAt, Receipt receipt) {}
    record NativeCompletion(NativeDetail detail, Receipt receipt) {}
    interface View { Detail detail(); void requireCurrent(Object resource); }
    /** Opens under original native RC transaction, takes Orders/terminal locks
     * BEFORE entering the Dispatch assignment proof, and retains expected NEW
     * state privately through commit. Public callbacks expire on return. */
    interface Pending extends View {
        /** Original released proof is mandatory. Only a verified delivered Parcel returns empty. */
        Optional<DeliveryAddress> deliveryAddress(ReleasedProof released);
        Reservation reservePod(UUID originalKey, Content declared, ReleasedProof released);
        UploadPermit uploadPermit(UUID reservationId, ReleasedProof released);
        Receipt acceptCleanPod(UUID originalKey, UploadPermit permit, InspectedPod serverResult, ReleasedProof released);
        Receipt complete(UUID originalKey, UUID acceptedPodId, boolean delivered, ReleasedProof released);
    }
    /** Short original native RC discovery transaction: exact authenticated owner,
     * environment and assignment/Parcel/pod path binding only. No source init,
     * mutation or I/O. Close it before a fresh withPending/released transaction;
     * copied metadata cannot bypass current permission or original reservation. */
    ReservationBinding reservationBinding(Access access, UUID assignmentId, UUID parcelId, UUID podId);
    <T>T detail(Access access, Reference reference, StationParcelReads.Binding binding, Function<View,T> projection);
    <T>T withPending(Access access, Reference reference, StationParcelReads.Binding binding,
                     long expectedCompletionVersion, Function<Pending,T> operation);
    enum Code { SOURCE_UNAVAILABLE, VALIDATION_FAILED, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND, PRECONDITION_STALE, STATE_CONFLICT, IDEMPOTENCY_CONFLICT }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code){super(code.name());this.code=code;}
        public Code code(){return code;}
    }
    private static void id(UUID value){if(value==null||value.equals(new UUID(0,0)))throw new IllegalArgumentException("COMPLETION_ID_REQUIRED");}
    private static void positive(long value){if(value<1||value>9_007_199_254_740_991L)throw new IllegalArgumentException("COMPLETION_VERSION_REQUIRED");}
}

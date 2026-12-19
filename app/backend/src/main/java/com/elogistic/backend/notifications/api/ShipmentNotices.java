package com.elogistic.backend.notifications.api;

import java.time.Instant;
import java.util.*;

/** Metadata-only Shipment inbox; not a source-event or authorization engine.
 * Workflow must bind owning current source/recipient ports before activation. */
public interface ShipmentNotices {
    enum OwnerKind { PERSONAL, BUSINESS }
    enum SourceKind { TRANSFER, DELIVERY }
    enum Type { HANDOVER, RECEIVING, DELIVERY_COMPLETED }
    enum Verification { CURRENT, INVALID, UNAVAILABLE }
    enum Outcome { PUBLISHED, RETRY_WAIT, BLOCKED, FAILED, NO_WORK }
    record Source(UUID eventId,SourceKind kind,UUID shipmentId,OwnerKind ownerKind,
                  UUID personalOwnerId,UUID organizationId,UUID facilityId,UUID recipientId,Type type) {
        public Source {
            Objects.requireNonNull(eventId);Objects.requireNonNull(kind);Objects.requireNonNull(shipmentId);
            Objects.requireNonNull(ownerKind);Objects.requireNonNull(recipientId);Objects.requireNonNull(type);
            if((kind==SourceKind.DELIVERY)!=(type==Type.DELIVERY_COMPLETED)
                || ownerKind==OwnerKind.PERSONAL&&(!recipientId.equals(personalOwnerId)||organizationId!=null||facilityId!=null)
                || ownerKind==OwnerKind.BUSINESS&&(personalOwnerId!=null||organizationId==null))throw new Failure("NOTICE_BINDING_INVALID");
        }
        @Override public String toString(){return "ShipmentNoticeSource[redacted]";}
    }
    /** Trusted composition only, never a request-body implementation. It must
     * hold current source/Identity/Merchant locks in canonical order before the
     * notification row lock, in the same physical READ_COMMITTED transaction.
     * A constructed Source or a no-op callback is not production authority. */
    interface SourceAdmission {
        void requireCurrent();
        Verification source(Source event);
        Verification recipient(Source event);
    }
    /** Current admitted Personal owner or Business initial Owner only. Exact
     * Shipment read authority is rechecked before/after every returned page/read.
     * SQL scope predicates precede paging/count; empty facilities means no scope. */
    interface InboxAccess {
        void requireCurrent();
        UUID accountId();
        OwnerKind ownerKind();
        UUID organizationId();
        boolean organizationWide();
        Set<UUID> readableFacilities();
        void requireShipment(Source source);
    }
    record Notice(UUID id,UUID shipmentId,Type type,Instant publishedAt,Instant readAt) {
        @Override public String toString(){return "ShipmentNotice[redacted]";}
    }
    record Page(List<Notice> items,int page,int size,boolean hasNext){public Page{items=List.copyOf(items);}}
    /** A real configured retained-source integration is mandatory even for an
     * empty inbox. Storage readiness or an enable flag alone does not qualify. */
    default void requireSourcesAvailable(){throw new Failure("NOTICE_SOURCE_UNAVAILABLE");}
    /** Read-side owning source verification; no body metadata or synthetic key. */
    default void requireSourceCurrent(Source event){throw new Failure("NOTICE_SOURCE_UNAVAILABLE");}
    /** Worker replay only. True requires an immutable publication with the
     * exact source and current recipient. False retains normal reconciliation. */
    default boolean alreadyPublished(SourceAdmission admission,Source event){return false;}
    UUID enqueue(SourceAdmission admission,Source event);
    Outcome publish(SourceAdmission admission,Source event);
    Page list(InboxAccess access,int page);
    long unread(InboxAccess access);
    Notice markRead(InboxAccess access,UUID noticeId);
    final class Failure extends RuntimeException {public Failure(String code){super(code);}}
}

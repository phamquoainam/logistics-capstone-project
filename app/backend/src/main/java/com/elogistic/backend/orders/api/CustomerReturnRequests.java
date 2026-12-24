package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.time.Instant;
import java.util.*;

/** Internal failed-delivery request. Neither a physical receipt nor a decision. */
public interface CustomerReturnRequests {
    /** Observation only. Submission independently rechecks the same owning sources. */
    record Selection(UUID shipment,List<UUID> parcels) {
        public Selection {check(shipment);parcels=exactParcels(parcels);}
        @Override public String toString(){return "ReturnSelection[redacted]";}
    }
    interface Preview {
        Selection preview(Access access,Selection selection);
    }
    record Command(UUID shipment, List<UUID> parcels, UUID originalKey) {
        public Command {
            check(shipment);
            check(originalKey);
            parcels = exactParcels(parcels);
        }
        @Override public String toString() { return "CustomerReturnCommand[redacted]"; }
    }

    record Requester(UUID account, UUID session, UUID organization, UUID facility) {
        public Requester {
            check(account);
            check(session);
            if (organization!=null) { check(organization); check(facility); }
            else if (facility!=null) throw invalid();
        }
        @Override public String toString() { return "CustomerReturnRequester[redacted]"; }
    }

    /** Owning issuer holds the current verified Customer session and, for Business,
     * shipment.actions.manage at the exact organization and facility through commit.
     * No account, organization or site from a request body can issue this proof. */
    interface Access {
        Requester requireCurrent(Object resource, UUID shipment);
    }

    /** Dispatch checks the exact committed MATCHED intake against the booked drop-off
     * code. Keep the source bound independently until commit. No current-site fallback. */
    interface DropOffOrigin {
        ReturnHandoverReads.DropOff requireOriginal(Object resource, UUID shipment, String bookedCode);
    }

    record Receipt(Revision request, UUID receiptId, Instant recordedAt) {
        public Receipt {
            if (request.version()!=1) throw invalid();
            check(receiptId);
            Objects.requireNonNull(recordedAt);
        }
        @Override public String toString() { return "ReturnRequestReceipt[redacted]"; }
    }

    Receipt request(Access access, Command command);
    Optional<Receipt> receipt(Access access, Command command);

    /** Own submitted request only. It is neither a decision nor proof of physical return. */
    record Submitted(Receipt receipt, List<UUID> parcels) {
        public Submitted {
            Objects.requireNonNull(receipt);parcels=exactParcels(parcels);
        }
        @Override public String toString() { return "SubmittedReturn[redacted]"; }
    }
    interface History {
        Optional<Submitted> latest(Access access, UUID shipment);
    }

    private static List<UUID> exactParcels(List<UUID> parcels) {
        parcels=List.copyOf(parcels);parcels.forEach(CustomerReturnRequests::check);
        if(parcels.isEmpty()||new HashSet<>(parcels).size()!=parcels.size())throw invalid();
        return parcels.stream().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    private static void check(UUID id) {
        if (id==null || id.equals(new UUID(0,0))) throw invalid();
    }
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("INVALID_RETURN_REQUEST");
    }
}

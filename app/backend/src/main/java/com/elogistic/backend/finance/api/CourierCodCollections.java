package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Finance boundary for a full COD collection. Internal, not an HTTP DTO.
 * No payment method, permission, storage, runtime implementation or activation is implied.
 */
public interface CourierCodCollections {
    record Reference(UUID id, long version) {
        public Reference {
            requireId(id);
            if (version < 1) throw new IllegalArgumentException("COD_VERSION_REQUIRED");
        }
    }

    /** Exact integer minor units. The currency and amount come from the COD obligation. */
    record Money(long minorUnits, String currency) {
        public Money {
            if (minorUnits <= 0 || currency == null || !currency.matches("[A-Z]{3}"))
                throw new IllegalArgumentException("COD_AMOUNT_INVALID");
        }
        @Override public String toString() { return "CodMoney[redacted]"; }
    }

    /** Immutable terms for this Shipment, independent of shipping charges and declared value. */
    record Terms(Reference obligation, UUID shipmentId, Money expected, String policyVersion) {
        public Terms {
            Objects.requireNonNull(obligation);
            requireId(shipmentId);
            Objects.requireNonNull(expected);
            requireCode(policyVersion);
        }
    }

    record ReleasedParcel(UUID parcelId, UUID movementId, long custodyVersion) {
        public ReleasedParcel {
            requireId(parcelId);
            requireId(movementId);
            if (custodyVersion < 1) throw new IllegalArgumentException("COD_CUSTODY_VERSION_REQUIRED");
        }
    }

    /** Issued by the owning workflow for the exact authorized load. Never from a client body. */
    record Delivery(UUID shipmentId, Reference assignment, UUID siteId, UUID courierId,
                    List<ReleasedParcel> parcels) {
        public Delivery {
            requireId(shipmentId);
            Objects.requireNonNull(assignment);
            requireId(siteId);
            requireId(courierId);
            parcels = List.copyOf(parcels);
            if (parcels.isEmpty() || parcels.stream().map(ReleasedParcel::parcelId).distinct().count() != parcels.size())
                throw new IllegalArgumentException("COD_LOAD_INVALID");
            parcels = parcels.stream().sorted(java.util.Comparator.comparing(ReleasedParcel::parcelId)).toList();
        }
    }

    /** A separate collection proof is mandatory. IDs alone never verify either kind of evidence. */
    record Evidence(Reference attempt, UUID podId, UUID collectionProofId) {
        public Evidence {
            Objects.requireNonNull(attempt);
            requireId(podId);
            requireId(collectionProofId);
            if (podId.equals(collectionProofId)) throw new IllegalArgumentException("COD_DISTINCT_PROOF_REQUIRED");
        }
    }

    /** Full original binding for comparison, constructed server-side after resolving the request. */
    record Confirmation(UUID key, Terms terms, Delivery delivery, Money observed, String method, Evidence evidence) {
        public Confirmation {
            requireId(key);
            requireShipment(terms, delivery);
            Objects.requireNonNull(observed);
            requireCode(method);
            Objects.requireNonNull(evidence);
        }
        @Override public String toString() { return "CodConfirmation[redacted]"; }
    }

    sealed interface Result permits Pending, Recorded, Unavailable {}

    /** Only a verified PENDING_COLLECTION with no other payment, dispute or partial collection. */
    record Pending(Terms terms, Delivery delivery, Set<String> methods) implements Result {
        public Pending {
            requireShipment(terms, delivery);
            methods = Set.copyOf(methods);
            if (methods.isEmpty()) throw new IllegalArgumentException("COD_METHOD_REQUIRED");
            methods.forEach(CourierCodCollections::requireCode);
        }
        @Override public String toString() { return "PendingCod[redacted]"; }
    }

    /** Persisted collection only. This receipt cannot prove remittance or settlement. */
    record Recorded(UUID collectionId, Confirmation original, Instant collectedAt) implements Result {
        public Recorded {
            requireId(collectionId);
            Objects.requireNonNull(collectedAt);
            if (collectionId.equals(original.key()) || !original.terms().expected().equals(original.observed()))
                throw new IllegalArgumentException("COD_RECEIPT_INVALID");
        }
        @Override public String toString() { return "RecordedCod[redacted]"; }
    }

    enum Unavailable implements Result { SOURCE_UNAVAILABLE, INCOMPLETE, OUTSIDE_POLICY_SCOPE }

    interface Access {
        /** Verify actual issued identity, session, environment and permission on this physical transaction. */
        void requireCurrent(Object resource);
        /** Check release, current custody, assignment, Shipment and complete authorized set. */
        void requireDelivery(Delivery delivery);
        /** Verify both independent proofs and current attempt in the owning completion transaction. */
        void requireEvidence(Confirmation confirmation);
        /** Only the original actor with current receipt scope, even when live custody has already ended. */
        void requireReceipt(Recorded receipt);
    }

    interface View {
        Result result();
        void requireCurrent(Object resource);
    }

    /**
     * Recheck admission and exact scope before disclosure. Expire View at callback exit.
     * Missing source must not be interpreted as zero, non-COD, pending or paid.
     */
    <T> T read(Access access, Delivery delivery, Function<View, T> projection);

    /**
     * Resolve original key and obligation under lock. Reauthorize the original receipt
     * before replay, never fetch it from caller facts. Otherwise recheck the exact
     * Delivery, independent payment evidence and current pending terms through commit.
     * Persist the server amount, collection, Courier liability and audit once in the
     * same physical transaction as delivery/POD and tracking. Unique per obligation
     * and scoped key. No remittance, settlement, or external I/O.
     */
    Recorded confirm(Access access, Confirmation confirmation);

    private static void requireShipment(Terms terms, Delivery delivery) {
        if (!terms.shipmentId().equals(delivery.shipmentId()))
            throw new IllegalArgumentException("COD_SHIPMENT_MISMATCH");
    }

    private static void requireCode(String value) {
        if (value == null || value.isBlank() || !value.equals(value.strip())
                || value.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("COD_CODE_INVALID");
    }

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("COD_ID_REQUIRED");
    }
}

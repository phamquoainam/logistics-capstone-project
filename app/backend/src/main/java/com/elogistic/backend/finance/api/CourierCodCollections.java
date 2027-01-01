package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/**
 * Finance boundary for a full COD collection. Internal, not an HTTP DTO.
 * Business COD V1. No permission, storage, runtime implementation or activation is implied.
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
    record Terms(Reference obligation, UUID shipmentId, Money expected, String policyVersion,
                 List<UUID> bookedParcelIds) {
        public Terms {
            Objects.requireNonNull(obligation);
            requireId(shipmentId);
            Objects.requireNonNull(expected);
            requireCode(policyVersion);
            if (!"VND".equals(expected.currency())) throw new IllegalArgumentException("COD_CURRENCY_INVALID");
            bookedParcelIds = List.copyOf(bookedParcelIds);
            bookedParcelIds.forEach(CourierCodCollections::requireId);
            if (bookedParcelIds.isEmpty() || bookedParcelIds.stream().distinct().count() != bookedParcelIds.size())
                throw new IllegalArgumentException("COD_BOOKED_SET_INVALID");
            bookedParcelIds = bookedParcelIds.stream().sorted().toList();
        }
    }

    record ReleasedParcel(UUID parcelId, UUID movementId, long custodyVersion) {
        public ReleasedParcel {
            requireId(parcelId);
            requireId(movementId);
            if (custodyVersion < 2) throw new IllegalArgumentException("COD_CUSTODY_VERSION_REQUIRED");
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
            // A released assignment has one movement, with an individual custody revision for each item.
            if (parcels.isEmpty()
                    || parcels.stream().map(ReleasedParcel::movementId).distinct().count() != 1
                    || parcels.stream().map(ReleasedParcel::parcelId).distinct().count() != parcels.size())
                throw new IllegalArgumentException("COD_LOAD_INVALID");
            parcels = parcels.stream().sorted(Comparator.comparing(ReleasedParcel::parcelId)).toList();
        }
    }

    /** Verified by Orders against the actual released load. No photo, object key or private URL. */
    record ParcelPod(UUID parcelId, UUID podId, Reference attempt, Reference assignment, UUID courierId) {
        public ParcelPod {
            requireId(parcelId);
            requireId(podId);
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(assignment);
            requireId(courierId);
        }
        @Override public String toString() { return "CodParcelPod[redacted]"; }
    }

    /** POD support for the same delivery attempt. Never proof of cash collection. */
    record Evidence(Reference attempt, List<ParcelPod> pods) {
        public Evidence {
            Objects.requireNonNull(attempt);
            pods = List.copyOf(pods);
            if (pods.isEmpty() || pods.stream().anyMatch(p -> !attempt.equals(p.attempt()))
                    || pods.stream().map(ParcelPod::podId).distinct().count() != pods.size()
                    || pods.stream().map(ParcelPod::parcelId).distinct().count() != pods.size())
                throw new IllegalArgumentException("COD_POD_SET_INVALID");
            pods = pods.stream().sorted(Comparator.comparing(ParcelPod::parcelId)).toList();
        }
        @Override public String toString() { return "CodEvidence[redacted]"; }
    }

    enum Method { SIMULATED_CASH }

    /** Explicit acknowledgement of the observed amount, separate from delivery confirmation. */
    record CashAcknowledgement(Money received, boolean confirmed) {
        public CashAcknowledgement {
            Objects.requireNonNull(received);
            if (!confirmed) throw new IllegalArgumentException("COD_ACK_REQUIRED");
        }
        @Override public String toString() { return "CodCashAcknowledgement[redacted]"; }
    }

    /** Construct only after resolving authenticated server facts and explicit Courier input. */
    record Confirmation(UUID key, Terms terms, Delivery delivery, CashAcknowledgement cash, Evidence evidence) {
        public Confirmation {
            requireId(key);
            requireShipment(terms, delivery);
            Objects.requireNonNull(cash);
            Objects.requireNonNull(evidence);
            requirePods(delivery, evidence);
        }
        public Method method() { return Method.SIMULATED_CASH; }
        @Override public String toString() { return "CodConfirmation[redacted]"; }
    }

    sealed interface Result permits Pending, Recorded, Unavailable {}

    /** Current versioned policy must positively authorize Business simulated cash before issuance. */
    record Pending(Terms terms, Delivery delivery, Method method) implements Result {
        public Pending {
            requireShipment(terms, delivery);
            Objects.requireNonNull(method);
        }
        @Override public String toString() { return "PendingCod[redacted]"; }
    }

    /** Persisted collection only. This receipt cannot prove remittance or settlement. */
    record Recorded(UUID collectionId, Confirmation original, Instant collectedAt) implements Result {
        public Recorded {
            requireId(collectionId);
            Objects.requireNonNull(collectedAt);
            if (collectionId.equals(original.key()) || collectionId.equals(original.evidence().attempt().id())
                    || original.evidence().pods().stream().anyMatch(p -> collectionId.equals(p.podId()))
                    || !original.terms().expected().equals(original.cash().received()))
                throw new IllegalArgumentException("COD_RECEIPT_INVALID");
        }
        @Override public String toString() { return "RecordedCod[redacted]"; }
    }

    enum Unavailable implements Result { SOURCE_UNAVAILABLE, INCOMPLETE, OUTSIDE_POLICY_SCOPE }

    /** Cumulative permissions. The adapter must resolve each against the current native session. */
    enum SitePermission {
        SITE_READ, DELIVERY_ASSIGNMENT_READ, DELIVERY_CONFIRM, COD_COLLECTION_READ, COD_COLLECTION_CONFIRM
    }

    enum Operation {
        READ, CONFIRM;

        /** Run before lookup, before disclosure/write and through commit. Receipt recovery uses the
         * original operation and its persisted binding, not a claim that custody is still active. */
        public void requireScope(Object resource, Access access, Delivery delivery) {
            Objects.requireNonNull(resource);
            Objects.requireNonNull(delivery);
            requireScope(resource, access, delivery.courierId(), delivery.siteId());
        }

        public void requireScope(Object resource, Access access, UUID courier, UUID site) {
            Objects.requireNonNull(resource);
            requireId(courier);
            requireId(site);
            access.requireCurrent(resource);
            for (var permission : SitePermission.values()) {
                if (permission == SitePermission.COD_COLLECTION_CONFIRM && this == READ) continue;
                access.requireSitePermission(resource, courier, site, permission);
            }
            access.requireCurrent(resource);
        }
    }

    interface Access {
        /** Verify actual issued identity, session, environment and permission on this physical transaction. */
        void requireCurrent(Object resource);
        /** Match the issued Courier and active Station, exact permission and finite grant, on the
         * same physical transaction. Legacy consumers cannot authorize COD by default. */
        default void requireSitePermission(Object resource, UUID courier, UUID station, SitePermission permission) {
            throw new SecurityException("COD_AUTHORITY_REQUIRED");
        }
        /** Check release, current custody, assignment, Shipment and complete authorized set. */
        void requireDelivery(Delivery delivery);
        /** Verify the separate cash acknowledgement and each accepted POD for the same current attempt. */
        void requireEvidence(Confirmation confirmation);
        /** Only the original actor with current receipt scope, even when live custody has already ended. */
        void requireReceipt(Recorded receipt);
    }

    /** Server-issued Booking facts for one verified beneficiary. The caller never supplies the amount or eligible set. */
    record BookedLoad(UUID shipmentId, UUID organizationId, UUID personalAccountId, UUID quoteId, UUID operationKey,
                      String environment, String policyVersion, Money quoted, List<UUID> parcelIds) {
        public BookedLoad(UUID shipmentId, UUID organizationId, UUID quoteId, UUID operationKey,
                          String environment, String policyVersion, Money quoted, List<UUID> parcelIds) {
            this(shipmentId, organizationId, null, quoteId, operationKey, environment, policyVersion, quoted, parcelIds);
        }

        public BookedLoad {
            requireId(shipmentId);
            boolean personal = personalAccountId != null;
            if (personal == (organizationId != null)
                    || !(personal ? "PERSONAL_COD_CASH_V1" : "BUSINESS_COD_CASH_V1").equals(policyVersion)
                    || personal && !"TEST".equals(environment)
                    || !"VND".equals(quoted.currency()) || quoted.minorUnits() > (personal ? 5_000_000 : 10_000_000))
                throw new IllegalArgumentException("COD_BENEFICIARY_INVALID");
            requireId(personal ? personalAccountId : organizationId);
            requireId(quoteId);
            requireId(operationKey);
            requireCode(environment);
            requireCode(policyVersion);
            Objects.requireNonNull(quoted);
            parcelIds = List.copyOf(parcelIds);
            parcelIds.forEach(CourierCodCollections::requireId);
            if (parcelIds.isEmpty() || parcelIds.stream().distinct().count() != parcelIds.size())
                throw new IllegalArgumentException("COD_BOOKED_SET_INVALID");
            parcelIds = parcelIds.stream().sorted().toList();
        }
        @Override public String toString() { return "CodBookedLoad[redacted]"; }
    }

    /** Owning callback reconstructs the original group from persisted Orders facts.
     * Each map entry links one Parcel to its independent V74 delivery attempt. */
    record CompletedLoad(Delivery delivery, Evidence evidence, java.util.Map<UUID, UUID> attempts) {
        public CompletedLoad {
            Objects.requireNonNull(delivery);
            Objects.requireNonNull(evidence);
            attempts = java.util.Map.copyOf(attempts);
            attempts.values().forEach(CourierCodCollections::requireId);
            requirePods(delivery, evidence);
            if (attempts.size() != delivery.parcels().size()
                    || attempts.values().stream().distinct().count() != attempts.size()
                    || !attempts.keySet().containsAll(delivery.parcels().stream().map(ReleasedParcel::parcelId).toList()))
                throw new IllegalArgumentException("COD_ATTEMPT_SET_INVALID");
        }
        @Override public String toString() { return "CodCompletedLoad[redacted]"; }
    }

    /** Issued from the current Native session. Retain private authorization and scope
     * checks through commit. Never require fresh custody or accept client-supplied proofs. */
    interface OriginalAccess extends Access {
        UUID courierId();
        UUID siteId();
        CompletedLoad requireOriginalAttempt(Object resource, UUID attemptId, UUID obligationId);
    }

    interface OriginalReceipts {
        /** Read-only original-key recovery with CONFIRM permissions. Missing is unknown. */
        Result recover(OriginalAccess access, UUID originalKey);
    }

    interface PendingAccess extends Access {
        /** Owning workflow locks Orders, policy, Assignment and custody first. Check approved
         * service, current policy and original Booking on this resource. Retain private checks
         * through commit even after the public callback has ended. */
        BookedLoad requireBooking(Object resource, Delivery delivery);
    }

    /** Parsed client preconditions. Only the locked obligation can authorize its amount and version. */
    interface Submission {
        UUID key();
        Reference obligation();
        Confirmation bind(Terms expected, Delivery current, Evidence accepted);
    }

    /** Write scope issued only inside the native workflow. Complete the locked V74
     * deliveries and Orders group once on this resource. Retain private permission,
     * policy and outcome checks through commit. Never perform external I/O here. */
    interface CollectionAccess extends PendingAccess, OriginalAccess {
        void completeDelivery(Object resource, Confirmation confirmation);
    }

    /** A live, unpaid detail only. A recorded collection requires separate original-key recovery. */
    interface PendingReads {
        <T> T readPending(PendingAccess access, Delivery delivery, Function<View, T> projection);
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
     * A partial Shipment is INCOMPLETE and requires exception handling, never a
     * collection or completion. Issue a separate collection receipt with server UTC time.
     * Persist the server amount, collection, Courier liability and audit once in the
     * same physical transaction as delivery/POD and tracking. Unique per obligation
     * and scoped key. No remittance, settlement, or external I/O.
     */
    // Require Operation.CONFIRM on first submission and replay, including late authorization checks.
    Recorded confirm(Access access, Confirmation confirmation);

    private static void requirePods(Delivery delivery, Evidence evidence) {
        if (!delivery.parcels().stream().map(ReleasedParcel::parcelId).toList()
                .equals(evidence.pods().stream().map(ParcelPod::parcelId).toList())
                || evidence.pods().stream().anyMatch(p -> !delivery.assignment().equals(p.assignment())
                    || !delivery.courierId().equals(p.courierId())))
            throw new IllegalArgumentException("COD_POD_BINDING_INVALID");
    }

    private static void requireShipment(Terms terms, Delivery delivery) {
        if (!terms.shipmentId().equals(delivery.shipmentId()))
            throw new IllegalArgumentException("COD_SHIPMENT_MISMATCH");
        if (!terms.bookedParcelIds().equals(delivery.parcels().stream().map(ReleasedParcel::parcelId).toList()))
            throw new IllegalArgumentException("COD_INCOMPLETE_DELIVERY");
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

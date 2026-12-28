package com.elogistic.backend.orders.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Minimal Orders facts, not Inventory authority or an HTTP DTO. No automatic runtime wiring. */
public interface StationParcelReads {
    interface Access {
        /**
         * Workflow verifies issued Operations authority on this actual ConnectionHolder.
         * Bounded OPS-07.a get reuse also permits a genuinely admitted assigned COURIER
         * through Dispatch's live issued Trip view: current assignment, both endpoint
         * SITE_READ/finite LINEHAUL_TRIP_READ, exact sealed set and original-site
         * custody, before first-leg handover. Actor IDs/no-op callbacks are not proof.
         */
        void requireCurrent(Object physicalTransactionResource);
        /** Dispatch must verify this exact parcel/shipment is currently held at the admitted site. */
        void requireHeld(Binding binding);
    }
    record Binding(UUID parcelId, UUID shipmentId) {}
    /** Original Pickup receiving event for an exact held binding. Never proof of present custody. */
    record PickupOrigin(String stationCode, java.time.Instant receivedAt, String provenance) {}
    default PickupOrigin pickupOrigin(Access access,Binding binding){throw new IllegalStateException("STATION_PARCEL_SOURCE_UNAVAILABLE");}
    record Parcel(UUID parcelId, UUID shipmentId, String barcode, String parcelState,
                  String handlingState, long handlingVersion) {}
    /** Immutable booked identity only; contains no current custody/lifecycle claim. */
    record Label(UUID parcelId, UUID shipmentId, String barcode) {}
    /**
     * Distinct genuine current Delivery Assignment proof, never a Trip, receipt
     * or current-custody claim. The owning native issuer must bind the actual
     * Ops exact-Site READ or assigned Courier READ/SITE_READ, environment,
     * session/security version and complete current assignment identity/version.
     * Its private authority/assignment checks survive public callback expiry
     * through commit. IDs, role labels and no-op callbacks do not issue a proof.
     */
    interface DeliveryAssignmentAccess {
        void requireCurrent(Object physicalTransactionResource);
        void requireAssigned(Binding binding);
    }
    /**
     * Immutable three-field labels only, <=100 distinct ordered exact bindings,
     * whole-read denial. A batch does not attest the assignment's full load;
     * obtain that genuine source first, then batch without silent truncation.
     * No custody, PDF, PII, money, POD, new HTTP/ACL or runtime caller is granted.
     * Legacy providers fail closed until this owning adapter is supplied.
     */
    default List<Label> deliveryAssignmentLabels(DeliveryAssignmentAccess access,List<Binding> bindings){throw new IllegalStateException("STATION_PARCEL_SOURCE_UNAVAILABLE");}
    /**
     * Separate immutable OWN original-key receipt authority, never current custody.
     * Workflow must bind a live issued Dispatch recorded-receipt view: genuine
     * current OPS admission/original action+site, exact original actor/key and
     * immutable original sealed Parcel/Shipment set, on this physical transaction.
     * Client metadata, historical intake and constructed/no-op callbacks are not proof.
     * No runtime caller or issuer is created by this interface.
     */
    interface RecordedAccess {
        void requireCurrent(Object physicalTransactionResource);
        void requireRecorded(Binding binding);
    }
    /**
     * At most100 distinct exact recorded bindings, input order, whole-read denial.
     * Three immutable fields only, for reconstruction of the authorized original
     * receipt after genuine custody movement. It neither asserts present holdings
     * nor authorizes current get/labels/resolve, another actor's receipt, arbitrary
     * enumeration, PDF, S1 state or any physical operation. Dispatch must implement
     * the effective policy and live original-receipt proof before runtime wiring.
     */
    default List<Label> recordedLabels(RecordedAccess access,List<Binding> bindings){throw new IllegalStateException("STATION_PARCEL_SOURCE_UNAVAILABLE");}
    /**
     * Separate completed-Trip detail authority at its exact original site:
     * current genuine OPS/SITE_READ/TRANSFER_READ plus Dispatch's live issued immutable
     * committed movement/Trip/Seal/exact-set proof. No current-held claim,
     * original actor/key receipt access, generic history enumeration or new caller.
     * The owning effective physical policy/proof is required before runtime use.
     */
    interface OriginTransferAccess {
        void requireCurrent(Object physicalTransactionResource);
        void requireCommittedBinding(Binding binding);
    }
    /** Three immutable fields only, <=100 distinct exact bindings, original order or whole-read denial. */
    default List<Label> originTransferLabels(OriginTransferAccess access,List<Binding> bindings){throw new IllegalStateException("STATION_PARCEL_SOURCE_UNAVAILABLE");}
    /**
     * Approved OPS-08 expected incoming Trip membership, distinct from present
     * Site possession and OWN operation receipts. Dispatch must issue this live
     * physical view from current native destination OPS/SITE_READ/RECEIVING_READ
     * or current assigned COURIER/both endpoint grants. The proof binds exact
     * Trip/assignment/lifecycle/Seal/Parcel+Shipment set and actual causal holder;
     * it never fabricates destination custody before genuine receiving. No
     * arbitrary lookup, other actor receipt, PDF/PII or operation authority.
     */
    interface ExpectedTransferAccess {
        void requireCurrent(Object physicalTransactionResource);
        void requireExpectedBinding(Binding binding);
    }
    /** <=100 distinct expected bindings, original order; three immutable fields only. */
    default List<Label> expectedTransferLabels(ExpectedTransferAccess access,List<Binding> bindings){throw new IllegalStateException("STATION_PARCEL_SOURCE_UNAVAILABLE");}
    /**
     * At most 100 distinct exact held bindings, input order, all-or-nothing.
     * The existing effective caller authority and physical/current-held checks
     * remain mandatory. This additive reader does not authorize a new caller or
     * post-handover action: a future Driver/destination view still needs its
     * approved policy and live issued current-holder proof before integration.
     * S1 events/states are not interpreted as present custody or transport state.
     */
    default List<Label> labels(Access access,List<Binding> bindings){throw new IllegalStateException("STATION_PARCEL_SOURCE_UNAVAILABLE");}
    /**
     * At most100 distinct Dispatch-held bindings; preserve input order or fail the whole read.
     * The bounded assigned-Driver caller may get only its authorized Trip bindings;
     * current Dispatch custody is independently verified, never inferred from S1 metadata.
     * No PDF, owner/contact/price/Organization data or post-handover authority is implied.
     */
    List<Parcel> get(Access access, List<Binding> bindings);
    /**
     * Canonical exact barcode only; a located reference is rechecked by Dispatch before return.
     * The OPS-07.a assigned-Driver reuse above does not authorize arbitrary resolve/enumeration.
     */
    Optional<Binding> resolve(Access access, String barcode);
}

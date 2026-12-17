package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;

/**
 * Trusted Workflow proof for CUR-07 designation only. It cannot issue a request,
 * approve a return, transfer custody or identify the T14 final destination.
 * Keep private checks on the original connection and thread through commit.
 */
public interface HandbackDesignationEvidence {
    /** Issuer must verify the operation, actor, current permissions and non-COD cohort. */
    void requireCurrent(Object resource);

    /**
     * Resolve from the effective Dispatch assignment, not from client data or the original
     * release site. Require this exact Shipment/Parcel, assignment revision, assigned Courier,
     * original release movement, current physical holder and custody version. For attempt two,
     * verify the retained assignment lineage under the same locks. Reject delivered or accepted
     * POD, conflicting reattempts, superseded attempts and partial or unavailable evidence.
     */
    Revision requireAssignedStation(Object resource, Release release, Revision attempt, Revision history);

    /** Network must independently attest the same Station, active version and receiving capability. */
    void requireReceivingStation(Object resource, Revision station);
}

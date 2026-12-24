package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackDesignationEvidence;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import java.util.function.Function;

/** BC-077. Bind the effective assignment to a current receiving Station, never to a client choice. */
public interface HandbackStations {
    interface Admission {
        <T> T withCurrent(DeliveryAssignments.CourierAccess courier,java.util.UUID station,
                         Function<Assignments,T> work);
    }
    interface Assignments {
        /** The owning issuer retains IAM, operation and non-COD cohort checks through commit. */
        void requireCurrent(Object resource);

        /** Same obligations as HandbackDesignationEvidence.requireAssignedStation, including attempt two.
         * Retain independent evidence, holder and assignment checks after this callback expires. */
        Revision requireAssignedStation(Object resource, Release release, Revision attempt, Revision history);

        /** Only for the locked, approved first failure after Orders proves expiry.
         * This method never authorizes a new attempt or a Station receipt. */
        default HandbackDesignationEvidence.SuccessorStation requireExpiredStation(Object resource,
                HandbackRequestReads.Item original, Revision approval, Revision history) {
            throw new IllegalStateException("HANDBACK_ASSIGNMENT_UNAVAILABLE");
        }
    }

    /** Within the admitted transaction, before taking holder locks. Run Orders designation in this callback. */
    <T> T with(Assignments assignments, Function<HandbackDesignationEvidence, T> designation);
}

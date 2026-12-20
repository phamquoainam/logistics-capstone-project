package com.elogistic.backend.finance.api;

import java.util.UUID;

/**
 * Internal proof for a locked V91 collection under a current remittance operation.
 * The reference comes exclusively from Finance. No native receipt recovery, raw POD,
 * delivery authority or Station grant can be issued by this port.
 */
@FunctionalInterface
public interface RemittanceDeliveryEvidence {
    interface Access {
        void requireCurrent(Object resource, String environment, UUID courier, UUID shipment,
                            UUID attempt, UUID obligation);
    }

    CourierCodCollections.CompletedLoad requireCompleted(Access access, UUID courier, UUID shipment,
                                                         UUID attempt, UUID obligation);
}

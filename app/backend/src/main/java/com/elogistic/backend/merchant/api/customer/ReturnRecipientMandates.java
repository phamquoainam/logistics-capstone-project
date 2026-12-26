package com.elogistic.backend.merchant.api.customer;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Dedicated Business return authority; outgoing handover and organization roles never replace it. */
public interface ReturnRecipientMandates {
    record Selection(UUID accountId, UUID membershipId, UUID organizationId, UUID facilityId,
                     UUID shipmentId, UUID actionId, long actionRevision) {
        public Selection {
            for (var id : new UUID[]{accountId,membershipId,organizationId,facilityId,shipmentId,actionId})
                if (id==null || id.equals(new UUID(0,0))) throw new IllegalArgumentException("RETURN_RECIPIENT_SCOPE_REQUIRED");
            if (actionRevision!=2) throw new IllegalArgumentException("RETURN_APPROVAL_REQUIRED");
        }
        @Override public String toString() { return "ReturnRecipientSelection[redacted]"; }
    }
    record Mandate(UUID id, long authorityVersion, UUID membershipId, Instant validUntil) {
        public Mandate { Objects.requireNonNull(id); Objects.requireNonNull(membershipId); Objects.requireNonNull(validUntil); }
        @Override public String toString() { return "ReturnRecipientMandate[redacted]"; }
    }
    interface Access {
        /** Current authenticated recipient, never a request body account. */
        UUID accountId();
        /** Owning workflow retains private Identity and approved Orders guards through commit.
         * This public callback may expire after its admission returns. */
        void requireCurrent(Object resource, Selection selection);
    }
    interface View {
        Mandate requireCurrent(Object resource);
    }
    /** Same physical transaction. No issuance, grant, physical receipt or custody mutation. */
    <T> T withCurrent(Access access, Selection selection, Function<View,T> work);
}

package com.elogistic.backend.identity.api.customer;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Worker-only current Customer metadata, never a human admission, recipient
 * authority, session/purpose issuer or account-discovery API. The owning source
 * must prove each exact referenced subject on the real shared transaction. */
public interface CustomerRecipientEligibility {
    interface References {
        void requireCurrent(Object physicalTransactionResource);
        void requireReferenced(UUID accountId);
    }
    record Subject(UUID accountId,boolean eligible,long securityVersion) {
        @Override public String toString(){return "CustomerRecipientSubject[redacted]";}
    }
    interface View {
        List<Subject> subjects();
        void requireCurrent(Object physicalTransactionResource);
        default boolean eligibleAccount(UUID accountId) {
            return subjects().stream().filter(s->s.accountId().equals(accountId)).findFirst().orElseThrow(Unavailable::new).eligible();
        }
    }
    /** One to100 distinct exact references; input order, all-or-nothing proof.
     * Logged-out active/verified Customers remain eligible. Consumers separately
     * authorize current Shipment/initial Business Owner/facility membership. */
    <T>T read(References references,List<UUID> accountIds,Function<View,T> work);
    final class Unavailable extends RuntimeException {
        public Unavailable(){super("CUSTOMER_RECIPIENT_SOURCE_UNAVAILABLE");}
    }
}

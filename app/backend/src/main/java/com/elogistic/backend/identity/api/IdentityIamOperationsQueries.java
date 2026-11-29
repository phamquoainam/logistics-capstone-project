package com.elogistic.backend.identity.api;

import java.time.Instant;
import java.util.*;

/** D7 read-only ordinary target operations; never proof, destination, reason or provider content. */
public interface IdentityIamOperationsQueries {
    record Query(UUID requestId,UUID accountId,String from,String to,String type,String before,Integer limit) {}
    record Invitation(Instant createdAt,Instant expiresAt,String status,int attempts,Instant nextAttemptAt,String lastOutcome,Instant finishedAt) {}
    record Delivery(UUID accountId,Instant observedAt,String coverage,Invitation invitation) {}
    record Event(UUID id,String type,Instant occurredAt) {}
    record Page(UUID accountId,String scope,List<Event> items,String nextCursor) {
        public Page {items=List.copyOf(items);}
    }
    Delivery invitationDelivery(UUID accountId,UUID requestId);
    /** Admission-only preflight; no source payload or success read audit. Every actual read rechecks. */
    void requireTarget(UUID accountId,UUID requestId);
    Page ownAdministrationEvents(Query query);
}

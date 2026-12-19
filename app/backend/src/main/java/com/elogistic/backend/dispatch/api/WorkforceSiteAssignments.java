package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Dispatch owns assignment facts. Workflow maps an issued SYSTEM workforce callback. */
public interface WorkforceSiteAssignments {
    interface Access {
        UUID actorId();UUID realmId();UUID operationId();UUID accountId();UUID assignmentId();
        String purpose();String environment();void requireCurrent(Object physicalTransactionResource);
    }
    record GrantInput(UUID siteId,String permission,Instant effectiveFrom,Instant effectiveTo) {}
    record Grant(UUID id,UUID accountId,UUID siteId,String permission,String state,Instant effectiveFrom,Instant effectiveTo,long version) {}
    List<Grant> list(Access access);
    Grant grant(Access access,GrantInput input);
    /** Check the original COD grant and the current Station. This path must never issue a new grant. */
    void verifyCodReplay(Access access, GrantInput original);
    static boolean codPermission(String permission) {
        return "COD_COLLECTION_READ".equals(permission) || "COD_COLLECTION_CONFIRM".equals(permission);
    }
    Grant revoke(Access access,long expectedVersion);
    enum Code { AUTHORITY_REQUIRED,RESOURCE_NOT_FOUND,VALIDATION_FAILED,PRECONDITION_STALE,STATE_CONFLICT,SERVICE_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;public Failure(Code code){super(code.name());this.code=code;}public Code code(){return code;}
    }
}

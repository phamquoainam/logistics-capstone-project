package com.elogistic.backend.identity.api;

import java.util.UUID;
import java.util.function.Function;

/** SYSTEM IAM authority for M0 workforce commands. Contexts are issued only inside execute. */
public interface StaffAdministration {
    interface Context {
        UUID actorId();UUID sessionId();UUID realmId();UUID requestId();UUID targetId();
        long securityVersion();String environment();void requireCurrent();
    }
    <T>T execute(UUID requestId,UUID targetId,Function<Context,T> work);
    <T>T execute(UUID targetId,Function<Context,T> work);
    void requireCurrent(Context context,Object physicalTransactionResource);
    enum Code{SESSION_INVALID,AUTHORITY_REQUIRED,RESOURCE_NOT_FOUND,VALIDATION_FAILED,INVALID_ACCOUNT_STATE,IDENTITY_CONFLICT,IDEMPOTENCY_CONFLICT,PRECONDITION_REQUIRED,PRECONDITION_STALE,RATE_LIMITED,SERVICE_UNAVAILABLE}
    final class Failure extends RuntimeException{
        private final Code code;public Failure(Code code){super(code.name());this.code=code;}public Code code(){return code;}
    }
}

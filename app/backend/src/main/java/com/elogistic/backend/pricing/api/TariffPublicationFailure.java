package com.elogistic.backend.pricing.api;

public final class TariffPublicationFailure extends RuntimeException {
    public enum Code {
        VALIDATION_FAILED, PILOT_DISABLED, DEPENDENCY_UNAVAILABLE, RESOURCE_NOT_FOUND, PRECONDITION_STALE,
        IDEMPOTENCY_CONFLICT, ALREADY_PUBLISHED, EFFECTIVE_DATE_CONFLICT
    }
    private final Code code;
    public TariffPublicationFailure(Code code) { super(code.name()); this.code = code; }
    public Code code() { return code; }
}

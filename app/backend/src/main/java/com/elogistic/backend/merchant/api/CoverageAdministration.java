package com.elogistic.backend.merchant.api;

import com.elogistic.backend.identity.api.admin.AdminCommandContext;
import java.time.Instant;
import java.util.*;

/** ADR-0026 versioned LOCAL/TEST network coverage; never a tariff, Quote or booking mutation. */
public interface CoverageAdministration {
    record Configuration(String datasetVersion,String serviceCode,String fromAreaCode,String toAreaCode,UUID originSiteId,UUID destinationSiteId,UUID linkId,Instant effectiveFrom,Instant effectiveTo){}
    record Receipt(UUID operationId,UUID targetId,String operation,long committedVersion,String outcome,boolean replayed){}
    Receipt create(AdminCommandContext actor,UUID key,Configuration input,String reason);
    Receipt publish(AdminCommandContext actor,UUID key,UUID coverage,long expectedVersion,String reason);
    /** Absent/disabled coverage gives no receipt; current Network authority is still required first. */
    Optional<Receipt> findReceipt(AdminCommandContext actor,UUID key);
    enum Code {AUTHORITY_REQUIRED,VALIDATION_FAILED,RESOURCE_NOT_FOUND,PRECONDITION_STALE,STATE_CONFLICT,IDEMPOTENCY_CONFLICT,RESOURCE_IN_USE,SERVICE_UNAVAILABLE}
    final class Failure extends RuntimeException {private final Code code;public Failure(Code code){super(code.name());this.code=code;}public Code code(){return code;}}
}

package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.workflow.internal.CourierCodPending;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Native detail and exact original-command result only. Never serialize a domain
 * receipt, a custody proof, a POD, a credential or the idempotency key. */
final class CourierCodResponse {
    private CourierCodResponse() {}

    record Amount(UUID assignmentId, long assignmentVersion, UUID shipmentId, List<UUID> parcelIds,
                  UUID obligationId, long obligationVersion, long expectedVnd, String currency,
                  String method, String policyVersion, UUID attemptId, Long attemptVersion) {
        @Override public String toString() { return "CodAmount[redacted]"; }
    }

    record Receipt(UUID collectionId, String collectedAt, UUID assignmentId, long assignmentVersion,
                   UUID shipmentId, UUID obligationId, long obligationVersion, UUID attemptId,
                   long attemptVersion, long receivedVnd, String currency, String method) {
        @Override public String toString() { return "CodReceipt[redacted]"; }
    }

    static ResponseEntity<Amount> detail(CourierCodPending.Detail detail) {
        if (detail.result() instanceof Unavailable reason) {
            if (reason == Unavailable.INCOMPLETE) throw problem(409, "COD_INCOMPLETE_DELIVERY");
            throw problem(503, "SOURCE_UNAVAILABLE");
        }
        if (!(detail.result() instanceof Pending pending)) throw problem(503, "SOURCE_UNAVAILABLE");
        var terms = pending.terms();
        var assignment = pending.delivery().assignment();
        var attempt = detail.attempt();
        var amount = new Amount(assignment.id(), assignment.version(), terms.shipmentId(),
                terms.bookedParcelIds(), terms.obligation().id(), terms.obligation().version(),
                terms.expected().minorUnits(), terms.expected().currency(), pending.method().name(),
                terms.policyVersion(), attempt.map(Reference::id).orElse(null),
                attempt.map(Reference::version).orElse(null));
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .eTag("\"" + amount.obligationVersion() + "\"").body(amount);
    }

    /** Use only after current CONFIRM authorization and the original transaction commit.
     * Always compare the full submitted binding, even on a recovered successful receipt. */
    static ResponseEntity<Receipt> receipt(CourierCodSubmission submitted, Result authorized) {
        var receipt = submitted.requireReplay(authorized);
        var original = receipt.original();
        var terms = original.terms();
        var assignment = original.delivery().assignment();
        var attempt = original.evidence().attempt();
        var result = new Receipt(receipt.collectionId(), receipt.collectedAt().toString(),
                assignment.id(), assignment.version(), terms.shipmentId(), terms.obligation().id(),
                terms.obligation().version(), attempt.id(), attempt.version(),
                original.cash().received().minorUnits(), original.cash().received().currency(),
                original.method().name());
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
    }
}

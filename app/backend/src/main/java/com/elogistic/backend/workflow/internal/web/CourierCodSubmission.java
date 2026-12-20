package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;

/** Shared closed request for collection and original-key recovery. All identifiers
 * are preconditions, never proof of admission, custody, delivery or accepted POD. */
final class CourierCodSubmission implements Submission {
    private final UUID key, shipment;
    private final Reference assignment, obligation, attempt;
    private final long receivedVnd;
    private final Map<UUID, UUID> pods;
    private static final Set<String> FIELDS = Set.of("assignmentVersion", "obligationId", "attemptId",
            "attemptVersion", "receivedVnd", "delivered", "cashConfirmed", "pods");

    private CourierCodSubmission(UUID key, UUID shipment, Reference assignment, Reference obligation,
                                 Reference attempt, long receivedVnd, Map<UUID, UUID> pods) {
        this.key = key;
        this.shipment = shipment;
        this.assignment = assignment;
        this.obligation = obligation;
        this.attempt = attempt;
        this.receivedVnd = receivedVnd;
        this.pods = Map.copyOf(pods);
    }

    static CourierCodSubmission parse(String assignmentId, String shipmentId, HttpServletRequest request) {
        UUID original = CourierDeliveryCompletionHttp.key(request);
        long revision = expected(request);
        var input = body(request, FIELDS);
        for (String field : Set.of("delivered", "cashConfirmed")) {
            var value = input.get(field);
            if (!value.isBoolean() || !value.asBoolean()) throw problem(400, "VALIDATION_FAILED");
        }
        var items = input.get("pods");
        if (!items.isArray() || items.isEmpty()) throw problem(400, "VALIDATION_FAILED");
        var bindings = new HashMap<UUID, UUID>();
        var seen = new HashSet<UUID>();
        for (var item : items) {
            if (!item.isObject() || !item.propertyNames().equals(Set.of("parcelId", "podId")))
                throw problem(400, "VALIDATION_FAILED");
            UUID parcel = uuid(text(item.get("parcelId")));
            UUID pod = uuid(text(item.get("podId")));
            if (!seen.add(pod) || bindings.putIfAbsent(parcel, pod) != null)
                throw problem(400, "VALIDATION_FAILED");
        }
        return new CourierCodSubmission(original, uuid(shipmentId),
                new Reference(uuid(assignmentId), integer(input.get("assignmentVersion"))),
                new Reference(uuid(text(input.get("obligationId"))), revision),
                new Reference(uuid(text(input.get("attemptId"))), integer(input.get("attemptVersion"))),
                integer(input.get("receivedVnd")), bindings);
    }

    long assignmentVersion() { return assignment.version(); }
    @Override public UUID key() { return key; }
    @Override public Reference obligation() { return obligation; }

    /** Input is an already authorized original-key lookup, never a fresh pending load.
     * Do not issue a second command or ask for previously consumed custody on replay. */
    Recorded requireReplay(Result recovered) {
        if (!(recovered instanceof Recorded receipt)) throw problem(503, "SOURCE_UNAVAILABLE");
        var original = receipt.original();
        if (!key.equals(original.key())) throw problem(503, "SOURCE_UNAVAILABLE");
        try {
            if (original.equals(bind(original.terms(), original.delivery(), original.evidence()))) return receipt;
        } catch (CustomerProfileHttp.HttpProblem mismatch) {
            if (mismatch.status != 409 && mismatch.status != 412) throw mismatch;
        }
        throw problem(409, "IDEMPOTENCY_CONFLICT");
    }

    /** Match server facts before Finance independently locks and compares the obligation. */
    @Override public Confirmation bind(Terms terms, Delivery actual, Evidence accepted) {
        if (!shipment.equals(terms.shipmentId()) || !assignment.equals(actual.assignment())
                || !obligation.equals(terms.obligation()) || !attempt.equals(accepted.attempt()))
            throw problem(412, "PRECONDITION_STALE");
        if (pods.size() != accepted.pods().size() || accepted.pods().size() != actual.parcels().size()
                || accepted.pods().stream().anyMatch(p -> !p.podId().equals(pods.get(p.parcelId()))
                    || !actual.courierId().equals(p.courierId()) || !assignment.equals(p.assignment())))
            throw problem(412, "PRECONDITION_STALE");
        if (receivedVnd != terms.expected().minorUnits()) throw problem(409, "COD_AMOUNT_MISMATCH");
        return new Confirmation(key, terms, actual,
                new CashAcknowledgement(new Money(receivedVnd, "VND"), true), accepted);
    }

    @Override public String toString() { return "CourierCodSubmission[redacted]"; }
}

package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CodCorrections.Offer;
import com.elogistic.backend.finance.api.CodCorrections.Receipt;
import com.elogistic.backend.finance.api.CodCorrections.Step;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Line;
import java.util.Optional;
import java.util.UUID;

/** Only for a locked, open V97 case with verified V96 evidence. No balance or period is changed here. */
public record CodCorrectionCase(UUID id, UUID sourceRef, Line original, UUID cashier,
                                Optional<UUID> verifiedExcessOwner) {
    public CodCorrectionCase {
        var submission = original.submission().orElseThrow(CodCorrectionCase::invalid);
        var count = original.count().orElseThrow(CodCorrectionCase::invalid);
        if (id == null || id.equals(new UUID(0,0)) || cashier == null || cashier.equals(new UUID(0,0))
                || cashier.equals(submission.courier()) || verifiedExcessOwner == null
                || !count.discrepancy().orElseThrow(CodCorrectionCase::invalid).equals(sourceRef)
                || submission.dueVnd() != submission.declaredVnd()
                || count.acceptedVnd() != Math.min(count.countedVnd(),submission.dueVnd())) throw invalid();
        if (count.countedVnd() > submission.dueVnd()) {
            if (!verifiedExcessOwner.filter(submission.courier()::equals).isPresent()) throw invalid();
        } else if (verifiedExcessOwner.isPresent()) throw invalid();
    }

    public UUID actor(Step step) {
        return switch (step) {
            case SUBMIT_SHORTAGE, ACK_EXCESS -> original.collection().courier();
            case ACCEPT_SHORTAGE, ISSUE_EXCESS -> cashier;
        };
    }

    /** The caller verifies the committed predecessor's actor, shift and version on the same resource. */
    public Offer next(Optional<Receipt> predecessor) {
        boolean excess = verifiedExcessOwner.isPresent();
        long amount = (excess ? original.excessVnd() : original.outstandingVnd()).orElseThrow();
        var item = original.collection().collection();
        var first = new Offer(id,1,item,amount,excess ? Step.ISSUE_EXCESS : Step.SUBMIT_SHORTAGE);
        if (predecessor.isEmpty()) return first;
        if (!first.equals(predecessor.get().item())) throw invalid();
        return new Offer(id,1,item,amount,excess ? Step.ACK_EXCESS : Step.ACCEPT_SHORTAGE);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Inconsistent correction evidence");
    }

    @Override public String toString() { return "CorrectionCase[redacted]"; }
}

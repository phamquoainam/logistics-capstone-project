package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Collection;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Count;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Line;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Submission;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.asOf;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CodRemittanceComparisonTests {
    private final CodReconciliationDay day = new CodReconciliationDay(LocalDate.of(2026, 12, 18),
            ZoneId.of("Asia/Ho_Chi_Minh"));
    private final EvidenceTime time = new EvidenceTime(day.start(), day.start());
    private final EvidenceTime late = new EvidenceTime(day.start(), day.cutoff());
    private final UUID org = randomUUID();
    private final UUID courier = randomUUID();
    private final UUID request = randomUUID();
    private final Collection cash = collection(time);

    private Collection collection(EvidenceTime at) {
        return new Collection(org, randomUUID(), randomUUID(), randomUUID(), courier, 100, at);
    }

    private Submission submission(Collection c, long declared, EvidenceTime at) {
        return new Submission(request, c.collection(), courier, 100, declared, at);
    }

    private Count count(Collection c, long counted, long accepted, boolean issue, EvidenceTime at) {
        return new Count(randomUUID(), request, c.collection(), counted, accepted,
                issue ? Optional.of(randomUUID()) : Optional.empty(), at);
    }

    private Line compare(Collection c, long declared, Count receipt) {
        return asOf(day, org, c, Optional.of(submission(c, declared, time)), Optional.of(receipt)).orElseThrow();
    }

    @Test
    void retainsOnlyOriginalBoundReceiptsAndRedactsFinancialReferences() {
        var receipt = count(cash, 100, 100, false, time);
        var line = compare(cash, 100, receipt);
        assertEquals(receipt, line.count().orElseThrow());
        assertTrue(line.amountsAgree());
        assertEquals(Optional.of(0L), line.outstandingVnd());
        assertEquals(Optional.of(0L), line.excessVnd());
        assertFalse(line.toString().contains(request.toString()));
        assertFalse(line.toString().contains(courier.toString()));
    }

    @Test
    void sameBatchShortageAndExcessNeverCancelAcrossShipments() {
        var other = collection(time);
        var shortItem = compare(cash, 100, count(cash, 80, 80, true, time));
        var extraItem = compare(other, 100, count(other, 120, 100, true, time));
        assertFalse(shortItem.amountsAgree());
        assertFalse(extraItem.amountsAgree());
        assertEquals(Optional.of(20L), shortItem.outstandingVnd());
        assertEquals(Optional.of(20L), extraItem.excessVnd());
        assertEquals(Optional.of(0L), extraItem.outstandingVnd());
        assertThrows(IllegalArgumentException.class, () -> compare(other, 100, shortItem.count().orElseThrow()));
    }

    @Test
    void declarationConflictAndPartialCreditRequireAnIdentifiedDiscrepancy() {
        assertFalse(compare(cash, 99, count(cash, 100, 100, true, time)).amountsAgree());
        assertThrows(IllegalArgumentException.class, () -> compare(cash, 99, count(cash, 100, 100, false, time)));
        assertThrows(IllegalArgumentException.class, () -> compare(cash, 100, count(cash, 100, 90, false, time)));
        assertThrows(IllegalArgumentException.class, () -> compare(cash, 100, count(cash, 100, 100, true, time)));
    }

    @Test
    void noInventedZeroOrDisclosureBeforeRecordingAtLocalMidnight() {
        assertTrue(asOf(day, org, collection(late), Optional.empty(), Optional.empty()).isEmpty());
        var s = Optional.of(submission(cash, 100, late));
        var r = Optional.of(count(cash, 100, 100, false, late));
        var waiting = asOf(day, org, cash, s, r).orElseThrow();
        assertTrue(waiting.submission().isEmpty());
        assertTrue(waiting.count().isEmpty());
        assertTrue(waiting.outstandingVnd().isEmpty());
        assertFalse(waiting.amountsAgree());
        var submitted = compare(cash, 100, r.orElseThrow());
        assertTrue(submitted.submission().isPresent());
        assertTrue(submitted.count().isEmpty());
        assertFalse(submitted.amountsAgree());
        var next = new CodReconciliationDay(day.date().plusDays(1), day.zone());
        assertTrue(asOf(next, org, cash, s, r).orElseThrow().amountsAgree());
    }

    @Test
    void rejectsForeignMerchantCourierRequestAndUnboundCount() {
        var s = Optional.of(submission(cash, 100, time));
        var r = Optional.of(count(cash, 100, 100, false, time));
        assertThrows(IllegalArgumentException.class, () -> asOf(day, randomUUID(), cash, s, r));
        var other = new Submission(request, cash.collection(), randomUUID(), 100, 100, time);
        assertThrows(IllegalArgumentException.class, () -> asOf(day, org, cash, Optional.of(other), r));
        assertThrows(IllegalArgumentException.class, () -> asOf(day, org, cash, Optional.empty(), r));
        var wrong = new Count(randomUUID(), randomUUID(), cash.collection(), 100, 100, Optional.empty(), time);
        assertThrows(IllegalArgumentException.class, () -> compare(cash, 100, wrong));
    }

    @Test
    void rejectsOverCreditWrongDueAndOutOfOrderEvents() {
        assertThrows(IllegalArgumentException.class, () -> count(cash, 1, 2, true, time));
        assertThrows(IllegalArgumentException.class, () -> compare(cash, 100, count(cash, 101, 101, true, time)));
        var wrong = new Submission(request, cash.collection(), courier, 99, 99, time);
        assertThrows(IllegalArgumentException.class, () -> asOf(day, org, cash, Optional.of(wrong), Optional.empty()));
        var early = new EvidenceTime(day.start().minusSeconds(1), day.start());
        assertThrows(IllegalArgumentException.class, () -> compare(cash, 100, count(cash, 100, 100, false, early)));
    }
}

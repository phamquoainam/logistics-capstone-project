package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CounterIntakeReview;
import com.elogistic.backend.dispatch.api.CounterIntakeReview.*;
import com.elogistic.backend.orders.api.CounterBookingReads.Booking;
import com.elogistic.backend.orders.api.CounterBookingReads.Revision;
import java.util.UUID;

/** Read-only J3 projection. Admission and custody remain the responsibility of the owning workflow. */
final class CounterIntakeWorkflow {
    private CounterIntakeWorkflow() {}

    static Result review(Object resource, Selection selected, Evidence evidence, CounterIntakeDocuments documents) {
        if (documents == null) return Result.UNAVAILABLE;
        return CounterIntakeReview.check(resource, selected, evidence, (initial, projection) -> {
            var scope = selected.scope();
            CounterIntakeDocuments.Admission admission = (physical, issued, key) -> {
                if (physical != resource || !scope.equals(issued) || !selected.paymentKey().equals(key))
                    throw new IllegalStateException("COUNTER_SOURCE_SCOPE_CHANGED");
                if (!CounterIntakeReview.stillCurrent(physical, selected, initial, evidence))
                    throw new IllegalStateException("COUNTER_ADMISSION_CHANGED");
            };
            documents.read(resource, admission, scope, selected.paymentKey(), initial.observedAt(), docs -> {
                projection.accept(new Documents() {
                    @Override public Booking booking(Revision transaction) { return docs.booking(); }
                    @Override public ConsumedQuote consumed(Revision transaction, UUID quote) {
                        var consumed = docs.quote();
                        return new ConsumedQuote(scope.transaction(), scope.counter(), consumed.quote(),
                                consumed.consumedBy(), consumed.amountVnd());
                    }
                    @Override public CashReceipt cashReceipt(Revision transaction, UUID paymentKey) {
                        var paid = docs.receipt();
                        return new CashReceipt(paid.receiptId(), paid.originalKey(), scope.transaction(), scope.counter(),
                                paid.quote(), paid.shipment(), paid.receivedVnd(), paid.committedAt());
                    }
                });
                return null;
            });
        });
    }
}

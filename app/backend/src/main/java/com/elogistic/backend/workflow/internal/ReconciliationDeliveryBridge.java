package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads;
import java.util.List;
import java.util.Objects;

/** Not registered. No conversion from Courier session or Mobile data to Finance authority. */
final class ReconciliationDeliveryBridge implements ReconciliationDeliveryEvidence {
    private final CodReconciliationDeliveryReads orders;

    ReconciliationDeliveryBridge(CodReconciliationDeliveryReads orders) {
        this.orders = Objects.requireNonNull(orders);
    }

    static PendingReads pending(CodReconciliationDeliveryReads.PendingReads source) {
        Objects.requireNonNull(source);
        return access -> source.requirePending(resource -> {
            var due = access.requireCurrent(resource);
            return new CodReconciliationDeliveryReads.Pending(due.organization(),due.shipment(),
                    due.obligation(),due.quote(),due.bookingKey(),due.personalAccount());
        });
    }

    @Override public List<Time> verify(Access access) {
        var facts = orders.requireCollected(resource -> {
            var receipt = access.requireCurrent(resource);
            return new CodReconciliationDeliveryReads.Collection(receipt.organization(), receipt.shipment(),
                    receipt.obligation(), receipt.collection(), receipt.group(), receipt.courier(), receipt.collectedAt(),
                    receipt.items().stream().map(i -> new CodReconciliationDeliveryReads.Item(
                            i.parcel(), i.attempt(), i.pod())).toList(), receipt.personalAccount());
        });
        return facts.stream().map(row -> new Time(row.parcel(), row.deliveredAt(),
                row.terminalRecordedAt().isAfter(row.deliveryRecordedAt())
                        ? row.terminalRecordedAt() : row.deliveryRecordedAt(),
                row.podAcceptedAt(), row.podRecordedAt())).toList();
    }
}

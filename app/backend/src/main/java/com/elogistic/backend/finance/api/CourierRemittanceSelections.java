package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Two bounded reads under current SUBMIT authority. A cursor never conveys a grant. */
public interface CourierRemittanceSelections {
    int PAGE_SIZE = 25;

    record Choice(Reference shift, Reference assignment) {
        @Override public String toString() { return "Choice[redacted]"; }
    }

    record OpenShift(Choice choice, Instant startsAt, Instant endsAt) {
        @Override public String toString() { return "OpenShift[redacted]"; }
    }

    record Page(List<OpenShift> shifts, List<UUID> collectionIds, Optional<UUID> next) {
        public Page {
            shifts = List.copyOf(shifts);
            collectionIds = List.copyOf(collectionIds);
        }
        @Override public String toString() { return "Page[redacted]"; }
    }

    Page select(RemittanceAccess access, UUID courier, UUID station, Optional<Choice> selected, Optional<UUID> after);
}

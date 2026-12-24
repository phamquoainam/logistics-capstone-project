package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Projection after source locks. The owning readers retain independent private commit checks. */
final class ReturnHandoverView implements View {
    private final Object resource;
    private final Thread issuer = Thread.currentThread();
    private final Revision reference;
    private final Access access;
    private final Result result;
    private final Runnable verifySource;
    private boolean open = true;

    private ReturnHandoverView(Object resource, Revision reference, Access access, Result result, Runnable verifySource) {
        this.resource = Objects.requireNonNull(resource);
        this.reference = Objects.requireNonNull(reference);
        this.access = Objects.requireNonNull(access);
        this.result = Objects.requireNonNull(result);
        this.verifySource = Objects.requireNonNull(verifySource);
        if (result instanceof Current c && !reference.equals(c.decision().authorization()))
            throw new IllegalStateException("STALE_RETURN_DECISION");
    }

    static <T> T project(Object resource, Revision reference, Access access, Result result, Runnable verifySource,
                         Function<View, T> projection) {
        var view = new ReturnHandoverView(resource, reference, access, result, verifySource);
        try {
            view.requireCurrent(resource);
            T response = projection.apply(view);
            view.requireCurrent(resource);
            return response;
        } finally {
            view.open = false;
        }
    }

    @Override public void requireCurrent(Object bound) {
        if (!open || Thread.currentThread() != issuer || resource != bound)
            throw new IllegalStateException("RETURN_VIEW_EXPIRED");
        access.requireCurrent(resource, reference);
        verifySource.run();
        if (result instanceof Current c) access.requireHandover(resource, c);
        access.requireCurrent(resource, reference);
    }

    @Override public Result result() {
        requireCurrent(resource);
        return result;
    }

    @Override public void requireExact(Object bound, Origin point, UUID verifiedRecipient, List<Binding> actual) {
        requireCurrent(bound);
        if (!(result instanceof Current c)) throw new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");
        var approved = c.decision();
        if (!approved.booking().origin().equals(point) || !c.recipient().accountId().equals(verifiedRecipient)
                || !approved.equals(new Decision(reference, approved.booking(), actual)))
            throw new SecurityException("RETURN_HANDOVER_MISMATCH");
        requireCurrent(bound);
    }
}

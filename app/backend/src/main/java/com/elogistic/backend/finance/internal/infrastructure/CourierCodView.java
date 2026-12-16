package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import java.util.Objects;
import java.util.function.Function;

/**
 * Projection of a locked Finance result. The issuer owns admission before lookup,
 * locks and private commit checks. The public callback cannot outlive this read.
 */
final class CourierCodView implements View {
    private final Thread issuer = Thread.currentThread();
    private final Object resource;
    private final Access access;
    private final Delivery requested;
    private final Result source;
    private final Runnable recheck;
    private boolean open = true;

    private CourierCodView(Object resource, Access access, Delivery requested, Result source, Runnable recheck) {
        this.resource = Objects.requireNonNull(resource);
        this.access = Objects.requireNonNull(access);
        this.requested = Objects.requireNonNull(requested);
        this.source = Objects.requireNonNull(source);
        this.recheck = Objects.requireNonNull(recheck);
    }

    static <T> T project(Object resource, Access access, Delivery requested, Result source,
                         Runnable recheck, Function<View, T> projection) {
        var view = new CourierCodView(resource, access, requested, source, recheck);
        try {
            view.requireCurrent(resource);
            T result = projection.apply(view);
            view.requireCurrent(resource);
            return result;
        } finally {
            view.open = false;
        }
    }

    @Override public void requireCurrent(Object physical) {
        if (Thread.currentThread() != issuer || !open || physical != resource)
            throw new IllegalStateException("COD_VIEW_EXPIRED");
        // Original receipts retain the confirmation scope even after custody has ended.
        var operation = source instanceof Recorded ? Operation.CONFIRM : Operation.READ;
        operation.requireScope(resource, access, requested);
        if (source instanceof Recorded receipt) {
            // Receipt recovery may follow the end of custody. Never substitute a new load.
            requireExact(receipt.original().delivery());
            access.requireReceipt(receipt);
        } else {
            if (source instanceof Pending pending) requireExact(pending.delivery());
            access.requireDelivery(requested);
        }
        recheck.run();
        operation.requireScope(resource, access, requested);
    }

    private void requireExact(Delivery delivery) {
        if (!requested.equals(delivery)) throw new IllegalStateException("COD_SCOPE_INVALID");
    }

    @Override public Result result() {
        requireCurrent(resource);
        return source;
    }
}

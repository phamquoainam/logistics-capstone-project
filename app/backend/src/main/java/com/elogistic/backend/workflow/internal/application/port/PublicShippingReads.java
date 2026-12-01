package com.elogistic.backend.workflow.internal.application.port;

import java.util.function.Supplier;

/** Composition-owned physical read-only transaction; not an Identity or write capability. */
public interface PublicShippingReads {
    <T> T read(Supplier<T> operation);
}

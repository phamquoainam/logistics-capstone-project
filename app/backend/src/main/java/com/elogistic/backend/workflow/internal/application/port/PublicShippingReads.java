package com.elogistic.backend.workflow.internal.application.port;

import java.util.function.Supplier;

/** Composition-owned physical read-only transaction; not an Identity or write capability. */
public interface PublicShippingReads {
    <T> T read(Supplier<T> operation);
    /** Server time from the same physical PostgreSQL snapshot, never a request parameter. */
    default <T>T readSnapshot(java.util.function.Function<java.time.Instant,T> operation){throw new IllegalStateException("PUBLIC_SNAPSHOT_UNAVAILABLE");}
}

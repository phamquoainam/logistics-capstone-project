package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.LinehaulTransport;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Two synchronous checkpoints on one owned packaged Main process and one original lease. */
final class RoutedLinehaulNativeHost implements AutoCloseable {
    interface Consumer {
        UUID beforeHandover(RoutedLinehaulNativeHost host, LinehaulHandover.RoutedWorkspace current) throws Exception;
        TransportKeys afterHandover(RoutedLinehaulNativeHost host, LinehaulTransport.RoutedWorkspace current) throws Exception;
    }

    @FunctionalInterface
    interface TransportKeyReader {
        Optional<UUID> read(LinehaulTransport.Operation operation) throws Exception;
    }

    record TransportKeys(UUID departure, UUID arrival) {
        TransportKeys {
            Objects.requireNonNull(departure);
            Objects.requireNonNull(arrival);
            if (departure.equals(arrival)) throw new IllegalArgumentException("DISTINCT_TRANSPORT_COMMAND_KEYS_REQUIRED");
        }
    }

    private final Thread owner = Thread.currentThread();
    private final CourierNativeHttpsPreparation prepared;
    private final BooleanSupplier alive;
    private final Instant originalUntil;
    private String login;
    private String password;
    private TransportKeyReader transportKeyReader;

    RoutedLinehaulNativeHost(CourierNativeHttpsPreparation prepared, BooleanSupplier alive, Instant originalUntil,
            String login, String password) {
        this.prepared = Objects.requireNonNull(prepared);
        this.alive = Objects.requireNonNull(alive);
        this.originalUntil = Objects.requireNonNull(originalUntil);
        this.login = Objects.requireNonNull(login);
        this.password = Objects.requireNonNull(password);
        requireCurrent();
    }

    static void validateConfiguration() throws Exception {
        String type = System.getProperty("test.reroute.native-consumer", "");
        if (type.isBlank()) return;
        if (!type.startsWith(RoutedLinehaulNativeHost.class.getPackageName() + ".")
                || !Boolean.getBoolean("test.reroute.handover-full-main")
                || !Boolean.getBoolean("test.reroute.transport-full-main")
                || !Boolean.getBoolean("test.pod.full-application")
                || System.getProperty("test.pod.native-host-prepared", "").isBlank()) {
            throw new IllegalArgumentException("OWNED_ROUTED_NATIVE_CONSUMER_AND_PREPARED_MAIN_REQUIRED");
        }
        CourierNativeOpsWebHost.verifyExpectedEntry(Path.of("../../app/frontend/web"));
    }

    static Consumer configured() throws Exception {
        validateConfiguration();
        String type = System.getProperty("test.reroute.native-consumer", "");
        return type.isBlank() ? null : Class.forName(type).asSubclass(Consumer.class).getDeclaredConstructor().newInstance();
    }

    void requireCurrent() {
        prepared.requireCurrent();
        if (Thread.currentThread() != owner || login == null || !alive.getAsBoolean() || !Instant.now().isBefore(originalUntil)) {
            throw new IllegalStateException("ROUTED_NATIVE_HOST_CLOSED");
        }
    }

    TransportKeys collectTransport(Consumer consumer, LinehaulTransport.RoutedWorkspace start,
            TransportKeyReader reader) throws Exception {
        requireCurrent();
        transportKeyReader = Objects.requireNonNull(reader);
        try {
            var keys = Objects.requireNonNull(consumer.afterHandover(this, start));
            requireCurrent();
            return keys;
        } finally {
            transportKeyReader = null;
        }
    }

    /** Recover only original committed keys from this callback's TEST fixture. */
    Optional<UUID> recoverTransportKey(LinehaulTransport.Operation operation) throws Exception {
        requireCurrent();
        if (transportKeyReader == null) throw new IllegalStateException("TRANSPORT_CALLBACK_REQUIRED");
        var key = transportKeyReader.read(Objects.requireNonNull(operation));
        requireCurrent();
        return key;
    }

    URI origin() { requireCurrent(); return prepared.origin; }
    Path publicDescriptor() { requireCurrent(); return prepared.descriptor; }
    Path publicCertificate() { requireCurrent(); return prepared.directory.resolve("server-cert.pem"); }
    Instant originalAuthorityUntil() { requireCurrent(); return originalUntil; }
    CourierNativeHttpsHost.Credentials credentials() {
        requireCurrent();
        return new CourierNativeHttpsHost.Credentials(login, password);
    }

    @Override public String toString() { return "RoutedLinehaulNativeHost[redacted]"; }
    @Override public void close() {
        login = null;
        password = null;
    }
}

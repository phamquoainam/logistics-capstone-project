package com.elogistic.backend.identity.internal.infrastructure;

import java.net.URI;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Auth-only owning Source/Test capability. No business workspace or manufactured Trip context. */
final class CourierNativeAuthOnlyHttpsHost implements AutoCloseable {
    @FunctionalInterface interface Consumer {void accept(CourierNativeAuthOnlyHttpsHost host)throws Exception;}
    private final Thread owner=Thread.currentThread();
    private final CourierNativeHttpsPreparation prepared;
    private final BooleanSupplier alive;
    private final CourierNativeIdentityControl identity;
    private String login,password;private boolean closed;
    CourierNativeAuthOnlyHttpsHost(CourierNativeHttpsPreparation prepared,String login,String password,BooleanSupplier alive,
        Instant originalUntil,CourierNativeIdentityControl identity)throws Exception{
        this.prepared=Objects.requireNonNull(prepared);this.login=Objects.requireNonNull(login);this.password=Objects.requireNonNull(password);
        this.alive=Objects.requireNonNull(alive);this.identity=Objects.requireNonNull(identity);
        if(!alive.getAsBoolean())throw new IllegalStateException("AUTH_NATIVE_MAIN_PROCESS_REQUIRED");
        prepared.ready(originalUntil);
    }
    void requireCurrent(){prepared.requireCurrent();if(closed||Thread.currentThread()!=owner||!alive.getAsBoolean())throw new IllegalStateException("AUTH_NATIVE_HOST_CLOSED");}
    static final String REFRESH_LOG = "com.elogistic.backend.identity.courier.refresh";
    static final String CONSOLE_PATTERN = "%level %logger %msg%n";
    record RefreshCounts(long posts, long unauthorized, long completed) {}

    RefreshCounts refreshCounts() throws IOException {
        requireCurrent();
        var counts = readCounts(prepared.directory.resolve("full-backend-private.log"));
        requireCurrent();
        return counts;
    }

    // The owner can observe a request in flight. Never synthesize a zero from a missing trace.
    static RefreshCounts readCounts(Path diagnostic) throws IOException {
        if (!Files.isRegularFile(diagnostic, LinkOption.NOFOLLOW_LINKS)
            || Files.size(diagnostic) > 16 * 1024 * 1024) throw invalidTrace();
        String trace = Files.readString(diagnostic);
        if (!trace.endsWith("\n")) throw invalidTrace();
        String prefix = "TRACE " + REFRESH_LOG + " ";
        boolean ready = false;
        long posts = 0, unauthorized = 0, completed = 0;
        for (String line : trace.lines().toList()) {
            if (!line.startsWith(prefix)) continue;
            String event = line.substring(prefix.length());
            if (!ready && !"READY".equals(event)) throw invalidTrace();
            switch (event) {
                case "READY" -> { if (ready) throw invalidTrace(); ready = true; }
                case "START" -> posts++;
                case "UNAUTHORIZED" -> { unauthorized++; completed++; }
                case "FINISH" -> completed++;
                default -> throw invalidTrace();
            }
            if (completed > posts) throw invalidTrace();
        }
        if (!ready) throw invalidTrace();
        return new RefreshCounts(posts, unauthorized, completed);
    }
    private static IllegalStateException invalidTrace() {
        return new IllegalStateException("AUTH_ONLY_REFRESH_TRACE_UNAVAILABLE");
    }
    URI origin(){requireCurrent();return prepared.origin;}
    Path publicDescriptor(){requireCurrent();return prepared.descriptor;}
    Path publicCertificate(){requireCurrent();return prepared.directory.resolve("server-cert.pem");}
    javax.net.ssl.SSLContext tls()throws Exception{requireCurrent();return prepared.tls();}
    CourierNativeHttpsHost.Credentials credentials(){requireCurrent();return new CourierNativeHttpsHost.Credentials(login,password);}
    CourierNativeIdentityControl.CustomerInput customerControl()throws Exception{requireCurrent();return identity.customer();}
    CourierNativeIdentityControl.Snapshot identitySnapshot()throws Exception{requireCurrent();return identity.snapshot();}
    CourierNativeIdentityControl.Revocation revokeAdmission()throws Exception{requireCurrent();return identity.revoke();}
    @Override public String toString(){return "CourierNativeAuthOnlyHttpsHost[redacted]";}
    @Override public void close()throws Exception{
        if(Thread.currentThread()!=owner)throw new IllegalStateException("NATIVE_IDENTITY_OWNER_THREAD_REQUIRED");
        if(closed)return;closed=true;login=null;password=null;try{identity.close();}finally{prepared.close();}
    }
}

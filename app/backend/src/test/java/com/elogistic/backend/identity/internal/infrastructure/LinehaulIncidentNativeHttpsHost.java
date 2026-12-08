package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulIncidentReports;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Trip-specific synchronous Source/Test handle; never a Delivery assignment or issuer. */
final class LinehaulIncidentNativeHttpsHost implements AutoCloseable {
    @FunctionalInterface interface Consumer { void accept(LinehaulIncidentNativeHttpsHost host)throws Exception; }
    private final Thread owner=Thread.currentThread();
    private final CourierNativeHttpsPreparation prepared;
    private final LinehaulIncidentReports.TripContext context;
    private final BooleanSupplier alive;
    private String login,password;private boolean closed;
    LinehaulIncidentNativeHttpsHost(CourierNativeHttpsPreparation prepared,LinehaulIncidentReports.TripContext context,
        String login,String password,BooleanSupplier alive,Instant originalUntil)throws Exception {
        this.prepared=Objects.requireNonNull(prepared);this.context=Objects.requireNonNull(context);
        this.login=Objects.requireNonNull(login);this.password=Objects.requireNonNull(password);this.alive=Objects.requireNonNull(alive);
        if(!alive.getAsBoolean())throw new IllegalStateException("TRIP_NATIVE_MAIN_PROCESS_REQUIRED");
        prepared.ready(originalUntil);
    }
    void requireCurrent(){prepared.requireCurrent();if(closed||Thread.currentThread()!=owner||!alive.getAsBoolean())throw new IllegalStateException("TRIP_NATIVE_HOST_CLOSED");}
    URI origin(){requireCurrent();return prepared.origin;}
    Path publicDescriptor(){requireCurrent();return prepared.descriptor;}
    javax.net.ssl.SSLContext tls()throws Exception{requireCurrent();return prepared.tls();}
    Path publicCertificate(){requireCurrent();return prepared.directory.resolve("server-cert.pem");}
    /** Owning HTTP-read readiness metadata, never authority or a fabricated App workspace. */
    LinehaulIncidentReports.TripContext context(){requireCurrent();return context;}
    CourierNativeHttpsHost.Credentials credentials(){requireCurrent();return new CourierNativeHttpsHost.Credentials(login,password);}
    @Override public String toString(){return "LinehaulIncidentNativeHttpsHost[redacted]";}
    @Override public void close()throws Exception{if(closed)return;closed=true;login=null;password=null;prepared.close();}
}

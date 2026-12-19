package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulIncidentReports;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Trip-specific synchronous Source/Test handle; never a Delivery assignment or issuer. */
final class LinehaulIncidentNativeHttpsHost implements AutoCloseable {
    @FunctionalInterface interface Consumer {
        void accept(LinehaulIncidentNativeHttpsHost host)throws Exception;
        /** Optional actual Native follow-up on the SAME owner thread, live process and original deadline, after Ops handling. */
        default void afterHandling(LinehaulIncidentNativeHttpsHost host)throws Exception{}
    }
    private final Thread owner=Thread.currentThread();
    private final CourierNativeHttpsPreparation prepared;
    private final LinehaulIncidentReports.TripContext context;
    private final BooleanSupplier alive;
    private String login,password;private boolean closed;private final CourierNativeIdentityControl identity;private final boolean handling;
    LinehaulIncidentNativeHttpsHost(CourierNativeHttpsPreparation prepared,LinehaulIncidentReports.TripContext context,
        String login,String password,BooleanSupplier alive,Instant originalUntil)throws Exception {
        this(prepared,context,login,password,alive,originalUntil,null);
    }
    LinehaulIncidentNativeHttpsHost(CourierNativeHttpsPreparation prepared,LinehaulIncidentReports.TripContext context,
        String login,String password,BooleanSupplier alive,Instant originalUntil,CourierNativeIdentityControl identity)throws Exception {
        this(prepared,context,login,password,alive,originalUntil,identity,false);
    }
    LinehaulIncidentNativeHttpsHost(CourierNativeHttpsPreparation prepared,LinehaulIncidentReports.TripContext context,
        String login,String password,BooleanSupplier alive,Instant originalUntil,CourierNativeIdentityControl identity,boolean handling)throws Exception {
        this.identity=identity;this.handling=handling;
        this.prepared=Objects.requireNonNull(prepared);this.context=Objects.requireNonNull(context);
        this.login=Objects.requireNonNull(login);this.password=Objects.requireNonNull(password);this.alive=Objects.requireNonNull(alive);
        if(!alive.getAsBoolean())throw new IllegalStateException("TRIP_NATIVE_MAIN_PROCESS_REQUIRED");
        prepared.ready(originalUntil);
    }
    void requireCurrent(){prepared.requireCurrent();if(closed||Thread.currentThread()!=owner||!alive.getAsBoolean())throw new IllegalStateException("TRIP_NATIVE_HOST_CLOSED");}
    boolean incidentHandling(){requireCurrent();return handling;}
    URI origin(){requireCurrent();return prepared.origin;}
    Path publicDescriptor(){requireCurrent();return prepared.descriptor;}
    javax.net.ssl.SSLContext tls()throws Exception{requireCurrent();return prepared.tls();}
    Path publicCertificate(){requireCurrent();return prepared.directory.resolve("server-cert.pem");}
    /** Owning HTTP-read readiness metadata, never authority or a fabricated App workspace. */
    LinehaulIncidentReports.TripContext context(){requireCurrent();return context;}
    CourierNativeHttpsHost.Credentials credentials(){requireCurrent();return new CourierNativeHttpsHost.Credentials(login,password);}
    CourierNativeIdentityControl.CustomerInput customerControl()throws Exception{requireCurrent();if(identity==null)throw new IllegalStateException("NATIVE_IDENTITY_CONTROL_UNAVAILABLE");return identity.customer();}
    CourierNativeIdentityControl.Snapshot identitySnapshot()throws Exception{requireCurrent();if(identity==null)throw new IllegalStateException("NATIVE_IDENTITY_CONTROL_UNAVAILABLE");return identity.snapshot();}
    CourierNativeIdentityControl.Revocation revokeAdmission()throws Exception{requireCurrent();if(identity==null)throw new IllegalStateException("NATIVE_IDENTITY_CONTROL_UNAVAILABLE");return identity.revoke();}
    @Override public String toString(){return "LinehaulIncidentNativeHttpsHost[redacted]";}
    @Override public void close()throws Exception{if(closed)return;closed=true;login=null;password=null;try{if(identity!=null)identity.close();}finally{prepared.close();}}
}

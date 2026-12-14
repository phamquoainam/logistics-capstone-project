package com.elogistic.backend.identity.internal.infrastructure;

import java.net.URI;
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

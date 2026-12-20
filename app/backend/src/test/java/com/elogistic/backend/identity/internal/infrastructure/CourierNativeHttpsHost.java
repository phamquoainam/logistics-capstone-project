package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

/** Synchronous Source/Test Host handle, never a production issuer. */
final class CourierNativeHttpsHost implements AutoCloseable {
    @FunctionalInterface interface Consumer {void accept(CourierNativeHttpsHost host)throws Exception;}
    interface LoadConsumer extends Consumer {
        LoadReceipts scanAndConfirmLoad(CourierNativeHttpsHost host) throws Exception;
    }
    /** Separate TEST-only device path. The host supplies the exact grant action after Release. */
    interface RevocationConsumer extends LoadConsumer {
        void verifyRevocation(CourierNativeHttpsHost host, Runnable revokeDeliveryConfirm) throws Exception;

        @Override default void accept(CourierNativeHttpsHost host) {
            throw new IllegalStateException("Revocation requires the explicit negative run");
        }
    }
    record LoadReceipts(List<UUID> scans, UUID confirmation) {
        @Override public String toString() { return "LoadReceipts[redacted]"; }
        LoadReceipts {
            scans = List.copyOf(scans);
            Objects.requireNonNull(confirmation);
            var nil=new UUID(0,0);
            if (scans.size() != 2 || scans.getFirst().equals(scans.getLast()) || scans.contains(confirmation)
                    || nil.equals(confirmation) || scans.contains(nil)) {
                throw new IllegalArgumentException("Exact independent device load keys required");
            }
        }
    }
    record Credentials(String login,String password){@Override public String toString(){return "NativeTestCredentials[redacted]";}}
    private final Thread owner=Thread.currentThread();private final CourierNativeHttpsPreparation prepared;
    private final StationDeliveryRelease.Reference reference;private final List<StationParcelReads.Label> labels;
    private String login,password;private BooleanSupplier process;private boolean active,closed;
    CourierNativeHttpsHost(CourierNativeHttpsPreparation prepared,StationDeliveryRelease.Reference reference,List<StationParcelReads.Label> labels,String login,String password){
        this.prepared=Objects.requireNonNull(prepared);this.reference=Objects.requireNonNull(reference);this.labels=List.copyOf(labels);assertEquals(2,this.labels.size());this.login=Objects.requireNonNull(login);this.password=Objects.requireNonNull(password);
    }
    void activate(BooleanSupplier process,Instant originalAuthorityUntil)throws Exception {
        assertSame(owner,Thread.currentThread());assertFalse(closed||active);this.process=Objects.requireNonNull(process);assertTrue(process.getAsBoolean());prepared.ready(originalAuthorityUntil);active=true;
    }
    void requireCurrent(){prepared.requireCurrent();if(!active||closed||Thread.currentThread()!=owner||process==null||!process.getAsBoolean())throw new IllegalStateException("NATIVE_TEST_HOST_CLOSED");}
    URI origin(){requireCurrent();return prepared.origin;}
    Path publicDescriptor(){requireCurrent();return prepared.descriptor;}
    Path publicCertificate(){requireCurrent();return prepared.directory.resolve("server-cert.pem");}
    StationDeliveryRelease.Reference reference(){requireCurrent();return reference;}
    List<StationParcelReads.Label> labels(){requireCurrent();return labels;}
    Credentials credentials(){requireCurrent();return new Credentials(login,password);}
    @Override public String toString(){return "CourierNativeHttpsHost[redacted]";}
    @Override public void close()throws Exception{if(closed)return;active=false;closed=true;try{prepared.close();}finally{process=null;login=null;password=null;}}
}

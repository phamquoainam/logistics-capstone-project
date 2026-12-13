package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.*;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

class PodPrivateEvidenceInspectionTests {
    @TempDir Path directory;
    private static final Instant NOW=Instant.parse("2026-12-06T12:00:00Z");
    private static final byte[] PNG=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Wl6VZsAAAAASUVORK5CYII=");
    private static class Permit implements PodPrivateEvidenceInspection.UploadPermit {
        final PrivateEvidenceStore.Blob blob;boolean active=true;String mime="image/png";final Instant expires=NOW.plusSeconds(60);
        Permit()throws Exception{blob=new PrivateEvidenceStore.Blob(UUID.randomUUID(),PNG.length,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(PNG)));}
        public PrivateEvidenceStore.Blob expected(){return blob;}public String mime(){return mime;}public Instant expiresAt(){return expires;}
        public void requireCurrent(){if(!active)throw new IllegalStateException();}
    }
    private FileSystemPrivateEvidenceStore store(){return FileSystemPrivateEvidenceStore.withDedicatedRetention(directory.resolve("pod"),List.of(directory.resolve("public"),directory.resolve("claims")));}
    @Test void actualBytesAreStoredOnceAndOpaqueProofRequiresOriginalCurrentPermit()throws Exception{
        var store=store();var permit=new Permit();var scanned=new AtomicReference<byte[]>();
        // Explicit protocol/component scanner fixture, NOT a real ClamAV verdict or runtime acceptance.
        var inspector=new ScreenedPodPrivateEvidenceInspection(store,(b,m)->{assertArrayEquals(PNG,b);scanned.set(b);return m;},Clock.fixed(NOW,ZoneOffset.UTC));
        var proof=inspector.inspect(permit,new ByteArrayInputStream(PNG));assertArrayEquals(new byte[PNG.length],scanned.get());
        proof.requireOriginal(permit);assertEquals(permit.blob,proof.observation().blob());assertEquals(NOW,proof.observation().screenedAt());
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->proof.requireOriginal(new Permit()));
        try(var content=store.read(permit.blob)){assertArrayEquals(PNG,content.bytes());}
        assertEquals(permit.blob,inspector.inspect(permit,new ByteArrayInputStream(PNG)).observation().blob());
        TransactionSynchronizationManager.setActualTransactionActive(true);try{proof.requireOriginal(permit);}finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
        var flag=new AtomicBoolean(true);var liveInspector=new ScreenedPodPrivateEvidenceInspection(store,(b,m)->m,flag::get,Clock.fixed(NOW,ZoneOffset.UTC));
        var liveProof=liveInspector.inspect(permit,new ByteArrayInputStream(PNG));flag.set(false);assertThrows(PrivateEvidenceStore.Unavailable.class,liveProof::observation);
        permit.active=false;assertThrows(IllegalStateException.class,proof::observation);
    }
    @Test void mismatchedBytesTypeAndScannerFailureNeverIssueEvidence()throws Exception{
        var store=store();var permit=new Permit();var scans=new AtomicInteger();
        var inspector=new ScreenedPodPrivateEvidenceInspection(store,(b,m)->{scans.incrementAndGet();return m;},Clock.fixed(NOW,ZoneOffset.UTC));
        assertThrows(PrivateEvidenceStore.Rejected.class,()->inspector.inspect(permit,new ByteArrayInputStream(new byte[]{1,2,3})));
        permit.mime="application/pdf";assertThrows(PrivateEvidenceStore.Rejected.class,()->inspector.inspect(permit,new ByteArrayInputStream(PNG)));assertEquals(0,scans.get());permit.mime="image/png";
        assertThrows(PrivateEvidenceScreening.Rejected.class,()->new ScreenedPodPrivateEvidenceInspection(store,(b,m)->{throw new PrivateEvidenceScreening.Rejected();},Clock.fixed(NOW,ZoneOffset.UTC)).inspect(permit,new ByteArrayInputStream(PNG)));
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->new ScreenedPodPrivateEvidenceInspection(store,(b,m)->{throw new PrivateEvidenceScreening.Unavailable();},Clock.fixed(NOW,ZoneOffset.UTC)).inspect(permit,new ByteArrayInputStream(PNG)));
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.read(permit.blob));
    }
    @Test void revocationDuringExternalIoAndExpiredLeaseNeverBecomeAcceptedMetadata()throws Exception{
        var store=store();var permit=new Permit();var inspector=new ScreenedPodPrivateEvidenceInspection(store,(b,m)->{permit.active=false;return m;},Clock.fixed(NOW,ZoneOffset.UTC));
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->inspector.inspect(permit,new ByteArrayInputStream(PNG)));assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.read(permit.blob));permit.active=true;
        var expiring=new ScreenedPodPrivateEvidenceInspection(store,(b,m)->m,Clock.fixed(permit.expires,ZoneOffset.UTC));assertThrows(PrivateEvidenceStore.Unavailable.class,()->expiring.inspect(permit,new ByteArrayInputStream(PNG)));
        PrivateEvidenceStore late=new PrivateEvidenceStore(){public Blob put(InputStream in){throw new Unavailable();}public Blob put(UUID id,InputStream in){var b=store.put(id,in);permit.active=false;return b;}public Content read(Blob expected){return store.read(expected);}};
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->new ScreenedPodPrivateEvidenceInspection(late,(b,m)->m,Clock.fixed(NOW,ZoneOffset.UTC)).inspect(permit,new ByteArrayInputStream(PNG)));
        try(var content=store.read(permit.blob)){assertArrayEquals(PNG,content.bytes());} // private orphan retained for owning exact due cleanup, never accepted
    }
    @Test void dbTransactionMissingDedicatedConfigurationAndUnpersistedMetadataFailClosed()throws Exception{
        var store=store();var permit=new Permit();var inspector=new ScreenedPodPrivateEvidenceInspection(store,(b,m)->m,Clock.fixed(NOW,ZoneOffset.UTC));
        TransactionSynchronizationManager.setActualTransactionActive(true);try{assertThrows(PrivateEvidenceStore.Unavailable.class,()->inspector.inspect(permit,new ByteArrayInputStream(PNG)));}finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
        try(var context=new AnnotationConfigApplicationContext(ScreenedPodPrivateEvidenceInspection.class)){
            assertThrows(PrivateEvidenceStore.Unavailable.class,()->context.getBean(PodPrivateEvidenceInspection.class).inspect(permit,new ByteArrayInputStream(PNG)));
        }
        PrivateEvidenceStore missing=new PrivateEvidenceStore(){public Blob put(InputStream in){throw new Unavailable();}public Blob put(UUID id,InputStream in){return permit.blob;}public Content read(Blob expected){throw new Unavailable();}};
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->new ScreenedPodPrivateEvidenceInspection(missing,(b,m)->m,Clock.fixed(NOW,ZoneOffset.UTC)).inspect(permit,new ByteArrayInputStream(PNG)));
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.read(permit.blob));
    }
}

package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

class PrivateEvidenceRetentionTests {
    @TempDir Path directory;
    private static final Instant NOW=Instant.parse("2026-12-06T12:00:00Z");
    private FileSystemPrivateEvidenceStore dedicated(){return new FileSystemPrivateEvidenceStore(directory.resolve("pod"),List.of(directory.resolve("public"),directory.resolve("claims")),true,Clock.fixed(NOW,ZoneOffset.UTC));}
    private static PrivateEvidenceRetention.DueBlob due(PrivateEvidenceStore.Blob blob,Instant time){
        return new PrivateEvidenceRetention.DueBlob(){public PrivateEvidenceStore.Blob expected(){return blob;}public Instant notBefore(){return time;}public void requireCurrent(){}};
    }
    private static PrivateEvidenceStore.Blob put(PrivateEvidenceStore store){return store.put(UUID.randomUUID(),new ByteArrayInputStream("Synthetic retention fixture".getBytes(StandardCharsets.US_ASCII)));}
    @Test void exactDueObjectIsPurgedOnceWhileOtherObjectsAndFeatureStoresRemain(){
        var store=dedicated();var expired=put(store);var retained=put(store);
        var claims=new FileSystemPrivateEvidenceStore(directory.resolve("claims"),List.of(directory.resolve("public")));var claim=put(claims);
        var permit=due(expired,NOW);assertEquals(PrivateEvidenceRetention.Result.PURGED,store.retention().purge(permit));
        assertEquals(PrivateEvidenceRetention.Result.ALREADY_ABSENT,store.retention().purge(permit));
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.read(expired));
        try(var a=store.read(retained);var b=claims.read(claim)){assertArrayEquals(a.bytes(),b.bytes());}
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->claims.retention().purge(due(claim,NOW)));
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(due(new PrivateEvidenceStore.Blob(claim.key(),claim.bytes(),claim.sha256()),NOW.plusSeconds(1))));
    }
    @Test void futureDeadlineWrongMetadataAndActiveTransactionNeverDelete(){
        var store=dedicated();var blob=put(store);
        for(var invalid:List.of(due(blob,NOW.plusNanos(1)),due(new PrivateEvidenceStore.Blob(blob.key(),blob.bytes()+1,blob.sha256()),NOW),due(new PrivateEvidenceStore.Blob(blob.key(),blob.bytes(),"0".repeat(64)),NOW))){
            assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(invalid));try(var ignored=store.read(blob)){}
        }
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try{assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(due(blob,NOW)));}finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
        try(var ignored=store.read(blob)){}
        assertThrows(IllegalStateException.class,()->FileSystemPrivateEvidenceStore.withDedicatedRetention(directory.resolve("pod"),List.of(directory.resolve("pod/claims"))));
    }
    @Test void revokedChangedAndReplacedCapabilitiesCannotDeleteOrClaimAbsence()throws Exception{
        var store=dedicated();var blob=put(store);var other=put(store);var calls=new AtomicInteger();
        var revoked=new PrivateEvidenceRetention.DueBlob(){public PrivateEvidenceStore.Blob expected(){return blob;}public Instant notBefore(){return NOW;}public void requireCurrent(){if(calls.incrementAndGet()==2)throw new IllegalStateException();}};
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(revoked));try(var ignored=store.read(blob)){}
        calls.set(0);var changed=new PrivateEvidenceRetention.DueBlob(){public PrivateEvidenceStore.Blob expected(){return calls.get()>1?other:blob;}public Instant notBefore(){return NOW;}public void requireCurrent(){calls.incrementAndGet();}};
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(changed));try(var ignored=store.read(blob)){}
        calls.set(0);var replaced=new PrivateEvidenceRetention.DueBlob(){public PrivateEvidenceStore.Blob expected(){return blob;}public Instant notBefore(){return NOW;}public void requireCurrent(){if(calls.incrementAndGet()==2)try{Files.move(directory.resolve("pod"),directory.resolve("preserved-pod"));new FileSystemPrivateEvidenceStore(directory.resolve("pod"),List.of(directory.resolve("public")));}catch(IOException e){throw new IllegalStateException();}}};
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(replaced));
        assertTrue(Files.exists(directory.resolve("preserved-pod").resolve(blob.key().toString())));
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(due(blob,NOW)));
    }
    @Test void concurrentExactCleanupHasOneDeletionAndAuthorizedAbsence()throws Exception{
        var store=dedicated();var blob=put(store);var ready=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)){
            Callable<PrivateEvidenceRetention.Result> task=()->{ready.await();return store.retention().purge(due(blob,NOW));};
            var a=executor.submit(task);var b=executor.submit(task);ready.countDown();
            assertEquals(Set.of(PrivateEvidenceRetention.Result.PURGED,PrivateEvidenceRetention.Result.ALREADY_ABSENT),Set.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS)));
        }
    }
}

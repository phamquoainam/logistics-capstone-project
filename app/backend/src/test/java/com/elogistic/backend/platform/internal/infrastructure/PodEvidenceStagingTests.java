package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.*;
import java.io.*;import java.nio.file.*;import java.nio.channels.FileChannel;import java.nio.file.attribute.PosixFilePermissions;import java.security.*;import java.time.*;import java.util.*;
import org.junit.jupiter.api.Test;import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PodEvidenceStagingTests {
 @TempDir Path directory;
 private FileSystemPrivateEvidenceStore store(){return FileSystemPrivateEvidenceStore.withDedicatedRetention(directory.resolve("pod"),List.of(directory.resolve("public"),directory.resolve("claims")));}
 private Path staged(UUID key){return directory.resolve("pod/.pod-stage-"+key);}
 private void partial(UUID key,byte[] bytes)throws Exception{Files.write(staged(key),bytes,StandardOpenOption.CREATE_NEW);if(staged(key).getFileSystem().supportedFileAttributeViews().contains("posix"))Files.setPosixFilePermissions(staged(key),PosixFilePermissions.fromString("rw-------"));}
 private PrivateEvidenceStore.Blob blob(UUID key,byte[] bytes)throws Exception{return new PrivateEvidenceStore.Blob(key,bytes.length,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));}
 private PrivateEvidenceRetention.DueBlob due(PrivateEvidenceStore.Blob blob,Instant time){return new PrivateEvidenceRetention.DueBlob(){public PrivateEvidenceStore.Blob expected(){return blob;}public Instant notBefore(){return time;}public void requireCurrent(){}};}
 @Test void exactPartialStageResumesAfterRestartWithoutOverwritingDifferentPrefix()throws Exception{
  var store=store();UUID key=UUID.randomUUID();byte[] bytes="Synthetic complete staged bytes".getBytes(java.nio.charset.StandardCharsets.US_ASCII);partial(key,Arrays.copyOf(bytes,8));
  var result=store.put(key,new ByteArrayInputStream(bytes));assertEquals(blob(key,bytes),result);assertFalse(Files.exists(staged(key)));try(var content=store.read(result)){assertArrayEquals(bytes,content.bytes());}
  UUID other=UUID.randomUUID();partial(other,new byte[]{9,9,9});assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.put(other,new ByteArrayInputStream(bytes)));assertArrayEquals(new byte[]{9,9,9},Files.readAllBytes(staged(other)));
 }
 @Test void dueCleanupFindsOnlyExactPartialStageAndKeepsOtherNamespacesAndObjects()throws Exception{
  var store=store();UUID key=UUID.randomUUID(),unrelated=UUID.randomUUID();byte[] bytes=new byte[32];partial(key,new byte[8]);partial(unrelated,new byte[]{1,2,3});var target=blob(key,bytes);
  var future=due(target,Instant.now().plusSeconds(60));assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(future));assertTrue(Files.exists(staged(key)));
  assertEquals(PrivateEvidenceRetention.Result.PURGED,store.retention().purge(due(target,Instant.now().minusSeconds(1))));assertFalse(Files.exists(staged(key)));assertTrue(Files.exists(staged(unrelated)));
  assertEquals(PrivateEvidenceRetention.Result.ALREADY_ABSENT,store.retention().purge(due(target,Instant.now().minusSeconds(1))));
 }
 @Test void interruptedFinalHardlinkCanRecoverOrPurgeWithoutChangingCompletedBytes()throws Exception{
  var store=store();byte[] bytes="Synthetic final handoff".getBytes(java.nio.charset.StandardCharsets.US_ASCII);UUID key=UUID.randomUUID();partial(key,bytes);Files.createLink(directory.resolve("pod").resolve(key.toString()),staged(key));
  assertEquals(blob(key,bytes),store.put(key,new ByteArrayInputStream(bytes)));assertFalse(Files.exists(staged(key)));try(var content=store.read(blob(key,bytes))){assertArrayEquals(bytes,content.bytes());}
  UUID expired=UUID.randomUUID();partial(expired,bytes);Files.createLink(directory.resolve("pod").resolve(expired.toString()),staged(expired));
  assertEquals(PrivateEvidenceRetention.Result.PURGED,store.retention().purge(due(blob(expired,bytes),Instant.now().minusSeconds(1))));assertFalse(Files.exists(staged(expired)));assertFalse(Files.exists(directory.resolve("pod").resolve(expired.toString())));
 }
 @Test void activeStagingLockDeniesCleanupAndCompetingUploadWithoutDeletingPartialData()throws Exception{
  var store=store();UUID key=UUID.randomUUID();byte[] bytes=new byte[32];partial(key,new byte[8]);var target=blob(key,bytes);
  try(var channel=FileChannel.open(staged(key),StandardOpenOption.READ,StandardOpenOption.WRITE);var held=channel.lock()){
   assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.put(key,new ByteArrayInputStream(bytes)));assertThrows(PrivateEvidenceStore.Unavailable.class,()->store.retention().purge(due(target,Instant.now().minusSeconds(1))));assertEquals(8,Files.size(staged(key)));
  }
  assertEquals(PrivateEvidenceRetention.Result.PURGED,store.retention().purge(due(target,Instant.now().minusSeconds(1))));
 }
}

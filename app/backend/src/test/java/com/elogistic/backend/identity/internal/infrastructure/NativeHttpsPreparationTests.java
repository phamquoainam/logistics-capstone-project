package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** TLS/descriptor/lifetime component fixtures only; no cohort, grant, listener or device. */
class NativeHttpsPreparationTests {
    @TempDir Path root;
    final JsonMapper json=JsonMapper.builder().build();
    CourierNativeHttpsPreparation prepare()throws Exception{return CourierNativeHttpsPreparation.prepare(root.resolve("prepared-"+UUID.randomUUID()),null);}
    @Test void preparedMaterialHasPublicBindingsButNoAuthorityOrBusinessCredentials()throws Exception{
        try(var p=prepare()){
            var d=json.readTree(Files.readString(p.descriptor));assertEquals(1,d.get("schemaVersion").asInt());assertEquals("PREPARED",d.get("phase").asString());assertEquals("SOURCE_TEST",d.get("mode").asString());assertEquals("TEST",d.get("environment").asString());assertTrue(d.get("authorityExpiresAt").isNull());assertEquals(p.origin.toString(),d.get("origin").asString());assertEquals(CourierNativeHttpsPreparation.sha(p.certificate.getEncoded()),d.get("certificateDerSha256").asString());assertEquals(CourierNativeHttpsPreparation.helperHash(),d.get("helperSha256").asString());assertFalse(Files.exists(p.directory.resolve("cohort-consumed.marker")));assertFalse(Files.readString(p.descriptor).contains(p.password));assertThrows(IllegalStateException.class,p::requireCurrent);
        }
    }
    @Test void readyKeepsOriginalDeadlineAndCannotRenewOrSurviveClose()throws Exception{
        var p=prepare();Instant original=Instant.now().plusSeconds(30);p.ready(original);assertEquals(original.toString(),json.readTree(Files.readString(p.descriptor)).get("authorityExpiresAt").asString());p.requireCurrent();assertThrows(AssertionError.class,()->p.ready(original.plusSeconds(900)));p.close();assertEquals("CLOSED",json.readTree(Files.readString(p.descriptor)).get("phase").asString());assertFalse(Files.exists(p.directory.resolve("server.p12")));assertFalse(Files.exists(p.directory.resolve("handle-private.properties")));assertThrows(IllegalStateException.class,p::requireCurrent);p.close();
    }
    @Test void expiredOriginalScopeCannotBecomeReady()throws Exception{
        try(var p=prepare()){assertThrows(AssertionError.class,()->p.ready(Instant.now().minusSeconds(1)));assertEquals("PREPARED",json.readTree(Files.readString(p.descriptor)).get("phase").asString());assertThrows(IllegalStateException.class,p::requireCurrent);}
    }
    @Test void changedPreparedPublicBindingCannotBeLoadedAsTheOriginal()throws Exception{
        try(var p=prepare()){String original=Files.readString(p.descriptor);String replacement=original.replace(p.origin.toString(),"https://127.0.0.1:1");assertNotEquals(original,replacement);Files.writeString(p.descriptor,replacement);assertThrows(AssertionError.class,()->CourierNativeHttpsPreparation.load(p.directory));Files.writeString(p.descriptor,original);var reloaded=CourierNativeHttpsPreparation.load(p.directory);assertEquals(p.origin,reloaded.origin);assertEquals(p.metadata,reloaded.metadata);}
    }
    @Test void legacyConsumerStaysCompatibleAndDeadlineAwareConsumerRejectsMissingDeadline()throws Exception{
        var calls=new AtomicInteger();ReleasedCompletionCohortConsumer old=(f,s,i,r,ref,l,n,p)->calls.incrementAndGet();Instant original=Instant.now().plusSeconds(30);old.accept(null,null,null,null,null,List.of(),null,null,original);assertEquals(1,calls.get());var observed=new AtomicReference<Instant>();ReleasedCompletionCohortConsumer.DeadlineAware aware=(f,s,i,r,ref,l,n,p,until)->observed.set(until);assertThrows(IllegalStateException.class,()->aware.accept(null,null,null,null,null,List.of(),null,null));aware.accept(null,null,null,null,null,List.of(),null,null,original);assertSame(original,observed.get());
    }
    @Test void escapedOrForeignThreadHostCannotExposeCohortCredentials()throws Exception{
        var p=prepare();var ref=new StationDeliveryRelease.Reference(UUID.randomUUID(),1);UUID shipment=UUID.randomUUID(),a=UUID.randomUUID(),b=UUID.randomUUID();var labels=List.of(new StationParcelReads.Label(a,shipment,"AP-P-"+a.toString().replace("-","")),new StationParcelReads.Label(b,shipment,"AP-P-"+b.toString().replace("-","")));var host=new CourierNativeHttpsHost(p,ref,labels,"synthetic@example.invalid","x".repeat(43));
        try(host){host.activate(()->true,Instant.now().plusSeconds(30));assertEquals(ref,host.reference());assertFalse(host.credentials().toString().contains("x".repeat(43)));try(var pool=Executors.newSingleThreadExecutor()){var failure=assertThrows(ExecutionException.class,()->pool.submit(host::credentials).get(5,TimeUnit.SECONDS));assertInstanceOf(IllegalStateException.class,failure.getCause());}}
        assertThrows(IllegalStateException.class,host::credentials);
    }
    @Test void tripSpecificHostKeepsOriginalDeadlineAndCannotExposeCredentialsAfterProcessOrCallbackEnds()throws Exception{
        var p=prepare();Instant original=Instant.now().plusSeconds(30);var alive=new AtomicBoolean(true);
        var t=new com.elogistic.backend.dispatch.api.LinehaulIncidentReports.TripContext("LINEHAUL_INCIDENT_CONTEXT_1",UUID.randomUUID(),"Synthetic Trip",1,"ASSIGNED",UUID.randomUUID(),UUID.randomUUID(),1,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),1,UUID.randomUUID());
        var host=new LinehaulIncidentNativeHttpsHost(p,t,"synthetic@example.invalid","x".repeat(43),alive::get,original);
        try(host){
            assertSame(t,host.context());assertEquals(original.toString(),json.readTree(Files.readString(p.descriptor)).get("authorityExpiresAt").asString());assertFalse(host.credentials().toString().contains("x".repeat(43)));
            assertThrows(AssertionError.class,()->new LinehaulIncidentNativeHttpsHost(p,t,"synthetic@example.invalid","x".repeat(43),alive::get,original.plusSeconds(30)));
            try(var pool=Executors.newSingleThreadExecutor()){var failure=assertThrows(ExecutionException.class,()->pool.submit(host::credentials).get(5,TimeUnit.SECONDS));assertInstanceOf(IllegalStateException.class,failure.getCause());}
            alive.set(false);assertThrows(IllegalStateException.class,host::credentials);
        }
        assertThrows(IllegalStateException.class,host::context);assertFalse(Files.exists(p.directory.resolve("server.p12")));
    }

}

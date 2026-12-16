package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.platform.api.*;
import java.io.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CourierPodInspectionTests {
    private static CourierDeliveryCompletions.UploadPermit permit(AtomicBoolean active){return new CourierDeliveryCompletions.UploadPermit(){
        public UUID reservationId(){return new UUID(1,2);}public UUID serverObjectId(){requireCurrent();return new UUID(3,4);}public Instant expiresAt(){return Instant.parse("2030-01-01T00:00:00Z");}
        public CourierDeliveryCompletions.Content expectedContent(){return new CourierDeliveryCompletions.Content("image/png",8,"a".repeat(64));}
        public void requireCurrent(){if(!active.get())throw new PrivateEvidenceStore.Unavailable();}
    };}
    @Test void ordersOpaqueResultRetainsOriginalPermitAndActualPlatformObservation(){
        var active=new AtomicBoolean(true);var original=permit(active);Instant time=Instant.parse("2026-12-06T12:00:00Z");
        PodPrivateEvidenceInspection fixture=(scoped,stream)->new PodPrivateEvidenceInspection.Inspected(){public void requireOriginal(PodPrivateEvidenceInspection.UploadPermit candidate){assertSame(scoped,candidate);candidate.requireCurrent();}public PodPrivateEvidenceInspection.Observation observation(){return new PodPrivateEvidenceInspection.Observation(scoped.expected(),scoped.mime(),time);}};
        var result=new CourierPodInspection(fixture).inspect(original,new ByteArrayInputStream(new byte[8]));result.requireOriginal(original);
        assertEquals(original.serverObjectId(),result.metadata().serverObjectId());assertEquals(original.expectedContent(),result.metadata().actualContent());assertEquals(time,result.metadata().screenedAt());
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->result.requireOriginal(permit(active)));active.set(false);assertThrows(PrivateEvidenceStore.Unavailable.class,result::metadata);
    }
    @Test void unavailablePlatformNeverConstructsAnOrdersInspectionFromClientMetadata(){
        var original=permit(new AtomicBoolean(true));var bridge=new CourierPodInspection((p,in)->{throw new PrivateEvidenceStore.Unavailable();});
        assertThrows(PrivateEvidenceStore.Unavailable.class,()->bridge.inspect(original,new ByteArrayInputStream(new byte[8])));
    }
}

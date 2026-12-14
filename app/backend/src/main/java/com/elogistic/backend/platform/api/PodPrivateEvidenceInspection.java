package com.elogistic.backend.platform.api;

import java.io.InputStream;
import java.time.Instant;

/** Accepted one-JPEG/PNG POD policy. A client MIME/hash/CLEAN claim is not inspected evidence. */
public interface PodPrivateEvidenceInspection {
    interface UploadPermit {
        PrivateEvidenceStore.Blob expected();
        String mime();
        Instant expiresAt();
        void requireCurrent();
    }
    record Observation(PrivateEvidenceStore.Blob blob,String mime,Instant screenedAt){
        public Observation{if(blob==null || mime==null || screenedAt==null)throw new IllegalArgumentException("POD_OBSERVATION_REQUIRED");}
        @Override public String toString(){return "PodInspectionObservation[redacted]";}
    }
    interface Inspected {
        void requireOriginal(UploadPermit permit);
        Observation observation();
    }
    /** Bounded bytes/MIME/hash/actual scanner/create-only private store outside a DB transaction. */
    Inspected inspect(UploadPermit permit,InputStream source);
}

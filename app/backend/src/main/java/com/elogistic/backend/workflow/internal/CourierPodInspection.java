package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.platform.api.*;
import java.io.InputStream;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Public-port bridge for the corrected Orders ABI; Native controllers never receive server objects/proofs. */
@Component
public final class CourierPodInspection {
    private final PodPrivateEvidenceInspection inspector;
    public CourierPodInspection(PodPrivateEvidenceInspection inspector){this.inspector=Objects.requireNonNull(inspector);}
    public CourierDeliveryCompletions.InspectedPod inspect(CourierDeliveryCompletions.UploadPermit original,InputStream source){
        Objects.requireNonNull(original);original.requireCurrent();
        var scoped=new PodPrivateEvidenceInspection.UploadPermit(){
            public PrivateEvidenceStore.Blob expected(){original.requireCurrent();var c=original.expectedContent();return new PrivateEvidenceStore.Blob(original.serverObjectId(),c.bytes(),c.sha256());}
            public String mime(){original.requireCurrent();return original.expectedContent().mime();}
            public java.time.Instant expiresAt(){original.requireCurrent();return original.expiresAt();}
            public void requireCurrent(){original.requireCurrent();}
        };
        var issued=inspector.inspect(scoped,source);issued.requireOriginal(scoped);
        return new CourierDeliveryCompletions.InspectedPod(){
            public void requireOriginal(CourierDeliveryCompletions.UploadPermit candidate){
                if(candidate!=original)throw new PrivateEvidenceStore.Unavailable();original.requireCurrent();issued.requireOriginal(scoped);
            }
            public CourierDeliveryCompletions.InspectionMetadata metadata(){
                requireOriginal(original);var observed=issued.observation();var blob=observed.blob();
                return new CourierDeliveryCompletions.InspectionMetadata(blob.key(),new CourierDeliveryCompletions.Content(observed.mime(),blob.bytes(),blob.sha256()),observed.screenedAt());
            }
            @Override public String toString(){return "CourierInspectedPod[redacted]";}
        };
    }
}

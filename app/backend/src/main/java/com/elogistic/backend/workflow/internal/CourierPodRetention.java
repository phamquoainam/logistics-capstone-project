package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.CourierPodExpiryReads;
import com.elogistic.backend.platform.api.*;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Callable bounded processor only, no scheduler/HTTP/target activation.
 * A failed batch returns no advanced cursor; replay uses exact-object idempotency.
 * Restart scans again from the beginning, never guesses absence or deletes history. */
@Component @Profile("customer & identity")
public final class CourierPodRetention {
    public record Result(int inspected,int purged,int alreadyAbsent,CourierPodExpiryReads.Cursor next){}
    private final CourierPodExpiryReads source;private final PrivateEvidenceRetention retention;
    public CourierPodRetention(CourierPodExpiryReads source,@Qualifier("courierPodEvidenceRetention")PrivateEvidenceRetention retention){this.source=Objects.requireNonNull(source);this.retention=Objects.requireNonNull(retention);}
    public Result purgeBatch(CourierPodExpiryReads.Cursor after,int limit){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new CourierPodExpiryReads.Unavailable();
        var page=source.due(after,limit);int purged=0,absent=0;
        for(var original:page.items()){
            original.requireCurrent();var result=retention.purge(new PrivateEvidenceRetention.DueBlob(){
                public void requireCurrent(){original.requireCurrent();}
                public PrivateEvidenceStore.Blob expected(){original.requireCurrent();var content=original.content();return new PrivateEvidenceStore.Blob(original.serverObjectId(),content.bytes(),content.sha256());}
                public java.time.Instant notBefore(){original.requireCurrent();return original.notBefore();}
            });
            if(result==PrivateEvidenceRetention.Result.PURGED)purged++;else if(result==PrivateEvidenceRetention.Result.ALREADY_ABSENT)absent++;else throw new PrivateEvidenceStore.Unavailable();
        }
        return new Result(page.items().size(),purged,absent,page.next());
    }
}

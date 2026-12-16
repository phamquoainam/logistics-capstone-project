package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.*;
import java.io.*;
import java.time.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Existing core byte reader/scanner/store; no route, feature activation or CLEAN-from-metadata path. */
@Component
final class ScreenedPodPrivateEvidenceInspection implements PodPrivateEvidenceInspection {
    private final Supplier<PrivateEvidenceStore> stores;private final Supplier<PrivateEvidenceScreening> scanners;private final Clock clock;private final BooleanSupplier available;
    @Autowired ScreenedPodPrivateEvidenceInspection(@Qualifier("courierPodEvidenceStore")ObjectProvider<PrivateEvidenceStore> stores,@Qualifier("courierPodEvidenceScreening")ObjectProvider<PrivateEvidenceScreening> scanners,@Qualifier("courierPodEvidencePolicy")ObjectProvider<BooleanSupplier> policies){
        this(stores::getIfAvailable,scanners::getIfAvailable,()->{var policy=policies.getIfAvailable();return policy!=null && policy.getAsBoolean();},Clock.systemUTC());
    }
    ScreenedPodPrivateEvidenceInspection(PrivateEvidenceStore store,PrivateEvidenceScreening scanner,Clock clock){this(store,scanner,()->true,clock);}
    ScreenedPodPrivateEvidenceInspection(PrivateEvidenceStore store,PrivateEvidenceScreening scanner,BooleanSupplier available,Clock clock){this(()->store,()->scanner,available,clock);}
    private ScreenedPodPrivateEvidenceInspection(Supplier<PrivateEvidenceStore> stores,Supplier<PrivateEvidenceScreening> scanners,BooleanSupplier available,Clock clock){this.stores=stores;this.scanners=scanners;this.available=available;this.clock=clock;}
    @Override public Inspected inspect(UploadPermit permit,InputStream source){
        byte[] bytes=null;
        try{
            if(TransactionSynchronizationManager.isActualTransactionActive() || permit==null || source==null)throw new PrivateEvidenceStore.Unavailable();
            permit.requireCurrent();var expected=permit.expected();var mime=permit.mime();var expires=permit.expiresAt();
            if(expected==null || expected.key().equals(new UUID(0,0)) || !Set.of("image/jpeg","image/png").contains(mime))throw new PrivateEvidenceStore.Rejected();
            current(permit,expected,mime,expires);
            var store=stores.get();var scanner=scanners.get();if(store==null || scanner==null)throw new PrivateEvidenceStore.Unavailable();
            bytes=PrivateEvidenceBytes.read(source);
            if(bytes.length!=expected.bytes() || !MessageDigest.isEqual(HexFormat.of().parseHex(expected.sha256()),MessageDigest.getInstance("SHA-256").digest(bytes)))throw new PrivateEvidenceStore.Rejected();
            if(!mime.equals(scanner.inspect(bytes,mime)))throw new PrivateEvidenceScreening.Rejected();
            var screenedAt=clock.instant();current(permit,expected,mime,expires);
            if(!expected.equals(store.put(expected.key(),new ByteArrayInputStream(bytes))))throw new PrivateEvidenceStore.Unavailable();
            try(var content=store.read(expected)){/* Verify actual private persistence/integrity, not only adapter metadata. */}
            current(permit,expected,mime,expires);
            return new Verified(permit,new Observation(expected,mime,screenedAt),expires,store,scanner);
        }catch(PrivateEvidenceStore.Rejected|PrivateEvidenceScreening.Rejected rejected){throw rejected;}
        catch(Exception unavailable){throw new PrivateEvidenceStore.Unavailable();}
        finally{if(bytes!=null)Arrays.fill(bytes,(byte)0);}
    }
    private void current(UploadPermit permit,PrivateEvidenceStore.Blob expected,String mime,Instant expires){
        if(!available.getAsBoolean())throw new PrivateEvidenceStore.Unavailable();
        permit.requireCurrent();
        if(expires==null || !clock.instant().isBefore(expires) || !expected.equals(permit.expected()) || !mime.equals(permit.mime()) || !expires.equals(permit.expiresAt()))throw new PrivateEvidenceStore.Unavailable();
    }
    private final class Verified implements Inspected {
        private final UploadPermit original;private final Observation result;private final Instant expires;private final PrivateEvidenceStore store;private final PrivateEvidenceScreening scanner;
        private Verified(UploadPermit original,Observation result,Instant expires,PrivateEvidenceStore store,PrivateEvidenceScreening scanner){this.original=original;this.result=result;this.expires=expires;this.store=store;this.scanner=scanner;}
        @Override public void requireOriginal(UploadPermit candidate){
            if(candidate!=original || stores.get()!=store || scanners.get()!=scanner)throw new PrivateEvidenceStore.Unavailable();
            current(original,result.blob(),result.mime(),expires); // memory/lease only: final owning acceptance may be inside its fresh TX
        }
        @Override public Observation observation(){requireOriginal(original);return result;}
        @Override public String toString(){return "InspectedPodEvidence[redacted]";}
    }
}

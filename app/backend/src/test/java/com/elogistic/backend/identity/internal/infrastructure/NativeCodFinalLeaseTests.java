package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeCodFinalLeaseTests {
    private final UUID ops=UUID.randomUUID(),driver=UUID.randomUUID(),site=UUID.randomUUID();
    private final Instant until=Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.MICROS);

    static final class Probe implements NativeCodFinalLease.Authority {
        final List<Grant> granted=new ArrayList<>(),closed=new ArrayList<>();
        int failOn,failClose;
        boolean altered;
        public Grant grant(NativeCodFinalLease.Binding b,Instant end){
            if(failOn==1+granted.size()) throw new IllegalStateException("partial");
            var grant=new Grant(UUID.randomUUID(),b.account(),b.site(),b.permission(),"ACTIVE",
                    Instant.now().minusSeconds(1),altered?end.plusSeconds(5):end,1);
            granted.add(grant);
            return grant;
        }
        public Grant revoke(Grant grant){
            assertFalse(closed.contains(grant));
            closed.add(grant);
            if(closed.size()==failClose)throw new IllegalStateException("unknown");
            return new Grant(grant.id(),grant.accountId(),grant.siteId(),grant.permission(),"REVOKED",
                    grant.effectiveFrom(),grant.effectiveTo(),2);
        }
    }

    @Test void onlyFiveAtOriginalFinalAndExpiryEvenOnObserverFailure(){
        var p=new Probe();
        var lease=new NativeCodFinalLease(p);
        assertThrows(InterruptedException.class,()->{
            try(lease){
                lease.open(ops,driver,site,until.plusNanos(5));
                assertEquals(List.of("DELIVERY_RELEASE","DELIVERY_LOAD_CONFIRM","DELIVERY_CONFIRM",
                        "COD_COLLECTION_READ","COD_COLLECTION_CONFIRM"),p.granted.stream().map(Grant::permission).toList());
                assertEquals(List.of(ops,driver,driver,driver,driver),p.granted.stream().map(Grant::accountId).toList());
                assertTrue(p.granted.stream().allMatch(g->site.equals(g.siteId()) && until.equals(g.effectiveTo())));
                assertThrows(IllegalStateException.class,()->lease.open(ops,driver,site,until));
                throw new InterruptedException();
            }
        });
        assertEquals(p.granted.reversed(),p.closed);
        lease.close();
        assertThrows(IllegalStateException.class,()->lease.open(ops,driver,site,until));
    }
    @Test void partialProvisionClosesEveryConfirmedGrant(){
        for(int i=1;i<=5;i++){
            var p=new Probe();p.failOn=i;
            assertThrows(IllegalStateException.class,()->{
                try(var lease=new NativeCodFinalLease(p)){lease.open(ops,driver,site,until);}
            });
            assertEquals(i-1,p.granted.size());
            assertEquals(p.granted.reversed(),p.closed);
        }
    }
    @Test void unknownRevokeStillClosesOthersWithoutResubmitting(){
        var p=new Probe();p.failClose=2;
        var failure=assertThrows(IllegalStateException.class,()->{
            try(var lease=new NativeCodFinalLease(p)){lease.open(ops,driver,site,until);}
        });
        assertEquals("E_REVOKE_VERIFICATION_REQUIRED",failure.getMessage());
        assertEquals(1,failure.getSuppressed().length);
        assertEquals(p.granted.reversed(),p.closed);
    }
    @Test void wrongDeadlineNeverEntersConsumer(){
        var p=new Probe();p.altered=true;
        assertThrows(IllegalStateException.class,()->{
            try(var lease=new NativeCodFinalLease(p)){lease.open(ops,driver,site,until);}
        });
        assertEquals(1,p.closed.size());
    }
    @Test void invalidActorSiteAndClockDeniedBeforeProvisioning(){
        var p=new Probe();
        for(var bad:List.of(Instant.now().minusSeconds(1),Instant.MAX,Instant.now().plusSeconds(1200)))
            assertThrows(IllegalStateException.class,()->new NativeCodFinalLease(p).open(ops,driver,site,bad));
        assertThrows(IllegalStateException.class,()->new NativeCodFinalLease(p).open(ops,ops,site,until));
        assertThrows(IllegalStateException.class,()->new NativeCodFinalLease(p).open(ops,driver,new UUID(0,0),until));
        assertTrue(p.granted.isEmpty());
    }
    @org.junit.jupiter.api.Test void finalEntryRejectsUnqualifiedOrSharedTargets(){
        NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE","55421",55422,true);
        for(String av:List.of("","0","65536","55422","19443","5743","19082","mock")){
            assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE",av,55422,true));
        }
        for(int port:new int[]{0,65536,5743,19443,19082}){
            assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE","55421",port,true));
        }
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("","55421",55422,true));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE","55421",55422,false));
    }
}

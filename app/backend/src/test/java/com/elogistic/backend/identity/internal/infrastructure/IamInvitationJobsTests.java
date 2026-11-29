package com.elogistic.backend.identity.internal.infrastructure;
import com.elogistic.backend.identity.internal.application.port.IamInvitationEnvelope;
import com.elogistic.backend.identity.internal.application.port.InvitationIssuer;
import com.elogistic.backend.identity.internal.application.port.CustomerDeliveryTransport;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IamInvitationJobsTests {
    @Test void envelopeRejectsLegacyNonCanonicalAndZeroSelectorsAndNeverPrintsSecret(){
        byte[] token=Base64.getUrlEncoder().withoutPadding().encode(new byte[32]);UUID proof=UUID.randomUUID();String value=IamInvitationEnvelope.format(proof,token);
        try(var parsed=IamInvitationEnvelope.parse(value)){assertEquals(proof,parsed.proofId());assertArrayEquals(token,parsed.verifier());assertFalse(parsed.toString().contains(value));}
        for(String bad:List.of("A".repeat(43),value.replace("v1.","v2."),value.replace(proof.toString(),new UUID(0,0).toString()),value.substring(0,value.length()-1)+"B"))assertThrows(IllegalArgumentException.class,()->IamInvitationEnvelope.parse(bad));
    }
    @Test void maintenanceRunsWithoutSenderIsBoundedAndStaleHealthDeniesIssuance(){
        var outbox=mock(JdbcInvitationOutbox.class);Clock clock=mock(Clock.class);Instant now=Instant.parse("2026-11-25T00:00:00Z");when(clock.instant()).thenReturn(now);
        var jobs=new IamInvitationJobs(outbox,null,()->true,clock);assertFalse(jobs.ready());when(outbox.purge()).thenReturn(100);jobs.maintain();verify(outbox,times(10)).purge();assertTrue(jobs.ready());assertFalse(jobs.sendOne());
        var delegate=mock(InvitationIssuer.class);var prepared=mock(InvitationIssuer.Prepared.class);when(delegate.prepare(any(),any(),any())).thenReturn(prepared);
        try(var guarded=jobs.guard(delegate).prepare(null,"synthetic@example.invalid",now)){
            when(clock.instant()).thenReturn(now.plusSeconds(5));assertFalse(jobs.ready());assertThrows(IllegalStateException.class,guarded::appendDeliveryIntent);verify(prepared,never()).appendDeliveryIntent();
        }
        verify(prepared).close();assertThrows(IllegalStateException.class,()->jobs.guard(delegate).prepare(null,"synthetic@example.invalid",now));
        when(outbox.purge()).thenThrow(new IllegalStateException("private"));assertThrows(IllegalStateException.class,jobs::maintain);assertFalse(jobs.ready());jobs.close();
    }
    @Test void unavailablePhysicalBindingPreventsPurgeAndSending(){
        var outbox=mock(JdbcInvitationOutbox.class);var jobs=new IamInvitationJobs(outbox,mock(SmtpCustomerDelivery.class),()->false,Clock.systemUTC());assertThrows(IllegalStateException.class,jobs::maintain);assertFalse(jobs.sendOne());verifyNoInteractions(outbox);jobs.close();
    }
    @Test void providerOutcomesCloseOwnedDeliveryBeforeAcknowledgingTheExactLease(){
        for(var kind:CustomerDeliveryTransport.Kind.values()){
            var outbox=mock(JdbcInvitationOutbox.class);var transport=mock(SmtpCustomerDelivery.class);
            var lease=new JdbcInvitationOutbox.Lease(UUID.randomUUID(),UUID.randomUUID(),Instant.now().plusSeconds(30));
            var delivery=mock(JdbcInvitationOutbox.Delivery.class);
            when(outbox.claim()).thenReturn(Optional.of(lease));when(outbox.open(lease)).thenReturn(delivery);
            when(transport.sendIamInvitation(delivery)).thenReturn(new CustomerDeliveryTransport.Outcome(kind,kind==CustomerDeliveryTransport.Kind.ACCEPTED_BY_PROVIDER?"TEST:"+UUID.randomUUID():null,true));
            var expected=switch(kind){case ACCEPTED_BY_PROVIDER->JdbcInvitationOutbox.Outcome.SENT;case TRANSIENT_FAILURE->JdbcInvitationOutbox.Outcome.TRANSIENT_FAILURE;default->JdbcInvitationOutbox.Outcome.PERMANENT_FAILURE;};
            try(var jobs=new IamInvitationJobs(outbox,transport,()->true,Clock.systemUTC())){
                jobs.maintain();assertTrue(jobs.sendOne());
                var ordered=inOrder(transport,delivery,outbox);ordered.verify(transport).sendIamInvitation(delivery);ordered.verify(delivery).close();ordered.verify(outbox).complete(lease,expected);
                verify(outbox,times(1)).claim();verify(transport,times(1)).sendIamInvitation(delivery);
            }
        }
    }
    @Test void providerExceptionClosesDeliveryAndLeavesLeaseUnacknowledged(){
        var outbox=mock(JdbcInvitationOutbox.class);var transport=mock(SmtpCustomerDelivery.class);
        var lease=new JdbcInvitationOutbox.Lease(UUID.randomUUID(),UUID.randomUUID(),Instant.now().plusSeconds(30));var delivery=mock(JdbcInvitationOutbox.Delivery.class);
        when(outbox.claim()).thenReturn(Optional.of(lease));when(outbox.open(lease)).thenReturn(delivery);
        when(transport.sendIamInvitation(delivery)).thenThrow(new IllegalStateException("Synthetic provider uncertainty"));
        try(var jobs=new IamInvitationJobs(outbox,transport,()->true,Clock.systemUTC())){
            jobs.maintain();assertThrows(IllegalStateException.class,jobs::sendOne);
            verify(delivery).close();verify(outbox,never()).complete(any(),any());verify(outbox,times(1)).claim();
            assertTrue(jobs.ready(),"Sender failure must not replace independent maintenance health");
        }
    }
    @Test void lostAcknowledgementNeverResendsInsideTheSameAttempt(){
        var outbox=mock(JdbcInvitationOutbox.class);var transport=mock(SmtpCustomerDelivery.class);
        var lease=new JdbcInvitationOutbox.Lease(UUID.randomUUID(),UUID.randomUUID(),Instant.now().plusSeconds(30));var delivery=mock(JdbcInvitationOutbox.Delivery.class);
        when(outbox.claim()).thenReturn(Optional.of(lease));when(outbox.open(lease)).thenReturn(delivery);
        when(transport.sendIamInvitation(delivery)).thenReturn(new CustomerDeliveryTransport.Outcome(CustomerDeliveryTransport.Kind.ACCEPTED_BY_PROVIDER,"TEST:"+UUID.randomUUID(),true));
        doThrow(new IllegalStateException("Synthetic acknowledgement uncertainty")).when(outbox).complete(lease,JdbcInvitationOutbox.Outcome.SENT);
        try(var jobs=new IamInvitationJobs(outbox,transport,()->true,Clock.systemUTC())){
            jobs.maintain();assertThrows(IllegalStateException.class,jobs::sendOne);
            var ordered=inOrder(delivery,outbox);ordered.verify(delivery).close();ordered.verify(outbox).complete(lease,JdbcInvitationOutbox.Outcome.SENT);
            verify(transport,times(1)).sendIamInvitation(delivery);verify(outbox,times(1)).claim();
        }
    }
    @Test void blockedProviderCannotStarveMaintenanceAndRevokedBindingStopsIssuance()throws Exception{
        var outbox=mock(JdbcInvitationOutbox.class);var transport=mock(SmtpCustomerDelivery.class);var available=new AtomicBoolean(true);
        var sending=new CountDownLatch(1);var release=new CountDownLatch(1);var maintainedWhileSending=new CountDownLatch(1);var deliveryClosed=new CountDownLatch(1);
        var lease=new JdbcInvitationOutbox.Lease(UUID.randomUUID(),UUID.randomUUID(),Instant.now().plusSeconds(30));var delivery=mock(JdbcInvitationOutbox.Delivery.class);
        when(outbox.claim()).thenReturn(Optional.of(lease),Optional.empty());when(outbox.open(lease)).thenReturn(delivery);
        when(outbox.purge()).thenAnswer(call->{if(sending.getCount()==0&&release.getCount()==1)maintainedWhileSending.countDown();return 0;});
        doAnswer(call->{deliveryClosed.countDown();return null;}).when(delivery).close();
        when(transport.sendIamInvitation(delivery)).thenAnswer(call->{sending.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Synthetic blocked provider");return new CustomerDeliveryTransport.Outcome(CustomerDeliveryTransport.Kind.ACCEPTED_BY_PROVIDER,"TEST:"+lease.messageId(),true);});
        var jobs=new IamInvitationJobs(outbox,transport,available::get,Clock.fixed(Instant.parse("2026-11-26T00:00:00Z"),ZoneOffset.UTC));
        try{
            jobs.start();assertTrue(sending.await(4,TimeUnit.SECONDS),"Scheduled sender must reach provider");
            assertTrue(maintainedWhileSending.await(4,TimeUnit.SECONDS),"Maintenance must run while SMTP is blocked");assertTrue(jobs.ready());
            available.set(false);assertFalse(jobs.ready());var issuer=mock(InvitationIssuer.class);
            assertThrows(IllegalStateException.class,()->jobs.guard(issuer).prepare(null,"synthetic@example.invalid",Instant.now()));verifyNoInteractions(issuer);
            release.countDown();assertTrue(deliveryClosed.await(4,TimeUnit.SECONDS),"Owned delivery must close after provider returns");
        }finally{release.countDown();jobs.close();}
    }
}

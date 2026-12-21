package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.HandbackRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class HandbackLineageContractTests {
    final UUID station=randomUUID(), reviewer=randomUUID(), session=randomUUID(), courier=randomUUID(), movement=randomUUID();
    final Revision first=new Revision(randomUUID(),1), approval=new Revision(randomUUID(),3), history=new Revision(randomUUID(),2);
    final Binding parcel=new Binding(randomUUID(),randomUUID());
    final Release source=new Release(parcel,new Revision(randomUUID(),3),courier,movement,5);
    final Release active=new Release(parcel,new Revision(randomUUID(),1),courier,movement,5);
    final Target target=new Target(station,7,reviewer,new Revision(randomUUID(),1),randomUUID());
    final Object resource=new Object();
    final ExpiredSuccessor expired=new ExpiredSuccessor(new Item(source,first,history),approval,
            new Item(active,first,new Revision(history.id(),3)));
    final JsonMapper json=JsonMapper.builder().build();
    int checks, calls;
    boolean revoke;
    String answer="true";
    UUID clerk=reviewer;
    UUID second;
    final OpsAccess actor=new OpsAccess(){
        public UUID accountId(){return clerk;}
        public UUID requestId(){return target.confirmationId();}
        public UUID sessionId(){return session;}
        public long securityVersion(){return 2;}
        public void requireCurrent(Object tx){
            assertSame(resource, tx);
            ++checks;
            if (revoke && calls>0) throw new IllegalStateException("TEST_REVOKED");
        }
    };
    final JdbcTemplate sql=new JdbcTemplate(){
        @Override public <T>T queryForObject(String statement, Class<T> resultType,Object... params){
            assertTrue(statement.contains("dispatch.station_handback_read(?,?,?,'TEST',?,'STATION_ORIGINAL_PROOF',?::jsonb)"));
            assertEquals(5,params.length);
            assertEquals(reviewer,params[0]);
            assertEquals(session,params[1]);
            assertEquals(2L,params[2]);
            assertEquals(station,params[3]);
            var expected=json.createObjectNode();
            expected.put("stationVersion",7);
            expected.put("confirmation",target.confirmationId().toString());
            expected.put("parcel",parcel.parcelId().toString());
            expected.put("shipment",parcel.shipmentId().toString());
            expected.put("original",source.assignment().id().toString());
            expected.put("version",3);
            expected.put("successor",active.assignment().id().toString());
            expected.put("successorVersion",1);
            expected.put("movement",movement.toString());
            expected.put("custodyVersion",5);
            expected.put("firstAttempt",first.id().toString());
            expected.put("source",history.id().toString());
            expected.put("approval",approval.id().toString());
            expected.put("revision",3);
            if(second!=null) expected.put("secondAttempt",second.toString());
            assertEquals(expected,json.readTree((String)params[4]));
            calls++;
            return resultType.cast(answer);
        }
    };
    void verify(){JdbcHandbackOriginalRelease.verifyExpired(sql,resource,actor,target,expired);}
    @Test void expiredCarriesExactlyFourteenFieldsAndNoInventedAttempt(){
        verify();
        assertEquals(1,calls);
        assertEquals(2,checks);
    }
    @Test void failsClosedOnMissingOrRejectedProof(){
        for(String data:new String[]{null,"false","null","{}","TRUE"}){
            answer=data;
            assertThrows(IllegalStateException.class,this::verify);
        }
        assertEquals(5,calls);
    }
    @Test void wrongClerkStopsBeforeQuery(){
        clerk=randomUUID();
        assertThrows(IllegalStateException.class,this::verify);
        assertEquals(0,calls);
    }
    @Test void lossOfAuthorityAfterQueryRejectsPositiveProof(){
        revoke=true;
        assertEquals("TEST_REVOKED",assertThrows(IllegalStateException.class,this::verify).getMessage());
        assertEquals(1,calls);
    }
    @Test void actualSecondFailureRetainsTheOriginalProofFormat(){
        second=randomUUID();
        var when=Instant.parse("2026-12-16T00:00:00Z");
        var initial=new AttemptEvidence(new Failed(source,new Source(new Revision(history.id(),3),DeliveryReattemptLink.POLICY,2),
                1,first,new Decision(approval,first,Kind.REATTEMPT_APPROVED)),Reason.RECIPIENT_RESCHEDULED,
                VerifiedContact.verify(ContactOutcome.RECIPIENT_REQUESTED_RESCHEDULE,SiteVerification.NOT_VERIFIED),true,when);
        var last=new AttemptEvidence(new Failed(active,new Source(new Revision(history.id(),5),DeliveryReattemptLink.POLICY,2),
                2,new Revision(second,1),new NoDecision()),Reason.REFUSED,
                VerifiedContact.verify(ContactOutcome.RECIPIENT_REFUSED,SiteVerification.NOT_VERIFIED),true,when.plusSeconds(10));
        JdbcHandbackOriginalRelease.verifyPending(sql,resource,actor,target,new Undelivered(last,Optional.of(initial)));
        assertEquals(1,calls);
    }
}
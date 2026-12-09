package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.orders.api.PublicShipmentTracking;
import com.elogistic.backend.orders.api.PublicShipmentTracking.*;
import com.elogistic.backend.workflow.internal.application.port.PublicShippingReads;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HTTP adapter units; actual TLS/security/PG/browser acceptance remains separate. */
class PublicShipmentTrackingHttpTests {
    private static final String PATH="/api/v1/public/tracking/lookup",ORIGIN="https://localhost",REFERENCE="APT-"+"a".repeat(64);
    private PublicShipmentTracking owner;private MockMvc mvc;
    @BeforeEach void setup(){
        owner=mock(PublicShipmentTracking.class);
        var read=new PublicShippingReads(){public <T>T read(Supplier<T> operation){return operation.get();}};
        mvc=MockMvcBuilders.standaloneSetup(new PublicShipmentTrackingHttp(owner,read,ORIGIN)).build();
    }
    @Test void anonymousBodyLookupUsesClosedResultAndPrivateSafeHeaders()throws Exception{
        when(owner.lookup(REFERENCE)).thenReturn(new View("PUBLIC_TRACKING_1",Progress.BOOKED,List.of(new Milestone(MilestoneType.BOOKING_CONFIRMED,Instant.parse("2026-12-03T00:00:00Z"))),true));
        var result=mvc.perform(post(PATH).secure(true).header("Origin",ORIGIN).contentType("application/json").content("{\"reference\":\""+REFERENCE+"\"}")).andReturn().getResponse();
        assertEquals(200,result.getStatus());assertEquals("no-store",result.getHeader("Cache-Control"));assertEquals("no-referrer",result.getHeader("Referrer-Policy"));assertEquals("nosniff",result.getHeader("X-Content-Type-Options"));
        assertFalse(result.getContentAsString().contains(REFERENCE));assertFalse(result.getContentAsString().contains("shipmentId"));verify(owner).lookup(REFERENCE);
    }
    @Test void insecureForeignMissingAndDuplicateOriginNeverReachSource()throws Exception{
        for(String origin:List.of("", "https://foreign.invalid")){
            var request=post(PATH).secure(true).contentType("application/json").content("{}");if(!origin.isEmpty())request.header("Origin",origin);
            assertEquals(403,mvc.perform(request).andReturn().getResponse().getStatus());
        }
        assertEquals(403,mvc.perform(post(PATH).header("Origin",ORIGIN)).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(post(PATH).secure(true).header("Origin",ORIGIN,ORIGIN)).andReturn().getResponse().getStatus());verifyNoInteractions(owner);
    }
    @Test void extraOwnerFieldsDuplicateKeysOversizeAndQueriesAreRejected()throws Exception{
        for(String body:List.of("{}","[]","{\"reference\":null}","{\"reference\":\"x\",\"ownerId\":\"synthetic\"}","{\"reference\":\"x\",\"reference\":\"y\"}"," ".repeat(257))){
            assertEquals(400,mvc.perform(post(PATH).secure(true).header("Origin",ORIGIN).contentType("application/json").content(body)).andReturn().getResponse().getStatus());
        }
        assertEquals(400,mvc.perform(post(PATH+"?ownerId=synthetic").secure(true).header("Origin",ORIGIN).contentType("application/json").content("{}")).andReturn().getResponse().getStatus());verifyNoInteractions(owner);
    }
    @Test void unknownAndUnavailableStayDistinctWithoutLeakingDiagnostics()throws Exception{
        when(owner.lookup(REFERENCE)).thenThrow(new Failure(Code.LOOKUP_NOT_FOUND),new IllegalStateException("PRIVATE-SQL-SENTINEL"));
        var first=mvc.perform(post(PATH).secure(true).header("Origin",ORIGIN).contentType("application/json").content("{\"reference\":\""+REFERENCE+"\"}")).andReturn().getResponse();assertEquals(404,first.getStatus());assertEquals("{\"code\":\"LOOKUP_NOT_FOUND\"}",first.getContentAsString());
        var second=mvc.perform(post(PATH).secure(true).header("Origin",ORIGIN).contentType("application/json").content("{\"reference\":\""+REFERENCE+"\"}")).andReturn().getResponse();assertEquals(503,second.getStatus());assertFalse(second.getContentAsString().contains("PRIVATE"));assertEquals("no-store",second.getHeader("Cache-Control"));
    }
}

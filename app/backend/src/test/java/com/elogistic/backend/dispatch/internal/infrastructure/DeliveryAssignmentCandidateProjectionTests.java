package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Owning SQL projection boundary, not a native-session or PostgreSQL fixture. */
class DeliveryAssignmentCandidateProjectionTests {
    private static final UUID FIRST=UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID SECOND=UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static String item(UUID id) { return "{\"accountId\":\""+id+"\",\"displayName\":\"Synthetic Courier\"}"; }
    private static String page(String items,String cursor) { return "{\"items\":["+items+"],\"nextAfter\":"+cursor+"}"; }
    private static void denied(String raw,UUID after,int limit) {
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE,
            assertThrows(DeliveryAssignments.Failure.class,()->JdbcDeliveryAssignmentCandidates.decodeCandidatesPage(raw,after,limit)).code());
    }
    @Test void closedMinimalAndEmptyCandidatePagesRemainAvailable() {
        var full=JdbcDeliveryAssignmentCandidates.decodeCandidatesPage(page(item(FIRST)+","+item(SECOND),"null"),null,2);
        assertEquals(2,full.items().size());assertEquals(FIRST,full.items().getFirst().accountId());assertNull(full.nextAfter());
        var empty=JdbcDeliveryAssignmentCandidates.decodeCandidatesPage(page("","null"),SECOND,2);
        assertTrue(empty.items().isEmpty());assertNull(empty.nextAfter());
        assertThrows(UnsupportedOperationException.class,()->full.items().clear());
    }
    @Test void extraFieldsAtEitherLevelAndTrailingDocumentsAreUnavailable() {
        var valid=page(item(FIRST),"null");
        denied(valid.replace("\"displayName\":","\"email\":\"forbidden@example.invalid\",\"displayName\":"),null,2);
        denied(valid.substring(0,valid.length()-1)+",\"credentialVersion\":7}",null,2);
        denied(valid+" {}",null,2);
    }
    @Test void missingRequiredFieldsAndInvalidCandidateIdentityAreUnavailable() {
        denied("{\"items\":[]}",null,2);
        denied("{\"nextAfter\":null}",null,2);
        denied(page("{\"accountId\":\""+FIRST+"\"}","null"),null,2);
        denied(page(item(new UUID(0,0)),"null"),null,2);
        denied(page(item(FIRST).replace("Synthetic Courier"," "),"null"),null,2);
        denied(page(item(FIRST).replace("Synthetic Courier","X".repeat(161)),"null"),null,2);
        denied(page(item(FIRST).replace("Synthetic Courier","X\\nY"),"null"),null,2);
    }
    @Test void duplicateUnorderedAndOversizedPagesAreUnavailable() {
        denied(page(item(FIRST)+","+item(FIRST),"null"),null,2);
        denied(page(item(SECOND)+","+item(FIRST),"null"),null,2);
        denied(page(item(FIRST)+","+item(SECOND),"null"),null,1);
        denied(page(item(FIRST),"null"),FIRST,2);
        denied(page(item(FIRST),"null"),SECOND,2);
    }
    @Test void cursorMustNameLastItemOfCompleteBoundedPage() {
        var cursor="\""+FIRST+"\"";
        assertEquals(FIRST,JdbcDeliveryAssignmentCandidates.decodeCandidatesPage(page(item(FIRST),cursor),null,1).nextAfter());
        denied(page("",cursor),null,1);
        denied(page(item(FIRST),cursor),null,2);
        denied(page(item(FIRST),"\""+SECOND+"\""),null,1);
    }
}

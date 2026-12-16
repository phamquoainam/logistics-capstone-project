package com.elogistic.backend.orders.api;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Same boundary assertions as provisional60a, on the single supplied owning ABI. */
class TerminalDeliveryFactsContractTests {
    private static final UUID ZERO=new UUID(0,0);
    private static TerminalDeliveryFacts.Source source(){return new TerminalDeliveryFacts.Source(UUID.randomUUID(),1);}
    private static StationParcelReads.Binding binding(){return new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID());}
    private static TerminalDeliveryFacts.Fact none(StationParcelReads.Binding b){return new TerminalDeliveryFacts.Fact(b,TerminalDeliveryFacts.State.NONE,null,null,null);}
    @Test void emptyRequestStillRequiresExplicitCurrentSourceAttestation(){
        var snapshot=new TerminalDeliveryFacts.Snapshot(source(),List.of());snapshot.requireExactRequest(List.of());
        assertThrows(NullPointerException.class,()->new TerminalDeliveryFacts.Snapshot(null,List.of()));
        assertThrows(IllegalArgumentException.class,()->new TerminalDeliveryFacts.Source(ZERO,1));
        assertThrows(IllegalArgumentException.class,()->new TerminalDeliveryFacts.Source(UUID.randomUUID(),0));
    }
    @Test void exactBindingOrderAndImmutableInputArePreserved(){
        var first=binding();var second=binding();var input=new ArrayList<>(List.of(none(first),none(second)));
        var snapshot=new TerminalDeliveryFacts.Snapshot(source(),input);input.clear();snapshot.requireExactRequest(List.of(first,second));
        assertEquals(2,snapshot.items().size());
        assertThrows(IllegalArgumentException.class,()->snapshot.requireExactRequest(List.of(second,first)));
        assertThrows(IllegalArgumentException.class,()->snapshot.requireExactRequest(List.of(first)));
        assertThrows(UnsupportedOperationException.class,()->snapshot.items().clear());
    }
    @Test void duplicateParcelCannotMasqueradeAsTwoDifferentShipmentBindings(){
        var first=binding();var foreign=new StationParcelReads.Binding(first.parcelId(),UUID.randomUUID());
        assertThrows(IllegalArgumentException.class,()->new TerminalDeliveryFacts.Snapshot(source(),List.of(none(first),none(foreign))));
        assertThrows(IllegalArgumentException.class,()->none(new StationParcelReads.Binding(ZERO,first.shipmentId())));
        assertThrows(IllegalArgumentException.class,()->none(new StationParcelReads.Binding(first.parcelId(),ZERO)));
    }
    @Test void boundedBatchCannotBeSilentlyTruncated(){
        var input=new ArrayList<TerminalDeliveryFacts.Fact>();for(int i=0;i<50;i++)input.add(none(binding()));
        assertEquals(50,new TerminalDeliveryFacts.Snapshot(source(),input).items().size());input.add(none(binding()));
        assertThrows(IllegalArgumentException.class,()->new TerminalDeliveryFacts.Snapshot(source(),input));
    }
    @Test void presentAndUnavailableNeverSubstituteForVerifiedAbsence(){
        var first=binding();var attempt=UUID.randomUUID();var event=UUID.randomUUID();
        assertEquals(attempt,new TerminalDeliveryFacts.Fact(first,TerminalDeliveryFacts.State.DELIVERED,attempt,event,Instant.EPOCH).attemptId());
        assertThrows(NullPointerException.class,()->new TerminalDeliveryFacts.Fact(first,null,null,null,null));
        assertThrows(IllegalArgumentException.class,()->new TerminalDeliveryFacts.Fact(first,TerminalDeliveryFacts.State.NONE,attempt,null,null));
        assertThrows(IllegalArgumentException.class,()->new TerminalDeliveryFacts.Fact(first,TerminalDeliveryFacts.State.DELIVERED,ZERO,event,Instant.EPOCH));
        assertThrows(IllegalArgumentException.class,()->new TerminalDeliveryFacts.Fact(first,TerminalDeliveryFacts.State.DELIVERED,attempt,ZERO,Instant.EPOCH));
        assertThrows(NullPointerException.class,()->new TerminalDeliveryFacts.Fact(first,TerminalDeliveryFacts.State.DELIVERED,attempt,event,null));
        assertThrows(NullPointerException.class,()->new TerminalDeliveryFacts.Available(null));
        assertThrows(NullPointerException.class,()->new TerminalDeliveryFacts.Unavailable(null));
    }
}

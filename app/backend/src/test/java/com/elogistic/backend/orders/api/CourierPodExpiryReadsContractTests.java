package com.elogistic.backend.orders.api;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class CourierPodExpiryReadsContractTests {
    @Test void cursorRequiresServerMetadataAndNeverPrintsObjectIdentity(){
        UUID object=UUID.randomUUID();var c=new CourierPodExpiryReads.Cursor(Instant.now(),object);
        assertFalse(c.toString().contains(object.toString()));assertThrows(IllegalArgumentException.class,()->new CourierPodExpiryReads.Cursor(null,object));
        assertThrows(IllegalArgumentException.class,()->new CourierPodExpiryReads.Cursor(Instant.now(),new UUID(0,0)));
    }
    @Test void pageIsImmutableBoundedAndCannotAdvanceFromAnEmptySource(){
        var items=new ArrayList<CourierPodExpiryReads.DueObject>();var p=new CourierPodExpiryReads.Page(items,null);items.add(null);assertTrue(p.items().isEmpty());
        assertThrows(IllegalArgumentException.class,()->new CourierPodExpiryReads.Page(List.of(),new CourierPodExpiryReads.Cursor(Instant.now(),UUID.randomUUID())));
        var item=new CourierPodExpiryReads.DueObject(){public UUID serverObjectId(){throw new AssertionError();}public CourierDeliveryCompletions.Content content(){throw new AssertionError();}public Instant notBefore(){throw new AssertionError();}public void requireCurrent(){throw new AssertionError();}};
        assertThrows(IllegalArgumentException.class,()->new CourierPodExpiryReads.Page(Collections.nCopies(51,item),null));
    }
}

package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StationDeliveryReleaseContractTests {
    private static final UUID ASSIGNMENT=UUID.randomUUID(),SITE=UUID.randomUUID(),COURIER=UUID.randomUUID();
    private static final StationParcelReads.Binding BINDING=new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID());
    private static StationDeliveryRelease.Reference reference(){return new StationDeliveryRelease.Reference(ASSIGNMENT,3);}
    private static StationDeliveryRelease.Load load(){return new StationDeliveryRelease.Load(reference(),SITE,COURIER,List.of(new DeliveryAssignments.Item(BINDING,5)));}
    private static StationDeliveryRelease.Progress progress(){return new StationDeliveryRelease.Progress(List.of(BINDING.parcelId()));}
    private static void denied(Runnable code){assertEquals(StationDeliveryRelease.Code.VALIDATION_FAILED,assertThrows(StationDeliveryRelease.Failure.class,code::run).code());}
    @Test void completeIssuedLoadKeepsTwoHundredAndOneBindingsWithoutTruncation(){
        var items=IntStream.range(0,201).mapToObj(i->new DeliveryAssignments.Item(new StationParcelReads.Binding(new UUID(0,i+1),UUID.randomUUID()),5)).toList();
        var load=new StationDeliveryRelease.Load(reference(),SITE,COURIER,items);
        assertEquals(201,load.items().size());assertEquals(items.stream().map(DeliveryAssignments.Item::binding).toList(),load.bindings());
        assertThrows(UnsupportedOperationException.class,()->load.items().clear());
        denied(()->new StationDeliveryRelease.Load(reference(),SITE,COURIER,List.of(items.getFirst(),items.getFirst())));
        denied(()->new StationDeliveryRelease.Load(reference(),SITE,COURIER,List.of()));
    }
    @Test void scanAndManualConfirmationAreSeparateClosedCommands(){
        String barcode="AP-P-"+BINDING.parcelId().toString().replace("-","");
        var scan=new StationDeliveryRelease.Scan(BINDING,barcode);
        assertNotNull(new StationDeliveryRelease.Command(reference(),StationDeliveryRelease.Operation.SCAN,scan,null));
        assertNotNull(new StationDeliveryRelease.Command(reference(),StationDeliveryRelease.Operation.CONFIRM,null,true));
        denied(()->new StationDeliveryRelease.Command(reference(),StationDeliveryRelease.Operation.SCAN,scan,true));
        denied(()->new StationDeliveryRelease.Command(reference(),StationDeliveryRelease.Operation.SCAN,null,null));
        denied(()->new StationDeliveryRelease.Command(reference(),StationDeliveryRelease.Operation.CONFIRM,scan,true));
        denied(()->new StationDeliveryRelease.Command(reference(),StationDeliveryRelease.Operation.CONFIRM,null,false));
        denied(()->new StationDeliveryRelease.Scan(BINDING,"typed-invalid"));
    }
    @Test void onePartyConfirmationNeverRepresentsCompletedCustody(){
        var courier=new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.COURIER,progress(),true,false,null,false);
        assertNull(courier.completed());
        denied(()->new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.OPS,progress(),false,true,new StationDeliveryRelease.Completed(UUID.randomUUID(),Instant.now()),false));
        denied(()->new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.OPS,progress(),true,true,null,false));
        denied(()->new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.OPS,progress(),true,false,new StationDeliveryRelease.Completed(UUID.randomUUID(),Instant.now()),false));
    }
    @Test void exactScannedSetAndCourierConfirmationGateFinalOpsAction(){
        assertTrue(new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.OPS,progress(),true,false,null,true).canConfirm());
        denied(()->new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.OPS,progress(),false,false,null,true));
        denied(()->new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.COURIER,new StationDeliveryRelease.Progress(List.of()),false,false,null,true));
        denied(()->new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.COURIER,new StationDeliveryRelease.Progress(List.of(UUID.randomUUID())),false,false,null,false));
        denied(()->new StationDeliveryRelease.Progress(List.of(BINDING.parcelId(),BINDING.parcelId())));
    }
    @Test void receiptMustKeepExactAssignmentVersionAndCannotAuthorizeLaterWork(){
        var workspace=new StationDeliveryRelease.Workspace(load(),StationDeliveryRelease.Side.OPS,progress(),true,true,new StationDeliveryRelease.Completed(UUID.randomUUID(),Instant.now()),false);
        assertNotNull(new StationDeliveryRelease.Result(workspace,new StationDeliveryRelease.Receipt(UUID.randomUUID(),ASSIGNMENT,StationDeliveryRelease.Operation.CONFIRM,3,true)));
        denied(()->new StationDeliveryRelease.Result(workspace,new StationDeliveryRelease.Receipt(UUID.randomUUID(),ASSIGNMENT,StationDeliveryRelease.Operation.CONFIRM,2,false)));
        denied(()->new StationDeliveryRelease.Result(workspace,new StationDeliveryRelease.Receipt(UUID.randomUUID(),UUID.randomUUID(),StationDeliveryRelease.Operation.CONFIRM,3,false)));
    }
    @Test void invalidOrOverflowingReferenceAndForeignLocatorsAreRejected(){
        denied(()->new StationDeliveryRelease.Reference(new UUID(0,0),1));
        denied(()->new StationDeliveryRelease.Reference(ASSIGNMENT,0));
        denied(()->new StationDeliveryRelease.Reference(ASSIGNMENT,9007199254740992L));
        denied(()->new StationDeliveryRelease.Load(reference(),new UUID(0,0),COURIER,load().items()));
    }
}

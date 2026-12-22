package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease.*;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration;
import java.time.Instant;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeCodPreflightTests {
    final Reference ref = new Reference(UUID.randomUUID(),3);
    final UUID shipment=UUID.randomUUID();
    final List<Label> pair=List.of(new Label(UUID.randomUUID(),shipment,"A"),new Label(UUID.randomUUID(),shipment,"B"));
    final List<String> requests = new ArrayList<>();
    final JsonMapper json=JsonMapper.builder().build();
    final NativeCodCohortProof.Original original = new NativeCodCohortProof.Original(shipment,UUID.randomUUID(),
            345678L,BusinessCodBrowserConfiguration.START,BusinessCodBrowserConfiguration.END);
    final Instant end=Instant.now().plusSeconds(45);
    private ObjectNode fields() {
        return json.createObjectNode().put("assignmentId",ref.assignmentId().toString())
                .put("assignmentVersion",3).put("shipmentId",shipment.toString());
    }
    private ObjectNode get(String path) {
        requests.add(path);
        if(path.contains("collection-mode"))
            return fields().put("parcelId",path.substring(path.indexOf("&parcelId=")+10)).put("mode","COD");
        var body=fields().put("expectedVnd",original.amountVnd()).put("currency","VND")
                .put("method","SIMULATED_CASH").put("policyVersion","BUSINESS_COD_CASH_V1")
                .put("obligationVersion",1).put("obligationId",original.obligation().toString())
                .putNull("attemptId").putNull("attemptVersion");
        body.putArray("parcelIds").add(pair.getLast().parcelId().toString()).add(pair.getFirst().parcelId().toString());
        return body;
    }
    @Test void independentCaseCannotRenewAnIssuedPolicy() throws Exception {
        var from=BusinessCodBrowserConfiguration.START;
        var until=BusinessCodBrowserConfiguration.END;
        var terms=new com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection(
                345678,"VND","BUSINESS_COD_CASH_V1","TEST",from,until);
        var issued=BusinessCodBrowserConfiguration.policies();
        assertTrue(issued.apply(terms).isPresent());
        Thread.sleep(2); // Cross one microsecond without changing any system or security clock.
        BusinessCodBrowserConfiguration.startIndependentTestCase();
        assertNotEquals(from,BusinessCodBrowserConfiguration.START);
        assertEquals(java.time.Duration.ofSeconds(960),java.time.Duration.between(
                BusinessCodBrowserConfiguration.START,BusinessCodBrowserConfiguration.END));
        assertTrue(issued.apply(terms).isPresent(),"An existing host keeps its original policy");
        assertTrue(BusinessCodBrowserConfiguration.policies().apply(terms).isEmpty(),
                "A separate case cannot adopt the previous case's Quote");
        var settings=new java.util.HashMap<String,Object>();
        settings.put("shipping.pilot.environment","TEST");settings.put("customer.rollout","SANDBOX");
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.configureDispatch(settings,from,until,until));
        assertEquals(2,settings.size(),"Expired policy still fails before activation properties are written");
    }
    @Test void deadlineCannotOutliveEitherGrantOrQuote() {
        var limit=original.until();
        assertEquals(limit,NativeCodCohortProof.deadline(limit.plusSeconds(300),original));
        assertEquals(limit,NativeCodCohortProof.deadline(limit,original));
        assertEquals(limit.minusSeconds(1),NativeCodCohortProof.deadline(limit.minusSeconds(1),original));
        assertEquals(end,NativeCodCohortProof.deadline(end,null));
    }
    @Test void pinnedHelpersAndReleasedCourierResponseOnly() throws Exception {
        var hash = CourierNativeHttpsPreparation.helperHash();
        assertTrue(hash.matches("[a-f0-9]{64}"));
        assertEquals(hash,CourierNativeHttpsPreparation.helperHash());
        var items = pair.stream().map(l -> new Item(new Binding(l.parcelId(),shipment),1)).toList();
        var load = new Load(ref,UUID.randomUUID(),UUID.randomUUID(),items);
        var progress = new Progress(pair.stream().map(Label::parcelId).toList());
        var receipt = new Completed(UUID.randomUUID(),Instant.now());
        var released = new Workspace(load,Side.COURIER,progress,true,true,receipt,false);
        var read = json.readValue(json.writeValueAsString(released),Workspace.class);
        NativeCodCohortProof.requireReleased(read,ref,pair,original);
        for (var blocked : List.of(new Workspace(load,Side.COURIER,progress,true,false,null,false),
                new Workspace(load,Side.OPS,progress,true,true,receipt,false)))
            assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requireReleased(blocked,ref,pair,original));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requireReleased(read,
                new Reference(ref.assignmentId(),4),pair,original));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.requireReleased(read,ref,
                List.of(pair.getFirst(),new Label(UUID.randomUUID(),shipment,"B")),original));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.pair(read,ref,pair,original));
        var ordered = pair.reversed().stream().map(l -> new Label(l.parcelId(),shipment,
                com.elogistic.backend.orders.internal.infrastructure.PilotLabelRenderer.barcode(l.parcelId()))).toList();
        var payload=NativeCodCohortProof.pair(read,ref,ordered,original);
        assertEquals(Set.of("assignmentId","movementId","parcelIds","expectedVnd"),
                json.readTree(json.writeValueAsString(payload)).propertyNames());
        assertEquals(receipt.movementId().toString(),payload.movementId());
        assertEquals(ref.assignmentId().toString(),payload.assignmentId());
        assertEquals(ordered.stream().map(l->l.parcelId().toString()).toList(),payload.parcelIds());
        assertEquals(original.amountVnd(),payload.expectedVnd());
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.collection(payload,
                new NativeCodCohortProof.Receipt(receipt.movementId(),Instant.now())));
        var proof=new NativeCodCohortProof.Receipt(UUID.randomUUID(), Instant.parse("2026-12-19T17:00:01.456789Z"));
        var observed=NativeCodCohortProof.collection(payload,proof);
        assertEquals(Set.of("collectionId","collectedAt"),json.readTree(json.writeValueAsString(observed)).propertyNames());
        assertEquals(proof.collectedAt().toString(),observed.collectedAt());
        assertEquals(proof.collectionId().toString(),observed.collectionId());
        assertEquals("CollectionReference[redacted]",observed.toString());
        assertEquals("Pair[redacted]",payload.toString());
        // Offline compatibility only. The two pinned observer files are outside the application tree.
        var probe = new ProcessBuilder("python","-B","-c","""
            import json,sys
            from cod_device import validate,reference_fields
            doc=json.load(sys.stdin)
            if validate(doc['pair'])!=doc['expected']: sys.exit(2)
            if reference_fields(doc['collection'],doc['pair'])!=(doc['collection']['collectionId'],'00:00','20/12/2026'): sys.exit(3)
            """).directory(new java.io.File("../../scripts/runtime")).start();
        try {
            try(var input=probe.getOutputStream()){
                input.write(json.writeValueAsBytes(Map.of("pair",payload,"collection",observed,
                        "expected",ordered.stream().map(Label::barcode).toList())));
            }
            assertTrue(probe.waitFor(10,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0,probe.exitValue());
        } finally {
            if (probe.isAlive()) probe.destroyForcibly();
        }
        NativeCodCohortProof.CollectionDevice device = (host,input,reference)->fail();
        assertThrows(IllegalStateException.class,()->device.accept(null));
    }
    @Test void readsBothAnchorsThenOriginalNullableGroup() throws Exception {
        NativeCodPreflight.verify(ref,pair,end,original,this::get);
        String base="/api/v1/courier/delivery-assignments/"+ref.assignmentId()+"/shipments/"+shipment;
        String mode=base+"/collection-mode?assignmentVersion=3&parcelId=";
        assertEquals(List.of(mode+pair.getFirst().parcelId(),mode+pair.getLast().parcelId(),
                base+"/cod?assignmentVersion=3"),requests);
    }
    @Test void noCrossedOrUnverifiedAnchor() {
        for(String field:List.of("assignmentId","assignmentVersion","shipmentId","parcelId","mode")) {
            requests.clear();
            assertThrows(IllegalStateException.class,()->NativeCodPreflight.verify(ref,pair,end,original,path->{
                var response=get(path);
                return requests.size()==2 ? response.put(field,"NON_COD") : response;
            }));
            assertEquals(2,requests.size());
        }
    }
    @Test void noIncompleteOrPreviouslyStartedGroup() {
        for(String field: List.of("parcelIds","expectedVnd","currency","method","policyVersion","obligationVersion",
                "obligationId","attemptId","attemptVersion","extra","assignmentVersion","shipmentId","assignmentId")) {
            requests.clear();
            assertThrows(IllegalStateException.class,()->NativeCodPreflight.verify(ref,pair,end,original,path->{
                var response=get(path);
                if(requests.size()==3) {
                    if(field.equals("parcelIds")) response.putArray(field).add(pair.getFirst().parcelId().toString()).add(pair.getFirst().parcelId().toString());
                    else response.put(field,field.equals("expectedVnd")?Long.toString(original.amountVnd()):"changed");
                }
                return response;
            }));
            assertEquals(3,requests.size());
        }
    }
    @Test void differentValidAmountOrObligationCannotSatisfyTheOriginal() {
        for (boolean wrongId : List.of(true,false)) {
            requests.clear();
            assertThrows(IllegalStateException.class, () -> NativeCodPreflight.verify(ref,pair,end,original,path -> {
                var response=get(path);
                if (requests.size()!=3) return response;
                return wrongId ? response.put("obligationId",UUID.randomUUID().toString())
                               : response.put("expectedVnd",7654321L);
            }));
            assertEquals(3,requests.size());
        }
    }

    @Test void rejectAnotherShipmentOrAnExtendedQuoteBeforeReading() {
        var wrong = new NativeCodCohortProof.Original(UUID.randomUUID(),original.obligation(),
                original.amountVnd(),original.from(),original.until());
        var extended = new NativeCodCohortProof.Original(shipment,original.obligation(),
                original.amountVnd(),original.from(),original.until().plusNanos(1000));
        for (var changed : List.of(wrong,extended))
            assertThrows(IllegalStateException.class, () -> NativeCodPreflight.verify(ref,pair,end,changed,this::get));
        assertTrue(requests.isEmpty());
    }

    @Test void expiryAndCohortMismatchFailBeforeRead() {
        assertThrows(IllegalStateException.class,()->NativeCodPreflight.verify(ref,pair,Instant.EPOCH,original,this::get));
        var start=BusinessCodBrowserConfiguration.START;
        NativeCodPreflight.requireQuote(start,BusinessCodBrowserConfiguration.END);
        assertThrows(IllegalStateException.class,()->NativeCodPreflight.requireQuote(start.plusNanos(1000),BusinessCodBrowserConfiguration.END));
        assertTrue(requests.isEmpty());
    }
}

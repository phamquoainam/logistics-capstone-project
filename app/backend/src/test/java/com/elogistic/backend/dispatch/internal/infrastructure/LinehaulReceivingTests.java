package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Native resource/input boundary fixtures; not actual receiving acceptance. */
class LinehaulReceivingTests {
    private final DataSource source=mock(DataSource.class);
    private final LinehaulReceiving.Access access=mock(LinehaulReceiving.Access.class);
    private final UUID site=UUID.randomUUID(),trip=UUID.randomUUID(),key=UUID.randomUUID();
    @AfterEach void release(){if(TransactionSynchronizationManager.hasResource(source))TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.clear();}
    private static void rejects(LinehaulPlanning.Code code,org.junit.jupiter.api.function.Executable work){assertEquals(code,assertThrows(LinehaulPlanning.Failure.class,work).code());}
    private Connection nativeResource()throws Exception {
        var c=mock(Connection.class);when(c.getAutoCommit()).thenReturn(false);when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        when(access.accountId()).thenReturn(UUID.randomUUID());when(access.sessionId()).thenReturn(UUID.randomUUID());when(access.requestId()).thenReturn(UUID.randomUUID());when(access.securityVersion()).thenReturn(1L);return c;
    }
    private LinehaulReceiving.Command input(LinehaulReceiving.Scan scan,List<UUID> scans,List<UUID> damaged){return new LinehaulReceiving.Command(trip,5,scan,scans,damaged);}
    @Test void disabledOrNonapprovedEnvironmentNeverAcquiresAConnection() {
        for(String env:List.of("LOCAL","TEST","STAGING","PRODUCTION","DISABLED")) {
            rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->new JdbcLinehaulReceiving(source,false,env).list(null,site,null,50));
            if(!Set.of("LOCAL","TEST").contains(env))rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->new JdbcLinehaulReceiving(source,true,env).detail(null,site,trip,v->null));
        }verifyNoInteractions(source,access);
    }
    @Test void actualWritableReadCommittedAndSynchronizationAreMandatory()throws Exception {
        var port=new JdbcLinehaulReceiving(source,true,"TEST");rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,site,null,50));
        var c=nativeResource();when(c.isReadOnly()).thenReturn(true);rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,site,null,50));when(c.isReadOnly()).thenReturn(false);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,site,null,50));TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        when(c.getAutoCommit()).thenReturn(true);rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,site,null,50));when(c.getAutoCommit()).thenReturn(false);
        when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_SERIALIZABLE);rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,site,null,50));when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.clearSynchronization();rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.list(access,site,null,50));verify(c,never()).prepareStatement(anyString());verifyNoInteractions(source,access);
    }
    @Test void destinationAndNativeSessionCannotBeSubstitutedByTripOrOperationKey()throws Exception {
        var c=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.list(access,new UUID(0,0),null,50));verify(access,never()).accountId();
        when(access.sessionId()).thenReturn(null);rejects(LinehaulPlanning.Code.AUTHORITY_REQUIRED,()->port.detail(access,site,trip,v->null));
        verify(c,never()).prepareStatement(anyString());
    }
    @Test void revokedNativeProofStopsBeforeOwnerReadOrMutation()throws Exception {
        var c=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");
        doThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.SESSION_INVALID)).when(access).requireCurrent(any());
        rejects(LinehaulPlanning.Code.SESSION_INVALID,()->port.command(access,site,key,LinehaulReceiving.Operation.CONFIRM,input(null,List.of(UUID.randomUUID()),null),v->null));
        verify(access,never()).accountId();verify(c,never()).prepareStatement(anyString());
    }
    @Test void scanCannotCarryConfirmationDamageOrCallerHolderFacts()throws Exception {
        var c=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");
        for(String value:List.of(""," "," code","code ","x".repeat(161)))rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,site,key,LinehaulReceiving.Operation.SCAN,input(new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,value),null,null),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,site,key,LinehaulReceiving.Operation.SCAN,input(new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,"seal"),List.of(),null),v->null));
        assertEquals(Set.of("tripId","expectedVersion","scan","scanIds","damagedParcelIds"),Arrays.stream(LinehaulReceiving.Command.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).collect(java.util.stream.Collectors.toSet()));
        verify(c,never()).prepareStatement(anyString());
    }
    @Test void reconciliationAndConfirmationKeepDistinctBoundedExactReferences()throws Exception {
        var c=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");var scan=UUID.randomUUID();var parcel=UUID.randomUUID();
        for(var scans:List.of(List.<UUID>of(),List.of(scan,scan),List.of(new UUID(0,0)),Collections.nCopies(202,scan)))rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,site,key,LinehaulReceiving.Operation.CONFIRM,input(null,scans,null),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,site,key,LinehaulReceiving.Operation.CONFIRM,input(null,List.of(scan),List.of(parcel)),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,site,key,LinehaulReceiving.Operation.RECONCILE,input(null,List.of(scan),null),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,site,key,LinehaulReceiving.Operation.RECONCILE,input(null,List.of(scan),List.of(parcel,parcel)),v->null));
        verify(c,never()).prepareStatement(anyString());
    }
    @Test void staleMalformedKeysVersionsAndUnboundedListsNeverReachOwnerSql()throws Exception {
        var c=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");
        for(long version:List.of(-1L,0L,9007199254740991L,Long.MAX_VALUE))rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.command(access,site,key,LinehaulReceiving.Operation.RECONCILE,new LinehaulReceiving.Command(trip,version,null,List.of(),List.of()),v->null));
        for(int limit:List.of(-1,0,51,Integer.MAX_VALUE))rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.list(access,site,null,limit));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.recover(access,site,new UUID(0,0),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.detail(access,site,null,v->null));verify(c,never()).prepareStatement(anyString());
    }
    private LinehaulReceiving.Workspace received() {
        var time=java.time.Instant.parse("2026-12-04T00:00:00Z");var parcel=UUID.randomUUID();var shipment=UUID.randomUUID();var scanId=UUID.randomUUID();var seal=UUID.randomUUID();
        var route=new StationNetworkRoutes.Route(UUID.randomUUID(),1,site,"DESTINATION",1,UUID.randomUUID(),1,"DATASET","ROAD","FROM","TO",time,null);
        var value=new LinehaulPlanning.Trip(trip,"TRIP",5,"RECEIVED",UUID.randomUUID(),1,new LinehaulPlanning.Seal(seal,1,time),route,new LinehaulPlanning.Assignment(UUID.randomUUID(),1,UUID.randomUUID(),"Driver"),List.of(new LinehaulPlanning.Item(parcel,shipment,null)),time,time,"LINEHAUL");
        var arrival=new LinehaulTransport.Event(UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,4,time,UUID.randomUUID(),UUID.randomUUID());
        var scan=new LinehaulReceiving.ObservedScan(scanId,LinehaulReceiving.ScanKind.PARCEL,"observed-in-component-fixture",LinehaulReceiving.Classification.MATCHED,parcel,time);
        var receipt=new LinehaulReceiving.ReceivingReceipt(UUID.randomUUID(),UUID.randomUUID(),arrival.id(),5,List.of(new LinehaulReceiving.AcceptedItem(parcel,shipment,scanId,2,3)),time);
        return new LinehaulReceiving.Workspace("LINEHAUL_RECEIVING_1",site,value,arrival,List.of(scan),new LinehaulReceiving.Reconciliation(false,List.of(),List.of(),List.of(),List.of(),List.of(),List.of()),List.of(receipt),List.of(),false);
    }
    private void ownerMetadata(Connection connection,java.util.function.Function<String,String> raw)throws Exception {
        doAnswer(invocation->{
            assertTrue(((String)invocation.getArgument(0)).contains("dispatch.linehaul_receiving_read("));
            var statement=mock(PreparedStatement.class);var rows=mock(ResultSet.class);var metadata=mock(ResultSetMetaData.class);var mode=new java.util.concurrent.atomic.AtomicReference<String>();
            doAnswer(x->{if((int)x.getArgument(0)==6)mode.set(x.getArgument(1));return null;}).when(statement).setString(anyInt(),anyString());
            when(metadata.getColumnCount()).thenReturn(1);when(rows.getMetaData()).thenReturn(metadata);when(rows.next()).thenReturn(true,false);when(rows.getString(1)).thenAnswer(x->raw.apply(mode.get()));when(statement.executeQuery()).thenReturn(rows);return statement;
        }).when(connection).prepareStatement(anyString());
    }
    @Test void ownReceivingHistoryDoesNotConferPresentHoldingsOrEscapedAuthority()throws Exception {
        var connection=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");var workspace=received();
        var parcel=workspace.trip().items().getFirst();var json=tools.jackson.databind.json.JsonMapper.builder().build();
        var result=new LinehaulReceiving.Result(workspace,new LinehaulPlanning.Receipt(key,trip,"RECEIVING_CONFIRM",5,"COMMITTED",false));
        String resultJson=json.writeValueAsString(result),workspaceJson=json.writeValueAsString(workspace);ownerMetadata(connection,mode->"COMMAND".equals(mode)?resultJson:workspaceJson);
        var escaped=new java.util.concurrent.atomic.AtomicReference<LinehaulReceiving.View>();
        port.recover(access,site,key,view->{
            view.requireExpected(parcel.parcelId(),parcel.shipmentId());view.requireRecorded(parcel.parcelId(),parcel.shipmentId());
            // The current detail deliberately contains immutable receipt history but no Site-held parcels.
            rejects(LinehaulPlanning.Code.RESOURCE_NOT_FOUND,()->view.requireHeld(parcel.parcelId(),parcel.shipmentId()));
            escaped.set(view);return null;
        });
        rejects(LinehaulPlanning.Code.AUTHORITY_REQUIRED,()->escaped.get().workspace());
        port.detail(access,site,trip,view->{
            rejects(LinehaulPlanning.Code.RESOURCE_NOT_FOUND,()->view.requireRecorded(parcel.parcelId(),parcel.shipmentId()));
            Object original=TransactionSynchronizationManager.unbindResource(source);
            try {TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(connection));rejects(LinehaulPlanning.Code.AUTHORITY_REQUIRED,()->view.requireCurrent(original));}
            finally {TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,original);}
            return null;
        });
    }
    @Test void wrongDestinationCausalScanAndInventedHoldersNeverIssueAView()throws Exception {
        var connection=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");var workspace=received();var json=tools.jackson.databind.json.JsonMapper.builder().build();
        var raw=new java.util.concurrent.atomic.AtomicReference<>(json.writeValueAsString(workspace));ownerMetadata(connection,mode->raw.get());
        for(int kind=0;kind<7;kind++) {
            var node=(tools.jackson.databind.node.ObjectNode)json.readTree(json.writeValueAsString(workspace));
            switch(kind) {
                case 0 -> ((tools.jackson.databind.node.ObjectNode)node.get("trip").get("route")).put("destinationSiteId",UUID.randomUUID().toString());
                case 1 -> ((tools.jackson.databind.node.ObjectNode)node.get("arrival")).put("operation","DEPART");
                case 2 -> ((tools.jackson.databind.node.ObjectNode)node.get("scans").get(0)).put("parcelId",UUID.randomUUID().toString());
                case 3 -> node.put("canConfirm",true);
                case 4 -> ((tools.jackson.databind.node.ArrayNode)node.get("destinationHeldParcelIds")).add(UUID.randomUUID().toString());
                case 5 -> ((tools.jackson.databind.node.ObjectNode)node.get("trip")).put("version",6);
                case 6 -> {
                    ((tools.jackson.databind.node.ObjectNode)node.get("trip")).put("version",6);
                    ((tools.jackson.databind.node.ObjectNode)node.get("receivingReceipts").get(0)).put("tripVersion",6);
                }
            }
            raw.set(json.writeValueAsString(node));var called=new java.util.concurrent.atomic.AtomicBoolean();
            rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.detail(access,site,trip,view->{called.set(true);return null;}));assertFalse(called.get());
        }
    }


    private LinehaulReceiving.RoutedWorkspace routedReceived(){
        var w=received();var t=w.trip();var leg=t.route();UUID originalDestination=UUID.randomUUID();
        var original=new StationNetworkRoutes.Route(leg.originSiteId(),leg.originSiteVersion(),originalDestination,"ORIGINAL",1,UUID.randomUUID(),1,leg.datasetVersion(),leg.serviceCode(),leg.originAreaCode(),leg.destinationAreaCode(),leg.effectiveFrom(),leg.effectiveTo());
        var tripValue=new LinehaulPlanning.Trip(t.id(),t.code(),t.version(),t.state(),t.manifestId(),t.manifestVersion(),t.seal(),original,t.assignment(),t.items(),t.createdAt(),t.updatedAt(),"LOCAL_TEST");
        UUID revision=UUID.randomUUID();var continuations=List.of(new LinehaulEffectiveRoute.Continuation(site,List.of()));
        var current=new LinehaulEffectiveRoute("LINEHAUL_EFFECTIVE_ROUTE_2",tripValue.id(),tripValue.version(),t.assignment().id(),t.assignment().version(),t.manifestId(),t.manifestVersion(),t.seal().id(),LinehaulEffectiveRoute.RouteKind.REROUTED,1,revision,originalDestination,leg,LinehaulEffectiveRoute.ContinuationStatus.APPROVED,continuations);
        var atArrival=new LinehaulEffectiveRoute(current.schemaVersion(),current.tripId(),w.arrival().tripVersion(),current.assignmentId(),current.assignmentVersion(),current.manifestId(),current.manifestVersion(),current.sealId(),current.routeKind(),current.routeVersion(),current.routeRevisionId(),current.originalDestinationSiteId(),current.effectiveLeg(),current.continuationStatus(),current.continuations());
        return new LinehaulReceiving.RoutedWorkspace("LINEHAUL_RECEIVING_ROUTING_2",site,tripValue,w.arrival(),w.scans(),w.reconciliation(),w.receivingReceipts(),w.destinationHeldParcelIds(),w.canConfirm(),current,atArrival);
    }
    @Test void routedHistoryKeepsOriginalTripAndArrivalButDoesNotIssueCurrentHoldings()throws Exception{
        var connection=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");var w=routedReceived();var item=w.trip().items().getFirst();
        var json=tools.jackson.databind.json.JsonMapper.builder().build();var result=new LinehaulReceiving.RoutedResult(w,new LinehaulPlanning.Receipt(key,trip,"RECEIVING_CONFIRM",5,"COMMITTED",true));
        ownerMetadata(connection,mode->{assertTrue(Set.of("COMMAND_ROUTING_2","DETAIL_ROUTING_2").contains(mode));return json.writeValueAsString(mode.equals("COMMAND_ROUTING_2")?result:w);});
        var escaped=new java.util.concurrent.atomic.AtomicReference<LinehaulReceiving.RoutedView>();
        port.routedRecover(access,site,key,v->{assertEquals(w,v.routedWorkspace());assertNotEquals(site,v.workspace().trip().route().destinationSiteId());v.requireRecorded(item.parcelId(),item.shipmentId());rejects(LinehaulPlanning.Code.RESOURCE_NOT_FOUND,()->v.requireHeld(item.parcelId(),item.shipmentId()));escaped.set(v);return null;});
        rejects(LinehaulPlanning.Code.AUTHORITY_REQUIRED,()->escaped.get().routedWorkspace());
        port.routedDetail(access,site,trip,v->{assertEquals(4,v.routedWorkspace().arrivalRoute().tripVersion());assertEquals(5,v.routedWorkspace().effectiveRoute().tripVersion());rejects(LinehaulPlanning.Code.RESOURCE_NOT_FOUND,()->v.requireRecorded(item.parcelId(),item.shipmentId()));return null;});
        var callbacks=List.copyOf(TransactionSynchronizationManager.getSynchronizations());doThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.SESSION_INVALID)).when(access).requireCurrent(any());
        rejects(LinehaulPlanning.Code.SESSION_INVALID,()->port.routedDetail(access,site,trip,v->null));
        // Owner source currentness itself is checked again at commit, not an escaped DTO.
        ownerMetadata(connection,mode->"{}");for(var callback:callbacks)rejects(LinehaulPlanning.Code.AUTHORITY_REQUIRED,()->callback.beforeCommit(false));
    }
    @Test void routedReceivingRejectsForeignReceiverArrivalRevisionAndCoercedSourceBeforeIssuing()throws Exception{
        var connection=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");var w=routedReceived();var json=tools.jackson.databind.json.JsonMapper.builder().build();
        var raw=new java.util.concurrent.atomic.AtomicReference<>(json.writeValueAsString(w));ownerMetadata(connection,mode->raw.get());
        for(int kind=0;kind<8;kind++){
            var node=(tools.jackson.databind.node.ObjectNode)json.readTree(json.writeValueAsString(w));
            switch(kind){
                case 0->node.put("destinationSiteId",UUID.randomUUID().toString());
                case 1->((tools.jackson.databind.node.ObjectNode)node.get("effectiveRoute").get("effectiveLeg")).put("destinationSiteId",UUID.randomUUID().toString());
                case 2->((tools.jackson.databind.node.ObjectNode)node.get("arrivalRoute")).put("tripVersion",3);
                case 3->((tools.jackson.databind.node.ObjectNode)node.get("arrivalRoute")).put("routeRevisionId",UUID.randomUUID().toString());
                case 4->((tools.jackson.databind.node.ObjectNode)node.get("effectiveRoute")).put("routeVersion","1");
                case 5->node.putNull("arrivalRoute");
                case 6->((tools.jackson.databind.node.ObjectNode)node.get("trip")).put("driverToken","forbidden-source-field");
                case 7->((tools.jackson.databind.node.ArrayNode)node.get("destinationHeldParcelIds")).add(UUID.randomUUID().toString());
            }
            raw.set(json.writeValueAsString(node));var called=new java.util.concurrent.atomic.AtomicBoolean();rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.routedDetail(access,site,trip,v->{called.set(true);return null;}));assertFalse(called.get());
        }
        raw.set(json.writeValueAsString(w));rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.detail(access,site,trip,v->null));
        raw.set(json.writeValueAsString(new LinehaulReceiving.RoutedResult(null,new LinehaulPlanning.Receipt(key,trip,"RECEIVING_CONFIRM",5,"COMMITTED",true))));rejects(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,()->port.routedRecover(access,site,key,v->null));
    }
    @Test void routedReceivingCommandRequiresExactBoundedRouteAndOriginalOperationInputBeforeSql()throws Exception{
        var connection=nativeResource();var port=new JdbcLinehaulReceiving(source,true,"TEST");var scan=UUID.randomUUID();
        var invalid=new ArrayList<LinehaulHandover.RouteReference>();invalid.add(null);invalid.add(new LinehaulHandover.RouteReference(-1,null));invalid.add(new LinehaulHandover.RouteReference(0,scan));invalid.add(new LinehaulHandover.RouteReference(1,null));invalid.add(new LinehaulHandover.RouteReference(1,new UUID(0,0)));invalid.add(new LinehaulHandover.RouteReference(9007199254740992L,scan));
        for(var route:invalid)rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.routedCommand(access,site,key,LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.RoutedCommand(trip,5,null,List.of(scan),null,route),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.routedCommand(access,site,key,LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.RoutedCommand(trip,5,null,List.of(scan,scan),null,new LinehaulHandover.RouteReference(0,null)),v->null));
        rejects(LinehaulPlanning.Code.VALIDATION_FAILED,()->port.routedList(access,site,null,51));verify(connection,never()).prepareStatement(anyString());
    }
}

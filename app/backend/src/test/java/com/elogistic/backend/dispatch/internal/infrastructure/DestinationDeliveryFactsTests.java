package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.elogistic.backend.dispatch.api.DestinationDeliveryFacts.Code.*;

/** Source-boundary fixtures only; genuine physical facts need native PG cases. */
class DestinationDeliveryFactsTests {
    private final DataSource source=mock(DataSource.class);
    private final DestinationDeliveryFacts.Access access=mock(DestinationDeliveryFacts.Access.class);
    private final UUID site=UUID.randomUUID(),parcel=UUID.randomUUID(),shipment=UUID.randomUUID();
    private final Instant time=Instant.parse("2026-12-04T00:00:00Z");
    private final JsonMapper json=JsonMapper.builder().build();
    @AfterEach void release(){if(TransactionSynchronizationManager.hasResource(source))TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.clear();}
    private static void rejects(DestinationDeliveryFacts.Code code,Executable work){assertEquals(code,assertThrows(DestinationDeliveryFacts.Failure.class,work).code());}
    private JdbcDestinationDeliveryFacts port(){return new JdbcDestinationDeliveryFacts(source,true,"TEST");}
    private Connection resource()throws Exception{
        var c=mock(Connection.class);when(c.getAutoCommit()).thenReturn(false);when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);TransactionSynchronizationManager.initSynchronization();
        when(access.accountId()).thenReturn(UUID.randomUUID());when(access.sessionId()).thenReturn(UUID.randomUUID());when(access.securityVersion()).thenReturn(1L);when(access.requestId()).thenReturn(UUID.randomUUID());return c;
    }
    private void owner(Connection c,Supplier<String> raw)throws Exception{
        doAnswer(call->{
            assertEquals("SELECT CAST(dispatch.destination_delivery_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",call.getArgument(0));
            var statement=mock(PreparedStatement.class);var rows=mock(ResultSet.class);var metadata=mock(ResultSetMetaData.class);
            when(metadata.getColumnCount()).thenReturn(1);when(rows.getMetaData()).thenReturn(metadata);
            when(rows.next()).thenReturn(true,false);when(rows.getString(1)).thenAnswer(x->raw.get());when(statement.executeQuery()).thenReturn(rows);return statement;
        }).when(c).prepareStatement(anyString());
    }
    private DestinationDeliveryFacts.Page page(boolean received){
        UUID movement=received?UUID.randomUUID():null;
        var route=new StationNetworkRoutes.Route(UUID.randomUUID(),1,site,"DEST",1,UUID.randomUUID(),1,"DATASET","SERVICE","FROM","TO",time,null);
        var receiving=received?new DestinationDeliveryFacts.Receiving(UUID.randomUUID(),movement,UUID.randomUUID(),5,UUID.randomUUID(),time,route):null;
        var held=new DestinationDeliveryFacts.Held(parcel,shipment,received?3:1,movement,receiving,received?1:0,"a".repeat(64),List.of());
        return new DestinationDeliveryFacts.Page(DestinationDeliveryFacts.SCHEMA,new DestinationDeliveryFacts.Site(site,"DEST","STATION","TO",1),List.of(held),1,null);
    }
    private String raw(DestinationDeliveryFacts.Page page){return json.writeValueAsString(page);}
    @Test void defaultOffAndOtherEnvironmentsNeverAcquireAConnection(){
        for(String env:List.of("LOCAL","TEST","STAGING","PRODUCTION","DISABLED")){
            rejects(ELIGIBILITY_UNAVAILABLE,()->new JdbcDestinationDeliveryFacts(source,false,env).detail(null,site,parcel,v->null));
            if(!Set.of("LOCAL","TEST").contains(env))rejects(ELIGIBILITY_UNAVAILABLE,()->new JdbcDestinationDeliveryFacts(source,true,env).detail(null,site,parcel,v->null));
        }verifyNoInteractions(source,access);
    }
    @Test void actualWritableReadCommittedAndSynchronizationCannotBeForged()throws Exception{
        rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->null));var c=resource();
        when(c.isReadOnly()).thenReturn(true);rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->null));when(c.isReadOnly()).thenReturn(false);
        when(c.getAutoCommit()).thenReturn(true);rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->null));when(c.getAutoCommit()).thenReturn(false);
        when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_SERIALIZABLE);rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->null));when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->null));TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        TransactionSynchronizationManager.clearSynchronization();rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->null));verify(c,never()).prepareStatement(anyString());
    }
    @Test void missingNativeIdentityAndInvalidQueriesNeverReachOwnerSql()throws Exception{
        var c=resource();var p=port();
        for(int limit:List.of(-1,0,51,Integer.MAX_VALUE))rejects(VALIDATION_FAILED,()->p.list(access,site,null,null,limit,v->null));
        rejects(VALIDATION_FAILED,()->p.detail(access,site,new UUID(0,0),v->null));rejects(VALIDATION_FAILED,()->p.list(access,site,null,new UUID(0,0),1,v->null));
        rejects(VALIDATION_FAILED,()->p.list(access,site,parcel,UUID.randomUUID(),1,v->null));
        when(access.sessionId()).thenReturn(null);rejects(AUTHORITY_REQUIRED,()->p.detail(access,site,parcel,v->null));verify(c,never()).prepareStatement(anyString());
    }
    @Test void initialIntakeAndReceivedFactsStayDistinctWithoutEligibilityOrBusinessWrites()throws Exception{
        var c=resource();var p=port();
        for(boolean received:List.of(false,true)){
            var page=page(received);owner(c,()->raw(page));
            assertEquals(page,p.detail(access,site,parcel,v->{v.requireHeld(parcel,shipment);return v.page();}));
            assertEquals(received,page.items().getFirst().receiving()!=null);
        }
        var inbound=page(true);
        var rows=new ArrayList<>(inbound.items());
        for(long version:List.of(2L,5L,7L)) {
            rows.add(new DestinationDeliveryFacts.Held(UUID.randomUUID(),UUID.randomUUID(),version,UUID.randomUUID(),
                    null,version==2?0:(version-3)/2,"a".repeat(64),List.of()));
        }
        rows.sort(Comparator.comparing(row->row.parcelId().toString()));
        var mixed=new DestinationDeliveryFacts.Page(inbound.schemaVersion(),inbound.site(),rows,4,null);
        owner(c,()->raw(mixed));
        assertEquals(mixed,p.list(access,site,null,null,25,DestinationDeliveryFacts.View::page));
        assertEquals(3,mixed.items().stream().filter(DestinationDeliveryFacts.Held::nonDeliveryReceipt).count());
        var local=new JdbcDestinationDeliveryFacts(source,true,"LOCAL");
        rejects(ELIGIBILITY_UNAVAILABLE,()->local.list(access,site,null,null,25,DestinationDeliveryFacts.View::page));
        assertEquals(Set.of("parcelId","shipmentId","custodyVersion","currentMovementId","receiving","completedLegs","physicalRevision","discrepancies"),
            Arrays.stream(DestinationDeliveryFacts.Held.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).collect(java.util.stream.Collectors.toSet()));
        verify(c,never()).createStatement();
    }
    @Test void physicalTotalsCannotHideRowsOrInventAnotherPage()throws Exception{
        var c=resource();
        var first=page(true);
        var missing=new DestinationDeliveryFacts.Page(first.schemaVersion(),first.site(),List.of(),1,null);
        owner(c,()->raw(missing));
        rejects(ELIGIBILITY_UNAVAILABLE,()->port().list(access,site,null,null,25,v->v.page()));
        rejects(ELIGIBILITY_UNAVAILABLE,()->port().list(access,site,parcel,null,25,v->v.page()));
        assertEquals(missing,port().list(access,site,null,parcel,25,v->v.page()));
        var extra=new DestinationDeliveryFacts.Page(first.schemaVersion(),first.site(),first.items(),1,parcel);
        owner(c,()->raw(extra));
        rejects(ELIGIBILITY_UNAVAILABLE,()->port().list(access,site,null,null,1,v->v.page()));
        var truncated=new DestinationDeliveryFacts.Page(first.schemaVersion(),first.site(),first.items(),2,null);
        owner(c,()->raw(truncated));
        rejects(ELIGIBILITY_UNAVAILABLE,()->port().list(access,site,null,null,1,v->v.page()));
        rejects(ELIGIBILITY_UNAVAILABLE,()->port().list(access,site,parcel,null,1,v->v.page()));
        var more=new DestinationDeliveryFacts.Page(first.schemaVersion(),first.site(),first.items(),2,parcel);
        owner(c,()->raw(more));
        assertEquals(more,port().list(access,site,null,null,1,v->v.page()));
        rejects(ELIGIBILITY_UNAVAILABLE,()->port().list(access,site,parcel,null,1,v->v.page()));
    }
    @Test void isolatedPickupArrivalRequiresOneLegPerPairAndCannotSupplyDeliveryAuthority()throws Exception{
        var c=resource();var p=port();var sample=page(true);
        var arrival=new DestinationDeliveryFacts.Held(parcel,shipment,4,UUID.randomUUID(),null,1,"a".repeat(64),List.of());
        var received=raw(new DestinationDeliveryFacts.Page(sample.schemaVersion(),sample.site(),List.of(arrival),1,null));
        owner(c,()->received);
        var held=p.detail(access,site,parcel,v->v.page().items().getFirst());
        assertTrue(held.pickupArrival());assertFalse(held.nonDeliveryReceipt());
        var local=new JdbcDestinationDeliveryFacts(source,true,"LOCAL");
        rejects(ELIGIBILITY_UNAVAILABLE,()->local.detail(access,site,parcel,v->v.page()));
        owner(c,()->received.replace("\"completedLegs\":1","\"completedLegs\":2"));
        rejects(ELIGIBILITY_UNAVAILABLE,()->p.detail(access,site,parcel,v->v.page()));
        owner(c,()->raw(sample).replace("\"custodyVersion\":3","\"custodyVersion\":4"));
        rejects(ELIGIBILITY_UNAVAILABLE,()->p.detail(access,site,parcel,v->v.page()));
    }
    @Test void unifiedTestRequiresFinalLinehaulEvidenceForEvenPickupVersions()throws Exception{
        var c=resource();
        var complete=raw(page(true)).replace("\"custodyVersion\":3","\"custodyVersion\":4");
        owner(c,()->complete);
        var enabled=new JdbcDestinationDeliveryFacts(source,true,"TEST",true);
        var local=new JdbcDestinationDeliveryFacts(source,true,"LOCAL",true);
        var held=enabled.detail(access,site,parcel,v->v.page().items().getFirst());
        assertTrue(held.receivedPickup());
        assertNotNull(held.receiving());
        assertFalse(held.pickupArrival());
        rejects(ELIGIBILITY_UNAVAILABLE,()->local.detail(access,site,parcel,v->v.page()));
        rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->v.page()));
        owner(c,()->complete.replace("\"completedLegs\":1","\"completedLegs\":2"));
        rejects(ELIGIBILITY_UNAVAILABLE,()->enabled.detail(access,site,parcel,v->v.page()));
    }

    @Test void unknownDuplicateTrailingAndMissingJsonCannotBecomeAValidSource()throws Exception{
        var c=resource();var original=raw(page(true));
        for(String value:List.of(original.replaceFirst("\\{","{\"eligible\":true,"),original+" {}",original.replace("\"custodyVersion\":3","\"custodyVersion\":null"),
            original.replace("\"custodyVersion\":3,",""),original.replace("\"custodyVersion\":3","\"custodyVersion\":3,\"custodyVersion\":3"))){
            owner(c,()->value);rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->v.page()));
        }
    }
    @Test void contradictoryChainReceiptRouteAndVersionMetadataCannotProveHoldings()throws Exception{
        var c=resource();var original=raw(page(true));
        for(String value:List.of(original.replace("\"custodyVersion\":3","\"custodyVersion\":2"),original.replace("\"completedLegs\":1","\"completedLegs\":0"),
            original.replace("\"physicalRevision\":\""+"a".repeat(64)+"\"","\"physicalRevision\":\"invalid\""),
            original.replace("\"shipmentId\":\""+shipment+"\"","\"shipmentId\":null"),original.replace("\"destinationCode\":\"DEST\"","\"destinationCode\":\"OTHER\""))){
            owner(c,()->value);rejects(ELIGIBILITY_UNAVAILABLE,()->port().detail(access,site,parcel,v->v.page()));
        }
    }
    @Test void exactCurrentBindingsAndCallbackLifetimeCannotBeEscaped()throws Exception{
        var c=resource();var page=page(true);owner(c,()->raw(page));var escaped=new AtomicReference<DestinationDeliveryFacts.View>();
        port().detail(access,site,parcel,v->{
            rejects(RESOURCE_NOT_FOUND,()->v.requireHeld(parcel,UUID.randomUUID()));rejects(RESOURCE_NOT_FOUND,()->v.requireHeld(UUID.randomUUID(),shipment));
            rejects(AUTHORITY_REQUIRED,()->v.requireCurrent(new Object()));escaped.set(v);return null;
        });rejects(AUTHORITY_REQUIRED,()->escaped.get().page());
    }
    @Test void authorityLostDuringProjectionPreventsReturningAnyFacts()throws Exception{
        var c=resource();var page=page(true);owner(c,()->raw(page));
        rejects(SESSION_INVALID,()->port().detail(access,site,parcel,v->{
            doThrow(new DestinationDeliveryFacts.Failure(SESSION_INVALID)).when(access).requireCurrent(any());return v.page();
        }));
    }
    @Test void sourceChangedBeforeCommitCannotValidateTheOldRead()throws Exception{
        var c=resource();var first=page(true);var raw=new AtomicReference<>(raw(first));owner(c,raw::get);
        port().detail(access,site,parcel,DestinationDeliveryFacts.View::page);
        // A genuine issuer closes public Access before its transaction commits.
        // The private native query still proves current session/scope/source;
        // reusing that expired callback would reject every successful read.
        doThrow(new DestinationDeliveryFacts.Failure(SESSION_INVALID)).when(access).requireCurrent(any());
        var commit=TransactionSynchronizationManager.getSynchronizations().getLast();
        assertDoesNotThrow(()->commit.beforeCommit(false));
        rejects(AUTHORITY_REQUIRED,()->commit.beforeCommit(true));
        raw.set(raw(first).replace("\"version\":1","\"version\":2"));
        rejects(AUTHORITY_REQUIRED,()->commit.beforeCommit(false));
        owner(c,()->{throw new DestinationDeliveryFacts.Failure(SESSION_INVALID);});
        rejects(SESSION_INVALID,()->commit.beforeCommit(false));
    }
    @Test void connectionHolderCannotBeReplacedInsideProjection()throws Exception{
        var c=resource();var page=page(true);owner(c,()->raw(page));
        rejects(AUTHORITY_REQUIRED,()->port().detail(access,site,parcel,v->{
            TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(c));return v.page();
        }));
    }
}

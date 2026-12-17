package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.PendingCodBookings;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Boundary fixtures only; genuine source/initialization is verified in PG cases. */
class DeliveryRestrictionReadsTests {
    private static final StationParcelReads.Binding B=new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID());
    private static final class Scope implements AutoCloseable {
        final DataSource source=mock(DataSource.class);
        final Connection connection=mock(Connection.class);
        final ConnectionHolder holder=new ConnectionHolder(connection);
        boolean current=true,accessLive=true,storageAvailable=true,rowAvailable=true;
        int heldChecks=0,metadataQueries=0;
        final StationParcelReads.Access access=new StationParcelReads.Access(){
            public void requireCurrent(Object r){if(!current||!accessLive||r!=holder)throw new SecurityException("ISSUED_ACCESS_DENIED");}
            public void requireHeld(StationParcelReads.Binding b){heldChecks++;if(!current||!B.equals(b))throw new SecurityException("HELD_BINDING_DENIED");}
        };
        Scope()throws Exception{
            when(connection.getAutoCommit()).thenReturn(false);when(connection.isReadOnly()).thenReturn(false);when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
            TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.bindResource(source,holder);
        }
        public void close(){TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setActualTransactionActive(false);TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);}
    }
    @Test void disabledAndMissingPolicyNeverBecomeClearOrQueryStorage()throws Exception{
        try(var scope=new Scope()){
            for(boolean enabled:List.of(false,true)){
                var port=new JdbcDeliveryRestrictionReads(scope.source,enabled,Optional::empty);
                var result=port.read(scope.access,B,v->{v.requireCurrent(scope.connection);return v.result();});
                assertInstanceOf(DeliveryRestrictionReads.Unavailable.class,result);
            }
            verifyNoInteractions(scope.source);
        }
    }
    @Test void unsupportedPolicyVersionFailsClosedBeforeLockOrStorage()throws Exception{
        try(var scope=new Scope()){
            var port=new JdbcDeliveryRestrictionReads(scope.source,true,()->Optional.of(new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE","2")));
            assertEquals(new DeliveryRestrictionReads.Unavailable(DeliveryRestrictionReads.UnavailableReason.POLICY_UNAVAILABLE),port.read(scope.access,B,DeliveryRestrictionReads.View::result));
            verifyNoInteractions(scope.source);
        }
    }
    @Test void issuedAccessAndExactHeldBindingAreRequiredEvenWhenSourceIsUnavailable()throws Exception{
        try(var scope=new Scope()){
            var port=new JdbcDeliveryRestrictionReads(scope.source,false,Optional::empty);
            assertThrows(SecurityException.class,()->port.read(scope.access,new StationParcelReads.Binding(UUID.randomUUID(),B.shipmentId()),DeliveryRestrictionReads.View::result));
            scope.current=false;assertThrows(SecurityException.class,()->port.read(scope.access,B,DeliveryRestrictionReads.View::result));
            verifyNoInteractions(scope.source);
        }
    }
    @Test void viewCannotEscapeItsThreadCallbackOrPhysicalResource()throws Exception{
        try(var scope=new Scope()){
            var port=new JdbcDeliveryRestrictionReads(scope.source,false,Optional::empty);var escaped=new AtomicReference<DeliveryRestrictionReads.View>();
            port.read(scope.access,B,v->{escaped.set(v);assertThrows(IllegalStateException.class,()->v.requireCurrent(new Object()));
                AtomicReference<Throwable> failure=new AtomicReference<>();Thread other=new Thread(()->{try{v.result();}catch(Throwable e){failure.set(e);}});
                other.start();try{other.join();}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}assertInstanceOf(IllegalStateException.class,failure.get());return v.result();});
            assertThrows(IllegalStateException.class,()->escaped.get().result());
        }
    }
    @Test void revokedAccessDuringProjectionCannotReturnAnUnavailableSuccess()throws Exception{
        try(var scope=new Scope()){
            var port=new JdbcDeliveryRestrictionReads(scope.source,false,Optional::empty);
            assertThrows(SecurityException.class,()->port.read(scope.access,B,v->{var result=v.result();scope.current=false;return result;}));
        }
    }
    @Test void autoCommitReadOnlySnapshotAndUnjoinedResourcesAreRejected()throws Exception{
        try(var scope=new Scope()){
            var port=new JdbcDeliveryRestrictionReads(scope.source,false,Optional::empty);
            when(scope.connection.getAutoCommit()).thenReturn(true);assertThrows(IllegalStateException.class,()->port.read(scope.access,B,DeliveryRestrictionReads.View::result));when(scope.connection.getAutoCommit()).thenReturn(false);
            when(scope.connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_REPEATABLE_READ);assertThrows(IllegalStateException.class,()->port.read(scope.access,B,DeliveryRestrictionReads.View::result));when(scope.connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);assertThrows(IllegalStateException.class,()->port.read(scope.access,B,DeliveryRestrictionReads.View::result));TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            TransactionSynchronizationManager.setActualTransactionActive(false);assertThrows(IllegalStateException.class,()->port.read(scope.access,B,DeliveryRestrictionReads.View::result));
        }
    }
    private static void persistedFixture(Scope scope,Map<String,String> codes)throws Exception{
        when(scope.connection.prepareStatement(anyString())).thenAnswer(invocation->{
            String sql=invocation.getArgument(0);if(sql.startsWith("SELECT r.*")&&!scope.storageAvailable)throw new java.sql.SQLException("PRIVATE_SOURCE_CAUSE","42501");var statement=mock(PreparedStatement.class);
            when(statement.executeQuery()).thenAnswer(unused->{
                var row=mock(ResultSet.class);when(row.next()).thenReturn(!sql.startsWith("SELECT r.*")||scope.rowAvailable,false);
                if (sql.contains(" AS parcels")) {
                    var array = mock(java.sql.Array.class);
                    when(array.getArray()).thenReturn(new UUID[]{B.parcelId()});
                    when(row.getArray("parcels")).thenReturn(array);
                    when(row.getString("owner_type")).thenReturn(codes.getOrDefault("owner","PERSONAL"));
                    when(row.getObject("quote_id", UUID.class)).thenReturn(new UUID(9,10));
                    when(row.getString("snapshot")).thenReturn(codes.getOrDefault("snapshot", bookedSnapshot()));
                }
                if(sql.startsWith("SELECT r.*")){
                    when(row.getObject("source_reference",UUID.class)).thenReturn(new UUID(7,8));
                    when(row.getObject("quote_id",UUID.class)).thenReturn(new UUID(9,10));
                    when(row.getLong("revision")).thenReturn(1L);when(row.getLong("parcel_count")).thenReturn(1L);
                    when(row.getString("owner_type")).thenReturn("PERSONAL");
                    when(row.getString("policy_reference")).thenReturn("APPROVED-REFERENCE");when(row.getString("policy_version")).thenReturn("1");
                    for(String dimension:List.of("restriction","hold","cancellation","return"))when(row.getString(dimension+"_disposition")).thenReturn(codes.getOrDefault(dimension,"CLEAR"));
                    when(row.getString("quote_snapshot")).thenReturn(bookedSnapshot());
                }return row;
            });return statement;
        });
    }
    @Test void explicitBlockingDimensionsRemainDistinctWithoutActivatingFutureWriters()throws Exception{
        var fixtures=Map.of("restriction",List.of("ACTIVE_RESTRICTION"),"hold",List.of("ACTIVE_HOLD"),"cancellation",List.of("EFFECTIVE_CANCELLATION","BLOCKING_PENDING_CANCELLATION"),"return",List.of("ACTIVE_RETURN"));
        for(var dimension:fixtures.entrySet())for(String code:dimension.getValue())try(var scope=new Scope()){
            persistedFixture(scope,Map.of(dimension.getKey(),code));
            var port=new JdbcDeliveryRestrictionReads(scope.source,true,()->Optional.of(new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE","1")));
            var result=assertInstanceOf(DeliveryRestrictionReads.Available.class,port.read(scope.access,B,DeliveryRestrictionReads.View::result)).snapshot();
            var checks=Map.of("restriction",result.restriction(),"hold",result.hold(),"cancellation",result.cancellation(),"return",result.returnDisposition());
            assertEquals(new DeliveryRestrictionReads.Check(DeliveryRestrictionReads.Disposition.BLOCKING,DeliveryRestrictionReads.Reason.valueOf(code)),checks.get(dimension.getKey()));
            for(var other:checks.entrySet())if(!other.getKey().equals(dimension.getKey()))assertEquals(DeliveryRestrictionReads.Disposition.CLEAR,other.getValue().disposition());
        }
    }
    @Test void invalidNullAndUnapprovedNotApplicableNeverBecomeClear()throws Exception{
        for(String code:List.of("INVALID","NULL_FIXTURE","NOT_APPLICABLE"))try(var scope=new Scope()){
            var codes=new HashMap<String,String>();codes.put("restriction","NULL_FIXTURE".equals(code)?null:code);persistedFixture(scope,codes);
            var port=new JdbcDeliveryRestrictionReads(scope.source,true,()->Optional.of(new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE","1")));
            assertInstanceOf(DeliveryRestrictionReads.Unavailable.class,port.read(scope.access,B,DeliveryRestrictionReads.View::result));
        }
    }
    @Test void activationIsDefaultOffAndInvalidPolicyOrProductionFailsClosed()throws Exception{
        for(int scenario=0;scenario<4;scenario++)try(var scope=new Scope();var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()){
            context.getEnvironment().setActiveProfiles(scenario==3?new String[]{"customer","production"}:new String[]{"customer"});
            var properties=new HashMap<String,Object>();properties.put("shipping.pilot.environment","TEST");properties.put("customer.rollout","SANDBOX");
            if(scenario>0)properties.put("shipping.pilot.delivery-restrictions-enabled",true);
            if(scenario>1){properties.put("shipping.pilot.delivery-restrictions-policy-reference","M3-OPS09A-LOCAL-20261204");properties.put("shipping.pilot.delivery-restrictions-policy-version","2");}
            context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("isolated-policy-fixture",properties));
            context.registerBean(DataSource.class,()->scope.source);context.register(com.elogistic.backend.orders.internal.DeliveryRestrictionConfiguration.class);context.refresh();
            assertInstanceOf(DeliveryRestrictionReads.Unavailable.class,context.getBean(DeliveryRestrictionReads.class).read(scope.access,B,DeliveryRestrictionReads.View::result));verifyNoInteractions(scope.source);
        }
    }
    private static final DeliveryRestrictionReads.Policy POLICY=new DeliveryRestrictionReads.Policy("M3-OPS09A-LOCAL-20261204","1");
    private static void metadataFixture(Scope scope)throws Exception{
        when(scope.connection.prepareStatement(anyString())).thenAnswer(call->{
            String sql=call.getArgument(0);assertTrue(sql.startsWith("SELECT parcel_id,shipment_id,revision,source_reference,"));
            assertTrue(sql.endsWith("FROM orders.delivery_restriction_revision WHERE FALSE"));scope.metadataQueries++;
            if(!scope.storageAvailable)throw new java.sql.SQLException("OWNED_SOURCE_UNAVAILABLE","42501");
            var statement=mock(PreparedStatement.class);var rows=mock(ResultSet.class);when(rows.next()).thenReturn(false);when(statement.executeQuery()).thenReturn(rows);return statement;
        });
    }
    @Test void emptyPageAvailabilityAttestsSourcePolicyWithoutInventingHeldBindings()throws Exception{
        try(var scope=new Scope()){
            metadataFixture(scope);var port=new JdbcDeliveryRestrictionReads(scope.source,true,()->Optional.of(POLICY));
            var value=port.readAvailability(scope.access,v->{v.requireCurrent(scope.connection);return v.result();});
            assertEquals(new DeliveryRestrictionReads.SourceAvailable(DeliveryRestrictionReads.SCHEMA,POLICY),value);
            assertEquals(0,scope.heldChecks);assertTrue(scope.metadataQueries>=2);
            verify(scope.connection,never()).createStatement();
        }
    }
    @Test void availabilityDisabledMissingIncompatibleAndUnavailableStorageStayClosed()throws Exception{
        try(var scope=new Scope()){
            assertEquals(new DeliveryRestrictionReads.SourceUnavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE),new JdbcDeliveryRestrictionReads(scope.source,false,()->Optional.of(POLICY)).readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));
            assertEquals(new DeliveryRestrictionReads.SourceUnavailable(DeliveryRestrictionReads.UnavailableReason.POLICY_UNAVAILABLE),new JdbcDeliveryRestrictionReads(scope.source,true,Optional::empty).readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));
            assertEquals(new DeliveryRestrictionReads.SourceUnavailable(DeliveryRestrictionReads.UnavailableReason.POLICY_INCOMPATIBLE),new JdbcDeliveryRestrictionReads(scope.source,true,()->Optional.of(new DeliveryRestrictionReads.Policy(POLICY.reference(),"2"))).readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));
            verify(scope.connection,never()).prepareStatement(anyString());
            metadataFixture(scope);scope.storageAvailable=false;
            assertEquals(new DeliveryRestrictionReads.SourceUnavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE),new JdbcDeliveryRestrictionReads(scope.source,true,()->Optional.of(POLICY)).readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));
            assertEquals(0,scope.heldChecks);
        }
    }
    @Test void availabilityViewRequiresLiveWritableResourceThreadAndCallback()throws Exception{
        try(var scope=new Scope()){
            var port=new JdbcDeliveryRestrictionReads(scope.source,false,Optional::empty);var escaped=new AtomicReference<DeliveryRestrictionReads.AvailabilityView>();
            port.readAvailability(scope.access,v->{escaped.set(v);assertThrows(IllegalStateException.class,()->v.requireCurrent(new Object()));
                var failure=new AtomicReference<Throwable>();var other=new Thread(()->{try{v.result();}catch(Throwable e){failure.set(e);}});other.start();try{other.join();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}assertInstanceOf(IllegalStateException.class,failure.get());return v.result();});
            assertThrows(IllegalStateException.class,()->escaped.get().result());
            when(scope.connection.getAutoCommit()).thenReturn(true);assertThrows(IllegalStateException.class,()->port.readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));when(scope.connection.getAutoCommit()).thenReturn(false);
            when(scope.connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_REPEATABLE_READ);assertThrows(IllegalStateException.class,()->port.readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));when(scope.connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);assertThrows(IllegalStateException.class,()->port.readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            TransactionSynchronizationManager.setActualTransactionActive(false);assertThrows(IllegalStateException.class,()->port.readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));
        }
    }
    @Test void availabilityRechecksAuthorityAndPolicyBeforeReturning()throws Exception{
        try(var scope=new Scope()){
            metadataFixture(scope);var policy=new AtomicReference<>(Optional.of(POLICY));var port=new JdbcDeliveryRestrictionReads(scope.source,true,policy::get);
            assertThrows(SecurityException.class,()->port.readAvailability(scope.access,v->{scope.current=false;return v.result();}));scope.current=true;
            assertThrows(IllegalStateException.class,()->port.readAvailability(scope.access,v->{var value=v.result();policy.set(Optional.empty());return value;}));
            assertEquals(0,scope.heldChecks);
        }
    }
    @Test void availabilityRechecksPolicyAndStorageAtCommitWithoutExpiredPublicAccess()throws Exception{
        for(int scenario=0;scenario<3;scenario++)try(var scope=new Scope()){
            metadataFixture(scope);var policy=new AtomicReference<>(Optional.of(POLICY));var port=new JdbcDeliveryRestrictionReads(scope.source,true,policy::get);
            assertInstanceOf(DeliveryRestrictionReads.SourceAvailable.class,port.readAvailability(scope.access,DeliveryRestrictionReads.AvailabilityView::result));
            scope.accessLive=false;var sync=TransactionSynchronizationManager.getSynchronizations();assertEquals(1,sync.size());
            if(scenario==0)assertDoesNotThrow(()->sync.getFirst().beforeCommit(false));
            else{if(scenario==1)policy.set(Optional.empty());else scope.storageAvailable=false;assertThrows(IllegalStateException.class,()->sync.getFirst().beforeCommit(false));}
            assertEquals(0,scope.heldChecks);
        }
    }
    @Test void legacyProviderPresenceCannotAdvertiseAvailability() {
        var legacy=new DeliveryRestrictionReads(){public <T>T read(StationParcelReads.Access access,StationParcelReads.Binding binding,java.util.function.Function<View,T> projection){throw new AssertionError("LEGACY_READ_NOT_USED_FOR_ATTESTATION");}};
        assertThrows(IllegalStateException.class,()->legacy.readAvailability(null,v->{throw new AssertionError("UNSUPPORTED_SOURCE_MUST_NOT_PROJECT");}));
        assertThrows(IllegalArgumentException.class,()->new DeliveryRestrictionReads.SourceAvailable("OTHER_SCHEMA",POLICY));
        assertThrows(NullPointerException.class,()->new DeliveryRestrictionReads.SourceAvailable(DeliveryRestrictionReads.SCHEMA,null));
    }

    private static StationParcelRoutingReads.TripAccess tripProof(Scope scope) {
        return new StationParcelRoutingReads.TripAccess() {
            public void requireCurrent(Object resource) {
                if(!scope.current||!scope.accessLive||resource!=scope.holder)
                    throw new SecurityException("ISSUED_TRIP_DENIED");
            }
            public void requireTripBinding(StationParcelReads.Binding binding) {
                if(!scope.current||!scope.accessLive||!B.equals(binding))
                    throw new SecurityException("TRIP_BINDING_DENIED");
            }
        };
    }
    @Test void tripReadsExistingRevisionWithoutPretendingCurrentSiteHolding()throws Exception{
        try(var scope=new Scope()){
            persistedFixture(scope,Map.of());var port=new JdbcDeliveryRestrictionReads(scope.source,true,()->Optional.of(new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE","1")));
            var captured=assertInstanceOf(DeliveryRestrictionReads.Available.class,port.readForTrip(tripProof(scope),B,v->{v.requireCurrent(scope.connection);return v.result();})).snapshot();
            assertEquals(B,captured.binding());assertEquals(new UUID(7,8),captured.sourceReference());assertEquals(1,captured.revision());
            assertEquals(DeliveryRestrictionReads.Disposition.CLEAR,captured.restriction().disposition());assertEquals(0,scope.heldChecks);
            // A Courier-held Trip proof never changes legacy Site-held admission.
            var notHeld=new StationParcelReads.Access(){public void requireCurrent(Object r){scope.access.requireCurrent(r);}public void requireHeld(StationParcelReads.Binding b){throw new SecurityException("NOT_SITE_HELD");}};
            assertThrows(SecurityException.class,()->port.read(notHeld,B,DeliveryRestrictionReads.View::result));
            verify(scope.connection,never()).commit();verify(scope.connection,never()).rollback();
        }
    }
    @Test void tripRestrictionsPreserveBlockingAndUnavailableSemantics()throws Exception{
        for(String code:List.of("ACTIVE_HOLD","NOT_APPLICABLE","INVALID"))try(var scope=new Scope()){
            persistedFixture(scope,Map.of("hold",code));var port=new JdbcDeliveryRestrictionReads(scope.source,true,()->Optional.of(new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE","1")));
            var result=port.readForTrip(tripProof(scope),B,DeliveryRestrictionReads.View::result);
            if("ACTIVE_HOLD".equals(code))assertEquals(DeliveryRestrictionReads.Disposition.BLOCKING,assertInstanceOf(DeliveryRestrictionReads.Available.class,result).snapshot().hold().disposition());
            else assertInstanceOf(DeliveryRestrictionReads.Unavailable.class,result);
            assertEquals(0,scope.heldChecks);
        }
        try(var scope=new Scope()){
            assertInstanceOf(DeliveryRestrictionReads.Unavailable.class,new JdbcDeliveryRestrictionReads(scope.source,false,Optional::empty).readForTrip(tripProof(scope),B,DeliveryRestrictionReads.View::result));
            assertInstanceOf(DeliveryRestrictionReads.Unavailable.class,new JdbcDeliveryRestrictionReads(scope.source,true,Optional::empty).readForTrip(tripProof(scope),B,DeliveryRestrictionReads.View::result));
            verifyNoInteractions(scope.source);
            persistedFixture(scope,Map.of());java.util.function.Supplier<Optional<DeliveryRestrictionReads.Policy>> active=()->Optional.of(new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE","1"));
            scope.rowAvailable=false;
            assertEquals(new DeliveryRestrictionReads.Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE),new JdbcDeliveryRestrictionReads(scope.source,true,active).readForTrip(tripProof(scope),B,DeliveryRestrictionReads.View::result));
            scope.rowAvailable=true;scope.storageAvailable=false;
            assertEquals(new DeliveryRestrictionReads.Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_UNAVAILABLE),new JdbcDeliveryRestrictionReads(scope.source,true,active).readForTrip(tripProof(scope),B,DeliveryRestrictionReads.View::result));
        }
    }
    @Test void tripRestrictionViewRequiresExactBindingThreadResourceAndLifetime()throws Exception{
        try(var scope=new Scope()){
            var port=new JdbcDeliveryRestrictionReads(scope.source,false,Optional::empty);var proof=tripProof(scope);
            for(var invalid:List.of(new StationParcelReads.Binding(new UUID(0,0),B.shipmentId()),new StationParcelReads.Binding(B.parcelId(),new UUID(0,0))))
                assertThrows(IllegalStateException.class,()->port.readForTrip(proof,invalid,DeliveryRestrictionReads.View::result));
            assertThrows(SecurityException.class,()->port.readForTrip(proof,new StationParcelReads.Binding(B.parcelId(),UUID.randomUUID()),DeliveryRestrictionReads.View::result));
            var escaped=new AtomicReference<DeliveryRestrictionReads.View>();
            port.readForTrip(proof,B,v->{escaped.set(v);assertThrows(IllegalStateException.class,()->v.requireCurrent(new Object()));
                var failure=new AtomicReference<Throwable>();Thread other=new Thread(()->{try{v.result();}catch(Throwable e){failure.set(e);}});other.start();try{other.join();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}assertInstanceOf(IllegalStateException.class,failure.get());return v.result();});
            assertThrows(IllegalStateException.class,()->escaped.get().result());assertEquals(0,scope.heldChecks);
        }
    }
    @Test void tripRestrictionsRejectUnjoinedReadOnlyAndSnapshotTransactions()throws Exception{
        try(var scope=new Scope()){
            var port=new JdbcDeliveryRestrictionReads(scope.source,false,Optional::empty);var proof=tripProof(scope);
            when(scope.connection.getAutoCommit()).thenReturn(true);assertThrows(IllegalStateException.class,()->port.readForTrip(proof,B,DeliveryRestrictionReads.View::result));when(scope.connection.getAutoCommit()).thenReturn(false);
            when(scope.connection.isReadOnly()).thenReturn(true);assertThrows(IllegalStateException.class,()->port.readForTrip(proof,B,DeliveryRestrictionReads.View::result));when(scope.connection.isReadOnly()).thenReturn(false);
            when(scope.connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_REPEATABLE_READ);assertThrows(IllegalStateException.class,()->port.readForTrip(proof,B,DeliveryRestrictionReads.View::result));when(scope.connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
            TransactionSynchronizationManager.setActualTransactionActive(false);assertThrows(IllegalStateException.class,()->port.readForTrip(proof,B,DeliveryRestrictionReads.View::result));TransactionSynchronizationManager.setActualTransactionActive(true);
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);assertThrows(IllegalStateException.class,()->port.readForTrip(proof,B,DeliveryRestrictionReads.View::result));
            verifyNoInteractions(scope.source);
        }
    }
    @Test void tripRestrictionsRecheckProofPolicyAndSourceAfterProjection()throws Exception{
        for(int scenario=0;scenario<3;scenario++)try(var scope=new Scope()){
            var codes=new HashMap<String,String>();persistedFixture(scope,codes);var policy=new AtomicReference<>(Optional.of(new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE","1")));
            var port=new JdbcDeliveryRestrictionReads(scope.source,true,policy::get);int selected=scenario;
            assertThrows(RuntimeException.class,()->port.readForTrip(tripProof(scope),B,v->{var value=v.result();if(selected==0)scope.current=false;else if(selected==1)policy.set(Optional.empty());else codes.put("hold","ACTIVE_HOLD");return value;}));
        }
    }
    @Test void tripRestrictionCommitKeepsPrivateSourceChecksWithoutExpiredTripAccess()throws Exception{
        for(int scenario=0;scenario<3;scenario++)try(var scope=new Scope()){
            var codes=new HashMap<String,String>();persistedFixture(scope,codes);var policy=new AtomicReference<>(Optional.of(new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE","1")));
            var port=new JdbcDeliveryRestrictionReads(scope.source,true,policy::get);
            assertInstanceOf(DeliveryRestrictionReads.Available.class,port.readForTrip(tripProof(scope),B,DeliveryRestrictionReads.View::result));
            scope.accessLive=false;var sync=TransactionSynchronizationManager.getSynchronizations();assertEquals(1,sync.size());
            if(scenario==0)assertDoesNotThrow(()->sync.getFirst().beforeCommit(false));
            else{if(scenario==1)policy.set(Optional.empty());else codes.put("return","ACTIVE_RETURN");assertThrows(IllegalStateException.class,()->sync.getFirst().beforeCommit(false));}
            assertEquals(0,scope.heldChecks);
        }
    }
    @Test void legacyRestrictionProviderCannotAdvertiseTripFacts(){
        var legacy=new DeliveryRestrictionReads(){public <T>T read(StationParcelReads.Access access,StationParcelReads.Binding binding,java.util.function.Function<View,T> projection){throw new AssertionError("NO_HELD_WRAPPER_ALLOWED");}};
        assertThrows(IllegalStateException.class,()->legacy.readForTrip(null,B,v->{throw new AssertionError("LEGACY_MUST_NOT_PROJECT");}));
    }

    private static String bookedSnapshot() {
        return "{\"id\":\""+new UUID(9,10)+"\",\"accountId\":null,\"draftId\":null,\"draftVersion\":1,\"tariffVersion\":1,\"route\":{\"datasetVersion\":1,\"originCode\":\"A\",\"destinationCode\":\"B\",\"classification\":\"INTER\",\"dropOffCode\":\"A\"},\"parcels\":[{}],\"feeLines\":[{}],\"totalVnd\":1,\"taxTreatment\":null,\"createdAt\":null,\"expiresAt\":null,\"consumedBy\":\""+B.shipmentId()+"\"}";
    }

    @Test void modeValidatesBookingAndRestrictionsThroughCommitWithoutInferringFromMissingRows() throws Exception {
        var policy = new DeliveryRestrictionReads.Policy("APPROVED-REFERENCE", "1");
        var actor = mock(CourierDeliveryCompletions.Access.class);
        when(actor.environment()).thenReturn("TEST");
        try (var scope = new Scope()) {
            persistedFixture(scope, Map.of());
            var port = new JdbcDeliveryRestrictionReads(scope.source, true, () -> Optional.of(policy));
            int[] authorized = {0};
            assertEquals(PendingCodBookings.Mode.NON_COD, port.verifyMode(actor, B,
                    () -> fail("not a COD shipment"), () -> authorized[0]++));
            assertEquals(1, authorized[0]);
            verify(actor, atLeastOnce()).requireCurrent(scope.holder);
            var checks = TransactionSynchronizationManager.getSynchronizations();
            assertFalse(checks.isEmpty());
            checks.forEach(check -> check.beforeCommit(false));
            scope.rowAvailable = false;
            assertThrows(IllegalStateException.class, () -> checks.forEach(check -> check.beforeCommit(false)));
            assertThrows(IllegalStateException.class, () -> port.verifyMode(actor, B, () -> fail(), () -> {}));
        }
        for (var fields : List.of(Map.of("hold","ACTIVE_HOLD"), Map.of("snapshot","{}"),
                Map.of("snapshot","{\"codSelection\":null}"), Map.of("snapshot","{\"codSelection\":{}}"))) {
            try (var scope = new Scope()) {
                persistedFixture(scope, fields);
                var port = new JdbcDeliveryRestrictionReads(scope.source, true, () -> Optional.of(policy));
                assertThrows(IllegalStateException.class, () -> port.verifyMode(actor, B, () -> fail(), () -> {}));
            }
        }
        try (var scope = new Scope()) {
            persistedFixture(scope, Map.of("owner","BUSINESS","snapshot","{\"codSelection\":{}}"));
            var port = new JdbcDeliveryRestrictionReads(scope.source, true, () -> Optional.of(policy));
            assertThrows(SecurityException.class, () -> port.verifyMode(actor, B,
                    () -> { throw new SecurityException("COD_COLLECTION_READ"); }, () -> fail("no fallback")));
        }
    }
}

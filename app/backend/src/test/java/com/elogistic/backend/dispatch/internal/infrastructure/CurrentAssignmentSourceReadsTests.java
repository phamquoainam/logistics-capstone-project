package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** SQL and physical/terminal admission fixtures. Native writer acceptance is separate. */
class CurrentAssignmentSourceReadsTests {
    private static final UUID SITE=UUID.randomUUID(), PARCEL=UUID.randomUUID(), SHIPMENT=UUID.randomUUID(),
        SOURCE=UUID.randomUUID(), KEY=UUID.randomUUID(), ASSIGNMENT=UUID.randomUUID(), COURIER=UUID.randomUUID();
    private static final StationParcelReads.Binding BINDING=new StationParcelReads.Binding(PARCEL,SHIPMENT);
    private static final class Holder extends ConnectionHolder {
        Holder(Connection c){super(c);}
        void replace(Connection c){setConnection(c);}
    }
    private static final class Scope implements AutoCloseable {
        final DataSource source=mock(DataSource.class);
        final Connection connection=mock(Connection.class), replacement=mock(Connection.class);
        final Holder holder=new Holder(connection);
        boolean enabled=true, missing=false, catalogMissing=false, member=true;
        long revision=1, ownerVersion=1;
        UUID rowShipment=SHIPMENT, rowSource=SOURCE, ownerSite=SITE, courier=COURIER, assignment;
        Long assignmentVersion;
        String state="NONE", ownerState="ASSIGNED";
        Scope() throws Exception {
            configure(connection);configure(replacement);
            TransactionSynchronizationManager.setActualTransactionActive(true);
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            TransactionSynchronizationManager.initSynchronization();
            TransactionSynchronizationManager.bindResource(source,holder);
        }
        private void configure(Connection c) throws Exception {
            when(c.getAutoCommit()).thenReturn(false);when(c.isReadOnly()).thenReturn(false);
            when(c.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
            when(c.prepareStatement(anyString())).thenAnswer(call->{
                String sql=call.getArgument(0);var ps=mock(PreparedStatement.class);
                when(ps.executeQuery()).thenAnswer(unused->rows(sql));return ps;
            });
            when(c.createStatement()).thenAnswer(call->{var st=mock(Statement.class);
                when(st.executeQuery(anyString())).thenAnswer(query->rows(query.getArgument(0)));return st;});
        }
        private ResultSet rows(String sql) throws Exception {
            var r=mock(ResultSet.class);
            if(sql.contains("WHERE FALSE")){when(r.next()).thenReturn(false);return r;}
            if(sql.startsWith("SELECT reference,revision")){
                when(r.next()).thenReturn(!catalogMissing,false);when(r.getObject(1,UUID.class)).thenReturn(SOURCE);when(r.getLong(2)).thenReturn(1L);
            }else if(sql.startsWith("SELECT shipment_id,revision")){
                when(r.next()).thenReturn(!missing,false);when(r.getObject(1,UUID.class)).thenReturn(rowShipment);
                when(r.getLong(2)).thenReturn(revision);when(r.getObject(3,UUID.class)).thenReturn(rowSource);
                when(r.getObject(4,UUID.class)).thenReturn(KEY);when(r.getString(5)).thenReturn(state);
                when(r.getObject(6,UUID.class)).thenReturn(assignment);when(r.getObject(7,Long.class)).thenReturn(assignmentVersion);
            }else if(sql.contains("FROM dispatch.delivery_assignment h")){
                when(r.next()).thenReturn(true,false);when(r.getLong(1)).thenReturn(ownerVersion);
                when(r.getObject(2,UUID.class)).thenReturn(ownerSite);when(r.getObject(3,UUID.class)).thenReturn(courier);
                when(r.getString(4)).thenReturn(ownerState);when(r.getBoolean(5)).thenReturn(member);
            }else if(sql.contains("pg_advisory_xact_lock")){when(r.next()).thenReturn(true,false);}
            else throw new AssertionError("Unexpected SQL fixture shape");
            return r;
        }
        final DestinationDeliveryFacts.Access access=new DestinationDeliveryFacts.Access(){
            public UUID accountId(){return UUID.randomUUID();}public UUID sessionId(){return UUID.randomUUID();}
            public long securityVersion(){return 1;}public UUID requestId(){return UUID.randomUUID();}
            public void requireCurrent(Object r){assertSame(holder,r);}
        };
        final DestinationDeliveryFacts physical=new DestinationDeliveryFacts(){
            private <T>T project(Function<View,T> work){return work.apply(new View(){
                public Page page(){throw new AssertionError("No inferred physical state");}
                public void requireCurrent(Object r){assertSame(holder,r);}
                public void requireHeld(UUID p,UUID s){assertEquals(BINDING,new StationParcelReads.Binding(p,s));}
            });}
            public <T>T list(Access a,UUID s,UUID p,UUID after,int limit,Function<View,T>w){return project(w);}
            public <T>T detail(Access a,UUID s,UUID p,Function<View,T>w){return project(w);}
        };
        final TerminalDeliveryFacts terminal=new TerminalDeliveryFacts(){
            public <T>T read(StationParcelReads.Access a,List<StationParcelReads.Binding>b,Function<View,T>w){
                a.requireCurrent(holder);b.forEach(a::requireHeld);
                return w.apply(new View(){public Result result(){return new Available(new Snapshot(new Source(KEY,1),b.stream().map(x->new Fact(x,State.NONE,null,null,null)).toList()));}
                    public void requireCurrent(Object r){a.requireCurrent(r);}});
            }
            public void initializeFresh(UUID s,UUID k,java.util.function.Consumer<BookingView>w){throw new AssertionError("Reads cannot initialize");}
        };
        JdbcCurrentDeliveryFacts port(){return new JdbcCurrentDeliveryFacts(source,physical,terminal,"TEST",()->enabled);}
        CurrentDeliveryFacts.Result read(){return port().read(access,SITE,List.of(BINDING),CurrentDeliveryFacts.View::result);}
        CurrentDeliveryFacts.ParcelFact fact(){return assertInstanceOf(CurrentDeliveryFacts.Available.class,read()).snapshot().items().getFirst();}
        void active(){revision=2;assignment=ASSIGNMENT;assignmentVersion=1L;state="ACTIVE";}
        public void close(){TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setActualTransactionActive(false);TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);}
    }
    @Test void baselineIsAuthoritativeOnlyWithExplicitExactInitialRow() throws Exception {
        try(var s=new Scope()){
            assertInstanceOf(CurrentDeliveryFacts.None.class,s.fact().assignment());
            s.missing=true;assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());s.missing=false;
            s.rowShipment=UUID.randomUUID();assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());s.rowShipment=SHIPMENT;
            s.rowSource=UUID.randomUUID();assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());s.rowSource=SOURCE;
            s.state=null;assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());s.state="NONE";
            s.revision=2;assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());
        }
    }
    @Test void activeAndReassignedFactsComeFromLatestOwningAssignment() throws Exception {
        try(var s=new Scope()){
            s.active();var p=assertInstanceOf(CurrentDeliveryFacts.Present.class,s.fact().assignment());
            assertEquals(new CurrentDeliveryFacts.ActiveAssignment(ASSIGNMENT,COURIER,SITE,1),p.value());
            s.revision=3;s.assignmentVersion=2L;s.ownerVersion=2;s.courier=UUID.randomUUID();
            var changed=assertInstanceOf(CurrentDeliveryFacts.Present.class,s.fact().assignment());
            assertEquals(new CurrentDeliveryFacts.ActiveAssignment(ASSIGNMENT,s.courier,SITE,2),changed.value());
        }
    }
    @Test void staleForeignMissingMembershipAndNullOwnerNeverBecomeNone() throws Exception {
        try(var s=new Scope()){
            s.active();s.ownerVersion=2;assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());s.ownerVersion=1;
            s.member=false;assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());s.member=true;
            s.assignmentVersion=null;assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());s.assignmentVersion=1L;
            s.ownerSite=UUID.randomUUID();assertEquals(CurrentDeliveryFacts.UnavailableReason.OUTSIDE_POLICY_SCOPE,assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read()).reason());
        }
    }
    @Test void revokedNoneRequiresCurrentGenuineRevocationVersion() throws Exception {
        try(var s=new Scope()){
            s.active();s.revision=3;s.assignmentVersion=2L;s.ownerVersion=2;s.ownerState="REVOKED";s.state="NONE";
            assertInstanceOf(CurrentDeliveryFacts.None.class,s.fact().assignment());
            s.ownerState="ASSIGNED";assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());
        }
    }
    @Test void emptyReadAttestsActualCatalogAndCannotInitialize() throws Exception {
        try(var s=new Scope()){
            assertInstanceOf(CurrentDeliveryFacts.Available.class,s.port().read(s.access,SITE,List.of(),CurrentDeliveryFacts.View::result));
            s.catalogMissing=true;assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.port().read(s.access,SITE,List.of(),CurrentDeliveryFacts.View::result));
            s.catalogMissing=false;s.enabled=false;assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,s.read());
        }
    }
    @Test void escapedViewAndChangedSourceOrConnectionFailThroughCommit() throws Exception {
        try(var s=new Scope()){
            s.active();var escaped=new AtomicReference<CurrentDeliveryFacts.View>();
            s.port().read(s.access,SITE,List.of(BINDING),v->{escaped.set(v);return v.result();});
            assertThrows(IllegalStateException.class,()->escaped.get().result());
            var check=TransactionSynchronizationManager.getSynchronizations().getLast();
            assertDoesNotThrow(()->check.beforeCommit(false));s.revision++;
            assertThrows(IllegalStateException.class,()->check.beforeCommit(false));s.revision--;
            s.holder.replace(s.replacement);assertThrows(IllegalStateException.class,()->check.beforeCommit(false));
        }
    }
}

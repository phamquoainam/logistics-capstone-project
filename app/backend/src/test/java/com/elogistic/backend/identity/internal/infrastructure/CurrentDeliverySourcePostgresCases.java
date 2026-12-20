package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCurrentDeliveryFacts;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine Booking/source persistence with a scoped physical-access fixture.
 * This is not native Operations custody or same-target E2E acceptance. */
final class CurrentDeliverySourcePostgresCases {
    static void upgrade(org.testcontainers.postgresql.PostgreSQLContainer postgres) throws Exception {
        var database=PostgresTestcontainersSupport.database(postgres);
        assertEquals(67,database.flyway("70").migrate().migrationsExecuted);
        var history=Arrays.stream(database.flyway("70").info().applied()).map(item->item.getVersion()+":"+item.getChecksum()).toList();
        Map<String,String> before;
        String objects="SELECT 'r:'||c.oid,coalesce(c.relacl::text,'')||':'||c.relowner FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN('orders','dispatch','identity','platform') UNION ALL SELECT 'f:'||p.oid,coalesce(p.proacl::text,'')||':'||p.proowner||':'||p.prosecdef FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('orders','dispatch','identity','platform')";
        try(var connection=database.runtimeConnection()) { before=metadata(connection,objects); }
        assertEquals(1,database.flyway("71").migrate().migrationsExecuted);
        database.flyway("71").validate();
        assertEquals(0,database.flyway("71").migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(database.flyway("71").info().applied()).limit(history.size()).map(item->item.getVersion()+":"+item.getChecksum()).toList());
        try(var connection=database.runtimeConnection();var statement=connection.createStatement()) {
            var after=metadata(connection,objects);
            before.forEach((key,value)->assertEquals(value,after.get(key),key));
            for(String table:List.of("dispatch.delivery_assignment_source","orders.terminal_delivery_source")) {
                try(var row=statement.executeQuery("SELECT count(*) FROM "+table)) { assertTrue(row.next());assertEquals(2,row.getInt(1)); }
                try(var row=statement.executeQuery("SELECT has_table_privilege(current_user,'"+table+"','SELECT'),has_table_privilege(current_user,'"+table+"','INSERT')")) {
                    assertTrue(row.next());assertTrue(row.getBoolean(1));assertFalse(row.getBoolean(2));
                }
                assertEquals("42501",assertThrows(SQLException.class,()->statement.execute("TRUNCATE "+table)).getSQLState());
            }
        }
    }

    private static Map<String,String> metadata(Connection connection,String sql) throws SQLException {
        var result=new TreeMap<String,String>();
        try(var statement=connection.createStatement();var rows=statement.executeQuery(sql)) {
            while(rows.next()) result.put(rows.getString(1),rows.getString(2));
        }
        return result;
    }

    static void verify(PostgresTestcontainersSupport.Database database,
                       AnnotationConfigWebApplicationContext context,
                       UUID fresh, UUID business, UUID historical) throws Exception {
        DataSource source = context.getBean(DataSource.class);
        var jdbc = new JdbcTemplate(source);
        var terminal = context.getBean(TerminalDeliveryFacts.class);
        assertNotNull(context.getBean(CurrentDeliveryFacts.class));
        for (String table : List.of("dispatch.delivery_assignment_source", "orders.terminal_delivery_source")) {
            assertFalse(jdbc.queryForObject("SELECT has_table_privilege(current_user,?,'INSERT')", Boolean.class, table));
        }
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var bindings = jdbc.query("SELECT id,shipment_id FROM orders.pilot_parcel WHERE shipment_id IN (?,?) ORDER BY id",
            (row, index) -> new StationParcelReads.Binding(row.getObject(1,UUID.class),row.getObject(2,UUID.class)), fresh,business);
        var historicalBindings = jdbc.query("SELECT id,shipment_id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",
            (row, index) -> new StationParcelReads.Binding(row.getObject(1,UUID.class),row.getObject(2,UUID.class)), historical);
        assertEquals(4,bindings.size());
        var allowed = new HashSet<>(bindings); allowed.addAll(historicalBindings);
        UUID site = UUID.randomUUID();
        boolean[] authority = {true};
        var access = new DestinationDeliveryFacts.Access() {
            public UUID accountId() { return new UUID(1,1); }
            public UUID sessionId() { return new UUID(1,2); }
            public long securityVersion() { return 1; }
            public UUID requestId() { return new UUID(1,3); }
            public void requireCurrent(Object resource) {
                if (!authority[0] || resource != TransactionSynchronizationManager.getResource(source)) throw new SecurityException("FIXTURE_ACCESS_DENIED");
            }
        };
        DestinationDeliveryFacts physicalFixture = new DestinationDeliveryFacts() {
            private <T> T project(Access admitted, UUID exactSite, UUID parcel, Function<View,T> projection) {
                Object resource = TransactionSynchronizationManager.getResource(source);
                admitted.requireCurrent(resource);
                if (!site.equals(exactSite)) throw new SecurityException("FIXTURE_SITE_DENIED");
                boolean[] live = {true};
                var view = new View() {
                    public Page page() { throw new UnsupportedOperationException("NO_NATIVE_PHYSICAL_ACCEPTANCE"); }
                    public void requireCurrent(Object actual) {
                        if (!live[0] || actual != resource) throw new SecurityException("FIXTURE_VIEW_EXPIRED");
                        admitted.requireCurrent(actual);
                    }
                    public void requireHeld(UUID parcelId,UUID shipmentId) {
                        requireCurrent(resource);
                        if (!Objects.equals(parcel,parcelId) || !allowed.contains(new StationParcelReads.Binding(parcelId,shipmentId))) throw new SecurityException("FIXTURE_HELD_DENIED");
                    }
                };
                try { T result=projection.apply(view);view.requireCurrent(resource);return result; }
                finally { live[0]=false; }
            }
            public <T> T list(Access admitted,UUID exactSite,UUID parcel,UUID after,int limit,Function<View,T> projection) { return project(admitted,exactSite,null,projection); }
            public <T> T detail(Access admitted,UUID exactSite,UUID parcel,Function<View,T> projection) { return project(admitted,exactSite,parcel,projection); }
        };
        var port = new JdbcCurrentDeliveryFacts(source,physicalFixture,terminal,"TEST",() ->
            context.getEnvironment().getProperty("shipping.pilot.current-delivery-facts-enabled",Boolean.class,false));
        var escaped = new AtomicReference<CurrentDeliveryFacts.View>();
        var result = tx.execute(status -> port.read(access,site,bindings,view -> {
            escaped.set(view);
            var available=assertInstanceOf(CurrentDeliveryFacts.Available.class,view.result());
            available.snapshot().requireExactRequest(site,bindings);
            bindings.forEach(view::requireBinding);
            assertThrows(IllegalStateException.class,()->view.requireCurrent(new Object()));
            return available;
        }));
        assertNotNull(result);
        result.snapshot().items().forEach(fact -> {
            assertInstanceOf(CurrentDeliveryFacts.None.class,fact.assignment());
            assertInstanceOf(CurrentDeliveryFacts.None.class,fact.terminalDelivery());
        });
        assertThrows(IllegalStateException.class,()->escaped.get().result());
        var empty=tx.execute(status->port.read(access,site,List.of(),CurrentDeliveryFacts.View::result));
        assertInstanceOf(CurrentDeliveryFacts.Available.class,empty);
        // Read and initialization share the derived per-Parcel lock namespace.
        tx.execute(status -> port.read(access,site,bindings,view -> {
            try(var connection=database.runtimeConnection();var statement=connection.prepareStatement(
                "SELECT pg_catalog.pg_try_advisory_xact_lock(pg_catalog.hashtextextended('orders.terminal_delivery_revision/v1:'||?::text,0))")) {
                statement.setObject(1,bindings.getFirst().parcelId());
                try(var row=statement.executeQuery()) { assertTrue(row.next());assertFalse(row.getBoolean(1)); }
            } catch(SQLException failure) { throw new AssertionError(failure); }
            return view.result();
        }));
        assertInstanceOf(CurrentDeliveryFacts.Unavailable.class,tx.execute(status->port.read(access,site,historicalBindings,CurrentDeliveryFacts.View::result)));
        assertThrows(SecurityException.class,()->tx.execute(status->port.read(access,UUID.randomUUID(),List.of(),CurrentDeliveryFacts.View::result)));
        var wrong=new StationParcelReads.Binding(bindings.getFirst().parcelId(),UUID.randomUUID());
        assertThrows(SecurityException.class,()->tx.execute(status->port.read(access,site,List.of(wrong),CurrentDeliveryFacts.View::result)));
        try {
            assertThrows(SecurityException.class,()->tx.execute(status->port.read(access,site,bindings,view->{authority[0]=false;return view.result();})));
        } finally { authority[0]=true; }
        try {
            assertThrows(IllegalStateException.class,()->tx.execute(status->{
                port.read(access,site,bindings,CurrentDeliveryFacts.View::result);
                context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("source-disabled",Map.of("shipping.pilot.current-delivery-facts-enabled",false)));
                return null;
            }));
        } finally { context.getEnvironment().getPropertySources().remove("source-disabled"); }
        for(String table:List.of("dispatch.delivery_assignment_revision","orders.terminal_delivery_revision")) {
            assertEquals(4,jdbc.queryForObject("SELECT count(*) FROM "+table,Integer.class));
            try(var connection=database.runtimeConnection();var statement=connection.createStatement()) {
                for(String privilege:List.of("UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER")) {
                    try(var row=statement.executeQuery("SELECT has_table_privilege(current_user,'"+table+"','"+privilege+"')")) { assertTrue(row.next());assertFalse(row.getBoolean(1)); }
                }
                String copy="INSERT INTO "+table+"(parcel_id,shipment_id,revision,source_reference,booking_operation_key,observation) SELECT p.id,p.shipment_id,1,r.source_reference,r.booking_operation_key,'NONE' FROM orders.pilot_parcel p CROSS JOIN LATERAL(SELECT * FROM "+table+" LIMIT 1)r WHERE p.shipment_id='"+historical+"' LIMIT 1";
                assertEquals("23514",assertThrows(SQLException.class,()->statement.execute(copy)).getSQLState());
            }
        }
    }
}

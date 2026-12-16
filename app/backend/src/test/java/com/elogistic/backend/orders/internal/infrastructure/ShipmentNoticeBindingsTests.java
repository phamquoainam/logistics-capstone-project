package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.ShipmentNoticeBindings;
import com.elogistic.backend.orders.api.ShipmentNoticeBindings.*;
import java.util.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated owning SQL/source-proof fixtures, never genuine worker authority. */
class ShipmentNoticeBindingsTests {
    private JdbcDataSource source;private JdbcTemplate jdbc;private TransactionTemplate tx;private JdbcShipmentNoticeBindings reads;
    private final UUID personal=UUID.randomUUID(),business=UUID.randomUUID(),owner=UUID.randomUUID(),org=UUID.randomUUID(),facility=UUID.randomUUID(),p1=UUID.randomUUID(),p2=UUID.randomUUID(),b1=UUID.randomUUID();
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA orders");jdbc.execute("CREATE TABLE orders.pilot_shipment(id UUID PRIMARY KEY,owner_type VARCHAR,owner_id UUID,organization_id UUID,facility_id UUID,booking_state VARCHAR,private_contact VARCHAR)");
        jdbc.execute("CREATE TABLE orders.pilot_parcel(id UUID PRIMARY KEY,shipment_id UUID)");
        jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,'PERSONAL',?,NULL,NULL,'CONFIRMED','PRIVATE-CONTACT')",personal,owner);
        // Canonical V26: Business has no Personal owner_id; creator is not the initial-Owner authority.
        jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,'BUSINESS',NULL,?,?,'CONFIRMED','PRIVATE-BUSINESS')",business,org,facility);
        for(UUID p:List.of(p1,p2))jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?)",p,personal);jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?)",b1,business);
        jdbc.execute("ALTER TABLE orders.pilot_shipment ADD created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP");
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);reads=new JdbcShipmentNoticeBindings(source,true);
    }
    private Access proof(UUID shipment,Set<UUID> parcels){return (physical,id,exact)->{
        assertInstanceOf(ConnectionHolder.class,physical);assertSame(TransactionSynchronizationManager.getResource(source),physical);
        if(!shipment.equals(id)||!parcels.equals(exact))throw new SecurityException("SOURCE_SCOPE_MISMATCH");
    };}
    @Test void personalBusinessBindingsReturnOnlyConfirmedGenuineScopeAndExactSourceSubset(){
        var one=tx.execute(s->reads.read(proof(personal,Set.of(p1)),personal,Set.of(p1)));
        assertEquals(new Scope(personal,OwnerKind.PERSONAL,owner,null,null),one);
        var two=tx.execute(s->reads.read(proof(business,Set.of(b1)),business,Set.of(b1)));
        assertEquals(new Scope(business,OwnerKind.BUSINESS,null,org,facility),two);
        var json=JsonMapper.builder().build();assertEquals(Set.of("shipmentId","ownerKind","personalOwnerId","organizationId","facilityId"),json.readTree(json.writeValueAsString(two)).propertyNames());
        assertFalse(json.writeValueAsString(two).contains("PRIVATE"));assertFalse(two.toString().contains(org.toString()));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_shipment",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));
    }
    @Test void currentPhysicalSourceProofAndWholeBindingValidationFailClosed(){
        var ids=Set.of(p1,p2);var allowed=proof(personal,ids);
        assertThrows(Unavailable.class,()->reads.read(allowed,personal,ids));
        assertThrows(Unavailable.class,()->tx.execute(s->new JdbcShipmentNoticeBindings(source,false).read(allowed,personal,ids)));
        assertThrows(Unavailable.class,()->tx.execute(s->reads.read(null,personal,ids)));
        assertThrows(SecurityException.class,()->tx.execute(s->reads.read(allowed,business,Set.of(b1))));
        var bad=new TransactionTemplate(new DataSourceTransactionManager(source));bad.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(Unavailable.class,()->bad.execute(s->reads.read(allowed,personal,ids)));
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->reads.read(allowed,personal,Set.of())));
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->reads.read(allowed,new UUID(0,0),ids)));
        var many=new HashSet<UUID>();for(int i=0;i<201;i++)many.add(UUID.randomUUID());assertThrows(IllegalArgumentException.class,()->tx.execute(s->reads.read(allowed,personal,many)));
        var foreign=Set.of(p1,b1);assertThrows(Unavailable.class,()->tx.execute(s->reads.read(proof(personal,foreign),personal,foreign)));
        var missing=Set.of(p1,UUID.randomUUID());assertThrows(Unavailable.class,()->tx.execute(s->reads.read(proof(personal,missing),personal,missing)));
        jdbc.update("UPDATE orders.pilot_shipment SET booking_state='DRAFT' WHERE id=?",personal);assertThrows(Unavailable.class,()->tx.execute(s->reads.read(allowed,personal,ids)));
        jdbc.update("UPDATE orders.pilot_shipment SET booking_state='CONFIRMED' WHERE id=?",personal);
        jdbc.update("UPDATE orders.pilot_shipment SET owner_id=? WHERE id=?",org,business);
        assertThrows(Unavailable.class,()->tx.execute(s->reads.read(proof(business,Set.of(b1)),business,Set.of(b1))));
        int[] calls={0};Access expired=(physical,id,exact)->{allowed.requireCurrent(physical,id,exact);if(++calls[0]>1)throw new SecurityException("SOURCE_VIEW_EXPIRED");};assertThrows(SecurityException.class,()->tx.execute(s->reads.read(expired,personal,ids)));assertEquals(2,calls[0]);
    }

    @Test void wholeShipmentMetadataRequiresTheOriginalSourceSubsetAndReturnsAllImmutableParcelsOnly(){
        jdbc.execute("SET QUERY_STATISTICS TRUE");
        var subset = Set.of(p1);
        var proof = proof(personal, subset);
        var checks = new ArrayList<Long>();
        var one = tx.execute(s -> reads.whole((physical, shipment, ids) -> {
            proof.requireCurrent(physical, shipment, ids);
            checks.add(bindingStatementCount());
        }, personal, subset));
        // Source proof brackets each scope read. Only the middle query may expand the subset.
        assertEquals(List.of(0L, 1L, 2L, 3L), checks);
        assertEquals(3L, bindingStatementCount());
        for (int expireAt : List.of(2, 3, 4)) {
            int[] calls = {0};
            assertThrows(SecurityException.class, () -> tx.execute(status ->
                    reads.whole((physical, shipment, ids) -> {
                        proof.requireCurrent(physical, shipment, ids);
                        if (++calls[0] == expireAt) throw new SecurityException("SOURCE_VIEW_EXPIRED");
                    }, personal, subset)));
            assertEquals(expireAt, calls[0]);
        }
        // A confirmed owner change visible at the second read invalidates the result.
        assertThrows(Unavailable.class, () -> tx.execute(status -> {
            int[] calls = {0};
            return reads.whole((physical, shipment, ids) -> {
                proof.requireCurrent(physical, shipment, ids);
                if (++calls[0] == 3) jdbc.update("UPDATE orders.pilot_shipment SET owner_id=? WHERE id=?", org, personal);
            }, personal, subset);
        }));
        assertEquals(owner, jdbc.queryForObject("SELECT owner_id FROM orders.pilot_shipment WHERE id=?", UUID.class, personal));
        assertEquals(new Scope(personal,OwnerKind.PERSONAL,owner,null,null),one.scope());assertEquals(Set.of(p1,p2),one.parcelIds());assertNotNull(one.createdAt());
        var two=tx.execute(s->reads.whole(proof(business,Set.of(b1)),business,Set.of(b1)));
        assertEquals(new Scope(business,OwnerKind.BUSINESS,null,org,facility),two.scope());assertEquals(Set.of(b1),two.parcelIds());
        assertThrows(UnsupportedOperationException.class,()->one.parcelIds().clear());assertFalse(one.toString().contains(owner.toString()));
        assertThrows(Unavailable.class,()->tx.execute(s->reads.whole(proof(personal,Set.of(b1)),personal,Set.of(b1))));
        assertThrows(SecurityException.class,()->tx.execute(s->reads.whole(proof(personal,Set.of(p1)),business,Set.of(b1))));
        jdbc.update("UPDATE orders.pilot_shipment SET created_at=NULL WHERE id=?",personal);
        assertThrows(Unavailable.class,()->tx.execute(s->reads.whole(proof(personal,Set.of(p1)),personal,Set.of(p1))));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_shipment",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));
    }

    private long bindingStatementCount() {
        return jdbc.queryForObject("""
            SELECT COALESCE(SUM(EXECUTION_COUNT), 0) FROM INFORMATION_SCHEMA.QUERY_STATISTICS
            WHERE UPPER(TRIM(SQL_STATEMENT)) LIKE 'SELECT%FROM ORDERS.PILOT_%'
              AND UPPER(SQL_STATEMENT) NOT LIKE '%INFORMATION_SCHEMA%'
            """, Long.class);
    }
}

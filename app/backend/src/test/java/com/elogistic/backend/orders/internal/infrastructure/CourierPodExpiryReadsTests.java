package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic metadata only, no canonical migration/ACL/native/elapsed-seven-day claim.
 * Actual orphan/DB-time/filesystem proof is separately exercised on PostgreSQL18. */
class CourierPodExpiryReadsTests {
    private final UUID actor=UUID.randomUUID(),parcel=UUID.randomUUID(),shipment=UUID.randomUUID();
    private record Fixture(JdbcTemplate sql,JdbcCourierPodExpiryReads reader,AtomicBoolean live){}
    private Fixture fixture(){
        var data=new DriverManagerDataSource("jdbc:h2:mem:expiry-"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");var sql=new JdbcTemplate(data);
        sql.execute("CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE");sql.execute("CREATE SCHEMA orders");
        sql.execute("CREATE TABLE orders.terminal_delivery_source(reference UUID,environment TEXT,revision BIGINT,schema_version TEXT,policy_reference TEXT,policy_version TEXT)");
        sql.update("INSERT INTO orders.terminal_delivery_source VALUES(?,'TEST',1,'TERMINAL_DELIVERY_SOURCE_1','M4-CURRENT-DELIVERY-FACTS-20261206','1')",UUID.randomUUID());
        sql.execute("CREATE TABLE orders.delivery_pod_reservation(id UUID PRIMARY KEY,server_object_id UUID UNIQUE,declared_mime TEXT,declared_bytes BIGINT,declared_sha256 TEXT,expires_at TIMESTAMPTZ,environment TEXT,actor_id UUID,parcel_id UUID,shipment_id UUID)");
        sql.execute("CREATE TABLE orders.delivery_pod_evidence(id UUID PRIMARY KEY,reservation_id UUID,server_object_id UUID,actual_mime TEXT,actual_bytes BIGINT,actual_sha256 TEXT,retain_until TIMESTAMPTZ,environment TEXT,actor_id UUID,parcel_id UUID,shipment_id UUID)");
        var live=new AtomicBoolean(true);return new Fixture(sql,new JdbcCourierPodExpiryReads(data,"TEST",live::get,Clock.systemUTC()),live);
    }
    private UUID reserve(Fixture f,UUID object,Instant expires){UUID id=UUID.randomUUID();f.sql().update("INSERT INTO orders.delivery_pod_reservation VALUES(?,?,'image/png',3,?,?,'TEST',?,?,?)",id,object,"42".repeat(32),Timestamp.from(expires),actor,parcel,shipment);return id;}
    private void accept(Fixture f,UUID id,UUID object,Instant deadline){f.sql().update("INSERT INTO orders.delivery_pod_evidence VALUES(?,?,?,'image/png',3,?,?,'TEST',?,?,?)",id,id,object,"42".repeat(32),Timestamp.from(deadline),actor,parcel,shipment);}
    @Test void acceptedRetentionUsesItsOwnDeadlineInsteadOfExpiredReservation(){
        var f=fixture();Instant now=Instant.now();UUID due=UUID.randomUUID(),future=UUID.randomUUID(),orphan=UUID.randomUUID();
        var a=reserve(f,due,now.minusSeconds(300));accept(f,a,due,now.minusSeconds(2));
        var b=reserve(f,future,now.minusSeconds(300));accept(f,b,future,now.plusSeconds(86400));
        reserve(f,orphan,now.minusSeconds(1));var page=f.reader().due(null,50);
        assertEquals(Set.of(due,orphan),new HashSet<>(page.items().stream().map(CourierPodExpiryReads.DueObject::serverObjectId).toList()));
        assertEquals(f.sql().queryForObject("SELECT retain_until FROM orders.delivery_pod_evidence WHERE id=?",Timestamp.class,a).toInstant(),page.items().stream().filter(x->x.serverObjectId().equals(due)).findFirst().orElseThrow().notBefore());
        assertNull(page.next());
    }
    @Test void boundedCursorAndOriginalRowCurrentnessFailClosed(){
        var f=fixture();Instant now=Instant.now();UUID first=UUID.randomUUID(),second=UUID.randomUUID();reserve(f,first,now.minusSeconds(3));reserve(f,second,now.minusSeconds(2));
        var page=f.reader().due(null,1);assertEquals(1,page.items().size());assertNotNull(page.next());assertEquals(first,page.items().getFirst().serverObjectId());
        assertEquals(second,f.reader().due(page.next(),1).items().getFirst().serverObjectId());
        // Synthetic mutation tests the issuer check, not a genuine production writer.
        f.sql().update("UPDATE orders.delivery_pod_reservation SET declared_bytes=4 WHERE server_object_id=?",first);
        assertThrows(CourierPodExpiryReads.Unavailable.class,page.items().getFirst()::requireCurrent);
        var current=f.reader().due(null,1).items().getFirst();f.live().set(false);assertThrows(CourierPodExpiryReads.Unavailable.class,current::requireCurrent);
    }
    @Test void emptySourceStillRequiresCurrentPolicyAndUnavailableSchemaNeverBecomesEmpty(){
        var f=fixture();assertTrue(f.reader().due(null,1).items().isEmpty());f.sql().update("UPDATE orders.terminal_delivery_source SET policy_version='other'");
        assertThrows(CourierPodExpiryReads.Unavailable.class,()->f.reader().due(null,1));
        var missing=fixture();missing.sql().execute("DROP TABLE orders.delivery_pod_evidence");assertThrows(CourierPodExpiryReads.Unavailable.class,()->missing.reader().due(null,1));
    }
}

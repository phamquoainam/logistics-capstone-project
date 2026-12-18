package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceHolders;
import com.elogistic.backend.finance.api.RemittanceHolders.Holder;
import com.elogistic.backend.finance.api.RemittanceHolders.Statement;
import com.elogistic.backend.finance.internal.infrastructure.JdbcRemittanceHolders;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.*;
import java.util.UUID;
import java.util.concurrent.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** No credentials, application grants or simulated delivery history. Fixture values exercise storage only. */
final class RemittanceProof {
    private final Database db;
    private final UUID station=randomUUID(), desk=randomUUID(), cashier=randomUUID(), courier=randomUUID();
    private final UUID shift=randomUUID(), a=randomUUID(), b=randomUUID(), pending=randomUUID(), uncertain=randomUUID();
    private final UUID x=randomUUID(), y=randomUUID(), z=randomUUID();
    private final UUID request=randomUUID(), key=randomUUID(), countKey=randomUUID(), receipt=randomUUID();
    private final UUID otherCourier=randomUUID(), waiting=randomUUID();
    private static final String OPEN="""
            INSERT INTO finance.cod_cashier_shift_revision
              (shift_id,revision,environment,station_id,cashier_id,assignment_id,assignment_version,
               starts_at,ends_at,closed,actor_id,original_key,audit_id)
            VALUES (?,1,'TEST',?,?,?,1,clock_timestamp()-interval '10 minutes',clock_timestamp()+interval '1 hour',
                    false,gen_random_uuid(),gen_random_uuid(),gen_random_uuid())
            """;
    private static final String REQUEST="""
            INSERT INTO finance.cod_remittance_request
              (id,shift_id,shift_version,environment,courier_id,original_key,audit_id,item_count)
            VALUES (?,?,?,'TEST',?,?,gen_random_uuid(),?)
            """;
    private static final String ITEM="""
            INSERT INTO finance.cod_remittance_item
              (request_id,collection_id,delivery_assignment_version,due_vnd,declared_vnd) VALUES (?,?,4,?,?)
            """;
    private static final String RECEIPT="""
            INSERT INTO finance.cod_count_receipt
              (id,request_id,environment,cashier_id,original_key,audit_id,policy_version)
            VALUES (?,?,'TEST',?,?,gen_random_uuid(),'SIMULATED_VND_1')
            """;
    private static final String COUNT="""
            INSERT INTO finance.cod_count_item
              (request_id,collection_id,quantities,counted_vnd,accepted_vnd,outstanding_vnd,discrepancy_id)
            VALUES (?,?,?::bigint[],?,?,?,?)
            """;
    private static final String CLOSE="""
            INSERT INTO finance.cod_cashier_shift_revision
              (shift_id,revision,environment,station_id,cashier_id,assignment_id,assignment_version,
               starts_at,ends_at,closed,actor_id,original_key,audit_id,item_count,pending_count,
               discrepancy_count,due_vnd,declared_vnd,counted_vnd,accepted_vnd)
            SELECT shift_id,revision+1,environment,station_id,cashier_id,assignment_id,assignment_version,
               starts_at,ends_at,true,cashier_id,gen_random_uuid(),gen_random_uuid(),4,2,2,234001,234001,225001,216001
            FROM finance.cod_cashier_shift_revision WHERE shift_id=? AND revision=1
            """;
    private static final String SNAPSHOT="""
            INSERT INTO finance.cod_shift_close_item
              (shift_id,close_version,request_id,collection_id,holder,holder_proof_id,count_receipt_id)
            VALUES (?,2,?,?,?,?,?)
            """;
    RemittanceProof(Database db){this.db=db;}

    void install() throws SQLException {
        // This database only models the V91 read contract pending its inclusion in default Flyway.
        // No write grant. Never install this substitute on a database with a collection provider.
        db.ownerExecute("""
            CREATE TABLE finance.cod_collection(id uuid PRIMARY KEY, environment text NOT NULL,
                courier_id uuid NOT NULL, received_vnd bigint NOT NULL, cash_confirmed boolean NOT NULL,
                method text NOT NULL, collected_at timestamptz NOT NULL,
                obligation_id uuid NOT NULL DEFAULT gen_random_uuid(), attempt_id uuid NOT NULL DEFAULT gen_random_uuid(),
                original_key uuid NOT NULL DEFAULT gen_random_uuid());
            GRANT SELECT ON finance.cod_collection TO """+" "+db.runtime());
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());
            for(var id:new UUID[]{a,b,pending,uncertain,x,y,z}) {
                write(c,"INSERT INTO finance.cod_collection (id,environment,courier_id,received_vnd,cash_confirmed,method,collected_at) VALUES (?,'TEST',?,?,true,'SIMULATED_CASH',clock_timestamp())",
                      id,id.equals(pending)||id.equals(uncertain)?otherCourier:courier,
                      id.equals(a)||id.equals(x)?100001:id.equals(b)||id.equals(y)?125000:id.equals(pending)?4000:5000);
            }
        }
    }
    @FunctionalInterface private interface Work {void run(Connection c)throws SQLException;}
    private static void write(Connection c,String sql,Object... args)throws SQLException{
        try(var s=c.prepareStatement(sql)){
            for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);
            assertEquals(1,s.executeUpdate());
        }
    }
    private void transaction(Work work)throws SQLException{
        try(var c=db.runtimeConnection()){
            c.setAutoCommit(false);
            try{work.run(c);c.commit();}
            catch(SQLException | RuntimeException | Error failure){c.rollback();throw failure;}
        }
    }
    private void denied(String state,Work work){
        var e=assertThrows(SQLException.class,()->transaction(work));
        assertEquals(state,e.getSQLState());
    }
    private void assertRows(String table,int expected)throws SQLException{
        try(var c=db.runtimeConnection();var s=c.createStatement();var r=s.executeQuery("SELECT count(*) FROM finance."+table)){
            assertTrue(r.next());assertEquals(expected,r.getInt(1));
        }
    }
    UUID unverifiedAssignment() throws SQLException {
        var legacy=randomUUID();
        transaction(c -> write(c,OPEN,legacy,station,randomUUID(),randomUUID()));
        return legacy;
    }

    void verifyHistorical(UUID legacy) throws SQLException {
        try(var c=db.runtimeConnection();var s=c.createStatement();
                var rs=s.executeQuery("SELECT count(*),count(shift_action),count(change_reason_code) FROM finance.cod_cashier_shift_revision")) {
            assertTrue(rs.next());
            assertTrue(rs.getInt(1)>1);
            assertEquals(0,rs.getInt(2));
            assertEquals(0,rs.getInt(3));
        }
        denied("23514",c -> write(c,REQUEST,randomUUID(),legacy,1,courier,randomUUID(),1));
        denied("23514",c -> write(c,OPEN,randomUUID(),station,randomUUID(),randomUUID()));
        denied("23514",c -> write(c,TRANSITION,"OPEN",null,legacy));
        denied("23514",c -> write(c,REPLACE,randomUUID(),randomUUID(),"STAFF_CHANGE",legacy));
    }

    private static final String ASSIGN="""
            INSERT INTO finance.cod_cashier_shift_revision
              (shift_id,revision,environment,station_id,cashier_id,assignment_id,assignment_version,
               starts_at,ends_at,closed,actor_id,original_key,audit_id,shift_action)
            VALUES (?,1,'TEST',?,?,?,1,clock_timestamp()-interval '10 minutes',clock_timestamp()+interval '1 hour',
                    false,?,gen_random_uuid(),gen_random_uuid(),'ASSIGN')
            """;
    private static final String TRANSITION="""
            INSERT INTO finance.cod_cashier_shift_revision
              (shift_id,revision,environment,station_id,cashier_id,assignment_id,assignment_version,
               starts_at,ends_at,closed,actor_id,original_key,audit_id,shift_action,change_reason_code)
            SELECT shift_id,revision+1,environment,station_id,cashier_id,assignment_id,assignment_version,
                   starts_at,ends_at,false,cashier_id,gen_random_uuid(),gen_random_uuid(),?,?
              FROM finance.cod_cashier_shift_revision WHERE shift_id=? ORDER BY revision DESC LIMIT 1
            """;
    private static final String REPLACE="""
            INSERT INTO finance.cod_cashier_shift_revision
              (shift_id,revision,environment,station_id,cashier_id,assignment_id,assignment_version,
               starts_at,ends_at,closed,actor_id,original_key,audit_id,shift_action,change_reason_code)
            SELECT shift_id,revision+1,environment,station_id,?,assignment_id,assignment_version+1,
                   starts_at,ends_at,false,?,gen_random_uuid(),gen_random_uuid(),'REASSIGN',?
              FROM finance.cod_cashier_shift_revision WHERE shift_id=? ORDER BY revision DESC LIMIT 1
            """;

    private static final String STATEMENT = """
            INSERT INTO finance.cod_pending_holder_statement
                (id,environment,request_id,collection_id,side,actor_id,holder,original_key,audit_id)
            VALUES (gen_random_uuid(),'TEST',?,?,?,?,?,?,gen_random_uuid())
            """;

    private Runnable verifiedStatements(UUID replacement, UUID original) throws Exception {
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                db.url(), db.runtime(), db.runtimePassword());
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        var mobile = JdbcRemittanceHolders.courier(source);
        var web = JdbcRemittanceHolders.cashier(source);
        var claim = new Statement(new Reference(shift,4),new Reference(desk,2),request,a,Holder.COURIER);
        var other = new Statement(claim.shift(),claim.assignment(),request,a,Holder.CASHIER);
        var changed = new Statement(claim.shift(),new Reference(desk,1),request,a,Holder.COURIER);
        RemittanceHolders.People pair = (resource,site,submitter,clerk) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(station,site);
            assertEquals(courier,submitter);
            assertEquals(replacement,clerk);
        };
        var revoked = new java.util.concurrent.atomic.AtomicBoolean();
        var seen = java.util.EnumSet.noneOf(RemittanceAccess.Permission.class);
        RemittanceAccess access = (resource,audience,actor,site,permission) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            if (!site.equals(station) || !actor.equals(audience==RemittanceAccess.Audience.COURIER
                    ? courier : replacement)) throw new SecurityException();
            synchronized (seen) { seen.add(permission); }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (revoked.get()) throw new SecurityException();
                }
            });
        };
        assertThrows(SecurityException.class,()->tx.execute(s->mobile.declare(access,pair,otherCourier,station,original,claim)));
        assertThrows(SecurityException.class,()->tx.execute(s->mobile.declare(access,pair,courier,randomUUID(),original,claim)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->mobile.declare(access,pair,courier,station,original,changed)));
        assertThrows(SecurityException.class,()->tx.execute(s->mobile.declare(access,
                (r,site,submitter,clerk)->{throw new SecurityException();},courier,station,original,claim)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->{
            mobile.declare(access,pair,courier,station,original,claim);
            return mobile.receipt(access,pair,courier,station,original,claim);
        }));
        assertThrows(SecurityException.class,()->tx.execute(s->{
            var receipt = mobile.declare(access,pair,courier,station,original,claim);
            revoked.set(true);
            return receipt;
        }));
        revoked.set(false);
        assertRows("cod_pending_holder_statement",0);
        seen.clear();
        var start = new CountDownLatch(1);
        Callable<RemittanceHolders.Receipt> declare = () -> {
            assertTrue(start.await(10,TimeUnit.SECONDS));
            return tx.execute(s->mobile.declare(access,pair,courier,station,original,claim));
        };
        RemittanceHolders.Receipt committed;
        try(var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(declare);
            var second = pool.submit(declare);
            start.countDown();
            committed = first.get(15,TimeUnit.SECONDS);
            assertEquals(committed,second.get(15,TimeUnit.SECONDS));
        }
        assertEquals(Holder.COURIER,committed.holder());
        assertEquals(java.util.Set.of(RemittanceAccess.Permission.SITE_READ,
                RemittanceAccess.Permission.COD_REMITTANCE_READ,RemittanceAccess.Permission.COD_REMITTANCE_SUBMIT),seen);
        assertRows("cod_pending_holder_statement",1);
        assertEquals("HOLDER_CONFLICT",assertThrows(IllegalStateException.class,
                ()->tx.execute(s->mobile.declare(access,pair,courier,station,original,other))).getMessage());
        assertThrows(IllegalStateException.class,()->tx.execute(s->mobile.receipt(access,pair,courier,station,randomUUID(),claim)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->web.receipt(access,pair,replacement,station,original,claim)));
        assertThrows(IllegalStateException.class,()->tx.execute(s->mobile.declare(access,pair,courier,station,randomUUID(),claim)));
        seen.clear();
        var webKey=randomUUID();
        var webReceipt=tx.execute(s->web.declare(access,pair,replacement,station,webKey,other));
        assertEquals(java.util.Set.of(RemittanceAccess.Permission.COD_CASHIER_READ,
                RemittanceAccess.Permission.COD_CASHIER_CLOSE),seen);
        assertEquals(Holder.CASHIER,webReceipt.holder());
        assertNotEquals(committed.receiptId(),webReceipt.receiptId());
        return () -> {
            assertEquals(committed,tx.execute(s->mobile.receipt(access,pair,courier,station,original,claim)));
            assertEquals(webReceipt,tx.execute(s->web.receipt(access,pair,replacement,station,webKey,other)));
            assertThrows(IllegalStateException.class,()->tx.execute(s->mobile.declare(access,pair,courier,station,randomUUID(),claim)));
            revoked.set(true);
            assertThrows(SecurityException.class,()->tx.execute(s->web.receipt(access,pair,replacement,station,webKey,other)));
        };
    }

    private Runnable holderStatements(UUID replacement) throws Exception {
        var original = randomUUID();
        denied("23514",c -> write(c,STATEMENT,request,b,"COURIER",courier,"COURIER",original));
        denied("23514",c -> write(c,STATEMENT,request,a,"COURIER",replacement,"CASHIER",original));
        denied("23514",c -> write(c,STATEMENT,request,a,"CASHIER",cashier,"COURIER",original));
        denied("23514",c -> write(c,STATEMENT,request,a,"COURIER",courier,"OTHER",original));
        denied("23502",c -> write(c,STATEMENT,request,a,"COURIER",courier,null,original));
        assertThrows(IllegalStateException.class,()-> transaction(c -> {
            write(c,STATEMENT,request,a,"COURIER",courier,"COURIER",original);
            throw new IllegalStateException("ROLLBACK_TEST");
        }));
        assertRows("cod_pending_holder_statement",0);
        var afterCount = verifiedStatements(replacement,original);
        denied("23505",c -> write(c,STATEMENT,request,a,"COURIER",courier,"UNKNOWN",randomUUID()));
        assertRows("cod_pending_holder_statement",2);
        assertRows("cod_count_receipt",0);
        try(var c=db.migrationConnection();var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            for(String sql:java.util.List.of("UPDATE finance.cod_pending_holder_statement SET holder='UNKNOWN'",
                    "DELETE FROM finance.cod_pending_holder_statement","TRUNCATE finance.cod_pending_holder_statement"))
                assertEquals("23514",assertThrows(SQLException.class,()->s.execute(sql)).getSQLState());
        }
        return afterCount;
    }

    void verifyShiftLifecycle() throws Exception {
        var manager=randomUUID();
        var replacement=randomUUID();
        denied("23514",c -> write(c,ASSIGN,shift,station,cashier,desk,cashier));
        transaction(c -> write(c,ASSIGN,shift,station,cashier,desk,manager));
        denied("23514",c -> write(c,REQUEST,request,shift,1,courier,key,1));
        denied("23514",c -> write(c,TRANSITION,"OPEN","EXTRA",shift));
        denied("23514",c -> write(c,TRANSITION.replace("false,cashier_id","false,gen_random_uuid()"),"OPEN",null,shift));
        denied("23514",c -> write(c,TRANSITION.replace("revision+1","revision+2"),"OPEN",null,shift));
        transaction(c -> write(c,TRANSITION,"OPEN",null,shift));
        denied("23514",c -> write(c,TRANSITION,"OPEN",null,shift));
        denied("23514",c -> write(c,REPLACE,replacement,manager,null,shift));
        denied("23514",c -> write(c,REPLACE,replacement,manager,"",shift));
        denied("23514",c -> write(c,REPLACE,manager,randomUUID(),"STAFF_CHANGE",shift));
        transaction(c -> write(c,REPLACE,replacement,manager,"STAFF_CHANGE",shift));
        denied("23514",c -> write(c,REQUEST,request,shift,2,courier,key,1));
        denied("23514",c -> write(c,REQUEST,request,shift,3,courier,key,1));
        transaction(c -> write(c,TRANSITION,"OPEN",null,shift));
        transaction(c -> {
            write(c,REQUEST,request,shift,4,courier,key,1);
            write(c,ITEM,request,a,100001,100001);
        });
        denied("23514",c -> write(c,REPLACE,randomUUID(),manager,"STAFF_CHANGE",shift));
        var afterCount = holderStatements(replacement);
        denied("23514",c -> write(c,RECEIPT,receipt,request,cashier,countKey));
        transaction(c -> {
            write(c,RECEIPT,receipt,request,replacement,countKey);
            write(c,COUNT,request,a,"{1,0,0,0,0,0,0,1,0,0}",100001,100001,0,null);
        });
        denied("23514",c -> write(c,REPLACE,randomUUID(),manager,"STAFF_CHANGE",shift));
        denied("23514",c -> write(c,STATEMENT,request,a,"COURIER",courier,"COURIER",randomUUID()));
        afterCount.run();
        assertRows("cod_cashier_shift_revision",4);
        assertRows("cod_count_receipt",1);
        com.elogistic.backend.finance.internal.infrastructure.ShiftLifecyclePostgresCases.verify(
                new org.springframework.jdbc.datasource.DriverManagerDataSource(
                        db.url(), db.runtime(), db.runtimePassword()), courier, b);
    }

    void verify()throws Exception{
        denied("23514",c->write(c,OPEN.replace("+interval '1 hour'","-interval '1 minute'"),
                shift,station,cashier,desk));
        transaction(c->write(c,OPEN,shift,station,cashier,desk));
        denied("23514",c->write(c,OPEN,randomUUID(),randomUUID(),cashier,randomUUID()));
        denied("23514",c->write(c,REQUEST,request,shift,1,cashier,key,1));
        denied("23514",c->write(c,REQUEST,request,shift,2,courier,key,1));
        denied("23514",c->{write(c,REQUEST,request,shift,1,courier,key,2);write(c,ITEM,request,a,100001,100001);});
        denied("23514",c->{write(c,REQUEST,request,shift,1,courier,key,1);write(c,ITEM,request,pending,4000,4000);});
        denied("23514",c->{write(c,REQUEST,request,shift,1,courier,key,1);write(c,ITEM,request,a,100000,100001);});
        assertRows("cod_remittance_request",0);
        // Competing shifts cannot claim the same physical collection.
        var rivalShift=randomUUID();
        var rivalRequest=randomUUID();
        race(c->{
            write(c,REQUEST,request,shift,1,courier,key,2);
            write(c,ITEM,request,a,100001,100001);
            write(c,ITEM,request,b,125000,125000);
        },other->{
            write(other,OPEN,rivalShift,station,randomUUID(),randomUUID());
            write(other,REQUEST,rivalRequest,rivalShift,1,courier,randomUUID(),1);
            write(other,ITEM,rivalRequest,a,100001,100001);
        },"23505");
        var shiftSource=new org.springframework.jdbc.datasource.DriverManagerDataSource(
                db.url(),db.runtime(),db.runtimePassword());
        com.elogistic.backend.finance.internal.infrastructure.RemittanceRecoveryPostgresCases.verifyOpen(
                shiftSource,request,courier,station,shift,desk,cashier,a,b);
        denied("23505",c->write(c,REQUEST,randomUUID(),shift,1,courier,key,2));
        var duplicate=randomUUID();
        denied("23505",c->{write(c,REQUEST,duplicate,shift,1,courier,randomUUID(),1);
                           write(c,ITEM,duplicate,b,125000,125000);});
        denied("23514",c->write(c,RECEIPT,receipt,request,courier,countKey));
        denied("23514",c->write(c,RECEIPT,receipt,request,randomUUID(),countKey));
        denied("23514",c->write(c,RECEIPT,receipt,request,cashier,countKey));
        for(String invalid:new String[]{"{1001,0,0,0,0,0,0,2,0,0}","{1,1}","{1,1,0,0,0,0,2,0,0,NULL}",
                "{1,0,0,0,0,0,0,0,0,0}","{1,-9,0,0,0,0,0,1,0,0}"}){
            denied("23514",c->{
                write(c,RECEIPT,receipt,request,cashier,countKey);
                write(c,COUNT,request,a,invalid,91001,91001,9000,randomUUID());
            });
        }
        assertRows("cod_count_receipt",0);
        denied("23514",c->write(c,RECEIPT.replace("SIMULATED_VND_1","SIMULATED_VND_2"),receipt,request,cashier,countKey));
        // Control: both lines pending is a valid close snapshot only before the count.
        Work closePending=c->{
            write(c,CLOSE.replace("4,2,2,234001,234001,225001,216001","2,2,0,225001,225001,0,0"),shift);
            write(c,SNAPSHOT,shift,request,a,"UNKNOWN",null,null);
            write(c,SNAPSHOT,shift,request,b,"UNKNOWN",null,null);
        };
        try(var c=db.runtimeConnection()){
            c.setAutoCommit(false);
            closePending.run(c);
            try(var s=c.createStatement()){s.execute("SET CONSTRAINTS ALL IMMEDIATE");}
            c.rollback();
        }
        race(c->{
            write(c,RECEIPT,receipt,request,cashier,countKey);
            write(c,COUNT,request,a,"{1,1,0,0,0,2,1,0,0,0}",91001,91001,9000,randomUUID());
            write(c,COUNT,request,b,"{0,0,2,0,1,1,0,1,0,0}",134000,125000,0,randomUUID());
        },closePending,"23514");
        denied("23505",c->write(c,RECEIPT,randomUUID(),request,cashier,randomUUID()));
        transaction(c->{
            write(c,REQUEST,waiting,shift,1,otherCourier,randomUUID(),2);
            write(c,ITEM,waiting,pending,4000,4000);
            write(c,ITEM,waiting,uncertain,5000,5000);
        });
        denied("23514",c->write(c,CLOSE,shift));
        assertRows("cod_cashier_shift_revision",1);
        race(c->{
            write(c,CLOSE,shift);
            write(c,SNAPSHOT,shift,request,a,"CASHIER",receipt,receipt);
            write(c,SNAPSHOT,shift,request,b,"CASHIER",receipt,receipt);
            write(c,SNAPSHOT,shift,waiting,pending,"COURIER",randomUUID(),null);
            write(c,SNAPSHOT,shift,waiting,uncertain,"UNKNOWN",null,null);
        },conn->write(conn,RECEIPT,randomUUID(),waiting,cashier,randomUUID()),"23514");
        assertRows("cod_cashier_shift_revision",2);
        assertRows("cod_count_receipt",1);
        assertRows("cod_shift_close_item",4);
        var source=new org.springframework.jdbc.datasource.DriverManagerDataSource(
                db.url(),db.runtime(),db.runtimePassword());
        com.elogistic.backend.finance.internal.infrastructure.RemittanceRecoveryPostgresCases.verify(
                source,request,key,courier,station,shift,desk,a,b,cashier,countKey,receipt);
        assertRows("cod_remittance_request",2);
        assertRows("cod_count_receipt",1);
        denied("23514",c->write(c,REQUEST,randomUUID(),shift,1,courier,randomUUID(),1));
        transfer();
        com.elogistic.backend.finance.internal.infrastructure.RemittanceRecoveryPostgresCases.verifyClosure(
                shiftSource,station,OPEN,CLOSE.replace("4,2,2,234001,234001,225001,216001","0,0,0,0,0,0,0")
                     .replace("true,cashier_id,gen_random_uuid()", "true,cashier_id,?"));
        // Original open/closed + next shift + one independent open/closed.
        assertRows("cod_cashier_shift_revision",5);
        closeRequiresCurrentShift();
        com.elogistic.backend.finance.internal.infrastructure.RemittancePostingPostgresCases.verify(
                source,courier,station,x,y,z,OPEN);
    }

    private void closeRequiresCurrentShift() throws SQLException {
        var future = randomUUID();
        var empty = CLOSE.replace("4,2,2,234001,234001,225001,216001", "0,0,0,0,0,0,0");
        transaction(c -> write(c, OPEN.replace("-interval '10 minutes'", "+interval '10 minutes'"),
                future, station, randomUUID(), randomUUID()));
        denied("23514", c -> write(c, empty, future));
        // The late close must fail even when the statement executed inside the interval.
        var shortShift = randomUUID();
        try (var c = db.runtimeConnection()) {
            c.setAutoCommit(false);
            write(c, OPEN.replace("+interval '1 hour'", "+interval '2 seconds'"),
                    shortShift, station, randomUUID(), randomUUID());
            write(c, empty, shortShift);
            try (var s = c.prepareStatement("""
                    SELECT pg_sleep(greatest(0,extract(epoch FROM ends_at-clock_timestamp())))
                    FROM finance.cod_cashier_shift_revision WHERE shift_id=? AND revision=1
                    """)) {
                s.setObject(1, shortShift);
                s.execute();
            }
            assertEquals("23514", assertThrows(SQLException.class, c::commit).getSQLState());
            c.rollback();
        }
    }
    private void race(Work winner,Work competing,String expected) throws Exception {
        try(var c=db.runtimeConnection();var executor=Executors.newSingleThreadExecutor()){
            c.setAutoCommit(false);
            winner.run(c);
            var started=new CountDownLatch(1);
            var blocked=executor.submit(()->denied(expected,conn->{
                try(var s=conn.createStatement()){s.execute("SET LOCAL lock_timeout='8s'");}
                started.countDown();
                competing.run(conn);
            }));
            try {
                assertTrue(started.await(5,TimeUnit.SECONDS));
                try(var s=c.createStatement()){
                    boolean queued=false;
                    long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
                    while(!queued && System.nanoTime()<until){
                        try(var rs=s.executeQuery("""
                                SELECT EXISTS (SELECT FROM pg_locks l
                                  WHERE l.locktype='advisory' AND NOT l.granted
                                    AND pg_backend_pid()=ANY(pg_blocking_pids(l.pid)))
                                """)){rs.next();queued=rs.getBoolean(1);}
                        if(!queued) Thread.sleep(20);
                    }
                    assertTrue(queued,"contender must wait on the current transaction");
                }
                c.commit();
            } finally { c.rollback(); }
            blocked.get(10,TimeUnit.SECONDS);
        }
    }

    private void transfer() throws SQLException {
        var next=randomUUID();
        transaction(c->write(c,OPEN,next,station,randomUUID(),randomUUID()));
        String link="""
                INSERT INTO finance.cod_remittance_item(request_id,collection_id,delivery_assignment_version,
                    due_vnd,declared_vnd,previous_request_id,handover_proof_id) VALUES (?,?,4,?,?,?,?)
                """;
        var id=randomUUID();
        denied("23514",c->{
            write(c,REQUEST,id,next,1,otherCourier,randomUUID(),1);
            write(c,link,id,uncertain,5000,5000,waiting,randomUUID());
        });
        denied("23514",c->{
            write(c,REQUEST,id,next,1,courier,randomUUID(),1);
            write(c,link,id,a,100001,100001,request,randomUUID());
        });
        transaction(c->{
            write(c,REQUEST,id,next,1,otherCourier,randomUUID(),1);
            write(c,link,id,pending,4000,4000,waiting,randomUUID());
        });
        var again=randomUUID();
        denied("23505",c->{
            write(c,REQUEST,again,next,1,otherCourier,randomUUID(),1);
            write(c,link,again,pending,4000,4000,waiting,randomUUID());
        });
        assertRows("cod_remittance_request",3);
        assertRows("cod_remittance_item",5);
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());
            assertEquals("23514",assertThrows(SQLException.class,()->s.execute(
                    "UPDATE finance.cod_count_item SET counted_vnd=0")).getSQLState());
        }
    }
}

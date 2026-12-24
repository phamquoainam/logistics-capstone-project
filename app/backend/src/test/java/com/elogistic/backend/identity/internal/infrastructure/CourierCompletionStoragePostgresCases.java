package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Canonical V74 fresh/upgrade/ACL/data preservation; no target or device/POD UAT claim. */
final class CourierCompletionStoragePostgresCases {
    private static final List<String> TABLES = List.of("delivery_pod_reservation", "delivery_pod_evidence", "delivery_attempt");
    static Map<String,String> inventory(Connection c) throws Exception {
        var result = new TreeMap<String,String>();
        try (var s=c.createStatement(); var r=s.executeQuery("""
            SELECT 'r:'||c.oid,coalesce(c.relacl::text,'')||':'||c.relowner FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
            WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'f:'||p.oid,coalesce(p.proacl::text,'')||':'||p.proowner||':'||p.prosecdef||':'||coalesce(p.proconfig::text,'')
            FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'n:'||n.oid,coalesce(n.nspacl::text,'')||':'||n.nspowner FROM pg_namespace n
            WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'd:'||oid,coalesce(defaclacl::text,'') FROM pg_default_acl
            UNION ALL SELECT 'role:'||oid,rolsuper::text||':'||rolcreaterole||':'||rolcreatedb||':'||rolcanlogin||':'||rolreplication||':'||rolbypassrls FROM pg_roles
            UNION ALL SELECT 'membership:'||roleid||':'||member||':'||grantor,admin_option::text||':'||inherit_option||':'||set_option FROM pg_auth_members
            """)) { while(r.next()) result.put(r.getString(1),r.getString(2)); }
        return result;
    }
    private static List<String> history(PostgresTestcontainersSupport.Database db) {
        return Arrays.stream(db.flyway("latest").info().applied()).map(x->x.getVersion()+":"+x.getChecksum()).toList();
    }
    private static Map<String,String> data(PostgresTestcontainersSupport.Database db)throws Exception {
        var result=new TreeMap<String,String>();
        try(var c=db.migrationConnection();var s=c.createStatement()){
            var tables=new ArrayList<String[]>();
            try(var r=s.executeQuery("SELECT quote_ident(n.nspname)||'.'||quote_ident(t.relname),quote_ident(o.rolname),o.rolcanlogin FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace JOIN pg_roles o ON o.oid=t.relowner WHERE t.relkind IN('r','p') AND n.nspname IN('identity','merchant','orders','dispatch','finance','platform','notifications','pricing','fleet') AND t.relname<>'flyway_schema_history' ORDER BY n.nspname,t.relname")){
                while(r.next()){assertFalse(r.getBoolean(3));tables.add(new String[]{r.getString(1),r.getString(2)});}
            }
            for(var table:tables){s.execute("SET ROLE "+table[1]);String row="to_jsonb(t)";
                if(table[0].equals("orders.terminal_delivery_revision"))row="(to_jsonb(t)-ARRAY['attempt_id','event_id','occurred_at'])";
                try(var r=s.executeQuery("SELECT coalesce(md5(jsonb_agg("+row+" ORDER BY ("+row+")::text)::text),'EMPTY') FROM "+table[0]+" t")){assertTrue(r.next());result.put(table[0],r.getString(1));}
            }
        }return result;
    }
    static void upgrade(PostgresTestcontainersSupport.Database db)throws Exception {
        assertEquals("73",db.flyway("73").info().current().getVersion().toString());
        var beforeHistory=history(db);var beforeData=data(db);Map<String,String> beforeAcl;String oldBody;
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());beforeAcl=inventory(c);
            try(var r=s.executeQuery("SELECT prosrc FROM pg_proc WHERE oid='orders.guard_terminal_delivery_revision()'::regprocedure")){assertTrue(r.next());oldBody=r.getString(1).replace("\r\n","\n");}
        }
        assertEquals(1,db.flyway("74").migrate().migrationsExecuted,"Only canonical V74, no component reapplication/repair");
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());var after=inventory(c);beforeAcl.forEach((key,value)->assertEquals(value,after.get(key),"OLD_ACL_OWNER_ROLE_PRESERVED:"+key));
            try(var r=s.executeQuery("SELECT prosrc FROM pg_proc WHERE oid='orders.guard_terminal_delivery_revision()'::regprocedure")){assertTrue(r.next());assertTrue(r.getString(1).replace("\r\n","\n").endsWith(oldBody.substring(oldBody.indexOf(" IF TG_OP<>"))),"ORIGINAL_V71_NONE_BRANCH_RETAINED");}
        }
        var afterData=data(db);beforeData.forEach((table,digest)->assertEquals(digest,afterData.get(table),"OLD_DATA_PRESERVED:"+table));
        assertEquals(new TreeSet<>(TABLES.stream().map(n->"orders."+n).toList()),new TreeSet<>(afterData.keySet().stream().filter(n->!beforeData.containsKey(n)).toList()));
        var afterHistory=history(db);assertEquals(beforeHistory,afterHistory.subList(0,beforeHistory.size()));assertEquals(beforeHistory.size()+1,afterHistory.size());assertTrue(afterHistory.getLast().startsWith("74:"));
        assertTrue(db.flyway("74").validateWithResult().validationSuccessful);assertEquals(0,db.flyway("74").migrate().migrationsExecuted);requireInstalled(db,"74");
    }
    static void requireReviewedHistory(PostgresTestcontainersSupport.Database db) {
        var flyway=db.flyway("latest");
        boolean clock=flyway.info().current()!=null && "98.9".equals(flyway.info().current().getVersion().toString());
        if (flyway.info().current()!=null && (clock || "98.7".equals(flyway.info().current().getVersion().toString()))) {
            // This is the explicit isolated E source composition, never shared-target activation.
            // Resolve every approved TEST script before validation; the default resolver only
            // knows V91 and would reject the prepared Finance suffix as missing migrations.
            var reviewed=com.elogistic.backend.finance.internal.infrastructure.CodReviewEvidencePostgresCases.schema(
                db,UUID.fromString(flyway.getConfiguration().getPlaceholders().get("identitySystemRealmId")));
            if(clock)reviewed=com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases.schema(
                db,UUID.fromString(flyway.getConfiguration().getPlaceholders().get("identitySystemRealmId")));
            reviewed.validate();
            var applied=reviewed.info().applied();
            assertEquals(clock?106:105,applied.length);
            if(clock)assertEquals("V98_9__e_test_business_clock.sql",applied[105].getScript());
            assertEquals("87",applied[84].getVersion().toString());
            assertEquals(List.of("V88__pickup_slot_and_request_revisions.sql",
                "V89__pickup_assignment_and_collection.sql","V90__pickup_receiving.sql","V91__cod_booking_and_collection.sql",
                "V91_1__workforce.sql","V96__cod_cashier_remittance.sql","V96_1__cod_cashier_assignment.sql",
                "V96_2__cod_pending_holder_statement.sql","V97__cod_reconciliation.sql","V97_1__cod_control_revision.sql",
                "V97_2__cod_discrepancy_correction.sql","V97_3__cod_settlement.sql","V98__counter_transaction_revision.sql",
                "V98_1__walk_in_quote_booking_obligation.sql","V98_2__counter_current_ops_session.sql",
                "V98_3__station_freight_cash.sql","V98_4__settlement_freight_approval.sql",
                "V98_5__cod_simulated_payout_receipt.sql","V98_6__merchant_statement_read_scope.sql",
                "V98_7__cod_review_evidence.sql"),Arrays.stream(applied).skip(85).limit(20).map(m->m.getScript()).toList());
            assertEquals(0,reviewed.info().pending().length);
            return;
        }
        var info=flyway.info();
        var current=info.current().getVersion().toString();
        // Historical workflows stop at their reviewed version. Validate every
        // applied checksum without requiring later Pickup/COD migrations here.
        db.flyway(current).validate();
        if ("91".equals(current)) {
            // Isolated E composition only. Reject missing, partial, renamed and unreviewed additions.
            var applied=info.applied();
            assertEquals(89,applied.length);
            assertEquals("87",applied[84].getVersion().toString());
            assertEquals(List.of("V88__pickup_slot_and_request_revisions.sql",
                    "V89__pickup_assignment_and_collection.sql","V90__pickup_receiving.sql",
                    "V91__cod_booking_and_collection.sql"),Arrays.stream(applied).skip(85)
                    .map(m->m.getScript()).toList());
            return;
        }
        assertTrue(Set.of("74","74.1","75","76","77","78","79","80","81","82","83","84","85","86","87").contains(current),"Unreviewed delivery schema");
    }
    static void requireInstalled(PostgresTestcontainersSupport.Database db)throws Exception {requireInstalled(db,"latest");}
    private static void requireInstalled(PostgresTestcontainersSupport.Database db,String version)throws Exception {
        String currentVersion=db.flyway(version).info().current().getVersion().toString();
        if("latest".equals(version))requireReviewedHistory(db);
        else assertEquals(version,currentVersion);
        try(var c=db.runtimeConnection();var s=c.createStatement()) {
            try(var r=s.executeQuery("SELECT count(*) FROM pg_proc WHERE pronamespace='orders'::regnamespace AND proname='guard_courier_delivery_metadata' AND NOT prosecdef AND proconfig @> ARRAY['search_path=pg_catalog']::TEXT[]")){assertTrue(r.next());assertEquals(1,r.getInt(1));}
            for(String table:TABLES) {
                String name="orders."+table;
                try(var q=c.prepareStatement("SELECT has_table_privilege(current_user,?,'SELECT'),has_table_privilege(current_user,?,'INSERT'),has_table_privilege(current_user,?,'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'),has_table_privilege(current_user,?,'SELECT WITH GRANT OPTION')")) {
                    for(int i=1;i<=4;i++)q.setString(i,name);try(var r=q.executeQuery()){assertTrue(r.next());assertTrue(r.getBoolean(1));assertTrue(r.getBoolean(2));assertFalse(r.getBoolean(3));assertFalse(r.getBoolean(4));}
                }
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute("UPDATE "+name+" SET original_key=original_key WHERE FALSE")).getSQLState());
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute("DELETE FROM "+name+" WHERE FALSE")).getSQLState());
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute("TRUNCATE "+name)).getSQLState());
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute("INSERT INTO "+name+" DEFAULT VALUES")).getSQLState(),"Missing native source must not insert any metadata");
                try(var r=s.executeQuery("SELECT count(*) FROM "+name)){assertTrue(r.next());assertEquals(0,r.getInt(1));}
            }
            try(var r=s.executeQuery("SELECT has_function_privilege(current_user,'orders.guard_courier_delivery_metadata()','EXECUTE')")){assertTrue(r.next());assertFalse(r.getBoolean(1));}
            assertEquals("42501",assertThrows(SQLException.class,()->s.execute("SELECT orders.guard_courier_delivery_metadata()")).getSQLState());
            try(var r=s.executeQuery("SELECT count(*) FROM pg_trigger WHERE tgrelid IN('orders.delivery_pod_reservation'::regclass,'orders.delivery_pod_evidence'::regclass,'orders.delivery_attempt'::regclass) AND tgdeferrable AND tginitdeferred")){assertTrue(r.next());assertTrue(r.getInt(1)>=3);}
        }
    }
    /** Owned disposable database only; restore exact pre-existing ACLs after each denial. */
    private static void verifyEmptySourceReadPrivileges(PostgresTestcontainersSupport.Database db)throws Exception{
        var source=new org.springframework.jdbc.datasource.DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        var reader=new com.elogistic.backend.orders.internal.infrastructure.JdbcCompletedDeliveryOccurrences(source,"TEST",()->true);
        assertTrue(tx.execute(s->reader.read(0,10)).items().isEmpty());
        for(String table:List.of("delivery_attempt","delivery_pod_evidence","delivery_pod_reservation","terminal_delivery_revision")){
            Map<String,String> before;try(var c=db.migrationConnection();var statement=c.createStatement()){statement.execute("SET ROLE "+db.owner());before=inventory(c);}
            db.ownerExecute("REVOKE SELECT ON orders."+table+" FROM "+db.runtime());
            try{
                assertThrows(com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader.read(0,10)));
                assertThrows(com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader.find(UUID.randomUUID())));
            }finally{db.ownerExecute("GRANT SELECT ON orders."+table+" TO "+db.runtime());}
            try(var c=db.migrationConnection();var statement=c.createStatement()){statement.execute("SET ROLE "+db.owner());assertEquals(before,inventory(c),"EXACT_SOURCE_ACL_RESTORED");}
            assertTrue(tx.execute(s->reader.read(0,10)).items().isEmpty());
        }
        // The booking key is required by the source schema probe but not by BASE.
        // This verifies permission checks survive constant-false join planning.
        String table="orders.terminal_delivery_revision",columns;
        try(var c=db.migrationConnection();var statement=c.createStatement()){
            statement.execute("SET ROLE "+db.owner());
            try(var rows=statement.executeQuery("SELECT string_agg(quote_ident(attname),',' ORDER BY attnum) FROM pg_attribute WHERE attrelid='orders.terminal_delivery_revision'::regclass AND attnum>0 AND NOT attisdropped AND attname<>'booking_operation_key'")){assertTrue(rows.next());columns=rows.getString(1);}
            try(var rows=statement.executeQuery("SELECT count(*) FROM pg_attribute WHERE attrelid='orders.terminal_delivery_revision'::regclass AND attnum>0 AND attacl IS NOT NULL")){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
        }
        Map<String,String> before;try(var c=db.migrationConnection();var statement=c.createStatement()){statement.execute("SET ROLE "+db.owner());before=inventory(c);}
        db.ownerExecute("REVOKE SELECT ON "+table+" FROM "+db.runtime());
        try{
            db.ownerExecute("GRANT SELECT ("+columns+") ON "+table+" TO "+db.runtime());
            assertThrows(com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader.read(0,10)));
            assertThrows(com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader.find(UUID.randomUUID())));
        }finally{
            db.ownerExecute("REVOKE SELECT ("+columns+") ON "+table+" FROM "+db.runtime());
            db.ownerExecute("GRANT SELECT ON "+table+" TO "+db.runtime());
        }
        try(var c=db.migrationConnection();var statement=c.createStatement()){
            statement.execute("SET ROLE "+db.owner());assertEquals(before,inventory(c));
            try(var rows=statement.executeQuery("SELECT count(*) FROM pg_attribute WHERE attrelid='orders.terminal_delivery_revision'::regclass AND attnum>0 AND attacl IS NOT NULL")){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
        }
        assertTrue(tx.execute(s->reader.read(0,10)).items().isEmpty());
    }
    static void verify(PostgreSQLContainer container,PostgresTestcontainersSupport.Database canonical,UUID realm) throws Exception {
        var originalHistory=history(canonical);requireInstalled(canonical,"latest");assertEquals(originalHistory,history(canonical));
        assertTrue(originalHistory.getLast().startsWith(
                com.elogistic.backend.testsupport.ReviewedMigrationBaseline.VERSIONS.getLast()+":"));
        // Keep the V74 historical fresh/upgrade equality and the exact additive migration sequence.
        var v74History=originalHistory.stream().takeWhile(x->!x.startsWith("74.1:")&&!x.startsWith("75:")).toList();
        assertEquals(com.elogistic.backend.testsupport.ReviewedMigrationBaseline.pendingVersionsAfter("74"),originalHistory.subList(v74History.size(),originalHistory.size()).stream().map(x->x.split(":",2)[0]).toList());
        assertTrue(v74History.getLast().startsWith("74:"));
        var upgraded=PostgresTestcontainersSupport.database(container);
        org.flywaydb.core.Flyway.configure().configuration(upgraded.flyway("73",realm).getConfiguration()).group(true).load().migrate();
        upgrade(upgraded);assertEquals(v74History,history(upgraded));
        var fresh=PostgresTestcontainersSupport.database(container);
        assertEquals(71,org.flywaydb.core.Flyway.configure().configuration(fresh.flyway("74",realm).getConfiguration()).group(true).load().migrate().migrationsExecuted);
        requireInstalled(fresh,"74");verifyEmptySourceReadPrivileges(fresh);assertEquals(v74History,history(fresh));assertTrue(fresh.flyway("74").validateWithResult().validationSuccessful);assertEquals(0,fresh.flyway("74").migrate().migrationsExecuted);
    }
}

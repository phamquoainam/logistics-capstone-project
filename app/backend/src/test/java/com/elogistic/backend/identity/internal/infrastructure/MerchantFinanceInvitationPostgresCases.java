package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import static org.junit.jupiter.api.Assertions.*;

/** Approved isolated migration only; never shared-target provisioning. */
final class MerchantFinanceInvitationPostgresCases {
    private MerchantFinanceInvitationPostgresCases() {}

    static Flyway migrations(Database db, UUID realm, String target) {
        return Flyway.configure().configuration(db.flyway(target,realm).getConfiguration())
            .locations("classpath:db/migration","classpath:merchant-statement-migration",
                "classpath:merchant-finance-invitation-migration").load();
    }

    private static String inventory(Database db) throws SQLException {
        try(var c=db.runtimeConnection();var s=c.createStatement();var r=s.executeQuery("""
            SELECT jsonb_build_object(
              'functions',(SELECT jsonb_agg(CASE WHEN p.proname IN ('team_role_ceiling','team_can_delegate')
                THEN to_jsonb(p)-'prosrc' ELSE to_jsonb(p) END ORDER BY p.oid)
                FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='merchant'),
              'relations',(SELECT jsonb_agg(jsonb_build_array(c.oid,c.relname,c.relkind,c.relowner,c.relacl)
                ORDER BY c.oid) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='merchant'),
              'constraints',(SELECT jsonb_agg(to_jsonb(k) ORDER BY k.oid) FROM pg_constraint k
                JOIN pg_namespace n ON n.oid=k.connamespace WHERE n.nspname='merchant'),
              'columns',(SELECT jsonb_agg(to_jsonb(a) ORDER BY a.attrelid,a.attnum) FROM pg_attribute a
                JOIN pg_class c ON c.oid=a.attrelid JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname='merchant'),
              'schema',(SELECT jsonb_agg(to_jsonb(n)) FROM pg_namespace n WHERE n.nspname='merchant'),
              'grants',(SELECT jsonb_agg(to_jsonb(g) ORDER BY g.id) FROM merchant.member_grant g)
            )::text
            """)) {
            assertTrue(r.next());return r.getString(1);
        }
    }

    static void upgrade(Database db, UUID realm) throws Exception {
        var previous=migrations(db,realm,"98.6");assertEquals(1,previous.migrate().migrationsExecuted);
        amend(db,realm);
    }

    static void amend(Database db, UUID realm) throws Exception {
        var previous=migrations(db,realm,"98.6");
        assertEquals("98.6",previous.info().current().getVersion().toString());
        var oldChecksums=Arrays.stream(previous.info().applied()).map(m->m.getChecksum()).toList();
        String before=inventory(db);
        List<String> manager;
        try(var c=db.runtimeConnection();var s=c.createStatement();
            var r=s.executeQuery("SELECT merchant.team_role_ceiling('MANAGER')")){
            assertTrue(r.next());manager=List.of((String[])r.getArray(1).getArray());
        }
        var next=migrations(db,realm,"98.8");assertEquals(1,next.migrate().migrationsExecuted);
        next.validate();assertEquals(0,next.migrate().migrationsExecuted);
        assertEquals(oldChecksums,Arrays.stream(next.info().applied()).limit(oldChecksums.size()).map(m->m.getChecksum()).toList());
        assertEquals(before,inventory(db),"Only the two approved function bodies may change; preserve ACL, ownership, guards and grants");
        try(var c=db.runtimeConnection();var s=c.createStatement();
            var r=s.executeQuery("SELECT merchant.team_role_ceiling('MANAGER'),merchant.team_role_ceiling('OPERATOR')")){
            assertTrue(r.next());assertEquals(manager,List.of((String[])r.getArray(1).getArray()));
            var operator=List.of((String[])r.getArray(2).getArray());
            assertTrue(operator.containsAll(List.of("dashboard.finance.read","shipment.finance.read","cod.statement.read")));
            assertFalse(operator.contains("shipment.export.pii"));
        }
    }
}

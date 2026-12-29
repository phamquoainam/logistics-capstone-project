package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.finance.internal.infrastructure.JdbcShipmentFreightReads;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** FIN05-STATEMENT-SCOPE-TEST-1. No runtime provisioning path or default grant. */
final class MerchantStatementScopePostgresCases {
    private static final String READ = "cod.statement.read";
    private record Subject(UUID org, UUID membership, UUID account) {}

    static AutoCloseable openBatchStatement(Database db, List<com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.CommittedRemittance> counted,
                                            UUID settlement, java.time.Instant until) throws SQLException {
        if (!NativeCodFinalAcceptance.financeRequested() || counted.size()!=3
                || !db.name().matches("argopost_admin_uat_[a-f0-9]{12}")) throw new SecurityException();
        var owner=existingMember(db,counted.getFirst().shipment());
        for(var item:counted)assertEquals(owner,existingMember(db,item.shipment()));
        try(var c=db.runtimeConnection();var p=c.prepareStatement("""
                SELECT count(*)=1 FROM finance.cod_settlement s
                JOIN finance.cod_settlement_event e USING(settlement_id)
                WHERE s.organization_id=? AND s.settlement_id=? AND s.environment='TEST'
                  AND e.kind='SUCCEEDED' AND e.result_receipt_id IS NOT NULL
                  AND NOT EXISTS(SELECT FROM merchant.member_grant WHERE permission='cod.statement.read')
                """)){
            p.setObject(1,owner.org());p.setObject(2,settlement);
            try(var r=p.executeQuery()){assertTrue(r.next() && r.getBoolean(1));}
        }
        if(!java.time.Instant.now().isBefore(until.minusSeconds(30)))throw new SecurityException();
        change(db,owner,true,false);
        return ()->change(db,owner,false,false);
    }

    private static String inventory(Database db) throws SQLException {
        try (var c=db.runtimeConnection(); var s=c.createStatement(); var r=s.executeQuery("""
                SELECT jsonb_build_array(oid,relowner,relacl,
                    has_table_privilege(current_user,oid,'SELECT'),
                    has_table_privilege(current_user,oid,'INSERT'),
                    has_table_privilege(current_user,oid,'DELETE'),
                    (SELECT count(*) FROM merchant.member_grant),
                    (SELECT count(*) FROM merchant.member_grant WHERE permission='cod.statement.read'))
                FROM pg_class WHERE oid='merchant.member_grant'::regclass
                """)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    static void migrate(Database db, Flyway previous, Flyway next) throws Exception {
        String before=inventory(db);
        var checksums=Arrays.stream(previous.info().applied()).map(m->m.getChecksum()).toList();
        assertEquals("98.5",previous.info().current().getVersion().toString());
        assertEquals(1,next.migrate().migrationsExecuted);
        next.validate();
        assertEquals("98.6",next.info().current().getVersion().toString());
        assertEquals(checksums,Arrays.stream(next.info().applied()).limit(checksums.size()).map(m->m.getChecksum()).toList());
        assertEquals(before,inventory(db));
        assertEquals(0,next.migrate().migrationsExecuted);
    }

    private static Subject existingMember(Database db, UUID shipment) throws SQLException {
        try (var c=db.runtimeConnection(); var p=c.prepareStatement("""
                SELECT o.id,m.id,m.account_id
                FROM finance.pilot_shipping_obligation f
                JOIN merchant.organization o ON o.id=f.organization_id
                JOIN merchant.membership m ON m.organization_id=o.id AND m.account_id=f.creator_account_id
                WHERE f.shipment_id=? AND f.owner_type='BUSINESS' AND o.environment='TEST'
                  AND o.state='ACTIVE' AND m.state='ACTIVE' AND o.initial_owner_membership_id=m.id
                """)) {
            p.setObject(1,shipment);
            try(var r=p.executeQuery()){
                assertTrue(r.next());
                var member=new Subject(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class));
                assertFalse(r.next());
                return member;
            }
        }
    }

    // Existing fixture owner only. Keep the V23/V34 lock order, audit and version guards.
    private static void change(Database db, Subject target, boolean grant, boolean rollback) throws SQLException {
        try (var c=db.migrationConnection(); var s=c.createStatement()) {
            c.setAutoCommit(false);
            try {
                s.execute("SET LOCAL ROLE "+db.owner());
                s.execute("SET LOCAL argopost.operator_environment='TEST'");
                try(var lock=c.prepareStatement("SELECT identity.lock_local_business_subject(?,?)")){
                    lock.setObject(1,target.account()); lock.setBoolean(2,grant); lock.execute();
                }
                s.execute("SELECT pg_advisory_xact_lock(730023,1)");
                try(var p=c.prepareStatement("""
                        UPDATE merchant.membership m SET version=version+1,
                            authority_version=authority_version+1,updated_at=clock_timestamp()
                        WHERE m.id=? AND m.organization_id=? AND m.account_id=? AND m.state='ACTIVE'
                          AND merchant.team_offline_operator()
                          AND EXISTS (SELECT FROM merchant.organization o WHERE o.id=m.organization_id
                              AND o.initial_owner_membership_id=m.id AND o.state='ACTIVE' AND o.environment='TEST')
                          AND EXISTS (SELECT FROM merchant.member_grant g WHERE g.membership_id=m.id
                              AND g.organization_id=m.organization_id AND g.scope='ORGANIZATION'
                              AND g.facility_id IS NULL AND g.permission='dashboard.read')
                        """)){
                    p.setObject(1,target.membership());p.setObject(2,target.org());p.setObject(3,target.account());
                    assertEquals(1,p.executeUpdate());
                }
                try(var p=c.prepareStatement(grant ? """
                        INSERT INTO merchant.member_grant(id,membership_id,organization_id,permission,scope)
                        VALUES(gen_random_uuid(),?,?,'cod.statement.read','ORGANIZATION')
                        """ : """
                        DELETE FROM merchant.member_grant WHERE membership_id=? AND organization_id=?
                            AND permission='cod.statement.read' AND scope='ORGANIZATION' AND facility_id IS NULL
                        """)){
                    p.setObject(1,target.membership());p.setObject(2,target.org());
                    assertEquals(1,p.executeUpdate());
                }
                try(var p=c.prepareStatement("""
                        WITH a AS (
                          INSERT INTO merchant.workspace_audit
                          VALUES(gen_random_uuid(),?,?,session_user,?,?,'FIN05-STATEMENT-SCOPE-TEST-1',clock_timestamp())
                          RETURNING *
                        )
                        INSERT INTO merchant.workspace_command_receipt
                        SELECT request_id,encode(sha256(convert_to(jsonb_build_array('TEST',operation,
                          organization_id,membership_id,'cod.statement.read',reason)::text,'UTF8')),'hex'),
                          organization_id,membership_id,operation,occurred_at FROM a
                        """)){
                    p.setObject(1,target.org());p.setObject(2,target.membership());
                    p.setString(3,grant?"GRANT":"REVOKE");p.setObject(4,UUID.randomUUID());
                    assertEquals(1,p.executeUpdate());
                }
                s.execute("SET CONSTRAINTS ALL IMMEDIATE");
                if(rollback)c.rollback(); else c.commit();
            } finally { c.rollback(); }
        }
    }

    private static long read(DataSource source, Subject target, UUID org, boolean expected) {
        return read(source,target,org,expected,null);
    }

    private static long read(DataSource source, Subject target, UUID org, boolean expected, UUID shipment) {
        var workspaces=new JdbcBusinessWorkspaces(source,true,"TEST");
        var access=new BusinessWorkspaces.Access(){
            public UUID accountId(){return target.account();}
            public void requireCurrent(){assertTrue(TransactionSynchronizationManager.isActualTransactionActive());}
            public boolean eligibleAccount(UUID account){return target.account().equals(account);}
        };
        return new TransactionTemplate(new DataSourceTransactionManager(source)).execute(status ->
            workspaces.inOrganization(access,org,scope -> {
                assertEquals(target.membership(),scope.context().membershipId());
                assertTrue(scope.permits("dashboard.read",null));
                assertEquals(expected,scope.permits(READ,null));
                assertEquals(expected,scope.context().permissions().contains(READ));
                assertFalse(scope.permits(READ,UUID.randomUUID()));
                assertFalse(scope.permits("cod.statement.write",null));
                if (shipment != null) {
                    var freight = new JdbcShipmentFreightReads(source);
                    Runnable authorized = () -> {
                        scope.requireCurrent();
                        assertEquals(target.org(),scope.context().organizationId());
                        assertTrue(scope.permits("shipment.finance.read",null));
                    };
                    assertEquals("UNPAID",freight.status(authorized,shipment));
                    var checks = new java.util.concurrent.atomic.AtomicInteger();
                    assertThrows(SecurityException.class, () -> freight.status(() -> {
                        authorized.run();
                        if (checks.incrementAndGet() == 2) throw new SecurityException();
                    },shipment));
                    assertEquals(2,checks.get());
                    var finance = new com.elogistic.backend.finance.internal.infrastructure.JdbcMerchantStatementReads(
                            source,"TEST",java.time.ZoneId.of("Asia/Ho_Chi_Minh"),
                            (o,a,r) -> fail("An uncollected booking has no payout"));
                    com.elogistic.backend.workflow.internal.web.MerchantStatementReadTests
                            .verifyBooking(scope,org,shipment,finance,expected);
                }
                return scope.context().authorityVersion();
            }));
    }

    static void verify(Database db, DataSource source, UUID shipment) throws Exception {
        var member = existingMember(db,shipment);
        verify(db,source,member,() -> read(source,member,member.org(),true,shipment));
        read(source,member,member.org(),false,shipment);
    }

    static void verifyWorkspace(Database db, DataSource source, UUID realm, UUID org, UUID account,
                                org.junit.jupiter.api.function.Executable granted) throws Exception {
        var next = Flyway.configure().configuration(db.flyway("98.6", realm).getConfiguration())
                .locations("classpath:db/migration", "classpath:merchant-statement-migration").load();
        String before = inventory(db);
        assertEquals(1, next.migrate().migrationsExecuted);
        next.validate();
        assertEquals(before, inventory(db));
        UUID membership;
        try (var c=db.runtimeConnection(); var p=c.prepareStatement("""
                SELECT initial_owner_membership_id FROM merchant.organization
                WHERE id=? AND state='ACTIVE' AND environment='TEST'
                """)) {
            p.setObject(1, org);
            try (var result=p.executeQuery()) {
                assertTrue(result.next());
                membership=result.getObject(1,UUID.class);
            }
        }
        verify(db, source, new Subject(org, membership, account), granted);
    }

    private static void verify(Database db, DataSource source, Subject member,
                               org.junit.jupiter.api.function.Executable granted) throws Exception {
        long initial=read(source,member,member.org(),false);
        change(db,member,true,true);
        assertEquals(initial,read(source,member,member.org(),false));
        try(var c=db.runtimeConnection();var s=c.createStatement()){
            c.setAutoCommit(false);
            try(var p=c.prepareStatement("""
                    INSERT INTO merchant.member_grant(id,membership_id,organization_id,permission,scope,facility_id)
                    VALUES(gen_random_uuid(),?,?,'cod.statement.read',?,?)
                    """)){
                for(boolean facility:List.of(true,false)){
                    p.setObject(1,member.membership());p.setObject(2,member.org());
                    p.setString(3,facility?"FACILITY":"ORGANIZATION");
                    p.setObject(4,facility?UUID.randomUUID():null);
                    var denial=assertThrows(SQLException.class,()->{
                        p.executeUpdate();
                        s.execute("SET CONSTRAINTS ALL IMMEDIATE");
                    });
                    assertEquals("23514",denial.getSQLState());
                    c.rollback();
                }
            }
        }
        change(db,member,true,false);
        try {
            assertEquals(initial+1,read(source,member,member.org(),true));
            assertDoesNotThrow(granted);
            assertThrows(BusinessWorkspaces.Failure.class,()->read(source,member,UUID.randomUUID(),true));
            change(db,member,false,true);
            assertEquals(initial+1,read(source,member,member.org(),true));
        } finally { change(db,member,false,false); }
        assertEquals(initial+2,read(source,member,member.org(),false));
    }
}

package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.SQLException;
import java.time.Instant;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcReturnRecipientMandates;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcReturnRecipientMandates.Scope;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static java.util.UUID.randomUUID;
import java.util.List;
import org.flywaydb.core.Flyway;
import static org.junit.jupiter.api.Assertions.*;

/** Only optional TEST locations. Never provision a recipient during migration. */
final class ReturnRecipientPostgresCases {
    static void storage(Database db) throws SQLException {
        var flyway=Flyway.configure().configuration(db.flyway("latest").getConfiguration())
                .locations("classpath:db/migration","classpath:failed-delivery-migration",
                        "classpath:return-action-migration","classpath:return-decision-migration",
                        "classpath:cancellation-migration","classpath:return-recipient-migration").load();
        flyway.migrate();
        assertEquals("95.22",flyway.info().current().getVersion().getVersion());
        flyway.validate();
        assertEquals(0,flyway.migrate().migrationsExecuted);
        try (var connection=db.runtimeConnection(); var s=connection.createStatement()) {
            try (var r=s.executeQuery("""
                    SELECT has_table_privilege(oid,'SELECT')
                      AND NOT has_table_privilege(oid,'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER,MAINTAIN,SELECT WITH GRANT OPTION')
                      AND NOT has_any_column_privilege(oid,'INSERT,UPDATE,REFERENCES,SELECT WITH GRANT OPTION')
                      AND NOT pg_has_role(relowner,'MEMBER')
                      AND relowner=(SELECT nspowner FROM pg_namespace WHERE nspname='merchant')
                      AND NOT EXISTS (SELECT FROM aclexplode(coalesce(relacl,acldefault('r',relowner))) acl
                        WHERE acl.grantee<>relowner AND (acl.grantee<>(current_user::regrole)::oid
                            OR acl.privilege_type<>'SELECT' OR acl.is_grantable))
                      AND NOT EXISTS (SELECT FROM merchant.return_recipient_mandate)
                    FROM pg_class WHERE oid='merchant.return_recipient_mandate'::regclass
                    """)) {
                assertTrue(r.next() && r.getBoolean(1),"runtime SELECT only, no appointments");
            }
            for (String sql : List.of("INSERT INTO merchant.return_recipient_mandate DEFAULT VALUES",
                    "UPDATE merchant.return_recipient_mandate SET valid_until=now()",
                    "DELETE FROM merchant.return_recipient_mandate","TRUNCATE merchant.return_recipient_mandate"))
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute(sql)).getSQLState());
        }
        missing(db);
    }

    private static void missing(Database db) throws SQLException {
        var data=new org.springframework.jdbc.datasource.DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
        var tx=new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(data));
        var reader=new JdbcReturnRecipientMandates(data,"TEST");
        var scope=new Scope(randomUUID(),randomUUID(),randomUUID(),randomUUID(),randomUUID(),randomUUID(),2);
        assertThrows(SecurityException.class,()->new JdbcReturnRecipientMandates(data,"LOCAL"));
        assertThrows(SecurityException.class,()->reader.requireCurrent(new Object(),scope));
        assertThrows(SecurityException.class,()->tx.execute(status->{
            reader.requireCurrent(TransactionSynchronizationManager.getResource(data),scope);
            return null;
        }));
        // Swallowing a denial must still abort on the transaction manager's commit path.
        for (boolean wrongResource : List.of(false,true)) {
            assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,()->
                    tx.executeWithoutResult(status->{
                        var bound=TransactionSynchronizationManager.getResource(data);
                        assertThrows(SecurityException.class,()->reader.requireCurrent(wrongResource ? new Object() : bound,scope));
                        assertTrue(status.isRollbackOnly());
                    }));
        }
        try (var owner=db.migrationConnection();var runtime=db.runtimeConnection()) {
            runtime.setAutoCommit(false);
            assertThrows(SecurityException.class,()->ReturnRecipientFixture.issue(runtime,scope,Instant.now().plusSeconds(90)));
            runtime.rollback();
            owner.setAutoCommit(false);
            try (var s=owner.createStatement()) { s.execute("SET LOCAL ROLE "+db.owner()); }
            // An appointment without its own approved Business decision must fail even for the fixture owner.
            assertThrows(SecurityException.class,()->ReturnRecipientFixture.issue(owner,scope,Instant.now().plusSeconds(90)));
            assertThrows(SecurityException.class,()->ReturnRecipientFixture.revoke(owner,randomUUID()));
            // A missing row cannot establish a mandate. Exercise the real lock in both
            // orders without inventing an approval, appointment or receipt.
            var jdbc=new org.springframework.jdbc.core.JdbcTemplate(data);
            var blocked=assertThrows(org.springframework.dao.DataAccessException.class,()->tx.execute(status->{
                jdbc.execute("SET LOCAL lock_timeout='350ms'");
                reader.requireCurrent(TransactionSynchronizationManager.getResource(data),scope);
                return null;
            }));
            assertEquals("55P03",assertInstanceOf(SQLException.class,blocked.getMostSpecificCause()).getSQLState());
            owner.rollback();

            try (var s=owner.createStatement()) {
                s.execute("SET LOCAL ROLE "+db.owner());
                s.execute("SET LOCAL lock_timeout='350ms'");
            }
            tx.executeWithoutResult(status->{
                var resource=TransactionSynchronizationManager.getResource(data);
                assertThrows(SecurityException.class,()->reader.requireCurrent(resource,scope));
                assertTrue(status.isRollbackOnly(),"catching a denied handover must not permit the transaction to commit");
                // The reader's transaction still owns the Merchant lock until rollback.
                var conflict=assertThrows(SQLException.class,()->ReturnRecipientFixture.revoke(owner,randomUUID()));
                assertEquals("55P03",conflict.getSQLState());
                status.setRollbackOnly();
            });
            owner.rollback();
            try (var s=owner.createStatement()) {
                s.execute("SET LOCAL ROLE "+db.owner());
                s.execute("SET LOCAL lock_timeout='350ms'");
            }
            assertThrows(SecurityException.class,()->ReturnRecipientFixture.revoke(owner,randomUUID()));
            owner.rollback();
        }
    }
}

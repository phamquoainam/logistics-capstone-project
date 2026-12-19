package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentitySessionCommands;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** V95.14 only. Supply two dedicated fixture-owner connections and a live synthetic OPS login. */
final class ReturnDecisionPostgresCases {
    private static final String CHECK = "SELECT identity.require_current_return_decider(?,?,?,?,?,?)";
    private static final String INSERT = """
            INSERT INTO identity.return_decision_assignment
                (id,version,realm_id,actor_id,action_id,action_revision,permission,valid_from,valid_until)
            VALUES (?,1,?,?,?,1,'ORDER_RETURN_DECIDE',clock_timestamp()-interval '1 minute',
                    clock_timestamp()+interval '2 minutes')
            """;

    static void verify(JdbcTemplate runtime, Connection owner, Connection other, UUID realm,
                       IdentitySessionCommands.AccessGrant access) throws SQLException {
        assertTrue(owner.getAutoCommit() && other.getAutoCommit());
        var first = new JdbcTemplate(new SingleConnectionDataSource(owner, true));
        var second = new JdbcTemplate(new SingleConnectionDataSource(other, true));
        var actor = access.accountId();
        var session = access.sessionId();
        var id = UUID.randomUUID();
        var action = UUID.randomUUID();
        Object[] args = {actor, session, access.authVersion(), "TEST", action, 1L};
        assertFalse(runtime.queryForObject("""
                SELECT has_function_privilege(current_user,
                  'identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
                  OR has_table_privilege(current_user,'identity.return_decision_assignment','SELECT,INSERT,UPDATE,DELETE')
                """, Boolean.class));
        assertThrows(DataAccessException.class, () -> runtime.queryForObject(CHECK, Boolean.class, args));
        assertFalse(first.queryForObject(CHECK, Boolean.class, args));
        first.update(INSERT, id, realm, actor, action);
        try {
            assertThrows(DataAccessException.class, () -> first.update(INSERT, UUID.randomUUID(), realm, actor, action));
            Object[] wrong = {UUID.randomUUID(), UUID.randomUUID(), access.authVersion()+1, "LOCAL", UUID.randomUUID(), 2L};
            for (int i = 0; i < wrong.length; i++) {
                var changed = args.clone();
                changed[i] = wrong[i];
                assertFalse(first.queryForObject(CHECK, Boolean.class, changed));
            }
            owner.setAutoCommit(false);
            try {
                assertTrue(first.queryForObject(CHECK, Boolean.class, args));
                locked(second, "SELECT id FROM identity.return_decision_assignment WHERE id=? FOR UPDATE NOWAIT", id);
                locked(second, "SELECT id FROM identity.auth_session WHERE id=? FOR UPDATE NOWAIT", session);
                first.update("""
                        UPDATE identity.return_decision_assignment
                           SET valid_until=clock_timestamp(), version=version+1 WHERE id=?
                        """, id);
                assertFalse(first.queryForObject(CHECK, Boolean.class, args));
            } finally {
                owner.rollback();
                owner.setAutoCommit(true);
            }
            assertTrue(first.queryForObject(CHECK, Boolean.class, args));
        } finally {
            assertEquals(1, second.update("""
                    UPDATE identity.return_decision_assignment
                       SET revoked_at=clock_timestamp(), version=version+1 WHERE id=? AND revoked_at IS NULL
                    """, id));
        }
        assertFalse(first.queryForObject(CHECK, Boolean.class, args));
    }

    private static void locked(JdbcTemplate competing, String sql, UUID id) {
        var failure = assertThrows(DataAccessException.class, () -> competing.queryForObject(sql, UUID.class, id));
        assertEquals("55P03", assertInstanceOf(SQLException.class, failure.getMostSpecificCause()).getSQLState());
    }
}

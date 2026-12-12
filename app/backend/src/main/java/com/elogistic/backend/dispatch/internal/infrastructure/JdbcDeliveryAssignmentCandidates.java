package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DeliveryAssignmentCandidates;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.dispatch.api.DeliveryAssignments.Code.*;

/** Existing native prefix, one owning read EXECUTE, no directory impersonation. */
public final class JdbcDeliveryAssignmentCandidates implements DeliveryAssignmentCandidates {
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final BooleanSupplier enabled;
    private record Physical(ConnectionHolder holder, Connection connection, Thread thread) {}
    public JdbcDeliveryAssignmentCandidates(DataSource source, String environment, BooleanSupplier enabled) {
        this.source=Objects.requireNonNull(source);this.environment=environment;this.enabled=Objects.requireNonNull(enabled);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
    }
    private static DeliveryAssignments.Failure fail(DeliveryAssignments.Code code) { return new DeliveryAssignments.Failure(code); }
    private Physical physical() {
        if (!enabled.getAsBoolean() || !Set.of("LOCAL","TEST").contains(Objects.toString(environment,""))
            || !TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.isSynchronizationActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)) throw fail(ASSIGNMENT_UNAVAILABLE);
        try {
            var connection=holder.getConnection();
            if (connection.getAutoCommit() || connection.isReadOnly() || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED) throw fail(ASSIGNMENT_UNAVAILABLE);
            return new Physical(holder,connection,Thread.currentThread());
        } catch (SQLException failure) { throw fail(ASSIGNMENT_UNAVAILABLE); }
    }
    private void same(Physical captured) {
        var actual=physical();
        if (actual.holder()!=captured.holder() || actual.connection()!=captured.connection() || actual.thread()!=captured.thread()) throw fail(AUTHORITY_REQUIRED);
    }
    private Page query(UUID actor,UUID session,long security,UUID site,UUID after,int limit) {
        try {
            String value=jdbc.queryForObject("SELECT dispatch.delivery_assignment_candidates(?,?,?,?,?,?,?)::text",String.class,actor,session,security,environment,site,after,limit);
            return decodeCandidatesPage(value,after,limit);
        } catch (DataAccessException failure) {
            String message=Objects.toString(failure.getMostSpecificCause().getMessage(),"");
            throw fail(message.contains("AUTHORITY_REQUIRED")?AUTHORITY_REQUIRED:message.contains("VALIDATION_FAILED")?VALIDATION_FAILED:ASSIGNMENT_UNAVAILABLE);
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException failure) { throw fail(ASSIGNMENT_UNAVAILABLE); }
    }
    static Page decodeCandidatesPage(String value,UUID after,int limit) {
        try {
            Page page=Objects.requireNonNull(JSON.readValue(Objects.requireNonNull(value),Page.class));
            if (page.items().size()>limit || page.nextAfter()!=null && page.items().size()!=limit
                || after!=null && page.items().stream().anyMatch(c->c.accountId().toString().compareTo(after.toString())<=0)) throw fail(ASSIGNMENT_UNAVAILABLE);
            return page;
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException | NullPointerException failure) { throw fail(ASSIGNMENT_UNAVAILABLE); }
    }
    @Override public Page list(DeliveryAssignments.OpsAccess access,UUID site,UUID after,int limit) {
        if (access==null || site==null || site.equals(new UUID(0,0)) || after!=null && after.equals(new UUID(0,0)) || limit<1 || limit>50) throw fail(VALIDATION_FAILED);
        var captured=physical();access.requireCurrent(captured.holder());
        UUID actor=access.accountId(),session=access.sessionId();long security=access.securityVersion();
        Page page=query(actor,session,security,site,after,limit);
        same(captured);access.requireCurrent(captured.holder());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly) {
                // Identity privately verifies its captured native admission. Its public
                // callback has ended here: never invoke an escaped Context at commit.
                same(captured);
                if (!page.equals(query(actor,session,security,site,after,limit))) throw fail(AUTHORITY_REQUIRED);
                same(captured);
            }
        });
        return page;
    }
}

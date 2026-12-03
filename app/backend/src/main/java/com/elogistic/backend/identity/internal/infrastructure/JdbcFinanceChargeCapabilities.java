package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.internal.application.port.FinanceChargeCapabilities;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.identity.api.StaffAdministration.Code.*;

/** Dedicated Finance grants join the existing, owner-issued SYSTEM workforce callback. */
public final class JdbcFinanceChargeCapabilities implements FinanceChargeCapabilities {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final DataSource source;
    private final StaffAdministration authority;
    private final JdbcTemplate jdbc;

    public JdbcFinanceChargeCapabilities(DataSource source, StaffAdministration authority) {
        this.source = Objects.requireNonNull(source);
        this.authority = Objects.requireNonNull(authority);
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(3);
    }

    @Override public Receipt grant(StaffAdministration.Context context, UUID key, Grant command) {
        target(context, command == null ? null : command.accountId());
        return mutate(context, key, command, Operation.GRANT);
    }
    @Override public Receipt revoke(StaffAdministration.Context context, UUID key, Revoke command) {
        target(context, command == null ? null : command.accountId());
        return mutate(context, key, command, Operation.REVOKE);
    }
    private Receipt mutate(StaffAdministration.Context context, UUID key, Object command, Operation operation) {
        current(context);
        if (command == null) throw new StaffAdministration.Failure(VALIDATION_FAILED);
        var input = (tools.jackson.databind.node.ObjectNode) JSON.readTree(JSON.writeValueAsString(command));
        input.put("operation", operation.name());
        return JSON.treeToValue(change(context, key, input), Receipt.class);
    }
    @Override public Page list(StaffAdministration.Context context, UUID target) {
        target(context, target);
        return JSON.treeToValue(read(context, target, null), Page.class);
    }
    @Override public Receipt receipt(StaffAdministration.Context context, UUID target, UUID key) {
        target(context, target);
        return JSON.treeToValue(read(context, target, key), Receipt.class);
    }

    JsonNode change(StaffAdministration.Context context, UUID key, JsonNode input) {
        current(context);
        try {
            String result = jdbc.queryForObject("SELECT identity.change_finance_charge_capability(?,?,?,?,?,?,?::jsonb)::text",
                String.class, context.actorId(), context.sessionId(), context.securityVersion(), context.realmId(),
                context.environment(), key, JSON.writeValueAsString(input));
            current(context); return JSON.readTree(result);
        } catch (DataAccessException failure) { throw translate(failure); }
    }

    JsonNode read(StaffAdministration.Context context, UUID target, UUID key) {
        current(context);
        try {
            String result = jdbc.queryForObject("SELECT identity.read_finance_charge_capabilities(?,?,?,?,?,?,?,?)::text",
                String.class, context.actorId(), context.sessionId(), context.securityVersion(), context.realmId(),
                context.environment(), context.requestId(), target, key);
            current(context); return JSON.readTree(result);
        } catch (DataAccessException failure) { throw translate(failure); }
    }

    private void current(StaffAdministration.Context context) {
        authority.requireCurrent(context, TransactionSynchronizationManager.getResource(source));
    }
    private void target(StaffAdministration.Context context, UUID target) {
        current(context);
        if (target == null || !target.equals(context.targetId())) throw new StaffAdministration.Failure(RESOURCE_NOT_FOUND);
    }

    private static StaffAdministration.Failure translate(DataAccessException failure) {
        String message = Objects.toString(failure.getMostSpecificCause().getMessage(), "");
        var code = message.contains("AUTHORITY_REQUIRED") ? AUTHORITY_REQUIRED
            : message.contains("IDEMPOTENCY_CONFLICT") ? IDEMPOTENCY_CONFLICT
            : message.contains("PRECONDITION_STALE") ? PRECONDITION_STALE
            : message.contains("RESOURCE_NOT_FOUND") ? RESOURCE_NOT_FOUND
            : message.contains("INVALID_ACCOUNT_STATE") ? INVALID_ACCOUNT_STATE
            : message.contains("VALIDATION_FAILED") || message.contains("FINANCE_SCOPE_REQUIRED") ? VALIDATION_FAILED
            : SERVICE_UNAVAILABLE;
        return new StaffAdministration.Failure(code);
    }
}

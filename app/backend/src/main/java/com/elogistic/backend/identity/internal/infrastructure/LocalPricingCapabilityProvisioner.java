package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Permission;
import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Scope;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Controlled offline issuer for an owned LOCAL/TEST target. Never a runtime bean or HTTP input. */
public final class LocalPricingCapabilityProvisioner {
    public enum Profile { R25, R28, R29 }
    public record Grant(UUID operationId, UUID accountId, Profile profile, Permission permission,
                        Scope scope, Instant from, Instant until, String reason) {
        @Override public String toString() { return "PricingCapabilityGrant[redacted]"; }
    }
    public record Revoke(UUID operationId, UUID capabilityId, long expectedVersion, String reason) {
        @Override public String toString() { return "PricingCapabilityRevoke[redacted]"; }
    }
    public record Receipt(UUID capabilityId, long version, boolean replayed) {}
    private final DataSource operator;
    public LocalPricingCapabilityProvisioner(DataSource operator) { this.operator = Objects.requireNonNull(operator); }

    public Receipt grant(Grant command) {
        Objects.requireNonNull(command); Objects.requireNonNull(command.scope()); Objects.requireNonNull(command.profile());
        Objects.requireNonNull(command.permission()); Objects.requireNonNull(command.from()); Objects.requireNonNull(command.until());
        return execute(connection -> {
            try (var statement = connection.prepareStatement("SELECT * FROM identity.issue_local_pricing_capability(?,?,?,?,?,?,?,?,?,?,?)")) {
                statement.setObject(1, command.operationId()); statement.setObject(2, command.accountId());
                statement.setString(3, command.profile().name()); statement.setString(4, command.permission().name());
                statement.setString(5, command.scope().serviceCode()); statement.setString(6, command.scope().datasetVersion());
                statement.setString(7, command.scope().originCode()); statement.setString(8, command.scope().destinationCode());
                statement.setTimestamp(9, Timestamp.from(command.from())); statement.setTimestamp(10, Timestamp.from(command.until()));
                statement.setString(11, command.reason()); return receipt(statement);
            }
        });
    }
    public Receipt revoke(Revoke command) {
        Objects.requireNonNull(command);
        return execute(connection -> {
            try (var statement = connection.prepareStatement("SELECT * FROM identity.revoke_local_pricing_capability(?,?,?,?)")) {
                statement.setObject(1, command.operationId()); statement.setObject(2, command.capabilityId());
                statement.setLong(3, command.expectedVersion()); statement.setString(4, command.reason()); return receipt(statement);
            }
        });
    }
    private static Receipt receipt(java.sql.PreparedStatement statement) throws java.sql.SQLException {
        try (var row = statement.executeQuery()) {
            if (!row.next()) throw rejected();
            var receipt = new Receipt(row.getObject("capability_id", UUID.class), row.getLong("version"), row.getBoolean("replayed"));
            if (row.next()) throw rejected(); return receipt;
        }
    }
    @FunctionalInterface private interface Work { Receipt apply(Connection connection) throws java.sql.SQLException; }
    private Receipt execute(Work work) {
        if (TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.getResourceMap().isEmpty()) throw rejected();
        try (var connection = operator.getConnection()) {
            if (!connection.getAutoCommit()) throw rejected(); connection.setAutoCommit(false);
            try { var receipt = work.apply(connection); connection.commit(); return receipt; }
            catch (java.sql.SQLException | RuntimeException failure) { connection.rollback(); throw rejected(); }
        } catch (java.sql.SQLException failure) { throw rejected(); }
    }
    private static IllegalStateException rejected() { return new IllegalStateException("PRICING_ISSUER_COMMAND_REJECTED"); }
}

package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.merchant.api.PickupCalendar;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import static com.elogistic.backend.merchant.api.CoverageAdministration.Code.*;

@Component
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.pickup-calendar-enabled", havingValue = "true")
public final class JdbcPickupCalendar implements PickupCalendar {
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final AdminAdmission reads;
    private final AdminCommandAdmission commands;
    private final Environment env;

    public JdbcPickupCalendar(DataSource source, AdminAdmission reads, AdminCommandAdmission commands, Environment env) {
        this.source = source;
        this.jdbc = new JdbcTemplate(source);
        this.reads = reads;
        this.commands = commands;
        this.env = env;
    }

    private void ready(String environment) {
        if (!"TEST".equals(environment) || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
            || !"TEST".equals(env.getProperty("identity.admin-dashboard.environment"))
            || !"SANDBOX".equals(env.getProperty("customer.rollout"))
            || !"true".equals(env.getProperty("shipping.pilot.pickup-calendar-enabled"))
            || !"true".equals(env.getProperty("dispatch.network-write.enabled"))
            || !"true".equals(env.getProperty("merchant.network-coverage-write.enabled")))
            throw new CoverageAdministration.Failure(SERVICE_UNAVAILABLE);
    }

    private void current(AdminReadContext actor) {
        reads.requireCurrent(actor);
        actor.require(AdminReadContext.ENTRY);
        actor.require(AdminReadContext.NETWORK);
        ready(actor.environment());
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !TransactionSynchronizationManager.hasResource(source)
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),
                Connection.TRANSACTION_REPEATABLE_READ)) throw new CoverageAdministration.Failure(AUTHORITY_REQUIRED);
    }

    private void current(AdminCommandContext actor) {
        commands.requireNetworkCurrent(actor, TransactionSynchronizationManager.getResource(source));
        ready(actor.environment());
    }

    @Override
    public Day read(AdminReadContext actor, UUID stationId, LocalDate date) {
        current(actor);
        var day = query(Day.class, "SELECT merchant.read_pickup_calendar(?,?,?,?,?,?,?)", actor.accountId(),
            actor.sessionId(), actor.authVersion(), actor.realmId(), actor.environment(), stationId, date);
        current(actor);
        if (!stationId.equals(day.stationId()) || day.stationVersion() < 1 || !date.equals(day.date())
            || day.closureVersion() < 0 || day.closed() && day.closureVersion() == 0
            || !ZoneId.getAvailableZoneIds().contains(day.zoneId())) throw new CoverageAdministration.Failure(SERVICE_UNAVAILABLE);
        var ids = new HashSet<UUID>();
        for (Slot slot : day.slots()) {
            if (slot.id() == null || !ids.add(slot.id()) || slot.version() < 1 || slot.datasetVersion() == null
                || slot.areaCode() == null || slot.serviceCode() == null || slot.startsAt() == null || slot.endsAt() == null
                || !slot.startsAt().isBefore(slot.endsAt()) || slot.capacity() < 1 || slot.booked() < 0
                || !slot.startsAt().atZone(ZoneId.of(day.zoneId())).toLocalDate().equals(date))
                throw new CoverageAdministration.Failure(SERVICE_UNAVAILABLE);
        }
        return day;
    }

    @Override
    public Receipt write(AdminCommandContext actor, UUID stationId, UUID key, Change change) {
        current(actor);
        if (change == null || key == null || stationId == null || change.stationVersion() < 1
            || change.expectedVersion() < 0 || change.date() == null || change.reason() == null || change.reason().isBlank())
            throw new CoverageAdministration.Failure(VALIDATION_FAILED);
        ObjectNode body = JSON.valueToTree(change);
        body.put("operation", change instanceof Window ? "SLOT" : "CLOSURE");
        var receipt = query(Receipt.class, "SELECT merchant.write_pickup_calendar(?,?,?,?,?,?,?,?::jsonb)",
            actor.accountId(), actor.sessionId(), actor.authVersion(), actor.realmId(), actor.environment(),
            key, stationId, JSON.writeValueAsString(body));
        current(actor);
        if (!key.equals(receipt.operationId()) || receipt.targetId() == null
            || receipt.committedVersion() != change.expectedVersion() + 1
            || change instanceof Window window && window.slotId() != null && !window.slotId().equals(receipt.targetId()))
            throw new CoverageAdministration.Failure(SERVICE_UNAVAILABLE);
        return receipt;
    }

    private <T> T query(Class<T> type, String sql, Object... values) {
        try {
            String raw = jdbc.queryForObject(sql, String.class, values);
            if (raw == null) throw new CoverageAdministration.Failure(RESOURCE_NOT_FOUND);
            if (raw.length() > 1048576) throw new CoverageAdministration.Failure(SERVICE_UNAVAILABLE);
            return JSON.readValue(raw, type);
        } catch (DataAccessException rejected) {
            throw JdbcCoverageAdministration.classify(rejected);
        } catch (CoverageAdministration.Failure known) {
            throw known;
        } catch (RuntimeException malformed) {
            throw new CoverageAdministration.Failure(SERVICE_UNAVAILABLE);
        }
    }
}

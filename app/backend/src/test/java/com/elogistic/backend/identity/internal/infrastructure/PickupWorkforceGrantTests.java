package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.internal.application.port.CustomerAccessVerifier;
import com.elogistic.backend.identity.internal.application.port.CustomerRequestAdmission;
import com.elogistic.backend.identity.api.WorkforceCommands;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Boundary tests only. A database owner denial is never a successful grant. */
class PickupWorkforceGrantTests {
    private final DataSource source = mock(DataSource.class);
    private final StaffAdministration authority = mock(StaffAdministration.class);
    private final StaffAdministration.Context context = mock(StaffAdministration.Context.class);
    private final WorkforceSiteAssignments.Access access = mock(WorkforceSiteAssignments.Access.class);
    private final InvitationProtection protection = mock(InvitationProtection.class);
    private final UUID account = randomUUID(), site = randomUUID(), key = randomUUID();
    private final Instant start = Instant.parse("2026-12-16T00:00:00Z"), end = start.plusSeconds(60);
    private static final List<String> PICKUP = List.of("PICKUP_RECEIVING_READ", "PICKUP_RECEIVING_CONFIRM");

    @Test void pickupTargetCannotBeReadWithAConstructedOpsContext() {
        var verifier = mock(CustomerAccessVerifier.class);
        var requests = mock(CustomerRequestAdmission.class);
        var actor = new OperationalStaffAdmission.Subject(randomUUID(), "Ops", 1);
        var invented = new OperationalStaffAdmission.Context(key, randomUUID(), actor);
        for (var enabled : List.of(false, true)) {
            var admission = new JdbcOperationalStaffAdmission(source, verifier, requests, java.time.Clock.systemUTC(), () -> enabled);
            var denial = assertThrows(IdentityCommandFailure.class,
                    () -> admission.requirePickupCourier(invented, new Object(), account));
            assertEquals("SESSION_INVALID", denial.code().name());
            var nameDenied = assertThrows(IdentityCommandFailure.class,
                    () -> admission.pickupCourierDisplayName(invented, new Object(), account));
            assertEquals("SESSION_INVALID", nameDenied.code().name());
        }
        verifyNoInteractions(source, verifier, requests);
    }

    private WorkforceCommands.ScopeMutation intent(String permission) {
        return new WorkforceCommands.ScopeMutation(account, 1, "GRANT_SITE", site, null, permission,
                start, end, "Finite Station grant");
    }

    private void rejectIdentity(JdbcWorkforceCommands commands, String permission) {
        var error = assertThrows(StaffAdministration.Failure.class,
                () -> commands.prepareScope(context, key, intent(permission)));
        assertEquals(StaffAdministration.Code.VALIDATION_FAILED, error.code());
    }

    @Test void pickupGrantIsOffByDefaultAndIndependentFromFinance() {
        when(context.environment()).thenReturn("TEST");
        for (var permission : PICKUP) {
            rejectIdentity(new JdbcWorkforceCommands(source, authority, protection), permission);
            rejectIdentity(new JdbcWorkforceCommands(source, authority, protection, () -> true), permission);
        }
        var candidate = new JdbcWorkforceCommands(source, authority, protection, () -> false, true);
        rejectIdentity(candidate, "PICKUP_RECEIVE");
        when(context.environment()).thenReturn("PRODUCTION");
        for (var permission : PICKUP) rejectIdentity(candidate, permission);
        verifyNoInteractions(source);
    }

    private ConnectionHolder bind() {
        var actor = randomUUID();
        var realm = randomUUID();
        when(context.actorId()).thenReturn(actor);
        when(context.sessionId()).thenReturn(randomUUID());
        when(context.securityVersion()).thenReturn(1L);
        when(context.realmId()).thenReturn(realm);
        when(access.actorId()).thenReturn(actor);
        when(access.realmId()).thenReturn(realm);
        when(access.operationId()).thenReturn(key);
        when(access.accountId()).thenReturn(account);
        when(access.assignmentId()).thenReturn(randomUUID());
        var holder = new ConnectionHolder(mock(Connection.class));
        TransactionSynchronizationManager.bindResource(source, holder);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        return holder;
    }

    private void clear() {
        TransactionSynchronizationManager.unbindResource(source);
        TransactionSynchronizationManager.clear();
    }

    @Test void dispatchRejectsDisabledCourierForeignEnvironmentAndUnboundedPickupGrant() {
        var holder = bind();
        try {
            var candidate = new JdbcWorkforceSiteAssignments(source, true);
            var defaults = new JdbcWorkforceSiteAssignments(source);
            for (var permission : PICKUP) {
                var input = new WorkforceSiteAssignments.GrantInput(site, permission, start, end);
                when(access.purpose()).thenReturn("OPERATIONS");
                when(access.environment()).thenReturn("LOCAL");
                rejectSite(defaults, input);
                rejectSite(candidate, new WorkforceSiteAssignments.GrantInput(site, permission, start, null));
                rejectSite(candidate, new WorkforceSiteAssignments.GrantInput(site, permission, start, start));
                when(access.environment()).thenReturn("PRODUCTION");
                rejectSite(candidate, input);
                when(access.environment()).thenReturn("TEST");
                when(access.purpose()).thenReturn("COURIER");
                rejectSite(candidate, input);
            }
            verify(access, times(10)).requireCurrent(holder);
            verifyNoInteractions(holder.getConnection());
        } finally { clear(); }
    }

    private void rejectSite(JdbcWorkforceSiteAssignments adapter, WorkforceSiteAssignments.GrantInput input) {
        var failure = assertThrows(WorkforceSiteAssignments.Failure.class, () -> adapter.grant(access, input));
        assertEquals(WorkforceSiteAssignments.Code.VALIDATION_FAILED, failure.code());
    }

    @Test void collectionGrantsSeparateOperationsFromCourierAndRemainOffByDefault() throws SQLException {
        var holder = bind();
        try {
            var commands = new JdbcWorkforceCommands(source, authority, protection, () -> false, false, true);
            var receiving = new JdbcWorkforceCommands(source, authority, protection, () -> false, true);
            var dispatch = new JdbcWorkforceSiteAssignments(source, false, true);
            var receivingOnly = new JdbcWorkforceSiteAssignments(source, true);
            var statement = mock(PreparedStatement.class);
            when(holder.getConnection().prepareStatement(contains("dispatch.grant_workforce_site"))).thenReturn(statement);
            when(statement.executeQuery()).thenThrow(new SQLException("AUTHORITY_REQUIRED", "42501"));
            for (var code : List.of("PICKUP_ASSIGNMENT_READ", "PICKUP_ASSIGNMENT_WRITE", "PICKUP_TASK_READ", "PICKUP_CONFIRM")) {
                boolean ops = code.startsWith("PICKUP_ASSIGNMENT_");
                var input = new WorkforceSiteAssignments.GrantInput(site, code, start, end);
                when(context.environment()).thenReturn("LOCAL");
                rejectIdentity(receiving, code);
                when(context.environment()).thenReturn("PRODUCTION");
                rejectIdentity(commands, code);
                when(access.environment()).thenReturn("TEST");
                when(access.purpose()).thenReturn(ops ? "COURIER" : "OPERATIONS");
                rejectSite(dispatch, input);
                when(access.purpose()).thenReturn(ops ? "OPERATIONS" : "COURIER");
                rejectSite(receivingOnly, input);
                rejectSite(dispatch, new WorkforceSiteAssignments.GrantInput(site, code, start, null));
                var failure = assertThrows(WorkforceSiteAssignments.Failure.class, () -> dispatch.grant(access, input));
                assertEquals(WorkforceSiteAssignments.Code.AUTHORITY_REQUIRED, failure.code());
            }
            verify(statement, times(4)).executeQuery();
        } finally { clear(); }
    }

    @Test void pickupReplayMustStillBelongToAnOperationsProfile() throws SQLException {
        for (var permission : PICKUP) checkReplay(permission, "OPERATIONS");
    }

    @Test void collectionReplayRequiresTheOriginalPurposeOnAllFourPermissions() throws SQLException {
        for (var permission : List.of("PICKUP_ASSIGNMENT_READ", "PICKUP_ASSIGNMENT_WRITE"))
            checkReplay(permission, "OPERATIONS");
        for (var permission : List.of("PICKUP_TASK_READ", "PICKUP_CONFIRM"))
            checkReplay(permission, "COURIER");
    }

    @Test void codGrantsAreIndependentOfFinanceAndPickupAndNeedCourierOnReplay() throws SQLException {
        var defaults = new JdbcWorkforceCommands(source, authority, protection, () -> true, true, true);
        var cod = new JdbcWorkforceCommands(source, authority, protection, () -> false, false, false, true);
        for (var permission : List.of("COD_COLLECTION_READ", "COD_COLLECTION_CONFIRM")) {
            when(context.environment()).thenReturn("TEST");
            rejectIdentity(defaults, permission);
            when(context.environment()).thenReturn("PRODUCTION");
            rejectIdentity(cod, permission);
            checkReplay(permission, "COURIER", cod);
        }
    }

    @Test void dispatchDeniesUnboundedCodAndWrongPurposeBeforeGrantOrReplayReads() {
        var holder = bind();
        try {
            var disabled = new JdbcWorkforceSiteAssignments(source, true, true);
            var enabled = new JdbcWorkforceSiteAssignments(source, false, false, true);
            for (var permission : List.of("COD_COLLECTION_READ", "COD_COLLECTION_CONFIRM")) {
                var valid = new WorkforceSiteAssignments.GrantInput(site, permission, start, end);
                when(access.environment()).thenReturn("TEST");
                when(access.purpose()).thenReturn("COURIER");
                rejectCod(disabled, valid);
                rejectCod(enabled, new WorkforceSiteAssignments.GrantInput(site, permission, start, null));
                rejectCod(enabled, new WorkforceSiteAssignments.GrantInput(site, permission, start, start));
                rejectCod(enabled, new WorkforceSiteAssignments.GrantInput(site, permission, start, Instant.MAX));
                when(access.environment()).thenReturn("PRODUCTION");
                rejectCod(enabled, valid);
                when(access.environment()).thenReturn("LOCAL");
                when(access.purpose()).thenReturn("OPERATIONS");
                rejectCod(enabled, valid);
            }
            verifyNoInteractions(holder.getConnection());
        } finally { clear(); }
    }

    @Test void failureGrantsAreCourierOnlyAndIndependentOfCodAndPickup() throws SQLException {
        String permission = "DELIVERY_FAILURE_CONFIRM";
        var defaults = new JdbcWorkforceCommands(source, authority, protection, () -> true, true, true, true);
        var failure = JdbcWorkforceCommands.forDeliveryFailure(source, authority, protection);
        when(context.environment()).thenReturn("TEST");
        rejectIdentity(defaults, permission);
        rejectIdentity(failure, "COD_COLLECTION_CONFIRM");
        when(context.environment()).thenReturn("PRODUCTION");
        rejectIdentity(failure, permission);
        checkReplay(permission, "COURIER", failure);

        var holder = bind();
        try {
            var enabled = JdbcWorkforceSiteAssignments.forDeliveryFailure(source);
            var disabled = new JdbcWorkforceSiteAssignments(source, true, true, true);
            var valid = new WorkforceSiteAssignments.GrantInput(site, permission, start, end);
            when(access.environment()).thenReturn("TEST");
            when(access.purpose()).thenReturn("COURIER");
            rejectStation(disabled, valid);
            rejectStation(enabled, new WorkforceSiteAssignments.GrantInput(site, permission, start, Instant.MAX));
            rejectStation(enabled, new WorkforceSiteAssignments.GrantInput(site, permission, start, start));
            rejectStation(enabled, new WorkforceSiteAssignments.GrantInput(site, "COD_COLLECTION_READ", start, end));
            assertThrows(WorkforceSiteAssignments.Failure.class, () -> enabled.verifyCodReplay(access, valid));
            when(access.purpose()).thenReturn("OPERATIONS");
            rejectStation(enabled, valid);
            when(access.purpose()).thenReturn("COURIER");
            when(access.environment()).thenReturn("PRODUCTION");
            rejectStation(enabled, valid);
            verifyNoInteractions(holder.getConnection());
        } finally { clear(); }
    }

    private void rejectStation(JdbcWorkforceSiteAssignments adapter, WorkforceSiteAssignments.GrantInput input) {
        rejectSite(adapter, input);
        var failure = assertThrows(WorkforceSiteAssignments.Failure.class, () -> adapter.verifyStationReplay(access, input));
        assertEquals(WorkforceSiteAssignments.Code.VALIDATION_FAILED, failure.code());
    }

    @Test void handbackIsTestOnlyAndRechecksPurposeOnReplay() throws SQLException {
        var enabled=JdbcWorkforceCommands.forHandback(source,authority,protection);
        var legacy=new JdbcWorkforceCommands(source,authority,protection,()->true,true,true,true);
        for (var p : List.of("STATION_HANDBACK_READ","STATION_HANDBACK_CONFIRM","DELIVERY_HANDBACK_CONFIRM")) {
            when(context.environment()).thenReturn("TEST");
            rejectIdentity(legacy,p);
            rejectIdentity(JdbcWorkforceCommands.forDeliveryFailure(source,authority,protection),p);
            when(context.environment()).thenReturn("LOCAL");
            rejectIdentity(enabled,p);
            checkReplay(p,p.startsWith("STATION_") ? "OPERATIONS" : "COURIER",enabled);
        }
    }

    @Test void remittanceIsIsolatedByStationEnvironmentAndPurposeOnGrantAndReplay() throws SQLException {
        var enabled = JdbcWorkforceCommands.forRemittance(source, authority, protection);
        var legacy = new JdbcWorkforceCommands(source, authority, protection, () -> true, true, true, true);
        var station = JdbcWorkforceSiteAssignments.forRemittance(source);
        for (var permission : List.of("COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT",
                "COD_CASHIER_READ", "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE")) {
            String purpose = permission.startsWith("COD_CASHIER_") ? "FINANCE" : "COURIER";
            when(context.environment()).thenReturn("TEST");
            rejectIdentity(legacy, permission);
            rejectIdentity(JdbcWorkforceCommands.forHandback(source, authority, protection), permission);
            when(context.environment()).thenReturn("LOCAL");
            rejectIdentity(enabled, permission);
            checkReplay(permission, purpose, enabled);
            var holder = bind();
            try {
                var input = new WorkforceSiteAssignments.GrantInput(site, permission, start, end);
                when(access.environment()).thenReturn("TEST");
                when(access.purpose()).thenReturn("OPERATIONS");
                rejectStation(station, input);
                when(access.purpose()).thenReturn(purpose);
                rejectStation(station, new WorkforceSiteAssignments.GrantInput(site, permission, start, Instant.MAX));
                when(access.environment()).thenReturn("LOCAL");
                rejectStation(station, input);
                verifyNoInteractions(holder.getConnection());
            } finally { clear(); }
        }
    }

    @Test void codReplayRechecksTheStationAtCommitWithoutReusingTheClosedAdmission() throws SQLException {
        checkStationRevision(false);
    }

    @Test void failureReplayAlsoRejectsAStationChangeAtCommit() throws SQLException {
        checkStationRevision(true);
    }

    private void checkStationRevision(boolean failure) throws SQLException {
        var holder = bind();
        TransactionSynchronizationManager.initSynchronization();
        try {
            when(access.environment()).thenReturn("TEST");
            when(access.purpose()).thenReturn("COURIER");
            var connection = holder.getConnection();
            var lock = mock(java.sql.Statement.class);
            when(connection.createStatement()).thenReturn(lock);
            var statement = mock(PreparedStatement.class);
            when(connection.prepareStatement(contains("dispatch.carrier_site_version"))).thenReturn(statement);
            var rows = mock(java.sql.ResultSet.class);
            when(statement.executeQuery()).thenReturn(rows);
            when(rows.next()).thenReturn(true, false, true, false);
            when(rows.getLong(1)).thenReturn(3L, 4L);
            var assignments = failure ? JdbcWorkforceSiteAssignments.forDeliveryFailure(source) : new JdbcWorkforceSiteAssignments(source, false, false, true);
            assignments.verifyStationReplay(access, new WorkforceSiteAssignments.GrantInput(
                    site, failure ? "DELIVERY_FAILURE_CONFIRM" : "COD_COLLECTION_READ", start, end));
            var checks = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, checks.size());
            clearInvocations(access);
            var denied = assertThrows(WorkforceSiteAssignments.Failure.class, () -> checks.getFirst().beforeCommit(false));
            assertEquals(WorkforceSiteAssignments.Code.AUTHORITY_REQUIRED, denied.code());
            verifyNoInteractions(access);
            verify(connection, never()).prepareStatement(contains("dispatch.grant_workforce_site"));
            verify(statement, times(2)).executeQuery();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            clear();
        }
    }

    private void rejectCod(JdbcWorkforceSiteAssignments adapter, WorkforceSiteAssignments.GrantInput input) {
        rejectSite(adapter, input);
        var failure = assertThrows(WorkforceSiteAssignments.Failure.class, () -> adapter.verifyCodReplay(access, input));
        assertEquals(WorkforceSiteAssignments.Code.VALIDATION_FAILED, failure.code());
    }

    private void checkReplay(String permission, String expectedPurpose) throws SQLException {
        checkReplay(permission, expectedPurpose, new JdbcWorkforceCommands(source, authority, protection, () -> false, true, true));
    }

    private void checkReplay(String permission, String expectedPurpose, JdbcWorkforceCommands commands) throws SQLException {
        var holder = bind();
        try {
            when(context.environment()).thenReturn("TEST");
            var statement = mock(PreparedStatement.class);
            when(holder.getConnection().prepareStatement(contains("identity.prepare_workforce_site_change")))
                    .thenReturn(statement);
            var records = mock(java.sql.ResultSet.class);
            var metadata = mock(java.sql.ResultSetMetaData.class);
            when(metadata.getColumnCount()).thenReturn(1);
            when(records.getMetaData()).thenReturn(metadata);
            when(statement.executeQuery()).thenReturn(records);
            when(records.next()).thenReturn(true, false, true, false);
            var response = """
                    {"assignmentId":"%s","purpose":"COURIER","receipt":{"operationId":"%s","targetId":"%s",
                     "operation":"GRANT_SITE","committedVersion":2,"outcome":"COMMITTED","replayed":true}}
                    """.formatted(access.assignmentId(), key, account);
            var wrongPurpose = "COURIER".equals(expectedPurpose) ? "OPERATIONS" : "COURIER";
            when(records.getString(1)).thenReturn(response.replace("COURIER", wrongPurpose), response.replace("COURIER", expectedPurpose));
            var input = intent(permission);
            var failure = assertThrows(StaffAdministration.Failure.class, () -> commands.prepareScope(context, key, input));
            assertEquals(StaffAdministration.Code.INVALID_ACCOUNT_STATE, failure.code());
            var original = commands.prepareScope(context, key, input);
            assertEquals(WorkforceCommands.Purpose.valueOf(expectedPurpose), original.purpose());
            assertEquals(access.assignmentId(), original.assignmentId());
            assertTrue(original.receipt().replayed());
        } finally { clear(); }
    }

    @Test void springGrantAdapterRequiresAnEnabledStationProviderAndAnExplicitWorkforceSwitch() throws SQLException {
        var holder = bind();
        try {
            var env = new org.springframework.mock.env.MockEnvironment()
                    .withProperty("identity.workforce-management.enabled", "true");
            var factory = new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            var type = com.elogistic.backend.dispatch.api.PickupStationReceiving.class;
            var provider = factory.getBeanProvider(type);
            var name = "identity.workforce-management.pickup-receiving-enabled";
            when(access.environment()).thenReturn("TEST");
            when(access.purpose()).thenReturn("OPERATIONS");
            var input = new WorkforceSiteAssignments.GrantInput(site, "PICKUP_RECEIVING_READ", start, end);
            env.setProperty(name, "true");
            rejectSite(new JdbcWorkforceSiteAssignments(source, env, provider), input);
            factory.registerSingleton("receiving", mock(type));
            env.setProperty(name, "false");
            rejectSite(new JdbcWorkforceSiteAssignments(source, env, provider), input);
            verifyNoInteractions(holder.getConnection());
            env.setProperty(name, "true");
            var candidate = new JdbcWorkforceSiteAssignments(source, env, provider);
            var statement = mock(PreparedStatement.class);
            when(holder.getConnection().prepareStatement(contains("dispatch.grant_workforce_site"))).thenReturn(statement);
            when(statement.executeQuery()).thenThrow(new SQLException("AUTHORITY_REQUIRED", "42501"));
            var denied = assertThrows(WorkforceSiteAssignments.Failure.class, () -> candidate.grant(access, input));
            assertEquals(WorkforceSiteAssignments.Code.AUTHORITY_REQUIRED, denied.code());
            when(access.purpose()).thenReturn("COURIER");
            rejectSite(candidate, input);
            verify(statement, times(1)).executeQuery();
        } finally { clear(); }
    }

    @Test void localTestOptInStillRequiresBothOwnerChecksOnTheOriginalConnection() throws SQLException {
        var commands = new JdbcWorkforceCommands(source, authority, protection, () -> false, true);
        var assignments = new JdbcWorkforceSiteAssignments(source, true);
        var holder = bind();
        try {
            var connection = holder.getConnection();
            var statement = mock(PreparedStatement.class);
            when(connection.prepareStatement(contains("identity.prepare_workforce_site_change"))).thenReturn(statement);
            when(connection.prepareStatement(contains("dispatch.grant_workforce_site"))).thenReturn(statement);
            when(statement.executeQuery()).thenThrow(new SQLException("AUTHORITY_REQUIRED", "42501"));
            when(access.purpose()).thenReturn("OPERATIONS");
            for (var environment : List.of("LOCAL", "TEST")) {
                when(access.environment()).thenReturn(environment);
                when(context.environment()).thenReturn(environment);
                for (var permission : PICKUP) {
                    var denied = assertThrows(StaffAdministration.Failure.class,
                            () -> commands.prepareScope(context, key, intent(permission)));
                    assertEquals(StaffAdministration.Code.AUTHORITY_REQUIRED, denied.code());
                    var input = new WorkforceSiteAssignments.GrantInput(site, permission, start, end);
                    var failure = assertThrows(WorkforceSiteAssignments.Failure.class,
                            () -> assignments.grant(access, input));
                    assertEquals(WorkforceSiteAssignments.Code.AUTHORITY_REQUIRED, failure.code());
                }
            }
            verify(authority, times(4)).requireCurrent(context, holder);
            verify(access, times(4)).requireCurrent(holder);
            verify(connection, times(4)).prepareStatement(contains("identity.prepare_workforce_site_change"));
            verify(connection, times(4)).prepareStatement(contains("dispatch.grant_workforce_site"));
        } finally { clear(); }
    }
}

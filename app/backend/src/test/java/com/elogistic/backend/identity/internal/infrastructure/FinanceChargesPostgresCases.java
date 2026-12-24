package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated component evidence. Genuine consumer Charges/HTTPS acceptance is separate. */
final class FinanceChargesPostgresCases {
    private final PostgreSQLContainer container;
    FinanceChargesPostgresCases(PostgreSQLContainer container) { this.container = container; }

    void genuineHttpsSessionAndSystemScopes() throws Exception {
        genuineHttpsSessionAndSystemScopes(false);
    }
    void genuineHttpsSessionAndSystemScopes(boolean remittance) throws Exception {
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("latest",realm).migrate();fixture.staffOperator();
            DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned Finance HTTPS Root activation"));
            if(remittance){
                var schema=SettlementFreightPostgresCases.schema(db,realm,"96.2");
                schema.migrate();
                schema.validate();
                assertEquals("96.2",schema.info().current().getVersion().toString());
                assertEquals(0,schema.migrate().migrationsExecuted);
            }
            FinanceHttpsRuntime.run(source,fixture,password,remittance);
        }
    }

    void workforceSmtpActivationAndPurposeIsolation() throws Exception {
        UUID realm = UUID.randomUUID(); String password = PostgresTestcontainersSupport.password();
        try (var fixture = new AdminOnboardingPostgresFixture(container, realm, false)) {
            var db = fixture.database(); db.flyway("latest", realm).migrate(); fixture.staffOperator();
            DataSource source = new DriverManagerDataSource(db.url(), db.runtime(), db.runtimePassword());
            var jdbc = new JdbcTemplate(source); Clock clock = Clock.systemUTC();
            try (var pending = fixture.pendingToken(fixture.rootAccount())) {
                byte[] token = pending.token();
                try { new LocalAdminInvitationActivation(source, fixture.protection(), clock, "TEST", true).accept(pending.proof(), token, password, UUID.randomUUID(), UUID.randomUUID()); }
                finally { Arrays.fill(token, (byte) 0); }
            }
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(), realm, "Owned Finance component Root activation"));
            var system = new IdentitySessions(new JdbcIdentitySessionStore(source), new ProtectedSessionCredentials(), (o,r,s,p) -> {}, clock);
            String username = jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?", String.class, fixture.rootAccount());
            try (var login = system.loginIdentity(new IdentitySessionCommands.Login(username, password, UUID.randomUUID()))) {
                var a = login.access(); UUID request = UUID.randomUUID();
                var claim = new CurrentSessionAdmission.Context(a.sessionId(), a.accountId(), a.authVersion(), a.issuedAt(), a.expiresAt());
                CurrentSessionAdmission requests = (operation,id) -> {
                    if (operation != CurrentSessionAdmission.Operation.CURRENT_SESSION || !request.equals(id)) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
                    return claim;
                };
                var authority = new JdbcStaffAdministration(source, requests, clock, "TEST");
                var disabled = new JdbcWorkforceCommands(source, authority, fixture.protection());
                var commands = new JdbcWorkforceCommands(source, authority, fixture.protection(), () -> true);
                var capabilities = new JdbcFinanceChargeCapabilities(source, authority);
                var input = new WorkforceCommands.Invitation("Synthetic Finance reader", "finance-reader@example.invalid", WorkforceCommands.Purpose.FINANCE, "Owned bounded Charges producer test");
                assertEquals(StaffAdministration.Code.SERVICE_UNAVAILABLE, assertThrows(StaffAdministration.Failure.class, () -> disabled.invite(request, UUID.randomUUID(), input)).code());
                UUID key = UUID.randomUUID(); var invited = commands.invite(request, key, input);
                assertTrue(commands.invite(request, key, input).replayed());
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM identity.finance_charge_capability", Integer.class));
                try (var inbox = new CustomerSmtpTestInbox(1, false, false, 250, null)) {
                    var transport = new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1", inbox.port(), SmtpCustomerDelivery.Mode.TEST_LOOPBACK, null, null, "finance-sender@example.invalid", Set.of("example.invalid"), "https://127.0.0.1:5173", true), clock);
                    var worker = StaffInvitationDeliveryWorker.finance(JdbcInvitationOutbox.finance(source, fixture.protection(), new JdbcInvitationOutbox.Policy(3, Duration.ofSeconds(30), Duration.ofSeconds(2)), clock), transport, () -> true);
                    assertTrue(worker.runOne()); assertFalse(worker.runOne()); assertEquals(1, inbox.messages().size());
                    var mail = new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()), new java.io.ByteArrayInputStream(inbox.messages().getFirst()));
                    var proof = java.util.regex.Pattern.compile("https://127\\.0\\.0\\.1:5173/finance/charges/activate#proofId=([a-f0-9-]{36})&token=([A-Za-z0-9_-]{43})").matcher(CustomerSmtpTestInbox.plainText(mail));
                    assertTrue(proof.find(), "FINANCE_PRIVATE_PROOF_REQUIRED");
                    UUID proofId = UUID.fromString(proof.group(1)); byte[] token = proof.group(2).getBytes(StandardCharsets.US_ASCII);
                    try {
                        assertThrows(IdentityCommandFailure.class, () -> JdbcStaffInvitationActivation.pricing(source, fixture.protection(), clock).accept(proofId, token, password, UUID.randomUUID(), UUID.randomUUID()));
                        UUID activationKey = UUID.randomUUID(); var activation = JdbcStaffInvitationActivation.finance(source, fixture.protection(), clock);
                        activation.accept(proofId, token, password, activationKey, UUID.randomUUID());
                        activation.accept(proofId, token, password, activationKey, UUID.randomUUID());
                    } finally { Arrays.fill(token, (byte) 0); }
                }
                for (var other : new IdentitySessionStorage[]{IdentitySessionStorage.SYSTEM, IdentitySessionStorage.STAFF, IdentitySessionStorage.OPS, IdentitySessionStorage.PRICING, IdentitySessionStorage.COURIER}) {
                    var sessions = IdentitySessions.staff(new JdbcIdentitySessionStore(source, other), new ProtectedSessionCredentials(), (o,r,s,p) -> {}, clock);
                    assertThrows(IdentityCommandFailure.class, () -> sessions.loginIdentity(new IdentitySessionCommands.Login(input.email(), password, UUID.randomUUID())));
                }
                var sessions = IdentitySessions.staff(new JdbcIdentitySessionStore(source, IdentitySessionStorage.FINANCE), new ProtectedSessionCredentials(), (o,r,s,p) -> {}, clock);
                PricingPublicationPostgresCases.keys(); var tokens = PricingPublicationPostgresCases.tokens("argopost-local-finance-staff", clock);
                var financeClock = new PricingPublicationPostgresCases.MutableClock();
                var admission = new JdbcFinanceChargesAdmission(source, encoded -> { var c = tokens.verify(encoded); return new CustomerAccessVerifier.Claim(c.sessionId(),c.accountId(),c.authVersion(),c.issuedAt(),c.expiresAt()); }, (r,s) -> {}, financeClock, "TEST");
                String staleBearer;
                try (var finance = sessions.loginIdentity(new IdentitySessionCommands.Login(input.email(), password, UUID.randomUUID()))) {
                    assertEquals(invited.targetId(), finance.access().accountId()); assertEquals(2, finance.access().authVersion());
                    staleBearer = tokens.issue(finance.access());
                    assertEquals(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.execute(staleBearer, UUID.randomUUID(), c -> c.accountId())).code());
                }
                assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.requireCurrent(null)).code());
                var json = JsonMapper.builder().build(); var grant = json.createObjectNode();
                grant.put("accountId", invited.targetId().toString()).put("expectedTargetVersion", 2).put("operation", "GRANT")
                    .put("scopeKind", "PERSONAL_OBLIGATION").put("scopeId", UUID.randomUUID().toString()).putNull("organizationId")
                    .put("permission", "FINANCE_CHARGES_READ").put("effectiveFrom", clock.instant().minusSeconds(2).toString()).put("effectiveTo", clock.instant().plusSeconds(3600).toString()).put("reason", "Unknown canonical obligation must deny");
                assertEquals(StaffAdministration.Code.RESOURCE_NOT_FOUND, assertThrows(StaffAdministration.Failure.class, () -> authority.execute(request, invited.targetId(), c -> capabilities.change(c, UUID.randomUUID(), grant))).code());
                var read = authority.execute(request, invited.targetId(), c -> capabilities.read(c, invited.targetId(), null));
                assertEquals(2, read.get("targetVersion").asLong()); assertEquals(0, read.get("items").size());
                // Synthetic Customer fixture for the canonical Merchant operator. No Finance,
                // custody, receipt or tracking business facts are manufactured for this test.
                UUID customer = UUID.randomUUID(), organization = UUID.randomUUID();
                String email = "finance-scope-" + customer + "@example.invalid";
                String verifier = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(password);
                db.ownerExecute("INSERT INTO identity.user_account(id,username,display_name,email,status,email_verified,password_hash,activated_at,created_at,updated_at) VALUES('"+customer+"','finance-scope-"+customer+"','Synthetic scope owner','"+email+"','ACTIVE',TRUE,'"+verifier+"',clock_timestamp(),clock_timestamp(),clock_timestamp()); INSERT INTO identity.customer_identifier VALUES('"+UUID.randomUUID()+"','"+customer+"','"+email+"',clock_timestamp(),'ACTIVE',1)");
                db.ownerExecute("BEGIN; SET LOCAL argopost.operator_environment='TEST'; SELECT merchant.configure_local_workspace('"+UUID.randomUUID()+"','PROVISION','"+organization+"','Synthetic Finance scope','"+customer+"','OWNER',ARRAY['dashboard.read']::TEXT[],'Owned Finance component scope'); COMMIT;");
                grant.put("scopeKind", "ORGANIZATION").put("scopeId", organization.toString()).put("reason", "Owned exact organization read scope");
                UUID grantKey = UUID.randomUUID();
                db.ownerExecute("SET ROLE identity_staff_writer; ALTER TABLE identity.finance_charge_capability_receipt ADD CONSTRAINT finance_injected_receipt_failure CHECK(false) NOT VALID");
                try { assertEquals(StaffAdministration.Code.SERVICE_UNAVAILABLE, assertThrows(StaffAdministration.Failure.class, () -> authority.execute(request, invited.targetId(), c -> capabilities.change(c, grantKey, grant))).code()); }
                finally { db.ownerExecute("SET ROLE identity_staff_writer; ALTER TABLE identity.finance_charge_capability_receipt DROP CONSTRAINT finance_injected_receipt_failure"); }
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM identity.finance_charge_capability", Integer.class));
                assertEquals(2, jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?", Integer.class, invited.targetId()));
                var typed = new FinanceChargeCapabilities.Grant(invited.targetId(), 2, FinanceChargesAdmission.Kind.ORGANIZATION, organization, null,
                    FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ, Instant.parse(grant.get("effectiveFrom").asString()), Instant.parse(grant.get("effectiveTo").asString()), grant.get("reason").asString());
                var granted = json.valueToTree(authority.execute(request, invited.targetId(), c -> capabilities.grant(c, grantKey, typed)));
                UUID capability = UUID.fromString(granted.get("capabilityId").asString()); assertEquals(3, granted.get("committedVersion").asLong());
                assertTrue(authority.execute(request, invited.targetId(), c -> capabilities.grant(c, grantKey, typed)).replayed());
                assertEquals(organization, authority.execute(request, invited.targetId(), c -> capabilities.list(c, invited.targetId())).items().getFirst().scopeId());
                assertEquals(capability, authority.execute(request, invited.targetId(), c -> capabilities.receipt(c, invited.targetId(), grantKey)).capabilityId());
                assertEquals(capability.toString(), authority.execute(request, invited.targetId(), c -> capabilities.read(c, invited.targetId(), grantKey)).get("capabilityId").asString());
                assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.execute(staleBearer, UUID.randomUUID(), c -> c.accountId())).code());
                try (var finance = sessions.loginIdentity(new IdentitySessionCommands.Login(input.email(), password, UUID.randomUUID()))) {
                    String bearer = tokens.issue(finance.access()); var escaped = new AtomicReference<FinanceChargesAdmission.Context>();
                    assertEquals(3, finance.access().authVersion());
                    admission.execute(bearer, UUID.randomUUID(), c -> {
                        escaped.set(c); c.requireCurrent(); admission.requireCurrent(c, TransactionSynchronizationManager.getResource(source));
                        assertEquals(64, c.permissionVersion().length()); assertEquals(1, c.permissions().size());
                        c.require(new FinanceChargesAdmission.Resource(FinanceChargesAdmission.OwnerType.BUSINESS, UUID.randomUUID(), UUID.randomUUID(), organization, null), FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ);
                        assertEquals(FinanceChargesAdmission.Code.RESOURCE_NOT_FOUND, assertThrows(FinanceChargesAdmission.Failure.class, () -> c.require(new FinanceChargesAdmission.Resource(FinanceChargesAdmission.OwnerType.BUSINESS, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null), FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ)).code());
                        assertEquals(FinanceChargesAdmission.Code.RESOURCE_NOT_FOUND, assertThrows(FinanceChargesAdmission.Failure.class, () -> c.require(new FinanceChargesAdmission.Resource(FinanceChargesAdmission.OwnerType.PERSONAL, UUID.randomUUID(), UUID.randomUUID(), null, null), FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ)).code());
                        assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.requireCurrent(c, new Object())).code());
                        var forged = (FinanceChargesAdmission.Context) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{FinanceChargesAdmission.Context.class}, (proxy, method, arguments) -> method.invoke(c, arguments));
                        assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.requireCurrent(forged, TransactionSynchronizationManager.getResource(source))).code());
                        var otherThread = Executors.newSingleThreadExecutor();
                        try { assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, otherThread.submit(() -> assertThrows(FinanceChargesAdmission.Failure.class, c::accountId).code()).get(5, TimeUnit.SECONDS)); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt();throw new AssertionError("FINANCE_CONTEXT_INTERRUPTED"); }
                        catch (ExecutionException | TimeoutException unavailable) { throw new AssertionError("FINANCE_THREAD_CONTEXT_DENIAL_REQUIRED"); }
                        finally { otherThread.shutdownNow(); }
                        assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.execute(bearer, UUID.randomUUID(), nested -> null)); return null;
                    });
                    assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, assertThrows(FinanceChargesAdmission.Failure.class, () -> escaped.get().accountId()).code());
                    db.ownerExecute("SET ROLE identity_staff_writer; ALTER TABLE identity.finance_charge_admission_audit ADD CONSTRAINT finance_injected_admission_failure CHECK(false) NOT VALID");
                    try { assertEquals(FinanceChargesAdmission.Code.SERVICE_UNAVAILABLE, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.execute(bearer, UUID.randomUUID(), c -> c.permissionVersion())).code()); }
                    finally { db.ownerExecute("SET ROLE identity_staff_writer; ALTER TABLE identity.finance_charge_admission_audit DROP CONSTRAINT finance_injected_admission_failure"); }
                    var revoke = json.createObjectNode().put("accountId", invited.targetId().toString()).put("expectedTargetVersion", 3).put("operation", "REVOKE").put("capabilityId", capability.toString()).put("expectedVersion", 1).put("reason", "Owned concurrent scoped revoke");
                    UUID revokeKey = UUID.randomUUID(); var pool = Executors.newFixedThreadPool(2); var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var attempting = new CountDownLatch(1);
                    try {
                        var reading = pool.submit(() -> admission.execute(bearer, UUID.randomUUID(), c -> { c.requireCurrent(); entered.countDown(); try { if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("FINANCE_RELEASE_REQUIRED"); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError("FINANCE_INTERRUPTED"); } return c.permissionVersion(); }));
                        assertTrue(entered.await(10, TimeUnit.SECONDS));
                        var revoking = pool.submit(() -> { attempting.countDown(); return authority.execute(request, invited.targetId(), c -> capabilities.change(c, revokeKey, revoke)); });
                        assertTrue(attempting.await(5, TimeUnit.SECONDS)); assertThrows(TimeoutException.class, () -> revoking.get(200, TimeUnit.MILLISECONDS));
                        release.countDown(); assertEquals(64, reading.get(10, TimeUnit.SECONDS).length()); assertEquals(4, revoking.get(10, TimeUnit.SECONDS).get("committedVersion").asLong());
                    } finally { release.countDown(); pool.shutdownNow(); }
                    assertTrue(authority.execute(request, invited.targetId(), c -> capabilities.change(c, revokeKey, revoke)).get("replayed").asBoolean());
                    assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.execute(bearer, UUID.randomUUID(), c -> c.accountId())).code());
                }
                assertEquals(0, authority.execute(request, invited.targetId(), c -> capabilities.read(c, invited.targetId(), null)).get("items").size());
                Object foreign = new Object();TransactionSynchronizationManager.bindResource(foreign, new Object());
                try { assertEquals(FinanceChargesAdmission.Code.SESSION_INVALID, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.execute(staleBearer, UUID.randomUUID(), c -> c.accountId())).code()); }
                finally { TransactionSynchronizationManager.unbindResource(foreign); }
                var future = grant.deepCopy();future.put("expectedTargetVersion", 4).put("effectiveFrom", clock.instant().plusSeconds(30).toString()).put("effectiveTo", clock.instant().plusSeconds(60).toString()).put("reason", "Owned future and expiring lease");
                var futureReceipt = authority.execute(request, invited.targetId(), c -> capabilities.change(c, UUID.randomUUID(), future));
                try (var finance = sessions.loginIdentity(new IdentitySessionCommands.Login(input.email(), password, UUID.randomUUID()))) {
                    String bearer = tokens.issue(finance.access());assertEquals(5, finance.access().authVersion());
                    assertEquals(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.execute(bearer, UUID.randomUUID(), c -> c.accountId())).code());
                    var activity = jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?", java.sql.Timestamp.class, finance.access().sessionId());
                    financeClock.advance(Duration.ofSeconds(31));
                    assertEquals(64, admission.execute(bearer, UUID.randomUUID(), FinanceChargesAdmission.Context::permissionVersion).length());
                    assertEquals(activity, jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?", java.sql.Timestamp.class, finance.access().sessionId()));
                    financeClock.advance(Duration.ofSeconds(30));
                    assertEquals(FinanceChargesAdmission.Code.AUTHORITY_REQUIRED, assertThrows(FinanceChargesAdmission.Failure.class, () -> admission.execute(bearer, UUID.randomUUID(), c -> c.accountId())).code());
                } finally { financeClock.advance(Duration.ofSeconds(-61)); }
                var revokeFuture = json.createObjectNode().put("accountId", invited.targetId().toString()).put("expectedTargetVersion", 5).put("operation", "REVOKE").put("capabilityId", futureReceipt.get("capabilityId").asString()).put("expectedVersion", 1).put("reason", "Owned lease cleanup");
                assertEquals(6, authority.execute(request, invited.targetId(), c -> capabilities.change(c, UUID.randomUUID(), revokeFuture)).get("committedVersion").asLong());
                assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'finance.charge_obligation_scope_bound(text,uuid)','EXECUTE')", Boolean.class));
                assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.queryForObject("SELECT count(*) FROM identity.finance_charge_capability_receipt", Integer.class));
                assertEquals(7, commands.state(request, UUID.randomUUID(), new WorkforceCommands.StateChange(invited.targetId(), 6, "DISABLED", "Owned Finance suspension")).committedVersion());
                assertThrows(IdentityCommandFailure.class, () -> sessions.loginIdentity(new IdentitySessionCommands.Login(input.email(), password, UUID.randomUUID())));
                assertEquals(8, commands.state(request, UUID.randomUUID(), new WorkforceCommands.StateChange(invited.targetId(), 7, "ACTIVE", "Owned Finance reactivation")).committedVersion());
                try (var finance = sessions.loginIdentity(new IdentitySessionCommands.Login(input.email(), password, UUID.randomUUID()))) {
                    assertEquals(8, finance.access().authVersion());
                    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation", Integer.class));
                    com.elogistic.backend.workflow.internal.web.AdminDashboardPostgresCases.signedPreview(
                            fixture,source,finance.access());
                }
            }
        }
    }
}

package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.FinanceChargeReads.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.finance.api.FinanceChargeReads.Code.*;

/** Isolated reader tests; genuine Identity/HTTPS/PG18 acceptance remains separate. */
class FinanceChargeReadsTests {
    private JdbcDataSource source;
    private JdbcTemplate jdbc;
    private JdbcFinanceChargeReads reads;
    private TransactionTemplate transaction;
    private final UUID personal = UUID.fromString("00000000-0000-0000-0000-000000000010");
    private final UUID business = UUID.fromString("00000000-0000-0000-0000-000000000020");
    private final UUID foreign = UUID.fromString("00000000-0000-0000-0000-000000000030");
    private final UUID org = UUID.randomUUID(), otherOrg = UUID.randomUUID(), facility = UUID.randomUUID();
    private final Instant at = Instant.parse("2026-12-03T00:00:00Z");
    private final Filter first = new Filter(null, null, null, null, null, 1);
    private final class Actor implements Access {
        Set<Scope> allowed;
        String version = "current-actor/session/realm/LOCAL/version1";
        int checks;
        int failAt = Integer.MAX_VALUE;
        Object physical;
        Actor(Scope... scopes) { allowed = Set.of(scopes); }
        public void requireCurrent(Object resource) {
            assertInstanceOf(ConnectionHolder.class, resource);
            if (physical == null) physical = resource;
            assertSame(physical, resource);
            if (++checks >= failAt) throw new Failure(AUTHORITY_REQUIRED);
        }
        public Set<Scope> scopes() { return allowed; }
        public String cursorBinding() { return version; }
        public void require(Charge charge) {
            Scope exact=new Scope("PERSONAL".equals(charge.ownerType())?Kind.PERSONAL_OBLIGATION:Kind.BUSINESS_OBLIGATION,charge.id());
            if(allowed.contains(exact))return;
            if("BUSINESS".equals(charge.ownerType())&&(allowed.contains(new Scope(Kind.ORGANIZATION,charge.organizationId()))
                || charge.facilityId()!=null&&allowed.contains(new Scope(Kind.FACILITY,charge.facilityId(),charge.organizationId()))))return;
            throw new Failure(AUTHORITY_REQUIRED);
        }
    }
    @BeforeEach void setup() {
        source = new JdbcDataSource(); source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA finance");
        jdbc.execute("CREATE TABLE finance.pilot_shipping_obligation(id UUID PRIMARY KEY,owner_type VARCHAR(16),"
            + "organization_id UUID,facility_id UUID,shipment_id UUID,quote_id UUID,amount_vnd BIGINT,currency VARCHAR(8),"
            + "state VARCHAR(16),payer VARCHAR(16),method VARCHAR(32),policy_version VARCHAR(64),created_at TIMESTAMP WITH TIME ZONE)");
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        reads = new JdbcFinanceChargeReads(source, true);
        insert(personal, "PERSONAL", null, null, at);
        insert(business, "BUSINESS", org, facility, at);
        insert(foreign, "BUSINESS", otherOrg, null, at.plusSeconds(1));
    }
    private void insert(UUID id, String owner, UUID organization, UUID site, Instant time) {
        jdbc.update("INSERT INTO finance.pilot_shipping_obligation VALUES(?,?,?,?,?,?,59000,'VND','UNPAID','SENDER',"
            + "'CASH_ON_HANDOVER',?,?)", id, owner, organization, site, UUID.randomUUID(), UUID.randomUUID(),
            "PERSONAL".equals(owner) ? "BR13-LOCAL-PILOT-01" : "BR13-BUSINESS-LOCAL-01", java.sql.Timestamp.from(time));
    }
    private <T> T tx(Supplier<T> work) { return transaction.execute(status -> work.get()); }
    private static void code(Code expected, org.junit.jupiter.api.function.Executable work) {
        assertEquals(expected, assertThrows(Failure.class, work).code());
    }
    @Test void cancellationReleasesOnlyAnAuthorizedUnpaidObligationAndNeverInfersANewPayment() {
        var actor=new Actor(new Scope(Kind.PERSONAL_OBLIGATION,personal));
        tx(() -> {
            assertTrue(reads.balance(actor,personal,false).isEmpty());
            assertEquals(new Balance(0,0,0,59000,0),reads.balance(actor,personal,true).orElseThrow());
            code(RESOURCE_NOT_FOUND, () -> reads.balance(actor,business,true));
            assertEquals("UNPAID",reads.get(actor,personal).state());
            return null;
        });
        code(SERVICE_UNAVAILABLE, () -> new Balance(100,0,0,59000,0));
        code(SERVICE_UNAVAILABLE, () -> new Balance(0,0,60000,0,59000));
    }
    @Test void filtersExactScopesBeforePagingAndPreservesUnpaidFacts() {
        Actor actor = new Actor(new Scope(Kind.PERSONAL_OBLIGATION, personal), new Scope(Kind.BUSINESS_OBLIGATION, business));
        Page page = tx(() -> reads.list(actor, first, null));
        assertEquals(List.of(personal), page.items().stream().map(Charge::id).toList()); assertNotNull(page.nextCursor());
        actor.physical = null;
        Page next = tx(() -> reads.list(actor, first, page.nextCursor()));
        assertEquals(List.of(business), next.items().stream().map(Charge::id).toList()); assertNull(next.nextCursor());
        Charge charge = next.items().getFirst();
        assertEquals(59000, charge.amountVnd()); assertEquals("UNPAID", charge.state()); assertEquals("VND", charge.currency());
        assertEquals(org, charge.organizationId()); assertEquals(facility, charge.facilityId());
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.pilot_shipping_obligation WHERE state<>'UNPAID'", Integer.class));
    }
    @Test void organizationCannotReadPersonalOrForeignOrganizationAndMissingIsIndistinguishable() {
        Actor actor = new Actor(new Scope(Kind.ORGANIZATION, org));
        Page page = tx(() -> reads.list(actor, new Filter(null, null, null, null, null, 100), null));
        assertEquals(List.of(business), page.items().stream().map(Charge::id).toList());
        for (UUID denied : List.of(personal, foreign, UUID.randomUUID())) {
            actor.physical = null; code(RESOURCE_NOT_FOUND, () -> tx(() -> reads.get(actor, denied)));
        }
    }
    @Test void wrongObligationNamespaceNeverAuthorizesRows() {
        Actor personalAsBusiness = new Actor(new Scope(Kind.BUSINESS_OBLIGATION, personal));
        code(RESOURCE_NOT_FOUND, () -> tx(() -> reads.get(personalAsBusiness, personal)));
        Actor businessAsPersonal = new Actor(new Scope(Kind.PERSONAL_OBLIGATION, business));
        code(RESOURCE_NOT_FOUND, () -> tx(() -> reads.get(businessAsPersonal, business)));
    }
    @Test void facilityRequiresBothActualOwningOrganizationAndNonNullMerchantFacility() {
        Actor actor=new Actor(new Scope(Kind.FACILITY,facility,org));
        assertEquals(List.of(business),tx(()->reads.list(actor,first,null)).items().stream().map(Charge::id).toList());
        Actor wrongOrg=new Actor(new Scope(Kind.FACILITY,facility,otherOrg));
        assertTrue(tx(()->reads.list(wrongOrg,first,null)).items().isEmpty());
        Actor siteAlias=new Actor(new Scope(Kind.FACILITY,org,org));
        assertTrue(tx(()->reads.list(siteAlias,first,null)).items().isEmpty());
        code(VALIDATION_FAILED,()->new Scope(Kind.FACILITY,facility));
        code(VALIDATION_FAILED,()->new Scope(Kind.ORGANIZATION,org,org));
    }
    @Test void currentAuthorityIsRecheckedBeforeDisclosureAndRejectsEscapedTransaction() {
        Actor actor = new Actor(new Scope(Kind.PERSONAL_OBLIGATION, personal)); actor.failAt = 2;
        code(AUTHORITY_REQUIRED, () -> tx(() -> reads.get(actor, personal)));
        code(SERVICE_UNAVAILABLE, () -> reads.get(actor, personal));
        Actor disabled = new Actor(new Scope(Kind.PERSONAL_OBLIGATION, personal));
        code(SERVICE_UNAVAILABLE, () -> tx(() -> new JdbcFinanceChargeReads(source, false).get(disabled, personal)));
    }
    @Test void cursorRejectsChangedActorPermissionFiltersAndScopeWithoutDisclosingRows() {
        Actor actor = new Actor(new Scope(Kind.ORGANIZATION, org), new Scope(Kind.PERSONAL_OBLIGATION, personal));
        String cursor = tx(() -> reads.list(actor, first, null)).nextCursor(); assertNotNull(cursor);
        actor.physical = null; actor.version = "different-actor/session/realm/LOCAL/version1";
        code(CURSOR_STALE, () -> tx(() -> reads.list(actor, first, cursor)));
        actor.physical = null; actor.version = "current-actor/session/realm/LOCAL/version2";
        code(CURSOR_STALE, () -> tx(() -> reads.list(actor, first, cursor)));
        actor.physical = null; actor.version = "current-actor/session/realm/LOCAL/version1";
        code(CURSOR_STALE, () -> tx(() -> reads.list(actor, new Filter(null, "BUSINESS", null, null, null, 1), cursor)));
        actor.physical = null; actor.allowed = Set.of(new Scope(Kind.ORGANIZATION, org));
        code(CURSOR_STALE, () -> tx(() -> reads.list(actor, first, cursor)));
    }
    @Test void supportedFiltersAreAppliedBeforeLimitAndMalformedCursorAndFilterFailClosed() {
        Actor actor = new Actor(new Scope(Kind.ORGANIZATION, org), new Scope(Kind.ORGANIZATION, otherOrg));
        Page page = tx(() -> reads.list(actor, new Filter(null, "BUSINESS", "UNPAID", at.plusSeconds(1), at.plusSeconds(2), 1), null));
        assertEquals(List.of(foreign), page.items().stream().map(Charge::id).toList()); assertNull(page.nextCursor());
        actor.physical = null;
        UUID shipment = jdbc.queryForObject("SELECT shipment_id FROM finance.pilot_shipping_obligation WHERE id=?", UUID.class, business);
        assertEquals(List.of(business), tx(() -> reads.list(actor, new Filter(shipment, null, null, null, null, 1), null)).items().stream().map(Charge::id).toList());
        actor.physical = null; code(VALIDATION_FAILED, () -> tx(() -> reads.list(actor, first, "not-a-cursor")));
        code(VALIDATION_FAILED, () -> new Filter(null, null, "PAID", null, null, 20));
        code(VALIDATION_FAILED, () -> new Filter(null, null, null, at, at, 20));
        code(VALIDATION_FAILED, () -> new Filter(null, null, null, null, null, 101));
    }
}

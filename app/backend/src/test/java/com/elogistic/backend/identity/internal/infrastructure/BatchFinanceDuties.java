package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.CaseFile;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.CommittedRemittance;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.ReviewedSources;
import com.elogistic.backend.finance.internal.infrastructure.JdbcReviewedFreightCharges.Participants;
import com.elogistic.backend.finance.internal.infrastructure.SettlementTestConfiguration;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.FreightPermission;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.Permission;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer.SettlementPermission;
import com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Single BL-501 TEST host. The caller supplies the independent documents and distinct fixture accounts. */
final class BatchFinanceDuties implements AutoCloseable {
    private final DataSource source;
    private final UUID realm, org, reviewer, closer, freight, preparer, approver, payer;
    private final Instant from, until;
    private final Map<UUID, CommittedRemittance> batch = new HashMap<>();
    private final Map<UUID, UUID> people = new HashMap<>();
    private final Set<UUID> counterparties;
    private final Map<UUID, CodCaseAccess.Binding> reviews = new HashMap<>(), controls = new HashMap<>();
    private final Map<UUID, FreightAdjustmentAccess.Binding> charges = new HashMap<>();
    private final UUID closeKey = UUID.randomUUID(), prepareKey = UUID.randomUUID(),
            approveKey = UUID.randomUUID(), payoutKey = UUID.randomUUID();
    private final ArrayDeque<Runnable> revocations = new ArrayDeque<>();
    private boolean installed, closed;

    BatchFinanceDuties(DataSource source, UUID org, List<CommittedRemittance> counted,
                       UUID reviewer, UUID closer, UUID freight, UUID preparer, UUID approver, UUID payer,
                       Instant from, Instant until) {
        if (counted.size() != 3 || !from.isBefore(until) || until.isAfter(from.plusSeconds(900)))
            throw new SecurityException();
        this.source = source;
        this.org = org;
        this.reviewer = reviewer;
        this.closer = closer;
        this.freight = freight;
        this.preparer = preparer;
        this.approver = approver;
        this.payer = payer;
        this.from = from;
        this.until = until;
        var first = counted.getFirst();
        for (var item : counted) {
            if (!org.equals(item.organization()) || !first.courier().equals(item.courier())
                    || !first.cashier().equals(item.cashier()) || !first.manager().equals(item.manager())
                    || batch.put(item.shipment(), item) != null) throw new SecurityException();
        }
        // Each synthetic account represents one distinct person in this fixture.
        Set.of(reviewer, closer, freight, preparer, approver, payer, first.courier(), first.cashier(),
                first.manager()).forEach(id -> people.put(id, id));
        counterparties = Set.of(first.courier(), first.cashier(), closer, freight, payer);
        realm = new JdbcTemplate(source).queryForObject("SELECT identity.workforce_realm('TEST')", UUID.class);
    }

    CodCaseAccess.Binding review(UUID documentId) { return Objects.requireNonNull(reviews.get(documentId)); }
    CodCaseAccess.Binding control(UUID documentId) { return Objects.requireNonNull(controls.get(documentId)); }
    FreightAdjustmentAccess.Binding freight(UUID shipment) { return Objects.requireNonNull(charges.get(shipment)); }
    UUID closeKey() { return closeKey; }
    UUID prepareKey() { return prepareKey; }
    UUID approveKey() { return approveKey; }
    UUID payoutKey() { return payoutKey; }

    void install(ConfigurableApplicationContext host, FreshCodReviewCoverage coverage, List<ReviewedSources> files) {
        if (installed || closed || !coverage.batchConfigured() || files.size() != 3 || host.isActive()
                || host.getBeanFactory().getSingleton("dataSource") != source || !Instant.now().isBefore(until))
            throw new SecurityException();
        installed = true;
        try {
            var tx = new TransactionTemplate(new JdbcTransactionManager(source));
            tx.executeWithoutResult(status -> {
                if (!Set.copyOf(coverage.countedBatch()).equals(Set.copyOf(batch.values())))
                    throw new SecurityException();
            });
            var cash = batch.values().iterator().next();
            var roster = new IsolatedReconciliationIssuer.PayoutRoster(org, reviewer, reviewer, cash.courier(),
                    cash.courier(), cash.cashier(), closer, freight, payer, UUID.randomUUID(), 1);
            var participants = new Participants(org, reviewer, reviewer, cash.courier(), cash.courier(),
                    cash.cashier(), closer, freight, payer, roster.assignmentId(), roster.version());
            var reviewDuties = new HashMap<CodCaseAccess.Binding, IsolatedReconciliationIssuer>();
            var controlDuties = new HashMap<CodCaseAccess.Binding, IsolatedReconciliationIssuer>();
            var freightDuties = new HashMap<FreightAdjustmentAccess.Binding, IsolatedReconciliationIssuer>();
            var cases = new ArrayList<CaseFile>();
            for (var file : files) {
                var item = batch.get(file.shipment());
                if (item == null || !item.obligation().equals(file.obligation())) throw new SecurityException();
                var selected = new HashMap<CodCaseAccess.Binding, CodCaseAccess.Assignment>();
                var caseId = UUID.randomUUID();
                var control = file.shipmentControls().document().id();
                pair(caseId, control, selected, reviews, reviewDuties);
                pair(caseId, control, selected, controls, controlDuties);
                if (cases.isEmpty())
                    pair(caseId, file.organizationControls().document().id(), selected, controls, controlDuties);
                if (!file.shipmentControls().held()) {
                    pair(caseId, file.balance().document().id(), selected, reviews, reviewDuties);
                    assignFreight(item, freightDuties);
                }
                cases.add(new CaseFile(file, selected, participants));
            }
            var browser = browser(roster);
            coverage.install(host);
            SettlementTestConfiguration.installCreditSimulation(host);
            coverage.installReviewedWorkflow(host, cases, (holder, roles, payment) -> {
                if (!participants.equals(roles)) throw new SecurityException();
                browser.payer().requirePayoutReview(holder, roster, payment);
            });
            var beans = host.getBeanFactory();
            beans.registerSingleton("originalBrowserIssuers", browser);
            beans.registerSingleton("originalSettlementReceiptReaders", new RemittanceIssuerFixture.SettlementReceiptReaders(
                    Map.of(prepareKey, readSettlement(issuer(), preparer), approveKey, readSettlement(issuer(), approver),
                            payoutKey, readSettlement(issuer(), payer)), payoutKey));
            beans.registerSingleton("originalControlIssuers", new RemittanceIssuerFixture.ControlIssuers(controlDuties));
            beans.registerSingleton("originalReviewIssuers", new RemittanceIssuerFixture.ReviewIssuers(
                    new RemittanceIssuerFixture.ControlIssuers(reviewDuties)));
            beans.registerSingleton("originalFreightIssuers", new RemittanceIssuerFixture.FreightIssuers(freightDuties));
        } catch (RuntimeException | Error failure) {
            try { close(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private IsolatedReconciliationIssuer issuer() { return new IsolatedReconciliationIssuer(source, people); }

    private void pair(UUID caseId, UUID document, Map<CodCaseAccess.Binding, CodCaseAccess.Assignment> selected,
                      Map<UUID, CodCaseAccess.Binding> commands,
                      Map<CodCaseAccess.Binding, IsolatedReconciliationIssuer> duties) {
        var id = UUID.randomUUID();
        var key = UUID.randomUUID();
        for (var op : List.of(CodCaseAccess.Operation.CONFIRM, CodCaseAccess.Operation.RECEIPT)) {
            var binding = new CodCaseAccess.Binding(CodCaseAccess.Action.COD_CONTROL_RECORD, op, org, caseId, 1, key);
            var assignment = new CodCaseAccess.Assignment(reviewer, id, 1, binding);
            // issueCase rechecks the reviewer's finite organization read duty before the case binding.
            var issuer = reconciliation(reviewer, Set.of(Permission.COD_RECONCILIATION_READ));
            issuer.assignCase(new IsolatedReconciliationIssuer.CaseDuty(realm, assignment, from, until, counterparties));
            revocations.push(() -> issuer.revokeCase(id, 1));
            selected.put(binding, assignment);
            duties.put(binding, issuer);
            if (op == CodCaseAccess.Operation.CONFIRM && commands.put(document, binding) != null)
                throw new SecurityException();
        }
    }

    private void assignFreight(CommittedRemittance item,
                               Map<FreightAdjustmentAccess.Binding, IsolatedReconciliationIssuer> duties) {
        var id = UUID.randomUUID();
        var key = UUID.randomUUID();
        for (var action : List.of(FreightAdjustmentAccess.Action.APPROVE, FreightAdjustmentAccess.Action.RECEIPT)) {
            var binding = new FreightAdjustmentAccess.Binding(org, item.shipment(), item.freight(), action, key);
            var assignment = new FreightAdjustmentAccess.Assignment(freight, id, 1, binding);
            var rights = Set.of(FreightPermission.FREIGHT_ADJUSTMENT_READ);
            if (action == FreightAdjustmentAccess.Action.APPROVE) {
                rights = Set.of(FreightPermission.FREIGHT_ADJUSTMENT_READ, FreightPermission.FREIGHT_ADJUSTMENT_APPROVE);
                charges.put(item.shipment(), binding);
            }
            var issuer = issuer();
            issuer.assignFreight(new IsolatedReconciliationIssuer.FreightDuty(realm, assignment, from, until, rights));
            revocations.push(() -> issuer.revokeFreight(id, 1));
            duties.put(binding, issuer);
        }
    }

    private IsolatedReconciliationIssuer reconciliation(UUID actor, Set<Permission> permissions) {
        var issuer = issuer();
        var id = UUID.randomUUID();
        issuer.append(new IsolatedReconciliationIssuer.Duty(id, 1, realm, org, actor, from, until, permissions, false));
        revocations.push(() -> issuer.append(new IsolatedReconciliationIssuer.Duty(
                id, 2, realm, org, actor, from, until, Set.of(), true)));
        return issuer;
    }

    private IsolatedReconciliationIssuer plan(UUID actor, CodSettlementAccess.Action action,
                                              SettlementPermission permission) {
        var issuer = issuer();
        var id = UUID.randomUUID();
        issuer.planSettlement(realm, org, actor, id, 1, action, from, until,
                Set.of(SettlementPermission.COD_SETTLEMENT_READ, permission));
        revocations.push(() -> issuer.revokeSettlement(id, 1));
        return issuer;
    }

    private IsolatedReconciliationIssuer readSettlement(IsolatedReconciliationIssuer reader, UUID actor) {
        var id = UUID.randomUUID();
        var read = new CodSettlementAccess.Operation(org, CodSettlementAccess.Action.READ, null);
        reader.assignSettlement(new IsolatedReconciliationIssuer.SettlementDuty(realm,
                new CodSettlementAccess.Assignment(actor, id, 1, read), from, until,
                Set.of(SettlementPermission.COD_SETTLEMENT_READ)));
        revocations.push(() -> reader.revokeSettlement(id, 1));
        return reader;
    }

    private RemittanceIssuerFixture.BrowserIssuers browser(IsolatedReconciliationIssuer.PayoutRoster roster) {
        // Preview and close must use the same assignment id and version in ReconciliationDigest.
        var reader = reconciliation(closer, Set.of(Permission.COD_RECONCILIATION_READ,
                Permission.COD_RECONCILIATION_CLOSE));
        readSettlement(reader, closer);
        var payout = issuer();
        payout.planPayout(realm, roster, from, until,
                Set.of(SettlementPermission.COD_SETTLEMENT_READ, SettlementPermission.COD_PAYOUT_EXECUTE));
        revocations.push(() -> payout.revokeSettlement(roster.assignmentId(), roster.version()));
        return new RemittanceIssuerFixture.BrowserIssuers(reader, reader,
                plan(preparer, CodSettlementAccess.Action.PREPARE, SettlementPermission.COD_SETTLEMENT_PREPARE),
                plan(approver, CodSettlementAccess.Action.APPROVE, SettlementPermission.COD_SETTLEMENT_APPROVE),
                payout);
    }

    @Override public void close() {
        closed = true;
        RuntimeException first = null;
        while (!revocations.isEmpty()) {
            try { revocations.pop().run(); }
            catch (RuntimeException failure) {
                if (first == null) first = failure;
                else first.addSuppressed(failure);
            }
        }
        if (first != null) throw first;
    }
}

package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.CommittedRemittance;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.ReviewedSources;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import static org.junit.jupiter.api.Assertions.*;

/** One TEST settlement. All business commands use HTTPS. SQL only checks committed originals. */
final class BatchSettlementHttp {
    private BatchSettlementHttp() {}

    static UUID execute(BatchFinanceHttp tools, BatchFinanceDuties duties, JdbcTemplate jdbc,
                        List<CommittedRemittance> counted, List<ReviewedSources> files, LocalDate day,
                        Map<UUID, UUID> balanceReceipts) throws Exception {
        assertEquals(3, counted.size());
        assertEquals(3, files.size());
        assertEquals(2, balanceReceipts.size());
        var org = counted.getFirst().organization();
        var period = jdbc.queryForObject("""
                SELECT id FROM finance.cod_reconciliation_period WHERE organization_id=? AND business_date=?
                  AND policy_version='DEC-19' AND revision=1 AND line_count=3 AND matched_vnd=691356
                """, UUID.class, org, day);
        var eligible = new HashMap<UUID, Long>();
        var deductions = new HashMap<UUID, JsonNode>();
        long gross = 0, freight = 0;
        for (var file : files) {
            assertEquals(day, file.day());
            var row = counted.stream().filter(c -> c.organization().equals(org)
                    && c.shipment().equals(file.shipment()) && c.obligation().equals(file.obligation())).findFirst().orElseThrow();
            if (file.shipmentControls().held()) {
                assertEquals(0, jdbc.queryForObject("""
                        SELECT count(*) FROM finance.freight_transaction WHERE organization_id=? AND obligation_id=?
                        """, Integer.class, org, row.freight()));
                continue;
            }
            assertNull(eligible.put(row.shipment(), row.collectedVnd()));
            var proof = file.balance();
            var doc = proof.document();
            assertEquals(row.bookedFreightVnd(), proof.charge());
            long due = Math.subtractExact(Math.subtractExact(proof.charge(), proof.paid()), proof.deducted());
            assertTrue(due > 0);
            // The review reference is the committed BALANCE receipt, its revision the source version.
            var review = jdbc.queryForObject("""
                    SELECT b.id FROM finance.cod_review_evidence b JOIN finance.cod_reconciliation_line l
                      ON l.obligation_id=b.obligation_id AND l.shipment_id=b.shipment_id
                    WHERE b.organization_id=? AND b.shipment_id=? AND b.obligation_id=? AND b.business_date=?
                      AND b.kind='BALANCE' AND b.revision=3 AND b.environment='TEST' AND b.policy_version='DEC-19'
                      AND b.source_id=? AND b.source_version=? AND b.id=?
                      AND l.period_id=? AND l.outcome='MATCHED'
                    """, UUID.class, org, row.shipment(), row.obligation(), day,
                    doc.id(), doc.version(), balanceReceipts.get(row.shipment()), period);
            var binding = duties.freight(row.shipment());
            assertEquals(row.freight(), binding.obligation());
            Map<String,Object> command = Map.of("reviewId", review, "reviewRevision", doc.version());
            String path = "freight/" + row.freight() + "/";
            var receipt = tools.post("freight", path + "approve", command, binding.originalKey(), 200);
            assertTrue(receipt.equals(tools.post("freight", path + "receipt", command, binding.originalKey(), 200)));
            assertEquals(Long.toString(due), receipt.get("approvedVnd").stringValue());
            assertEquals(doc.version(), receipt.get("revision").longValue());
            assertNull(deductions.put(row.freight(), receipt));
            gross = Math.addExact(gross, row.collectedVnd());
            freight = Math.addExact(freight, due);
        }
        assertEquals(2, eligible.size());
        assertEquals(2, deductions.size());
        assertEquals(691356L, gross);
        long net = Math.subtractExact(gross, freight);
        assertTrue(net > 0);
        Map<String,Object> date = Map.of("businessDate", day.toString());
        var preview = tools.post("closer", "settlements/preview", date, null, 200);
        assertEquals(period, id(preview, "periodId"));
        assertEquals(day.toString(), preview.get("businessDate").stringValue());
        assertEquals(2, preview.get("shipmentCount").intValue());
        assertEquals(2, preview.get("deductionCount").intValue());
        money(preview, gross, freight, net);
        String digest = preview.get("sourceDigest").stringValue();
        assertTrue(digest.matches("[0-9a-f]{64}"));
        var prepared = command(tools, "preparer", "prepare", duties.prepareKey(),
                Map.of("businessDate", day.toString(), "periodId", period, "sourceDigest", digest), "PREPARED", net);
        var settlement = id(prepared, "settlementId");
        assertEquals(List.of(settlement), jdbc.queryForList("""
                SELECT settlement_id FROM finance.cod_settlement
                 WHERE period_id=? AND organization_id=? AND source_digest=decode(?,'hex')
                   AND item_count=2 AND deduction_count=2 AND gross_vnd=? AND deductions_vnd=?
                """, UUID.class, period, org, digest, gross, freight));
        var history = tools.post("closer", "settlements/history", date, null, 200);
        assertEquals(digest, history.get("sourceDigest").stringValue());
        assertEquals(settlement, id(history, "settlementId"));
        var approved = command(tools, "approver", "approve", duties.approveKey(),
                Map.of("settlementId", settlement, "previousId", id(prepared, "receiptId"), "revision", 1,
                        "sourceDigest", history.get("sourceDigest").stringValue()), "APPROVED", net);
        assertEquals(settlement, id(approved, "settlementId"));
        var approval = id(approved, "receiptId");
        Map<String,Object> payout = Map.of("settlementId", settlement, "previousId", approval, "revision", 2,
                "sourceDigest", digest);
        var intent = command(tools, "payer", "payout", duties.payoutKey(), payout, "PAYOUT_REQUESTED", net);
        assertEquals(settlement, id(intent, "settlementId"));
        var attempt = id(intent, "receiptId");
        var paid = lookup(tools, "payer", "PAYOUT", duties.payoutKey(), payout);
        assertEquals("SUCCEEDED", paid.get("stage").stringValue());
        assertEquals(settlement, id(paid, "settlementId"));
        assertEquals(attempt, id(paid, "receiptId"));
        assertEquals(Long.toString(net), paid.get("netVnd").stringValue());
        var result = id(paid, "resultReceipt");
        assertTrue(paid.equals(lookup(tools, "payer", "PAYOUT", duties.payoutKey(), payout)));
        var finalHistory = tools.post("closer", "settlements/history", date, null, 200);
        assertEquals(digest, finalHistory.get("sourceDigest").stringValue());
        assertEquals(settlement, id(finalHistory, "settlementId"));
        assertEquals(period, id(finalHistory, "periodId"));
        money(finalHistory, gross, freight, net);
        for (var shipment : finalHistory.get("shipments")) {
            var amount = eligible.remove(id(shipment, "shipmentId"));
            assertNotNull(amount);
            assertEquals(amount.toString(), shipment.get("amountVnd").stringValue());
        }
        assertTrue(eligible.isEmpty());
        for (var deduction : finalHistory.get("deductions")) {
            var prior = deductions.remove(id(deduction, "chargeId"));
            assertNotNull(prior);
            assertEquals(id(prior, "id"), id(deduction, "evidenceId"));
            assertEquals(prior.get("revision").longValue(), Long.parseLong(deduction.get("version").stringValue()));
            assertEquals(prior.get("approvedVnd").stringValue(), deduction.get("amountVnd").stringValue());
        }
        assertTrue(deductions.isEmpty());
        var events = finalHistory.get("events");
        assertEquals(4, events.size());
        assertEquals(id(prepared, "receiptId"), id(events.get(0), "reference"));
        assertEquals(approval, id(events.get(1), "reference"));
        assertEquals(attempt, id(events.get(2), "reference"));
        assertEquals(result, id(events.get(3), "resultReceipt"));
        assertEquals(List.of("PREPARED", "APPROVED", "PAYOUT_REQUESTED", "SUCCEEDED"), jdbc.queryForList("""
                SELECT kind FROM finance.cod_settlement_event WHERE settlement_id=? ORDER BY revision
                """, String.class, settlement));
        assertEquals(List.of(result), jdbc.queryForList("""
                SELECT id FROM finance.cod_simulated_payout_receipt
                 WHERE organization_id=? AND settlement_id=? AND attempt_id=? AND original_key=?
                   AND amount_vnd=? AND outcome='SUCCEEDED'
                """, UUID.class, org, settlement, attempt, duties.payoutKey(), net));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM finance.cod_simulated_payout_receipt WHERE settlement_id=?
                """, Integer.class, settlement));
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                SELECT count(*)=2 AND count(DISTINCT charge_id)=2 AND count(DISTINCT evidence_id)=2
                       AND sum(approved_vnd)=? FROM finance.cod_settlement_deduction WHERE settlement_id=?
                """, Boolean.class, freight, settlement));
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                SELECT count(*)=2 AND count(DISTINCT i.shipment_id)=2 AND sum(i.amount_vnd)=?
                  FROM finance.cod_settlement_item i
                  JOIN finance.cod_reconciliation_line l ON l.period_id=i.period_id
                      AND l.obligation_id=i.obligation_id AND l.shipment_id=i.shipment_id
                 WHERE i.settlement_id=? AND i.period_id=? AND i.included AND l.outcome='MATCHED'
                """, Boolean.class, gross, settlement, period));
        return settlement;
    }

    private static JsonNode command(BatchFinanceHttp tools, String role, String path, UUID key,
                                    Map<String,Object> body, String stage, long net) throws Exception {
        var receipt = tools.post(role, "settlements/" + path, body, key, 200);
        assertEquals(stage, receipt.get("stage").stringValue());
        assertEquals(Long.toString(net), receipt.get("netVnd").stringValue());
        // The separate simulator posts and reconciles after the intent commits but before the HTTP reply.
        if (!path.equals("payout"))
            assertTrue(receipt.equals(lookup(tools, role, path.toUpperCase(java.util.Locale.ROOT), key, body)));
        return receipt;
    }

    private static JsonNode lookup(BatchFinanceHttp tools, String role, String action, UUID key,
                                   Map<String,Object> body) throws Exception {
        var original = new HashMap<>(body);
        original.put("action", action);
        return tools.post(role, "settlements/receipt", original, key, 200);
    }

    private static UUID id(JsonNode row, String name) { return UUID.fromString(row.get(name).stringValue()); }

    private static void money(JsonNode row, long gross, long freight, long net) {
        assertEquals(Long.toString(gross), row.get("grossVnd").stringValue());
        assertEquals(Long.toString(freight), row.get("deductionsVnd").stringValue());
        assertEquals(Long.toString(net), row.get("netVnd").stringValue());
    }
}

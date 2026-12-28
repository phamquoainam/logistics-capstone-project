package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.CommittedRemittance;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.DocumentReference;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.ReviewedSources;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import static org.junit.jupiter.api.Assertions.*;

/** BL-501 uses the original FIN-03 receipts and independently reviewed files on the same TEST host. */
final class BatchReconciliationHttp {
    private BatchReconciliationHttp() {}

    static Map<UUID,UUID> execute(BatchFinanceHttp tools, BatchFinanceDuties duties, JdbcTemplate jdbc,
                        List<CommittedRemittance> counted, List<ReviewedSources> files,
                        LocalDate day, Runnable advance) throws Exception {
        assertEquals(3, counted.size());
        assertEquals(3, files.size());
        var org = counted.getFirst().organization();
        var held = files.stream().filter(f -> f.shipmentControls().held()).toList();
        assertEquals(1, held.size());
        var blocked = held.getFirst().obligation();
        var organization = files.getFirst().organizationControls().document();
        var balances = new java.util.HashMap<UUID,UUID>();
        for (var file : files) {
            assertEquals(day, file.day());
            var control = file.shipmentControls().document();
            assertEquals(2, record(tools, "review-evidence", duties.review(control.id()), control).get("revision").intValue());
            // V98.7 forbids a BALANCE following an active hold.
            if (!file.shipmentControls().held()) {
                var balance = file.balance().document();
                var result = record(tools, "review-evidence", duties.review(balance.id()), balance);
                assertEquals(3, result.get("revision").intValue());
                assertNull(balances.put(file.shipment(), UUID.fromString(result.get("id").stringValue())));
            }
            assertEquals(file.shipmentControls().held(),
                    record(tools, "controls", duties.control(control.id()), control).get("blocked").booleanValue());
        }
        assertFalse(record(tools, "controls", duties.control(organization.id()), organization).get("blocked").booleanValue());
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE kind='CONTROL')=3 AND count(*) FILTER (WHERE kind='BALANCE')=2
                   AND count(*) FILTER (WHERE kind='BALANCE' AND obligation_id=?)=0
                FROM finance.cod_review_evidence WHERE organization_id=? AND business_date=?
                """, Boolean.class, blocked, org, day));

        var preview = tools.post("closer", "reconciliation/preview", Map.of("businessDate", day.toString()), null, 200);
        assertEquals(day.toString(), preview.get("businessDate").stringValue());
        assertEquals(3, preview.get("lineCount").intValue());
        assertEquals(2, preview.get("matchedCount").intValue());
        assertEquals("691356", preview.get("matchedVnd").stringValue());
        var digest = preview.get("snapshotDigest").stringValue();
        Map<String,Object> command = Map.of("businessDate", day.toString(), "snapshotDigest", digest);
        var key = duties.closeKey();
        var denied = tools.post("closer", "reconciliation/close", command, key, 409);
        assertEquals("RECONCILIATION_ORIGINAL_CONFLICT", denied.get("code").stringValue());
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                SELECT finance.e_test_business_now(?) < ((?::date+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
                    AND NOT EXISTS (SELECT FROM finance.cod_reconciliation_period WHERE organization_id=? AND business_date=?)
                """, Boolean.class, org, day, org, day));
        advance.run();
        var closed = tools.post("closer", "reconciliation/close", command, key, 200);
        assertTrue(closed.equals(tools.post("closer", "reconciliation/receipt", command, key, 200)));
        assertEquals(3, closed.get("lineCount").intValue());
        assertEquals("691356", closed.get("matchedVnd").stringValue());
        var period = UUID.fromString(closed.get("periodId").stringValue());
        assertEquals(List.of(period), jdbc.queryForList("""
                SELECT id FROM finance.cod_reconciliation_period WHERE organization_id=? AND business_date=?
                    AND original_key=? AND snapshot_digest=decode(?,'hex') AND closed_at>=ends_at
                    AND policy_version='DEC-19' AND line_count=3 AND matched_vnd=691356
                """, UUID.class, org, day, key, digest));
        for (var item : counted) {
            assertEquals(345678L, item.collectedVnd());
            assertEquals(List.of(item.obligation().equals(blocked) ? "FINANCIAL_HOLD" : "MATCHED"),
                    jdbc.queryForList("""
                        SELECT CASE WHEN outcome='EXCLUDED' THEN exclusion_reason ELSE outcome END
                        FROM finance.cod_reconciliation_line WHERE period_id=? AND obligation_id=? AND shipment_id=?
                            AND collection_id=? AND request_id=? AND count_receipt_id=?
                            AND expected_vnd=? AND collected_vnd=expected_vnd AND accepted_vnd=expected_vnd
                        """, String.class, period, item.obligation(), item.shipment(), item.collection(),
                            item.request(), item.countReceipt(), item.collectedVnd()));
        }
        assertEquals(2, balances.size());
        return Map.copyOf(balances);
    }

    private static JsonNode record(BatchFinanceHttp tools, String route, Binding duty,
                                   DocumentReference document) throws Exception {
        Map<String,Object> body = Map.of("caseId", duty.caseId(), "caseRevision", duty.revision(),
                "evidenceId", document.id(), "evidenceVersion", document.version());
        var path = "reconciliation/" + route;
        var result = tools.post("reviewer", path + "/record", body, duty.originalKey(), 200);
        assertTrue(result.equals(tools.post("reviewer", path + "/receipt", body, duty.originalKey(), 200)));
        return result;
    }
}

package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementHistory;
import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.SettlementFreight;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import static org.junit.jupiter.api.Assertions.*;

/** Compare two separately authorized HTTPS reads. Never pass Finance evidence to the Customer session. */
public final class BatchStatementChecks {
    private BatchStatementChecks() {}

    @FunctionalInterface
    public interface CustomerPost {
        JsonNode post(String path, Map<String,Object> body) throws Exception;
    }

    public static void execute(UUID organization, LocalDate day, JsonNode history,
                               List<FreshCodReviewCoverage.CommittedRemittance> counted, UUID held,
                               CustomerPost customer) throws Exception {
        var paid = readFinance(organization, history);
        assertEquals(day, paid.businessDate());
        assertEquals(CodSettlementHistory.Stage.SUCCEEDED, paid.events().getLast().stage());
        assertEquals(2, paid.shipments().size());
        assertEquals(2, paid.deductions().size());
        assertEquals(691356L, paid.grossVnd());
        assertTrue(paid.deductionsVnd() > 0 && paid.netVnd() > 0);
        // FIN-06 covers only the two approved freight deductions, never the held shipment or an org-wide debt.
        assertEquals(new SettlementFreight(0, 0, paid.deductionsVnd(), 0), SettlementFreight.history(paid));

        var path = "/api/v1/customer/organizations/" + organization + "/cod-statements/";
        var list = customer.post(path + "list", Map.of("businessDate", day.toString()));
        assertTrue(list.isArray());
        assertEquals(1, list.size());
        var summary = list.get(0);
        assertEquals(Set.of("organization","settlement","businessDate","grossVnd","deductionsVnd","netVnd","payment"),
                summary.propertyNames());
        assertEquals(organization, id(summary, "organization"));
        assertEquals(paid.settlement(), id(summary, "settlement"));
        assertEquals(day.toString(), summary.get("businessDate").stringValue());
        assertEquals("PAID", summary.get("payment").stringValue());
        for (var amount : Set.of("grossVnd","deductionsVnd","netVnd"))
            assertEquals(history.get(amount).stringValue(), summary.get(amount).stringValue());

        var detail = customer.post(path + "detail", Map.of("settlementId", paid.settlement().toString()));
        assertEquals(Set.of("summary","shipments","deductions"), detail.propertyNames());
        assertTrue(summary.equals(detail.get("summary")));
        var shipments = new HashMap<UUID,Long>();
        var deductions = new HashMap<UUID,Long>();
        paid.shipments().forEach(s -> shipments.put(s.shipment(), s.amountVnd()));
        paid.deductions().forEach(d -> deductions.put(d.charge(), d.amountVnd()));
        assertEquals(3, counted.size());
        assertEquals(3, counted.stream().map(item -> item.shipment()).distinct().count());
        assertFalse(shipments.containsKey(held));
        for (var item : counted) {
            assertEquals(organization, item.organization());
            var shipment = item.shipment();
            var progress = customer.post(path + "shipment", Map.of("shipment", shipment.toString()));
            assertEquals(Set.of("organization","shipment","amountVnd","collected","remitted",
                    "reconciliation","settlement","businessDate","payment"), progress.propertyNames());
            assertEquals(organization, id(progress,"organization"));
            assertEquals(shipment, id(progress,"shipment"));
            assertEquals(Long.toString(item.collectedVnd()), progress.get("amountVnd").stringValue());
            assertTrue(progress.get("collected").booleanValue());
            assertTrue(progress.get("remitted").booleanValue());
            if (shipment.equals(held)) {
                assertEquals("HOLD", progress.get("reconciliation").stringValue());
                for (var field : Set.of("settlement","businessDate","payment")) assertTrue(progress.get(field).isNull());
            } else {
                assertEquals(item.collectedVnd(), shipments.get(shipment));
                assertEquals("MATCHED", progress.get("reconciliation").stringValue());
                for (var field : Set.of("settlement","businessDate","payment"))
                    assertEquals(summary.get(field), progress.get(field));
            }
        }
        checkItems(detail.get("shipments"), shipments);
        checkItems(detail.get("deductions"), deductions);
    }

    private static void checkItems(JsonNode rows, Map<UUID,Long> expected) {
        assertTrue(rows.isArray());
        assertEquals(expected.size(), rows.size());
        for (var row : rows) {
            assertEquals(Set.of("reference","amountVnd"), row.propertyNames());
            assertEquals(expected.remove(id(row, "reference")), Long.valueOf(row.get("amountVnd").stringValue()));
        }
        assertTrue(expected.isEmpty());
    }

    // Use the exact history returned after independent payout verification. No preview or inferred event.
    private static CodSettlementHistory.History readFinance(UUID org, JsonNode history) {
        var shipments = new ArrayList<MerchantCodStatement.Shipment>();
        var deductions = new ArrayList<CodSettlementHistory.Deduction>();
        var events = new ArrayList<CodSettlementHistory.Event>();
        for (var row : history.get("shipments"))
            shipments.add(new MerchantCodStatement.Shipment(id(row,"shipmentId"), number(row,"amountVnd")));
        for (var row : history.get("deductions"))
            deductions.add(new CodSettlementHistory.Deduction(id(row,"chargeId"), id(row,"evidenceId"),
                    number(row,"version"), number(row,"amountVnd")));
        for (var row : history.get("events"))
            events.add(new CodSettlementHistory.Event(id(row,"reference"),
                    CodSettlementHistory.Stage.valueOf(row.get("stage").stringValue()),
                    Instant.parse(row.get("recordedAt").stringValue()),
                    row.hasNonNull("resultReceipt") ? id(row,"resultReceipt") : null));
        return new CodSettlementHistory.History(org, id(history,"periodId"), id(history,"settlementId"),
                LocalDate.parse(history.get("businessDate").stringValue()), shipments, deductions,
                number(history,"grossVnd"), number(history,"deductionsVnd"), number(history,"netVnd"),
                events, history.get("sourceDigest").stringValue());
    }

    private static long number(JsonNode row, String field) { return Long.parseLong(row.get(field).stringValue()); }
    private static UUID id(JsonNode row, String field) { return UUID.fromString(row.get(field).stringValue()); }
}

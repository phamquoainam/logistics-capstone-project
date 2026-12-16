// Isolated source-mode test. No application context, persistence, HTTP or credential handling.
import com.elogistic.backend.orders.api.ShippingDrafts;
import com.elogistic.backend.orders.internal.application.BusinessCsv;
import com.elogistic.backend.orders.internal.domain.ShippingPreparation;
import com.elogistic.backend.pricing.api.PilotQuotes;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy;
import com.elogistic.backend.pricing.internal.domain.RoadTariffCalculation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

class CheckInputs {
    // Fixed V20 test vector, never an effective tariff lookup or a route mapping.
    static final PilotQuotes.Rules ROAD = new PilotQuotes.Rules("ARGO-ROAD-TARIFF-1",
            25000, 3000, 38000, 5000, 500, 5000, 5, 20000, 1000, 2000, 900, "SIMULATION_NOT_TAX_INVOICE");
    static final Instant START = Instant.parse("2026-11-01T15:20:48Z");
    static final ObjectMapper JSON = new ObjectMapper();

    static String escape(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    static void checkPricing(String ref, List<ShippingDrafts.Parcel> items) {
        var parcels = items.stream().map(p -> new PilotQuotes.Parcel(
                p.weightGrams(), p.lengthMm(), p.widthMm(), p.heightMm())).toList();
        for (String zone : List.of("INTRA", "INTER")) {
            List<PilotQuotes.Line> lines;
            try {
                lines = RoadTariffCalculation.calculate(ROAD, zone, parcels);
            } catch (IllegalArgumentException outsidePilot) {
                System.out.println(ref + " " + zone + " OUTSIDE_D1");
                continue;
            }
            long total = lines.stream().mapToLong(PilotQuotes.Line::feeVnd).sum();
            Instant end = START.plusSeconds(ROAD.ttlSeconds());
            if (!QuoteSnapshotPolicy.valid(ROAD, zone, START, end, parcels, lines, total, ROAD.taxTreatment())
                    || QuoteSnapshotPolicy.valid(ROAD, zone, START, end, parcels, lines, total + 1, ROAD.taxTreatment())
                    || QuoteSnapshotPolicy.valid(ROAD, zone, START, end.plusSeconds(1), parcels, lines, total, ROAD.taxTreatment()))
                throw new AssertionError(ref);
            System.out.println(ref + " " + zone + " " + total);
        }
    }

    public static void main(String[] args) throws Exception {
        // Existing MER-04 test contacts only. No address or contact leaves the process.
        var location = new ShippingDrafts.Address("VN", "Synthetic area", "Synthetic locality", "Synthetic street");
        var sender = new ShippingDrafts.Contact("Synthetic sender", "0901234567", location);
        var recipient = new ShippingDrafts.Contact("Synthetic recipient", "+84901234567", location);
        var csv = new StringBuilder(String.join(",", BusinessCsv.HEADERS)).append("\r\n");
        var imports = new ArrayList<ShippingDrafts.Input>();
        for (var row : JSON.readTree(System.in.readAllBytes())) {
            String ref = row.get("reference").asString();
            var items = new ArrayList<ShippingDrafts.Parcel>();
            for (var p : row.get("parcels")) {
                // Quantity and declared value are test parameters only, never derived from COD.
                items.add(new ShippingDrafts.Parcel(p.get("description").asString(), 1,
                        p.get("weightGrams").asLong(), p.get("lengthMm").asLong(),
                        p.get("widthMm").asLong(), p.get("heightMm").asLong(), 0));
            }
            var normalized = ShippingPreparation.normalize(
                    new ShippingDrafts.Input(ref, null, sender, recipient, items));
            checkPricing(ref, normalized.parcels());
            if ("MER-04".equals(row.get("inputPath").asString())) {
                imports.add(normalized);
                var cells = List.of("CSV", ref, sender.name(), sender.phone(), "VN",
                        location.administrativeArea(), location.locality(), location.addressLine(),
                        recipient.name(), recipient.phone(), "VN", location.administrativeArea(),
                        location.locality(), location.addressLine(), JSON.writeValueAsString(items), ref, "");
                csv.append(cells.stream().map(CheckInputs::escape).collect(Collectors.joining(","))).append("\r\n");
            }
        }
        if (!imports.isEmpty()) {
            var facility = UUID.randomUUID();
            var rows = BusinessCsv.parse(facility, csv.toString());
            if (rows.size() != imports.size()) throw new AssertionError("import count");
            for (int i = 0; i < rows.size(); i++) {
                var r = rows.get(i);
                if (!"VALID".equals(r.state()) || !facility.equals(r.input().facilityId())
                        || !imports.get(i).equals(r.input().shipping())
                        || !imports.get(i).reference().equals(r.input().sourceOrderReference()))
                    throw new AssertionError("MER-04 " + i);
            }
            String repeated = csv + csv.substring(csv.indexOf("\r\n") + 2);
            if (!BusinessCsv.parse(facility, repeated).stream().allMatch(r -> "INVALID".equals(r.state())
                    && r.errors().stream().anyMatch(e -> "DUPLICATE_SOURCE_KEY".equals(e.code()))))
                throw new AssertionError("duplicate source");
        }
        System.out.println("MER-04 " + imports.size());
    }
}

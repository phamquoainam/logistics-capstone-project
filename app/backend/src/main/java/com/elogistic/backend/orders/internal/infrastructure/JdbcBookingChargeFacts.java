package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.BookingChargeFacts;
import com.elogistic.backend.pricing.api.BusinessQuotes;
import com.elogistic.backend.pricing.api.PilotQuotes;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** Orders owns the stored Booking snapshot. No joins against private Pricing/Finance tables. */
public final class JdbcBookingChargeFacts implements BookingChargeFacts {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    public JdbcBookingChargeFacts(DataSource source, boolean enabled) {
        this.source = Objects.requireNonNull(source); jdbc = new JdbcTemplate(source); this.enabled = enabled;
    }
    @Override public Snapshot get(Access access, Binding binding) {
        Object physical = TransactionSynchronizationManager.getResource(source);
        if (!enabled || access == null || !TransactionSynchronizationManager.isActualTransactionActive()
                || !(physical instanceof ConnectionHolder)) throw unavailable();
        access.requireCurrent(physical);
        if (binding == null || binding.shipmentId() == null || binding.quoteId() == null || binding.amountVnd() < 1
                || binding.ownerType() == null || !Set.of("PERSONAL", "BUSINESS").contains(binding.ownerType())
                || ("PERSONAL".equals(binding.ownerType()) ? binding.organizationId() != null || binding.facilityId() != null : binding.organizationId() == null))
            throw unavailable();
        var rows = jdbc.query("SELECT code,CAST(quote_snapshot AS VARCHAR) FROM orders.pilot_shipment "
            + "WHERE id=? AND owner_type=? AND quote_id=? AND total_vnd=? "
            + "AND (organization_id=? OR (organization_id IS NULL AND CAST(? AS uuid) IS NULL)) "
            + "AND (facility_id=? OR (facility_id IS NULL AND CAST(? AS uuid) IS NULL))",
            (r, n) -> snapshot(r.getString(1), r.getString(2), binding), binding.shipmentId(), binding.ownerType(),
            binding.quoteId(), binding.amountVnd(), binding.organizationId(), binding.organizationId(), binding.facilityId(), binding.facilityId());
        if (rows.size() != 1) throw unavailable();
        access.requireCurrent(physical);
        return rows.getFirst();
    }
    @Override public boolean cancelledBeforeService(Access access, Binding binding) {
        Object physical = TransactionSynchronizationManager.getResource(source);
        if (!enabled || access == null || binding == null || !TransactionSynchronizationManager.isActualTransactionActive()
                || !(physical instanceof ConnectionHolder)) throw unavailable();
        access.requireCurrent(physical);
        boolean present = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT to_regclass('orders.shipment_action_revision') IS NOT NULL", Boolean.class));
        boolean cancelled = present && Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT FROM orders.shipment_action_revision a
                JOIN orders.pilot_shipment s ON s.id=a.shipment_id
                WHERE s.id=? AND s.quote_id=? AND s.owner_type=? AND s.total_vnd=?
                  AND s.organization_id IS NOT DISTINCT FROM ? AND s.facility_id IS NOT DISTINCT FROM ?
                  AND a.kind='CANCEL' AND a.decision='CANCELLED' AND a.revision=1
                  AND a.recorded_at BETWEEN s.created_at AND clock_timestamp()
                  AND NOT EXISTS (SELECT FROM orders.pilot_tracking_event e WHERE e.shipment_id=s.id
                      AND e.event_type='CARRIER_ACCEPTED_AT_STATION'))
            """, Boolean.class, binding.shipmentId(), binding.quoteId(), binding.ownerType(), binding.amountVnd(),
            binding.organizationId(), binding.facilityId()));
        access.requireCurrent(physical);
        return cancelled;
    }

    private static Snapshot snapshot(String code, String raw, Binding binding) {
        try {
            UUID id, contract = null; Long version = null;
            String tariff, tax; long total; List<PilotQuotes.Line> lines;
            if ("PERSONAL".equals(binding.ownerType())) {
                var quote = JSON.readValue(raw, PilotQuotes.Quote.class);
                id = quote.id(); tariff = quote.tariffVersion(); tax = quote.taxTreatment(); total = quote.totalVnd(); lines = quote.feeLines();
            } else {
                var quote = JSON.readValue(raw, BusinessQuotes.Quote.class);
                if (!binding.organizationId().equals(quote.organizationId()) || !Objects.equals(binding.facilityId(), quote.facilityId())) throw unavailable();
                id = quote.id(); tariff = quote.tariffVersion(); tax = quote.taxTreatment(); total = quote.totalVnd(); lines = quote.feeLines();
                contract = quote.contractId(); version = quote.contractVersion();
                if (contract == null || version < 1) throw unavailable();
            }
            if (!binding.quoteId().equals(id) || binding.amountVnd() != total || code == null || code.isBlank()
                    || tariff == null || tariff.isBlank() || !"SIMULATION_NOT_TAX_INVOICE".equals(tax)
                    || lines.isEmpty() || lines.size() > 100) throw unavailable();
            long sum = 0;
            for (int i = 0; i < lines.size(); i++) {
                var line = lines.get(i);
                if (line.parcelNumber() != i + 1 || line.actualGrams() < 1 || line.chargeableGrams() < line.actualGrams() || line.feeVnd() < 1) throw unavailable();
                sum = Math.addExact(sum, line.feeVnd());
            }
            if (sum != total) throw unavailable();
            return new Snapshot(code, id, tariff, contract, version,
                lines.stream().map(l -> new Line(l.parcelNumber(), l.actualGrams(), l.chargeableGrams(), l.feeVnd())).toList(), total, tax);
        } catch (RuntimeException invalid) { throw unavailable(); }
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("BOOKING_CHARGE_SNAPSHOT_UNAVAILABLE"); }
}

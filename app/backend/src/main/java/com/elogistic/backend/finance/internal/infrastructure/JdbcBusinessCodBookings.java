package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.BusinessObligations.CodBookings;
import com.elogistic.backend.finance.api.BusinessObligations.FreshCodProof;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierCodCollections.Terms;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Insert only in the original fresh Booking transaction. V91 checks the complete
 * Booking at commit. Replay must resolve the original receipt before this point. */
public final class JdbcBusinessCodBookings implements CodBookings {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;

    public JdbcBusinessCodBookings(DataSource source, String environment) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.environment = environment;
    }

    @Override
    public Terms recordFresh(FreshCodProof proof) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment))) throw unavailable();
        var tx = new CodTransaction(source, true);
        var reference = new Reference(UUID.randomUUID(), 1);
        var captured = proof.requireCurrent(tx.requireCurrent(), reference);
        if (captured == null || !environment.equals(captured.environment())) throw unavailable();
        var terms = new Terms(reference, captured.shipmentId(), captured.quoted(),
                captured.policyVersion(), captured.parcelIds());
        tx.requireCurrent();
        int count = jdbc.update("""
            INSERT INTO finance.cod_obligation
                (id,revision,shipment_id,quote_id,organization_id,booking_operation_key,
                 environment,policy_version,amount_vnd,currency)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """, reference.id(), reference.version(), terms.shipmentId(), captured.quoteId(),
            captured.organizationId(), captured.operationKey(), environment, terms.policyVersion(),
            terms.expected().minorUnits(), terms.expected().currency());
        if (count != 1 || !captured.equals(proof.requireCurrent(tx.requireCurrent(), reference))) throw unavailable();
        tx.requireCurrent();
        return terms;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_FRESH_BOOKING_UNAVAILABLE");
    }
}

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
    private final boolean unified;
    private final java.util.Optional<FreshCoverage> coverage;

    /** TEST composition only. The issuing source keeps its own guards through commit.
     * No request flag, authority or evidence is accepted from a Customer. */
    @FunctionalInterface
    public interface FreshCoverage {
        void bind(Object resource, UUID organization, UUID shipment, UUID obligation);
        default void bindBooking(Object resource, UUID organization, Terms terms) {
            bind(resource,organization,terms.shipmentId(),terms.obligation().id());
        }
    }

    public JdbcBusinessCodBookings(DataSource source, String environment) {
        this(source,environment,java.util.Optional.empty());
    }

    public JdbcBusinessCodBookings(DataSource source, String environment, java.util.Optional<FreshCoverage> coverage) {
        this(source, environment, coverage, false);
    }

    public JdbcBusinessCodBookings(DataSource source, String environment,
            java.util.Optional<FreshCoverage> coverage, boolean unified) {
        this.coverage=Objects.requireNonNull(coverage);
        this.unified=unified;
        if (unified && coverage.isEmpty()) throw unavailable();
        if (coverage.isPresent() && !"TEST".equals(environment)) throw unavailable();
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
        if (!unified && captured.personalAccountId() != null) throw unavailable();
        UUID beneficiary = unified ? CodBeneficiaries.bindFresh(jdbc, captured) : captured.organizationId();
        int count = jdbc.update("""
            INSERT INTO finance.cod_obligation
                (id,revision,shipment_id,quote_id,organization_id,booking_operation_key,
                 environment,policy_version,amount_vnd,currency)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """, reference.id(), reference.version(), terms.shipmentId(), captured.quoteId(),
            beneficiary, captured.operationKey(), environment, terms.policyVersion(),
            terms.expected().minorUnits(), terms.expected().currency());
        var holder=tx.requireCurrent();
        try {
            if (count!=1) throw unavailable();
            coverage.ifPresent(issuer -> {
                issuer.bindBooking(holder,beneficiary,terms);
                tx.requireCurrent();
                // A returned callback alone cannot attest that a document was persisted.
                if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT FROM finance.cod_review_evidence
                        WHERE organization_id=? AND shipment_id=? AND obligation_id=?
                          AND kind='COVERAGE' AND revision=1 AND environment='TEST'
                          AND policy_version='DEC-19' AND xmin=pg_current_xact_id()::xid)
                    """,Boolean.class,beneficiary,terms.shipmentId(),reference.id())))
                    throw unavailable();
            });
            if (!captured.equals(proof.requireCurrent(tx.requireCurrent(), reference))) throw unavailable();
            tx.requireCurrent();
            return terms;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_FRESH_BOOKING_UNAVAILABLE");
    }
}

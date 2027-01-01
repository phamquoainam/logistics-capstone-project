package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.BookedLoad;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Scope key for the existing Finance journals. Personal keys are never Organization IDs. */
final class CodBeneficiaries {
    private CodBeneficiaries() {}

    static boolean supported(String policy, String environment) {
        return "BUSINESS_COD_CASH_V1".equals(policy)
                || "TEST".equals(environment) && "PERSONAL_COD_CASH_V1".equals(policy);
    }

    static UUID bindFresh(JdbcTemplate jdbc, BookedLoad booking) {
        // The caller has just persisted the authoritative Shipment. The database rechecks
        // this exact binding, including the booking receipt, before commit.
        jdbc.update("""
            INSERT INTO finance.cod_beneficiary (id, kind, account_id, organization_id)
            SELECT coalesce(organization_id, gen_random_uuid()),
                   CASE owner_type WHEN 'BUSINESS' THEN 'MERCHANT' ELSE 'PERSONAL' END,
                   owner_id, organization_id
              FROM orders.pilot_shipment
             WHERE id=? AND quote_id=? AND xmin=pg_current_xact_id()::xid
               AND owner_type IN ('PERSONAL','BUSINESS')
            ON CONFLICT DO NOTHING
            """, booking.shipmentId(), booking.quoteId());
        if (booking.organizationId() != null)
            return jdbc.queryForObject("""
                    SELECT id FROM finance.cod_beneficiary WHERE kind='MERCHANT' AND organization_id=?
                    """, UUID.class, booking.organizationId());
        return resolve(jdbc, booking);
    }

    static UUID resolve(JdbcTemplate jdbc, BookedLoad booking) {
        if (booking.organizationId() != null) return booking.organizationId();
        return jdbc.queryForObject("""
                SELECT id FROM finance.cod_beneficiary WHERE kind='PERSONAL' AND account_id=?
                """, UUID.class, booking.personalAccountId());
    }
}

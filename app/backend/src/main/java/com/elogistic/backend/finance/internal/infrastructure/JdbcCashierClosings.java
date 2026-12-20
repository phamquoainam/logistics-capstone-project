package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierClosings;
import com.elogistic.backend.finance.api.CashierRemittanceReads.Desk;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceDeliveryEvidence;
import com.elogistic.backend.finance.api.RemittanceHolders;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;

/** With no authorized pending-cash witness, a single uncounted line blocks Web closing. */
public final class JdbcCashierClosings implements CashierClosings {
    private final JdbcRemittanceClosures closures;
    private final RemittanceDeliveryEvidence orders;

    public JdbcCashierClosings(DataSource source, RemittanceDeliveryEvidence orders, String environment) {
        this(source, orders, environment, null);
    }

    public JdbcCashierClosings(DataSource source, RemittanceDeliveryEvidence orders, String environment,
                               RemittanceHolders.Issuer issuer) {
        this.orders = Objects.requireNonNull(orders);
        closures = new JdbcRemittanceClosures(source, environment,
                new JdbcCashierShiftCommands(source, environment).openings(), issuer);
    }

    @Override public Review review(RemittanceAccess access, UUID cashier, Desk desk) {
        return closures.reviewPosted(access, closures.collectionProof(access, orders, cashier, desk.stationId()),
                cashier, desk);
    }

    @Override public Desk confirm(RemittanceAccess access, UUID cashier, Desk desk, UUID key, String fingerprint) {
        return closures.confirmReviewed(access, closures.collectionProof(access, orders, cashier, desk.stationId()),
                cashier, desk, key, fingerprint);
    }

    @Override public Desk receipt(RemittanceAccess access, UUID cashier, Desk desk, UUID key, String fingerprint) {
        return closures.lookupReviewed(access, cashier, desk, key, fingerprint);
    }
}

package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.orders.api.OriginalCodDeliveryReads;
import java.util.Objects;
import java.util.UUID;

/** A committed receipt can outlive the released load. Do not acquire new delivery authority here. */
final class CourierCodRecovery {
    private final CourierSites.CodStations stations;
    private final OriginalReceipts receipts;
    private final OriginalCodDeliveryReads history;

    CourierCodRecovery(CourierSites.CodStations stations, OriginalReceipts receipts, OriginalCodDeliveryReads history) {
        this.stations = Objects.requireNonNull(stations);
        this.receipts = Objects.requireNonNull(receipts);
        this.history = Objects.requireNonNull(history);
    }

    Result recover(CourierDeliveryCompletionCommands.Access admission, UUID station, UUID key) {
        return authorized(admission, station, key, scope -> receipts.recover(scope, key));
    }

    /** Reuse the same exact receipt and current station scope for the post-write readback. */
    <T extends Result> T authorized(CourierDeliveryCompletionCommands.Access admission, UUID station,
                                    UUID key, java.util.function.Function<OriginalAccess, T> work) {
        if (invalid(key) || invalid(station)) throw denied();
        return stations.withStation(admission, station, CourierSites.CodOperation.CONFIRM, proof -> {
            var scope = new ReceiptScope(admission, proof, station, key);
            try {
                T result = work.apply(scope);
                if (result instanceof Recorded recorded) scope.requireReceipt(recorded);
                else if (result != Unavailable.SOURCE_UNAVAILABLE || scope.resource == null) throw denied();
                scope.requireCurrent(scope.resource);
                return result;
            } finally {
                scope.active = false;
            }
        });
    }

    private static boolean invalid(UUID id) { return id == null || id.equals(new UUID(0, 0)); }
    private static SecurityException denied() { return new SecurityException("COD_AUTHORITY_REQUIRED"); }

    private final class ReceiptScope implements OriginalAccess {
        private final CourierDeliveryCompletionCommands.Access admission;
        private final CourierSites.CodStation proof;
        private final UUID courier, site, key;
        private final String environment;
        private final Thread thread = Thread.currentThread();
        private boolean active = true;
        private Object resource;
        private CompletedLoad load;
        private UUID obligation;

        ReceiptScope(CourierDeliveryCompletionCommands.Access admission, CourierSites.CodStation proof,
                     UUID site, UUID key) {
            this.admission = admission;
            this.proof = proof;
            this.site = site;
            this.key = key;
            this.courier = admission.accountId();
            this.environment = admission.environment();
            if (invalid(courier) || !("TEST".equals(environment) || "LOCAL".equals(environment))) throw denied();
        }

        @Override public void requireCurrent(Object bound) {
            if (!active || Thread.currentThread() != thread || bound == null
                    || (resource != null && resource != bound)) throw denied();
            admission.requireCurrent(bound);
            if (!courier.equals(admission.accountId()) || !environment.equals(admission.environment())) throw denied();
            proof.requireCurrent(bound, environment, courier, site, CourierSites.CodOperation.CONFIRM);
            resource = bound;
        }

        @Override public UUID courierId() { requireCurrent(resource); return courier; }
        @Override public UUID siteId() { requireCurrent(resource); return site; }

        @Override public void requireSitePermission(Object bound, UUID actor, UUID station, SitePermission permission) {
            if (!courier.equals(actor) || !site.equals(station) || permission == null) throw denied();
            // CONFIRM proves all five grants together, including those necessary to read the amount.
            requireCurrent(bound);
        }

        @Override public CompletedLoad requireOriginalAttempt(Object bound, UUID attempt, UUID debt) {
            requireCurrent(bound);
            if (invalid(attempt) || invalid(debt) || (obligation != null && !obligation.equals(debt))) throw denied();
            var current = CourierCodDelivery.originalLoad(bound, history, (tx, env, actor, station, group, id) -> {
                if (!environment.equals(env)) throw denied();
                requireCurrent(tx);
            }, courier, site, attempt, debt);
            requireCurrent(bound);
            if (load != null && !load.equals(current)) throw denied();
            obligation = debt;
            load = current;
            return current;
        }

        @Override public void requireReceipt(Recorded receipt) {
            requireCurrent(resource);
            var original = receipt.original();
            if (load == null || !key.equals(original.key()) || !obligation.equals(original.terms().obligation().id())
                    || !load.delivery().equals(original.delivery()) || !load.evidence().equals(original.evidence()))
                throw denied();
        }

        @Override public void requireDelivery(Delivery delivery) { throw denied(); }
        @Override public void requireEvidence(Confirmation confirmation) { throw denied(); }
    }
}

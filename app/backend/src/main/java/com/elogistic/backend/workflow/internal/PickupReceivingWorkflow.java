package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Change;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Exclusive;
import com.elogistic.backend.dispatch.api.PickupStationReceiving;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.*;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.PickupRequestReads.Purpose;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Called inside OperationalStaffAdmission.execute. Only expose the result after the owning transaction commits. */
public final class PickupReceivingWorkflow {
    private final OperationalStaffAdmission admission;
    private final PickupStationReceiving receiving;
    private final CarrierNetworkReads network;
    private final Change change;

    public PickupReceivingWorkflow(OperationalStaffAdmission admission, PickupStationReceiving receiving,
                                   CarrierNetworkReads network, Change change) {
        this.admission = Objects.requireNonNull(admission);
        this.receiving = Objects.requireNonNull(receiving);
        this.network = Objects.requireNonNull(network);
        this.change = Objects.requireNonNull(change);
    }

    public Page pending(Context context, UUID site, UUID after, int limit) {
        try (var clerk = new Clerk(context)) { return receiving.pending(clerk, site, after, limit); }
    }

    public Detail detail(Context context, UUID site, UUID proofId) {
        try (var clerk = new Clerk(context)) { return receiving.detail(clerk, site, proofId); }
    }

    public Receipt receipt(Context context, UUID site, UUID proofId) {
        try (var clerk = new Clerk(context)) { return receiving.receipt(clerk, site, proofId); }
    }

    public Scanned scan(Context context, UUID key, Selection selected, Binding parcel, String barcode) {
        try (var clerk = new Writer(context, selected)) {
            return receiving.scan(clerk, key, selected, parcel, barcode);
        }
    }

    public Receipt confirm(Context context, UUID key, Selection selected, List<UUID> scanIds) {
        try (var clerk = new Receiver(context, selected)) {
            return receiving.confirm(clerk, key, selected, scanIds);
        }
    }

    public Result recover(Context context, UUID key, Selection selected) {
        try (var clerk = new Clerk(context)) { return receiving.recover(clerk, key, selected); }
    }

    private class Clerk implements OpsAccess, AutoCloseable {
        private final Context context;
        private final Thread issuer = Thread.currentThread();
        private boolean closed;

        Clerk(Context context) {
            this.context = context;
            check();
        }
        private void requireOpen() {
            if (closed || issuer != Thread.currentThread()) throw new ScopeChanged();
        }
        private void check() {
            requireOpen();
            admission.requireCurrent(context);
        }
        @Override public UUID accountId() { check(); return context.actor().accountId(); }
        @Override public UUID requestId() { check(); return context.requestId(); }
        @Override public UUID sessionId() { check(); return context.sessionId(); }
        @Override public long securityVersion() { check(); return context.actor().securityVersion(); }
        @Override public void requireCurrent(Object resource) {
            requireOpen();
            if (resource == null) throw new ScopeChanged();
            admission.requireCurrent(context, resource);
        }
        @Override public void close() { closed = true; }
    }

    private class Writer extends Clerk implements Write {
        final Selection selected;
        private Object resource;
        private Exclusive exclusive;

        Writer(Context context, Selection selected) {
            super(context);
            this.selected = Objects.requireNonNull(selected);
        }

        @Override public Exclusive acquire(Object physical, UUID requestId) {
            requireCurrent(physical);
            if (resource != null || !selected.request().id().equals(requestId)) throw new ScopeChanged();
            resource = physical;
            exclusive = change.acquire(physical, requestId);
            locked();
            return id -> {
                if (!selected.request().id().equals(id)) throw new ScopeChanged();
                locked();
                return resource;
            };
        }

        final void locked() {
            requireCurrent(resource);
            if (exclusive == null || exclusive.requireLocked(selected.request().id()) != resource) throw new ScopeChanged();
        }

        @Override public void requireCurrent(Object physical, Purpose purpose, Ref request, UUID site) {
            if (physical != resource || purpose != Purpose.RECEIVING || !selected.request().equals(request)
                    || !selected.station().id().equals(site)) throw new ScopeChanged();
            locked();
        }
    }

    private final class Receiver extends Writer implements Confirmation {
        private String code;
        Receiver(Context context, Selection selected) { super(context, selected); }
        @Override public UUID actorId() { locked(); return accountId(); }
        @Override public void requireCurrent() { locked(); }

        @Override public String stationCode() {
            locked();
            if (code == null) {
                var expected = selected.station();
                var current = network.site(this::locked, expected.id());
                locked();
                if (current == null || !expected.id().equals(current.id()) || expected.version() != current.version()
                        || !"STATION".equals(current.type()) || !"ACTIVE".equals(current.state())
                        || current.code() == null || current.code().isBlank()) throw new ScopeChanged();
                code = current.code();
            }
            return code;
        }
    }
}

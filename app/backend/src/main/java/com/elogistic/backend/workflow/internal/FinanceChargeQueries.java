package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.FinanceChargeReads;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.BookingChargeFacts;
import java.util.*;
import java.util.function.Function;

/** Genuine Identity admission encloses Finance and Orders reads in the same owned transaction. */
public final class FinanceChargeQueries {
    private final FinanceChargesAdmission admission;
    private final StaffRequestContext requests;
    private final FinanceChargeReads charges;
    private final BookingChargeFacts bookings;
    public FinanceChargeQueries(FinanceChargesAdmission admission, StaffRequestContext requests,
            FinanceChargeReads charges, BookingChargeFacts bookings) {
        this.admission = Objects.requireNonNull(admission); this.requests = Objects.requireNonNull(requests);
        this.charges = Objects.requireNonNull(charges); this.bookings = Objects.requireNonNull(bookings);
    }
    public record Detail(FinanceChargeReads.Charge charge, BookingChargeFacts.Snapshot booking) {
        @Override public String toString() { return "FinanceChargeDetail[redacted]"; }
    }
    private <T> T execute(Function<FinanceChargesAdmission.Context, T> work) {
        var request = requests.current();
        if (request == null) throw new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.SESSION_INVALID);
        return admission.execute(request.encodedAccess(), request.requestId(), context -> {
            admission.requireCurrent(context);
            T result = work.apply(context);
            admission.requireCurrent(context);
            return result;
        });
    }
    private FinanceChargeReads.Access access(FinanceChargesAdmission.Context context) {
        return new FinanceChargeReads.Access() {
            public void requireCurrent(Object resource) { admission.requireCurrent(context, resource); }
            public Set<FinanceChargeReads.Scope> scopes() {
                admission.requireCurrent(context);
                Set<FinanceChargeReads.Scope> result = new HashSet<>();
                for (var permission : context.permissions()) if (permission.permission() == FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ)
                    result.add(new FinanceChargeReads.Scope(FinanceChargeReads.Kind.valueOf(permission.scope().kind().name()), permission.scope().id(), permission.scope().organizationId()));
                return Set.copyOf(result);
            }
            public String cursorBinding() {
                admission.requireCurrent(context);
                return context.accountId() + ":" + context.sessionId() + ":" + context.realmId()
                    + ":" + context.environment() + ":" + context.permissionVersion();
            }
            public void require(FinanceChargeReads.Charge charge) {
                admission.requireCurrent(context);
                context.require(new FinanceChargesAdmission.Resource(FinanceChargesAdmission.OwnerType.valueOf(charge.ownerType()),
                    charge.id(),charge.shipmentId(),charge.organizationId(),charge.facilityId()),
                    FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ);
            }
        };
    }
    public FinanceChargeReads.Page list(FinanceChargeReads.Filter filter, String cursor) {
        return execute(context -> charges.list(access(context), filter, cursor));
    }
    public record CurrentDetail(FinanceChargeReads.Charge charge, BookingChargeFacts.Snapshot booking,
                                FinanceChargeReads.Balance balance) {
        @Override public String toString() { return "CurrentCharge[redacted]"; }
    }
    public Detail get(UUID id) {
        var detail = detail(id, false);
        return new Detail(detail.charge(), detail.booking());
    }
    public CurrentDetail current(UUID id) { return detail(id, true); }
    private CurrentDetail detail(UUID id, boolean includeBalance) {
        return execute(context -> {
            var actor = access(context);
            var charge = charges.get(actor, id);
            var binding = new BookingChargeFacts.Binding(charge.shipmentId(), charge.ownerType(), charge.organizationId(),
                charge.facilityId(), charge.quoteId(), charge.amountVnd());
            var snapshot = bookings.get(resource -> admission.requireCurrent(context, resource), binding);
            var balance = includeBalance ? charges.balance(actor, id, bookings.cancelledBeforeService(
                    resource -> admission.requireCurrent(context, resource), binding)).orElse(null) : null;
            // Re-admit the actual Finance row after the collaboration, never turn its DTO into a reusable permit.
            if (!charge.equals(charges.get(actor, id))) throw new FinanceChargeReads.Failure(FinanceChargeReads.Code.SERVICE_UNAVAILABLE);
            return new CurrentDetail(charge, snapshot, balance);
        });
    }
}

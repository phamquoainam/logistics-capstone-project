package com.elogistic.backend.identity.internal.infrastructure;

import java.util.Objects;

/** Bounded existing protected outbox. SMTP outcome never activates an account or issues authority. */
public final class StaffInvitationDeliveryWorker {
    private final JdbcInvitationOutbox outbox;
    private final StaffIdentityPurpose purpose;
    private final SmtpCustomerDelivery transport;
    private final java.util.function.BooleanSupplier available;
    private final boolean recovery;
    public StaffInvitationDeliveryWorker(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport){this(outbox,transport,()->true);}
    public StaffInvitationDeliveryWorker(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,java.util.function.BooleanSupplier available){this(outbox,transport,available,false);}
    public StaffInvitationDeliveryWorker(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,java.util.function.BooleanSupplier available,boolean operations){this(outbox,transport,available,operations?StaffIdentityPurpose.OPERATIONS:StaffIdentityPurpose.SUPPORT);}
    private StaffInvitationDeliveryWorker(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,java.util.function.BooleanSupplier available,StaffIdentityPurpose purpose){this(outbox,transport,available,purpose,false);}
    private StaffInvitationDeliveryWorker(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,java.util.function.BooleanSupplier available,StaffIdentityPurpose purpose,boolean recovery){this.recovery=recovery;this.purpose=purpose;this.outbox=Objects.requireNonNull(outbox);this.transport=Objects.requireNonNull(transport);this.available=Objects.requireNonNull(available);}
    public static StaffInvitationDeliveryWorker pricing(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,java.util.function.BooleanSupplier available){return new StaffInvitationDeliveryWorker(outbox,transport,available,StaffIdentityPurpose.PRICING);}
    public static StaffInvitationDeliveryWorker finance(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,java.util.function.BooleanSupplier available){return new StaffInvitationDeliveryWorker(outbox,transport,available,StaffIdentityPurpose.FINANCE);}
    public static StaffInvitationDeliveryWorker courier(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,java.util.function.BooleanSupplier available){return new StaffInvitationDeliveryWorker(outbox,transport,available,StaffIdentityPurpose.COURIER);}
    public static StaffInvitationDeliveryWorker courierRecovery(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,java.util.function.BooleanSupplier available){return new StaffInvitationDeliveryWorker(outbox,transport,available,StaffIdentityPurpose.COURIER,true);}
    public boolean runOne(){
        if(!available.getAsBoolean())return false;
        var claim=outbox.claim();if(claim.isEmpty())return false;
        var lease=claim.get();JdbcInvitationOutbox.Outcome result;
        try(var delivery=outbox.open(lease)){
            var sent=recovery?transport.sendCourierRecovery(delivery):switch(purpose){case SUPPORT->transport.sendStaffInvitation(delivery);case OPERATIONS->transport.sendOperationsInvitation(delivery);case PRICING->transport.sendPricingInvitation(delivery);case COURIER->transport.sendCourierInvitation(delivery);case FINANCE->transport.sendFinanceInvitation(delivery);};
            result=switch(sent.kind()){case ACCEPTED_BY_PROVIDER->JdbcInvitationOutbox.Outcome.SENT;case TRANSIENT_FAILURE->JdbcInvitationOutbox.Outcome.TRANSIENT_FAILURE;default->JdbcInvitationOutbox.Outcome.PERMANENT_FAILURE;};
        }
        outbox.complete(lease,result);return true;
    }
}

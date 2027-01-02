package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.FirstFailureReads;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailureAttemptReads;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Dispatch supplies the held-parcel checks. The host supplies Booking mode and the single Orders provider. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.courier-failure-enabled", havingValue = "true")
public class CourierFailureConfiguration {
    @Bean
    @ConditionalOnProperty(name="shipping.pilot.courier-handback-enabled",havingValue="true")
    CourierHandbackDesignation courierHandbackDesignation(javax.sql.DataSource source,DeliveryFailureAccess.Reporting reporting,
            com.elogistic.backend.dispatch.api.HandbackStations.Admission admission,
            com.elogistic.backend.dispatch.api.HandbackStations stations,FailedDeliveryCommands orders,
            CourierFailureAdmission.BookingCheck booking) {
        if(!(orders instanceof com.elogistic.backend.orders.api.HandbackRequestReads.Requests originals))
            throw new IllegalStateException("HANDBACK_REQUEST_SOURCE_REQUIRED");
        return new CourierHandbackDesignation(source,reporting.selections(),admission,stations,originals,orders,booking);
    }
    @Bean
    CourierFailureAdmission.BookingCheck verifiedFailureBooking(
            com.elogistic.backend.orders.api.PendingCodBookings.Modes modes,
            org.springframework.beans.factory.ObjectProvider<CodDispatchChecks> finance,
            FailedDeliveryCommands commands) {
        var base=failureBookingCheck(modes);
        return new CourierFailureAdmission.BookingCheck() {
            public boolean nonCod(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Access actor,
                                  com.elogistic.backend.orders.api.StationParcelReads.Binding binding,
                                  Runnable reject,Runnable verify) {
                return base.nonCod(actor,binding,reject,verify);
            }
            public java.util.Optional<java.util.List<com.elogistic.backend.orders.api.StationParcelReads.Binding>> codGroup(
                    com.elogistic.backend.orders.api.CourierDeliveryCompletions.Access actor,
                    com.elogistic.backend.orders.api.FailedDeliveryReads.Release release,Runnable verify) {
                if (!commands.supportsCodFailures()) return java.util.Optional.empty();
                return modes.failureBooking(actor,release,verify).map(booking->{
                    var checks=finance.getIfAvailable();
                    if (checks==null) throw new IllegalStateException("COD_SOURCE_UNAVAILABLE");
                    checks.requireUncollected(booking,actor);
                    return booking.parcels().stream().map(id->new com.elogistic.backend.orders.api.StationParcelReads.Binding(
                            id,booking.shipment())).toList();
                });
            }
        };
    }

    CourierFailureAdmission.BookingCheck failureBookingCheck(com.elogistic.backend.orders.api.PendingCodBookings.Modes modes) {
        return (admission, binding, rejectCod, verifyReleased) -> modes.verifyMode(admission, binding, rejectCod, verifyReleased)
                == com.elogistic.backend.orders.api.PendingCodBookings.Mode.NON_COD;
    }

    @Bean
    @ConditionalOnProperty(name = "shipping.pilot.courier-handback-enabled", havingValue = "true")
    com.elogistic.backend.dispatch.api.CourierHandbacks.Booking courierHandbackBooking(
            CourierFailureAdmission.BookingCheck booking, Environment env) {
        if (!"TEST".equals(env.getRequiredProperty("shipping.pilot.environment")))
            throw new IllegalStateException("HANDBACK_TEST_ONLY");
        return (actor, resource, release, current, verify) -> CourierFailureAdmission.failureGroup(
                booking, actor, resource, release, current, verify);
    }

    @Bean
    @ConditionalOnProperty(name = "shipping.pilot.dispatcher-reattempt-enabled", havingValue = "true")
    DispatcherFirstFailure dispatcherFirstFailure(Environment env, OperationalStaffAdmission identity,
            DeliveryReattempts.Originals originals, DeliveryReattempts dispatch, FailedDeliveryCommands orders) {
        if (!(orders instanceof FirstFailureReads reads)) throw new IllegalStateException("FIRST_FAILURE_SOURCE_REQUIRED");
        var commands = new DispatcherReattemptCommands(env.getRequiredProperty("shipping.pilot.environment"),
                identity, dispatch, orders);
        return new DispatcherFirstFailure(identity, originals, reads, commands);
    }

    @Bean
    CourierFailureReporting courierFailureReporting(Environment properties, DeliveryFailureAccess.Reporting reporting,
            CourierFailureAdmission.BookingCheck booking, FailedDeliveryCommands orders) {
        if (!(orders instanceof FailureAttemptReads initial)) throw new IllegalStateException("FAILURE_SOURCE_REQUIRED");
        var admission = new CourierFailureAdmission(properties.getProperty("shipping.pilot.environment"),
                booking, orders, reporting);
        return new CourierFailureReporting(reporting.selections(), initial, admission);
    }
}

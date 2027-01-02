package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.List;
import javax.sql.DataSource;

/** Test-only synchronous handoff after genuine Booking/two receiving legs and
 * two-party release, with canonical V74 already installed. No production API,
 * credential issuance or target grant. The original fixture owns teardown;
 * caller must close its HTTP host/sessions before returning and never log the
 * synthetic credentials or claim camera/Native HTTP from the default consumer.
 * Implement the actual owning consumer; no SQL-created delivery or fake proof.
 */
@FunctionalInterface
interface ReleasedCompletionCohortConsumer {
    void accept(AdminOnboardingPostgresFixture fixture,DataSource source,
                JdbcCourierAdmission originalIssuer,JdbcStationDeliveryRelease release,
                StationDeliveryRelease.Reference reference,List<StationParcelReads.Label> labels,
                String courierLogin,String syntheticPassword)throws Exception;

    /** Original owning finite scope deadline; old consumers remain source-compatible. */
    default void accept(AdminOnboardingPostgresFixture fixture,DataSource source,
                        JdbcCourierAdmission issuer,JdbcStationDeliveryRelease release,
                        StationDeliveryRelease.Reference reference,List<StationParcelReads.Label> labels,
                        String login,String password,java.time.Instant originalAuthorityUntil)throws Exception {
        accept(fixture,source,issuer,release,reference,labels,login,password);
    }
    @FunctionalInterface interface DeadlineAware extends ReleasedCompletionCohortConsumer {
        @Override default void accept(AdminOnboardingPostgresFixture fixture,DataSource source,
                JdbcCourierAdmission issuer,JdbcStationDeliveryRelease release,
                StationDeliveryRelease.Reference reference,List<StationParcelReads.Label> labels,
                String login,String password)throws Exception {throw new IllegalStateException("ORIGINAL_COHORT_DEADLINE_REQUIRED");}
        @Override void accept(AdminOnboardingPostgresFixture fixture,DataSource source,
                JdbcCourierAdmission issuer,JdbcStationDeliveryRelease release,
                StationDeliveryRelease.Reference reference,List<StationParcelReads.Label> labels,
                String login,String password,java.time.Instant originalAuthorityUntil)throws Exception;
    }

    @FunctionalInterface interface ReleaseStep {
        void complete(CourierNativeHttpsHost.LoadReceipts receipts) throws Exception;
    }

    @FunctionalInterface interface NativeLoad extends DeadlineAware {
        @Override default void accept(AdminOnboardingPostgresFixture fixture, DataSource source,
                JdbcCourierAdmission issuer, JdbcStationDeliveryRelease release,
                StationDeliveryRelease.Reference reference, List<StationParcelReads.Label> labels,
                String login, String password, java.time.Instant until) {
            throw new IllegalStateException("Dispatcher assignment and native load boundary required");
        }

        void acceptWithLoad(AdminOnboardingPostgresFixture fixture, DataSource source,
                JdbcCourierAdmission issuer, JdbcStationDeliveryRelease release,
                StationDeliveryRelease.Reference reference, List<StationParcelReads.Label> labels,
                String login, String password, java.time.Instant until, ReleaseStep releaseStep) throws Exception;
    }

    /** Separate from a successful two-parcel delivery. Only created for an opted-in device consumer. */
    @FunctionalInterface interface RevocationLoad extends NativeLoad {}

    /** Explicit opt-in before a fresh run. A refusal returns one parcel and leaves the other on the Courier. */
    @FunctionalInterface interface Handback extends DeadlineAware {}

    ReleasedCompletionCohortConsumer DEFAULT=(fixture,source,issuer,release,reference,labels,login,password)->
        CourierCompletionWriterPostgresCases.verify(fixture,source,issuer,release,reference,labels);
}

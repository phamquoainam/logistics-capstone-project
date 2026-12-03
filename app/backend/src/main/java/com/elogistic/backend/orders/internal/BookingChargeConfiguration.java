package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.BookingChargeFacts;
import com.elogistic.backend.orders.internal.infrastructure.JdbcBookingChargeFacts;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration @Profile("customer")
public class BookingChargeConfiguration {
    @Bean BookingChargeFacts bookingChargeFacts(DataSource source, Environment env) {
        String target = env.getProperty("shipping.pilot.environment", "DISABLED");
        boolean enabled = env.getProperty("identity.finance-charges.enabled", Boolean.class, false)
            && Set.of("LOCAL", "TEST").contains(target) && target.equals(env.getProperty("identity.staff.environment"))
            && "SANDBOX".equals(env.getProperty("customer.rollout")) && !env.acceptsProfiles(Profiles.of("prod", "production"));
        return new JdbcBookingChargeFacts(source, enabled);
    }
}

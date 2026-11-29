package com.elogistic.backend.notifications.internal;

import com.elogistic.backend.notifications.api.AdminWorkNotificationReads;
import com.elogistic.backend.notifications.internal.application.CurrentAdminWorkNotifications;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods=false) @Profile("identity")
public class AdminWorkNotificationsConfiguration {
    @Bean AdminWorkNotificationReads adminWorkNotificationReads(AdminWorkNotificationReads.Source source,@Qualifier("identityHttpClock")Clock clock){return new CurrentAdminWorkNotifications(source,clock);}
}

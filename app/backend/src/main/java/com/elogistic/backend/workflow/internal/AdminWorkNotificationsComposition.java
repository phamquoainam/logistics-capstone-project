package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.merchant.api.MerchantAdminAssignmentNotices;
import com.elogistic.backend.notifications.api.AdminWorkNotificationReads;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods=false) @Profile("identity")
public class AdminWorkNotificationsComposition {
    @Bean AdminWorkNotificationReads.Source adminWorkNotificationSource(ObjectProvider<MerchantAdminAssignmentNotices> sources,AdminAdmission admission){
        return new AdminWorkNotificationReads.Source(){
            public void requireAuthority(){var source=sources.getIfAvailable();if(source!=null){source.requireAuthority();return;}admission.execute(actor->{actor.require(AdminReadContext.ENTRY);actor.require(AdminReadContext.MERCHANT);return null;});throw new AdminFailure("SERVICE_UNAVAILABLE");}
            public AdminWorkNotificationReads.SourcePage read(UUID request,AdminWorkNotificationReads.Window window){requireAuthority();var source=sources.getIfAvailable();if(source==null)throw new AdminFailure("SERVICE_UNAVAILABLE");var value=source.read(request,new MerchantAdminAssignmentNotices.Query(window.from(),window.to(),window.page()));return new AdminWorkNotificationReads.SourcePage(value.observedAt(),value.items().stream().map(f->new AdminWorkNotificationReads.Fact(f.id(),f.applicationId(),f.revision(),f.assignmentVersion(),f.occurredAt())).toList(),value.page(),value.hasNext());}
        };
    }
}

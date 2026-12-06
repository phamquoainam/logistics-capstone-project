package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.internal.CourierDeliveryCompletionConfiguration;
import com.elogistic.backend.platform.api.PodPrivateEvidenceInspection;
import com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierDeliveryCompletionRegistrationTests {
    @Test void originalProfileRegistersSingleCommandsAndFourRoutesWhileDefaultOffDoesNoExternalIo(){
        var source=mock(DataSource.class);var released=mock(ReleasedDeliveryAssignments.class);var inspector=mock(PodPrivateEvidenceInspection.class);
        var context=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new CourierAdmission.Subject(UUID.randomUUID(),"Fixture Courier",1));
        CourierAdmission nativeFixture=new CourierAdmission(){public <T>T execute(String token,UUID id,Function<Context,T> work){assertEquals("fixture",token);assertEquals(context.requestId(),id);return work.apply(context);}};
        try(var spring=new AnnotationConfigApplicationContext()){
            spring.getEnvironment().setActiveProfiles("customer","identity","postgres");
            spring.registerBean(DataSource.class,()->source);spring.registerBean(ReleasedDeliveryAssignments.class,()->released);spring.registerBean(PodPrivateEvidenceInspection.class,()->inspector);
            spring.registerBean(CourierAdmission.class,()->nativeFixture);spring.registerBean("courierRequests",StaffRequestContext.class,()->()->new StaffRequestContext.Request(context.requestId(),"fixture"));
            spring.register(CourierDeliveryCompletionConfiguration.class,CourierPodInspection.class,CourierDeliveryCompletionCommands.class,CourierDeliveryCompletionHttp.class);spring.refresh();
            assertEquals(1,spring.getBeansOfType(CourierDeliveryCompletions.class).size());assertEquals(1,spring.getBeansOfType(CourierDeliveryCompletionCommands.class).size());assertEquals(1,spring.getBeansOfType(CourierDeliveryCompletionHttp.class).size());
            long routes=java.util.Arrays.stream(CourierDeliveryCompletionHttp.class.getDeclaredMethods()).filter(m->m.isAnnotationPresent(GetMapping.class)||m.isAnnotationPresent(PostMapping.class)||m.isAnnotationPresent(PutMapping.class)).count();assertEquals(4,routes);
            var http=new MockHttpServletRequest();http.addParameter("shipmentId",UUID.randomUUID().toString());http.addParameter("assignmentVersion","1");
            var denied=assertThrows(RuntimeException.class,()->spring.getBean(CourierDeliveryCompletionHttp.class).detail(UUID.randomUUID().toString(),UUID.randomUUID().toString(),http));assertEquals("SOURCE_UNAVAILABLE",denied.getMessage());
            verifyNoInteractions(source,released,inspector);
        }
    }
}

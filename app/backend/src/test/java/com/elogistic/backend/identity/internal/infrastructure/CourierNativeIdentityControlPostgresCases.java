package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulIncidentReports;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Real existing Customer/Booking/Intake/Seal/Planning, IAM and PG; no device/window claim. */
final class CourierNativeIdentityControlPostgresCases {
    static void verify(PostgreSQLContainer pg)throws Exception{
        new NetworkRegistryPostgresCases(pg).genuineLinehaulIncidentNativeHost((fixture,trip,driver,login,password,until,opsActor,opsSite,opsLogin,opsCode,identity)->{
            var db=fixture.database();var source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
            var sessions=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(o,r,se,pr)->{},Clock.systemUTC());
            var before=identity.snapshot();var customer=identity.customer();assertNotEquals(driver,customer.accountId());assertTrue(before.credentialPresent());assertTrue(before.emailVerified());assertEquals(6,before.grants().stream().filter(g->g.state().equals("ACTIVE")).count());
            var failure=assertThrows(IdentityCommandFailure.class,()->sessions.loginIdentity(new IdentitySessionCommands.Login(customer.credentials().login(),customer.credentials().password(),UUID.randomUUID())));assertEquals(IdentityCommandFailure.Code.INVALID_CREDENTIALS,failure.code());assertEquals(before.grants(),identity.snapshot().grants());
            try(var nativeLogin=sessions.loginIdentity(new IdentitySessionCommands.Login(login,password,UUID.randomUUID()))){
                var admitted=nativeLogin.access();var afterLogin=identity.snapshot();assertEquals(before.grants(),afterLogin.grants());assertEquals(before.securityVersion(),afterLogin.securityVersion());assertEquals(before.accountVersion(),afterLogin.accountVersion());
                assertTrue(afterLogin.sessions().stream().anyMatch(s->s.id().equals(admitted.sessionId())&&s.revokedAt()==null));
                var ca=new JdbcCourierAdmission(source,token->{assertEquals("owning-identity-hook-component",token);return new CustomerAccessVerifier.Claim(admitted.sessionId(),admitted.accountId(),admitted.authVersion(),admitted.issuedAt(),admitted.expiresAt());},(request,s)->assertEquals(admitted.sessionId(),s),Clock.systemUTC());
                var reports=new JdbcLinehaulIncidentReports(source,()->true,"TEST");
                java.util.function.Function<CourierAdmission.Context,LinehaulIncidentReports.CourierAccess> access=c->new LinehaulIncidentReports.CourierAccess(){
                    public UUID accountId(){ca.requireCurrent(c);return c.actor().accountId();}public UUID sessionId(){ca.requireCurrent(c);return c.sessionId();}public long securityVersion(){ca.requireCurrent(c);return c.actor().securityVersion();}public UUID requestId(){ca.requireCurrent(c);return c.requestId();}public void requireCurrent(Object resource){ca.requireCurrent(c,resource);}
                };
                var context=ca.execute("owning-identity-hook-component",UUID.randomUUID(),c->reports.courierContexts(access.apply(c),null,25,v->v.snapshot().items().stream().filter(t->t.tripId().equals(trip)).findFirst().orElseThrow()));
                var input=new LinehaulIncidentReports.Command(trip,context.tripVersion(),context.assignmentId(),context.assignmentVersion(),LinehaulIncidentReports.Type.DELAY,"Owned component declaration before admission revoke");
                ca.execute("owning-identity-hook-component",UUID.randomUUID(),c->reports.report(access.apply(c),UUID.randomUUID(),input,LinehaulIncidentReports.View::snapshot));
                var revoked=identity.revoke();assertSame(revoked,identity.revoke());assertEquals(6,revoked.after().grants().size());assertEquals(1,revoked.after().grants().stream().filter(g->g.state().equals("REVOKED")).count());
                assertTrue(revoked.after().sessions().stream().filter(s->s.id().equals(admitted.sessionId())).allMatch(s->s.revokedAt()!=null));
                assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,()->ca.execute("owning-identity-hook-component",UUID.randomUUID(),CourierAdmission.Context::actor)).code());
                assertNotNull(revoked.operationKey());
            }
        });
    }
}

package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentityAdministrationCommands;
import com.elogistic.backend.identity.internal.application.IdentityAdministration;
import com.elogistic.backend.identity.internal.application.port.CurrentSessionAdmission;
import com.elogistic.backend.identity.internal.application.port.InvitationIssuer;
import java.time.*;
import javax.sql.DataSource;

/** Explicit/unregistered. No HTTP/JWT fallback, external authority or delivery worker. */
public final class ProductionIdentityAdministrationComposition {
    private ProductionIdentityAdministrationComposition(){}
    public static com.elogistic.backend.identity.api.IdentityIamOperationsQueries iamOperations(DataSource runtime,CurrentSessionAdmission admission,Clock clock,com.elogistic.backend.identity.internal.application.port.IamOperationsProjection projection){
        return new IdentityAdministration(new JdbcIdentityAdministrationStore(runtime),admission,new JdbcIdentityRealmGrantAuthority(runtime),null,clock,Duration.ofHours(24)).iamOperations(projection);
    }
    public static com.elogistic.backend.identity.api.IdentitySecurityEventQueries securityEvents(DataSource runtime,CurrentSessionAdmission admission,Clock clock,com.elogistic.backend.identity.internal.application.port.SecurityEventProjection projection){
        return new IdentityAdministration(new JdbcIdentityAdministrationStore(runtime),admission,new JdbcIdentityRealmGrantAuthority(runtime),null,clock,Duration.ofHours(24)).securityEvents(projection);
    }
    public static com.elogistic.backend.identity.api.IdentityStaffDirectoryQueries staffDirectory(DataSource runtime,CurrentSessionAdmission admission,Clock clock,com.elogistic.backend.identity.internal.application.port.StaffDirectoryProjection projection){
        return new IdentityAdministration(new JdbcIdentityAdministrationStore(runtime),admission,new JdbcIdentityRealmGrantAuthority(runtime),null,clock,Duration.ofHours(24)).staffDirectory(projection);
    }
    public static IdentityAdministrationCommands create(DataSource runtime,CurrentSessionAdmission admission,Clock clock,Duration retention){
        return create(runtime,admission,null,clock,retention);
    }
    public static IdentityAdministrationCommands create(DataSource runtime,CurrentSessionAdmission admission,InvitationIssuer issuer,Clock clock,Duration retention){
        return new IdentityAdministration(new JdbcIdentityAdministrationStore(runtime),admission,new JdbcIdentityRealmGrantAuthority(runtime),issuer,clock,retention);
    }
    public static IdentityAdministrationCommands secure(DataSource runtime,CurrentSessionAdmission admission,InvitationProtection protection,JdbcInvitationOutbox.Policy policy,Clock clock,Duration retention){
        var outbox=new JdbcInvitationOutbox(runtime,protection,policy,clock);
        return create(runtime,admission,new SecureInvitationIssuer(protection,outbox),clock,retention);
    }
}

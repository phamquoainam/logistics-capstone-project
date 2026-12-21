package com.elogistic.backend.merchant.internal.domain;

import com.elogistic.backend.merchant.api.customer.OrganizationTeam.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OrganizationTeamPolicyTests {
    private final Grant base=new Grant("dashboard.read","ORGANIZATION",null);
    private List<Grant> financeGrants(){return List.of(base,new Grant("shipment.draft.read","ORGANIZATION",null),
            new Grant("dashboard.finance.read","ORGANIZATION",null),new Grant("shipment.finance.read","ORGANIZATION",null),
            new Grant("cod.statement.read","ORGANIZATION",null));}
    @Test void financeInvitationRequiresExplicitOptInAndOwnerHeldReads(){
        var requested=financeGrants();
        assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("OWNER","OPERATOR",requested,(p,f)->true));
        assertDoesNotThrow(()->OrganizationTeamPolicy.delegation("OWNER","OPERATOR",requested,(p,f)->true,true));
        for(String missing:OrganizationTeamPolicy.FINANCE_READ)
            assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("OWNER","OPERATOR",requested,(p,f)->!p.equals(missing),true));
        assertEquals(requested.size(),OrganizationTeamPolicy.grants(requested,true).size());
        assertEquals(List.of(base),OrganizationTeamPolicy.grants(List.of(base),true));
    }
    @Test void financeCannotBeDelegatedByManagerOrToManagerOrFacility(){
        assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("MANAGER","OPERATOR",financeGrants(),(p,f)->true,true));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("OWNER","MANAGER",financeGrants(),(p,f)->true,true));
        for(String code:OrganizationTeamPolicy.FINANCE_READ){
            var requested=List.of(base,new Grant("shipment.draft.read","ORGANIZATION",null),new Grant(code,"FACILITY",UUID.randomUUID()));
            assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("OWNER","OPERATOR",requested,(p,f)->true,true));
        }
        assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("OWNER","OPERATOR",List.of(base,new Grant("shipment.export.pii","ORGANIZATION",null)),(p,f)->true,true));
    }
    @Test void financeTemplatesPreserveDefaultAndManagerCeilings(){
        assertEquals(OrganizationTeamPolicy.allowed("OPERATOR"),OrganizationTeamPolicy.allowed("OPERATOR",false));
        assertEquals(OrganizationTeamPolicy.allowed("MANAGER"),OrganizationTeamPolicy.allowed("MANAGER",true));
        assertTrue(OrganizationTeamPolicy.allowed("OPERATOR",true).containsAll(OrganizationTeamPolicy.FINANCE_READ));
        assertTrue(OrganizationTeamPolicy.allowed("OWNER",true).contains("cod.statement.read"));
        assertFalse(OrganizationTeamPolicy.allowed("OPERATOR",true).contains("shipment.export.pii"));
        assertFalse(OrganizationTeamPolicy.allowed("OPERATOR").contains("cod.statement.read"));
    }
    @Test void templatesNeverGrantOrDelegateTeamFinanceOrPlatformByRole(){
        assertEquals(27,OrganizationTeamPolicy.delegable("OWNER").size());
        for(String role:List.of("MANAGER","OPERATOR"))for(String permission:List.of("team.read","team.invite","team.access.manage","shipment.finance.read","dashboard.finance.read","shipment.export.pii","STATION_INTAKE")){
            var ex=assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("OWNER",role,List.of(base,new Grant(permission,"ORGANIZATION",null)),(p,f)->true));
            assertTrue(Set.of("TEAM_DELEGATION_DENIED","VALIDATION_FAILED").contains(ex.getMessage()));
        }
        assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("MANAGER","MANAGER",List.of(base),(p,f)->true));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("OPERATOR","OPERATOR",List.of(base),(p,f)->true));
    }
    @Test void grantsAreExplicitAndEveryFacilityMustBeCovered(){
        UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        var requested=List.of(base,new Grant("shipment.draft.read","FACILITY",a),new Grant("shipment.draft.write","FACILITY",a));
        assertDoesNotThrow(()->OrganizationTeamPolicy.delegation("OWNER","OPERATOR",requested,(p,f)->f==null||f.equals(a)));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.delegation("OWNER","OPERATOR",requested,(p,f)->f==null||f.equals(b)));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.grants(List.of(base,base)));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.grants(List.of(new Grant("shipment.draft.read","ORGANIZATION",null))));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.grants(List.of(base,new Grant("team.read","FACILITY",a))));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.grants(List.of(base,new Grant("defaults.manage","FACILITY",a))));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.grants(List.of(base,new Grant("shipment.draft.write","FACILITY",a))));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.grants(List.of(base,new Grant("shipment.draft.read","FACILITY",a),new Grant("shipment.draft.write","FACILITY",b))));
        assertDoesNotThrow(()->OrganizationTeamPolicy.grants(List.of(base,new Grant("shipment.draft.read","ORGANIZATION",null),new Grant("shipment.draft.write","FACILITY",a))));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.grants(List.of(base,new Grant("contacts.import","FACILITY",a),new Grant("contacts.read","FACILITY",a))));
    }
    @Test void ownerAndTerminalRevokeAreProtectedAcrossAllTransitions(){
        for(String op:List.of("ACCESS","SUSPEND","RESUME","REVOKE_MEMBER")){
            assertEquals("LAST_OWNER_PROTECTED",assertThrows(Failure.class,()->OrganizationTeamPolicy.transition("OWNER","ACTIVE",op)).getMessage());
            assertThrows(Failure.class,()->OrganizationTeamPolicy.transition("OPERATOR","REVOKED",op));
        }
        assertDoesNotThrow(()->OrganizationTeamPolicy.transition("OPERATOR","SUSPENDED","RESUME"));
        assertDoesNotThrow(()->OrganizationTeamPolicy.transition("MANAGER","ACTIVE","SUSPEND"));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.transition("MANAGER","ACTIVE","RESUME"));
    }
    @Test void sensitiveInputDoesNotAppearInGeneratedToString(){
        assertEquals("TeamInvitationInput[redacted]",new InvitationInput("synthetic@example.invalid","OPERATOR",List.of(base),"Synthetic").toString());
        assertEquals("TeamInvitationDecision[redacted]",new InvitationDecision("synthetic-proof").toString());
        assertThrows(Failure.class,()->OrganizationTeamPolicy.reason("a\nb"));
        assertThrows(Failure.class,()->OrganizationTeamPolicy.reason(" "));
    }
}
